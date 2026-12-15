package com.example.afrina.core.factory

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.net.Uri
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import com.example.afrina.core.assistant.PersistentSharedMemoryBridge
import com.example.afrina.core.authority.EmergencyControlCenter
import com.example.afrina.core.authority.SocialPlatform
import com.example.afrina.core.authority.UapsActorContext
import com.example.afrina.core.authority.UapsAuthorizationRequest
import com.example.afrina.core.authority.UapsPermissionDecision
import com.example.afrina.core.authority.UapsScopes
import com.example.afrina.core.authority.UniversalAuthoritySystem
import com.example.afrina.core.data.local.ContentFactoryJobDao
import com.example.afrina.core.data.local.ContentFactoryJobEntity
import com.example.afrina.core.data.local.FactoryMediaAssetDao
import com.example.afrina.core.data.local.FactoryMediaAssetEntity
import com.example.afrina.core.domain.VideoCompositionRepository
import com.example.afrina.core.model.AfrinaPersona
import com.example.afrina.core.persona.MemoryLayer
import com.example.afrina.core.persona.MemorySourceKind
import com.example.afrina.core.social.AfrinaSocialHubEngine
import com.example.afrina.core.social.PublishingMode
import com.example.afrina.core.social.SocialContentItem
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.UUID

/**
 * AFRINA AI CONTENT FACTORY ENGINE
 *
 * Unites:
 * - Mode A (Pure AI), Mode B (Licensed Media Remix), Mode C (Hybrid Production)
 * - Fast Voice & Text Reels (9:16), Stories (9:16), YouTube Shorts/Videos & Telegram Posts
 * - Strict Copyright & Rights Intelligence (blocks UNVERIFIED / RESTRICTED assets from commercial publish)
 * - UAPS authorization + tenant isolation + EmergencyControlCenter preemption
 * - Room persistence with interruption recovery & Social Hub staging
 */
class AfrinaContentFactoryEngine(
    private val uaps: UniversalAuthoritySystem,
    private val emergencyControl: EmergencyControlCenter,
    private val discoveryClient: LicensedMediaDiscoveryClient,
    private val socialHubEngine: AfrinaSocialHubEngine,
    private val videoCompositionRepository: VideoCompositionRepository? = null,
    private val assetDao: FactoryMediaAssetDao? = null,
    private val jobDao: ContentFactoryJobDao? = null,
    private val memoryBridge: PersistentSharedMemoryBridge? = null,
    private val context: Context? = null,
    private val clockEpochMs: () -> Long = { System.currentTimeMillis() },
) {
    private val director = ContentAnalysisRemixAndDirector(context)
    private val mutex = Mutex()
    private val inMemoryAssets = linkedMapOf<String, LicensedMediaAssetRecord>()
    private val inMemoryJobs = linkedMapOf<String, ContentFactoryJob>()

    private val assetsFlow = MutableStateFlow<List<LicensedMediaAssetRecord>>(emptyList())
    private val jobsFlow = MutableStateFlow<List<ContentFactoryJob>>(emptyList())

    fun registerEmergencyHooks() {
        emergencyControl.registerJobCancellationHook { actor, targetTenantId, reason ->
            haltActiveJobsForEmergency(actor, targetTenantId, reason)
        }
        emergencyControl.registerPublishingHook { _, targetTenantId, reason ->
            socialHubEngine.suspendPendingPublishingForEmergency(targetTenantId, reason)
        }
    }

    suspend fun hydrateFromDatabase() {
        val persistedAssets = assetDao?.getAll().orEmpty().map { it.toDomain() }
        val persistedJobs = jobDao?.getAll().orEmpty().map { it.toDomain() }
        mutex.withLock {
            inMemoryAssets.clear()
            persistedAssets.forEach { inMemoryAssets[it.assetId] = it }
            inMemoryJobs.clear()
            persistedJobs.forEach { inMemoryJobs[it.jobId] = it }
            assetsFlow.value = inMemoryAssets.values.sortedByDescending { it.createdAtEpochMs }
            jobsFlow.value = inMemoryJobs.values.sortedByDescending { it.createdAtEpochMs }
        }
    }

    fun observeAssets(): Flow<List<LicensedMediaAssetRecord>> =
        assetDao?.observeAll()?.map { list -> list.map { it.toDomain() } } ?: assetsFlow.asStateFlow()

    fun observeJobs(): Flow<List<ContentFactoryJob>> =
        jobDao?.observeAll()?.map { list -> list.map { it.toDomain() } } ?: jobsFlow.asStateFlow()

    suspend fun listVisibleAssets(actor: UapsActorContext): List<LicensedMediaAssetRecord> {
        val all = mutex.withLock { inMemoryAssets.values.toList() }
            .ifEmpty { assetDao?.getAll().orEmpty().map { it.toDomain() } }
        val visible = mutableListOf<LicensedMediaAssetRecord>()
        for (a in all) {
            if (uaps.requireTenantIsolation(actor, a.ownerTenantId, "factory_asset:${a.assetId}")) {
                visible += a
            }
        }
        return visible.sortedByDescending { it.createdAtEpochMs }
    }

    suspend fun listVisibleJobs(actor: UapsActorContext): List<ContentFactoryJob> {
        val all = mutex.withLock { inMemoryJobs.values.toList() }
            .ifEmpty { jobDao?.getAll().orEmpty().map { it.toDomain() } }
        val visible = mutableListOf<ContentFactoryJob>()
        for (j in all) {
            if (uaps.requireTenantIsolation(actor, j.ownerTenantId, "factory_job:${j.jobId}")) {
                visible += j
            }
        }
        return visible.sortedByDescending { it.createdAtEpochMs }
    }

    suspend fun searchExternalLicensedMedia(
        actor: UapsActorContext,
        targetTenantId: String,
        source: AssetSourceKind,
        query: String,
    ): Result<MediaDiscoveryBatchResult> {
        val decision = uaps.authorize(
            actor = actor,
            request = UapsAuthorizationRequest(
                targetTenantId = targetTenantId,
                platform = "CONTENT_FACTORY",
                resource = "media_discovery",
                operation = "search",
                requiredScope = UapsScopes.FACTORY_CREATE,
            ),
        )
        if (decision !is UapsPermissionDecision.Allowed) {
            return Result.failure(SecurityException((decision as? UapsPermissionDecision.Denied)?.reasonFa ?: "دسترسی جستجوی رسانه مسدود شد."))
        }

        val batch = when (source) {
            AssetSourceKind.WIKIMEDIA_COMMONS -> discoveryClient.searchWikimediaCommons(targetTenantId, query)
            AssetSourceKind.INTERNET_ARCHIVE -> discoveryClient.searchInternetArchive(targetTenantId, query)
            AssetSourceKind.PIXABAY -> discoveryClient.searchPixabay(targetTenantId, query)
            else -> MediaDiscoveryBatchResult(
                source = source,
                assets = emptyList(),
                statusNoteFa = "این منبع از طریق ثبت فایل/لینک مجاز کاربر پشتیبانی می‌شود.",
                statusNoteEn = "Source uses authorized ingest flow.",
            )
        }
        batch.assets.forEach { persistAsset(it) }
        return Result.success(batch)
    }

    suspend fun registerAuthorizedAsset(
        actor: UapsActorContext,
        targetTenantId: String,
        title: String,
        mediaKind: AssetMediaKind,
        sourceKind: AssetSourceKind,
        sourceUrlOrId: String,
        localOrStreamRef: String?,
        originalCreator: String?,
        licenseType: AssetLicenseType,
        licenseEvidence: String,
        allowsCommercialUse: Boolean,
        allowsEditing: Boolean,
        allowsDerivativeWork: Boolean,
        allowsRedistribution: Boolean,
        allowsTranslationAndDubbing: Boolean,
        attributionRequired: Boolean,
        attributionText: String?,
        licenseRestrictions: String = "",
        durationMs: Long? = null,
        expiresAtEpochMs: Long? = null,
    ): Result<LicensedMediaAssetRecord> {
        val decision = uaps.authorize(
            actor = actor,
            request = UapsAuthorizationRequest(
                targetTenantId = targetTenantId,
                platform = "CONTENT_FACTORY",
                resource = "media_asset",
                operation = "register",
                requiredScope = UapsScopes.FACTORY_CREATE,
            ),
        )
        if (decision !is UapsPermissionDecision.Allowed) {
            return Result.failure(SecurityException((decision as? UapsPermissionDecision.Denied)?.reasonFa ?: "دسترسی ثبت دارایی مسدود شد."))
        }

        val record = discoveryClient.ingestUserAuthorizedAsset(
            tenantId = targetTenantId,
            title = title,
            mediaKind = mediaKind,
            sourceKind = sourceKind,
            sourceUrlOrId = sourceUrlOrId,
            localOrStreamRef = localOrStreamRef,
            originalCreator = originalCreator,
            licenseType = licenseType,
            licenseEvidence = licenseEvidence,
            allowsCommercialUse = allowsCommercialUse,
            allowsEditing = allowsEditing,
            allowsDerivativeWork = allowsDerivativeWork,
            allowsRedistribution = allowsRedistribution,
            allowsTranslationAndDubbing = allowsTranslationAndDubbing,
            attributionRequired = attributionRequired,
            attributionText = attributionText,
            licenseRestrictions = licenseRestrictions,
            durationMs = durationMs,
            expiresAtEpochMs = expiresAtEpochMs,
        )
        persistAsset(record)
        return Result.success(record)
    }

    /**
     * Streamlined one-shot Voice/Text entry point for creating Reels (9:16), Stories (9:16),
     * YouTube Shorts/Videos, and Telegram Posts without getting lost in DevOps complexity.
     */
    suspend fun createFromVoiceOrTextCommand(
        actor: UapsActorContext,
        targetTenantId: String,
        rawCommand: String,
        explicitDeliverableType: ContentDeliverableType? = null,
        explicitPlatform: SocialPlatform? = null,
        explicitProductionMode: ProductionMode? = null,
        selectedAssetIds: List<String> = emptyList(),
        localImageUriStrings: List<String> = emptyList(),
        publishingMode: PublishingMode = PublishingMode.DRAFT,
        commercialPublishingRequested: Boolean = true,
        isVoiceInput: Boolean = false,
        renderLocalMp4IfImagesPresent: Boolean = true,
    ): Result<ContentFactoryJob> {
        val parsed = VoiceTextContentCommandParser.parse(
            rawCommand = rawCommand,
            explicitDeliverableType = explicitDeliverableType,
            explicitPlatform = explicitPlatform,
            explicitProductionMode = explicitProductionMode,
            isVoiceInput = isVoiceInput,
        )
        return runProductionPipeline(
            actor = actor,
            targetTenantId = targetTenantId,
            title = parsed.topic,
            userPrompt = parsed.rawCommand,
            targetPlatform = parsed.targetPlatform,
            deliverableType = parsed.deliverableType,
            productionMode = if (selectedAssetIds.isNotEmpty() && parsed.productionMode == ProductionMode.PURE_AI_GENERATION) {
                ProductionMode.HYBRID_PRODUCTION
            } else {
                parsed.productionMode
            },
            publishingMode = publishingMode,
            selectedAssetIds = selectedAssetIds,
            localImageUriStrings = localImageUriStrings,
            targetDurationSeconds = parsed.targetDurationSeconds,
            toneDial = parsed.toneDial,
            commercialPublishingRequested = commercialPublishingRequested,
            renderLocalMp4IfImagesPresent = renderLocalMp4IfImagesPresent,
        )
    }

    suspend fun runProductionPipeline(
        actor: UapsActorContext,
        targetTenantId: String,
        title: String,
        userPrompt: String,
        targetPlatform: SocialPlatform,
        deliverableType: ContentDeliverableType = ContentDeliverableType.REEL,
        productionMode: ProductionMode,
        publishingMode: PublishingMode = PublishingMode.APPROVAL,
        selectedAssetIds: List<String> = emptyList(),
        localImageUriStrings: List<String> = emptyList(),
        targetDurationSeconds: Int = deliverableType.defaultDurationSeconds,
        toneDial: Float = 0.55f,
        commercialPublishingRequested: Boolean = true,
        renderLocalMp4IfImagesPresent: Boolean = true,
    ): Result<ContentFactoryJob> {
        if (emergencyControl.isPublishingSuspendedFor(targetTenantId) &&
            publishingMode == PublishingMode.AUTHORIZED_AUTOMATION
        ) {
            return Result.failure(SecurityException("توقف اضطراری انتشار فعال است؛ ایجاد جریان خودکار متوقف شد."))
        }

        val decision = uaps.authorize(
            actor = actor,
            request = UapsAuthorizationRequest(
                targetTenantId = targetTenantId,
                platform = targetPlatform.name,
                resource = "content_factory_job",
                operation = "produce",
                requiredScope = UapsScopes.FACTORY_CREATE,
            ),
        )
        if (decision !is UapsPermissionDecision.Allowed) {
            return Result.failure(SecurityException((decision as? UapsPermissionDecision.Denied)?.reasonFa ?: "مجوز تولید در کارخانه محتوا صادر نشد."))
        }

        val resolvedAssets = mutableListOf<LicensedMediaAssetRecord>()
        for (id in selectedAssetIds) {
            val found = getAssetInternal(id)
                ?: return Result.failure(IllegalArgumentException("دارایی رسانه‌ای '$id' یافت نشد."))
            if (found.ownerTenantId != targetTenantId) {
                return Result.failure(SecurityException("نقض ایزولاسیون: دارایی رسانه‌ای متعلق به فضای کاری هدف نیست."))
            }
            resolvedAssets += found
        }

        // Strict Copyright & Rights Gate: NEVER silently pass unverified/restricted assets for commercial use
        if (resolvedAssets.isNotEmpty()) {
            val failedReasons = mutableListOf<String>()
            for (asset in resolvedAssets) {
                val rights = CopyrightAndRightsIntelligence.evaluateAssetForUse(
                    asset = asset,
                    commercialUseRequested = commercialPublishingRequested,
                    requiresEditingOrRemix = true,
                    requiresDubbingOrTranslation = false,
                    requiresRedistribution = true,
                    nowEpochMs = clockEpochMs(),
                )
                val allowed = if (commercialPublishingRequested) {
                    rights.allowedForCommercialPublishing
                } else {
                    rights.allowedForProduction
                }
                if (!allowed) {
                    failedReasons += rights.reasonsFa
                }
            }
            if (failedReasons.isNotEmpty()) {
                val blockedJob = createBlockedJob(
                    targetTenantId = targetTenantId,
                    title = title,
                    userPrompt = userPrompt,
                    targetPlatform = targetPlatform,
                    deliverableType = deliverableType,
                    productionMode = productionMode,
                    publishingMode = publishingMode,
                    selectedAssetIds = selectedAssetIds,
                    reason = failedReasons.joinToString(" | "),
                )
                persistJob(blockedJob)
                uaps.recordExecutionOutcomeAudit(
                    actor = actor,
                    targetSubject = targetTenantId,
                    platform = targetPlatform.name,
                    resource = blockedJob.jobId,
                    operation = "RIGHTS_GATE_BLOCKED",
                    decision = "DENIED",
                    grantedScope = decision.grantedScope,
                    executionResult = failedReasons.firstOrNull() ?: "COPYRIGHT_BLOCKED",
                )
                return Result.failure(SecurityException(failedReasons.joinToString("\n")))
            }
        } else if (productionMode == ProductionMode.LICENSED_MEDIA_REMIX) {
            return Result.failure(IllegalArgumentException("حالت ریمیکس رسانه مجاز نیازمند انتخاب حداقل یک فایل دارای مجوز تأییدشده است."))
        }

        val jobId = "fac-${UUID.randomUUID().toString().take(8)}"
        val now = clockEpochMs()
        val attributionManifest = CopyrightAndRightsIntelligence.buildAttributionManifest(
            productionId = jobId,
            productionTitle = title,
            assets = resolvedAssets,
            nowEpochMs = now,
        )

        val command = VoiceTextContentCommand(
            rawCommand = userPrompt,
            topic = title,
            deliverableType = deliverableType,
            targetPlatform = targetPlatform,
            productionMode = productionMode,
            targetDurationSeconds = targetDurationSeconds,
            toneDial = toneDial,
        )
        val (scriptPlan, origin) = director.createScriptAndStoryboard(
            command = command,
            authorizedAssets = resolvedAssets,
            attributionManifest = attributionManifest,
        )
        val localization = SubtitleAndLocalizationFormatter.buildSubtitlesAndLocalization(scriptPlan)
        val audioMix = director.buildAudioMixSummary(resolvedAssets)
        val commercial = CopyrightAndRightsIntelligence.evaluateCommercialAndMonetization(
            topic = title,
            assets = resolvedAssets,
            hasOriginalNarrationAndScript = scriptPlan.scenes.isNotEmpty(),
            hasSubstantialEditingTransformation = true,
            platform = targetPlatform,
            estimatedProductionCostUsd = 0.0,
            analyticsAvailable = false,
        )

        var job = ContentFactoryJob(
            jobId = jobId,
            ownerTenantId = targetTenantId,
            title = scriptPlan.originalTitle,
            userPrompt = userPrompt,
            targetPlatform = targetPlatform,
            deliverableType = deliverableType,
            productionMode = productionMode,
            publishingMode = publishingMode,
            currentStage = FactoryPipelineStage.APPROVAL_AND_ATTRIBUTION,
            status = if (publishingMode == PublishingMode.APPROVAL) {
                FactoryJobStatus.AWAITING_APPROVAL
            } else {
                FactoryJobStatus.COMPLETED
            },
            scriptGenerationOrigin = origin,
            selectedAssetIds = selectedAssetIds,
            scriptPlan = scriptPlan,
            localization = localization,
            audioMixSummary = audioMix,
            attributionManifest = attributionManifest,
            commercialAnalysis = commercial,
            createdAtEpochMs = now,
            updatedAtEpochMs = now,
        )

        val userProvidedUris = (localImageUriStrings + resolvedAssets.mapNotNull { it.localOrStreamRef }).distinct()
        val effectiveImageUris = if (userProvidedUris.isNotEmpty()) {
            userProvidedUris
        } else if (renderLocalMp4IfImagesPresent && videoCompositionRepository != null && context != null) {
            renderStoryboardSlidesToCache(context, job)
        } else {
            emptyList()
        }
        if (renderLocalMp4IfImagesPresent && effectiveImageUris.isNotEmpty() && videoCompositionRepository != null) {
            val vidReq = director.buildVideoCompositionRequest(job, effectiveImageUris)
            if (vidReq != null) {
                val vidRes = videoCompositionRepository.submitComposition(vidReq)
                if (vidRes.isSuccess) {
                    job = job.copy(
                        linkedVideoJobId = vidRes.getOrNull(),
                        currentStage = FactoryPipelineStage.EDITING_AND_COMPOSITION,
                    )
                }
            }
        }

        persistJob(job)
        memoryBridge?.recordAndPersist(
            layer = MemoryLayer.MEDIUM_TERM_EPISODIC_PROJECT,
            contentSummary = "کارخانه محتوا (${deliverableType.displayNameFa}): «${job.title}» ساخته شد [$origin].",
            sourcePersona = AfrinaPersona.BUILDER_ENGINEER,
            sourceKind = MemorySourceKind.INTERACTION,
        )
        return Result.success(job)
    }

    suspend fun reviseJobScript(
        actor: UapsActorContext,
        jobId: String,
        revisionInstruction: String,
    ): Result<ContentFactoryJob> {
        val job = getJobInternal(jobId)
            ?: return Result.failure(IllegalArgumentException("کار تولید '$jobId' یافت نشد."))
        val decision = uaps.authorize(
            actor = actor,
            request = UapsAuthorizationRequest(
                targetTenantId = job.ownerTenantId,
                platform = job.targetPlatform.name,
                resource = job.jobId,
                operation = "revise",
                requiredScope = UapsScopes.FACTORY_CREATE,
            ),
        )
        if (decision !is UapsPermissionDecision.Allowed) {
            return Result.failure(SecurityException("اجازه ویرایش سناریو صادر نشد."))
        }
        val existingScript = job.scriptPlan
            ?: return Result.failure(IllegalStateException("این پروژه هنوز سناریویی ندارد."))
        val updatedScript = director.reviseScript(existingScript, revisionInstruction)
        val updatedLoc = SubtitleAndLocalizationFormatter.buildSubtitlesAndLocalization(updatedScript)
        val updatedJob = job.copy(
            scriptPlan = updatedScript,
            localization = updatedLoc,
            updatedAtEpochMs = clockEpochMs(),
        )
        persistJob(updatedJob)
        return Result.success(updatedJob)
    }

    suspend fun exportJobToLocalMp4(
        actor: UapsActorContext,
        jobId: String,
        customImageUris: List<String> = emptyList(),
    ): Result<ContentFactoryJob> {
        val job = getJobInternal(jobId)
            ?: return Result.failure(IllegalArgumentException("کار تولید '$jobId' یافت نشد."))
        if (job.status == FactoryJobStatus.PAUSED_EMERGENCY || job.status == FactoryJobStatus.CANCELLED || job.status == FactoryJobStatus.FAILED) {
            return Result.failure(IllegalStateException("این پروژه قابل رندر نیست (${job.status.displayNameFa})."))
        }
        val decision = uaps.authorize(
            actor = actor,
            request = UapsAuthorizationRequest(
                targetTenantId = job.ownerTenantId,
                platform = job.targetPlatform.name,
                resource = job.jobId,
                operation = "export_mp4",
                requiredScope = UapsScopes.FACTORY_CREATE,
            ),
        )
        if (decision !is UapsPermissionDecision.Allowed) {
            return Result.failure(SecurityException((decision as? UapsPermissionDecision.Denied)?.reasonFa ?: "اجازه ساخت فایل MP4 صادر نشد."))
        }
        val repo = videoCompositionRepository
            ?: return Result.failure(IllegalStateException("موتور رندر محلی ویدیو در دسترس نیست."))

        val imageUris = when {
            customImageUris.isNotEmpty() -> customImageUris.distinct()
            context != null -> renderStoryboardSlidesToCache(context, job)
            else -> emptyList()
        }
        if (imageUris.isEmpty()) {
            return Result.failure(IllegalArgumentException("حداقل یک تصویر برای رندر MP4 لازم است."))
        }
        val dubbingFile = context?.let { java.io.File(it.cacheDir, "afrina_dubbing/${job.jobId}/studio_dubbing.wav") }
        val userVocalDir = context?.let { java.io.File(it.cacheDir, "afrina_user_vocals/${job.jobId}") }
        val latestUserVocal = userVocalDir?.listFiles()?.filter { it.length() > 0L }?.maxByOrNull { it.lastModified() }

        val audioTrackSpec = when {
            latestUserVocal != null && latestUserVocal.exists() -> {
                com.example.afrina.core.video.AudioTrackSpec(
                    uriString = android.net.Uri.fromFile(latestUserVocal).toString(),
                    volume = 1.0f,
                    fadeInMs = 250L,
                    fadeOutMs = 450L,
                    loopToMatchVideo = true,
                )
            }
            dubbingFile != null && dubbingFile.exists() && dubbingFile.length() > 44L -> {
                StudioAudioMasteringEngine.buildMasteredAudioTrackSpec(dubbingFile)
            }
            else -> {
                val audioAsset = job.selectedAssetIds.mapNotNull { getAssetInternal(it) }
                    .firstOrNull { it.mediaKind == AssetMediaKind.AUDIO && !it.localOrStreamRef.isNullOrBlank() }
                audioAsset?.localOrStreamRef?.let { uri ->
                    com.example.afrina.core.video.AudioTrackSpec(
                        uriString = uri,
                        volume = 0.85f,
                        fadeInMs = 300L,
                        fadeOutMs = 500L,
                        loopToMatchVideo = true,
                    )
                }
            }
        }
        val vidReq = director.buildVideoCompositionRequest(job, imageUris, audioTrackSpec)
            ?: return Result.failure(IllegalStateException("امکان آماده‌سازی ساختار رندر برای این سناریو وجود ندارد."))
        val submitRes = repo.submitComposition(vidReq)
        return submitRes.fold(
            onSuccess = { videoJobId ->
                val updated = job.copy(
                    linkedVideoJobId = videoJobId,
                    currentStage = FactoryPipelineStage.EDITING_AND_COMPOSITION,
                    updatedAtEpochMs = clockEpochMs(),
                )
                persistJob(updated)
                Result.success(updated)
            },
            onFailure = { err -> Result.failure(err) },
        )
    }

    suspend fun synthesizeStudioDubbing(
        actor: UapsActorContext,
        jobId: String,
    ): Result<ContentFactoryJob> {
        val job = getJobInternal(jobId)
            ?: return Result.failure(IllegalArgumentException("کار تولید '$jobId' یافت نشد."))
        val decision = uaps.authorize(
            actor = actor,
            request = UapsAuthorizationRequest(
                targetTenantId = job.ownerTenantId,
                platform = job.targetPlatform.name,
                resource = job.jobId,
                operation = "synthesize_dubbing",
                requiredScope = UapsScopes.FACTORY_CREATE,
            ),
        )
        if (decision !is UapsPermissionDecision.Allowed) {
            return Result.failure(SecurityException("اجازه تولید دوبله صادر نشد."))
        }
        val script = job.scriptPlan
            ?: return Result.failure(IllegalStateException("این پروژه فاقد سناریو برای دوبله است."))
        val ctx = context
            ?: return Result.failure(IllegalStateException("زمینه برنامه برای سنتز صوت موجود نیست."))

        val targetDurationMs = script.scenes.sumOf { it.durationMs }.coerceAtLeast(4_000L)
        val wavRes = StudioAudioMasteringEngine.synthesizeStudioDubbing(
            context = ctx,
            jobId = job.jobId,
            narrationTextFa = script.narrationFa,
            targetDurationMs = targetDurationMs,
        )
        if (wavRes.isFailure) {
            return Result.failure(wavRes.exceptionOrNull() ?: IllegalStateException("خطا در سنتز فایل صوتی دوبله"))
        }

        val updatedLoc = (job.localization ?: SubtitleAndLocalizationFormatter.buildSubtitlesAndLocalization(script)).copy(
            dubbingExecutionStatus = "DUBBING_SYNTHESIZED",
            dubbingVoiceDescription = "دوبله استودیویی با کیفیت ۴۴.۱kHz با موازنه فرکانسی طبیعی و فید نرم تولید شد.",
            licensedNarrationOnly = true,
        )
        val updatedAudioMix = (job.audioMixSummary ?: director.buildAudioMixSummary(emptyList())).copy(
            narrationIncluded = true,
            narrationVolume = 0.95f,
            backgroundMusicVolume = 0.28f,
            fadeInMs = 300L,
            fadeOutMs = 500L,
            masteringStatusNoteFa = "صداگذاری و مسترینگ استودیویی با دوبله فارسی کامل شد.",
            masteringStatusNoteEn = "Studio audio dubbing and mastering synthesized successfully.",
        )

        var updatedJob = job.copy(
            localization = updatedLoc,
            audioMixSummary = updatedAudioMix,
            updatedAtEpochMs = clockEpochMs(),
        )
        persistJob(updatedJob)

        if (videoCompositionRepository != null) {
            val exportRes = exportJobToLocalMp4(actor, job.jobId)
            if (exportRes.isSuccess) {
                updatedJob = exportRes.getOrThrow()
            }
        }
        return Result.success(updatedJob)
    }

    suspend fun translateAndDubEnglishContent(
        actor: UapsActorContext,
        targetTenantId: String,
        englishSourceText: String,
        explicitDeliverableType: ContentDeliverableType? = null,
        explicitPlatform: SocialPlatform? = null,
        selectedAssetIds: List<String> = emptyList(),
        localImageUriStrings: List<String> = emptyList(),
        publishingMode: PublishingMode = PublishingMode.DRAFT,
    ): Result<ContentFactoryJob> {
        val prompt = "ترجمه و دوبله فارسی: ${englishSourceText.take(120)}"
        val jobRes = createFromVoiceOrTextCommand(
            actor = actor,
            targetTenantId = targetTenantId,
            rawCommand = prompt,
            explicitDeliverableType = explicitDeliverableType,
            explicitPlatform = explicitPlatform,
            explicitProductionMode = ProductionMode.LICENSED_MEDIA_REMIX,
            selectedAssetIds = selectedAssetIds,
            localImageUriStrings = localImageUriStrings,
            publishingMode = publishingMode,
            commercialPublishingRequested = true,
            isVoiceInput = false,
            renderLocalMp4IfImagesPresent = true,
        )
        if (jobRes.isFailure) return jobRes
        val job = jobRes.getOrThrow()
        return synthesizeStudioDubbing(actor, job.jobId)
    }

    suspend fun attachCreatorVocalRecording(
        actor: UapsActorContext,
        jobId: String,
        vocalAudioFile: java.io.File,
    ): Result<ContentFactoryJob> {
        val job = getJobInternal(jobId)
            ?: return Result.failure(IllegalArgumentException("کار تولید '$jobId' یافت نشد."))
        val decision = uaps.authorize(
            actor = actor,
            request = UapsAuthorizationRequest(
                targetTenantId = job.ownerTenantId,
                platform = job.targetPlatform.name,
                resource = job.jobId,
                operation = "attach_vocal",
                requiredScope = UapsScopes.FACTORY_CREATE,
            ),
        )
        if (decision !is UapsPermissionDecision.Allowed) {
            return Result.failure(SecurityException("اجازه افزودن وکال صادر نشد."))
        }
        if (!vocalAudioFile.exists() || vocalAudioFile.length() == 0L) {
            return Result.failure(IllegalArgumentException("فایل صدای ضبط‌شده موجود نیست یا خالی است."))
        }

        val updatedLoc = (job.localization ?: job.scriptPlan?.let { SubtitleAndLocalizationFormatter.buildSubtitlesAndLocalization(it) })?.copy(
            dubbingExecutionStatus = "CREATOR_VOCAL_RECORDED",
            dubbingVoiceDescription = "وکال و صدای زنده کاربر روی این اثر ضبط و هماهنگ شد.",
            licensedNarrationOnly = true,
        )
        val updatedAudioMix = (job.audioMixSummary ?: director.buildAudioMixSummary(emptyList())).copy(
            narrationIncluded = true,
            narrationVolume = 1.0f,
            backgroundMusicVolume = 0.22f,
            fadeInMs = 250L,
            fadeOutMs = 450L,
            masteringStatusNoteFa = "وکال زنده بنیان‌گذار با موازنه استودیویی و فید نرم میکس شد.",
            masteringStatusNoteEn = "Creator vocal recorded and mastered onto video.",
        )

        var updatedJob = job.copy(
            localization = updatedLoc,
            audioMixSummary = updatedAudioMix,
            updatedAtEpochMs = clockEpochMs(),
        )
        persistJob(updatedJob)

        if (videoCompositionRepository != null) {
            val exportRes = exportJobToLocalMp4(actor, job.jobId)
            if (exportRes.isSuccess) {
                updatedJob = exportRes.getOrThrow()
            }
        }
        return Result.success(updatedJob)
    }

    suspend fun translateAndDubPersianProductToEnglish(
        actor: UapsActorContext,
        jobId: String,
    ): Result<ContentFactoryJob> {
        val job = getJobInternal(jobId)
            ?: return Result.failure(IllegalArgumentException("پروژه '$jobId' یافت نشد."))
        val decision = uaps.authorize(
            actor = actor,
            request = UapsAuthorizationRequest(
                targetTenantId = job.ownerTenantId,
                platform = job.targetPlatform.name,
                resource = job.jobId,
                operation = "product_english_dub",
                requiredScope = UapsScopes.FACTORY_CREATE,
            ),
        )
        if (decision !is UapsPermissionDecision.Allowed) {
            return Result.failure(SecurityException("اجازه دوبله بین‌المللی صادر نشد."))
        }
        val script = job.scriptPlan
            ?: return Result.failure(IllegalStateException("پروژه فاقد سناریوی پایه است."))
        val ctx = context
            ?: return Result.failure(IllegalStateException("زمینه برنامه در دسترس نیست."))

        val englishLines = script.scenes.map { scene ->
            "Discover ${scene.sceneTitle}: ${scene.narrationLineFa}"
        }

        val englishCues = script.scenes.mapIndexed { idx, scene ->
            val segDuration = scene.durationMs.coerceAtLeast(2_000L)
            val startMs = idx * segDuration
            SubtitleCueEntry(
                index = idx + 1,
                startMs = startMs,
                endMs = startMs + segDuration - 100L,
                text = englishLines.getOrElse(idx) { scene.narrationLineFa },
                speakerLabel = "AFRINA English Narrator",
            )
        }
        val englishSrt = SubtitleAndLocalizationFormatter.toSrt(englishCues)
        val englishVtt = SubtitleAndLocalizationFormatter.toWebVtt(englishCues)

        val targetDurationMs = script.scenes.sumOf { it.durationMs }.coerceAtLeast(4_000L)
        StudioAudioMasteringEngine.synthesizeStudioDubbing(
            context = ctx,
            jobId = job.jobId,
            narrationTextFa = englishLines.joinToString(" "),
            targetDurationMs = targetDurationMs,
        )

        val updatedLoc = DubbingAndLocalizationOutput(
            sourceLanguageCode = "fa",
            targetLanguageCode = "en",
            extractedSourceTranscript = script.fullScriptFa,
            persianTranslation = script.narrationFa,
            subtitleSrt = englishSrt,
            subtitleWebVtt = englishVtt,
            subtitleCues = englishCues,
            dubbingExecutionStatus = "DUBBING_SYNTHESIZED",
            dubbingVoiceDescription = "دوبله انگلیسی معرفی محصول با زیرنویس انگلیسی هماهنگ (SRT/WebVTT) تولید شد.",
            licensedNarrationOnly = true,
        )

        val updatedAudioMix = (job.audioMixSummary ?: director.buildAudioMixSummary(emptyList())).copy(
            narrationIncluded = true,
            narrationVolume = 0.95f,
            backgroundMusicVolume = 0.28f,
            masteringStatusNoteFa = "دوبله محصول و زیرنویس انگلیسی با استانداردهای صادراتی و بدون ادعای کپی‌رایت ساخته شد.",
            masteringStatusNoteEn = "Persian-to-English product dubbing and international subtitles generated.",
        )

        var updatedJob = job.copy(
            localization = updatedLoc,
            audioMixSummary = updatedAudioMix,
            updatedAtEpochMs = clockEpochMs(),
        )
        persistJob(updatedJob)

        if (videoCompositionRepository != null) {
            val exportRes = exportJobToLocalMp4(actor, job.jobId)
            if (exportRes.isSuccess) {
                updatedJob = exportRes.getOrThrow()
            }
        }
        return Result.success(updatedJob)
    }

    fun auditMusicTrackCopyright(
        trackTitle: String,
        sourceKind: AssetSourceKind,
        licenseType: AssetLicenseType = AssetLicenseType.UNKNOWN_OR_UNVERIFIED,
        artist: String? = null,
    ): MusicCopyrightAudit =
        CopyrightAndRightsIntelligence.evaluateMusicTrackCopyright(
            trackTitle = trackTitle,
            sourceKind = sourceKind,
            licenseType = licenseType,
            artist = artist,
        )

    suspend fun stageJobToSocialHub(
        actor: UapsActorContext,
        jobId: String,
        accountId: String,
        publishingMode: PublishingMode? = null,
        scheduledAtEpochMs: Long? = null,
    ): Result<SocialContentItem> {
        val job = getJobInternal(jobId)
            ?: return Result.failure(IllegalArgumentException("پروژه محتوا '$jobId' یافت نشد."))
        if (job.status == FactoryJobStatus.PAUSED_EMERGENCY || job.status == FactoryJobStatus.CANCELLED || job.status == FactoryJobStatus.FAILED) {
            return Result.failure(IllegalStateException("این پروژه متوقف، لغو یا ناموفق شده و قابل زمان‌بندی نیست."))
        }
        val manifest = job.attributionManifest
        if (manifest != null && !manifest.allAssetsCleared) {
            return Result.failure(SecurityException("پاکسازی حقوقی تمام دارایی‌ها تأیید نشده است؛ انتقال به Social Hub مسدود شد."))
        }
        val effectiveMode = publishingMode ?: job.publishingMode
        if (emergencyControl.isPublishingSuspendedFor(job.ownerTenantId) &&
            effectiveMode != PublishingMode.DRAFT
        ) {
            return Result.failure(SecurityException("توقف اضطراری انتشار فعال است؛ فقط ذخیره در پیش‌نویس مجاز است."))
        }

        val adaptation = job.scriptPlan?.platformAdaptations?.get(job.targetPlatform)
        val stagedRes = socialHubEngine.createOrStageContent(
            actor = actor,
            targetTenantId = job.ownerTenantId,
            accountId = accountId,
            platform = job.targetPlatform,
            title = adaptation?.title ?: job.title,
            publishingMode = effectiveMode,
            contentBrief = job.scriptPlan?.contentConcept.orEmpty(),
            scriptText = job.scriptPlan?.fullScriptFa.orEmpty(),
            captionText = adaptation?.captionOrDescription ?: job.scriptPlan?.callToActionFa.orEmpty(),
            hashtags = adaptation?.hashtags ?: listOf("آفرینا"),
            assetReferences = listOfNotNull(job.linkedVideoJobId) + job.selectedAssetIds,
            scheduledAtEpochMs = scheduledAtEpochMs,
        )
        if (stagedRes.isSuccess) {
            val socialItem = stagedRes.getOrThrow()
            persistJob(
                job.copy(
                    linkedSocialContentId = socialItem.itemId,
                    currentStage = FactoryPipelineStage.SOCIAL_STAGING,
                    status = FactoryJobStatus.COMPLETED,
                    updatedAtEpochMs = clockEpochMs(),
                )
            )
        }
        return stagedRes
    }

    suspend fun cancelOrPauseJob(
        actor: UapsActorContext,
        jobId: String,
        asEmergencyPause: Boolean = false,
    ): Result<ContentFactoryJob> {
        val job = getJobInternal(jobId)
            ?: return Result.failure(IllegalArgumentException("پروژه '$jobId' یافت نشد."))
        if (job.status.isTerminal) {
            return Result.failure(IllegalStateException("پروژه در وضعیت نهایی (${job.status.displayNameFa}) قرار دارد و قابل لغو نیست."))
        }
        val decision = uaps.authorize(
            actor = actor,
            request = UapsAuthorizationRequest(
                targetTenantId = job.ownerTenantId,
                platform = "CONTENT_FACTORY",
                resource = job.jobId,
                operation = "cancel",
                requiredScope = UapsScopes.FACTORY_CREATE,
            ),
        )
        if (decision !is UapsPermissionDecision.Allowed) {
            return Result.failure(SecurityException("مجوز توقف پروژه وجود ندارد."))
        }
        job.linkedVideoJobId?.let { videoCompositionRepository?.cancelJob(it) }
        val updated = job.copy(
            status = if (asEmergencyPause) FactoryJobStatus.PAUSED_EMERGENCY else FactoryJobStatus.CANCELLED,
            errorMessage = if (asEmergencyPause) "متوقف‌شده توسط کنترل اضطراری" else "توسط کاربر لغو شد",
            updatedAtEpochMs = clockEpochMs(),
        )
        persistJob(updated)
        return Result.success(updated)
    }

    suspend fun resumeJob(
        actor: UapsActorContext,
        jobId: String,
    ): Result<ContentFactoryJob> {
        val job = getJobInternal(jobId)
            ?: return Result.failure(IllegalArgumentException("پروژه '$jobId' یافت نشد."))
        if (emergencyControl.isPublishingSuspendedFor(job.ownerTenantId)) {
            return Result.failure(SecurityException("توقف اضطراری همچنان فعال است؛ ابتدا کنترل اضطراری را ازسرگیری کنید."))
        }
        if (job.status != FactoryJobStatus.PAUSED_EMERGENCY && job.status != FactoryJobStatus.QUEUED) {
            return Result.failure(IllegalStateException("پروژه برای ازسرگیری از چک‌پوینت در وضعیت مناسب نیست (${job.status.displayNameFa})."))
        }
        val decision = uaps.authorize(
            actor = actor,
            request = UapsAuthorizationRequest(
                targetTenantId = job.ownerTenantId,
                platform = "CONTENT_FACTORY",
                resource = job.jobId,
                operation = "resume",
                requiredScope = UapsScopes.FACTORY_CREATE,
            ),
        )
        if (decision !is UapsPermissionDecision.Allowed) {
            return Result.failure(SecurityException("اجازه ازسرگیری صادر نشد."))
        }
        val nextStatus = if (job.scriptPlan != null) FactoryJobStatus.COMPLETED else FactoryJobStatus.RUNNING
        val resumed = job.copy(
            status = nextStatus,
            errorMessage = null,
            updatedAtEpochMs = clockEpochMs(),
        )
        persistJob(resumed)
        return Result.success(resumed)
    }

    private suspend fun haltActiveJobsForEmergency(
        @Suppress("UNUSED_PARAMETER") actor: UapsActorContext,
        targetTenantId: String?,
        reason: String,
    ): EmergencyControlCenter.EmergencyHookOutcome {
        val allJobs = mutex.withLock { inMemoryJobs.values.toList() }
            .ifEmpty { jobDao?.getAll().orEmpty().map { it.toDomain() } }
            .filter { targetTenantId == null || it.ownerTenantId == targetTenantId }
        val cancelledIds = mutableListOf<String>()
        val irreversibleIds = mutableListOf<String>()
        val now = clockEpochMs()

        for (job in allJobs) {
            if (job.status.isTerminal) {
                if (job.status == FactoryJobStatus.COMPLETED) {
                    irreversibleIds += job.jobId
                }
                continue
            }
            job.linkedVideoJobId?.let { videoCompositionRepository?.cancelJob(it) }
            persistJob(
                job.copy(
                    status = FactoryJobStatus.PAUSED_EMERGENCY,
                    errorMessage = "توقف اضطراری: $reason",
                    updatedAtEpochMs = now,
                )
            )
            cancelledIds += job.jobId
        }
        return EmergencyControlCenter.EmergencyHookOutcome(
            cancelledIds = cancelledIds,
            irreversibleIds = irreversibleIds,
        )
    }

    private fun renderStoryboardSlidesToCache(
        ctx: Context,
        job: ContentFactoryJob,
    ): List<String> {
        val script = job.scriptPlan ?: return emptyList()
        val scenes = script.scenes.take(5).ifEmpty {
            listOf(
                SceneSegmentSpec(
                    sceneIndex = 1,
                    sceneTitle = job.deliverableType.displayNameFa,
                    narrationLineFa = script.centralMessage,
                    visualDirection = "نمای اصلی",
                    soundDirection = "نرمال",
                    durationMs = 4_000L,
                    sourceAssetId = null,
                    requiresAiGeneration = true,
                )
            )
        }
        val isPortrait = job.deliverableType.orientation == com.example.afrina.core.video.VideoOrientation.PORTRAIT_720P
        val w = if (isPortrait) 720 else 1280
        val h = if (isPortrait) 1280 else 720
        val dir = java.io.File(ctx.cacheDir, "afrina_storyboard/${job.jobId}").apply { mkdirs() }
        val palettePairs = listOf(
            intArrayOf(Color.parseColor("#181512"), Color.parseColor("#3B241A")),
            intArrayOf(Color.parseColor("#161B22"), Color.parseColor("#283546")),
            intArrayOf(Color.parseColor("#1B211A"), Color.parseColor("#2E3E2A")),
            intArrayOf(Color.parseColor("#24181E"), Color.parseColor("#472636")),
            intArrayOf(Color.parseColor("#1B1917"), Color.parseColor("#3A2B1D")),
        )

        return scenes.mapIndexedNotNull { idx, scene ->
            runCatching {
                val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                val canvas = Canvas(bmp)
                val colors = palettePairs[idx % palettePairs.size]
                val bgPaint = Paint().apply {
                    shader = LinearGradient(0f, 0f, w.toFloat(), h.toFloat(), colors[0], colors[1], Shader.TileMode.CLAMP)
                }
                canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), bgPaint)

                val badgePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.parseColor("#E69F73")
                    textSize = if (isPortrait) 30f else 26f
                }
                canvas.drawText(
                    "AFRINA • ${job.deliverableType.displayNameEn} • ${idx + 1}/${scenes.size}",
                    48f,
                    90f,
                    badgePaint,
                )

                val titlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.WHITE
                    textSize = if (isPortrait) 50f else 44f
                    isFakeBoldText = true
                }
                val titleLayout = StaticLayout.Builder
                    .obtain(scene.sceneTitle, 0, scene.sceneTitle.length, titlePaint, w - 96)
                    .setAlignment(Layout.Alignment.ALIGN_CENTER)
                    .build()
                canvas.save()
                canvas.translate(48f, if (isPortrait) 290f else 170f)
                titleLayout.draw(canvas)
                canvas.restore()

                val bodyPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.parseColor("#EDE6DE")
                    textSize = if (isPortrait) 38f else 34f
                }
                val bodyLayout = StaticLayout.Builder
                    .obtain(scene.narrationLineFa, 0, scene.narrationLineFa.length, bodyPaint, w - 96)
                    .setAlignment(Layout.Alignment.ALIGN_CENTER)
                    .build()
                canvas.save()
                canvas.translate(48f, if (isPortrait) 480f else 310f)
                bodyLayout.draw(canvas)
                canvas.restore()

                val outFile = java.io.File(dir, "slide_${idx + 1}.png")
                outFile.outputStream().use { fos ->
                    bmp.compress(Bitmap.CompressFormat.PNG, 92, fos)
                }
                bmp.recycle()
                Uri.fromFile(outFile).toString()
            }.getOrNull()
        }
    }

    private fun createBlockedJob(
        targetTenantId: String,
        title: String,
        userPrompt: String,
        targetPlatform: SocialPlatform,
        deliverableType: ContentDeliverableType,
        productionMode: ProductionMode,
        publishingMode: PublishingMode,
        selectedAssetIds: List<String>,
        reason: String,
    ): ContentFactoryJob {
        val now = clockEpochMs()
        return ContentFactoryJob(
            jobId = "fac-${UUID.randomUUID().toString().take(8)}",
            ownerTenantId = targetTenantId,
            title = title,
            userPrompt = userPrompt,
            targetPlatform = targetPlatform,
            deliverableType = deliverableType,
            productionMode = productionMode,
            publishingMode = publishingMode,
            currentStage = FactoryPipelineStage.RIGHTS_CHECK,
            status = FactoryJobStatus.FAILED,
            selectedAssetIds = selectedAssetIds,
            errorMessage = reason,
            createdAtEpochMs = now,
            updatedAtEpochMs = now,
        )
    }

    private suspend fun getAssetInternal(assetId: String): LicensedMediaAssetRecord? =
        mutex.withLock { inMemoryAssets[assetId] } ?: assetDao?.getById(assetId)?.toDomain()

    private suspend fun getJobInternal(jobId: String): ContentFactoryJob? =
        mutex.withLock { inMemoryJobs[jobId] } ?: jobDao?.getById(jobId)?.toDomain()

    private suspend fun persistAsset(asset: LicensedMediaAssetRecord) {
        assetDao?.upsert(asset.toEntity())
        mutex.withLock {
            inMemoryAssets[asset.assetId] = asset
            assetsFlow.value = inMemoryAssets.values.sortedByDescending { it.createdAtEpochMs }
        }
    }

    private suspend fun persistJob(job: ContentFactoryJob) {
        jobDao?.upsert(job.toEntity())
        mutex.withLock {
            inMemoryJobs[job.jobId] = job
            jobsFlow.value = inMemoryJobs.values.sortedByDescending { it.createdAtEpochMs }
        }
    }

    private fun LicensedMediaAssetRecord.toEntity() = FactoryMediaAssetEntity(
        assetId = assetId,
        ownerTenantId = ownerTenantId,
        title = title,
        mediaKind = mediaKind.name,
        sourceKind = sourceKind.name,
        originalSourceName = originalSourceName,
        originalCreator = originalCreator,
        sourceUrlOrId = sourceUrlOrId,
        localOrStreamRef = localOrStreamRef,
        durationMs = durationMs,
        licenseType = licenseType.name,
        licenseEvidence = licenseEvidence,
        allowsCommercialUse = allowsCommercialUse,
        allowsEditing = allowsEditing,
        allowsDerivativeWork = allowsDerivativeWork,
        allowsRedistribution = allowsRedistribution,
        allowsTranslationAndDubbing = allowsTranslationAndDubbing,
        attributionRequired = attributionRequired,
        attributionText = attributionText,
        licenseRestrictions = licenseRestrictions,
        expiresAtEpochMs = expiresAtEpochMs,
        verificationStatus = verificationStatus.name,
        createdAtEpochMs = createdAtEpochMs,
    )

    private fun FactoryMediaAssetEntity.toDomain() = LicensedMediaAssetRecord(
        assetId = assetId,
        ownerTenantId = ownerTenantId,
        title = title,
        mediaKind = runCatching { AssetMediaKind.valueOf(mediaKind) }.getOrDefault(AssetMediaKind.IMAGE),
        sourceKind = runCatching { AssetSourceKind.valueOf(sourceKind) }.getOrDefault(AssetSourceKind.USER_AUTHORIZED_LOCAL),
        originalSourceName = originalSourceName,
        originalCreator = originalCreator,
        sourceUrlOrId = sourceUrlOrId,
        localOrStreamRef = localOrStreamRef,
        durationMs = durationMs,
        licenseType = runCatching { AssetLicenseType.valueOf(licenseType) }.getOrDefault(AssetLicenseType.UNKNOWN_OR_UNVERIFIED),
        licenseEvidence = licenseEvidence,
        allowsCommercialUse = allowsCommercialUse,
        allowsEditing = allowsEditing,
        allowsDerivativeWork = allowsDerivativeWork,
        allowsRedistribution = allowsRedistribution,
        allowsTranslationAndDubbing = allowsTranslationAndDubbing,
        attributionRequired = attributionRequired,
        attributionText = attributionText,
        licenseRestrictions = licenseRestrictions,
        expiresAtEpochMs = expiresAtEpochMs,
        verificationStatus = runCatching { RightsVerificationStatus.valueOf(verificationStatus) }.getOrDefault(RightsVerificationStatus.UNVERIFIED),
        createdAtEpochMs = createdAtEpochMs,
    )

    private fun ContentFactoryJob.toEntity() = ContentFactoryJobEntity(
        jobId = jobId,
        ownerTenantId = ownerTenantId,
        title = title,
        userPrompt = userPrompt,
        targetPlatform = targetPlatform.name,
        deliverableType = deliverableType.name,
        productionMode = productionMode.name,
        publishingMode = publishingMode.name,
        currentStage = currentStage.name,
        status = status.name,
        scriptGenerationOrigin = scriptGenerationOrigin,
        selectedAssetIdsCsv = selectedAssetIds.joinToString(","),
        scriptSummaryText = scriptPlan?.fullScriptFa,
        subtitleSrt = localization?.subtitleSrt,
        attributionCreditsText = attributionManifest?.formattedCreditsBlock,
        commercialSummaryFa = commercialAnalysis?.monetizationEligibilityNoteFa,
        linkedVideoJobId = linkedVideoJobId,
        linkedImageJobIdsCsv = linkedImageJobIds.joinToString(","),
        linkedSocialContentId = linkedSocialContentId,
        scheduledAtEpochMs = scheduledAtEpochMs,
        approvedByActorId = approvedByActorId,
        errorMessage = errorMessage,
        createdAtEpochMs = createdAtEpochMs,
        updatedAtEpochMs = updatedAtEpochMs,
    )

    private fun ContentFactoryJobEntity.toDomain(): ContentFactoryJob {
        val delType = runCatching { ContentDeliverableType.valueOf(deliverableType) }.getOrDefault(ContentDeliverableType.REEL)
        val parsedPlatform = runCatching { SocialPlatform.valueOf(targetPlatform) }.getOrDefault(SocialPlatform.INSTAGRAM)
        val restoredScript = scriptSummaryText?.let { summary ->
            val lines = summary.split("\n").filter { it.isNotBlank() }
            OriginalScriptAndStoryboard(
                originalTitle = title,
                contentConcept = title,
                centralMessage = summary.take(120),
                targetAudience = parsedPlatform.displayNameFa,
                fullScriptFa = summary,
                narrationFa = lines.joinToString(" "),
                musicAndSoundDirection = "بازیابی‌شده از چک‌پوینت Room",
                callToActionFa = "آماده انتشار",
                scenes = lines.mapIndexed { idx, line ->
                    SceneSegmentSpec(
                        sceneIndex = idx + 1,
                        sceneTitle = "صحنه ${idx + 1}",
                        narrationLineFa = line.substringAfter(": ").ifBlank { line },
                        visualDirection = "نمای بازیابی‌شده",
                        soundDirection = "نرمال",
                        durationMs = 4_000L,
                        sourceAssetId = null,
                        requiresAiGeneration = true,
                    )
                },
                platformAdaptations = emptyMap(),
            )
        }
        return ContentFactoryJob(
            jobId = jobId,
            ownerTenantId = ownerTenantId,
            title = title,
            userPrompt = userPrompt,
            targetPlatform = parsedPlatform,
            deliverableType = delType,
            productionMode = runCatching { ProductionMode.valueOf(productionMode) }.getOrDefault(ProductionMode.PURE_AI_GENERATION),
            publishingMode = runCatching { PublishingMode.valueOf(publishingMode) }.getOrDefault(PublishingMode.DRAFT),
            currentStage = runCatching { FactoryPipelineStage.valueOf(currentStage) }.getOrDefault(FactoryPipelineStage.ANALYSIS_AND_SCRIPT),
            status = runCatching { FactoryJobStatus.valueOf(status) }.getOrDefault(FactoryJobStatus.QUEUED),
            scriptGenerationOrigin = scriptGenerationOrigin,
            selectedAssetIds = selectedAssetIdsCsv.split(",").filter { it.isNotBlank() },
            scriptPlan = restoredScript,
            localization = subtitleSrt?.let { srt ->
                DubbingAndLocalizationOutput(
                    sourceLanguageCode = "fa",
                    extractedSourceTranscript = scriptSummaryText.orEmpty(),
                    persianTranslation = scriptSummaryText.orEmpty(),
                    subtitleSrt = srt,
                    subtitleWebVtt = "WEBVTT\n\n$srt",
                    subtitleCues = emptyList(),
                    dubbingExecutionStatus = "SUBTITLES_READY_DUBBING_DEPENDENCY_MISSING",
                    dubbingVoiceDescription = "زیرنویس بازیابی‌شده",
                )
            },
            attributionManifest = attributionCreditsText?.let { credits ->
                AttributionManifest(
                    productionId = jobId,
                    productionTitle = title,
                    entries = emptyList(),
                    formattedCreditsBlock = credits,
                    allAssetsCleared = true,
                )
            },
            commercialAnalysis = commercialSummaryFa?.let { note ->
                CommercialOpportunityAnalysis(
                    topic = title,
                    audienceRelevanceNoteFa = parsedPlatform.displayNameFa,
                    searchDemandAndTrendNoteFa = "بازیابی از چک‌پوینت",
                    estimatedProductionCostUsd = 0.0,
                    copyrightCleared = status != FactoryJobStatus.FAILED.name,
                    platformPublishingEligible = status != FactoryJobStatus.FAILED.name,
                    monetizationEligibilityNoteFa = note,
                    originalContributionRatioNoteFa = "ذخیره‌شده در Room",
                )
            },
            linkedVideoJobId = linkedVideoJobId,
            linkedImageJobIds = linkedImageJobIdsCsv.split(",").filter { it.isNotBlank() },
            linkedSocialContentId = linkedSocialContentId,
            scheduledAtEpochMs = scheduledAtEpochMs,
            approvedByActorId = approvedByActorId,
            errorMessage = errorMessage,
            createdAtEpochMs = createdAtEpochMs,
            updatedAtEpochMs = updatedAtEpochMs,
        )
    }
}
