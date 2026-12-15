package com.example.afrina.core.video

import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import java.io.File

/**
 * Verifies real MP4 container output on disk before allowing a job to reach COMPLETED.
 * Confirms existence, non-zero size, valid MP4 header, MediaExtractor tracks/samples, and duration.
 */
class AndroidVideoOutputVerifier : VideoOutputVerifier {

    override fun verify(
        outputFile: File,
        outputUriString: String,
        expectedWidth: Int,
        expectedHeight: Int,
        expectAudioTrack: Boolean,
        audioStatus: AudioMuxStatus,
    ): Result<VideoOutputMetadata> = runCatching {
        check(outputFile.exists() && outputFile.isFile) {
            "Exported MP4 does not exist: ${outputFile.absolutePath}"
        }
        val fileSize = outputFile.length()
        check(fileSize > 64L) {
            "Exported MP4 is too small or empty ($fileSize bytes)."
        }

        // Verify ISO Base Media File Format header ('ftyp' box at offset 4)
        val header = ByteArray(12)
        outputFile.inputStream().use { input ->
            val read = input.read(header)
            check(read >= 8 && header[4] == 'f'.code.toByte() && header[5] == 't'.code.toByte() &&
                header[6] == 'y'.code.toByte() && header[7] == 'p'.code.toByte()) {
                "File does not contain a valid MP4 ftyp header."
            }
        }

        val extractor = MediaExtractor()
        var videoMime: String? = null
        var audioMime: String? = null
        var width = expectedWidth
        var height = expectedHeight
        var durationUs = 0L

        try {
            extractor.setDataSource(outputFile.absolutePath)
            for (i in 0 until extractor.trackCount) {
                val fmt = extractor.getTrackFormat(i)
                val mime = fmt.getString(MediaFormat.KEY_MIME) ?: continue
                when {
                    mime.startsWith("video/") && videoMime == null -> {
                        videoMime = mime
                        if (fmt.containsKey(MediaFormat.KEY_WIDTH)) width = fmt.getInteger(MediaFormat.KEY_WIDTH)
                        if (fmt.containsKey(MediaFormat.KEY_HEIGHT)) height = fmt.getInteger(MediaFormat.KEY_HEIGHT)
                        if (fmt.containsKey(MediaFormat.KEY_DURATION)) {
                            durationUs = maxOf(durationUs, fmt.getLong(MediaFormat.KEY_DURATION))
                        }
                        extractor.selectTrack(i)
                        check(extractor.sampleTime >= 0L) {
                            "Video track exists but contains zero readable samples."
                        }
                        extractor.unselectTrack(i)
                    }
                    mime.startsWith("audio/") && audioMime == null -> {
                        audioMime = mime
                        if (fmt.containsKey(MediaFormat.KEY_DURATION)) {
                            durationUs = maxOf(durationUs, fmt.getLong(MediaFormat.KEY_DURATION))
                        }
                        extractor.selectTrack(i)
                        check(extractor.sampleTime >= 0L) {
                            "Audio track exists but contains zero readable samples."
                        }
                        extractor.unselectTrack(i)
                    }
                }
            }
        } finally {
            runCatching { extractor.release() }
        }

        val resolvedVideoMime = videoMime
            ?: throw IllegalStateException("Verified file has no playable video track.")
        if (expectAudioTrack) {
            check(audioMime != null) {
                "Audio track was requested but exported MP4 contains no audio track."
            }
        }

        val retriever = MediaMetadataRetriever()
        var retrieverDurationMs = durationUs / 1_000L
        try {
            retriever.setDataSource(outputFile.absolutePath)
            val hasVideo = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO)
            check(hasVideo == "yes") { "MediaMetadataRetriever reports no video track." }
            if (expectAudioTrack) {
                val hasAudio = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO)
                check(hasAudio == "yes") { "MediaMetadataRetriever reports no audio track." }
            }
            val parsedDuration = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull() ?: 0L
            if (parsedDuration > 0L) {
                retrieverDurationMs = parsedDuration
            }
        } finally {
            runCatching { retriever.release() }
        }

        check(retrieverDurationMs > 0L) {
            "Exported MP4 duration is invalid ($retrieverDurationMs ms)."
        }
        check(width > 0 && height > 0) {
            "Exported MP4 dimensions are invalid (${width}x${height})."
        }

        VideoOutputMetadata(
            outputUriString = outputUriString,
            filePath = outputFile.absolutePath,
            fileSizeBytes = fileSize,
            durationMs = retrieverDurationMs,
            width = width,
            height = height,
            hasVideoTrack = true,
            hasAudioTrack = audioMime != null,
            videoMimeType = resolvedVideoMime,
            audioMimeType = audioMime,
            audioStatus = audioStatus,
            verifiedAtEpochMs = System.currentTimeMillis(),
        )
    }
}
