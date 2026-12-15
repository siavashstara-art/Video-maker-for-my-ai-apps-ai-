package com.example.afrina.core.social

import com.example.afrina.core.authority.SocialPlatform
import com.example.afrina.core.video.ContentSeriesPlan
import com.example.afrina.core.video.InstagramPublishRecord
import com.example.afrina.core.video.InstagramPublishStatus

enum class PublishingMode(
    val displayNameEn: String,
    val displayNameFa: String,
) {
    DRAFT("Draft Only", "فقط پیش‌نویس"),
    APPROVAL("Require Approval", "نیازمند تأیید صریح"),
    AUTHORIZED_AUTOMATION("Authorized Automation", "خودکارسازی با مجوز فعال"),
}

enum class SocialWorkflowStage(
    val displayNameEn: String,
    val displayNameFa: String,
    val stepIndex: Int,
) {
    IDEA("Idea", "ایده", 1),
    CONTENT_BRIEF("Content Brief", "خلاصه محتوا", 2),
    SCRIPT("Script", "سناریو", 3),
    ASSETS("Assets", "تولید/اتصال رسانه", 4),
    PREVIEW("Preview", "پیش‌نمایش", 5),
    APPROVAL("Approval", "تأیید نهایی", 6),
    SCHEDULING("Scheduling", "زمان‌بندی", 7),
    PUBLISHING("Publishing", "انتشار", 8),
    ANALYTICS("Analytics", "تحلیل عملکرد", 9),
}

enum class SocialPublishState(
    val displayNameEn: String,
    val displayNameFa: String,
) {
    DRAFT("Draft", "پیش‌نویس"),
    AWAITING_APPROVAL("Awaiting Approval", "در انتظار تأیید"),
    APPROVED("Approved", "تأییدشده"),
    SCHEDULED("Scheduled", "زمان‌بندی‌شده"),
    PUBLISHED("Published", "منتشرشده"),
    FAILED("Failed", "ناموفق"),
}

enum class SocialAccountConnectionStatus(
    val displayNameEn: String,
    val displayNameFa: String,
) {
    CONNECTED("Connected", "متصل"),
    REVOKED("Revoked", "ابطال‌شده"),
    EXPIRED("Token Expired", "توکن منقضی‌شده"),
}

data class SocialAccountProfile(
    val accountId: String,
    val ownerTenantId: String,
    val platform: SocialPlatform,
    val accountHandle: String,
    val displayName: String,
    val externalAccountId: String,
    val vaultCredentialAlias: String,
    val isProfessionalOrChannel: Boolean,
    val grantedScopes: List<String>,
    val status: SocialAccountConnectionStatus,
    val tokenExpiresAtEpochMs: Long?,
    val projectId: String?,
    val lastVerifiedAtEpochMs: Long?,
    val lastError: String?,
    val createdAtEpochMs: Long,
    val updatedAtEpochMs: Long,
)

data class SocialContentItem(
    val itemId: String,
    val ownerTenantId: String,
    val platform: SocialPlatform,
    val accountId: String,
    val projectId: String?,
    val title: String,
    val contentBrief: String,
    val scriptText: String,
    val captionText: String,
    val hashtags: List<String>,
    val assetReferences: List<String>,
    val publishingMode: PublishingMode,
    val workflowStage: SocialWorkflowStage,
    val publishState: SocialPublishState,
    val scheduledAtEpochMs: Long?,
    val approvedByFounderOrOwnerId: String?,
    val publishedExternalId: String?,
    val containerOrUploadId: String?,
    val lastError: String?,
    val metricsSummary: String?,
    val createdAtEpochMs: Long,
    val updatedAtEpochMs: Long,
) {
    fun toInstagramPublishRecord(): InstagramPublishRecord =
        InstagramPublishRecord(
            publicationId = itemId,
            title = title,
            videoFilePath = assetReferences.firstOrNull().orEmpty(),
            captionWithHashtags = buildString {
                append(captionText)
                if (hashtags.isNotEmpty()) {
                    if (isNotEmpty()) append("\n\n")
                    append(hashtags.joinToString(" ") { if (it.startsWith("#")) it else "#$it" })
                }
            },
            status = when (publishState) {
                SocialPublishState.DRAFT -> InstagramPublishStatus.DRAFT
                SocialPublishState.AWAITING_APPROVAL -> InstagramPublishStatus.CONTAINER_PENDING
                SocialPublishState.APPROVED, SocialPublishState.SCHEDULED -> InstagramPublishStatus.READY_TO_PUBLISH
                SocialPublishState.PUBLISHED -> InstagramPublishStatus.PUBLISHED
                SocialPublishState.FAILED -> InstagramPublishStatus.FAILED
            },
            mediaContainerId = containerOrUploadId,
            publishedMediaId = publishedExternalId,
            errorMessage = lastError,
            createdAtEpochMs = createdAtEpochMs,
            updatedAtEpochMs = updatedAtEpochMs,
        )
}

data class SocialAnalyticsSnapshot(
    val tenantId: String,
    val totalAccounts: Int,
    val activeAccounts: Int,
    val totalContentItems: Int,
    val draftsCount: Int,
    val awaitingApprovalCount: Int,
    val scheduledCount: Int,
    val publishedCount: Int,
    val failedCount: Int,
    val byPlatformCounts: Map<SocialPlatform, Int>,
)

data class SocialPlatformExecutionResult(
    val platform: SocialPlatform,
    val success: Boolean,
    val externalContentId: String? = null,
    val containerOrSessionId: String? = null,
    val metricsSummary: String? = null,
    val errorCode: String? = null,
    val errorMessage: String? = null,
)

data class BatchSocialCampaignResult(
    val seriesPlan: ContentSeriesPlan,
    val createdItems: List<SocialContentItem>,
)
