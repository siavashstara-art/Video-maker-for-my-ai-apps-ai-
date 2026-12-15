package com.example.afrina.core.cloudvideo

import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import java.io.File
import java.security.MessageDigest

/**
 * Verifies real downloaded cloud MP4 files before allowing a job to transition to COMPLETED.
 * Enforces file existence, non-zero size, valid MP4 ftyp header, supported video codec,
 * MediaExtractor track + readable sample inspection, and MediaMetadataRetriever positive dimensions/duration.
 */
class AndroidVideoGenerationOutputVerifier : VideoGenerationOutputVerifier {

    override fun verify(
        outputFile: File,
        outputUriString: String,
    ): Result<CloudVideoOutputMetadata> = runCatching {
        check(outputFile.exists() && outputFile.isFile) {
            "Cloud video file does not exist: ${outputFile.absolutePath}"
        }
        val fileSize = outputFile.length()
        check(fileSize > MIN_VALID_VIDEO_BYTES) {
            "Cloud video file is empty or too small ($fileSize bytes)."
        }

        // Verify ISO Base Media File Format header ('ftyp' at byte offset 4..7)
        val header = ByteArray(12)
        outputFile.inputStream().use { input ->
            val read = input.read(header)
            check(
                read >= 8 &&
                    header[4] == 'f'.code.toByte() &&
                    header[5] == 't'.code.toByte() &&
                    header[6] == 'y'.code.toByte() &&
                    header[7] == 'p'.code.toByte()
            ) {
                "File does not have a valid MP4 'ftyp' container header."
            }
        }

        val extractor = MediaExtractor()
        var videoMime: String? = null
        var hasAudioTrack = false
        var width = 0
        var height = 0
        var durationUs = 0L

        try {
            extractor.setDataSource(outputFile.absolutePath)
            val trackCount = extractor.trackCount
            check(trackCount > 0) { "MP4 container has zero media tracks." }
            for (i in 0 until trackCount) {
                val format = extractor.getTrackFormat(i)
                val mime = format.getString(MediaFormat.KEY_MIME) ?: continue
                when {
                    mime.startsWith("video/") && videoMime == null -> {
                        check(mime in SUPPORTED_VIDEO_MIMES) {
                            "Unsupported cloud video codec '$mime'."
                        }
                        videoMime = mime
                        if (format.containsKey(MediaFormat.KEY_WIDTH)) {
                            width = format.getInteger(MediaFormat.KEY_WIDTH)
                        }
                        if (format.containsKey(MediaFormat.KEY_HEIGHT)) {
                            height = format.getInteger(MediaFormat.KEY_HEIGHT)
                        }
                        if (format.containsKey(MediaFormat.KEY_DURATION)) {
                            durationUs = maxOf(durationUs, format.getLong(MediaFormat.KEY_DURATION))
                        }
                        extractor.selectTrack(i)
                        check(extractor.sampleTime >= 0L) {
                            "Video track '$mime' has zero readable media samples."
                        }
                        extractor.unselectTrack(i)
                    }
                    mime.startsWith("audio/") -> {
                        hasAudioTrack = true
                    }
                }
            }
        } finally {
            runCatching { extractor.release() }
        }

        val resolvedVideoMime = videoMime
            ?: throw IllegalStateException("Verified file contains no readable video track.")

        val retriever = MediaMetadataRetriever()
        var durationMs = durationUs / 1_000L
        try {
            retriever.setDataSource(outputFile.absolutePath)
            val hasVideo = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO)
            check(hasVideo == "yes") {
                "MediaMetadataRetriever reports no video stream."
            }
            val parsedDuration = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull() ?: 0L
            if (parsedDuration > 0L) {
                durationMs = parsedDuration
            }
            if (width <= 0) {
                width = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
                    ?.toIntOrNull() ?: 0
            }
            if (height <= 0) {
                height = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
                    ?.toIntOrNull() ?: 0
            }
        } finally {
            runCatching { retriever.release() }
        }

        check(durationMs > 0L) {
            "Cloud video duration is invalid ($durationMs ms)."
        }
        check(width > 0 && height > 0) {
            "Cloud video dimensions are invalid (${width}x${height})."
        }

        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(16 * 1024)
        outputFile.inputStream().use { input ->
            while (true) {
                val read = input.read(buffer)
                if (read <= 0) break
                digest.update(buffer, 0, read)
            }
        }
        val sha256Hex = digest.digest().joinToString("") { "%02x".format(it) }

        CloudVideoOutputMetadata(
            outputUriString = outputUriString,
            filePath = outputFile.absolutePath,
            fileSizeBytes = fileSize,
            durationMs = durationMs,
            width = width,
            height = height,
            hasAudioTrack = hasAudioTrack,
            videoMimeType = resolvedVideoMime,
            sha256Hex = sha256Hex,
            verifiedAtEpochMs = System.currentTimeMillis(),
        )
    }

    private companion object {
        const val MIN_VALID_VIDEO_BYTES = 64L
        val SUPPORTED_VIDEO_MIMES = setOf(
            "video/avc",
            "video/hevc",
            "video/mp4v-es",
            "video/x-vnd.on2.vp8",
            "video/x-vnd.on2.vp9",
            "video/av01",
        )
    }
}
