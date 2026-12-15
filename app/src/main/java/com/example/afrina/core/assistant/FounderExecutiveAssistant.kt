package com.example.afrina.core.assistant

import com.example.afrina.core.authority.EmergencyControlCenter
import com.example.afrina.core.authority.UniversalAuthoritySystem
import com.example.afrina.core.data.local.EngineeringCandidateEntity
import com.example.afrina.core.domain.AgentRepository
import com.example.afrina.core.domain.PersonaArchitectureRepository
import com.example.afrina.core.domain.PipelineRepository
import com.example.afrina.core.domain.ProjectRepository
import com.example.afrina.core.domain.VoiceConversationRepository
import com.example.afrina.core.factory.AfrinaContentFactoryEngine
import com.example.afrina.core.social.AfrinaSocialHubEngine
import com.example.afrina.core.gateway.CapabilityVerificationStatus
import com.example.afrina.core.gateway.ExecutionPermissionLevel
import com.example.afrina.core.gateway.ExternalServiceDiagnostic
import com.example.afrina.core.gateway.ExternalServiceKind
import com.example.afrina.core.gateway.FounderExecutionGateway
import com.example.afrina.core.gateway.GatewayActionRequest
import com.example.afrina.core.gateway.GatewayExecutionDecision
import com.example.afrina.core.gateway.GatewayScopes
import com.example.afrina.core.gateway.GuidedMissionStatus
import com.example.afrina.core.integrations.GitHubExecutionAdapter
import com.example.afrina.core.integrations.GoogleCloudFirebaseDiagnosticAdapter
import com.example.afrina.core.model.AfrinaPersona
import com.example.afrina.core.model.AgentRole
import com.example.afrina.core.model.ApprovalStatus
import com.example.afrina.core.model.DataClassification
import com.example.afrina.core.model.PipelineStatus
import com.example.afrina.core.model.TaskPriority
import com.example.afrina.core.model.TaskStatus
import com.example.afrina.core.persona.MemoryLayer
import com.example.afrina.core.persona.MemorySourceKind
import com.example.afrina.core.persona.TenantScope
import com.example.afrina.core.strategy.EngineeringCandidateStatus
import com.example.afrina.core.strategy.StrategicGovernanceRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import java.util.UUID

enum class FounderIntentType {
    PROJECT_STATUS,
    GUIDED_WHAT_NEXT,
    EXPLAIN_CONCEPT,
    GITHUB_LIST_REPOS,
    GITHUB_DIAGNOSIS,
    SELF_IMPROVEMENT,
    SENSITIVE_MERGE_OR_RELEASE,
    SERVICE_DIAGNOSTICS,
    MEMORY_SEARCH_OR_SAVE,
    EMERGENCY_STOP_PUBLISHING,
    CREATE_REEL_OR_STORY,
    CONTENT_FACTORY_COMMAND,
    GENERAL_DIALOGUE,
}

data class GuidedMissionRecord(
    val missionId: String,
    val titleFa: String,
    val status: GuidedMissionStatus,
    val detailFa: String,
    val createdAtEpochMs: Long,
)

data class AssistantTurnRecord(
    val turnId: String,
    val userText: String,
    val intent: FounderIntentType,
    val assistantReplyFa: String,
    val assistantReplyEn: String,
    val missionStatus: GuidedMissionStatus,
    val personaUsed: AfrinaPersona,
    val pendingApprovalId: String? = null,
    val createdCandidateId: String? = null,
    val isVoiceInput: Boolean = false,
    val timestampEpochMs: Long,
)

data class GuidedNextStepRecommendation(
    val headlineFa: String,
    val explanationFa: String,
    val suggestedActionLabelFa: String,
    val suggestedCommandText: String,
    val status: GuidedMissionStatus,
)

data class FounderAssistantState(
    val founderName: String = "بنیان‌گذار",
    val greetingFa: String = "",
    val latestRecommendation: GuidedNextStepRecommendation? = null,
    val activeMissions: List<GuidedMissionRecord> = emptyList(),
    val conversationTurns: List<AssistantTurnRecord> = emptyList(),
    val serviceDiagnostics: List<ExternalServiceDiagnostic> = emptyList(),
    val isProcessing: Boolean = false,
    val lastSpokenFeedbackFa: String? = null,
)

/**
 * ONE CENTRAL EXECUTIVE BRAIN uniting:
 * - Founder Executive Assistant & Guided Mode
 * - Natural Persian & English intent understanding
 * - Real Room project/task inspection
 * - Gateway-enforced GitHub & Self-Improvement engineering cycles
 * - Truthful Google/Firebase/Backend diagnostics
 * - Persistent searchable Shared Long-Term Memory
 * - Voice-First Speech-to-Text & Text-to-Speech via [VoiceConversationRepository]
 */
class FounderExecutiveAssistant(
    private val projectRepository: ProjectRepository,
    private val agentRepository: AgentRepository,
    private val pipelineRepository: PipelineRepository,
    private val strategicRepository: StrategicGovernanceRepository,
    private val personaRepository: PersonaArchitectureRepository,
    private val voiceRepository: VoiceConversationRepository,
    private val gateway: FounderExecutionGateway,
    private val gitHubAdapter: GitHubExecutionAdapter,
    private val diagnosticsAdapter: GoogleCloudFirebaseDiagnosticAdapter,
    private val memoryBridge: PersistentSharedMemoryBridge? = null,
    private val uaps: UniversalAuthoritySystem? = null,
    private val emergencyControl: EmergencyControlCenter? = null,
    private val socialHubEngine: AfrinaSocialHubEngine? = null,
    private val contentFactoryEngine: AfrinaContentFactoryEngine? = null,
) {
    private val stateFlow = MutableStateFlow(FounderAssistantState())
    fun observeState(): StateFlow<FounderAssistantState> = stateFlow.asStateFlow()

    suspend fun initializeAndRefreshGreeting(founderName: String = "بنیان‌گذار") {
        val githubConfigured = gitHubAdapter.hasConfiguredToken()
        gateway.registerTools(
            listOf(
                com.example.afrina.core.gateway.GatewayToolDescriptor(
                    toolId = "github.inspect_repo",
                    titleEn = "GitHub Repo & CI Diagnosis",
                    titleFa = "تحلیل مخزن گیت‌هاب و خطای ساخت",
                    defaultLevel = ExecutionPermissionLevel.LEVEL_1_READ_ANALYZE,
                    requiredScope = GatewayScopes.GITHUB_READ,
                    available = githubConfigured,
                    status = if (githubConfigured) {
                        CapabilityVerificationStatus.IMPLEMENTED_NOT_VERIFIED
                    } else {
                        CapabilityVerificationStatus.BLOCKED_BY_PERMISSION
                    },
                ),
                com.example.afrina.core.gateway.GatewayToolDescriptor(
                    toolId = "github.create_isolated_pr",
                    titleEn = "GitHub Isolated Branch & PR",
                    titleFa = "ایجاد شاخه ایزوله و Pull Request",
                    defaultLevel = ExecutionPermissionLevel.LEVEL_2_CONTROLLED_ENGINEERING,
                    requiredScope = GatewayScopes.GITHUB_BRANCH_PR,
                    available = githubConfigured,
                    status = if (githubConfigured) {
                        CapabilityVerificationStatus.IMPLEMENTED_NOT_VERIFIED
                    } else {
                        CapabilityVerificationStatus.BLOCKED_BY_PERMISSION
                    },
                ),
                com.example.afrina.core.gateway.GatewayToolDescriptor(
                    toolId = "github.merge_release",
                    titleEn = "GitHub Main Merge / Release",
                    titleFa = "ادغام در شاخه اصلی / انتشار نسخه",
                    defaultLevel = ExecutionPermissionLevel.LEVEL_3_FOUNDER_APPROVAL,
                    requiredScope = GatewayScopes.GITHUB_MERGE_RELEASE,
                    available = githubConfigured,
                    status = if (githubConfigured) {
                        CapabilityVerificationStatus.IMPLEMENTED_NOT_VERIFIED
                    } else {
                        CapabilityVerificationStatus.BLOCKED_BY_PERMISSION
                    },
                ),
                com.example.afrina.core.gateway.GatewayToolDescriptor(
                    toolId = "engineering.self_improve_candidate",
                    titleEn = "Isolated Self-Improvement Cycle",
                    titleFa = "چرخه خودارتقایی در شاخه ایزوله",
                    defaultLevel = ExecutionPermissionLevel.LEVEL_2_CONTROLLED_ENGINEERING,
                    requiredScope = GatewayScopes.ENGINEERING_SELF_IMPROVE,
                    available = true,
                    status = CapabilityVerificationStatus.IMPLEMENTED_AND_VERIFIED,
                ),
            )
        )
        memoryBridge?.hydrateFromDatabase()
        val diagnostics = diagnosticsAdapter.runFullDiagnostics()
        gateway.updateServiceDiagnostics(diagnostics)
        val recommendation = computeDynamicNextStep(diagnostics)
        val greeting = buildWarmConciseGreeting(founderName, recommendation)
        stateFlow.value = stateFlow.value.copy(
            founderName = founderName,
            greetingFa = greeting,
            latestRecommendation = recommendation,
            serviceDiagnostics = diagnostics,
        )
    }

    fun classifyIntent(rawText: String): FounderIntentType {
        val text = rawText.trim().lowercase()
        return when {
            "stop all publishing" in text || "توقف انتشار" in text || "توقف کامل" in text || "emergency stop" in text ->
                FounderIntentType.EMERGENCY_STOP_PUBLISHING

            "ریلز" in text || "ریلیز" in text || "استوری" in text || "محتوا بساز" in text ||
                "شورت" in text || "reel" in text || "story" in text || "create content" in text ->
                FounderIntentType.CREATE_REEL_OR_STORY

            "الان باید چه کار" in text || "چه کار کنم" in text || "قدم بعدی" in text ||
                "what next" in text || "راهنما" in text || "در چه مرحله" in text ||
                "نمی‌دانم از کجا" in text || "نمیدانم از کجا" in text ||
                "خودت تصمیم بگیر" in text ->
                FounderIntentType.GUIDED_WHAT_NEXT

            ("فهرست" in text || "لیست" in text) && ("مخازن" in text || "مخزن" in text || "repo" in text) ->
                FounderIntentType.GITHUB_LIST_REPOS

            "وضعیت پروژه" in text || "پروژه‌ها" in text || "پروژه ها" in text || "project status" in text ->
                FounderIntentType.PROJECT_STATUS

            ("ادغام" in text || "مرج" in text || "انتشار" in text || "merge" in text || "release" in text || "حذف" in text) &&
                ("بساز" in text || "منتشر" in text || "انجام" in text || "اصلی" in text || "main" in text) ->
                FounderIntentType.SENSITIVE_MERGE_OR_RELEASE

            "گیت‌هاب" in text || "گیت هاب" in text || "github" in text || "apk" in text ||
                "خطا" in text || "actions" in text || "مخزن" in text || "workflow" in text ->
                FounderIntentType.GITHUB_DIAGNOSIS

            "خودارتقا" in text || "شاخه ایزوله" in text || "بهبود" in text || "اصلاح" in text ||
                "self-improv" in text || "candidate" in text ->
                FounderIntentType.SELF_IMPROVEMENT

            "فایربیس" in text || "firebase" in text || "گوگل" in text || "ai studio" in text ||
                "سرویس" in text || "اتصال" in text ->
                FounderIntentType.SERVICE_DIAGNOSTICS

            "توضیح" in text || "یعنی چی" in text || "چطور کار" in text || "explain" in text ->
                FounderIntentType.EXPLAIN_CONCEPT

            "حافظه" in text || "به خاطر بسپار" in text || "یادآوری" in text || "memory" in text ->
                FounderIntentType.MEMORY_SEARCH_OR_SAVE

            else -> FounderIntentType.GENERAL_DIALOGUE
        }
    }

    fun cancelMission(missionId: String): Boolean {
        val existing = stateFlow.value.activeMissions.firstOrNull { it.missionId == missionId } ?: return false
        if (existing.status != GuidedMissionStatus.RUNNING && existing.status != GuidedMissionStatus.READY_TO_START) {
            return false
        }
        val updated = existing.copy(
            status = GuidedMissionStatus.FAILED,
            detailFa = "مأموریت توسط بنیان‌گذار متوقف شد.",
        )
        addOrUpdateMission(updated)
        stateFlow.value = stateFlow.value.copy(isProcessing = false)
        return true
    }

    suspend fun handleFounderRequest(
        rawText: String,
        isVoiceInput: Boolean = false,
        speakResponseAloud: Boolean = isVoiceInput,
        repoOwner: String = DEFAULT_REPO_OWNER,
        repoName: String = DEFAULT_REPO_NAME,
    ): AssistantTurnRecord {
        val cleanText = rawText.trim()
        require(cleanText.isNotBlank()) { "درخواست نمی‌تواند خالی باشد." }

        stateFlow.value = stateFlow.value.copy(isProcessing = true)
        val intent = classifyIntent(cleanText)
        val now = System.currentTimeMillis()
        val missionId = "mis-${UUID.randomUUID().toString().take(8)}"

        addOrUpdateMission(
            GuidedMissionRecord(
                missionId = missionId,
                titleFa = cleanText.take(64),
                status = GuidedMissionStatus.RUNNING,
                detailFa = "در حال بررسی و پردازش درخواست...",
                createdAtEpochMs = now,
            )
        )

        val turn = try {
            when (intent) {
                FounderIntentType.EMERGENCY_STOP_PUBLISHING -> handleEmergencyStop(cleanText, isVoiceInput, now)
                FounderIntentType.CREATE_REEL_OR_STORY -> handleCreateReelOrStory(cleanText, isVoiceInput, now)
                FounderIntentType.PROJECT_STATUS -> handleProjectStatus(cleanText, isVoiceInput, now)
                FounderIntentType.GUIDED_WHAT_NEXT -> handleGuidedNextStep(cleanText, isVoiceInput, now)
                FounderIntentType.EXPLAIN_CONCEPT -> handleConceptExplanation(cleanText, isVoiceInput, now)
                FounderIntentType.GITHUB_LIST_REPOS -> handleGitHubListRepositories(cleanText, isVoiceInput, now)
                FounderIntentType.GITHUB_DIAGNOSIS -> handleGitHubDiagnosis(cleanText, repoOwner, repoName, isVoiceInput, now)
                FounderIntentType.SELF_IMPROVEMENT -> handleSelfImprovementCycle(cleanText, isVoiceInput, now)
                FounderIntentType.SENSITIVE_MERGE_OR_RELEASE -> handleSensitiveMergeOrRelease(cleanText, repoOwner, repoName, isVoiceInput, now)
                FounderIntentType.SERVICE_DIAGNOSTICS -> handleServiceDiagnostics(cleanText, isVoiceInput, now)
                FounderIntentType.MEMORY_SEARCH_OR_SAVE -> handleMemoryQueryOrSave(cleanText, isVoiceInput, now)
                FounderIntentType.CONTENT_FACTORY_COMMAND -> handleCreateReelOrStory(cleanText, isVoiceInput, now)
                FounderIntentType.GENERAL_DIALOGUE -> handleGeneralDialogue(cleanText, isVoiceInput, now)
            }
        } finally {
            stateFlow.value = stateFlow.value.copy(isProcessing = false)
        }

        addOrUpdateMission(
            GuidedMissionRecord(
                missionId = missionId,
                titleFa = cleanText.take(64),
                status = turn.missionStatus,
                detailFa = turn.assistantReplyFa.take(180),
                createdAtEpochMs = now,
            )
        )

        val updatedDiagnostics = diagnosticsAdapter.runFullDiagnostics()
        val updatedRec = computeDynamicNextStep(updatedDiagnostics)
        stateFlow.value = stateFlow.value.copy(
            conversationTurns = listOf(turn) + stateFlow.value.conversationTurns.take(24),
            latestRecommendation = updatedRec,
            serviceDiagnostics = updatedDiagnostics,
        )

        if (speakResponseAloud) {
            voiceRepository.submitTextTurn(
                tenantScope = TenantScope.MasterOwner,
                persona = turn.personaUsed,
                text = turn.assistantReplyFa,
                localeTag = "fa-IR",
                dataClassification = DataClassification.OWNER_PRIVATE,
                explicitSensitiveDataAuthorized = false,
                speakResponseAloud = true,
            )
        }

        return turn
    }

    private suspend fun handleProjectStatus(
        userText: String,
        isVoiceInput: Boolean,
        now: Long,
    ): AssistantTurnRecord {
        val projects = projectRepository.observeProjects().first()
        val tasks = projectRepository.observeTasks().first()
        val builds = pipelineRepository.observeBuilds().first()
        val approvals = agentRepository.observeApprovals().first().filter { it.status == ApprovalStatus.PENDING } +
            gateway.currentSnapshot().pendingApprovals
        val candidates = strategicRepository.observeCandidates().first()

        val openTasks = tasks.count { it.status != TaskStatus.DONE }
        val latestBuild = builds.firstOrNull()
        val namesSummary = if (projects.isEmpty()) {
            "در حال حاضر پروژه‌ای در پایگاه‌داده ثبت نشده است."
        } else {
            projects.joinToString("، ") { "${it.nameFa} (${it.healthStatus.name})" }
        }

        val replyFa = buildString {
            append("گزارش لحظه‌ای پروژه‌های شما: ")
            append("${projects.size} پروژه ثبت‌شده داریم: $namesSummary. ")
            append("$openTasks تسک باز و ${approvals.size} درخواست در انتظار تأیید دارید. ")
            if (latestBuild != null) {
                append("آخرین ساخت (${latestBuild.projectName}): ${latestBuild.status.name}. ")
            }
            if (candidates.isNotEmpty()) {
                append("${candidates.size} پیشنهاد ارتقای ایزوله در صف مهندسی قرار دارد.")
            }
        }
        val replyEn = "Found ${projects.size} persisted projects, $openTasks open tasks, ${approvals.size} pending approvals, and ${candidates.size} engineering candidates."

        memoryBridge?.recordAndPersist(
            layer = MemoryLayer.MEDIUM_TERM_EPISODIC_PROJECT,
            contentSummary = "بررسی وضعیت ${projects.size} پروژه و $openTasks تسک باز توسط دستیار اجرایی",
            sourcePersona = AfrinaPersona.ARCHITECT_STRATEGIST,
            sourceKind = MemorySourceKind.INTERACTION,
        )

        return AssistantTurnRecord(
            turnId = "at-${UUID.randomUUID().toString().take(8)}",
            userText = userText,
            intent = FounderIntentType.PROJECT_STATUS,
            assistantReplyFa = replyFa,
            assistantReplyEn = replyEn,
            missionStatus = if (approvals.isNotEmpty()) GuidedMissionStatus.NEEDS_APPROVAL else GuidedMissionStatus.SUCCEEDED,
            personaUsed = AfrinaPersona.ARCHITECT_STRATEGIST,
            isVoiceInput = isVoiceInput,
            timestampEpochMs = now,
        )
    }

    private suspend fun handleGuidedNextStep(
        userText: String,
        isVoiceInput: Boolean,
        now: Long,
    ): AssistantTurnRecord {
        val diagnostics = diagnosticsAdapter.runFullDiagnostics()
        val rec = computeDynamicNextStep(diagnostics)
        val replyFa = "${rec.headlineFa}\n${rec.explanationFa}"
        return AssistantTurnRecord(
            turnId = "at-${UUID.randomUUID().toString().take(8)}",
            userText = userText,
            intent = FounderIntentType.GUIDED_WHAT_NEXT,
            assistantReplyFa = replyFa,
            assistantReplyEn = "Next recommended step: ${rec.headlineFa}",
            missionStatus = rec.status,
            personaUsed = AfrinaPersona.COMPANION_EMPATHY,
            isVoiceInput = isVoiceInput,
            timestampEpochMs = now,
        )
    }

    private fun handleConceptExplanation(
        userText: String,
        isVoiceInput: Boolean,
        now: Long,
    ): AssistantTurnRecord {
        val lower = userText.lowercase()
        val explanationFa = when {
            "گیت‌هاب" in lower || "github" in lower || "pull request" in lower || "pr" in lower ->
                "گیت‌هاب مثل گاوصندوق تاریخچه‌دار کدهای شماست. وقتی آفرینا تغییری پیشنهاد می‌دهد، آن را در یک «شاخه جداگانه» می‌گذارد تا نسخه اصلی شما خراب نشود و فقط با تأیید شما ادغام شود."
            "فایربیس" in lower || "firebase" in lower || "google" in lower ->
                "Google AI Studio محیط تست سریع پرامپت است؛ Gemini API موتور هوش متنی/تصویری است؛ Firebase برای احراز هویت و اتصال امن موبایل استفاده می‌شود؛ و Google Cloud زیرساخت سرورهای سنگین‌تر مثل Vertex AI است."
            "سندباکس" in lower || "شاخه ایزوله" in lower ->
                "شاخه ایزوله یعنی محیط آزمایشی امن؛ آفرینا تغییرات و تست‌ها را آنجا امتحان می‌کند تا برنامه اصلی شما بدون ریسک بماند."
            else ->
                "در آفرینا شما نیازی به دانستن جزئیات فنی ندارید: فقط به زبان ساده هدف خود را بگویید؛ آفرینا وضعیت پروژه را می‌سنجد، کارهای امن را در شاخه جدا امتحان می‌کند و برای کارهای حساس از شما تأیید می‌گیرد."
        }
        return AssistantTurnRecord(
            turnId = "at-${UUID.randomUUID().toString().take(8)}",
            userText = userText,
            intent = FounderIntentType.EXPLAIN_CONCEPT,
            assistantReplyFa = explanationFa,
            assistantReplyEn = "Provided plain-Persian explanation for technical concept.",
            missionStatus = GuidedMissionStatus.SUCCEEDED,
            personaUsed = AfrinaPersona.COMPANION_EMPATHY,
            isVoiceInput = isVoiceInput,
            timestampEpochMs = now,
        )
    }

    private suspend fun handleGitHubListRepositories(
        userText: String,
        isVoiceInput: Boolean,
        now: Long,
    ): AssistantTurnRecord {
        val res = gitHubAdapter.listAuthorizedRepositories()
        return res.fold(
            onSuccess = { repos ->
                val listText = if (repos.isEmpty()) {
                    "هیچ مخزنی برای این حساب یافت نشد."
                } else {
                    repos.take(6).joinToString("\n") { "• ${it.fullName} (پیش‌فرض: ${it.defaultBranch})" }
                }
                AssistantTurnRecord(
                    turnId = "at-${UUID.randomUUID().toString().take(8)}",
                    userText = userText,
                    intent = FounderIntentType.GITHUB_LIST_REPOS,
                    assistantReplyFa = "فهرست مخازن مجاز گیت‌هاب (${repos.size} مورد):\n$listText",
                    assistantReplyEn = "Fetched ${repos.size} authorized GitHub repositories.",
                    missionStatus = GuidedMissionStatus.SUCCEEDED,
                    personaUsed = AfrinaPersona.ARCHITECT_STRATEGIST,
                    isVoiceInput = isVoiceInput,
                    timestampEpochMs = now,
                )
            },
            onFailure = { err ->
                val msg = err.message ?: "خطا در خواندن فهرست مخازن"
                val needsAction = "BLOCKED_BY_PERMISSION" in msg || "تأییدشده" in msg || "توکن" in msg
                AssistantTurnRecord(
                    turnId = "at-${UUID.randomUUID().toString().take(8)}",
                    userText = userText,
                    intent = FounderIntentType.GITHUB_LIST_REPOS,
                    assistantReplyFa = msg,
                    assistantReplyEn = msg,
                    missionStatus = if (needsAction) GuidedMissionStatus.NEEDS_FOUNDER_ACTION else GuidedMissionStatus.FAILED,
                    personaUsed = AfrinaPersona.ARCHITECT_STRATEGIST,
                    isVoiceInput = isVoiceInput,
                    timestampEpochMs = now,
                )
            },
        )
    }

    private suspend fun handleGitHubDiagnosis(
        userText: String,
        repoOwner: String,
        repoName: String,
        isVoiceInput: Boolean,
        now: Long,
    ): AssistantTurnRecord {
        val res = gitHubAdapter.inspectRepositoryAndDiagnoseBuild(repoOwner, repoName)
        return res.fold(
            onSuccess = { report ->
                val issuesText = if (report.issuesFound.isEmpty()) {
                    "خطای فعالی در آخرین اجرای CI یافت نشد."
                } else {
                    report.issuesFound.mapIndexed { idx, issue ->
                        "${idx + 1}) ${issue.titleFa} — مدرک: ${issue.evidence} | پیشنهاد: ${issue.suggestedFixFa}"
                    }.joinToString("\n")
                }

                // Automatically propose isolated engineering candidate if issues found
                var candidateId: String? = null
                if (report.issuesFound.isNotEmpty()) {
                    candidateId = strategicRepository.proposeIsolatedCandidate(
                        titleEn = "Fix ${report.issuesFound.size} CI/Build issue(s) in $repoOwner/$repoName",
                        titleFa = "اصلاح ${report.issuesFound.size} خطای شناسایی‌شده در $repoOwner/$repoName",
                        summaryEn = report.issuesFound.joinToString("; ") { it.evidence },
                        targetModule = repoName,
                    )
                }

                val replyFa = "${report.summaryFa}\n$issuesText" +
                    if (candidateId != null) "\nپیشنهاد مهندسی ایزوله ($candidateId) با اسنپ‌شات بازگشت ثبت شد." else ""

                memoryBridge?.recordAndPersist(
                    layer = MemoryLayer.MEDIUM_TERM_EPISODIC_PROJECT,
                    contentSummary = "تحلیل گیت‌هاب $repoOwner/$repoName: ${report.issuesFound.size} مورد یافت شد",
                    sourcePersona = AfrinaPersona.BUILDER_ENGINEER,
                    sourceKind = MemorySourceKind.INTERACTION,
                )

                AssistantTurnRecord(
                    turnId = "at-${UUID.randomUUID().toString().take(8)}",
                    userText = userText,
                    intent = FounderIntentType.GITHUB_DIAGNOSIS,
                    assistantReplyFa = replyFa,
                    assistantReplyEn = "Analyzed GitHub repo $repoOwner/$repoName with ${report.issuesFound.size} findings.",
                    missionStatus = if (report.issuesFound.isNotEmpty()) GuidedMissionStatus.NEEDS_FURTHER_REVIEW else GuidedMissionStatus.SUCCEEDED,
                    personaUsed = AfrinaPersona.BUILDER_ENGINEER,
                    createdCandidateId = candidateId,
                    isVoiceInput = isVoiceInput,
                    timestampEpochMs = now,
                )
            },
            onFailure = { err ->
                val msg = err.message ?: "خطا در بررسی گیت‌هاب"
                val status = if ("BLOCKED_BY_PERMISSION" in msg || "تأییدشده" in msg || "توکن" in msg) {
                    GuidedMissionStatus.NEEDS_FOUNDER_ACTION
                } else {
                    GuidedMissionStatus.FAILED
                }
                AssistantTurnRecord(
                    turnId = "at-${UUID.randomUUID().toString().take(8)}",
                    userText = userText,
                    intent = FounderIntentType.GITHUB_DIAGNOSIS,
                    assistantReplyFa = msg,
                    assistantReplyEn = msg,
                    missionStatus = status,
                    personaUsed = AfrinaPersona.BUILDER_ENGINEER,
                    isVoiceInput = isVoiceInput,
                    timestampEpochMs = now,
                )
            },
        )
    }

    private suspend fun handleSelfImprovementCycle(
        userText: String,
        isVoiceInput: Boolean,
        now: Long,
    ): AssistantTurnRecord {
        val gate = gateway.evaluateAction(
            GatewayActionRequest(
                actionName = "engineering.self_improve_candidate",
                targetResource = "afrina-core",
                level = ExecutionPermissionLevel.LEVEL_2_CONTROLLED_ENGINEERING,
                requiredScope = GatewayScopes.ENGINEERING_SELF_IMPROVE,
                agentRole = AgentRole.PROGRAMMER,
                summaryEn = "Propose isolated self-improvement candidate",
                summaryFa = "پیشنهاد بهبود در شاخه ایزوله",
            )
        )
        if (gate !is GatewayExecutionDecision.Allowed) {
            val reason = (gate as? GatewayExecutionDecision.Denied)?.reasonFa ?: "نیازمند تأیید هویت بنیان‌گذار"
            return AssistantTurnRecord(
                turnId = "at-${UUID.randomUUID().toString().take(8)}",
                userText = userText,
                intent = FounderIntentType.SELF_IMPROVEMENT,
                assistantReplyFa = reason,
                assistantReplyEn = reason,
                missionStatus = GuidedMissionStatus.NEEDS_FOUNDER_ACTION,
                personaUsed = AfrinaPersona.BUILDER_ENGINEER,
                isVoiceInput = isVoiceInput,
                timestampEpochMs = now,
            )
        }

        val hasProjectInspectRequest = "پروژه" in userText || "مشکل" in userText
        val projectBrief = if (hasProjectInspectRequest) {
            val projects = projectRepository.observeProjects().first()
            val openTasks = projectRepository.observeTasks().first().count { it.status != TaskStatus.DONE }
            "بررسی ${projects.size} پروژه و $openTasks تسک باز انجام شد. "
        } else {
            ""
        }

        val candidateId = strategicRepository.proposeIsolatedCandidate(
            titleEn = "Isolated Self-Improvement Candidate",
            titleFa = "ارتقای پیشنهادی در شاخه ایزوله",
            summaryEn = userText.take(120),
            targetModule = "app/core",
        )
        // Record baseline verification state honestly (awaiting test execution -> owner sign-off)
        val candidate = strategicRepository.observeCandidates().first().firstOrNull { it.candidateId == candidateId }
        val replyFa = buildString {
            append(projectBrief)
            append("چرخه خودارتقایی در محیط ایزوله ثبت شد (شناسه: $candidateId، شاخه: ${candidate?.isolatedBranchName ?: "isolated"}) ")
            append("همراه با اسنپ‌شات بازگشت (${candidate?.rollbackSnapshotId ?: "snap"}). ")
            append("ادغام در نسخه اصلی تا اجرای تست‌ها و تأیید صریح شما قفل می‌ماند.")
        }
        return AssistantTurnRecord(
            turnId = "at-${UUID.randomUUID().toString().take(8)}",
            userText = userText,
            intent = FounderIntentType.SELF_IMPROVEMENT,
            assistantReplyFa = replyFa,
            assistantReplyEn = "Created isolated self-improvement candidate $candidateId with rollback snapshot.",
            missionStatus = GuidedMissionStatus.NEEDS_APPROVAL,
            personaUsed = AfrinaPersona.BUILDER_ENGINEER,
            createdCandidateId = candidateId,
            isVoiceInput = isVoiceInput,
            timestampEpochMs = now,
        )
    }

    private suspend fun handleSensitiveMergeOrRelease(
        userText: String,
        repoOwner: String,
        repoName: String,
        isVoiceInput: Boolean,
        now: Long,
    ): AssistantTurnRecord {
        return when (val decision = gitHubAdapter.requestMergeOrReleaseAction(repoOwner, repoName, "main")) {
            is GatewayExecutionDecision.AwaitingFounderApproval -> AssistantTurnRecord(
                turnId = "at-${UUID.randomUUID().toString().take(8)}",
                userText = userText,
                intent = FounderIntentType.SENSITIVE_MERGE_OR_RELEASE,
                assistantReplyFa = decision.reasonFa,
                assistantReplyEn = decision.reasonEn,
                missionStatus = GuidedMissionStatus.NEEDS_APPROVAL,
                personaUsed = AfrinaPersona.GUARDIAN_SENTINEL,
                pendingApprovalId = decision.approval.approvalId,
                isVoiceInput = isVoiceInput,
                timestampEpochMs = now,
            )

            is GatewayExecutionDecision.Denied -> AssistantTurnRecord(
                turnId = "at-${UUID.randomUUID().toString().take(8)}",
                userText = userText,
                intent = FounderIntentType.SENSITIVE_MERGE_OR_RELEASE,
                assistantReplyFa = decision.reasonFa,
                assistantReplyEn = decision.reasonEn,
                missionStatus = GuidedMissionStatus.NEEDS_FOUNDER_ACTION,
                personaUsed = AfrinaPersona.GUARDIAN_SENTINEL,
                isVoiceInput = isVoiceInput,
                timestampEpochMs = now,
            )

            is GatewayExecutionDecision.Allowed -> AssistantTurnRecord(
                turnId = "at-${UUID.randomUUID().toString().take(8)}",
                userText = userText,
                intent = FounderIntentType.SENSITIVE_MERGE_OR_RELEASE,
                assistantReplyFa = decision.reasonFa,
                assistantReplyEn = decision.reasonEn,
                missionStatus = GuidedMissionStatus.SUCCEEDED,
                personaUsed = AfrinaPersona.GUARDIAN_SENTINEL,
                isVoiceInput = isVoiceInput,
                timestampEpochMs = now,
            )
        }
    }

    private fun handleServiceDiagnostics(
        userText: String,
        isVoiceInput: Boolean,
        now: Long,
    ): AssistantTurnRecord {
        val list = diagnosticsAdapter.runFullDiagnostics()
        val linesFa = list.joinToString("\n") { d ->
            val icon = when (d.status) {
                CapabilityVerificationStatus.IMPLEMENTED_AND_VERIFIED -> "✓"
                CapabilityVerificationStatus.IMPLEMENTED_NOT_VERIFIED -> "◔"
                CapabilityVerificationStatus.PARTIALLY_IMPLEMENTED -> "◐"
                CapabilityVerificationStatus.BLOCKED_BY_PERMISSION -> "🔒"
                CapabilityVerificationStatus.BLOCKED_BY_MISSING_SERVICE -> "⚠"
                CapabilityVerificationStatus.NOT_IMPLEMENTED -> "—"
            }
            "$icon ${d.service.displayNameFa}: ${d.status.labelFa} — ${d.evidenceFa}"
        }
        return AssistantTurnRecord(
            turnId = "at-${UUID.randomUUID().toString().take(8)}",
            userText = userText,
            intent = FounderIntentType.SERVICE_DIAGNOSTICS,
            assistantReplyFa = "وضعیت واقعی سرویس‌ها (بدون شبیه‌سازی متصل‌بودن):\n$linesFa",
            assistantReplyEn = "Completed honest diagnostic sweep across ${list.size} external/device services.",
            missionStatus = GuidedMissionStatus.SUCCEEDED,
            personaUsed = AfrinaPersona.GUARDIAN_SENTINEL,
            isVoiceInput = isVoiceInput,
            timestampEpochMs = now,
        )
    }

    private suspend fun handleMemoryQueryOrSave(
        userText: String,
        isVoiceInput: Boolean,
        now: Long,
    ): AssistantTurnRecord {
        val isSave = "به خاطر بسپار" in userText || "ثبت کن" in userText || "ذخیره کن" in userText
        return if (isSave) {
            val content = userText
                .replace("به خاطر بسپار", "")
                .replace("ثبت کن", "")
                .trim()
                .ifBlank { userText }
            val result = memoryBridge?.recordAndPersist(
                layer = MemoryLayer.LONG_TERM_SEMANTIC_PREFERENCE,
                contentSummary = content,
                sourcePersona = AfrinaPersona.COMPANION_EMPATHY,
                sourceKind = MemorySourceKind.OWNER_DIRECT,
                preferenceKey = "founder-note",
                ownerDirect = true,
            )
            val contradictionNote = if (result != null && result.second.isNotEmpty()) {
                " (توجه: ${result.second.size} یادداشت مشابه قبلی هم در حافظه هست که قابل بازبینی است.)"
            } else {
                ""
            }
            AssistantTurnRecord(
                turnId = "at-${UUID.randomUUID().toString().take(8)}",
                userText = userText,
                intent = FounderIntentType.MEMORY_SEARCH_OR_SAVE,
                assistantReplyFa = "در حافظه بلندمدت مشترک ثبت و ذخیره شد: «$content»$contradictionNote",
                assistantReplyEn = "Saved to persistent long-term shared memory.",
                missionStatus = GuidedMissionStatus.SUCCEEDED,
                personaUsed = AfrinaPersona.COMPANION_EMPATHY,
                isVoiceInput = isVoiceInput,
                timestampEpochMs = now,
            )
        } else {
            val query = userText
                .replace("حافظه", "")
                .replace("یادآوری", "")
                .trim()
            val hits = memoryBridge?.search(query, includeSensitive = false).orEmpty()
            val replyFa = if (hits.isEmpty()) {
                "موردی در حافظه مشترک یافت نشد."
            } else {
                "موارد یافت‌شده در حافظه مشترک:\n" + hits.take(4).joinToString("\n") { "• ${it.contentSummary}" }
            }
            AssistantTurnRecord(
                turnId = "at-${UUID.randomUUID().toString().take(8)}",
                userText = userText,
                intent = FounderIntentType.MEMORY_SEARCH_OR_SAVE,
                assistantReplyFa = replyFa,
                assistantReplyEn = "Searched shared memory (${hits.size} results).",
                missionStatus = GuidedMissionStatus.SUCCEEDED,
                personaUsed = AfrinaPersona.COMPANION_EMPATHY,
                isVoiceInput = isVoiceInput,
                timestampEpochMs = now,
            )
        }
    }

    private suspend fun handleGeneralDialogue(
        userText: String,
        isVoiceInput: Boolean,
        now: Long,
    ): AssistantTurnRecord {
        val persona = AfrinaPersona.COMPANION_EMPATHY
        val recentTurns = stateFlow.value.conversationTurns.take(3)
        val contextualPrompt = if (recentTurns.isEmpty()) {
            userText
        } else {
            val historyBlock = recentTurns.reversed().joinToString("\n") { t ->
                "Founder: ${t.userText}\nAFRINA: ${t.assistantReplyFa.take(120)}"
            }
            "$historyBlock\nFounder: $userText"
        }
        val outcome = personaRepository.interactWithPersona(
            persona = persona,
            taskTitle = "Founder Executive Query",
            prompt = contextualPrompt,
            dataClassification = DataClassification.PROJECT_CODE,
            explicitSensitiveDataAuthorized = false,
            allowLocalOpenWeight = true,
        )
        val (en, fa) = when (outcome) {
            is com.example.afrina.core.model.AiRouteOutcome.Success -> outcome.outputEn to outcome.outputFa
            is com.example.afrina.core.model.AiRouteOutcome.PaidApprovalRequired -> outcome.proposal.reasonEn to outcome.proposal.reasonFa
            is com.example.afrina.core.model.AiRouteOutcome.PrivacyAuthorizationRequired -> outcome.messageEn to outcome.messageFa
            is com.example.afrina.core.model.AiRouteOutcome.PausedQuotaOrProviderUnavailable -> outcome.messageEn to outcome.messageFa
        }
        return AssistantTurnRecord(
            turnId = "at-${UUID.randomUUID().toString().take(8)}",
            userText = userText,
            intent = FounderIntentType.GENERAL_DIALOGUE,
            assistantReplyFa = fa,
            assistantReplyEn = en,
            missionStatus = GuidedMissionStatus.SUCCEEDED,
            personaUsed = persona,
            isVoiceInput = isVoiceInput,
            timestampEpochMs = now,
        )
    }

    suspend fun computeDynamicNextStep(
        diagnostics: List<ExternalServiceDiagnostic>,
    ): GuidedNextStepRecommendation {
        val gwSnap = gateway.currentSnapshot()
        val agentApprovals = agentRepository.observeApprovals().first().filter { it.status == ApprovalStatus.PENDING }
        val projects = projectRepository.observeProjects().first()
        val tasks = projectRepository.observeTasks().first()
        val openCritical = tasks.firstOrNull { it.status != TaskStatus.DONE && it.priority == TaskPriority.CRITICAL }
        val failedBuild = pipelineRepository.observeBuilds().first().firstOrNull { it.status == PipelineStatus.FAILED }
        val candidatesAwaitingApproval = strategicRepository.observeCandidates().first()
            .filter { it.status == EngineeringCandidateStatus.AWAITING_OWNER_APPROVAL.name }

        return when {
            !gwSnap.founderPasscodeConfigured -> GuidedNextStepRecommendation(
                headlineFa = "قدم پیشنهادی: تنظیم قفل امنیتی بنیان‌گذار",
                explanationFa = "برای اینکه عملیات حساس (سطح ۲ و ۳) با امنیت کامل فقط با اجازه شما انجام شود، یک رمز امنیتی در تنظیمات تعیین کنید.",
                suggestedActionLabelFa = "بررسی وضعیت سرویس‌ها",
                suggestedCommandText = "وضعیت سرویس‌ها و اتصالات را بررسی کن",
                status = GuidedMissionStatus.NEEDS_FOUNDER_ACTION,
            )

            gwSnap.pendingApprovals.isNotEmpty() || agentApprovals.isNotEmpty() || candidatesAwaitingApproval.isNotEmpty() -> {
                val totalPending = gwSnap.pendingApprovals.size + agentApprovals.size + candidatesAwaitingApproval.size
                GuidedNextStepRecommendation(
                    headlineFa = "قدم پیشنهادی: بررسی $totalPending درخواست در انتظار تأیید",
                    explanationFa = "یک یا چند عملیات حساس تا اجازه صریح شما متوقف مانده‌اند. می‌توانید همین‌جا آن‌ها را تأیید یا رد کنید.",
                    suggestedActionLabelFa = "وضعیت پروژه‌ها",
                    suggestedCommandText = "وضعیت پروژه‌های من را بررسی کن",
                    status = GuidedMissionStatus.NEEDS_APPROVAL,
                )
            }

            failedBuild != null -> GuidedNextStepRecommendation(
                headlineFa = "قدم پیشنهادی: بررسی خطای ساخت ${failedBuild.projectName}",
                explanationFa = "آخرین پایپ‌لاین ساخت ناموفق بوده است. می‌توانید از آفرینا بخواهید علت خطا را تحلیل کند.",
                suggestedActionLabelFa = "تحلیل خطای ساخت",
                suggestedCommandText = "خطای ساخت و مخزن گیت‌هاب را بررسی کن",
                status = GuidedMissionStatus.NEEDS_FURTHER_REVIEW,
            )

            diagnostics.firstOrNull { it.service == ExternalServiceKind.GITHUB_API }?.status == CapabilityVerificationStatus.BLOCKED_BY_PERMISSION -> GuidedNextStepRecommendation(
                headlineFa = "قدم پیشنهادی: اتصال اختیاری توکن گیت‌هاب برای تحلیل زنده مخزن",
                explanationFa = "در حال حاضر ${projects.size} پروژه محلی آماده است. اگر می‌خواهید آفرینا مخزن گیت‌هاب و ساخت APK را آنلاین بررسی کند، توکن گیت‌هاب را در تنظیمات ذخیره کنید.",
                suggestedActionLabelFa = "بررسی پروژه‌های فعلی",
                suggestedCommandText = "وضعیت پروژه‌های من را بررسی کن",
                status = GuidedMissionStatus.READY_TO_START,
            )

            openCritical != null -> GuidedNextStepRecommendation(
                headlineFa = "قدم پیشنهادی: پیگیری تسک حیاتی «${openCritical.titleFa}»",
                explanationFa = "یک تسک با اولویت بحرانی هنوز باز است. می‌توانید از دستیار بخواهید برنامه اصلاح را در شاخه ایزوله آماده کند.",
                suggestedActionLabelFa = "پیشنهاد بهبود ایزوله",
                suggestedCommandText = "پیشنهاد بهبود در شاخه ایزوله بساز",
                status = GuidedMissionStatus.READY_TO_START,
            )

            else -> GuidedNextStepRecommendation(
                headlineFa = "همه بخش‌های پایه پایدار است",
                explanationFa = "پروژه‌ها و محافظ‌های امنیتی فعال‌اند. با زدن دکمه میکروفون می‌توانید دستور جدید بدهید یا گزارش مخزن را بخوانید.",
                suggestedActionLabelFa = "گزارش پروژه‌ها",
                suggestedCommandText = "وضعیت پروژه‌های من را بررسی کن",
                status = GuidedMissionStatus.SUCCEEDED,
            )
        }
    }

    private fun buildWarmConciseGreeting(
        founderName: String,
        recommendation: GuidedNextStepRecommendation,
    ): String =
        "سلام $founderName عزیز؛ هسته آفرینا آماده است. الان برای چه کمکی آماده‌ام؟ ${recommendation.headlineFa}."

    private fun addOrUpdateMission(mission: GuidedMissionRecord) {
        val current = stateFlow.value.activeMissions.filterNot { it.missionId == mission.missionId }
        stateFlow.value = stateFlow.value.copy(
            activeMissions = (listOf(mission) + current).take(8)
        )
    }

    private suspend fun handleEmergencyStop(
        userText: String,
        isVoiceInput: Boolean,
        now: Long,
    ): AssistantTurnRecord {
        val ctrl = emergencyControl ?: return AssistantTurnRecord(
            turnId = "at-${UUID.randomUUID().toString().take(8)}",
            userText = userText,
            intent = FounderIntentType.EMERGENCY_STOP_PUBLISHING,
            assistantReplyFa = "کنترل اضطراری پیکربندی نشده است.",
            assistantReplyEn = "Emergency control not configured.",
            missionStatus = GuidedMissionStatus.FAILED,
            personaUsed = AfrinaPersona.GUARDIAN_SENTINEL,
            timestampEpochMs = now,
        )
        val actor = uaps?.currentFounderActor() ?: com.example.afrina.core.authority.UapsActorContext.FounderActor(null)
        val res = ctrl.stopAllPublishing(actor, reason = userText)
        val replyFa = res.fold(
            onSuccess = { rep -> "توقف اضطراری اعمال شد: ${rep.cancelledJobIds.size} کار متوقف و ${rep.stoppedSocialItemIds.size} قلم سوشال متوقف شد." },
            onFailure = { err -> err.message ?: "خطا در توقف اضطراری" },
        )
        return AssistantTurnRecord(
            turnId = "at-${UUID.randomUUID().toString().take(8)}",
            userText = userText,
            intent = FounderIntentType.EMERGENCY_STOP_PUBLISHING,
            assistantReplyFa = replyFa,
            assistantReplyEn = "Emergency stop publishing executed.",
            missionStatus = GuidedMissionStatus.SUCCEEDED,
            personaUsed = AfrinaPersona.GUARDIAN_SENTINEL,
            isVoiceInput = isVoiceInput,
            timestampEpochMs = now,
        )
    }

    private suspend fun handleCreateReelOrStory(
        userText: String,
        isVoiceInput: Boolean,
        now: Long,
    ): AssistantTurnRecord {
        val factory = contentFactoryEngine ?: return AssistantTurnRecord(
            turnId = "at-${UUID.randomUUID().toString().take(8)}",
            userText = userText,
            intent = FounderIntentType.CREATE_REEL_OR_STORY,
            assistantReplyFa = "کارخانه محتوا پیکربندی نشده است.",
            assistantReplyEn = "Content Factory not configured.",
            missionStatus = GuidedMissionStatus.FAILED,
            personaUsed = AfrinaPersona.BUILDER_ENGINEER,
            timestampEpochMs = now,
        )
        val actor = uaps?.currentFounderActor() ?: com.example.afrina.core.authority.UapsActorContext.FounderActor(null)
        val res = factory.createFromVoiceOrTextCommand(
            actor = actor,
            targetTenantId = "founder-primary",
            rawCommand = userText,
            isVoiceInput = isVoiceInput,
        )
        val replyFa = res.fold(
            onSuccess = { job -> "محتوای «${job.title}» ساخته شد (${job.deliverableType.displayNameFa}). زیرنویس SRT آماده است." },
            onFailure = { err -> err.message ?: "خطا در ساخت محتوا" },
        )
        return AssistantTurnRecord(
            turnId = "at-${UUID.randomUUID().toString().take(8)}",
            userText = userText,
            intent = FounderIntentType.CREATE_REEL_OR_STORY,
            assistantReplyFa = replyFa,
            assistantReplyEn = "Created content job from voice/text command.",
            missionStatus = GuidedMissionStatus.SUCCEEDED,
            personaUsed = AfrinaPersona.BUILDER_ENGINEER,
            isVoiceInput = isVoiceInput,
            timestampEpochMs = now,
        )
    }

    companion object {
        const val DEFAULT_REPO_OWNER = "siavashstara-art"
        const val DEFAULT_REPO_NAME = "My-first-engin-video-maker-with-ai-"
    }
}
