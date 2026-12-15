package com.example.afrina.core.video

import java.io.File

/**
 * Verifies that an exported MP4 file exists on disk, is non-empty,
 * and contains real playable video (and audio if requested) tracks.
 */
interface VideoOutputVerifier {
    fun verify(
        outputFile: File,
        outputUriString: String,
        expectedWidth: Int,
        expectedHeight: Int,
        expectAudioTrack: Boolean,
        audioStatus: AudioMuxStatus,
    ): Result<VideoOutputMetadata>
}

/**
 * Separated local video composition engine contract:
 * - request validation (image formats, dimensions, audio compatibility, limits, storage)
 * - composition execution (cancellable, streaming, bounded RAM)
 * - progress reporting
 * - cancellation & cleanup
 * - output verification
 *
 * Intentionally kept separate from [com.example.afrina.core.ai.PersonaAiRouter] so local
 * deterministic media rendering is never conflated with generative cloud AI inference.
 */
interface VideoCompositionPort {
    val executionMode: VideoExecutionMode
    val engineName: String

    suspend fun validateRequest(
        request: VideoCompositionRequest,
        outputDirectory: File,
    ): Result<ValidatedVideoPlan>

    suspend fun compose(
        plan: ValidatedVideoPlan,
        tempWorkingDir: File,
        finalOutputFile: File,
        finalOutputUriString: String,
        onProgress: suspend (progress: Float, stageEn: String, stageFa: String) -> Unit,
        isCancelled: () -> Boolean,
    ): Result<VideoOutputMetadata>
}

object VideoExportLimits {
    const val MIN_IMAGES = 1
    const val MAX_IMAGES = 20
    const val MIN_IMAGE_DURATION_MS = 1_500L
    const val MAX_IMAGE_DURATION_MS = 15_000L
    const val MAX_TOTAL_DURATION_MS = 180_000L
    const val MIN_FREE_STORAGE_BYTES = 32L * 1024L * 1024L
    const val MIN_FPS = 15
    const val MAX_FPS = 30
    const val MAX_VOLUME = 2.0f
    const val MAX_FADE_DURATION_MS = 5_000L
    const val VIDEO_BITRATE_720P = 3_500_000
    const val AUDIO_SAMPLE_RATE_HZ = 44_100
    const val AUDIO_CHANNEL_COUNT = 2
    const val AUDIO_BITRATE_AAC = 128_000
}
