package com.example.afrina.feature.social

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.afrina.core.authority.EmergencyControlCenter
import com.example.afrina.core.authority.EmergencyControlState
import com.example.afrina.core.authority.SocialPlatform
import com.example.afrina.core.authority.UniversalAuthoritySystem
import com.example.afrina.core.factory.AfrinaContentFactoryEngine
import com.example.afrina.core.factory.ContentDeliverableType
import com.example.afrina.core.factory.ContentFactoryJob
import com.example.afrina.core.factory.LicensedMediaAssetRecord
import com.example.afrina.core.factory.MediaDiscoveryBatchResult
import com.example.afrina.core.factory.ProductionMode
import com.example.afrina.core.social.AfrinaSocialHubEngine
import com.example.afrina.core.social.PublishingMode
import com.example.afrina.core.social.SocialAccountProfile
import com.example.afrina.core.social.SocialContentItem
import com.example.afrina.core.social.SocialPublishState
import com.example.afrina.core.voice.AndroidSpeechToTextEngine
import com.example.afrina.core.voice.AndroidTextToSpeechOutputPort
import com.example.afrina.core.voice.MicrophonePermissionState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class SocialAndFactoryUiState(
    val selectedTab: Int = 0,
    val deliverableType: ContentDeliverableType = ContentDeliverableType.REEL,
    val productionMode: ProductionMode = ProductionMode.PURE_AI_GENERATION,
    val publishingMode: PublishingMode = PublishingMode.APPROVAL,
    val targetPlatform: SocialPlatform = SocialPlatform.INSTAGRAM,
    val commandInput: String = "",
    val selectedPhotoUris: List<String> = emptyList(),
    val isVoiceListening: Boolean = false,
    val livePartialTranscript: String = "",
    val micPermissionGranted: Boolean = false,
    val isProcessing: Boolean = false,
    val feedbackMessage: String? = null,
    val jobs: List<ContentFactoryJob> = emptyList(),
    val assets: List<LicensedMediaAssetRecord> = emptyList(),
    val socialAccounts: List<SocialAccountProfile> = emptyList(),
    val socialItems: List<SocialContentItem> = emptyList(),
    val emergencyState: EmergencyControlState = EmergencyControlState(),
    val clientGrants: List<com.example.afrina.core.authority.ClientDelegatedGrant> = emptyList(),
    val auditRecords: List<com.example.afrina.core.authority.UniversalAuditRecord> = emptyList(),
    val mediaDiscoveryResult: MediaDiscoveryBatchResult? = null,
    val isVocalRecording: Boolean = false,
    val activeRecordingJobId: String? = null,
    val musicCopyrightAudit: com.example.afrina.core.factory.MusicCopyrightAudit? = null,
)

class SocialAndFactoryViewModel(
    private val contentFactoryEngine: AfrinaContentFactoryEngine,
    private val socialHubEngine: AfrinaSocialHubEngine,
    private val uaps: UniversalAuthoritySystem,
    private val emergencyControl: EmergencyControlCenter,
    private val ttsOutputPort: AndroidTextToSpeechOutputPort,
    private val sttEngine: AndroidSpeechToTextEngine,
    context: android.content.Context? = null,
) : ViewModel() {

    val vocalRecorder = context?.let { com.example.afrina.core.factory.CreatorVocalRecorder(it) }

    private val selectedTabFlow = MutableStateFlow(0)
    private val deliverableFlow = MutableStateFlow(ContentDeliverableType.REEL)
    private val productionModeFlow = MutableStateFlow(ProductionMode.PURE_AI_GENERATION)
    private val publishingModeFlow = MutableStateFlow(PublishingMode.APPROVAL)
    private val platformFlow = MutableStateFlow(SocialPlatform.INSTAGRAM)
    private val photoUrisFlow = MutableStateFlow<List<String>>(emptyList())
    private val processingFlow = MutableStateFlow(false)
    private val feedbackFlow = MutableStateFlow<String?>(null)
    private val micGrantedFlow = MutableStateFlow(false)
    private val discoveryResultFlow = MutableStateFlow<MediaDiscoveryBatchResult?>(null)
    private val vocalRecordingFlow = MutableStateFlow(false)
    private val activeRecordingJobIdFlow = MutableStateFlow<String?>(null)
    private val musicCopyrightAuditFlow = MutableStateFlow<com.example.afrina.core.factory.MusicCopyrightAudit?>(null)

    init {
        viewModelScope.launch {
            contentFactoryEngine.hydrateFromDatabase()
            socialHubEngine.hydrateFromDatabase()
            uaps.hydrateFromDatabase()
        }
    }

    val uiState: StateFlow<SocialAndFactoryUiState> = combine(
        selectedTabFlow,
        deliverableFlow,
        productionModeFlow,
        publishingModeFlow,
        platformFlow,
        photoUrisFlow,
        processingFlow,
        feedbackFlow,
        micGrantedFlow,
        discoveryResultFlow,
        contentFactoryEngine.observeJobs(),
        contentFactoryEngine.observeAssets(),
        socialHubEngine.observeAllAccountsRaw(),
        socialHubEngine.observeAllContentRaw(),
        emergencyControl.observeState(),
        uaps.observeClientGrants(),
        uaps.observeUniversalAudits(),
        sttEngine.livePartialFlow,
        vocalRecordingFlow,
        activeRecordingJobIdFlow,
        musicCopyrightAuditFlow,
    ) { args ->
        val tab = args[0] as Int
        val del = args[1] as ContentDeliverableType
        val pMode = args[2] as ProductionMode
        val pubMode = args[3] as PublishingMode
        val plt = args[4] as SocialPlatform
        val uris = args[5] as List<String>
        val proc = args[6] as Boolean
        val fdb = args[7] as String?
        val mic = args[8] as Boolean
        val disc = args[9] as MediaDiscoveryBatchResult?
        val jobs = args[10] as List<ContentFactoryJob>
        val assets = args[11] as List<LicensedMediaAssetRecord>
        val accounts = args[12] as List<SocialAccountProfile>
        val items = args[13] as List<SocialContentItem>
        val emg = args[14] as EmergencyControlState
        val grants = args[15] as List<com.example.afrina.core.authority.ClientDelegatedGrant>
        val audits = args[16] as List<com.example.afrina.core.authority.UniversalAuditRecord>
        val partial = args[17] as com.example.afrina.core.voice.SpeechRecognitionPartial?
        val vocalActive = args[18] as Boolean
        val recJobId = args[19] as String?
        val musicAudit = args[20] as com.example.afrina.core.factory.MusicCopyrightAudit?

        SocialAndFactoryUiState(
            selectedTab = tab,
            deliverableType = del,
            productionMode = pMode,
            publishingMode = pubMode,
            targetPlatform = plt,
            selectedPhotoUris = uris,
            isProcessing = proc,
            feedbackMessage = fdb,
            micPermissionGranted = mic,
            mediaDiscoveryResult = disc,
            jobs = jobs,
            assets = assets,
            socialAccounts = accounts,
            socialItems = items,
            emergencyState = emg,
            clientGrants = grants,
            auditRecords = audits,
            livePartialTranscript = partial?.text.orEmpty(),
            isVoiceListening = partial != null,
            isVocalRecording = vocalActive,
            activeRecordingJobId = recJobId,
            musicCopyrightAudit = musicAudit,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = SocialAndFactoryUiState(),
    )

    fun selectTab(index: Int) {
        selectedTabFlow.value = index
    }

    fun selectDeliverableType(type: ContentDeliverableType) {
        deliverableFlow.value = type
        platformFlow.value = type.defaultPlatform
    }

    fun selectProductionMode(mode: ProductionMode) {
        productionModeFlow.value = mode
    }

    fun selectPublishingMode(mode: PublishingMode) {
        publishingModeFlow.value = mode
    }

    fun selectPlatform(platform: SocialPlatform) {
        platformFlow.value = platform
    }

    fun setSelectedPhotoUris(uris: List<Uri>) {
        photoUrisFlow.value = uris.map { it.toString() }
    }

    fun dismissFeedback() {
        feedbackFlow.value = null
    }

    fun setMicrophonePermission(granted: Boolean) {
        micGrantedFlow.value = granted
    }

    fun startVoiceRecording() {
        viewModelScope.launch {
            sttEngine.beginStream("fa-IR")
        }
    }

    fun stopVoiceAndSubmit(transcriptOverride: String?, rawCommand: String) {
        viewModelScope.launch {
            runCatching { sttEngine.finalizeUtterance("stt-session") }
            val text = transcriptOverride?.trim()?.takeIf { it.isNotBlank() }
                ?: sttEngine.livePartialFlow.value?.text?.trim()
                ?: rawCommand.trim()
            if (text.isNotBlank()) {
                createContentFromCommand(text, isVoice = true)
            }
        }
    }

    fun createContentFromCommand(commandText: String, isVoice: Boolean = false) {
        if (commandText.isBlank()) return
        viewModelScope.launch {
            processingFlow.value = true
            feedbackFlow.value = null
            val actor = uaps.currentFounderActor()
            val res = contentFactoryEngine.createFromVoiceOrTextCommand(
                actor = actor,
                targetTenantId = "founder-primary",
                rawCommand = commandText,
                explicitDeliverableType = deliverableFlow.value,
                explicitPlatform = platformFlow.value,
                explicitProductionMode = productionModeFlow.value,
                localImageUriStrings = photoUrisFlow.value,
                publishingMode = publishingModeFlow.value,
                isVoiceInput = isVoice,
            )
            processingFlow.value = false
            feedbackFlow.value = res.fold(
                onSuccess = { job -> "محتوای «${job.title}» با موفقیت ساخته شد (${job.deliverableType.displayNameFa})." },
                onFailure = { err -> err.message ?: "خطا در ساخت محتوا" },
            )
        }
    }

    fun exportJobMp4(jobId: String) {
        viewModelScope.launch {
            processingFlow.value = true
            val actor = uaps.currentFounderActor()
            val res = contentFactoryEngine.exportJobToLocalMp4(actor, jobId, photoUrisFlow.value)
            processingFlow.value = false
            feedbackFlow.value = res.fold(
                onSuccess = { "فایل MP4 720p با موفقیت رندر شد." },
                onFailure = { err -> err.message ?: "خطا در رندر ویدیو" },
            )
        }
    }

    fun stageJobToSocial(jobId: String, accountId: String) {
        viewModelScope.launch {
            processingFlow.value = true
            val actor = uaps.currentFounderActor()
            val res = contentFactoryEngine.stageJobToSocialHub(
                actor = actor,
                jobId = jobId,
                accountId = accountId,
                publishingMode = publishingModeFlow.value,
            )
            processingFlow.value = false
            feedbackFlow.value = res.fold(
                onSuccess = { item -> "محتوا به سوشال هاب منتقل شد (وضعیت: ${item.publishState.name})." },
                onFailure = { err -> err.message ?: "خطا در انتقال به سوشال هاب" },
            )
        }
    }

    fun searchMedia(source: com.example.afrina.core.factory.AssetSourceKind, query: String) {
        viewModelScope.launch {
            processingFlow.value = true
            val actor = uaps.currentFounderActor()
            val res = contentFactoryEngine.searchExternalLicensedMedia(
                actor = actor,
                targetTenantId = "founder-primary",
                source = source,
                query = query,
            )
            processingFlow.value = false
            res.onSuccess { batch ->
                discoveryResultFlow.value = batch
                feedbackFlow.value = "${batch.assets.size} دارایی رسانه‌ای از منبع یافت شد."
            }.onFailure { err ->
                feedbackFlow.value = err.message ?: "خطا در جستجوی رسانه"
            }
        }
    }

    fun connectSocialAccount(platform: SocialPlatform, handle: String, secret: String, isPro: Boolean) {
        viewModelScope.launch {
            processingFlow.value = true
            val actor = uaps.currentFounderActor()
            val res = socialHubEngine.connectAccount(
                actor = actor,
                targetTenantId = "founder-primary",
                platform = platform,
                accountHandle = handle,
                displayName = handle,
                externalAccountId = "ext-${handle.hashCode()}",
                rawSecretCredential = secret,
                isProfessionalOrChannel = isPro,
            )
            processingFlow.value = false
            feedbackFlow.value = res.fold(
                onSuccess = { "حساب با موفقیت متصل شد." },
                onFailure = { err -> err.message ?: "خطا در اتصال حساب" },
            )
        }
    }

    fun approveSocialItem(itemId: String, approved: Boolean) {
        viewModelScope.launch {
            val actor = uaps.currentFounderActor()
            socialHubEngine.approveContentItem(actor, itemId, approved)
        }
    }

    fun publishSocialItem(itemId: String) {
        viewModelScope.launch {
            processingFlow.value = true
            val actor = uaps.currentFounderActor()
            val res = socialHubEngine.publishContentItem(actor, itemId)
            processingFlow.value = false
            feedbackFlow.value = res.fold(
                onSuccess = { "محتوا با موفقیت در پلتفرم منتشر شد." },
                onFailure = { err -> err.message ?: "خطا در انتشار محتوا" },
            )
        }
    }

    fun triggerEmergencyStop() {
        viewModelScope.launch {
            val actor = uaps.currentFounderActor()
            val res = emergencyControl.stopAllPublishing(actor, reason = "توقف اضطراری توسط بنیان‌گذار از استودیو")
            feedbackFlow.value = res.fold(
                onSuccess = { rep -> "توقف اضطراری اعمال شد: ${rep.cancelledJobIds.size} کار متوقف شد." },
                onFailure = { err -> err.message ?: "خطا در توقف اضطراری" },
            )
        }
    }

    fun resumeWorkflows() {
        viewModelScope.launch {
            val actor = uaps.currentFounderActor()
            emergencyControl.resumePublishingWorkflows(actor)
            feedbackFlow.value = "جریان‌های انتشار و اتوماسیون ازسرگیری شدند."
        }
    }
}
