package com.example.afrina.core.cloudvideo

import com.example.afrina.core.model.AfrinaPersona
import com.example.afrina.core.model.DataClassification

const val DEFAULT_CLOUD_VIDEO_PROVIDER_ID = "google-vertex-ai-veo"
const val DEFAULT_CLOUD_VIDEO_MODEL_ID = "veo-2.0-generate-001"
const val DEFAULT_VERTEX_LOCATION = "us-central1"

object CloudVideoLimits {
    const val MIN_PROMPT_LENGTH = 4
    const val MAX_PROMPT_LENGTH = 2_000
    const val MAX_GUIDANCE_LENGTH = 240
    const val MAX_REFERENCE_IMAGE_BYTES = 10L * 1024L * 1024L
    const val MAX_DOWNLOAD_VIDEO_BYTES = 200L * 1024L * 1024L
    const val DEFAULT_MAX_RETRIES = 2
    const val DEFAULT_POLL_INTERVAL_MS = 8_000L
    const val DEFAULT_POLL_TIMEOUT_MS = 10L * 60L * 1000L
}

/**
 * Exact 9 persistent lifecycle states required for Cloud Generative Video jobs:
 * CREATED -> PENDING_APPROVAL -> APPROVED -> SUBMITTED -> QUEUED -> RUNNING -> COMPLETED / FAILED / CANCELLED
 */
enum class VideoGenerationStatus {
    CREATED,
    PENDING_APPROVAL,
    APPROVED,
    SUBMITTED,
    QUEUED,
    RUNNING,
    COMPLETED,
    FAILED,
    CANCELLED;

    val isTerminal: Boolean
        get() = this == COMPLETED || this == FAILED || this == CANCELLED

    fun canTransitionTo(next: VideoGenerationStatus): Boolean {
        if (this == next) return true
        if (this.isTerminal) return false
        return when (this) {
            CREATED -> next in setOf(PENDING_APPROVAL, APPROVED, SUBMITTED, QUEUED, FAILED, CANCELLED)
            PENDING_APPROVAL -> next in setOf(APPROVED, CANCELLED, FAILED)
            APPROVED -> next in setOf(SUBMITTED, QUEUED, RUNNING, FAILED, CANCELLED)
            SUBMITTED -> next in setOf(QUEUED, RUNNING, FAILED, CANCELLED)
            QUEUED -> next in setOf(RUNNING, COMPLETED, FAILED, CANCELLED)
            RUNNING -> next in setOf(COMPLETED, FAILED, CANCELLED)
            COMPLETED, FAILED, CANCELLED -> false
        }
    }
}

enum class CloudVideoMode(
    val labelEn: String,
    val labelFa: String,
) {
    TEXT_TO_VIDEO(
        labelEn = "Text to Video",
        labelFa = "متن به ویدیو",
    ),
    IMAGE_TO_VIDEO(
        labelEn = "Image to Video",
        labelFa = "تصویر به ویدیو",
    ),
}

enum class CloudVideoAspectRatio(
    val apiLabel: String,
    val labelEn: String,
    val labelFa: String,
    val ratio: Float,
) {
    LANDSCAPE_16_9(
        apiLabel = "16:9",
        labelEn = "16:9 Landscape",
        labelFa = "افقی ۱۶:۹",
        ratio = 16f / 9f,
    ),
    PORTRAIT_9_16(
        apiLabel = "9:16",
        labelEn = "9:16 Portrait",
        labelFa = "عمودی ۹:۱۶",
        ratio = 9f / 16f,
    ),
}

enum class CloudVideoResolution(
    val apiLabel: String,
    val expectedWidth16x9: Int,
    val expectedHeight16x9: Int,
) {
    RES_720P(
        apiLabel = "720p",
        expectedWidth16x9 = 1280,
        expectedHeight16x9 = 720,
    ),
    RES_1080P(
        apiLabel = "1080p",
        expectedWidth16x9 = 1920,
        expectedHeight16x9 = 1080,
    ),
}

enum class CloudVideoExecutionMode {
    BACKEND_GATEWAY_REQUIRED,
    REAL_PROVIDER_GENERATION,
}

data class CloudVideoModelCatalogEntry(
    val modelId: String,
    val providerId: String,
    val displayNameEn: String,
    val displayNameFa: String,
    val supportedModes: Set<CloudVideoMode>,
    val supportedAspectRatios: List<CloudVideoAspectRatio>,
    val supportedDurationsSeconds: List<Int>,
    val supportedResolutions: List<CloudVideoResolution>,
    val supportsResolutionParam: Boolean,
    val supportsRemoteCancellation: Boolean,
    val supportsProgressPercentage: Boolean,
    val estimatedUsdPerSecond720p: Double,
    val estimatedUsdPerSecond1080p: Double,
) {
    fun estimatedCostUsd(durationSeconds: Int, resolution: CloudVideoResolution): Double {
        val perSec = when (resolution) {
            CloudVideoResolution.RES_720P -> estimatedUsdPerSecond720p
            CloudVideoResolution.RES_1080P -> estimatedUsdPerSecond1080p
        }
        return perSec * durationSeconds.coerceAtLeast(1)
    }
}

/**
 * Official Google Vertex AI Veo publisher model IDs verified from cloud.google.com documentation.
 */
val OFFICIAL_VERTEX_VEO_MODELS: List<CloudVideoModelCatalogEntry> = listOf(
    CloudVideoModelCatalogEntry(
        modelId = "veo-2.0-generate-001",
        providerId = DEFAULT_CLOUD_VIDEO_PROVIDER_ID,
        displayNameEn = "Vertex AI Veo 2 (veo-2.0-generate-001)",
        displayNameFa = "ورتکس ویو ۲ (veo-2.0-generate-001)",
        supportedModes = setOf(CloudVideoMode.TEXT_TO_VIDEO, CloudVideoMode.IMAGE_TO_VIDEO),
        supportedAspectRatios = listOf(
            CloudVideoAspectRatio.LANDSCAPE_16_9,
            CloudVideoAspectRatio.PORTRAIT_9_16,
        ),
        supportedDurationsSeconds = listOf(5, 6, 8),
        supportedResolutions = listOf(CloudVideoResolution.RES_720P),
        supportsResolutionParam = false,
        supportsRemoteCancellation = false,
        supportsProgressPercentage = false,
        estimatedUsdPerSecond720p = 0.50,
        estimatedUsdPerSecond1080p = 0.50,
    ),
    CloudVideoModelCatalogEntry(
        modelId = "veo-3.0-generate-001",
        providerId = DEFAULT_CLOUD_VIDEO_PROVIDER_ID,
        displayNameEn = "Vertex AI Veo 3 (veo-3.0-generate-001)",
        displayNameFa = "ورتکس ویو ۳ (veo-3.0-generate-001)",
        supportedModes = setOf(CloudVideoMode.TEXT_TO_VIDEO, CloudVideoMode.IMAGE_TO_VIDEO),
        supportedAspectRatios = listOf(
            CloudVideoAspectRatio.LANDSCAPE_16_9,
            CloudVideoAspectRatio.PORTRAIT_9_16,
        ),
        supportedDurationsSeconds = listOf(4, 6, 8),
        supportedResolutions = listOf(
            CloudVideoResolution.RES_720P,
            CloudVideoResolution.RES_1080P,
        ),
        supportsResolutionParam = true,
        supportsRemoteCancellation = false,
        supportsProgressPercentage = false,
        estimatedUsdPerSecond720p = 0.40,
        estimatedUsdPerSecond1080p = 0.55,
    ),
    CloudVideoModelCatalogEntry(
        modelId = "veo-3.0-generate-preview",
        providerId = DEFAULT_CLOUD_VIDEO_PROVIDER_ID,
        displayNameEn = "Vertex AI Veo 3 Preview (veo-3.0-generate-preview)",
        displayNameFa = "ورتکس ویو ۳ پیش‌نمایش (veo-3.0-generate-preview)",
        supportedModes = setOf(CloudVideoMode.TEXT_TO_VIDEO, CloudVideoMode.IMAGE_TO_VIDEO),
        supportedAspectRatios = listOf(
            CloudVideoAspectRatio.LANDSCAPE_16_9,
            CloudVideoAspectRatio.PORTRAIT_9_16,
        ),
        supportedDurationsSeconds = listOf(4, 6, 8),
        supportedResolutions = listOf(
            CloudVideoResolution.RES_720P,
            CloudVideoResolution.RES_1080P,
        ),
        supportsResolutionParam = true,
        supportsRemoteCancellation = false,
        supportsProgressPercentage = false,
        estimatedUsdPerSecond720p = 0.40,
        estimatedUsdPerSecond1080p = 0.55,
    ),
)

data class VideoGenerationProviderCapabilities(
    val providerId: String = DEFAULT_CLOUD_VIDEO_PROVIDER_ID,
    val supportedModels: List<CloudVideoModelCatalogEntry> = OFFICIAL_VERTEX_VEO_MODELS,
    val supportsTextToVideo: Boolean = true,
    val supportsImageToVideo: Boolean = true,
    val supportsMotionGuidancePrompt: Boolean = true,
    val supportsStyleGuidancePrompt: Boolean = true,
    val supportsRemoteCancellation: Boolean = false,
    val supportsProgressPercentage: Boolean = false,
    val maxPromptLength: Int = CloudVideoLimits.MAX_PROMPT_LENGTH,
    val maxReferenceImageBytes: Long = CloudVideoLimits.MAX_REFERENCE_IMAGE_BYTES,
    val pollIntervalMs: Long = CloudVideoLimits.DEFAULT_POLL_INTERVAL_MS,
    val maxPollTimeoutMs: Long = CloudVideoLimits.DEFAULT_POLL_TIMEOUT_MS,
) {
    fun modelOrNull(modelId: String): CloudVideoModelCatalogEntry? =
        supportedModels.firstOrNull { it.modelId == modelId }
}

data class VideoGenerationRequest(
    val jobId: String = "",
    val idempotencyKey: String = "",
    val persona: AfrinaPersona = AfrinaPersona.ARCHITECT_STRATEGIST,
    val title: String = "",
    val prompt: String = "",
    val referenceImageUriString: String? = null,
    val motionGuidance: String = "",
    val styleGuidance: String = "",
    val aspectRatio: CloudVideoAspectRatio = CloudVideoAspectRatio.LANDSCAPE_16_9,
    val durationSeconds: Int = 5,
    val resolution: CloudVideoResolution = CloudVideoResolution.RES_720P,
    val providerId: String = DEFAULT_CLOUD_VIDEO_PROVIDER_ID,
    val modelId: String = DEFAULT_CLOUD_VIDEO_MODEL_ID,
    val dataClassification: DataClassification = DataClassification.PUBLIC_OR_SYNTHETIC,
    val explicitSensitiveDataAuthorized: Boolean = false,
    val explicitBudgetApprovalId: String? = null,
) {
    val effectiveMode: CloudVideoMode
        get() = if (referenceImageUriString.isNullOrBlank()) {
            CloudVideoMode.TEXT_TO_VIDEO
        } else {
            CloudVideoMode.IMAGE_TO_VIDEO
        }
}

data class CloudVideoCostBreakdown(
    val estimatedCostUsd: Double,
    val actualChargedCostUsd: Double? = null,
    val actualCostAvailableFromProvider: Boolean = false,
    val pricingNoteEn: String,
    val pricingNoteFa: String,
)

data class CloudVideoOutputMetadata(
    val outputUriString: String,
    val filePath: String,
    val fileSizeBytes: Long,
    val durationMs: Long,
    val width: Int,
    val height: Int,
    val hasAudioTrack: Boolean,
    val videoMimeType: String,
    val sha256Hex: String,
    val verifiedAtEpochMs: Long,
)

data class VideoGenerationResult(
    val providerId: String,
    val modelId: String,
    val providerJobId: String,
    val executionMode: CloudVideoExecutionMode,
    val costBreakdown: CloudVideoCostBreakdown,
    val outputMetadata: CloudVideoOutputMetadata,
)

data class VideoGenerationJob(
    val jobId: String,
    val idempotencyKey: String,
    val providerJobId: String?,
    val title: String,
    val prompt: String,
    val mode: CloudVideoMode,
    val referenceImageUriString: String?,
    val motionGuidance: String,
    val styleGuidance: String,
    val persona: AfrinaPersona,
    val aspectRatio: CloudVideoAspectRatio,
    val durationSeconds: Int,
    val resolution: CloudVideoResolution,
    val providerId: String,
    val modelId: String,
    val status: VideoGenerationStatus,
    val awaitingBudgetApproval: Boolean,
    val progressFraction: Float?,
    val progressAvailable: Boolean,
    val stageLabelEn: String,
    val stageLabelFa: String,
    val executionMode: CloudVideoExecutionMode,
    val retryCount: Int,
    val maxRetries: Int,
    val costBreakdown: CloudVideoCostBreakdown,
    val approvalId: String?,
    val dataClassification: DataClassification,
    val outputMetadata: CloudVideoOutputMetadata?,
    val errorMessage: String?,
    val createdAtEpochMs: Long,
    val updatedAtEpochMs: Long,
)
