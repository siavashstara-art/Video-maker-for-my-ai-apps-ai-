package com.example.afrina.core.video

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.min
import kotlin.math.roundToInt

data class AudioProbeInfo(
    val mimeType: String,
    val durationMs: Long,
    val sampleRate: Int,
    val channelCount: Int,
)

/**
 * Streaming MediaExtractor + MediaCodec decoder + PCM resampler/gain/fade processor + AAC-LC encoder.
 * Never loads the full decoded audio track into memory; streams fixed-size PCM frames.
 */
object StreamingAudioTranscoder {

    private const val CODEC_TIMEOUT_US = 10_000L
    private const val TARGET_MIME_AAC = MediaFormat.MIMETYPE_AUDIO_AAC
    private const val TARGET_SAMPLE_RATE = VideoExportLimits.AUDIO_SAMPLE_RATE_HZ
    private const val TARGET_CHANNELS = VideoExportLimits.AUDIO_CHANNEL_COUNT
    private const val AAC_FRAME_SAMPLES = 1024
    private const val AAC_FRAME_BYTES = AAC_FRAME_SAMPLES * TARGET_CHANNELS * 2

    fun inspectAudioMetadata(context: Context, uriString: String): Result<AudioProbeInfo> = runCatching {
        val uri = Uri.parse(uriString)
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(context, uri, null)
            val audioTrackIndex = findAudioTrackIndex(extractor)
            require(audioTrackIndex >= 0) { "Selected file contains no compatible audio track." }
            val format = extractor.getTrackFormat(audioTrackIndex)
            val mime = format.getString(MediaFormat.KEY_MIME)
                ?: throw IllegalArgumentException("Audio track MIME type is missing.")
            val durationUs = if (format.containsKey(MediaFormat.KEY_DURATION)) {
                format.getLong(MediaFormat.KEY_DURATION)
            } else {
                0L
            }
            val sampleRate = if (format.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            } else {
                TARGET_SAMPLE_RATE
            }
            val channels = if (format.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            } else {
                1
            }

            // Verify a compatible platform decoder exists before accepting the file
            val decoderName = MediaCodecList(MediaCodecList.REGULAR_CODECS).findDecoderForFormat(format)
            if (decoderName == null) {
                val probe = MediaCodec.createDecoderByType(mime)
                probe.release()
            }

            AudioProbeInfo(
                mimeType = mime,
                durationMs = (durationUs / 1_000L).coerceAtLeast(0L),
                sampleRate = sampleRate.coerceAtLeast(8_000),
                channelCount = channels.coerceIn(1, 8),
            )
        } finally {
            runCatching { extractor.release() }
        }
    }

    fun transcodeAndTrimToAacM4a(
        context: Context,
        audio: ValidatedAudioMetadata,
        targetVideoDurationMs: Long,
        outputM4aFile: File,
        isCancelled: () -> Boolean,
        onProgress: (Float) -> Unit,
    ): Result<File> = runCatching {
        require(targetVideoDurationMs > 0L) { "Target video duration must be positive." }
        if (outputM4aFile.exists()) outputM4aFile.delete()

        val uri = Uri.parse(audio.uriString)
        val extractor = MediaExtractor()
        var decoder: MediaCodec? = null
        var encoder: MediaCodec? = null
        var muxer: MediaMuxer? = null
        var muxerStarted = false

        try {
            extractor.setDataSource(context, uri, null)
            val trackIndex = findAudioTrackIndex(extractor)
            check(trackIndex >= 0) { "No audio track found in source URI." }
            extractor.selectTrack(trackIndex)

            val inputFormat = extractor.getTrackFormat(trackIndex)
            val inputMime = inputFormat.getString(MediaFormat.KEY_MIME)
                ?: throw IllegalStateException("Audio MIME type missing.")

            val trimStartUs = audio.trimStartMs * 1_000L
            val trimEndUs = audio.trimEndMs * 1_000L
            if (trimStartUs > 0L) {
                extractor.seekTo(trimStartUs, MediaExtractor.SEEK_TO_CLOSEST_SYNC)
            }

            decoder = MediaCodec.createDecoderByType(inputMime).apply {
                configure(inputFormat, null, null, 0)
                start()
            }

            val encodeFormat = MediaFormat.createAudioFormat(
                TARGET_MIME_AAC,
                TARGET_SAMPLE_RATE,
                TARGET_CHANNELS,
            ).apply {
                setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                setInteger(MediaFormat.KEY_BIT_RATE, VideoExportLimits.AUDIO_BITRATE_AAC)
                setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, AAC_FRAME_BYTES * 2)
            }

            encoder = MediaCodec.createEncoderByType(TARGET_MIME_AAC).apply {
                configure(encodeFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                start()
            }

            muxer = MediaMuxer(outputM4aFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            var muxerTrackIndex = -1

            val targetTotalSamples = (targetVideoDurationMs * TARGET_SAMPLE_RATE) / 1_000L
            val effectiveAudioDurationMs = targetVideoDurationMs
            var writtenOutputSamples = 0L

            var srcSampleRate = audio.mimeType.let {
                if (inputFormat.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                    inputFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                } else TARGET_SAMPLE_RATE
            }
            var srcChannels = if (inputFormat.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                inputFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            } else 1
            var srcPcmEncoding = AudioFormat.ENCODING_PCM_16BIT

            var decoderInputDone = false
            var decoderOutputDone = false
            var encoderInputDone = false
            var encoderOutputDone = false
            var samplesDecodedInCurrentPass = 0L

            var resampleCursor = 0.0
            val pcmAccumulator = ByteArrayOutputStream(AAC_FRAME_BYTES * 2)
            val decInfo = MediaCodec.BufferInfo()
            val encInfo = MediaCodec.BufferInfo()

            fun drainEncoder(forceEos: Boolean) {
                while (!encoderOutputDone) {
                    if (isCancelled()) throw InterruptedException("Audio composition cancelled")
                    val outIdx = encoder!!.dequeueOutputBuffer(encInfo, CODEC_TIMEOUT_US)
                    when {
                        outIdx == MediaCodec.INFO_TRY_AGAIN_LATER -> {
                            if (!forceEos) return
                        }
                        outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            check(!muxerStarted) { "AAC encoder output format changed twice." }
                            muxerTrackIndex = muxer!!.addTrack(encoder!!.outputFormat)
                            muxer!!.start()
                            muxerStarted = true
                        }
                        outIdx >= 0 -> {
                            val encoded = encoder!!.getOutputBuffer(outIdx)
                                ?: throw IllegalStateException("AAC encoder output buffer null")
                            if ((encInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0) {
                                encInfo.size = 0
                            }
                            if (encInfo.size > 0 && muxerStarted) {
                                encoded.position(encInfo.offset)
                                encoded.limit(encInfo.offset + encInfo.size)
                                muxer!!.writeSampleData(muxerTrackIndex, encoded, encInfo)
                            }
                            val eos = (encInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0
                            encoder!!.releaseOutputBuffer(outIdx, false)
                            if (eos) {
                                encoderOutputDone = true
                                return
                            }
                        }
                    }
                }
            }

            fun feedEncoderChunk(chunk: ByteArray, size: Int, eos: Boolean) {
                if (encoderInputDone) return
                var inIdx = -1
                var attempts = 0
                while (inIdx < 0 && !encoderOutputDone) {
                    if (isCancelled()) throw InterruptedException("Audio composition cancelled")
                    inIdx = encoder!!.dequeueInputBuffer(CODEC_TIMEOUT_US)
                    if (inIdx < 0) {
                        drainEncoder(false)
                        attempts++
                        check(attempts < 500) { "AAC encoder input buffer stalled." }
                    }
                }
                if (inIdx < 0) return
                val inBuf = encoder!!.getInputBuffer(inIdx)!!
                inBuf.clear()
                if (size > 0) {
                    inBuf.put(chunk, 0, size)
                }
                val ptsUs = (writtenOutputSamples * 1_000_000L) / TARGET_SAMPLE_RATE
                val flags = if (eos) MediaCodec.BUFFER_FLAG_END_OF_STREAM else 0
                encoder!!.queueInputBuffer(inIdx, 0, size, ptsUs, flags)
                if (size > 0) {
                    writtenOutputSamples += (size / (TARGET_CHANNELS * 2))
                    onProgress((writtenOutputSamples.toFloat() / targetTotalSamples.toFloat()).coerceIn(0f, 1f))
                }
                if (eos) {
                    encoderInputDone = true
                }
                drainEncoder(false)
            }

            fun pushStereoFloatSample(left: Float, right: Float) {
                if (writtenOutputSamples >= targetTotalSamples) return
                val timelineMs = ((writtenOutputSamples + (pcmAccumulator.size() / 4)) * 1_000L) / TARGET_SAMPLE_RATE
                val gain = FrameRenderMath.computeAudioEnvelopeGain(
                    timelineTimeMs = timelineMs,
                    totalAudioDurationMs = effectiveAudioDurationMs,
                    baseVolume = audio.volume,
                    fadeInMs = audio.fadeInMs,
                    fadeOutMs = audio.fadeOutMs,
                )
                val lOut = (left * gain * 32767f).roundToInt().coerceIn(-32768, 32767)
                val rOut = (right * gain * 32767f).roundToInt().coerceIn(-32768, 32767)
                pcmAccumulator.write(lOut and 0xFF)
                pcmAccumulator.write((lOut shr 8) and 0xFF)
                pcmAccumulator.write(rOut and 0xFF)
                pcmAccumulator.write((rOut shr 8) and 0xFF)

                if (pcmAccumulator.size() >= AAC_FRAME_BYTES) {
                    val bytes = pcmAccumulator.toByteArray()
                    pcmAccumulator.reset()
                    var offset = 0
                    while (offset + AAC_FRAME_BYTES <= bytes.size && writtenOutputSamples < targetTotalSamples) {
                        val packet = bytes.copyOfRange(offset, offset + AAC_FRAME_BYTES)
                        feedEncoderChunk(packet, AAC_FRAME_BYTES, eos = false)
                        offset += AAC_FRAME_BYTES
                    }
                    if (offset < bytes.size) {
                        pcmAccumulator.write(bytes, offset, bytes.size - offset)
                    }
                }
            }

            while (!decoderOutputDone && writtenOutputSamples < targetTotalSamples) {
                if (isCancelled()) throw InterruptedException("Audio transcode cancelled")

                if (!decoderInputDone) {
                    val inIdx = decoder!!.dequeueInputBuffer(CODEC_TIMEOUT_US)
                    if (inIdx >= 0) {
                        val buf = decoder!!.getInputBuffer(inIdx)!!
                        val sampleSize = extractor.readSampleData(buf, 0)
                        val samplePtsUs = extractor.sampleTime

                        if (sampleSize < 0 || (trimEndUs > 0L && samplePtsUs >= trimEndUs)) {
                            val totalAccumulated = writtenOutputSamples + (pcmAccumulator.size() / 4)
                            if (audio.loopToMatchVideo &&
                                totalAccumulated < targetTotalSamples &&
                                samplesDecodedInCurrentPass > 0L
                            ) {
                                // Loop cleanly back to trimStartUs inside the streaming extractor
                                samplesDecodedInCurrentPass = 0L
                                extractor.seekTo(trimStartUs, MediaExtractor.SEEK_TO_CLOSEST_SYNC)
                                decoder!!.queueInputBuffer(inIdx, 0, 0, 0L, 0)
                            } else {
                                decoder!!.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                decoderInputDone = true
                            }
                        } else {
                            decoder!!.queueInputBuffer(inIdx, 0, sampleSize, samplePtsUs, 0)
                            extractor.advance()
                        }
                    }
                }

                val outIdx = decoder!!.dequeueOutputBuffer(decInfo, CODEC_TIMEOUT_US)
                when {
                    outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val outFmt = decoder!!.outputFormat
                        srcSampleRate = if (outFmt.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                            outFmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                        } else srcSampleRate
                        srcChannels = if (outFmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                            outFmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                        } else srcChannels
                        srcPcmEncoding = if (outFmt.containsKey(MediaFormat.KEY_PCM_ENCODING)) {
                            outFmt.getInteger(MediaFormat.KEY_PCM_ENCODING)
                        } else AudioFormat.ENCODING_PCM_16BIT
                    }
                    outIdx >= 0 -> {
                        val outBuf = decoder!!.getOutputBuffer(outIdx)
                        if (outBuf != null && decInfo.size > 0 && decInfo.presentationTimeUs >= trimStartUs) {
                            outBuf.position(decInfo.offset)
                            outBuf.limit(decInfo.offset + decInfo.size)
                            val frameCount = extractAndResample(
                                buffer = outBuf,
                                byteCount = decInfo.size,
                                channels = srcChannels,
                                pcmEncoding = srcPcmEncoding,
                                srcSampleRate = srcSampleRate,
                                resampleCursorRef = { resampleCursor },
                                updateCursor = { resampleCursor = it },
                                onOutputStereoSample = ::pushStereoFloatSample,
                            )
                            samplesDecodedInCurrentPass += frameCount
                        }
                        val eos = (decInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0
                        decoder!!.releaseOutputBuffer(outIdx, false)
                        if (eos) {
                            decoderOutputDone = true
                        }
                    }
                }
            }

            // Flush trailing PCM bytes and send EOS to AAC encoder
            val leftover = pcmAccumulator.toByteArray()
            if (leftover.isNotEmpty() && writtenOutputSamples < targetTotalSamples) {
                val padded = ByteArray(min(AAC_FRAME_BYTES, leftover.size))
                System.arraycopy(leftover, 0, padded, 0, padded.size)
                feedEncoderChunk(padded, padded.size, eos = false)
            }
            if (!encoderInputDone) {
                val empty = ByteArray(0)
                while (!encoderInputDone) {
                    val inIdx = encoder!!.dequeueInputBuffer(CODEC_TIMEOUT_US)
                    if (inIdx >= 0) {
                        val ptsUs = (writtenOutputSamples * 1_000_000L) / TARGET_SAMPLE_RATE
                        encoder!!.queueInputBuffer(inIdx, 0, 0, ptsUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        encoderInputDone = true
                    } else {
                        drainEncoder(false)
                    }
                }
            }
            drainEncoder(true)

            check(muxerStarted && outputM4aFile.exists() && outputM4aFile.length() > 0L) {
                "AAC audio encoding produced no output bytes."
            }
            outputM4aFile
        } finally {
            runCatching { decoder?.stop() }
            runCatching { decoder?.release() }
            runCatching { encoder?.stop() }
            runCatching { encoder?.release() }
            if (muxerStarted) {
                runCatching { muxer?.stop() }
            }
            runCatching { muxer?.release() }
            runCatching { extractor.release() }
        }
    }

    private fun extractAndResample(
        buffer: ByteBuffer,
        byteCount: Int,
        channels: Int,
        pcmEncoding: Int,
        srcSampleRate: Int,
        resampleCursorRef: () -> Double,
        updateCursor: (Double) -> Unit,
        onOutputStereoSample: (Float, Float) -> Unit,
    ): Long {
        val bytesPerSample = if (pcmEncoding == AudioFormat.ENCODING_PCM_FLOAT) 4 else 2
        val frameStride = bytesPerSample * channels.coerceAtLeast(1)
        val totalSrcFrames = byteCount / frameStride
        if (totalSrcFrames <= 0) return 0L

        val ordered = buffer.slice().order(ByteOrder.LITTLE_ENDIAN)
        val leftSamples = FloatArray(totalSrcFrames)
        val rightSamples = FloatArray(totalSrcFrames)

        for (i in 0 until totalSrcFrames) {
            if (pcmEncoding == AudioFormat.ENCODING_PCM_FLOAT) {
                val l = ordered.float.coerceIn(-1f, 1f)
                val r = if (channels >= 2) ordered.float.coerceIn(-1f, 1f) else l
                for (c in 2 until channels) ordered.float
                leftSamples[i] = l
                rightSamples[i] = r
            } else {
                val l = ordered.short / 32768f
                val r = if (channels >= 2) ordered.short / 32768f else l
                for (c in 2 until channels) ordered.short
                leftSamples[i] = l
                rightSamples[i] = r
            }
        }

        val step = srcSampleRate.toDouble() / TARGET_SAMPLE_RATE.toDouble()
        var pos = resampleCursorRef()
        while (pos < totalSrcFrames - 1e-6) {
            val idx0 = pos.toInt().coerceIn(0, totalSrcFrames - 1)
            val idx1 = (idx0 + 1).coerceAtMost(totalSrcFrames - 1)
            val frac = (pos - idx0).toFloat()
            val outL = leftSamples[idx0] + (leftSamples[idx1] - leftSamples[idx0]) * frac
            val outR = rightSamples[idx0] + (rightSamples[idx1] - rightSamples[idx0]) * frac
            onOutputStereoSample(outL, outR)
            pos += step
        }
        updateCursor(pos - totalSrcFrames)
        return totalSrcFrames.toLong()
    }

    private fun findAudioTrackIndex(extractor: MediaExtractor): Int {
        for (i in 0 until extractor.trackCount) {
            val mime = extractor.getTrackFormat(i).getString(MediaFormat.KEY_MIME)
            if (mime != null && mime.startsWith("audio/")) return i
        }
        return -1
    }
}
