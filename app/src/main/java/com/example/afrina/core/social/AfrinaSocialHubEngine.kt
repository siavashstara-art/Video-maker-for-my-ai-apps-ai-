package com.example.afrina.core.social

import com.example.afrina.core.assistant.PersistentSharedMemoryBridge
import com.example.afrina.core.authority.SocialPlatform
import com.example.afrina.core.authority.UapsActorContext
import com.example.afrina.core.authority.UapsAuthorizationRequest
import com.example.afrina.core.authority.UapsPermissionDecision
import com.example.afrina.core.authority.UapsScopes
import com.example.afrina.core.authority.UniversalAuthoritySystem
import com.example.afrina.core.data.local.SocialAccountDao
import com.example.afrina.core.data.local.SocialAccountEntity
import com.example.afrina.core.data.local.SocialContentItemDao
import com.example.afrina.core.data.local.SocialContentItemEntity
import com.example.afrina.core.domain.PersonaArchitectureRepository
import com.example.afrina.core.domain.VaultCryptoManager
import com.example.afrina.core.gateway.ExecutionPermissionLevel
import com.example.afrina.core.model.AfrinaPersona
import com.example.afrina.core.model.DataClassification
import com.example.afrina.core.persona.MemoryLayer
import com.example.afrina.core.persona.MemorySourceKind
import com.example.afrina.core.video.ContentSeriesPlan
import com.example.afrina.core.video.SeriesEpisodeSpec
import com.example.afrina.core.video.ToneScriptGenerator
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.UUID

/**
 * AFRINA SOCIAL HUB ENGINE
 *
 * Central multi-platform social engine integrated directly into AFRINA AI CORE + UAPS:
 * - Strictly supports Instagram, YouTube, and Telegram ONLY.
 * - Routes every operation through [UniversalAuthoritySystem] (UAPS) for role, scope,
 *   tenant isolation, expiry, revocation, and tamper-evident audit enforcement.
 * - Implements the 9-stage content pipeline:
 *   IDEA -> CONTENT_BRIEF -> SCRIPT -> ASSETS -> PREVIEW -> APPROVAL -> SCHEDULING -> PUBLISHING -> ANALYTICS.
 * - Strictly enforces DRAFT / APPROVAL / AUTHORIZED_AUTOMATION publishing modes and never
 *   marks an item PUBLISHED without verified platform confirmation.
 */
class AfrinaSocialHubEngine(
    private val uaps: UniversalAuthoritySystem,
    private val vaultCryptoManager: VaultCryptoManager,
    private val transport: SocialPlatformTransport,
    private val accountDao: SocialAccountDao? = null,
    private val contentDao: SocialContentItemDao? = null,
    private val personaRepository: PersonaArchitectureRepository? = null,
    private val memoryBridge: PersistentSharedMemoryBridge? = null,
    private val clockEpochMs: () -> Long = { System.currentTimeMillis() },
) {
    private val mutex = Mutex()
    private val inMemoryAccounts = linkedMapOf<String, SocialAccountProfile>()
    private val inMemoryItems = linkedMapOf<String, SocialContentItem>()

    private val accountsFlow = MutableStateFlow<List<SocialAccountProfile>>(emptyList())
    private val itemsFlow = MutableStateFlow<List<SocialContentItem>>(emptyList())

    suspend fun hydrateFromDatabase() {
        val now = clockEpochMs()
        val accs = accountDao?.getAll().orEmpty().map { it.toDomain(now) }
        val items = contentDao?.getAll().orEmpty().map { it.toDomain() }
        mutex.withLock {
            inMemoryAccounts.clear()
            accs.forEach { inMemoryAccounts[it.accountId] = it }
            inMemoryItems.clear()
            items.forEach { inMemoryItems[it.itemId] = it }
            accountsFlow.value = inMemoryAccounts.values.sortedByDescending { it.createdAtEpochMs }
            itemsFlow.value = inMemoryItems.values.sortedByDescending { it.createdAtEpochMs }
        }
    }

    fun observeAllAccountsRaw(): Flow<List<SocialAccountProfile>> =
        accountDao?.observeAll()?.map { list -> list.map { it.toDomain(clockEpochMs()) } }
            ?: accountsFlow.asStateFlow()

    fun observeAllContentRaw(): Flow<List<SocialContentItem>> =
        contentDao?.observeAll()?.map { list -> list.map { it.toDomain() } }
            ?: itemsFlow.asStateFlow()

    suspend fun listVisibleAccounts(actor: UapsActorContext): List<SocialAccountProfile> {
        val now = clockEpochMs()
        val all = mutex.withLock {
            inMemoryAccounts.values.toList()
        }.ifEmpty {
            accountDao?.getForTenant(actor.actorId).orEmpty().map { it.toDomain(now) }
        }
        val filtered = mutableListOf<SocialAccountProfile>()
        for (acc in all) {
            if (uaps.requireTenantIsolation(actor, acc.ownerTenantId, "social_account:${acc.accountId}")) {
                filtered += if (acc.status == SocialAccountConnectionStatus.CONNECTED &&
                    acc.tokenExpiresAtEpochMs != null &&
                    now >= acc.tokenExpiresAtEpochMs
                ) {
                    acc.copy(status = SocialAccountConnectionStatus.EXPIRED)
                } else {
                    acc
                }
            }
        }
        return filtered.sortedByDescending { it.createdAtEpochMs }
    }

    suspend fun listVisibleContent(actor: UapsActorContext): List<SocialContentItem> {
        val all = mutex.withLock {
            inMemoryItems.values.toList()
        }.ifEmpty {
            contentDao?.getForTenant(actor.actorId).orEmpty().map { it.toDomain() }
        }
        val filtered = mutableListOf<SocialContentItem>()
        for (item in all) {
            if (uaps.requireTenantIsolation(actor, item.ownerTenantId, "social_content:${item.itemId}")) {
                filtered += item
            }
        }
        return filtered.sortedByDescending { it.createdAtEpochMs }
    }

    suspend fun connectAccount(
        actor: UapsActorContext,
        targetTenantId: String,
        platform: SocialPlatform,
        accountHandle: String,
        displayName: String,
        externalAccountId: String,
        rawSecretCredential: String,
        isProfessionalOrChannel: Boolean = false,
        grantedScopes: List<String> = emptyList(),
        tokenExpiresAtEpochMs: Long? = null,
        projectId: String? = null,
        verifyLiveWithPlatform: Boolean = false,
    ): Result<SocialAccountProfile> {
        val decision = uaps.authorize(
            actor = actor,
            request = UapsAuthorizationRequest(
                targetTenantId = targetTenantId,
                platform = platform.name,
                projectId = projectId,
                resource = "social_account",
                operation = "connect",
                requiredScope = manageScopeFor(platform),
            ),
        )
        if (decision !is UapsPermissionDecision.Allowed) {
            val msg = (decision as? UapsPermissionDecision.Denied)?.reasonFa
                ?: "دسترسی اتصال حساب ${platform.displayNameFa} مسدود شد."
            return Result.failure(SecurityException(msg))
        }
        if (accountHandle.isBlank() || externalAccountId.isBlank()) {
            return Result.failure(IllegalArgumentException("نام کاربری/شناسه کانال و شناسه حساب الزامی است."))
        }

        val now = clockEpochMs()
        val accountId = "soc-acc-${UUID.randomUUID().toString().take(8)}"
        val vaultAlias = "social_token_$accountId"
        if (rawSecretCredential.isNotBlank()) {
            val stored = vaultCryptoManager.storeEncryptedCredential(vaultAlias, rawSecretCredential.trim())
            if (stored.isFailure) {
                return Result.failure(stored.exceptionOrNull() ?: IllegalStateException("خطا در ذخیره امن توکن"))
            }
        }

        var profile = SocialAccountProfile(
            accountId = accountId,
            ownerTenantId = targetTenantId,
            platform = platform,
            accountHandle = accountHandle.trim(),
            displayName = displayName.trim().ifBlank { accountHandle.trim() },
            externalAccountId = externalAccountId.trim(),
            vaultCredentialAlias = vaultAlias,
            isProfessionalOrChannel = isProfessionalOrChannel,
            grantedScopes = grantedScopes,
            status = if (tokenExpiresAtEpochMs != null && now >= tokenExpiresAtEpochMs) {
                SocialAccountConnectionStatus.EXPIRED
            } else {
                SocialAccountConnectionStatus.CONNECTED
            },
            tokenExpiresAtEpochMs = tokenExpiresAtEpochMs,
            projectId = projectId,
            lastVerifiedAtEpochMs = null,
            lastError = null,
            createdAtEpochMs = now,
            updatedAtEpochMs = now,
        )

        if (verifyLiveWithPlatform && rawSecretCredential.isNotBlank()) {
            val outcome = transport.verifyAccount(profile)
            profile = profile.copy(
                isProfessionalOrChannel = outcome.isProfessionalOrChannel,
                externalAccountId = outcome.resolvedExternalId ?: profile.externalAccountId,
                accountHandle = outcome.resolvedHandle ?: profile.accountHandle,
                lastVerifiedAtEpochMs = if (outcome.verified) now else null,
                lastError = if (outcome.verified) null else outcome.detail,
            )
        }

        persistAccount(profile)
        return Result.success(profile)
    }

    suspend fun revokeAccountConnection(
        actor: UapsActorContext,
        accountId: String,
    ): Result<SocialAccountProfile> {
        val existing = getAccountInternal(accountId)
            ?: return Result.failure(IllegalArgumentException("حساب $accountId یافت نشد."))

        val decision = uaps.authorize(
            actor = actor,
            request = UapsAuthorizationRequest(
                targetTenantId = existing.ownerTenantId,
                platform = existing.platform.name,
                connectedAccountId = existing.accountId,
                projectId = existing.projectId,
                resource = "social_account",
                operation = "revoke",
                requiredScope = manageScopeFor(existing.platform),
            ),
        )
        if (decision !is UapsPermissionDecision.Allowed) {
            return Result.failure(SecurityException((decision as? UapsPermissionDecision.Denied)?.reasonFa ?: "دسترسی ابطال مسدود شد."))
        }

        vaultCryptoManager.deleteCredential(existing.vaultCredentialAlias)
        val updated = existing.copy(
            status = SocialAccountConnectionStatus.REVOKED,
            updatedAtEpochMs = clockEpochMs(),
        )
        persistAccount(updated)
        return Result.success(updated)
    }

    suspend fun createOrStageContent(
        actor: UapsActorContext,
        targetTenantId: String,
        accountId: String,
        platform: SocialPlatform,
        title: String,
        publishingMode: PublishingMode,
        contentBrief: String = "",
        scriptText: String = "",
        captionText: String = "",
        hashtags: List<String> = emptyList(),
        assetReferences: List<String> = emptyList(),
        scheduledAtEpochMs: Long? = null,
        projectId: String? = null,
        toneDial: Float = 0.5f,
        isFa: Boolean = true,
    ): Result<SocialContentItem> {
        val account = getAccountInternal(accountId)
            ?: return Result.failure(IllegalArgumentException("حساب متصل '$accountId' یافت نشد."))
        if (account.ownerTenantId != targetTenantId) {
            uaps.recordExecutionOutcomeAudit(
                actor = actor,
                targetSubject = targetTenantId,
                platform = platform.name,
                resource = "social_account:$accountId",
                operation = "prepare_content",
                decision = "DENIED",
                grantedScope = null,
                executionResult = "CROSS_TENANT_ACCOUNT_MISMATCH",
                projectId = projectId,
            )
            return Result.failure(SecurityException("این حساب متصل به فضای کاری هدف تعلق ندارد."))
        }
        if (account.platform != platform) {
            return Result.failure(IllegalArgumentException("حساب انتخاب‌شده متعلق به ${account.platform.displayNameFa} است نه ${platform.displayNameFa}."))
        }

        val requiredScope = if (publishingMode == PublishingMode.AUTHORIZED_AUTOMATION) {
            publishAutoScopeFor(platform)
        } else {
            prepareScopeFor(platform)
        }
        val decision = uaps.authorize(
            actor = actor,
            request = UapsAuthorizationRequest(
                targetTenantId = targetTenantId,
                platform = platform.name,
                connectedAccountId = account.accountId,
                projectId = projectId,
                resource = "social_content",
                operation = if (publishingMode == PublishingMode.DRAFT) "draft" else "prepare",
                requiredScope = requiredScope,
            ),
        )
        if (decision !is UapsPermissionDecision.Allowed) {
            return Result.failure(SecurityException((decision as? UapsPermissionDecision.Denied)?.reasonFa ?: "مجوز تولید محتوا صادر نشد."))
        }

        val plan = ToneScriptGenerator.generate(
            projectTitle = title,
            slideCount = 3,
            toneDial = toneDial,
            isFa = isFa,
            perSlideDurationMs = 2_500L,
            bpm = 120,
            beatSyncEnabled = false,
        )
        val generatedBrief = contentBrief.trim().ifBlank {
            "${platform.displayNameFa}: $title — ${plan.globalCaption}"
        }
        val generatedScript = scriptText.trim().ifBlank {
            plan.slideCaptions.joinToString("\n")
        }
        val generatedCaption = captionText.trim().ifBlank {
            plan.globalCaption
        }

        val now = clockEpochMs()
        val (stage, state) = when (publishingMode) {
            PublishingMode.DRAFT -> SocialWorkflowStage.PREVIEW to SocialPublishState.DRAFT
            PublishingMode.APPROVAL -> SocialWorkflowStage.APPROVAL to SocialPublishState.AWAITING_APPROVAL
            PublishingMode.AUTHORIZED_AUTOMATION ->
                if (scheduledAtEpochMs != null) {
                    SocialWorkflowStage.SCHEDULING to SocialPublishState.SCHEDULED
                } else {
                    SocialWorkflowStage.APPROVAL to SocialPublishState.APPROVED
                }
        }

        val item = SocialContentItem(
            itemId = "soc-item-${UUID.randomUUID().toString().take(8)}",
            ownerTenantId = targetTenantId,
            platform = platform,
            accountId = account.accountId,
            projectId = projectId,
            title = title.trim(),
            contentBrief = generatedBrief,
            scriptText = generatedScript,
            captionText = generatedCaption,
            hashtags = hashtags.ifEmpty { listOf("AFRINA", platform.displayNameEn) },
            assetReferences = assetReferences,
            publishingMode = publishingMode,
            workflowStage = stage,
            publishState = state,
            scheduledAtEpochMs = scheduledAtEpochMs,
            approvedByFounderOrOwnerId = if (publishingMode == PublishingMode.AUTHORIZED_AUTOMATION) decision.actorId else null,
            publishedExternalId = null,
            containerOrUploadId = null,
            lastError = null,
            metricsSummary = null,
            createdAtEpochMs = now,
            updatedAtEpochMs = now,
        )
        persistItem(item)

        memoryBridge?.recordAndPersist(
            layer = MemoryLayer.MEDIUM_TERM_EPISODIC_PROJECT,
            contentSummary = "محتوای ${platform.displayNameFa} («${item.title}») در وضعیت ${item.publishState.displayNameFa} آماده شد.",
            sourcePersona = AfrinaPersona.BUILDER_ENGINEER,
            sourceKind = MemorySourceKind.INTERACTION,
            projectId = projectId,
        )

        return Result.success(item)
    }

    /**
     * Batch multi-episode campaign planner (e.g. "prepare three promotional videos for Instagram and schedule for next week").
     */
    suspend fun preparePromotionalSeries(
        actor: UapsActorContext,
        targetTenantId: String,
        accountId: String,
        platform: SocialPlatform,
        subject: String,
        episodeCount: Int = 3,
        publishingMode: PublishingMode = PublishingMode.APPROVAL,
        startScheduleEpochMs: Long? = clockEpochMs() + 24L * 3600L * 1000L,
        intervalHours: Long = 48L,
    ): Result<BatchSocialCampaignResult> {
        val count = episodeCount.coerceIn(1, 7)
        val episodes = mutableListOf<SeriesEpisodeSpec>()
        val created = mutableListOf<SocialContentItem>()

        for (idx in 1..count) {
            val epTitle = "$subject — قسمت $idx از $count"
            val scheduleTime = startScheduleEpochMs?.let { it + (idx - 1) * intervalHours * 3600L * 1000L }
            val res = createOrStageContent(
                actor = actor,
                targetTenantId = targetTenantId,
                accountId = accountId,
                platform = platform,
                title = epTitle,
                publishingMode = publishingMode,
                scheduledAtEpochMs = scheduleTime,
            )
            if (res.isFailure) {
                return Result.failure(res.exceptionOrNull() ?: SecurityException("خطا در آماده‌سازی مجموعه"))
            }
            val item = res.getOrThrow()
            created += item
            episodes += SeriesEpisodeSpec(
                episodeNumber = idx,
                episodeTitle = epTitle,
                prompt = item.contentBrief,
                caption = item.captionText,
            )
        }

        val plan = ContentSeriesPlan(
            seriesId = "ser-${UUID.randomUUID().toString().take(8)}",
            seriesName = subject,
            subject = subject,
            totalEpisodes = count,
            presenterName = "AFRINA Studio",
            episodes = episodes,
        )
        return Result.success(BatchSocialCampaignResult(seriesPlan = plan, createdItems = created))
    }

    suspend fun approveContentItem(
        actor: UapsActorContext,
        itemId: String,
        approved: Boolean,
        scheduledAtEpochMs: Long? = null,
    ): Result<SocialContentItem> {
        val existing = getItemInternal(itemId)
            ?: return Result.failure(IllegalArgumentException("آیتم محتوا '$itemId' یافت نشد."))

        val decision = uaps.authorize(
            actor = actor,
            request = UapsAuthorizationRequest(
                targetTenantId = existing.ownerTenantId,
                platform = existing.platform.name,
                connectedAccountId = existing.accountId,
                projectId = existing.projectId,
                resource = "social_content",
                operation = "approve",
                requiredScope = approveScopeFor(existing.platform),
            ),
        )
        if (decision !is UapsPermissionDecision.Allowed) {
            return Result.failure(SecurityException((decision as? UapsPermissionDecision.Denied)?.reasonFa ?: "اجازه تأیید صادر نشد."))
        }

        val now = clockEpochMs()
        val effectiveSchedule = scheduledAtEpochMs ?: existing.scheduledAtEpochMs
        val nextState = when {
            !approved -> SocialPublishState.FAILED
            effectiveSchedule != null -> SocialPublishState.SCHEDULED
            else -> SocialPublishState.APPROVED
        }
        val nextStage = when {
            !approved -> existing.workflowStage
            effectiveSchedule != null -> SocialWorkflowStage.SCHEDULING
            else -> SocialWorkflowStage.APPROVAL
        }
        val updated = existing.copy(
            publishState = nextState,
            workflowStage = nextStage,
            scheduledAtEpochMs = effectiveSchedule,
            approvedByFounderOrOwnerId = if (approved) decision.actorId else null,
            lastError = if (approved) null else "توسط مالک/بنیان‌گذار رد شد.",
            updatedAtEpochMs = now,
        )
        persistItem(updated)
        return Result.success(updated)
    }

    /**
     * Executes platform publishing under strict DRAFT / APPROVAL / AUTHORIZED_AUTOMATION gates.
     * NEVER marks [SocialPublishState.PUBLISHED] unless [transport.publishItem] confirms success!
     */
    suspend fun publishContentItem(
        actor: UapsActorContext,
        itemId: String,
    ): Result<SocialContentItem> {
        val existing = getItemInternal(itemId)
            ?: return Result.failure(IllegalArgumentException("آیتم محتوا '$itemId' یافت نشد."))
        val account = getAccountInternal(existing.accountId)
            ?: return Result.failure(IllegalArgumentException("حساب متصل '${existing.accountId}' یافت نشد."))

        // 1. Central UAPS Authorization
        val requiredScope = if (existing.publishingMode == PublishingMode.AUTHORIZED_AUTOMATION) {
            publishAutoScopeFor(existing.platform)
        } else {
            publishScopeFor(existing.platform)
        }
        val decision = uaps.authorize(
            actor = actor,
            request = UapsAuthorizationRequest(
                targetTenantId = existing.ownerTenantId,
                platform = existing.platform.name,
                connectedAccountId = existing.accountId,
                projectId = existing.projectId,
                resource = "social_content",
                operation = "publish",
                requiredScope = requiredScope,
            ),
        )
        if (decision !is UapsPermissionDecision.Allowed) {
            return Result.failure(SecurityException((decision as? UapsPermissionDecision.Denied)?.reasonFa ?: "مجوز انتشار وجود ندارد."))
        }

        val now = clockEpochMs()
        // 2. Account Status / Token Expiry / Revocation Check
        if (account.status == SocialAccountConnectionStatus.REVOKED ||
            (account.tokenExpiresAtEpochMs != null && now >= account.tokenExpiresAtEpochMs)
        ) {
            val failed = existing.copy(
                publishState = SocialPublishState.FAILED,
                lastError = "اعتبار حساب متصل ابطال یا منقضی شده است.",
                updatedAtEpochMs = now,
            )
            persistItem(failed)
            uaps.recordExecutionOutcomeAudit(
                actor = actor,
                targetSubject = existing.ownerTenantId,
                platform = existing.platform.name,
                resource = existing.itemId,
                operation = "PUBLISH",
                decision = "FAILED",
                grantedScope = decision.grantedScope,
                executionResult = "ACCOUNT_REVOKED_OR_EXPIRED",
                projectId = existing.projectId,
            )
            return Result.failure(SecurityException("حساب ${account.accountHandle} ابطال یا منقضی شده است؛ انتشار مسدود شد."))
        }

        // 3. Enforce DRAFT Mode (MUST NEVER AUTO-PUBLISH)
        if (existing.publishingMode == PublishingMode.DRAFT || existing.publishState == SocialPublishState.DRAFT) {
            uaps.recordExecutionOutcomeAudit(
                actor = actor,
                targetSubject = existing.ownerTenantId,
                platform = existing.platform.name,
                resource = existing.itemId,
                operation = "PUBLISH_DRAFT_BLOCKED",
                decision = "DENIED",
                grantedScope = decision.grantedScope,
                executionResult = "DRAFT_MODE_NEVER_PUBLISHES",
                projectId = existing.projectId,
            )
            return Result.failure(IllegalStateException("حالت پیش‌نویس (DRAFT) هرگز منتشر نمی‌شود؛ ابتدا به حالت تأیید تغییر دهید."))
        }

        // 4. Enforce APPROVAL Mode (BLOCKS UNTIL APPROVED)
        if (existing.publishingMode == PublishingMode.APPROVAL && existing.approvedByFounderOrOwnerId.isNullOrBlank()) {
            uaps.recordExecutionOutcomeAudit(
                actor = actor,
                targetSubject = existing.ownerTenantId,
                platform = existing.platform.name,
                resource = existing.itemId,
                operation = "PUBLISH_APPROVAL_BLOCKED",
                decision = "DENIED",
                grantedScope = decision.grantedScope,
                executionResult = "AWAITING_EXPLICIT_APPROVAL",
                projectId = existing.projectId,
            )
            return Result.failure(SecurityException("حالت نیازمند تأیید (APPROVAL) تا پیش از تأیید صریح مسدود است."))
        }

        // 5. Real Platform API Execution (NEVER mark PUBLISHED unless platform confirms!)
        val result = transport.publishItem(account, existing)
        val updated = if (result.success && !result.externalContentId.isNullOrBlank()) {
            existing.copy(
                publishState = SocialPublishState.PUBLISHED,
                workflowStage = SocialWorkflowStage.PUBLISHING,
                publishedExternalId = result.externalContentId,
                containerOrUploadId = result.containerOrSessionId ?: existing.containerOrUploadId,
                lastError = null,
                updatedAtEpochMs = clockEpochMs(),
            )
        } else {
            existing.copy(
                publishState = SocialPublishState.FAILED,
                containerOrUploadId = result.containerOrSessionId ?: existing.containerOrUploadId,
                lastError = result.errorMessage ?: "خطا در انتشار از طریق API پلتفرم",
                updatedAtEpochMs = clockEpochMs(),
            )
        }
        persistItem(updated)

        uaps.recordExecutionOutcomeAudit(
            actor = actor,
            targetSubject = existing.ownerTenantId,
            platform = existing.platform.name,
            resource = existing.itemId,
            operation = "PUBLISH_${existing.publishingMode.name}",
            decision = if (updated.publishState == SocialPublishState.PUBLISHED) "ALLOWED" else "FAILED",
            grantedScope = decision.grantedScope,
            executionResult = updated.publishedExternalId ?: (updated.lastError ?: "PLATFORM_ERROR"),
            projectId = existing.projectId,
        )

        return if (updated.publishState == SocialPublishState.PUBLISHED) {
            Result.success(updated)
        } else {
            Result.failure(IllegalStateException(updated.lastError ?: "انتشار ناموفق بود."))
        }
    }

    suspend fun refreshItemAnalytics(
        actor: UapsActorContext,
        itemId: String,
    ): Result<SocialContentItem> {
        val existing = getItemInternal(itemId)
            ?: return Result.failure(IllegalArgumentException("آیتم '$itemId' یافت نشد."))
        val account = getAccountInternal(existing.accountId)
            ?: return Result.failure(IllegalArgumentException("حساب متصل '${existing.accountId}' یافت نشد."))

        val decision = uaps.authorize(
            actor = actor,
            request = UapsAuthorizationRequest(
                targetTenantId = existing.ownerTenantId,
                platform = existing.platform.name,
                connectedAccountId = existing.accountId,
                projectId = existing.projectId,
                resource = "social_analytics",
                operation = "read",
                requiredScope = analyticsScopeFor(existing.platform),
            ),
        )
        if (decision !is UapsPermissionDecision.Allowed) {
            return Result.failure(SecurityException((decision as? UapsPermissionDecision.Denied)?.reasonFa ?: "دسترسی آمار مسدود شد."))
        }

        val result = transport.fetchItemMetrics(account, existing)
        val updated = existing.copy(
            workflowStage = if (result.success) SocialWorkflowStage.ANALYTICS else existing.workflowStage,
            metricsSummary = result.metricsSummary ?: existing.metricsSummary,
            lastError = if (result.success) null else result.errorMessage,
            updatedAtEpochMs = clockEpochMs(),
        )
        persistItem(updated)
        return if (result.success) {
            Result.success(updated)
        } else {
            Result.failure(IllegalStateException(result.errorMessage ?: "دریافت آمار ناموفق بود."))
        }
    }

    suspend fun computeAnalyticsSummary(actor: UapsActorContext): SocialAnalyticsSnapshot {
        val accounts = listVisibleAccounts(actor)
        val items = listVisibleContent(actor)
        val byPlatform = SocialPlatform.entries.associateWith { p -> items.count { it.platform == p } }
        return SocialAnalyticsSnapshot(
            tenantId = if (actor is UapsActorContext.FounderActor) "founder-all" else actor.actorId,
            totalAccounts = accounts.size,
            activeAccounts = accounts.count { it.status == SocialAccountConnectionStatus.CONNECTED },
            totalContentItems = items.size,
            draftsCount = items.count { it.publishState == SocialPublishState.DRAFT },
            awaitingApprovalCount = items.count { it.publishState == SocialPublishState.AWAITING_APPROVAL },
            scheduledCount = items.count { it.publishState == SocialPublishState.SCHEDULED },
            publishedCount = items.count { it.publishState == SocialPublishState.PUBLISHED },
            failedCount = items.count { it.publishState == SocialPublishState.FAILED },
            byPlatformCounts = byPlatform,
        )
    }

    /**
     * Invoked by EmergencyControlCenter ("AFRINA, STOP ALL PUBLISHING").
     * Halts scheduled / awaiting / approved non-published items into DRAFT / failed-suspended
     * while preserving already PUBLISHED items cleanly and returning their IDs as irreversible.
     */
    suspend fun suspendPendingPublishingForEmergency(
        targetTenantId: String?,
        reason: String,
    ): com.example.afrina.core.authority.EmergencyControlCenter.EmergencyHookOutcome {
        val snapshot = mutex.withLock {
            inMemoryItems.values.toList()
        }.ifEmpty {
            contentDao?.getAll().orEmpty().map { it.toDomain() }
        }.filter { targetTenantId == null || it.ownerTenantId == targetTenantId }

        val stoppedIds = mutableListOf<String>()
        val irreversibleIds = mutableListOf<String>()
        val now = clockEpochMs()

        for (item in snapshot) {
            when (item.publishState) {
                SocialPublishState.PUBLISHED -> irreversibleIds += item.itemId
                SocialPublishState.SCHEDULED,
                SocialPublishState.APPROVED,
                SocialPublishState.AWAITING_APPROVAL -> {
                    val paused = item.copy(
                        publishState = SocialPublishState.DRAFT,
                        publishingMode = PublishingMode.DRAFT,
                        lastError = "توقف اضطراری انتشار: $reason",
                        updatedAtEpochMs = now,
                    )
                    persistItem(paused)
                    stoppedIds += item.itemId
                }
                SocialPublishState.DRAFT,
                SocialPublishState.FAILED -> Unit
            }
        }
        return com.example.afrina.core.authority.EmergencyControlCenter.EmergencyHookOutcome(
            stoppedItemIds = stoppedIds,
            irreversibleIds = irreversibleIds,
        )
    }

    private suspend fun getAccountInternal(accountId: String): SocialAccountProfile? =
        mutex.withLock { inMemoryAccounts[accountId] }
            ?: accountDao?.getById(accountId)?.toDomain(clockEpochMs())

    private suspend fun getItemInternal(itemId: String): SocialContentItem? =
        mutex.withLock { inMemoryItems[itemId] }
            ?: contentDao?.getById(itemId)?.toDomain()

    private suspend fun persistAccount(account: SocialAccountProfile) {
        accountDao?.upsert(account.toEntity())
        mutex.withLock {
            inMemoryAccounts[account.accountId] = account
            accountsFlow.value = inMemoryAccounts.values.sortedByDescending { it.createdAtEpochMs }
        }
    }

    private suspend fun persistItem(item: SocialContentItem) {
        contentDao?.upsert(item.toEntity())
        mutex.withLock {
            inMemoryItems[item.itemId] = item
            itemsFlow.value = inMemoryItems.values.sortedByDescending { it.createdAtEpochMs }
        }
    }

    private fun manageScopeFor(p: SocialPlatform) = when (p) {
        SocialPlatform.INSTAGRAM -> UapsScopes.SOCIAL_INSTAGRAM_MANAGE
        SocialPlatform.YOUTUBE -> UapsScopes.SOCIAL_YOUTUBE_MANAGE
        SocialPlatform.TELEGRAM -> UapsScopes.SOCIAL_TELEGRAM_MANAGE
    }

    private fun prepareScopeFor(p: SocialPlatform) = when (p) {
        SocialPlatform.INSTAGRAM -> UapsScopes.SOCIAL_INSTAGRAM_PREPARE
        SocialPlatform.YOUTUBE -> UapsScopes.SOCIAL_YOUTUBE_PREPARE
        SocialPlatform.TELEGRAM -> UapsScopes.SOCIAL_TELEGRAM_PREPARE
    }

    private fun approveScopeFor(p: SocialPlatform) = when (p) {
        SocialPlatform.INSTAGRAM -> UapsScopes.SOCIAL_INSTAGRAM_APPROVE
        SocialPlatform.YOUTUBE -> UapsScopes.SOCIAL_YOUTUBE_APPROVE
        SocialPlatform.TELEGRAM -> UapsScopes.SOCIAL_TELEGRAM_APPROVE
    }

    private fun publishScopeFor(p: SocialPlatform) = when (p) {
        SocialPlatform.INSTAGRAM -> UapsScopes.SOCIAL_INSTAGRAM_PUBLISH
        SocialPlatform.YOUTUBE -> UapsScopes.SOCIAL_YOUTUBE_PUBLISH
        SocialPlatform.TELEGRAM -> UapsScopes.SOCIAL_TELEGRAM_PUBLISH
    }

    private fun publishAutoScopeFor(p: SocialPlatform) = when (p) {
        SocialPlatform.INSTAGRAM -> UapsScopes.SOCIAL_INSTAGRAM_PUBLISH_AUTO
        SocialPlatform.YOUTUBE -> UapsScopes.SOCIAL_YOUTUBE_PUBLISH_AUTO
        SocialPlatform.TELEGRAM -> UapsScopes.SOCIAL_TELEGRAM_PUBLISH_AUTO
    }

    private fun analyticsScopeFor(p: SocialPlatform) = when (p) {
        SocialPlatform.INSTAGRAM -> UapsScopes.SOCIAL_INSTAGRAM_ANALYTICS
        SocialPlatform.YOUTUBE -> UapsScopes.SOCIAL_YOUTUBE_ANALYTICS
        SocialPlatform.TELEGRAM -> UapsScopes.SOCIAL_TELEGRAM_ANALYTICS
    }

    private fun SocialAccountProfile.toEntity() = SocialAccountEntity(
        accountId = accountId,
        ownerTenantId = ownerTenantId,
        platform = platform.name,
        accountHandle = accountHandle,
        displayName = displayName,
        externalAccountId = externalAccountId,
        vaultCredentialAlias = vaultCredentialAlias,
        isProfessionalOrChannel = isProfessionalOrChannel,
        grantedScopesCsv = grantedScopes.joinToString(","),
        status = status.name,
        tokenExpiresAtEpochMs = tokenExpiresAtEpochMs,
        projectId = projectId,
        lastVerifiedAtEpochMs = lastVerifiedAtEpochMs,
        lastError = lastError,
        createdAtEpochMs = createdAtEpochMs,
        updatedAtEpochMs = updatedAtEpochMs,
    )

    private fun SocialAccountEntity.toDomain(nowEpochMs: Long): SocialAccountProfile {
        val parsedStatus = runCatching { SocialAccountConnectionStatus.valueOf(status) }
            .getOrDefault(SocialAccountConnectionStatus.CONNECTED)
        val effectiveStatus = if (parsedStatus == SocialAccountConnectionStatus.CONNECTED &&
            tokenExpiresAtEpochMs != null &&
            nowEpochMs >= tokenExpiresAtEpochMs
        ) {
            SocialAccountConnectionStatus.EXPIRED
        } else {
            parsedStatus
        }
        return SocialAccountProfile(
            accountId = accountId,
            ownerTenantId = ownerTenantId,
            platform = runCatching { SocialPlatform.valueOf(platform) }.getOrDefault(SocialPlatform.INSTAGRAM),
            accountHandle = accountHandle,
            displayName = displayName,
            externalAccountId = externalAccountId,
            vaultCredentialAlias = vaultCredentialAlias,
            isProfessionalOrChannel = isProfessionalOrChannel,
            grantedScopes = grantedScopesCsv.split(",").filter { it.isNotBlank() },
            status = effectiveStatus,
            tokenExpiresAtEpochMs = tokenExpiresAtEpochMs,
            projectId = projectId,
            lastVerifiedAtEpochMs = lastVerifiedAtEpochMs,
            lastError = lastError,
            createdAtEpochMs = createdAtEpochMs,
            updatedAtEpochMs = updatedAtEpochMs,
        )
    }

    private fun SocialContentItem.toEntity() = SocialContentItemEntity(
        itemId = itemId,
        ownerTenantId = ownerTenantId,
        platform = platform.name,
        accountId = accountId,
        projectId = projectId,
        title = title,
        contentBrief = contentBrief,
        scriptText = scriptText,
        captionText = captionText,
        hashtagsCsv = hashtags.joinToString(","),
        assetReferencesCsv = assetReferences.joinToString("|"),
        publishingMode = publishingMode.name,
        workflowStage = workflowStage.name,
        publishState = publishState.name,
        scheduledAtEpochMs = scheduledAtEpochMs,
        approvedByFounderOrOwnerId = approvedByFounderOrOwnerId,
        publishedExternalId = publishedExternalId,
        containerOrUploadId = containerOrUploadId,
        lastError = lastError,
        metricsSummary = metricsSummary,
        createdAtEpochMs = createdAtEpochMs,
        updatedAtEpochMs = updatedAtEpochMs,
    )

    private fun SocialContentItemEntity.toDomain() = SocialContentItem(
        itemId = itemId,
        ownerTenantId = ownerTenantId,
        platform = runCatching { SocialPlatform.valueOf(platform) }.getOrDefault(SocialPlatform.INSTAGRAM),
        accountId = accountId,
        projectId = projectId,
        title = title,
        contentBrief = contentBrief,
        scriptText = scriptText,
        captionText = captionText,
        hashtags = hashtagsCsv.split(",").filter { it.isNotBlank() },
        assetReferences = assetReferencesCsv.split("|").filter { it.isNotBlank() },
        publishingMode = runCatching { PublishingMode.valueOf(publishingMode) }.getOrDefault(PublishingMode.DRAFT),
        workflowStage = runCatching { SocialWorkflowStage.valueOf(workflowStage) }.getOrDefault(SocialWorkflowStage.IDEA),
        publishState = runCatching { SocialPublishState.valueOf(publishState) }.getOrDefault(SocialPublishState.DRAFT),
        scheduledAtEpochMs = scheduledAtEpochMs,
        approvedByFounderOrOwnerId = approvedByFounderOrOwnerId,
        publishedExternalId = publishedExternalId,
        containerOrUploadId = containerOrUploadId,
        lastError = lastError,
        metricsSummary = metricsSummary,
        createdAtEpochMs = createdAtEpochMs,
        updatedAtEpochMs = updatedAtEpochMs,
    )
}
