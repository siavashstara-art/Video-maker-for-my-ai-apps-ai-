package com.example.afrina.core.cloudvideo

import android.content.Context
import android.net.Uri
import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

data class VertexAiEndpointConfig(
    val projectId: String = "",
    val location: String = DEFAULT_VERTEX_LOCATION,
    val baseUrlOverride: String? = null,
) {
    val isConfigured: Boolean
        get() = projectId.isNotBlank() && location.isNotBlank()

    fun resolvedRootUrl(): String =
        baseUrlOverride?.trimEnd('/')
            ?: "https://${location.trim()}-aiplatform.googleapis.com/v1"

    fun predictLongRunningUrl(modelId: String): String =
        "${resolvedRootUrl()}/projects/${projectId.trim()}/locations/${location.trim()}/publishers/google/models/${modelId.trim()}:predictLongRunning"

    fun fetchPredictOperationUrl(modelId: String): String =
        "${resolvedRootUrl()}/projects/${projectId.trim()}/locations/${location.trim()}/publishers/google/models/${modelId.trim()}:fetchPredictOperation"
}

/**
 * Official Google Vertex AI Veo API integration (`cloud.google.com/vertex-ai/generative-ai/docs/model-reference/veo-video-generation`):
 * - Submit: POST https://{location}-aiplatform.googleapis.com/v1/projects/{PROJECT_ID}/locations/{location}/publishers/google/models/{MODEL_ID}:predictLongRunning
 * - Poll:   POST https://{location}-aiplatform.googleapis.com/v1/projects/{PROJECT_ID}/locations/{location}/publishers/google/models/{MODEL_ID}:fetchPredictOperation
 *           with JSON body `{"operationName": "..."}`
 * - Auth:   `Authorization: Bearer <short-lived OAuth2 token>` supplied strictly at runtime via [accessTokenProvider]
 *           (never embeds service-account credentials or private API keys inside the Android APK).
 */
class VertexAiVeoCloudVideoProvider(
    private val context: Context,
    private val endpointConfigProvider: () -> VertexAiEndpointConfig,
    private val accessTokenProvider: suspend () -> String?,
    private val httpClient: OkHttpClient = defaultHttpClient(),
) : VideoGenerationProvider {

    override val providerId: String = DEFAULT_CLOUD_VIDEO_PROVIDER_ID
    override val displayName: String = "Google Vertex AI (Veo)"
    override val executionMode: CloudVideoExecutionMode
        get() = if (isConfiguredForRuntime()) {
            CloudVideoExecutionMode.REAL_PROVIDER_GENERATION
        } else {
            CloudVideoExecutionMode.BACKEND_GATEWAY_REQUIRED
        }
    override val capabilities: VideoGenerationProviderCapabilities = VideoGenerationProviderCapabilities()

    override fun isConfiguredForRuntime(): Boolean {
        val cfg = endpointConfigProvider()
        return cfg.isConfigured
    }

    override fun configurationStatusNoteEn(): String =
        if (isConfiguredForRuntime()) {
            "Vertex AI Veo endpoint (${endpointConfigProvider().location}) configured; runtime Bearer OAuth token provided by authorized backend session."
        } else {
            "Vertex AI Veo live execution requires Script 5 Ktor backend OAuth2 service-account gateway + GCP project configuration. No private keys or service-account JSON exist inside this APK."
        }

    override fun configurationStatusNoteFa(): String =
        if (isConfiguredForRuntime()) {
            "نقطه پایانی Vertex AI Veo تنظیم شده و توکن موقت OAuth2 از نشست امن بک‌اند تامین می‌شود."
        } else {
            "اجرای زنده Vertex AI Veo نیازمند اتصال درگاه بک‌اند اسکریپت ۵ (OAuth2 Service Account) و شناسه پروژه GCP است؛ هیچ کلید خصوصی یا فایل Service Account داخل APK وجود ندارد."
        }

    override fun validateRequest(request: VideoGenerationRequest): Result<VideoGenerationRequest> = runCatching {
        val trimmedPrompt = request.prompt.trim()
        require(trimmedPrompt.length >= CloudVideoLimits.MIN_PROMPT_LENGTH) {
            "Prompt must be at least ${CloudVideoLimits.MIN_PROMPT_LENGTH} characters."
        }
        require(trimmedPrompt.length <= capabilities.maxPromptLength) {
            "Prompt cannot exceed ${capabilities.maxPromptLength} characters."
        }
        val resolvedProviderId = request.providerId.ifBlank { providerId }
        require(resolvedProviderId == providerId) {
            "Unsupported cloud video provider '$resolvedProviderId'. Active provider: $providerId."
        }
        val resolvedModelId = request.modelId.ifBlank { DEFAULT_CLOUD_VIDEO_MODEL_ID }
        val modelSpec = capabilities.modelOrNull(resolvedModelId)
            ?: throw IllegalArgumentException("Unsupported Vertex AI Veo model '$resolvedModelId'.")

        val mode = request.effectiveMode
        require(mode in modelSpec.supportedModes) {
            "Model '$resolvedModelId' does not support mode ${mode.name}."
        }
        require(request.aspectRatio in modelSpec.supportedAspectRatios) {
            "Model '$resolvedModelId' does not support aspect ratio ${request.aspectRatio.apiLabel}."
        }
        require(request.durationSeconds in modelSpec.supportedDurationsSeconds) {
            "Model '$resolvedModelId' supports durations ${modelSpec.supportedDurationsSeconds}s, not ${request.durationSeconds}s."
        }
        require(request.resolution in modelSpec.supportedResolutions) {
            "Model '$resolvedModelId' supports resolutions ${modelSpec.supportedResolutions.map { it.apiLabel }}, not ${request.resolution.apiLabel}."
        }
        val trimmedMotion = request.motionGuidance.trim()
        val trimmedStyle = request.styleGuidance.trim()
        require(trimmedMotion.length <= CloudVideoLimits.MAX_GUIDANCE_LENGTH) {
            "Motion guidance exceeds ${CloudVideoLimits.MAX_GUIDANCE_LENGTH} characters."
        }
        require(trimmedStyle.length <= CloudVideoLimits.MAX_GUIDANCE_LENGTH) {
            "Style guidance exceeds ${CloudVideoLimits.MAX_GUIDANCE_LENGTH} characters."
        }

        request.copy(
            prompt = trimmedPrompt,
            motionGuidance = trimmedMotion,
            styleGuidance = trimmedStyle,
            providerId = resolvedProviderId,
            modelId = resolvedModelId,
        )
    }

    override fun estimateCost(request: VideoGenerationRequest): CloudVideoCostBreakdown {
        val modelSpec = capabilities.modelOrNull(request.modelId)
            ?: capabilities.supportedModels.first()
        val estUsd = modelSpec.estimatedCostUsd(
            durationSeconds = request.durationSeconds,
            resolution = request.resolution,
        )
        return CloudVideoCostBreakdown(
            estimatedCostUsd = estUsd,
            actualChargedCostUsd = null,
            actualCostAvailableFromProvider = false,
            pricingNoteEn = "ESTIMATED ONLY (~$${"%.2f".format(estUsd)} USD for ${request.durationSeconds}s @ ${request.resolution.apiLabel} on ${modelSpec.modelId}). Actual Vertex AI billing comes only from Google Cloud Billing.",
            pricingNoteFa = "فقط برآورد هزینه (~$${"%.2f".format(estUsd)} دلار برای ${request.durationSeconds} ثانیه، کیفیت ${request.resolution.apiLabel}). صورت‌حساب قطعی فقط از Google Cloud Billing صادر می‌شود.",
        )
    }

    override suspend fun submitOperation(request: VideoGenerationRequest): Result<ProviderOperationSubmission> =
        withContext(Dispatchers.IO) {
            runCatching {
                val validated = validateRequest(request).getOrThrow()
                val endpointConfig = endpointConfigProvider()
                if (!endpointConfig.isConfigured) {
                    throw CloudVideoProviderException(
                        message = "Vertex AI Veo project/location and Script 5 OAuth2 backend gateway are not configured. No service-account credentials are embedded in this APK.",
                        isRetryable = false,
                    )
                }
                val bearerToken = accessTokenProvider()?.trim()?.takeIf { it.isNotEmpty() }
                    ?: throw CloudVideoProviderException(
                        message = "Missing Vertex AI OAuth2 Bearer token from Script 5 backend session. Configure Script 5 backend authentication to execute live Vertex AI Veo requests.",
                        isRetryable = false,
                    )

                val modelSpec = capabilities.modelOrNull(validated.modelId)
                    ?: throw CloudVideoProviderException("Unknown Vertex AI Veo model ${validated.modelId}")

                val payload = buildSubmitRequestJson(validated, modelSpec)
                val endpoint = endpointConfig.predictLongRunningUrl(validated.modelId)
                val httpRequest = Request.Builder()
                    .url(endpoint)
                    .header("Authorization", "Bearer $bearerToken")
                    .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
                    .build()

                executeJsonRequest(httpRequest).let { bodyJson ->
                    val operationName = bodyJson.optString("name", "").trim()
                    if (operationName.isEmpty()) {
                        throw CloudVideoProviderException(
                            message = "Vertex AI predictLongRunning response omitted operation 'name'.",
                            isRetryable = false,
                        )
                    }
                    ProviderOperationSubmission(
                        providerJobId = operationName,
                        initialStatus = VideoGenerationStatus.QUEUED,
                        stageLabelEn = "Queued on Vertex AI Veo ($operationName)",
                        stageLabelFa = "در صف Vertex AI Veo ثبت شد",
                        progressFraction = null,
                    )
                }
            }
        }

    override suspend fun pollOperation(
        providerJobId: String,
        modelId: String,
    ): Result<ProviderOperationPollState> = withContext(Dispatchers.IO) {
        runCatching {
            val endpointConfig = endpointConfigProvider()
            if (!endpointConfig.isConfigured) {
                throw CloudVideoProviderException(
                    message = "Vertex AI endpoint is not configured for fetchPredictOperation.",
                    isRetryable = false,
                )
            }
            val bearerToken = accessTokenProvider()?.trim()?.takeIf { it.isNotEmpty() }
                ?: throw CloudVideoProviderException(
                    message = "Missing Vertex AI OAuth2 Bearer token for fetchPredictOperation.",
                    isRetryable = false,
                )

            val payload = JSONObject().put("operationName", providerJobId.trim())
            val url = endpointConfig.fetchPredictOperationUrl(modelId)
            val httpRequest = Request.Builder()
                .url(url)
                .header("Authorization", "Bearer $bearerToken")
                .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
                .build()

            parseFetchPredictOperationJson(executeJsonRequest(httpRequest))
        }
    }

    override suspend fun downloadOutput(
        succeeded: ProviderOperationPollState.Succeeded,
        tempOutputFile: File,
        isCancelled: () -> Boolean,
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            tempOutputFile.parentFile?.let { parent -> if (!parent.exists()) parent.mkdirs() }

            val inlineB64 = succeeded.inlineBase64Video?.takeIf { it.isNotBlank() }
            if (inlineB64 != null) {
                val bytes = Base64.decode(inlineB64, Base64.DEFAULT)
                FileOutputStream(tempOutputFile).use { out ->
                    out.write(bytes)
                    out.flush()
                }
                return@runCatching tempOutputFile
            }

            val rawUri = succeeded.downloadUri?.takeIf { it.isNotBlank() }
                ?: throw CloudVideoProviderException(
                    message = "Vertex AI Veo completed without video bytes or download URI.",
                    isRetryable = false,
                )

            val resolvedUrl = resolveDownloadUrl(rawUri)
            val bearerToken = accessTokenProvider()?.trim()?.takeIf { it.isNotEmpty() }
                ?: throw CloudVideoProviderException(
                    message = "Missing Vertex AI OAuth2 Bearer token to download output video.",
                    isRetryable = false,
                )

            val request = Request.Builder()
                .url(resolvedUrl)
                .header("Authorization", "Bearer $bearerToken")
                .get()
                .build()

            httpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    val code = response.code
                    val errText = response.body?.string()?.take(240).orEmpty()
                    throw CloudVideoProviderException(
                        message = "Failed to download Vertex AI Veo MP4 (HTTP $code): $errText",
                        isRetryable = code in RETRYABLE_HTTP_CODES,
                        httpStatusCode = code,
                    )
                }
                val body = response.body
                    ?: throw CloudVideoProviderException("Empty response body downloading MP4.", isRetryable = true)

                val contentLen = body.contentLength()
                if (contentLen > CloudVideoLimits.MAX_DOWNLOAD_VIDEO_BYTES) {
                    throw CloudVideoProviderException(
                        message = "Video download exceeds ${CloudVideoLimits.MAX_DOWNLOAD_VIDEO_BYTES} byte safety cap.",
                        isRetryable = false,
                    )
                }

                var totalWritten = 0L
                val buffer = ByteArray(16 * 1024)
                body.byteStream().use { input ->
                    FileOutputStream(tempOutputFile).use { out ->
                        while (true) {
                            if (isCancelled()) {
                                throw IllegalStateException("Cloud video download cancelled by user.")
                            }
                            val read = input.read(buffer)
                            if (read <= 0) break
                            totalWritten += read
                            if (totalWritten > CloudVideoLimits.MAX_DOWNLOAD_VIDEO_BYTES) {
                                throw CloudVideoProviderException(
                                    message = "Downloaded video stream exceeded ${CloudVideoLimits.MAX_DOWNLOAD_VIDEO_BYTES} byte cap.",
                                    isRetryable = false,
                                )
                            }
                            out.write(buffer, 0, read)
                        }
                        out.flush()
                    }
                }
            }
            tempOutputFile
        }
    }

    override suspend fun cancelOperation(providerJobId: String, modelId: String): Boolean {
        // Vertex AI Veo Publisher LongRunningOperation cancellation is not guaranteed remotely;
        // local polling & pending queue state are authoritatively cancelled.
        return false
    }

    internal fun buildSubmitRequestJson(
        validated: VideoGenerationRequest,
        modelSpec: CloudVideoModelCatalogEntry,
    ): JSONObject {
        val combinedPrompt = buildComposedPrompt(validated)
        val instanceJson = JSONObject().put("prompt", combinedPrompt)

        val refUriStr = validated.referenceImageUriString?.takeIf { it.isNotBlank() }
        if (refUriStr != null) {
            val (encodedImage, mimeType) = loadReferenceImageBase64(Uri.parse(refUriStr))
            instanceJson.put(
                "image",
                JSONObject()
                    .put("bytesBase64Encoded", encodedImage)
                    .put("mimeType", mimeType)
            )
        }

        val parametersJson = JSONObject()
            .put("sampleCount", 1)
            .put("aspectRatio", validated.aspectRatio.apiLabel)
            .put("durationSeconds", validated.durationSeconds)
        if (modelSpec.supportsResolutionParam) {
            parametersJson.put("resolution", validated.resolution.apiLabel)
        }

        return JSONObject()
            .put("instances", JSONArray().put(instanceJson))
            .put("parameters", parametersJson)
    }

    internal fun parseFetchPredictOperationJson(json: JSONObject): ProviderOperationPollState {
        val errorObj = json.optJSONObject("error")
        if (errorObj != null) {
            val code = errorObj.optInt("code", 0)
            val msg = errorObj.optString("message", "Vertex AI operation failed (code $code)")
            return ProviderOperationPollState.Failed(
                message = msg,
                isRetryable = code in RETRYABLE_HTTP_CODES,
            )
        }

        val done = json.optBoolean("done", false)
        if (!done) {
            val metadata = json.optJSONObject("metadata")
            val pct = when {
                metadata?.has("progressPercentage") == true -> metadata.optDouble("progressPercentage", Double.NaN)
                metadata?.has("progressPercent") == true -> metadata.optDouble("progressPercent", Double.NaN)
                else -> Double.NaN
            }
            val fraction = if (!pct.isNaN() && pct in 0.0..100.0) {
                (pct / 100.0).toFloat()
            } else {
                null
            }
            return ProviderOperationPollState.Running(
                status = VideoGenerationStatus.RUNNING,
                stageLabelEn = if (fraction != null) {
                    "Generating video on Vertex AI Veo (${(fraction * 100).toInt()}%)..."
                } else {
                    "Generating video on Vertex AI Veo (polling fetchPredictOperation)..."
                },
                stageLabelFa = if (fraction != null) {
                    "در حال تولید ویدیو در Vertex AI (${(fraction * 100).toInt()}٪)..."
                } else {
                    "در حال تولید ویدیو در Vertex AI (استعلام وضعیت)..."
                },
                progressFraction = fraction,
            )
        }

        val response = json.optJSONObject("response")
            ?: return ProviderOperationPollState.Failed(
                message = "Vertex AI Veo operation finished without a 'response' or 'error' payload.",
                isRetryable = false,
            )

        val filteredCount = response.optInt("raiMediaFilteredCount", 0)
        if (filteredCount > 0) {
            val reasons = response.optJSONArray("raiMediaFilteredReasons")
            val reason = reasons?.optString(0)?.takeIf { it.isNotBlank() }
                ?: "RAI safety filter blocked generated video"
            return ProviderOperationPollState.Failed(
                message = "Vertex AI safety filter blocked output: $reason",
                isRetryable = false,
            )
        }

        // Standard Vertex AI Veo response: response.videos[0] { bytesBase64Encoded | gcsUri | uri, mimeType }
        val videosArray = response.optJSONArray("videos") ?: response.optJSONArray("generatedVideos")
        val firstVideo = videosArray?.optJSONObject(0)
        if (firstVideo != null) {
            val mime = firstVideo.optString("mimeType", "video/mp4").ifBlank { "video/mp4" }
            val b64 = firstVideo.optString("bytesBase64Encoded", "").trim().ifBlank { null }
            val gcsUri = firstVideo.optString("gcsUri", "").trim().ifBlank { null }
            val uri = gcsUri ?: firstVideo.optString("uri", "").trim().ifBlank { null }
            if (b64 != null || uri != null) {
                return ProviderOperationPollState.Succeeded(
                    downloadUri = uri,
                    inlineBase64Video = b64,
                    mimeType = mime,
                )
            }
        }

        // Alternate nested generateVideoResponse shape
        val nestedSamples = response.optJSONObject("generateVideoResponse")?.optJSONArray("generatedSamples")
        val sampleVideo = nestedSamples?.optJSONObject(0)?.optJSONObject("video")
        if (sampleVideo != null) {
            val uri = sampleVideo.optString("uri", "").trim().ifBlank { null }
            val b64 = sampleVideo.optString("bytesBase64Encoded", "").trim().ifBlank { null }
            val mime = sampleVideo.optString("mimeType", "video/mp4").ifBlank { "video/mp4" }
            if (uri != null || b64 != null) {
                return ProviderOperationPollState.Succeeded(
                    downloadUri = uri,
                    inlineBase64Video = b64,
                    mimeType = mime,
                )
            }
        }

        return ProviderOperationPollState.Failed(
            message = "Vertex AI Veo operation completed without downloadable video URI or bytes.",
            isRetryable = false,
        )
    }

    internal fun resolveDownloadUrl(uri: String): String {
        val trimmed = uri.trim()
        if (!trimmed.startsWith("gs://")) return trimmed
        val withoutScheme = trimmed.removePrefix("gs://")
        val slashIdx = withoutScheme.indexOf('/')
        require(slashIdx > 0 && slashIdx < withoutScheme.length - 1) {
            "Malformed gs:// URI: $trimmed"
        }
        val bucket = withoutScheme.substring(0, slashIdx)
        val objPath = withoutScheme.substring(slashIdx + 1)
        val encodedObj = URLEncoder.encode(objPath, "UTF-8").replace("+", "%20")
        return "https://storage.googleapis.com/storage/v1/b/$bucket/o/$encodedObj?alt=media"
    }

    private fun executeJsonRequest(httpRequest: Request): JSONObject {
        try {
            httpClient.newCall(httpRequest).execute().use { response ->
                val rawBody = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    val code = response.code
                    val parsedMsg = runCatching {
                        JSONObject(rawBody).optJSONObject("error")?.optString("message")
                    }.getOrNull()?.takeIf { !it.isNullOrBlank() }
                        ?: rawBody.take(220).ifBlank { "HTTP $code" }
                    throw CloudVideoProviderException(
                        message = "Vertex AI Veo API error ($code): $parsedMsg",
                        isRetryable = code in RETRYABLE_HTTP_CODES,
                        httpStatusCode = code,
                    )
                }
                if (rawBody.isBlank()) {
                    throw CloudVideoProviderException("Empty JSON response from Vertex AI Veo API.", isRetryable = true)
                }
                return JSONObject(rawBody)
            }
        } catch (io: IOException) {
            throw CloudVideoProviderException(
                message = "Network error communicating with Vertex AI Veo API: ${io.message ?: "I/O failure"}",
                isRetryable = true,
                cause = io,
            )
        }
    }

    private fun buildComposedPrompt(request: VideoGenerationRequest): String = buildString {
        append(request.prompt)
        if (request.motionGuidance.isNotBlank()) {
            append("\nCamera/Motion guidance: ")
            append(request.motionGuidance)
        }
        if (request.styleGuidance.isNotBlank()) {
            append("\nVisual style: ")
            append(request.styleGuidance)
        }
    }

    private fun loadReferenceImageBase64(uri: Uri): Pair<String, String> {
        val resolver = context.contentResolver
        val rawMime = resolver.getType(uri) ?: "image/jpeg"
        val safeMime = when (rawMime.lowercase()) {
            "image/png", "image/jpeg", "image/webp" -> rawMime.lowercase()
            else -> "image/jpeg"
        }
        val bytes = resolver.openInputStream(uri)?.use { input ->
            val out = java.io.ByteArrayOutputStream()
            val buf = ByteArray(8 * 1024)
            var total = 0L
            while (true) {
                val read = input.read(buf)
                if (read <= 0) break
                total += read
                if (total > CloudVideoLimits.MAX_REFERENCE_IMAGE_BYTES) {
                    throw IllegalArgumentException(
                        "Reference image exceeds maximum ${CloudVideoLimits.MAX_REFERENCE_IMAGE_BYTES / (1024 * 1024)} MB limit."
                    )
                }
                out.write(buf, 0, read)
            }
            out.toByteArray()
        } ?: throw IllegalArgumentException("Could not read reference image from URI.")
        require(bytes.isNotEmpty()) { "Selected reference image is empty." }
        return Base64.encodeToString(bytes, Base64.NO_WRAP) to safeMime
    }

    companion object {
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        private val RETRYABLE_HTTP_CODES = setOf(408, 429, 500, 502, 503, 504)

        fun defaultHttpClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(30, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .writeTimeout(60, TimeUnit.SECONDS)
            .build()
    }
}
