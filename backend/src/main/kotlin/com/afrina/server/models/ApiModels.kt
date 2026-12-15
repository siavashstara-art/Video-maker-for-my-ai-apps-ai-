package com.afrina.server.models

import kotlinx.serialization.Serializable

@Serializable
enum class ServerErrorCode {
    VALIDATION_ERROR,
    AUTHENTICATION_ERROR,
    AUTHORIZATION_ERROR,
    RATE_LIMIT_EXCEEDED,
    PROVIDER_ERROR,
    INFRASTRUCTURE_ERROR,
    INSUFFICIENT_APPROVAL,
    CAPABILITY_UNAVAILABLE,
}

@Serializable
enum class Role {
    OWNER,
    ADMIN,
    DEVELOPER,
    USER,
    SERVICE,
}

@Serializable
enum class ApplicationStatus {
    ACTIVE,
    SUSPENDED,
    REVOKED,
}

@Serializable
enum class CapabilityType {
    IMAGE_GENERATION,
    CLOUD_GENERATIVE_VIDEO,
}

/**
 * Reuses AFRINA Android DataClassification contract for privacy protection.
 */
@Serializable
enum class DataClassification {
    PUBLIC_OR_SYNTHETIC,
    OWNER_PRIVATE,
    DIGITAL_TWIN_SENSITIVE;

    val isSensitiveOwnerData: Boolean
        get() = this == OWNER_PRIVATE || this == DIGITAL_TWIN_SENSITIVE
}

@Serializable
enum class JobStatus {
    SUBMITTED,
    QUEUED,
    RUNNING,
    PROGRESS,
    COMPLETED,
    FAILED,
    CANCELLED;

    val isTerminal: Boolean
        get() = this == COMPLETED || this == FAILED || this == CANCELLED
}

@Serializable
enum class CostPricingStatus {
    ESTIMATED,
    ACTUAL,
    COST_UNKNOWN,
}

@Serializable
data class ApiErrorDetail(
    val code: ServerErrorCode,
    val message: String,
    val retryable: Boolean = false,
)

@Serializable
data class ApiErrorEnvelope(
    val ok: Boolean = false,
    val requestId: String,
    val error: ApiErrorDetail,
)

@Serializable
data class ApiEnvelope<T>(
    val ok: Boolean = true,
    val requestId: String,
    val data: T,
)

@Serializable
data class CapabilityStatusSummary(
    val capability: CapabilityType,
    val providerId: String,
    val available: Boolean,
    val reason: String,
)

@Serializable
data class HealthStatusResponse(
    val status: String,
    val readiness: String,
    val databaseConnected: Boolean,
    val schemaVersion: Int,
    val storageBackend: String,
    val persistentSigningSecretConfigured: Boolean,
    val defaultOwnerAutoSpendLimitUsd: Double,
    val capabilities: List<CapabilityStatusSummary>,
    val timestampEpochMs: Long,
)

@Serializable
data class UserSummary(
    val userId: String,
    val email: String,
    val displayName: String,
    val role: Role,
    val status: String,
    val createdAtEpochMs: Long,
)

@Serializable
data class BootstrapOwnerRequest(
    val email: String,
    val displayName: String,
    val password: String,
    val bootstrapSecret: String? = null,
    val defaultAppName: String = "AFRINA Android Core Client",
)

@Serializable
data class BootstrapOwnerResponse(
    val owner: UserSummary,
    val application: ApplicationSummary,
    val appClientId: String,
    val appClientSecret: String,
)

@Serializable
data class RegisterRequest(
    val email: String,
    val displayName: String,
    val password: String,
)

@Serializable
data class LoginRequest(
    val email: String,
    val password: String,
)

@Serializable
data class RefreshTokenRequest(
    val refreshToken: String,
)

@Serializable
data class LogoutRequest(
    val refreshToken: String? = null,
)

@Serializable
data class LogoutResponse(
    val loggedOut: Boolean,
    val revokedSession: Boolean,
)

@Serializable
data class AuthTokenResponse(
    val accessToken: String,
    val refreshToken: String,
    val tokenType: String = "Bearer",
    val expiresInSeconds: Long,
    val user: UserSummary,
    val appId: String,
)

@Serializable
data class CreateApplicationRequest(
    val appId: String,
    val name: String,
    val allowedCapabilities: List<CapabilityType>,
    val rateLimitPerMinute: Int = 120,
)

@Serializable
data class ApplicationCredentialIssued(
    val credentialId: String,
    val appId: String,
    val keyPrefix: String,
    val clientSecret: String,
)

@Serializable
data class CreateApplicationResponse(
    val application: ApplicationSummary,
    val initialCredential: ApplicationCredentialIssued,
)

@Serializable
data class ApplicationSummary(
    val appId: String,
    val name: String,
    val ownerUserId: String,
    val status: ApplicationStatus,
    val allowedCapabilities: List<CapabilityType>,
    val rateLimitPerMinute: Int,
    val callerUserId: String? = null,
    val callerRole: Role? = null,
    val createdAtEpochMs: Long,
)

@Serializable
data class CreateSpendingApprovalRequest(
    val capability: CapabilityType,
    val maxApprovedCostUsd: Double? = null,
    val allowUnknownCost: Boolean = false,
    val allowSensitiveData: Boolean = false,
    val targetUserId: String? = null,
    val targetAppId: String? = null,
    val ttlSeconds: Long = 3600L,
)

@Serializable
data class SpendingApprovalSummary(
    val approvalId: String,
    val approvedByUserId: String,
    val forUserId: String?,
    val appId: String?,
    val capability: CapabilityType,
    val maxApprovedCostUsd: Double?,
    val allowUnknownCost: Boolean,
    val allowSensitiveData: Boolean,
    val expiresAtEpochMs: Long,
    val consumedByJobId: String?,
)

@Serializable
data class CreateImageGenerationRequest(
    val prompt: String,
    val negativePrompt: String = "",
    val aspectRatio: String = "1:1",
    val resolution: String = "1K",
    val modelId: String = "gemini-nano-banana-2.1",
    val dataClassification: DataClassification = DataClassification.PUBLIC_OR_SYNTHETIC,
    val explicitSensitiveDataAuthorized: Boolean = false,
    val explicitBudgetApprovalId: String? = null,
    val idempotencyKey: String? = null,
)

@Serializable
data class CreateVideoGenerationRequest(
    val mode: String = "TEXT_TO_VIDEO",
    val prompt: String,
    val referenceImageUri: String? = null,
    val durationSeconds: Int = 5,
    val aspectRatio: String = "16:9",
    val resolution: String = "720p",
    val motionInstruction: String = "",
    val styleInstruction: String = "",
    val modelId: String = "cloud-video-default",
    val dataClassification: DataClassification = DataClassification.PUBLIC_OR_SYNTHETIC,
    val explicitSensitiveDataAuthorized: Boolean = false,
    val explicitBudgetApprovalId: String? = null,
    val idempotencyKey: String? = null,
)

@Serializable
data class GenerationJobResponse(
    val jobId: String,
    val userId: String,
    val appId: String,
    val capability: CapabilityType,
    val providerId: String,
    val providerOperationId: String?,
    val modelId: String,
    val status: JobStatus,
    val progressPercent: Int,
    val stageMessage: String,
    val idempotencyKey: String?,
    val dataClassification: DataClassification,
    val retryCount: Int,
    val maxRetries: Int,
    val costStatus: CostPricingStatus,
    val estimatedCostUsd: Double?,
    val actualCostUsd: Double?,
    val approvalId: String?,
    val outputDownloadPath: String?,
    val outputMimeType: String?,
    val outputSizeBytes: Long?,
    val outputSha256: String?,
    val outputExpiresAtEpochMs: Long?,
    val errorCode: ServerErrorCode?,
    val errorMessage: String?,
    val createdAtEpochMs: Long,
    val updatedAtEpochMs: Long,
)

@Serializable
data class UsageRecordResponse(
    val recordId: String,
    val jobId: String,
    val appId: String,
    val capability: CapabilityType,
    val providerId: String,
    val modelId: String,
    val units: Double,
    val unitType: String,
    val costStatus: CostPricingStatus,
    val estimatedCostUsd: Double?,
    val actualCostUsd: Double?,
    val createdAtEpochMs: Long,
)

@Serializable
data class UsageMeResponse(
    val userId: String,
    val appId: String,
    val totalJobs: Int,
    val completedJobs: Int,
    val failedJobs: Int,
    val estimatedTotalUsd: Double,
    val actualTotalUsd: Double,
    val records: List<UsageRecordResponse>,
)
