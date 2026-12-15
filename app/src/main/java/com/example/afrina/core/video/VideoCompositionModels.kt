package com.example.afrina.core.video

/**
 * Explicitly distinguishes real on-device rendering from future cloud AI video or simulated output.
 * Local image-to-MP4 composition MUST always use [LOCAL_COMPOSITION].
 */
enum class VideoExecutionMode {
    LOCAL_COMPOSITION,
    CLOUD_GENERATIVE_VIDEO,
    SIMULATED,
}

enum class VideoOrientation(val width: Int, val height: Int) {
    PORTRAIT_720P(720, 1280),
    LANDSCAPE_720P(1280, 720),
}

enum class VideoTransitionType {
    CROSS_FADE,
    SLIDE_LEFT,
    CUT,
}

enum class SubtitlePosition {
    BOTTOM,
    CENTER,
    TOP,
}

enum class SubtitleTextAlignment {
    AUTO_BIDI,
    RTL,
    LTR,
    CENTER,
}

enum class VideoJobStatus {
    QUEUED,
    RUNNING,
    COMPLETED,
    FAILED,
    CANCELLED;

    val isTerminal: Boolean
        get() = this == COMPLETED || this == FAILED || this == CANCELLED
}

enum class AudioMuxStatus {
    NO_AUDIO_REQUESTED,
    AUDIO_MUXED_AAC,
    FAILED,
}

data class SubtitleStyle(
    val textColorArgb: Int = 0xFFF4EFE6.toInt(),
    val backgroundColorArgb: Int = 0xB81A1613.toInt(),
    val fontSizeSp: Float = 26f,
    val bold: Boolean = true,
    val position: SubtitlePosition = SubtitlePosition.BOTTOM,
    val alignment: SubtitleTextAlignment = SubtitleTextAlignment.AUTO_BIDI,
    val roundedPill: Boolean = true,
    val kineticCaptionsEnabled: Boolean = false,
    val kineticHighlightColorArgb: Int = 0xFFD6B58A.toInt(),
)

data class TimedSubtitleCue(
    val id: String,
    val text: String,
    val startTimeMs: Long,
    val endTimeMs: Long,
    val style: SubtitleStyle? = null,
)

data class AudioTrackSpec(
    val uriString: String,
    val displayName: String,
    val mimeType: String? = null,
    val trimStartMs: Long = 0L,
    val trimEndMs: Long? = null,
    val volume: Float = 1.0f,
    val fadeInMs: Long = 0L,
    val fadeOutMs: Long = 0L,
    val loopToMatchVideo: Boolean = true,
)

data class VideoImageItem(
    val uriString: String,
    val caption: String = "",
    val overlayPipUriString: String? = null,
    val overlayTag: String? = null,
)

data class VideoTrimSpec(
    val clipId: String,
    val sourceUriString: String,
    val trimStartMs: Long = 0L,
    val trimEndMs: Long? = null,
    val cutActive: Boolean = true,
    val volume: Float = 1.0f,
)

data class VideoCompositionRequest(
    val jobId: String,
    val title: String = "AFRINA Local Export",
    val images: List<VideoImageItem>,
    val videoClips: List<VideoTrimSpec> = emptyList(),
    val orientation: VideoOrientation = VideoOrientation.PORTRAIT_720P,
    val perImageDurationMs: Long = 3_000L,
    val fps: Int = 24,
    val transitionType: VideoTransitionType = VideoTransitionType.CROSS_FADE,
    val transitionDurationMs: Long = 500L,
    val kenBurnsEnabled: Boolean = true,
    val globalCaption: String = "",
    val subtitleStyle: SubtitleStyle = SubtitleStyle(),
    val subtitleCues: List<TimedSubtitleCue> = emptyList(),
    val audioTrack: AudioTrackSpec? = null,
    val beatSyncEnabled: Boolean = false,
    val bpm: Int = 120,
)

data class ValidatedImageMetadata(
    val uriString: String,
    val mimeType: String,
    val width: Int,
    val height: Int,
    val caption: String,
    val overlayPipUriString: String? = null,
    val overlayTag: String? = null,
)

data class ValidatedAudioMetadata(
    val uriString: String,
    val mimeType: String,
    val sourceDurationMs: Long,
    val trimStartMs: Long,
    val trimEndMs: Long,
    val volume: Float,
    val fadeInMs: Long,
    val fadeOutMs: Long,
    val loopToMatchVideo: Boolean,
)

data class ValidatedVideoPlan(
    val request: VideoCompositionRequest,
    val images: List<ValidatedImageMetadata>,
    val audio: ValidatedAudioMetadata?,
    val effectiveTransitionMs: Long,
    val totalFrames: Int,
    val totalDurationMs: Long,
)

data class VideoOutputMetadata(
    val outputUriString: String,
    val filePath: String,
    val fileSizeBytes: Long,
    val durationMs: Long,
    val width: Int,
    val height: Int,
    val hasVideoTrack: Boolean,
    val hasAudioTrack: Boolean,
    val videoMimeType: String,
    val audioMimeType: String?,
    val audioStatus: AudioMuxStatus,
    val verifiedAtEpochMs: Long,
)

data class VideoCompositionJob(
    val jobId: String,
    val title: String,
    val status: VideoJobStatus,
    val progress: Float,
    val stageLabelEn: String,
    val stageLabelFa: String,
    val executionMode: VideoExecutionMode = VideoExecutionMode.LOCAL_COMPOSITION,
    val engineLabel: String = "Android MediaCodec H.264 + MediaMuxer (Local)",
    val orientation: VideoOrientation,
    val imageCount: Int,
    val audioAttached: Boolean,
    val audioStatus: AudioMuxStatus,
    val outputMetadata: VideoOutputMetadata? = null,
    val errorMessage: String? = null,
    val createdAtEpochMs: Long,
    val updatedAtEpochMs: Long,
)

data class VideoChapterSegment(
    val chapterId: String,
    val chapterTitle: String,
    val segmentIndex: Int,
    val startTimeMs: Long,
    val durationMs: Long,
    val prompt: String,
    val referenceImageUriString: String? = null,
    val isCompleted: Boolean = false,
    val outputFilePath: String? = null,
)

data class LongFormProductionPlan(
    val projectId: String,
    val projectTitle: String,
    val totalDurationSeconds: Int,
    val orientation: VideoOrientation,
    val chapters: List<VideoChapterSegment>,
    val currentCheckpointIndex: Int = 0,
)

