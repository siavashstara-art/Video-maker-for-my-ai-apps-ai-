package com.example.afrina.core.image

import com.example.afrina.core.model.AfrinaPersona
import com.example.afrina.core.model.DataClassification

enum class ImageExecutionMode {
    REAL_PROVIDER_GENERATION,
    LOCAL_IMAGE_PROCESSING,
    SIMULATED,
}

enum class ImageGenerationStatus {
    QUEUED,
    AWAITING_BUDGET_APPROVAL,
    RUNNING,
    COMPLETED,
    FAILED,
    CANCELLED;

    val isTerminal: Boolean
        get() = this == COMPLETED || this == FAILED || this == CANCELLED
}

enum class ImageAspectRatioOption(
    val apiLabel: String,
    val labelEn: String,
    val labelFa: String,
    val ratio: Float,
) {
    SQUARE_1_1("1:1", "1:1 Square", "۱:۱ مربع", 1f),
    PORTRAIT_9_16("9:16", "9:16 Portrait", "۹:۱۶ عمودی", 9f / 16f),
    LANDSCAPE_16_9("16:9", "16:9 Landscape", "۱۶:۹ افقی", 16f / 9f),
    STANDARD_4_3("4:3", "4:3 Standard", "۴:۳ استاندارد", 4f / 3f),
    PORTRAIT_3_4("3:4", "3:4 Portrait", "۳:۴ عمودی", 3f / 4f),
}

enum class ImageResolutionOption(
    val label: String,
    val approxDimensionLabel: String,
    val baselineEstimatedCostUsd: Double,
) {
    RES_1K("1K", "~1024px", 0.039),
    RES_2K("2K", "~2048px", 0.078),
    RES_4K("4K", "~4096px", 0.134),
}

data class ImageModelCatalogEntry(
    val modelId: String,
    val displayNameEn: String,
    val displayNameFa: String,
    val estimatedCostMultiplier: Double = 1.0,
)

data class ImageGenerationCapabilities(
    val supportsTextToImage: Boolean = true,
    val supportsNegativePromptField: Boolean = false,
    val supportsNegativeInstructionsInPrompt: Boolean = true,
    val supportedAspectRatios: Set<ImageAspectRatioOption> = setOf(
        ImageAspectRatioOption.SQUARE_1_1,
        ImageAspectRatioOption.PORTRAIT_9_16,
        ImageAspectRatioOption.LANDSCAPE_16_9,
        ImageAspectRatioOption.STANDARD_4_3,
        ImageAspectRatioOption.PORTRAIT_3_4,
    ),
    val supportedResolutions: Set<ImageResolutionOption> = setOf(
        ImageResolutionOption.RES_1K,
        ImageResolutionOption.RES_2K,
        ImageResolutionOption.RES_4K,
    ),
    val supportedModels: List<ImageModelCatalogEntry> = DEFAULT_IMAGE_MODELS,
    val requiresFirebaseBlazePlan: Boolean = true,
)

data class ImageGenerationRequest(
    val jobId: String = "",
    val persona: AfrinaPersona = AfrinaPersona.ARCHITECT_STRATEGIST,
    val title: String = "",
    val prompt: String,
    val negativePrompt: String = "",
    val aspectRatio: ImageAspectRatioOption = ImageAspectRatioOption.SQUARE_1_1,
    val resolution: ImageResolutionOption = ImageResolutionOption.RES_1K,
    val modelId: String = DEFAULT_IMAGE_MODEL_ID,
    val dataClassification: DataClassification = DataClassification.PUBLIC_OR_SYNTHETIC,
    val explicitSensitiveDataAuthorized: Boolean = false,
    val explicitBudgetApprovalId: String? = null,
)

data class ImageCostBreakdown(
    val estimatedCostUsd: Double,
    val actualChargedCostUsd: Double? = null,
    val actualCostAvailableFromProvider: Boolean = false,
    val pricingNoteEn: String,
    val pricingNoteFa: String,
)

data class ImageOutputMetadata(
    val outputUriString: String,
    val filePath: String,
    val fileSizeBytes: Long,
    val width: Int,
    val height: Int,
    val mimeType: String,
    val sha256Hex: String,
    val verifiedAtEpochMs: Long,
)

data class ImageGenerationResult(
    val providerId: String,
    val modelId: String,
    val executionMode: ImageExecutionMode,
    val outputMetadata: ImageOutputMetadata,
    val costBreakdown: ImageCostBreakdown,
    val modelTextNote: String? = null,
)

data class ImageGenerationJob(
    val jobId: String,
    val title: String,
    val prompt: String,
    val negativePrompt: String,
    val persona: AfrinaPersona,
    val aspectRatio: ImageAspectRatioOption,
    val resolution: ImageResolutionOption,
    val providerId: String,
    val modelId: String,
    val status: ImageGenerationStatus,
    val progress: Float,
    val stageLabelEn: String,
    val stageLabelFa: String,
    val executionMode: ImageExecutionMode,
    val costBreakdown: ImageCostBreakdown,
    val approvalId: String?,
    val dataClassification: DataClassification,
    val outputMetadata: ImageOutputMetadata?,
    val errorMessage: String?,
    val createdAtEpochMs: Long,
    val updatedAtEpochMs: Long,
)

object ImageGenerationLimits {
    const val MIN_PROMPT_LENGTH = 3
    const val MAX_PROMPT_LENGTH = 2_000
    const val MAX_NEGATIVE_PROMPT_LENGTH = 600
    const val MIN_VERIFIED_IMAGE_BYTES = 64L
    const val GENERATION_TIMEOUT_MS = 60_000L
}

const val DEFAULT_IMAGE_MODEL_ID = "gemini-nano-banana-2.1"
const val STUDIO_PRO_IMAGE_MODEL_ID = "gemini-3-pro-image"

val DEFAULT_IMAGE_MODELS: List<ImageModelCatalogEntry> = listOf(
    ImageModelCatalogEntry(
        modelId = DEFAULT_IMAGE_MODEL_ID,
        displayNameEn = "Nano Banana 2.1 (Default)",
        displayNameFa = "نانو بنانا ۲.۱ (پیش‌فرض)",
        estimatedCostMultiplier = 1.0,
    ),
    ImageModelCatalogEntry(
        modelId = STUDIO_PRO_IMAGE_MODEL_ID,
        displayNameEn = "Nano Banana Pro (Studio)",
        displayNameFa = "نانو بنانا پرو (استودیو)",
        estimatedCostMultiplier = 1.75,
    ),
)
