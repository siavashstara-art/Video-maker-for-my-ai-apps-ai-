package com.example.afrina.core.video

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import java.io.File
import java.nio.ByteBuffer

/**
 * Combines encoded H.264 video-only MP4 and AAC-LC audio-only M4A into a single
 * interleaved MPEG-4 container without codec format contention or Audio/Video encoder deadlock.
 */
object Mp4TrackMuxer {

    private const val SAMPLE_BUFFER_BYTES = 1024 * 1024

    fun muxVideoAndAudio(
        videoMp4File: File,
        audioM4aFile: File,
        outputMp4File: File,
        maxDurationUs: Long,
        isCancelled: () -> Boolean,
    ): Result<File> = runCatching {
        if (outputMp4File.exists()) outputMp4File.delete()

        val videoExtractor = MediaExtractor()
        val audioExtractor = MediaExtractor()
        var muxer: MediaMuxer? = null
        var muxerStarted = false

        try {
            videoExtractor.setDataSource(videoMp4File.absolutePath)
            val vTrackSrc = findTrackByPrefix(videoExtractor, "video/")
            check(vTrackSrc >= 0) { "Temporary video track missing during MP4 mux." }
            videoExtractor.selectTrack(vTrackSrc)

            audioExtractor.setDataSource(audioM4aFile.absolutePath)
            val aTrackSrc = findTrackByPrefix(audioExtractor, "audio/")
            check(aTrackSrc >= 0) { "Temporary audio track missing during MP4 mux." }
            audioExtractor.selectTrack(aTrackSrc)

            muxer = MediaMuxer(outputMp4File.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            val vTrackDst = muxer.addTrack(videoExtractor.getTrackFormat(vTrackSrc))
            val aTrackDst = muxer.addTrack(audioExtractor.getTrackFormat(aTrackSrc))
            muxer.start()
            muxerStarted = true

            val buffer = ByteBuffer.allocateDirect(SAMPLE_BUFFER_BYTES)
            val info = MediaCodec.BufferInfo()

            var videoDone = false
            var audioDone = false

            while (!videoDone || !audioDone) {
                if (isCancelled()) throw InterruptedException("MP4 muxing cancelled")

                val vPts = if (!videoDone) videoExtractor.sampleTime else Long.MAX_VALUE
                val aPts = if (!audioDone) audioExtractor.sampleTime else Long.MAX_VALUE

                if (vPts < 0L) videoDone = true
                if (aPts < 0L || (maxDurationUs > 0L && aPts > maxDurationUs)) audioDone = true
                if (videoDone && audioDone) break

                val writeVideo = !videoDone && (audioDone || vPts <= aPts)
                if (writeVideo) {
                    buffer.clear()
                    val size = videoExtractor.readSampleData(buffer, 0)
                    if (size < 0) {
                        videoDone = true
                    } else {
                        info.set(
                            0,
                            size,
                            videoExtractor.sampleTime.coerceAtLeast(0L),
                            mapSampleFlags(videoExtractor.sampleFlags),
                        )
                        buffer.position(0)
                        buffer.limit(size)
                        muxer.writeSampleData(vTrackDst, buffer, info)
                        videoExtractor.advance()
                    }
                } else if (!audioDone) {
                    buffer.clear()
                    val size = audioExtractor.readSampleData(buffer, 0)
                    if (size < 0) {
                        audioDone = true
                    } else {
                        val pts = audioExtractor.sampleTime.coerceAtLeast(0L)
                        if (maxDurationUs <= 0L || pts <= maxDurationUs) {
                            info.set(
                                0,
                                size,
                                pts,
                                mapSampleFlags(audioExtractor.sampleFlags),
                            )
                            buffer.position(0)
                            buffer.limit(size)
                            muxer.writeSampleData(aTrackDst, buffer, info)
                        }
                        audioExtractor.advance()
                    }
                }
            }

            check(outputMp4File.exists() && outputMp4File.length() > 0L) {
                "Muxed MP4 file is empty."
            }
            outputMp4File
        } finally {
            if (muxerStarted) {
                runCatching { muxer?.stop() }
            }
            runCatching { muxer?.release() }
            runCatching { videoExtractor.release() }
            runCatching { audioExtractor.release() }
        }
    }

    private fun mapSampleFlags(extractorFlags: Int): Int {
        var flags = 0
        if ((extractorFlags and MediaExtractor.SAMPLE_FLAG_SYNC) != 0) {
            flags = flags or MediaCodec.BUFFER_FLAG_KEY_FRAME
        }
        return flags
    }

    private fun findTrackByPrefix(extractor: MediaExtractor, prefix: String): Int {
        for (i in 0 until extractor.trackCount) {
            val mime = extractor.getTrackFormat(i).getString(MediaFormat.KEY_MIME)
            if (mime != null && mime.startsWith(prefix)) return i
        }
        return -1
    }
}
