package com.example.afrina.core.image

import java.io.File

data class GeneratedProviderImage(
    val tempFile: File,
    val mimeType: String,
    val costBreakdown: ImageCostBreakdown,
    val modelTextNote: String? = null,
)

/**
 * Provider abstraction for real AI image generation.
 * Never invent capabilities, models, or fake results when credentials or billing plans are missing.
 */
interface ImageGenerationProvider {
    val providerId: String
    val displayName: String
    val executionMode: ImageExecutionMode
    val capabilities: ImageGenerationCapabilities

    fun isConfiguredForRuntime(): Boolean
    fun configurationStatusNoteEn(): String
    fun configurationStatusNoteFa(): String

    fun validateRequest(request: ImageGenerationRequest): Result<ImageGenerationRequest>
    fun estimateCost(request: ImageGenerationRequest): ImageCostBreakdown

    suspend fun generate(
        request: ImageGenerationRequest,
        tempOutputFile: File,
        onProgress: suspend (Float, String, String) -> Unit,
        isCancelled: () -> Boolean,
    ): Result<GeneratedProviderImage>
}

interface ImageGenerationOutputVerifier {
    fun verify(file: File, outputUriString: String): Result<ImageOutputMetadata>
}

interface ImageGenerationPort {
    fun activeProvider(): ImageGenerationProvider
    fun validate(request: ImageGenerationRequest): Result<ImageGenerationRequest>
    fun estimateCost(request: ImageGenerationRequest): ImageCostBreakdown

    suspend fun execute(
        request: ImageGenerationRequest,
        tempOutputFile: File,
        finalOutputFile: File,
        finalOutputUriString: String,
        onProgress: suspend (Float, String, String) -> Unit,
        isCancelled: () -> Boolean,
    ): Result<ImageGenerationResult>
}
