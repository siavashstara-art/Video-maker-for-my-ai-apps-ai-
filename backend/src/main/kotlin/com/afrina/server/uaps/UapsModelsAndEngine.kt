package com.afrina.server.uaps

import kotlinx.serialization.Serializable

@Serializable
enum class UapsAuthorityRole {
    FOUNDER,
    CLIENT,
    SERVICE,
}

@Serializable
enum class SocialPlatform {
    INSTAGRAM,
    YOUTUBE,
    TELEGRAM,
}

@Serializable
enum class PublishingMode {
    DRAFT,
    APPROVAL,
    AUTHORIZED_AUTOMATION,
}

@Serializable
enum class SocialWorkflowStage {
    IDEA,
    CONTENT_BRIEF,
    SCRIPT,
    ASSETS,
    PREVIEW,
    APPROVAL,
    SCHEDULING,
    PUBLISHING,
    ANALYTICS,
}

@Serializable
enum class SocialPublishState {
    DRAFT,
    AWAITING_APPROVAL,
    APPROVED,
    SCHEDULED,
    PUBLISHED,
    FAILED,
}

@Serializable
data class ClientDelegatedGrant(
    val grantId: String,
    val clientId: String,
    val connectedAccountId: String? = null,
    val platform: SocialPlatform? = null,
    val projectId: String? = null,
    val resource: String,
    val operation: String,
    val scope: String,
    val expiresAtEpochMs: Long? = null,
    val revoked: Boolean = false,
    val grantedByFounderId: String,
    val createdAtEpochMs: Long,
    val revokedAtEpochMs: Long? = null,
)

@Serializable
data class CreateClientGrantRequest(
    val clientId: String,
    val connectedAccountId: String? = null,
    val platform: SocialPlatform? = null,
    val projectId: String? = null,
    val resource: String,
    val operation: String,
    val scope: String,
    val ttlSeconds: Long? = 30L * 24L * 3600L,
)

@Serializable
data class UapsAuthorizeRequest(
    val targetTenantId: String,
    val platform: String,
    val connectedAccountId: String? = null,
    val projectId: String? = null,
    val resource: String,
    val operation: String,
    val requiredScope: String,
    val correlationId: String? = null,
)

@Serializable
data class UapsAuthorizeDecision(
    val allowed: Boolean,
    val actorId: String,
    val actorRole: UapsAuthorityRole,
    val targetTenantId: String,
    val grantedScope: String?,
    val grantId: String? = null,
    val reason: String,
    val auditId: String,
)

@Serializable
data class UniversalAuditEntry(
    val auditId: String,
    val actorId: String,
    val actorRole: UapsAuthorityRole,
    val targetSubject: String,
    val platform: String,
    val resource: String,
    val operation: String,
    val authorizationDecision: String,
    val grantedScope: String?,
    val executionResult: String,
    val projectId: String?,
    val correlationId: String,
    val timestampEpochMs: Long,
)

@Serializable
data class ConnectSocialAccountRequest(
    val platform: SocialPlatform,
    val accountHandle: String,
    val displayName: String,
    val externalAccountId: String,
    val isProfessionalOrChannel: Boolean = false,
    val grantedScopes: List<String> = emptyList(),
    val expiresAtEpochMs: Long? = null,
    val projectId: String? = null,
)

@Serializable
data class SocialAccountSummary(
    val accountId: String,
    val ownerTenantId: String,
    val platform: SocialPlatform,
    val accountHandle: String,
    val displayName: String,
    val externalAccountId: String,
    val isProfessionalOrChannel: Boolean,
    val grantedScopes: List<String>,
    val status: String, // CONNECTED, REVOKED, EXPIRED
    val expiresAtEpochMs: Long?,
    val projectId: String?,
    val createdAtEpochMs: Long,
)

@Serializable
data class CreateSocialContentRequest(
    val platform: SocialPlatform,
    val accountId: String,
    val projectId: String? = null,
    val title: String,
    val contentBrief: String = "",
    val scriptText: String = "",
    val captionText: String = "",
    val assetReferences: List<String> = emptyList(),
    val publishingMode: PublishingMode = PublishingMode.DRAFT,
    val scheduledAtEpochMs: Long? = null,
    val workflowStage: SocialWorkflowStage = SocialWorkflowStage.IDEA,
)

@Serializable
data class SocialContentSummary(
    val itemId: String,
    val ownerTenantId: String,
    val platform: SocialPlatform,
    val accountId: String,
    val projectId: String?,
    val title: String,
    val contentBrief: String,
    val scriptText: String,
    val captionText: String,
    val assetReferences: List<String>,
    val publishingMode: PublishingMode,
    val workflowStage: SocialWorkflowStage,
    val publishState: SocialPublishState,
    val scheduledAtEpochMs: Long?,
    val approvalId: String? = null,
    val approvedByUserId: String? = null,
    val publishedExternalId: String? = null,
    val lastError: String? = null,
    val createdAtEpochMs: Long,
    val updatedAtEpochMs: Long,
)

@Serializable
data class PublishSocialContentRequest(
    val platformVerifiedResponseId: String? = null,
    val platformRejectedReason: String? = null,
)

@Serializable
data class SocialAnalyticsSummary(
    val tenantId: String,
    val totalAccounts: Int,
    val activeAccounts: Int,
    val totalContentItems: Int,
    val draftsCount: Int,
    val awaitingApprovalCount: Int,
    val scheduledCount: Int,
    val publishedCount: Int,
    val failedCount: Int,
)
