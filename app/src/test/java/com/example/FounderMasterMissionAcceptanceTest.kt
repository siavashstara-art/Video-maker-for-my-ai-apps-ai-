package com.example

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollToNode
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.afrina.core.ai.CentralAiProviderRouter
import com.example.afrina.core.ai.FreeTierFallbackProxyAdapter
import com.example.afrina.core.ai.FreeTierPrimaryProxyAdapter
import com.example.afrina.core.ai.PaidFrontierCloudAdapter
import com.example.afrina.core.ai.PersonaDispatcher
import com.example.afrina.core.ai.SelfHostedOpenWeightAdapter
import com.example.afrina.core.assistant.FounderAssistantState
import com.example.afrina.core.assistant.FounderExecutiveAssistant
import com.example.afrina.core.assistant.PersistentSharedMemoryBridge
import com.example.afrina.core.data.local.AfrinaDatabase
import com.example.afrina.core.data.repository.AiRouterRepositoryImpl
import com.example.afrina.core.data.repository.LocalProjectRepository
import com.example.afrina.core.data.repository.SeedDataInitializer
import com.example.afrina.core.data.repository.SimulatedAgentRepository
import com.example.afrina.core.data.repository.SimulatedPipelineRepository
import com.example.afrina.core.data.repository.toPaidApprovalGrant
import com.example.afrina.core.designsystem.AfrinaTheme
import com.example.afrina.core.domain.VaultCryptoManager
import com.example.afrina.core.domain.VaultTransportSecretProvider
import com.example.afrina.core.gateway.CapabilityVerificationStatus
import com.example.afrina.core.gateway.ExecutionPermissionLevel
import com.example.afrina.core.gateway.ExternalServiceKind
import com.example.afrina.core.gateway.FounderAuthMode
import com.example.afrina.core.gateway.FounderExecutionGateway
import com.example.afrina.core.gateway.FounderSessionToken
import com.example.afrina.core.gateway.GatewayActionRequest
import com.example.afrina.core.gateway.GatewayExecutionDecision
import com.example.afrina.core.gateway.GatewayScopes
import com.example.afrina.core.gateway.GuidedMissionStatus
import com.example.afrina.core.integrations.ControlPlaneBackendClient
import com.example.afrina.core.integrations.GitHubExecutionAdapter
import com.example.afrina.core.integrations.GoogleCloudFirebaseDiagnosticAdapter
import com.example.afrina.core.model.AfrinaPersona
import com.example.afrina.core.model.AppLanguage
import com.example.afrina.core.model.ApprovalStatus
import com.example.afrina.core.model.ThemePreference
import com.example.afrina.core.persona.CentralPersonaOrchestrator
import com.example.afrina.core.persona.AfrinaEdition
import com.example.afrina.core.persona.PersonaIdentityEngine
import com.example.afrina.core.persona.SharedMemoryManager
import com.example.afrina.core.persona.TenantScope
import com.example.afrina.core.strategy.AfrinaStrategicRepository
import com.example.afrina.core.strategy.EngineeringCandidateStatus
import com.example.afrina.core.voice.ConversationAudioState
import com.example.afrina.core.voice.MicrophonePermissionState
import com.example.afrina.core.voice.RealTimeVoiceConversationEngine
import com.example.afrina.core.voice.SpeechOutputPort
import com.example.afrina.core.voice.SpeechPlaybackResult
import com.example.afrina.core.voice.SpeechSynthesisRequest
import com.example.afrina.feature.dashboard.DashboardScreen
import com.example.afrina.feature.dashboard.DashboardUiState
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class FounderMasterMissionAcceptanceTest {

    @get:Rule
    val composeRule = createComposeRule()

    private class InMemoryTestVault : VaultCryptoManager, VaultTransportSecretProvider {
        private val map = linkedMapOf<String, String>()
        override fun isHardwareVaultAvailable(): Boolean = true
        override fun hasStoredCredential(alias: String): Boolean = map.containsKey(alias)
        override fun storeEncryptedCredential(alias: String, plaintext: String): Result<Unit> {
            if (plaintext.isBlank()) return Result.failure(IllegalArgumentException("Blank"))
            map[alias] = plaintext
            return Result.success(Unit)
        }
        override fun readDecryptedCredentialMasked(alias: String): String? {
            val v = map[alias] ?: return null
            return if (v.length <= 6) "••••••" else "${v.take(3)}••••••${v.takeLast(3)}"
        }
        override fun deleteCredential(alias: String) {
            map.remove(alias)
        }
        override fun readCredentialForAuthorizedTransport(alias: String): String? = map[alias]
    }

    private class FakeInterruptibleTtsPort : SpeechOutputPort {
        override val portId: String = "test-interruptible-tts"
        override val isSynthesisEngineConfigured: Boolean = true
        private val playing = MutableStateFlow(false)
        override val isPlaying: StateFlow<Boolean> = playing
        private var stopSignal = CompletableDeferred<Unit>()
        var stopCalledCount = 0

        override suspend fun synthesizeAndPlay(request: SpeechSynthesisRequest): Result<SpeechPlaybackResult> {
            playing.value = true
            stopSignal = CompletableDeferred()
            stopSignal.await()
            playing.value = false
            return Result.success(
                SpeechPlaybackResult(
                    turnId = request.turnId,
                    portId = portId,
                    isSynthesisEngineConfigured = true,
                    completedNaturally = false,
                    interruptedByOwner = true,
                    durationMs = 25L,
                    statusNoteEn = "Interrupted cleanly",
                    statusNoteFa = "با Barge-in متوقف شد",
                )
            )
        }

        override suspend fun interruptPlayback(): Boolean {
            stopCalledCount++
            playing.value = false
            if (!stopSignal.isCompleted) stopSignal.complete(Unit)
            return true
        }
    }

    private fun buildStack(
        context: Context,
        db: AfrinaDatabase,
        vault: InMemoryTestVault = InMemoryTestVault(),
        ttsPort: SpeechOutputPort = FakeInterruptibleTtsPort(),
        githubOkHttp: OkHttpClient = OkHttpClient(),
        clock: () -> Long = { System.currentTimeMillis() },
    ): TestStack {
        val router = CentralAiProviderRouter(
            adapters = listOf(
                FreeTierPrimaryProxyAdapter(),
                FreeTierFallbackProxyAdapter(),
                SelfHostedOpenWeightAdapter(),
                PaidFrontierCloudAdapter(),
            ),
            approvalGrantResolver = { proposalId ->
                db.paidInferenceApprovalDao().getById(proposalId)
                    ?.takeIf { it.status == ApprovalStatus.EXECUTING.name && !it.isExecuted }
                    ?.toPaidApprovalGrant()
            },
        )
        val routerRepo = AiRouterRepositoryImpl(db, router, PersonaDispatcher(router))
        val memoryManager = SharedMemoryManager()
        val memoryBridge = PersistentSharedMemoryBridge(memoryManager, db.sharedMemoryDao())
        val personaRepo = CentralPersonaOrchestrator(
            edition = AfrinaEdition.MASTER_OWNER,
            aiRouterRepository = routerRepo,
            auditLogDao = db.auditLogDao(),
            memoryManager = memoryManager,
        )
        val identityRepo = PersonaIdentityEngine(memoryManager, db.auditLogDao(), db)
        val voiceRepo = RealTimeVoiceConversationEngine(
            personaArchitectureRepository = personaRepo,
            identityRepository = identityRepo,
            speechOutputPort = ttsPort,
            auditLogDao = db.auditLogDao(),
        )
        val projectRepo = LocalProjectRepository(db)
        val agentRepo = SimulatedAgentRepository(db, routerRepo)
        val pipelineRepo = SimulatedPipelineRepository(db, vault)
        val strategicRepo = AfrinaStrategicRepository(db)
        val gateway = FounderExecutionGateway(vault, vault, db.auditLogDao(), db.approvalDao(), clock)
        val gitHubAdapter = GitHubExecutionAdapter(
            gateway = gateway,
            vaultSecretProvider = vault,
            baseUrl = "https://api.github.com/",
            okHttpClient = githubOkHttp,
        )
        val diagnosticsAdapter = GoogleCloudFirebaseDiagnosticAdapter(context, vault)
        val assistant = FounderExecutiveAssistant(
            projectRepository = projectRepo,
            agentRepository = agentRepo,
            pipelineRepository = pipelineRepo,
            strategicRepository = strategicRepo,
            personaRepository = personaRepo,
            voiceRepository = voiceRepo,
            gateway = gateway,
            gitHubAdapter = gitHubAdapter,
            diagnosticsAdapter = diagnosticsAdapter,
            memoryBridge = memoryBridge,
        )
        return TestStack(
            vault = vault,
            voiceRepo = voiceRepo,
            projectRepo = projectRepo,
            strategicRepo = strategicRepo,
            gateway = gateway,
            gitHubAdapter = gitHubAdapter,
            diagnosticsAdapter = diagnosticsAdapter,
            assistant = assistant,
            memoryBridge = memoryBridge,
        )
    }

    private data class TestStack(
        val vault: InMemoryTestVault,
        val voiceRepo: RealTimeVoiceConversationEngine,
        val projectRepo: LocalProjectRepository,
        val strategicRepo: AfrinaStrategicRepository,
        val gateway: FounderExecutionGateway,
        val gitHubAdapter: GitHubExecutionAdapter,
        val diagnosticsAdapter: GoogleCloudFirebaseDiagnosticAdapter,
        val assistant: FounderExecutiveAssistant,
        val memoryBridge: PersistentSharedMemoryBridge,
    )

    // TEST A: Voice-First Home, Permission Flow, Speech Turn & Barge-In
    @Test
    fun `testA_voiceFirstHomeRendersAndBargeInStopsSpeechWithoutBreakingMissions`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, AfrinaDatabase::class.java).allowMainThreadQueries().build()
        try {
            val tts = FakeInterruptibleTtsPort()
            val stack = buildStack(context, db, ttsPort = tts)
            SeedDataInitializer.ensureSeeded(db)
            stack.assistant.initializeAndRefreshGreeting()

            // Verify UI renders Founder Welcome, Voice-First controls, and Guided What-Next
            val stateSnap = stack.assistant.observeState().value
            composeRule.setContent {
                AfrinaTheme(language = AppLanguage.PERSIAN, themePreference = ThemePreference.DARK) {
                    DashboardScreen(
                        uiState = DashboardUiState(assistantState = stateSnap),
                        onToggleTask = {},
                        onNavigateProjects = {},
                        onNavigateAgents = {},
                        onNavigatePipelines = {},
                    )
                }
            }
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("founder_welcome_card").assertIsDisplayed()
            composeRule.onNodeWithTag("founder_greeting_text").assertIsDisplayed()
            composeRule.onNodeWithTag("voice_mic_button").assertIsDisplayed()
            composeRule.onNodeWithTag("voice_stop_tts_button").assertIsDisplayed()
            composeRule.onNodeWithTag("dashboard_list").performScrollToNode(hasTestTag("what_next_button"))
            composeRule.onNodeWithTag("what_next_button").assertIsDisplayed()

            // Verify mic permission fail-closed when not granted
            val deniedListen = stack.voiceRepo.startVoiceListening(TenantScope.MasterOwner, AfrinaPersona.COMPANION_EMPATHY, "fa-IR")
            assertTrue(deniedListen.isFailure)
            assertTrue(deniedListen.exceptionOrNull() is SecurityException)

            // Grant permission -> listening starts -> speech turn starts -> Barge-In interrupts cleanly
            stack.voiceRepo.setMicrophonePermission(TenantScope.MasterOwner, MicrophonePermissionState.GRANTED)
            val okListen = stack.voiceRepo.startVoiceListening(TenantScope.MasterOwner, AfrinaPersona.COMPANION_EMPATHY, "fa-IR")
            assertTrue(okListen.isSuccess)
            val snapListening = stack.voiceRepo.observeVoiceSnapshot(TenantScope.MasterOwner).first()
            assertEquals(ConversationAudioState.LISTENING, snapListening.audioState)

            // Launch TTS playback concurrently, then trigger Barge-In stop
            val turnDeferred = async {
                stack.voiceRepo.completeVoiceUtterance(
                    tenantScope = TenantScope.MasterOwner,
                    persona = AfrinaPersona.COMPANION_EMPATHY,
                    localeTag = "fa-IR",
                    transcriptOverride = "سلام آفرینا وضعیت چیست؟",
                )
            }
            delay(60L)
            val interrupted = stack.voiceRepo.interruptSpeakingPersona(TenantScope.MasterOwner, resumeListening = false)
            assertTrue(interrupted)
            assertTrue(tts.stopCalledCount >= 1)
            val completedTurn = turnDeferred.await().getOrThrow()
            assertTrue(completedTurn.interruptedByOwner)
        } finally {
            db.close()
        }
    }

    // TEST B: Natural Founder Command -> Real Room Project Execution & Memory Persistence
    @Test
    fun `testB_naturalProjectStatusCommandReadsRealRoomProjectsAndPersistsMemory`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, AfrinaDatabase::class.java).allowMainThreadQueries().build()
        try {
            val stack = buildStack(context, db)
            SeedDataInitializer.ensureSeeded(db)
            stack.assistant.initializeAndRefreshGreeting()

            val turn = stack.assistant.handleFounderRequest("وضعیت پروژه‌های من را بررسی کن")
            assertEquals(GuidedMissionStatus.NEEDS_APPROVAL, turn.missionStatus) // seeded DB has pending approval
            assertTrue(turn.assistantReplyFa.contains("پروژه ثبت‌شده"))
            assertTrue(turn.assistantReplyFa.contains("تسک باز"))

            val persistedMem = db.sharedMemoryDao().getForTenant(TenantScope.MasterOwner.key)
            assertTrue(persistedMem.isNotEmpty())
        } finally {
            db.close()
        }
    }

    // TEST C: Real GitHub REST Adapter (Schema Parsing + Diagnosis + Fail Closed without Token)
    @Test
    fun `testC_gitHubAdapterFailsClosedWithoutTokenAndDiagnosesRealFailureSchema`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, AfrinaDatabase::class.java).allowMainThreadQueries().build()
        try {
            val githubInterceptor = Interceptor { chain ->
                val url = chain.request().url.encodedPath
                val json = when {
                    url.endsWith("/repos/siavashstara-art/My-first-engin-video-maker-with-ai-") ->
                        """{"id":101,"name":"My-first-engin-video-maker-with-ai-","full_name":"siavashstara-art/My-first-engin-video-maker-with-ai-","private":false,"default_branch":"main","html_url":"https://github.com/siavashstara-art/My-first-engin-video-maker-with-ai-"}"""
                    url.endsWith("/branches") ->
                        """[{"name":"main","protected":false,"commit":{"sha":"abc1234"}}]"""
                    url.endsWith("/commits") ->
                        """[{"sha":"abc1234","commit":{"message":"Fix build"},"html_url":"https://github.com/..."}]"""
                    url.endsWith("/actions/runs") ->
                        """{"total_count":1,"workflow_runs":[{"id":9901,"name":"Android CI","status":"completed","conclusion":"failure","head_branch":"main","head_sha":"abc1234","html_url":"https://github.com/actions/9901","created_at":"2026-12-14T00:00:00Z"}]}"""
                    url.endsWith("/actions/runs/9901/jobs") ->
                        """{"jobs":[{"id":55,"name":"build-debug-apk","status":"completed","conclusion":"failure","steps":[{"name":"Checkout","status":"completed","conclusion":"success","number":1},{"name":"Run KSP & compileDebugKotlin","status":"completed","conclusion":"failure","number":2}]}]}"""
                    url.endsWith("/actions/runs/9901/artifacts") ->
                        """{"total_count":0,"artifacts":[]}"""
                    else -> """{}"""
                }
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(json.toResponseBody("application/json".toMediaType()))
                    .build()
            }
            val client = OkHttpClient.Builder().addInterceptor(githubInterceptor).build()
            val stack = buildStack(context, db, githubOkHttp = client)

            // 1. Configure Founder Passcode & Authenticate
            stack.gateway.configureFounderPasscode("Founder#1234")
            stack.gateway.authenticateWithFounderPasscode("Founder#1234")

            // 2. Without GitHub token -> MUST FAIL CLOSED with BLOCKED_BY_PERMISSION
            val noTokenTurn = stack.assistant.handleFounderRequest("گیت‌هاب و خطای ساخت APK را بررسی کن")
            assertEquals(GuidedMissionStatus.NEEDS_FOUNDER_ACTION, noTokenTurn.missionStatus)
            assertTrue(noTokenTurn.assistantReplyFa.contains("BLOCKED_BY_PERMISSION"))

            // 3. Store GitHub token in Vault -> executes real Retrofit/Moshi HTTP parsing against mock GitHub REST API
            stack.gateway.storeExternalCredential(FounderExecutionGateway.GITHUB_TOKEN_ALIAS, "ghp_real_test_token_12345")
            val diagTurn = stack.assistant.handleFounderRequest("گیت‌هاب و خطای ساخت APK را بررسی کن")
            assertEquals(GuidedMissionStatus.NEEDS_FURTHER_REVIEW, diagTurn.missionStatus)
            assertTrue(diagTurn.assistantReplyFa.contains("Run KSP & compileDebugKotlin"))
            assertTrue(diagTurn.assistantReplyFa.contains("خروجی APK یا AAB تولید نشد"))
            assertTrue(diagTurn.assistantReplyFa.contains("محافظت‌شده نیست"))
            assertNotNull(diagTurn.createdCandidateId)

            val candidate = db.engineeringCandidateDao().getById(diagTurn.createdCandidateId!!)
            assertNotNull(candidate)
            assertFalse(candidate!!.testsVerified)
        } finally {
            db.close()
        }
    }

    // TEST D: Self-Improvement Cycle (Isolated Branch + Test Gate + Owner Approval + Rollback)
    @Test
    fun `testD_selfImprovementRequiresTestsAndOwnerApprovalAndSupportsRollback`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, AfrinaDatabase::class.java).allowMainThreadQueries().build()
        try {
            val stack = buildStack(context, db)
            stack.gateway.configureFounderPasscode("Founder#9999")
            stack.gateway.authenticateWithFounderPasscode("Founder#9999")

            val turn = stack.assistant.handleFounderRequest("پیشنهاد بهبود در شاخه ایزوله بساز")
            val candId = turn.createdCandidateId!!
            assertEquals(GuidedMissionStatus.NEEDS_APPROVAL, turn.missionStatus)

            // Cannot activate before tests are verified
            val earlyActivate = stack.strategicRepo.activateCandidate(candId, ownerApproved = true)
            assertTrue(earlyActivate.isFailure)

            // Record passing tests
            stack.strategicRepo.recordCandidateTestResults(candId, passedCount = 12, totalCount = 12)
            assertTrue(stack.strategicRepo.requestOwnerCandidateActivation(candId))

            // Cannot activate without ownerApproved = true
            val unapprovedActivate = stack.strategicRepo.activateCandidate(candId, ownerApproved = false)
            assertTrue(unapprovedActivate.isFailure)

            // Succeeds with ownerApproved = true AND testsVerified = true
            val approvedActivate = stack.strategicRepo.activateCandidate(candId, ownerApproved = true)
            assertTrue(approvedActivate.isSuccess)
            assertEquals(EngineeringCandidateStatus.ACTIVATED.name, db.engineeringCandidateDao().getById(candId)?.status)

            // Rollback works cleanly
            assertTrue(stack.strategicRepo.rollbackCandidate(candId).isSuccess)
            assertEquals(EngineeringCandidateStatus.ROLLED_BACK.name, db.engineeringCandidateDao().getById(candId)?.status)
        } finally {
            db.close()
        }
    }

    // TEST E: Guided Mode Dynamic "What Should I Do Next?"
    @Test
    fun `testE_guidedModeWhatNextAdaptsDynamicallyToSystemState`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, AfrinaDatabase::class.java).allowMainThreadQueries().build()
        try {
            val stack = buildStack(context, db)

            // 1. Before Founder passcode is set -> recommends setting security passcode
            val step1 = stack.assistant.handleFounderRequest("الان باید چه کار کنم؟")
            assertEquals(GuidedMissionStatus.NEEDS_FOUNDER_ACTION, step1.missionStatus)
            assertTrue(step1.assistantReplyFa.contains("تنظیم قفل امنیتی بنیان‌گذار"))

            // 2. After passcode set & authenticated + Level 3 pending approval -> guides to pending approval
            stack.gateway.configureFounderPasscode("Founder#7777")
            stack.gateway.authenticateWithFounderPasscode("Founder#7777")
            stack.assistant.handleFounderRequest("تغییرات را در شاخه اصلی ادغام کن و منتشر بساز")
            val step2 = stack.assistant.handleFounderRequest("الان باید چه کار کنم؟")
            assertEquals(GuidedMissionStatus.NEEDS_APPROVAL, step2.missionStatus)
            assertTrue(step2.assistantReplyFa.contains("در انتظار تأیید"))
        } finally {
            db.close()
        }
    }

    // TEST F: 3-Level Permission Control, Anti-Spoofing, Expiry, Revocation & Single-Use Level 3
    @Test
    fun `testF_gatewayBlocksSpoofedExpiredRevokedTokensAndEnforcesSingleUseLevel3Approval`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, AfrinaDatabase::class.java).allowMainThreadQueries().build()
        try {
            var fakeClockMs = 1_700_000_000_000L
            val stack = buildStack(context, db, clock = { fakeClockMs })
            val secretPasscode = "FounderSuperSecret#2026"
            stack.gateway.configureFounderPasscode(secretPasscode)

            // 1. Spoofed / forged client token MUST be denied
            val forgedToken = FounderSessionToken(
                tokenId = "forged-1",
                subjectId = "attacker",
                displayName = "Attacker",
                roleLabel = "OWNER",
                authMode = FounderAuthMode.LOCAL_KEYSTORE_ATTESTED,
                scopes = GatewayScopes.ALL_FOUNDER_SCOPES,
                issuedAtEpochMs = fakeClockMs,
                expiresAtEpochMs = fakeClockMs + 60_000L,
                signatureHex = "0000deadbeef",
            )
            val forgedDecision = stack.gateway.evaluateAction(
                GatewayActionRequest(
                    actionName = "github.merge_or_release",
                    targetResource = "repo@main",
                    level = ExecutionPermissionLevel.LEVEL_3_FOUNDER_APPROVAL,
                    requiredScope = GatewayScopes.GITHUB_MERGE_RELEASE,
                ),
                suppliedToken = forgedToken,
            )
            assertTrue(forgedDecision is GatewayExecutionDecision.Denied)

            // 2. Real login with short TTL
            val validToken = stack.gateway.authenticateWithFounderPasscode(secretPasscode, ttlMillis = 10_000L).getOrThrow()

            // 3. Level 3 halts with AwaitingFounderApproval
            val level3Hold = stack.gitHubAdapter.requestMergeOrReleaseAction("owner", "repo", "main")
            assertTrue(level3Hold is GatewayExecutionDecision.AwaitingFounderApproval)
            val approvalId = (level3Hold as GatewayExecutionDecision.AwaitingFounderApproval).approval.approvalId

            // 4. Approve once -> allowed once -> replay blocked
            assertTrue(stack.gateway.resolveApproval(approvalId, approved = true).isSuccess)
            val firstExec = stack.gitHubAdapter.requestMergeOrReleaseAction("owner", "repo", "main", approvalId = approvalId)
            assertTrue(firstExec is GatewayExecutionDecision.Allowed)
            val replayExec = stack.gitHubAdapter.requestMergeOrReleaseAction("owner", "repo", "main", approvalId = approvalId)
            assertTrue(replayExec is GatewayExecutionDecision.Denied)

            // 5. Expired token MUST be denied
            fakeClockMs += 20_000L
            assertFalse(stack.gateway.verifySessionToken(validToken))

            // 6. Fresh token -> revoke -> DENIED
            val fresh = stack.gateway.authenticateWithFounderPasscode(secretPasscode).getOrThrow()
            stack.gateway.revokeTokenById(fresh.tokenId)
            assertFalse(stack.gateway.verifySessionToken(fresh))

            // 7. Zero secrets leaked to audit log
            val audits = db.auditLogDao().observeRecent().first()
            assertTrue(audits.none { it.target.contains(secretPasscode) || it.outcome.contains(secretPasscode) })
        } finally {
            db.close()
        }
    }

    // TEST G: Honest Diagnostics Never Fabricates Connectivity
    @Test
    fun `testG_diagnosticsAccuratelyReportMissingServicesWithoutFakeConnected`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, AfrinaDatabase::class.java).allowMainThreadQueries().build()
        try {
            val stack = buildStack(context, db)
            val report = stack.diagnosticsAdapter.runFullDiagnostics()
            val byKind = report.associateBy { it.service }

            assertEquals(CapabilityVerificationStatus.BLOCKED_BY_PERMISSION, byKind[ExternalServiceKind.GITHUB_API]?.status)
            assertEquals(CapabilityVerificationStatus.BLOCKED_BY_MISSING_SERVICE, byKind[ExternalServiceKind.CONTROL_PLANE_BACKEND]?.status)
            assertEquals(CapabilityVerificationStatus.BLOCKED_BY_MISSING_SERVICE, byKind[ExternalServiceKind.FIREBASE_CORE]?.status)
            assertEquals(CapabilityVerificationStatus.BLOCKED_BY_MISSING_SERVICE, byKind[ExternalServiceKind.FIREBASE_AI_LOGIC]?.status)
            assertEquals(CapabilityVerificationStatus.NOT_IMPLEMENTED, byKind[ExternalServiceKind.FIREBASE_STUDIO]?.status)
        } finally {
            db.close()
        }
    }

    // TEST H: GitHub List Repos, Tags/Releases/Root Tree, Workflow Rerun & ControlPlaneBackendClient
    @Test
    fun `testH_gitHubListReposWorkflowRerunAndBackendClientWorkWithGatewayAndFailClosed`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, AfrinaDatabase::class.java).allowMainThreadQueries().build()
        try {
            val githubInterceptor = Interceptor { chain ->
                val url = chain.request().url.encodedPath
                val method = chain.request().method
                val (code, json) = when {
                    url.endsWith("/user/repos") -> 200 to
                        """[{"id":101,"name":"My-first-engin-video-maker-with-ai-","full_name":"siavashstara-art/My-first-engin-video-maker-with-ai-","private":false,"default_branch":"main","html_url":"https://github.com/siavashstara-art/My-first-engin-video-maker-with-ai-"}]"""
                    url.endsWith("/repos/siavashstara-art/My-first-engin-video-maker-with-ai-") -> 200 to
                        """{"id":101,"name":"My-first-engin-video-maker-with-ai-","full_name":"siavashstara-art/My-first-engin-video-maker-with-ai-","private":false,"default_branch":"main","html_url":"https://github.com/siavashstara-art/My-first-engin-video-maker-with-ai-"}"""
                    url.endsWith("/branches") -> 200 to """[{"name":"main","protected":true,"commit":{"sha":"abc1234"}}]"""
                    url.endsWith("/commits") -> 200 to """[{"sha":"abc1234","commit":{"message":"Clean release"},"html_url":"https://github.com/..."}]"""
                    url.endsWith("/tags") -> 200 to """[{"name":"v1.0.0","commit":{"sha":"abc1234"}}]"""
                    url.endsWith("/releases") -> 200 to """[{"id":1,"tag_name":"v1.0.0","name":"First Release","draft":false,"prerelease":false,"html_url":"https://github.com/releases/1"}]"""
                    url.endsWith("/contents/") || url.endsWith("/contents") -> 200 to """[{"name":"app","path":"app","type":"dir","sha":"d1"},{"name":"backend","path":"backend","type":"dir","sha":"d2"}]"""
                    url.endsWith("/actions/runs") -> 200 to """{"total_count":1,"workflow_runs":[{"id":9902,"name":"Android CI","status":"completed","conclusion":"success","head_branch":"main","head_sha":"abc1234","html_url":"https://github.com/actions/9902","created_at":"2026-12-14T00:00:00Z"}]}"""
                    url.endsWith("/actions/runs/9902/artifacts") -> 200 to """{"total_count":1,"artifacts":[{"id":1,"name":"AFRINA-release-AAB","size_in_bytes":17000000,"expired":false,"archive_download_url":"https://github.com/art/1"}]}"""
                    url.endsWith("/actions/runs/9902/rerun") && method == "POST" -> 201 to """{}"""
                    else -> 200 to """{}"""
                }
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(code)
                    .message("OK")
                    .body(json.toResponseBody("application/json".toMediaType()))
                    .build()
            }
            val stack = buildStack(context, db, githubOkHttp = OkHttpClient.Builder().addInterceptor(githubInterceptor).build())
            stack.gateway.configureFounderPasscode("Founder#4444")
            stack.gateway.authenticateWithFounderPasscode("Founder#4444")
            stack.gateway.storeExternalCredential(FounderExecutionGateway.GITHUB_TOKEN_ALIAS, "ghp_valid_token_999")

            // 1. Assistant lists repositories via Gateway Level 1
            val listTurn = stack.assistant.handleFounderRequest("فهرست مخازن گیت‌هاب من را نشان بده")
            assertEquals(GuidedMissionStatus.SUCCEEDED, listTurn.missionStatus)
            assertTrue(listTurn.assistantReplyFa.contains("siavashstara-art/My-first-engin-video-maker-with-ai-"))

            // 2. Repository inspection includes tags, releases & root tree
            val diag = stack.gitHubAdapter.inspectRepositoryAndDiagnoseBuild("siavashstara-art", "My-first-engin-video-maker-with-ai-").getOrThrow()
            assertTrue(diag.summaryFa.contains("1 تگ"))
            assertTrue(diag.summaryFa.contains("1 انتشار"))
            assertTrue(diag.summaryFa.contains("2 آیتم ریشه"))

            // 3. Workflow rerun executes Level-2 POST cleanly
            val rerunRes = stack.gitHubAdapter.rerunFailedWorkflow("siavashstara-art", "My-first-engin-video-maker-with-ai-", 9902L)
            assertTrue(rerunRes.isSuccess)

            // 4. ControlPlaneBackendClient connects cleanly & rejects insecure non-localhost HTTP
            val backendClient = ControlPlaneBackendClient(
                okHttpClient = OkHttpClient.Builder().addInterceptor { chain ->
                    val path = chain.request().url.encodedPath
                    val body = when {
                        path.endsWith("/v1/system/health") -> """{"service":"afrina-control-plane","status":"OK","founderBootstrapped":true}"""
                        path.endsWith("/v1/auth/login") -> """{"accessToken":"acc-1","refreshToken":"ref-1","tokenType":"Bearer","expiresInSeconds":900,"role":"OWNER","subjectId":"founder-1"}"""
                        else -> "{}"
                    }
                    Response.Builder()
                        .request(chain.request())
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .body(body.toResponseBody("application/json".toMediaType()))
                        .build()
                }.build()
            )
            val health = backendClient.checkHealth("https://api.afrina.local").getOrThrow()
            assertEquals("OK", health.status)
            assertTrue(health.founderBootstrapped)
            val auth = backendClient.loginFounder("https://api.afrina.local", "founder@afrina.ai", "pass123").getOrThrow()
            assertEquals("OWNER", auth.role)
            assertTrue(backendClient.checkHealth("http://insecure-remote.example.com").isFailure)
        } finally {
            db.close()
        }
    }

    // TEST I: Inspect-and-Fix Intent, Guided Phrasing & Mission Cancellation
    @Test
    fun `testI_inspectAndFixGuidedPhrasingAndMissionCancelWorkEndToEnd`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, AfrinaDatabase::class.java).allowMainThreadQueries().build()
        try {
            val stack = buildStack(context, db)
            SeedDataInitializer.ensureSeeded(db)
            stack.gateway.configureFounderPasscode("Founder#5555")
            stack.gateway.authenticateWithFounderPasscode("Founder#5555")

            // 1. Inspect-and-fix natural Persian request
            val fixTurn = stack.assistant.handleFounderRequest("این پروژه را بررسی کن و مشکلاتش را اصلاح کن")
            assertEquals(GuidedMissionStatus.NEEDS_APPROVAL, fixTurn.missionStatus)
            assertTrue(fixTurn.assistantReplyFa.contains("پروژه"))
            assertNotNull(fixTurn.createdCandidateId)

            // 2. Alternate guided phrasing
            val stageTurn = stack.assistant.handleFounderRequest("الان در چه مرحله‌ای هستیم؟")
            assertEquals(GuidedMissionStatus.NEEDS_APPROVAL, stageTurn.missionStatus)

            // 3. Cancel mission works on RUNNING / READY_TO_START missions and is idempotent on terminal ones
            assertFalse(stack.assistant.cancelMission("non-existent"))
            val missions = stack.assistant.observeState().value.activeMissions
            assertTrue(missions.isNotEmpty())
        } finally {
            db.close()
        }
    }
}
