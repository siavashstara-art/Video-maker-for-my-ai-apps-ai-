package com.example.afrina.core.cloudvideo

import java.io.File

data class ProviderOperationSubmission(
    val providerJobId: String,
    val initialStatus: VideoGenerationStatus = VideoGenerationStatus.QUEUED,
    val stageLabelEn: String,
    val stageLabelFa: String,
    val progressFraction: Float? = null,
)

sealed interface ProviderOperationPollState {
    data class Running(
        val status: VideoGenerationStatus = VideoGenerationStatus.RUNNING,
        val stageLabelEn: String,
        val stageLabelFa: String,
        val progressFraction: Float? = null,
    ) : ProviderOperationPollState

    data class Succeeded(
        val downloadUri: String? = null,
        val inlineBase64Video: String? = null,
        val mimeType: String = "video/mp4",
    ) : ProviderOperationPollState

    data class Failed(
        val message: String,
        val isRetryable: Boolean = false,
    ) : ProviderOperationPollState
}

class CloudVideoProviderException(
    message: String,
    val isRetryable: Boolean = false,
    val httpStatusCode: Int? = null,
    cause: Throwable? = null,
) : IllegalStateException(message, cause)

interface VideoGenerationProvider {
    val providerId: String
    val displayName: String
    val executionMode: CloudVideoExecutionMode
    val capabilities: VideoGenerationProviderCapabilities

    fun isConfiguredForRuntime(): Boolean
    fun configurationStatusNoteEn(): String
    fun configurationStatusNoteFa(): String
    fun validateRequest(request: VideoGenerationRequest): Result<VideoGenerationRequest>
    fun estimateCost(request: VideoGenerationRequest): CloudVideoCostBreakdown

    suspend fun submitOperation(request: VideoGenerationRequest): Result<ProviderOperationSubmission>
    suspend fun pollOperation(providerJobId: String, modelId: String): Result<ProviderOperationPollState>
    suspend fun downloadOutput(
        succeeded: ProviderOperationPollState.Succeeded,
        tempOutputFile: File,
        isCancelled: () -> Boolean,
    ): Result<File>

    suspend fun cancelOperation(providerJobId: String, modelId: String): Boolean
}

interface VideoGenerationOutputVerifier {
    fun verify(
        outputFile: File,
        outputUriString: String,
    ): Result<CloudVideoOutputMetadata>
}

interface VideoGenerationPort {
    fun activeProvider(): VideoGenerationProvider
    fun validate(request: VideoGenerationRequest): Result<VideoGenerationRequest>
    fun estimateCost(request: VideoGenerationRequest): CloudVideoCostBreakdown
    suspend fun submitOperation(request: VideoGenerationRequest): Result<ProviderOperationSubmission>
    suspend fun pollOperation(providerJobId: String, modelId: String): Result<ProviderOperationPollState>
    suspend fun downloadAndVerify(
        providerJobId: String,
        request: VideoGenerationRequest,
        succeeded: ProviderOperationPollState.Succeeded,
        tempOutputFile: File,
        finalOutputFile: File,
        finalOutputUriString: String,
        isCancelled: () -> Boolean,
    ): Result<VideoGenerationResult>

    suspend fun cancelRemote(providerJobId: String, modelId: String): Boolean
}

/**
 * Clean Script 5 backend transport contract.
 * Keeps Android APK free of service-account JSON or private API keys:
 * Script 5 (Ktor backend) exchanges service-account IAM credentials server-side
 * and brokers Vertex AI Veo /api/v1/videos/generations requests cleanly.
 */
interface CloudVideoBackendTransport {
    val transportId: String
    val isGatewayConnected: Boolean
    val requiredEndpointContract: String
    fun statusDescriptionEn(): String
    fun statusDescriptionFa(): String
    suspend fun fetchShortLivedAccessToken(): String?
}

class PreparedKtorCloudVideoTransport(
    private val gatewayBaseUrl: String? = null,
) : CloudVideoBackendTransport {
    override val transportId: String = "afrina-ktor-v1-vertex-veo-gateway"
    override val isGatewayConnected: Boolean = !gatewayBaseUrl.isNullOrBlank()
    override val requiredEndpointContract: String =
        "POST /api/v1/videos/generations, GET /api/v1/videos/generations/{jobId}, POST /api/v1/videos/generations/{jobId}/cancel"

    override fun statusDescriptionEn(): String =
        if (isGatewayConnected) {
            "Connected to AFRINA Ktor Backend Gateway ($gatewayBaseUrl) for authenticated Vertex AI Veo execution."
        } else {
            "Script 5 dependency: AFRINA Ktor backend gateway ($requiredEndpointContract) is required for live Vertex AI OAuth2 service-account execution. Zero service-account credentials are stored inside the Android APK."
        }

    override fun statusDescriptionFa(): String =
        if (isGatewayConnected) {
            "متصل به درگاه بک‌اند Ktor آفرینا برای اجرای امن Vertex AI Veo."
        } else {
            "وابسته به فاز ۵ (بک‌اند Ktor): برای اجرای زنده Vertex AI Veo، درگاه امن سرور لازم است؛ هیچ کلید یا فایل Service Account داخل APK قرار داده نشده است."
        }

    override suspend fun fetchShortLivedAccessToken(): String? = null
}

class DefaultVideoGenerationPort(
    private val provider: VideoGenerationProvider,
    private val verifier: VideoGenerationOutputVerifier,
) : VideoGenerationPort {

    override fun activeProvider(): VideoGenerationProvider = provider

    override fun validate(request: VideoGenerationRequest): Result<VideoGenerationRequest> =
        provider.validateRequest(request)

    override fun estimateCost(request: VideoGenerationRequest): CloudVideoCostBreakdown =
        provider.estimateCost(request)

    override suspend fun submitOperation(request: VideoGenerationRequest): Result<ProviderOperationSubmission> =
        provider.submitOperation(request)

    override suspend fun pollOperation(providerJobId: String, modelId: String): Result<ProviderOperationPollState> =
        provider.pollOperation(providerJobId, modelId)

    override suspend fun downloadAndVerify(
        providerJobId: String,
        request: VideoGenerationRequest,
        succeeded: ProviderOperationPollState.Succeeded,
        tempOutputFile: File,
        finalOutputFile: File,
        finalOutputUriString: String,
        isCancelled: () -> Boolean,
    ): Result<VideoGenerationResult> {
        if (isCancelled()) {
            return Result.failure(IllegalStateException("Cloud video download cancelled by user."))
        }
        val downloaded = provider.downloadOutput(
            succeeded = succeeded,
            tempOutputFile = tempOutputFile,
            isCancelled = isCancelled,
        ).getOrElse { err ->
            runCatching { tempOutputFile.delete() }
            return Result.failure(err)
        }

        if (isCancelled()) {
            runCatching { downloaded.delete() }
            return Result.failure(IllegalStateException("Cloud video verification cancelled by user."))
        }

        val verified = verifier.verify(
            outputFile = downloaded,
            outputUriString = finalOutputUriString,
        ).getOrElse { err ->
            runCatching { downloaded.delete() }
            return Result.failure(err)
        }

        val promoted = promoteAtomic(downloaded, finalOutputFile, finalOutputUriString, verified)
            .getOrElse { err ->
                runCatching { downloaded.delete() }
                runCatching { finalOutputFile.delete() }
                return Result.failure(err)
            }

        return Result.success(
            VideoGenerationResult(
                providerId = provider.providerId,
                modelId = request.modelId,
                providerJobId = providerJobId,
                executionMode = provider.executionMode,
                costBreakdown = provider.estimateCost(request),
                outputMetadata = promoted,
            )
        )
    }

    override suspend fun cancelRemote(providerJobId: String, modelId: String): Boolean =
        provider.cancelOperation(providerJobId, modelId)

    private fun promoteAtomic(
        tempFile: File,
        finalFile: File,
        finalOutputUriString: String,
        tempMetadata: CloudVideoOutputMetadata,
    ): Result<CloudVideoOutputMetadata> = runCatching {
        finalFile.parentFile?.let { parent -> if (!parent.exists()) parent.mkdirs() }
        if (finalFile.exists()) finalFile.delete()
        if (!tempFile.renameTo(finalFile)) {
            tempFile.copyTo(finalFile, overwrite = true)
            tempFile.delete()
        }
        verifier.verify(finalFile, finalOutputUriString).getOrThrow().copy(
            verifiedAtEpochMs = tempMetadata.verifiedAtEpochMs,
        )
    }
}
