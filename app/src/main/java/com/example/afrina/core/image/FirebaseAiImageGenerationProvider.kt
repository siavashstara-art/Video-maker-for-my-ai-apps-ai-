package com.example.afrina.core.image

import android.content.Context
import android.graphics.Bitmap
import android.util.Log
import com.google.firebase.Firebase
import com.google.firebase.FirebaseApp
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.AspectRatio
import com.google.firebase.ai.type.ImageConfig
import com.google.firebase.ai.type.ImagePart
import com.google.firebase.ai.type.ImageSize
import com.google.firebase.ai.type.QuotaExceededException
import com.google.firebase.ai.type.ResponseModality
import com.google.firebase.ai.type.TextPart
import com.google.firebase.ai.type.generationConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.ConcurrentHashMap

private const val TAG = "FirebaseAiImageProvider"

/**
 * Genuine Firebase AI Logic image generation provider using `Firebase.ai` and App Check.
 * Never fabricates procedural drawings or mock assets when the backend rejects a call.
 */
class FirebaseAiImageGenerationProvider(
    private val context: Context,
) : ImageGenerationProvider {

    override val providerId: String = "firebase-ai-logic-gemini"
    override val displayName: String = "Firebase AI Logic (Gemini Image)"
    override val executionMode: ImageExecutionMode = ImageExecutionMode.REAL_PROVIDER_GENERATION

    override val capabilities: ImageGenerationCapabilities = ImageGenerationCapabilities(
        supportsTextToImage = true,
        supportsNegativePromptField = false,
        supportsNegativeInstructionsInPrompt = true,
        supportedAspectRatios = ImageAspectRatioOption.entries.toSet(),
        supportedResolutions = ImageResolutionOption.entries.toSet(),
        supportedModels = DEFAULT_IMAGE_MODELS,
        requiresFirebaseBlazePlan = true,
    )

    private val modelCache = ConcurrentHashMap<String, GenerativeModel>()

    private val firebaseAiClient by lazy { Firebase.ai }

    override fun isConfiguredForRuntime(): Boolean =
        runCatching {
            if (FirebaseApp.getApps(context).isNotEmpty()) {
                true
            } else {
                FirebaseApp.initializeApp(context) != null
            }
        }.getOrDefault(false)

    override fun configurationStatusNoteEn(): String =
        if (isConfiguredForRuntime()) {
            "Firebase AI Logic + App Check configured. Live image generation also requires the Firebase project to be on the pay-as-you-go Blaze plan."
        } else {
            "FirebaseApp is not initialized on this runtime environment; live image calls cannot reach Firebase AI Logic."
        }

    override fun configurationStatusNoteFa(): String =
        if (isConfiguredForRuntime()) {
            "فایربیس AI Logic و App Check متصل هستند. برای اجرای زنده ساخت تصویر، پروژه فایربیس باید روی پلن Blaze فعال باشد."
        } else {
            "فایربیس در این محیط مقداردهی نشده است و تماس زنده به Firebase AI Logic برقرار نمی‌شود."
        }

    override fun validateRequest(request: ImageGenerationRequest): Result<ImageGenerationRequest> = runCatching {
        val trimmedPrompt = request.prompt.trim()
        require(trimmedPrompt.length >= ImageGenerationLimits.MIN_PROMPT_LENGTH) {
            "Prompt must be at least ${ImageGenerationLimits.MIN_PROMPT_LENGTH} characters."
        }
        require(trimmedPrompt.length <= ImageGenerationLimits.MAX_PROMPT_LENGTH) {
            "Prompt exceeds ${ImageGenerationLimits.MAX_PROMPT_LENGTH} character limit."
        }
        val trimmedNegative = request.negativePrompt.trim()
        require(trimmedNegative.length <= ImageGenerationLimits.MAX_NEGATIVE_PROMPT_LENGTH) {
            "Negative prompt exceeds ${ImageGenerationLimits.MAX_NEGATIVE_PROMPT_LENGTH} character limit."
        }
        require(request.aspectRatio in capabilities.supportedAspectRatios) {
            "Unsupported aspect ratio: ${request.aspectRatio.apiLabel}."
        }
        require(request.resolution in capabilities.supportedResolutions) {
            "Unsupported resolution: ${request.resolution.label}."
        }
        val supportedIds = capabilities.supportedModels.map { it.modelId }
        val resolvedModel = request.modelId.ifBlank { DEFAULT_IMAGE_MODEL_ID }
        require(resolvedModel in supportedIds) {
            "Unsupported model '$resolvedModel'. Supported models: ${supportedIds.joinToString(", ")}."
        }

        request.copy(
            prompt = trimmedPrompt,
            negativePrompt = trimmedNegative,
            modelId = resolvedModel,
        )
    }

    override fun estimateCost(request: ImageGenerationRequest): ImageCostBreakdown {
        val modelEntry = capabilities.supportedModels.firstOrNull { it.modelId == request.modelId }
            ?: capabilities.supportedModels.first()
        val estimatedUsd = (request.resolution.baselineEstimatedCostUsd * modelEntry.estimatedCostMultiplier)
        return ImageCostBreakdown(
            estimatedCostUsd = estimatedUsd,
            actualChargedCostUsd = null,
            actualCostAvailableFromProvider = false,
            pricingNoteEn = "Estimated ~$${"%.3f".format(estimatedUsd)} USD/image (client estimate only; actual billing depends on Firebase Blaze tier and Google Cloud billing).",
            pricingNoteFa = "برآورد تقریبی ~$${"%.3f".format(estimatedUsd)} دلار برای هر تصویر (فقط برآورد؛ هزینه واقعی توسط فاکتور پلن Blaze تعیین می‌شود).",
        )
    }

    override suspend fun generate(
        request: ImageGenerationRequest,
        tempOutputFile: File,
        onProgress: suspend (Float, String, String) -> Unit,
        isCancelled: () -> Boolean,
    ): Result<GeneratedProviderImage> {
        val validated = validateRequest(request).getOrElse { return Result.failure(it) }
        if (!isConfiguredForRuntime()) {
            return Result.failure(
                IllegalStateException(
                    "Firebase AI Logic is not initialized in this environment. Verify google-services.json and App Check configuration."
                )
            )
        }
        if (isCancelled()) {
            return Result.failure(CancellationException("Cancelled before calling Firebase AI Logic."))
        }

        val costBreakdown = estimateCost(validated)

        return withContext(Dispatchers.IO) {
            try {
                onProgress(
                    0.15f,
                    "Connecting to Firebase AI Logic (${validated.modelId})...",
                    "در حال اتصال به Firebase AI Logic (${validated.modelId})...",
                )

                val effectivePrompt = buildEffectivePrompt(
                    prompt = validated.prompt,
                    negativePrompt = validated.negativePrompt,
                )
                val model = getOrCreateModel(
                    modelId = validated.modelId,
                    aspectRatio = validated.aspectRatio,
                    resolution = validated.resolution,
                )

                onProgress(
                    0.40f,
                    "Generating image with Gemini (typically 20-60s)...",
                    "در حال تولید تصویر با جمینای (معمولاً ۲۰ تا ۶۰ ثانیه)...",
                )

                val response = withTimeout(ImageGenerationLimits.GENERATION_TIMEOUT_MS) {
                    model.generateContent(effectivePrompt)
                }

                if (isCancelled()) {
                    throw CancellationException("Image generation cancelled by user.")
                }

                val parts = response.candidates.firstOrNull()?.content?.parts.orEmpty()
                val imagePart = parts.filterIsInstance<ImagePart>().firstOrNull()
                val modelTextNote = parts.filterIsInstance<TextPart>()
                    .mapNotNull { it.text.takeIf(String::isNotBlank) }
                    .joinToString("\n")
                    .ifBlank { null }

                val bitmap = imagePart?.image
                    ?: return@withContext Result.failure(
                        IllegalStateException(
                            modelTextNote?.let {
                                "Firebase AI returned no image part. Model message: $it"
                            } ?: "Firebase AI returned no image content."
                        )
                    )

                onProgress(
                    0.82f,
                    "Encoding verified PNG output...",
                    "در حال ذخیره‌سازی و بررسی فایل PNG...",
                )

                try {
                    tempOutputFile.parentFile?.mkdirs()
                    FileOutputStream(tempOutputFile).use { stream ->
                        val compressed = bitmap.compress(Bitmap.CompressFormat.PNG, 100, stream)
                        check(compressed) { "Bitmap PNG compression failed." }
                        stream.flush()
                    }
                } finally {
                    bitmap.recycle()
                }

                Result.success(
                    GeneratedProviderImage(
                        tempFile = tempOutputFile,
                        mimeType = "image/png",
                        costBreakdown = costBreakdown,
                        modelTextNote = modelTextNote,
                    )
                )
            } catch (e: TimeoutCancellationException) {
                runCatching { tempOutputFile.delete() }
                Result.failure(
                    IllegalStateException(
                        "Firebase AI image generation timed out after ${ImageGenerationLimits.GENERATION_TIMEOUT_MS / 1000}s.",
                        e,
                    )
                )
            } catch (e: QuotaExceededException) {
                runCatching { tempOutputFile.delete() }
                Result.failure(
                    IllegalStateException(
                        "Firebase AI quota exceeded or Blaze billing plan required: ${e.localizedMessage ?: "HTTP 429 / Quota"}",
                        e,
                    )
                )
            } catch (e: CancellationException) {
                runCatching { tempOutputFile.delete() }
                throw e
            } catch (e: Exception) {
                runCatching { tempOutputFile.delete() }
                Log.e(TAG, "Firebase AI image generation failed", e)
                val msg = e.localizedMessage ?: "Firebase AI image generation failed."
                Result.failure(IllegalStateException(msg, e))
            }
        }
    }

    private fun getOrCreateModel(
        modelId: String,
        aspectRatio: ImageAspectRatioOption,
        resolution: ImageResolutionOption,
    ): GenerativeModel {
        val key = "$modelId|${aspectRatio.name}|${resolution.name}"
        return modelCache.getOrPut(key) {
            val config = generationConfig {
                responseModalities = listOf(ResponseModality.IMAGE)
                imageConfig = ImageConfig.builder()
                    .setAspectRatio(toSdkAspectRatio(aspectRatio))
                    .setImageSize(toSdkImageSize(resolution))
                    .build()
            }
            firebaseAiClient.generativeModel(
                modelName = modelId,
                generationConfig = config,
            )
        }
    }

    private fun buildEffectivePrompt(prompt: String, negativePrompt: String): String =
        if (negativePrompt.isBlank()) {
            prompt
        } else {
            "$prompt\n\nAvoid including the following elements: $negativePrompt"
        }

    private fun toSdkAspectRatio(option: ImageAspectRatioOption): AspectRatio =
        when (option) {
            ImageAspectRatioOption.SQUARE_1_1 -> AspectRatio.SQUARE_1x1
            ImageAspectRatioOption.PORTRAIT_9_16 -> AspectRatio.PORTRAIT_9x16
            ImageAspectRatioOption.LANDSCAPE_16_9 -> AspectRatio.LANDSCAPE_16x9
            ImageAspectRatioOption.STANDARD_4_3 -> AspectRatio.LANDSCAPE_4x3
            ImageAspectRatioOption.PORTRAIT_3_4 -> AspectRatio.PORTRAIT_3x4
        }

    private fun toSdkImageSize(option: ImageResolutionOption): ImageSize =
        when (option) {
            ImageResolutionOption.RES_1K -> ImageSize.SIZE_1K
            ImageResolutionOption.RES_2K -> ImageSize.SIZE_2K
            ImageResolutionOption.RES_4K -> ImageSize.SIZE_4K
        }
}

class DefaultImageGenerationPort(
    private val provider: ImageGenerationProvider,
    private val verifier: ImageGenerationOutputVerifier,
) : ImageGenerationPort {

    override fun activeProvider(): ImageGenerationProvider = provider

    override fun validate(request: ImageGenerationRequest): Result<ImageGenerationRequest> =
        provider.validateRequest(request)

    override fun estimateCost(request: ImageGenerationRequest): ImageCostBreakdown =
        provider.estimateCost(request)

    override suspend fun execute(
        request: ImageGenerationRequest,
        tempOutputFile: File,
        finalOutputFile: File,
        finalOutputUriString: String,
        onProgress: suspend (Float, String, String) -> Unit,
        isCancelled: () -> Boolean,
    ): Result<ImageGenerationResult> {
        val generated = provider.generate(
            request = request,
            tempOutputFile = tempOutputFile,
            onProgress = onProgress,
            isCancelled = isCancelled,
        ).getOrElse { return Result.failure(it) }

        if (isCancelled()) {
            runCatching { generated.tempFile.delete() }
            return Result.failure(CancellationException("Image generation cancelled before verification."))
        }

        onProgress(0.92f, "Verifying decoded image file...", "در حال راستی‌آزمایی تصویر تولیدشده...")

        finalOutputFile.parentFile?.mkdirs()
        if (finalOutputFile.exists()) {
            finalOutputFile.delete()
        }
        val moved = generated.tempFile.renameTo(finalOutputFile)
        if (!moved) {
            generated.tempFile.copyTo(finalOutputFile, overwrite = true)
            generated.tempFile.delete()
        }

        val metadata = verifier.verify(finalOutputFile, finalOutputUriString).getOrElse { err ->
            runCatching { finalOutputFile.delete() }
            return Result.failure(err)
        }

        return Result.success(
            ImageGenerationResult(
                providerId = provider.providerId,
                modelId = request.modelId.ifBlank { DEFAULT_IMAGE_MODEL_ID },
                executionMode = provider.executionMode,
                outputMetadata = metadata,
                costBreakdown = generated.costBreakdown,
                modelTextNote = generated.modelTextNote,
            )
        )
    }
}
