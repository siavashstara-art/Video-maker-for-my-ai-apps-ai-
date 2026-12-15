package com.example.afrina.feature.dashboard

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.afrina.core.assistant.FounderAssistantState
import com.example.afrina.core.assistant.FounderExecutiveAssistant
import com.example.afrina.core.data.local.EngineeringCandidateEntity
import com.example.afrina.core.domain.AgentRepository
import com.example.afrina.core.domain.NotificationRepository
import com.example.afrina.core.domain.PipelineRepository
import com.example.afrina.core.domain.ProjectRepository
import com.example.afrina.core.domain.VoiceConversationRepository
import com.example.afrina.core.gateway.ExecutionPermissionLevel
import com.example.afrina.core.gateway.FounderExecutionGateway
import com.example.afrina.core.gateway.GatewayActionRequest
import com.example.afrina.core.gateway.GatewayExecutionDecision
import com.example.afrina.core.gateway.GatewayScopes
import com.example.afrina.core.gateway.GatewayStateSnapshot
import com.example.afrina.core.model.AfrinaPersona
import com.example.afrina.core.model.AfrinaProject
import com.example.afrina.core.model.AgentActivity
import com.example.afrina.core.model.AgentRole
import com.example.afrina.core.model.ApprovalRequest
import com.example.afrina.core.model.ApprovalStatus
import com.example.afrina.core.model.BuildPipelineRun
import com.example.afrina.core.model.CloudNotification
import com.example.afrina.core.model.DeploymentRecord
import com.example.afrina.core.model.DevTask
import com.example.afrina.core.model.GitHubRepoConnection
import com.example.afrina.core.model.SystemHealthSnapshot
import com.example.afrina.core.model.TaskStatus
import com.example.afrina.core.persona.TenantScope
import com.example.afrina.core.strategy.StrategicGovernanceRepository
import com.example.afrina.core.voice.AndroidSpeechToTextEngine
import com.example.afrina.core.voice.AndroidTextToSpeechOutputPort
import com.example.afrina.core.voice.ConversationAudioState
import com.example.afrina.core.voice.MicrophonePermissionState
import com.example.afrina.core.voice.VoiceConversationSnapshot
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class DashboardUiState(
    val projects: List<AfrinaProject> = emptyList(),
    val tasks: List<DevTask> = emptyList(),
    val activities: List<AgentActivity> = emptyList(),
    val pendingApprovals: List<ApprovalRequest> = emptyList(),
    val githubConnections: List<GitHubRepoConnection> = emptyList(),
    val latestBuilds: List<BuildPipelineRun> = emptyList(),
    val latestDeployments: List<DeploymentRecord> = emptyList(),
    val systemHealth: SystemHealthSnapshot? = null,
    val unreadNotificationsCount: Int = 0,
    val notifications: List<CloudNotification> = emptyList(),
    val assistantState: FounderAssistantState = FounderAssistantState(),
    val gatewaySnapshot: GatewayStateSnapshot = GatewayStateSnapshot(),
    val voiceSnapshot: VoiceConversationSnapshot? = null,
    val livePartialTranscript: String = "",
    val isVoiceListening: Boolean = false,
    val isTtsPlaying: Boolean = false,
    val microphonePermissionGranted: Boolean = false,
    val sttAvailableOnDevice: Boolean = false,
    val ttsAvailableOnDevice: Boolean = false,
    val lastVoiceErrorFa: String? = null,
    val lastAuthFeedbackFa: String? = null,
    val engineeringCandidates: List<EngineeringCandidateEntity> = emptyList(),
)

class DashboardViewModel(
    private val projectRepository: ProjectRepository,
    private val agentRepository: AgentRepository,
    private val pipelineRepository: PipelineRepository,
    private val notificationRepository: NotificationRepository,
    private val founderExecutiveAssistant: FounderExecutiveAssistant? = null,
    private val founderExecutionGateway: FounderExecutionGateway? = null,
    private val voiceConversationRepository: VoiceConversationRepository? = null,
    private val androidSpeechToTextEngine: AndroidSpeechToTextEngine? = null,
    private val androidTextToSpeechOutputPort: AndroidTextToSpeechOutputPort? = null,
    private val strategicGovernanceRepository: StrategicGovernanceRepository? = null,
) : ViewModel() {

    private val micPermissionGrantedFlow = MutableStateFlow(false)
    private val voiceErrorFlow = MutableStateFlow<String?>(null)
    private val authFeedbackFlow = MutableStateFlow<String?>(null)

    private val coreStreams = combine(
        projectRepository.observeProjects(),
        projectRepository.observeTasks(),
        agentRepository.observeActivities(),
        agentRepository.observeApprovals(),
    ) { projects, tasks, activities, approvals ->
        Quad(projects, tasks, activities, approvals)
    }

    private val opsStreams = combine(
        pipelineRepository.observeGitHubConnections(),
        pipelineRepository.observeBuilds(),
        pipelineRepository.observeDeployments(),
        pipelineRepository.observeSystemHealth(),
        notificationRepository.observeNotifications(),
    ) { repos, builds, deployments, health, notifications ->
        Quint(repos, builds, deployments, health, notifications)
    }

    private val assistantFlow = founderExecutiveAssistant?.observeState()
        ?: MutableStateFlow(FounderAssistantState())
    private val gatewayFlow = founderExecutionGateway?.observeSnapshot()
        ?: MutableStateFlow(GatewayStateSnapshot())
    private val voiceFlow = voiceConversationRepository?.observeVoiceSnapshot(TenantScope.MasterOwner)
        ?: flowOf(null)
    private val partialFlow = androidSpeechToTextEngine?.livePartialFlow ?: MutableStateFlow(null)
    private val ttsPlayingFlow = androidTextToSpeechOutputPort?.isPlaying ?: MutableStateFlow(false)
    private val candidatesFlow = strategicGovernanceRepository?.observeCandidates() ?: flowOf(emptyList())

    private val executiveStreams = combine(
        assistantFlow,
        gatewayFlow,
        voiceFlow,
        partialFlow,
        ttsPlayingFlow,
    ) { assistant, gateway, voice, partial, ttsPlaying ->
        Quint(assistant, gateway, voice, partial, ttsPlaying)
    }

    private val localControlStreams = combine(
        micPermissionGrantedFlow,
        voiceErrorFlow,
        authFeedbackFlow,
        candidatesFlow,
    ) { micGranted, voiceErr, authFeedback, candidates ->
        Quad(micGranted, voiceErr, authFeedback, candidates)
    }

    val uiState: StateFlow<DashboardUiState> = combine(
        coreStreams,
        opsStreams,
        executiveStreams,
        localControlStreams,
    ) { core, ops, exec, ctrl ->
        val pending = core.fourth.filter { it.status == ApprovalStatus.PENDING }
        val voiceSnap = exec.third
        val isListening = voiceSnap?.audioState == ConversationAudioState.LISTENING
        val isTtsSpeaking = exec.fifth || voiceSnap?.audioState == ConversationAudioState.SPEAKING
        DashboardUiState(
            projects = core.first,
            tasks = core.second,
            activities = core.third,
            pendingApprovals = pending,
            githubConnections = ops.first,
            latestBuilds = ops.second,
            latestDeployments = ops.third,
            systemHealth = ops.fourth,
            unreadNotificationsCount = ops.fifth.count { !it.isRead },
            notifications = ops.fifth,
            assistantState = exec.first,
            gatewaySnapshot = exec.second,
            voiceSnapshot = voiceSnap,
            livePartialTranscript = exec.fourth?.text.orEmpty(),
            isVoiceListening = isListening,
            isTtsPlaying = isTtsSpeaking,
            microphonePermissionGranted = ctrl.first ||
                voiceSnap?.permissionState == MicrophonePermissionState.GRANTED,
            sttAvailableOnDevice = androidSpeechToTextEngine?.isConfigured == true,
            ttsAvailableOnDevice = androidTextToSpeechOutputPort?.isSynthesisEngineConfigured == true,
            lastVoiceErrorFa = ctrl.second,
            lastAuthFeedbackFa = ctrl.third,
            engineeringCandidates = ctrl.fourth,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = DashboardUiState(),
    )

    fun onMicrophonePermissionChanged(granted: Boolean) {
        micPermissionGrantedFlow.value = granted
        viewModelScope.launch {
            voiceConversationRepository?.setMicrophonePermission(
                tenantScope = TenantScope.MasterOwner,
                permissionState = if (granted) {
                    MicrophonePermissionState.GRANTED
                } else {
                    MicrophonePermissionState.DENIED
                },
            )
            if (!granted) {
                voiceErrorFlow.value = "دسترسی میکروفون داده نشد؛ می‌توانید از ورودی متنی استفاده کنید."
            } else {
                voiceErrorFlow.value = null
            }
        }
    }

    fun startVoiceListening() {
        viewModelScope.launch {
            voiceErrorFlow.value = null
            val res = voiceConversationRepository?.startVoiceListening(
                tenantScope = TenantScope.MasterOwner,
                persona = AfrinaPersona.COMPANION_EMPATHY,
                localeTag = "fa-IR",
            )
            res?.onFailure { err ->
                voiceErrorFlow.value = err.message ?: "شروع ضبط صدا با خطا مواجه شد."
            }
        }
    }

    fun stopAndSubmitVoice(editedTranscript: String? = null) {
        viewModelScope.launch {
            voiceErrorFlow.value = null
            val manual = editedTranscript?.trim()?.takeIf { it.isNotBlank() }
            if (manual != null) {
                voiceConversationRepository?.interruptSpeakingPersona(
                    tenantScope = TenantScope.MasterOwner,
                    resumeListening = false,
                    reason = "Submitting edited transcript",
                )
                founderExecutiveAssistant?.handleFounderRequest(
                    rawText = manual,
                    isVoiceInput = true,
                    speakResponseAloud = true,
                )
                return@launch
            }

            val sttRes = voiceConversationRepository?.completeVoiceUtterance(
                tenantScope = TenantScope.MasterOwner,
                persona = AfrinaPersona.COMPANION_EMPATHY,
                localeTag = "fa-IR",
                transcriptOverride = null,
            )
            sttRes?.fold(
                onSuccess = { turn ->
                    val spokenText = turn.userInputSummary.takeIf { it.isNotBlank() }
                    if (spokenText != null) {
                        founderExecutiveAssistant?.handleFounderRequest(
                            rawText = spokenText,
                            isVoiceInput = true,
                            speakResponseAloud = true,
                        )
                    }
                },
                onFailure = { err ->
                    val partial = androidSpeechToTextEngine?.livePartialFlow?.value?.text?.trim().orEmpty()
                    if (partial.isNotBlank()) {
                        founderExecutiveAssistant?.handleFounderRequest(
                            rawText = partial,
                            isVoiceInput = true,
                            speakResponseAloud = true,
                        )
                    } else {
                        voiceErrorFlow.value = err.message ?: "متنی از صدا دریافت نشد."
                    }
                },
            )
        }
    }

    fun interruptSpeech() {
        viewModelScope.launch {
            androidTextToSpeechOutputPort?.interruptPlayback()
            voiceConversationRepository?.interruptSpeakingPersona(
                tenantScope = TenantScope.MasterOwner,
                resumeListening = false,
                reason = "Founder clicked Barge-In stop speech button",
            )
        }
    }

    fun submitTextCommand(text: String, speakAloud: Boolean = false) {
        if (text.isBlank()) return
        viewModelScope.launch {
            voiceErrorFlow.value = null
            founderExecutiveAssistant?.handleFounderRequest(
                rawText = text,
                isVoiceInput = false,
                speakResponseAloud = speakAloud,
            )
        }
    }

    fun askWhatNext() {
        submitTextCommand("الان باید چه کار کنم؟", speakAloud = false)
    }

    fun configureAndUnlockFounder(passcode: String) {
        if (passcode.isBlank()) return
        viewModelScope.launch {
            val gw = founderExecutionGateway ?: return@launch
            val cfg = gw.configureFounderPasscode(passcode)
            if (cfg.isFailure) {
                authFeedbackFlow.value = cfg.exceptionOrNull()?.message
                return@launch
            }
            val auth = gw.authenticateWithFounderPasscode(passcode)
            authFeedbackFlow.value = auth.fold(
                onSuccess = { "رمز امنیتی ثبت و نشست بنیان‌گذار تأیید شد." },
                onFailure = { it.message ?: "خطا در تأیید نشست" },
            )
            founderExecutiveAssistant?.initializeAndRefreshGreeting()
        }
    }

    fun unlockFounderSession(passcode: String) {
        if (passcode.isBlank()) return
        viewModelScope.launch {
            val gw = founderExecutionGateway ?: return@launch
            val auth = gw.authenticateWithFounderPasscode(passcode)
            authFeedbackFlow.value = auth.fold(
                onSuccess = { "هویت بنیان‌گذار با توکن امضاشده تأیید شد." },
                onFailure = { it.message ?: "رمز بنیان‌گذار نادرست است." },
            )
            founderExecutiveAssistant?.initializeAndRefreshGreeting()
        }
    }

    fun revokeFounderSession() {
        viewModelScope.launch {
            founderExecutionGateway?.revokeActiveSession("Founder locked session from Home")
            authFeedbackFlow.value = "نشست بنیان‌گذار قفل و توکن فعلی ابطال شد."
            founderExecutiveAssistant?.initializeAndRefreshGreeting()
        }
    }

    fun resolveGatewayApproval(approvalId: String, approved: Boolean) {
        viewModelScope.launch {
            val res = founderExecutionGateway?.resolveApproval(approvalId, approved)
            res?.fold(
                onSuccess = { rec ->
                    authFeedbackFlow.value = "وضعیت درخواست $approvalId: ${rec.status.name}"
                },
                onFailure = { err ->
                    authFeedbackFlow.value = err.message
                },
            )
            founderExecutiveAssistant?.initializeAndRefreshGreeting()
        }
    }

    fun resolveAgentApproval(approvalId: String, approved: Boolean) {
        viewModelScope.launch {
            agentRepository.resolveApproval(approvalId, approved)
            founderExecutiveAssistant?.initializeAndRefreshGreeting()
        }
    }

    fun activateCandidateWithFounderGate(candidateId: String) {
        viewModelScope.launch {
            val gw = founderExecutionGateway ?: return@launch
            val repo = strategicGovernanceRepository ?: return@launch
            val gate = gw.evaluateAction(
                GatewayActionRequest(
                    actionName = "engineering.activate_candidate",
                    targetResource = candidateId,
                    level = ExecutionPermissionLevel.LEVEL_3_FOUNDER_APPROVAL,
                    requiredScope = GatewayScopes.GITHUB_MERGE_RELEASE,
                    agentRole = AgentRole.DEPLOYMENT_ASSISTANT,
                    summaryEn = "Activate isolated engineering candidate $candidateId",
                    summaryFa = "فعال‌سازی و ادغام ارتقای ایزوله $candidateId",
                )
            )
            when (gate) {
                is GatewayExecutionDecision.Allowed -> {
                    val res = repo.activateCandidate(candidateId, ownerApproved = true)
                    authFeedbackFlow.value = res.fold(
                        onSuccess = { "ارتقای $candidateId با اسنپ‌شات بازگشت فعال شد." },
                        onFailure = { it.message ?: "فعال‌سازی مسدود شد" },
                    )
                }
                is GatewayExecutionDecision.AwaitingFounderApproval -> {
                    authFeedbackFlow.value = gate.reasonFa
                }
                is GatewayExecutionDecision.Denied -> {
                    authFeedbackFlow.value = gate.reasonFa
                }
            }
            founderExecutiveAssistant?.initializeAndRefreshGreeting()
        }
    }

    fun rollbackCandidate(candidateId: String) {
        viewModelScope.launch {
            val res = strategicGovernanceRepository?.rollbackCandidate(candidateId)
            authFeedbackFlow.value = res?.fold(
                onSuccess = { "نسخه به اسنپ‌شات بازگشت $candidateId برگردانده شد." },
                onFailure = { it.message },
            )
            founderExecutiveAssistant?.initializeAndRefreshGreeting()
        }
    }

    fun cancelActiveMission(missionId: String) {
        founderExecutiveAssistant?.cancelMission(missionId)
    }

    fun refreshAssistantAndDiagnostics() {
        viewModelScope.launch {
            founderExecutiveAssistant?.initializeAndRefreshGreeting()
        }
    }

    fun toggleTaskCompletion(task: DevTask) {
        viewModelScope.launch {
            val next = if (task.status == TaskStatus.DONE) TaskStatus.OPEN else TaskStatus.DONE
            projectRepository.updateTaskStatus(task.id, next)
        }
    }

    fun markNotificationsRead() {
        viewModelScope.launch {
            notificationRepository.markAllRead()
        }
    }

    private data class Quad<A, B, C, D>(val first: A, val second: B, val third: C, val fourth: D)
    private data class Quint<A, B, C, D, E>(
        val first: A,
        val second: B,
        val third: C,
        val fourth: D,
        val fifth: E,
    )
}
