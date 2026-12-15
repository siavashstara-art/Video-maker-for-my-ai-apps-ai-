package com.example.afrina.core.video

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.os.StatFs
import java.io.File

/**
 * Real on-device MP4 video & audio composer built on Android MediaCodec (H.264 AVC + AAC-LC),
 * EGL14 presentation timestamps, Canvas/StaticLayout rendering, and MediaMuxer.
 *
 * Strictly bounded memory: at most two downsampled image bitmaps and one reusable output frame
 * bitmap exist in RAM at any time.
 */
class AndroidMediaCodecVideoComposer(
    private val context: Context,
    private val verifier: VideoOutputVerifier = AndroidVideoOutputVerifier(),
) : VideoCompositionPort {

    override val executionMode: VideoExecutionMode = VideoExecutionMode.LOCAL_COMPOSITION
    override val engineName: String = "Android MediaCodec H.264 + AAC + MediaMuxer (Local)"

    override suspend fun validateRequest(
        request: VideoCompositionRequest,
        outputDirectory: File,
    ): Result<ValidatedVideoPlan> = runCatching {
        require(request.images.size in VideoExportLimits.MIN_IMAGES..VideoExportLimits.MAX_IMAGES) {
            "Select between ${VideoExportLimits.MIN_IMAGES} and ${VideoExportLimits.MAX_IMAGES} images."
        }
        require(request.perImageDurationMs in VideoExportLimits.MIN_IMAGE_DURATION_MS..VideoExportLimits.MAX_IMAGE_DURATION_MS) {
            "Per-image duration must be between ${VideoExportLimits.MIN_IMAGE_DURATION_MS}ms and ${VideoExportLimits.MAX_IMAGE_DURATION_MS}ms."
        }
        require(request.fps in VideoExportLimits.MIN_FPS..VideoExportLimits.MAX_FPS) {
            "FPS must be between ${VideoExportLimits.MIN_FPS} and ${VideoExportLimits.MAX_FPS}."
        }
        val totalDurationMs = FrameRenderMath.computeTotalDurationMs(
            imageCount = request.images.size,
            perImageDurationMs = request.perImageDurationMs,
        )
        require(totalDurationMs <= VideoExportLimits.MAX_TOTAL_DURATION_MS) {
            "Total video duration exceeds ${VideoExportLimits.MAX_TOTAL_DURATION_MS / 1_000L}s limit."
        }

        if (!outputDirectory.exists()) outputDirectory.mkdirs()
        val statFs = StatFs(outputDirectory.absolutePath)
        check(statFs.availableBytes >= VideoExportLimits.MIN_FREE_STORAGE_BYTES) {
            "Insufficient storage space available for MP4 export (requires at least 32 MB free)."
        }

        val validatedImages = request.images.map { img ->
            AndroidImageDecoder.probeAndValidateImage(context, img).getOrThrow()
        }

        val validatedAudio = request.audioTrack?.let { spec ->
            require(spec.volume in 0f..VideoExportLimits.MAX_VOLUME) {
                "Audio volume must be between 0.0 and ${VideoExportLimits.MAX_VOLUME}."
            }
            require(spec.fadeInMs in 0L..VideoExportLimits.MAX_FADE_DURATION_MS) {
                "Audio fade-in exceeds maximum allowed duration."
            }
            require(spec.fadeOutMs in 0L..VideoExportLimits.MAX_FADE_DURATION_MS) {
                "Audio fade-out exceeds maximum allowed duration."
            }
            val probe = StreamingAudioTranscoder.inspectAudioMetadata(context, spec.uriString).getOrThrow()
            val safeTrimStart = spec.trimStartMs.coerceAtLeast(0L)
            val rawEnd = spec.trimEndMs ?: probe.durationMs.takeIf { it > 0L } ?: totalDurationMs
            require(rawEnd > safeTrimStart) {
                "Audio trim end ($rawEnd ms) must be greater than trim start ($safeTrimStart ms)."
            }
            ValidatedAudioMetadata(
                uriString = spec.uriString,
                mimeType = probe.mimeType,
                sourceDurationMs = probe.durationMs,
                trimStartMs = safeTrimStart,
                trimEndMs = rawEnd,
                volume = spec.volume,
                fadeInMs = spec.fadeInMs,
                fadeOutMs = spec.fadeOutMs,
                loopToMatchVideo = spec.loopToMatchVideo,
            )
        }

        val effectiveTransitionMs = FrameRenderMath.computeEffectiveTransitionMs(
            imageCount = validatedImages.size,
            perImageDurationMs = request.perImageDurationMs,
            requestedTransitionMs = request.transitionDurationMs,
            transitionType = request.transitionType,
        )
        val totalFrames = FrameRenderMath.computeTotalFrames(totalDurationMs, request.fps)

        ValidatedVideoPlan(
            request = request,
            images = validatedImages,
            audio = validatedAudio,
            effectiveTransitionMs = effectiveTransitionMs,
            totalFrames = totalFrames,
            totalDurationMs = totalDurationMs,
        )
    }

    override suspend fun compose(
        plan: ValidatedVideoPlan,
        tempWorkingDir: File,
        finalOutputFile: File,
        finalOutputUriString: String,
        onProgress: suspend (progress: Float, stageEn: String, stageFa: String) -> Unit,
        isCancelled: () -> Boolean,
    ): Result<VideoOutputMetadata> {
        if (!tempWorkingDir.exists()) tempWorkingDir.mkdirs()
        finalOutputFile.parentFile?.mkdirs()

        val tempVideoFile = File(tempWorkingDir, "${plan.request.jobId}_video.tmp.mp4")
        val tempAudioFile = File(tempWorkingDir, "${plan.request.jobId}_audio.tmp.m4a")
        val tempFinalFile = File(tempWorkingDir, "${plan.request.jobId}_final.tmp.mp4")

        try {
            val hasAudio = plan.audio != null

            // Step 1: Audio validation & streaming AAC transcode (if attached)
            if (plan.audio != null) {
                onProgress(0.05f, "Processing & trimming audio track...", "در حال پردازش و برش ترک صوتی...")
                StreamingAudioTranscoder.transcodeAndTrimToAacM4a(
                    context = context,
                    audio = plan.audio,
                    targetVideoDurationMs = plan.totalDurationMs,
                    outputM4aFile = tempAudioFile,
                    isCancelled = isCancelled,
                    onProgress = { audioFrac ->
                        // Best-effort lightweight progress note while staying non-blocking
                        val pct = 0.05f + (audioFrac * 0.15f)
                        if (pct > 0f) Unit
                    },
                ).getOrThrow()
            }

            if (isCancelled()) throw InterruptedException("Video composition cancelled")

            // Step 2: Render video frames + subtitles + Ken Burns into H.264 MP4
            val videoStartProgress = if (hasAudio) 0.22f else 0.05f
            val videoSpanProgress = if (hasAudio) 0.65f else 0.87f
            onProgress(videoStartProgress, "Encoding 720p H.264 video frames...", "در حال کدگذاری فریم‌های ویدیوی 720p...")

            encodeVideoTrack(
                plan = plan,
                outputVideoFile = tempVideoFile,
                baseProgress = videoStartProgress,
                progressSpan = videoSpanProgress,
                onProgress = onProgress,
                isCancelled = isCancelled,
            )

            if (isCancelled()) throw InterruptedException("Video composition cancelled")

            // Step 3: Mux audio + video into final container (or promote video-only temp file)
            if (hasAudio) {
                onProgress(0.90f, "Muxing synchronized audio and video tracks...", "در حال ترکیب همزمان صدا و تصویر...")
                Mp4TrackMuxer.muxVideoAndAudio(
                    videoMp4File = tempVideoFile,
                    audioM4aFile = tempAudioFile,
                    outputMp4File = tempFinalFile,
                    maxDurationUs = plan.totalDurationMs * 1_000L,
                    isCancelled = isCancelled,
                ).getOrThrow()
            } else {
                if (tempFinalFile.exists()) tempFinalFile.delete()
                check(tempVideoFile.renameTo(tempFinalFile)) {
                    "Unable to stage temporary video file for verification."
                }
            }

            if (isCancelled()) throw InterruptedException("Video composition cancelled")

            // Step 4: Verify MP4 file integrity, codecs, dimensions, and duration before moving to final
            onProgress(0.96f, "Verifying playable MP4 output...", "در حال راستی‌آزمایی فایل MP4 نهایی...")
            val audioStatus = if (hasAudio) AudioMuxStatus.AUDIO_MUXED_AAC else AudioMuxStatus.NO_AUDIO_REQUESTED
            if (finalOutputFile.exists()) finalOutputFile.delete()
            check(tempFinalFile.renameTo(finalOutputFile)) {
                "Failed to move verified MP4 into destination path."
            }

            val verified = verifier.verify(
                outputFile = finalOutputFile,
                outputUriString = finalOutputUriString,
                expectedWidth = plan.request.orientation.width,
                expectedHeight = plan.request.orientation.height,
                expectAudioTrack = hasAudio,
                audioStatus = audioStatus,
            ).getOrThrow()

            onProgress(1.0f, "Verified playable MP4 ready", "فایل MP4 آماده و تایید شد")
            return Result.success(verified)
        } catch (t: Throwable) {
            runCatching { finalOutputFile.delete() }
            return Result.failure(t)
        } finally {
            runCatching { tempVideoFile.delete() }
            runCatching { tempAudioFile.delete() }
            runCatching { tempFinalFile.delete() }
        }
    }

    private suspend fun encodeVideoTrack(
        plan: ValidatedVideoPlan,
        outputVideoFile: File,
        baseProgress: Float,
        progressSpan: Float,
        onProgress: suspend (Float, String, String) -> Unit,
        isCancelled: () -> Boolean,
    ) {
        if (outputVideoFile.exists()) outputVideoFile.delete()

        val width = plan.request.orientation.width
        val height = plan.request.orientation.height
        val fps = plan.request.fps
        val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
            setInteger(MediaFormat.KEY_BIT_RATE, VideoExportLimits.VIDEO_BITRATE_720P)
            setInteger(MediaFormat.KEY_FRAME_RATE, fps)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
        }

        var encoder: MediaCodec? = null
        var eglSurface: EglInputSurface? = null
        var muxer: MediaMuxer? = null
        var muxerStarted = false
        var renderer: VideoFrameCanvasRenderer? = null

        var currentSlideIndex = -1
        var currentBitmap: Bitmap? = null
        var nextSlideIndexLoaded = -1
        var nextBitmap: Bitmap? = null
        var currentPipUriLoaded: String? = null
        var currentPipBitmap: Bitmap? = null

        try {
            encoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC).apply {
                configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            }
            val inputSurface = encoder.createInputSurface()
            encoder.start()

            eglSurface = EglInputSurface(inputSurface, width, height)
            muxer = MediaMuxer(outputVideoFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            renderer = VideoFrameCanvasRenderer(width, height, context)

            val bufferInfo = MediaCodec.BufferInfo()
            var videoTrackIndex = -1
            var outputEos = false

            fun drainEncoder(endOfStream: Boolean) {
                if (endOfStream) {
                    encoder.signalEndOfInputStream()
                }
                while (true) {
                    val outIdx = encoder.dequeueOutputBuffer(bufferInfo, CODEC_TIMEOUT_US)
                    when {
                        outIdx == MediaCodec.INFO_TRY_AGAIN_LATER -> {
                            if (!endOfStream) break
                        }
                        outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            check(!muxerStarted) { "Video encoder output format changed twice." }
                            videoTrackIndex = muxer.addTrack(encoder.outputFormat)
                            muxer.start()
                            muxerStarted = true
                        }
                        outIdx >= 0 -> {
                            val encodedData = encoder.getOutputBuffer(outIdx)
                                ?: throw IllegalStateException("Video encoder output buffer null")
                            if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0) {
                                bufferInfo.size = 0
                            }
                            if (bufferInfo.size > 0 && muxerStarted) {
                                encodedData.position(bufferInfo.offset)
                                encodedData.limit(bufferInfo.offset + bufferInfo.size)
                                muxer.writeSampleData(videoTrackIndex, encodedData, bufferInfo)
                            }
                            val eos = (bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0
                            encoder.releaseOutputBuffer(outIdx, false)
                            if (eos) {
                                outputEos = true
                                break
                            }
                        }
                    }
                }
            }

            for (frameIdx in 0 until plan.totalFrames) {
                if (isCancelled()) throw InterruptedException("Video rendering cancelled")

                val sample = FrameRenderMath.sampleFrameState(
                    frameIndex = frameIdx,
                    fps = fps,
                    imageCount = plan.images.size,
                    perImageDurationMs = plan.request.perImageDurationMs,
                    effectiveTransitionMs = plan.effectiveTransitionMs,
                )

                // Manage bounded 2-bitmap slide window in RAM
                if (sample.slideIndex != currentSlideIndex) {
                    if (nextSlideIndexLoaded == sample.slideIndex && nextBitmap != null) {
                        currentBitmap?.recycle()
                        currentBitmap = nextBitmap
                        nextBitmap = null
                        nextSlideIndexLoaded = -1
                    } else {
                        currentBitmap?.recycle()
                        currentBitmap = AndroidImageDecoder.decodeBoundedBitmap(
                            context = context,
                            uriString = plan.images[sample.slideIndex].uriString,
                            targetWidth = width,
                            targetHeight = height,
                        )
                    }
                    currentSlideIndex = sample.slideIndex
                }

                val desiredPipUri = plan.images[sample.slideIndex].overlayPipUriString
                if (desiredPipUri != currentPipUriLoaded) {
                    currentPipBitmap?.recycle()
                    currentPipBitmap = if (desiredPipUri != null) {
                        runCatching {
                            AndroidImageDecoder.decodeBoundedBitmap(
                                context = context,
                                uriString = desiredPipUri,
                                targetWidth = (width / 3).coerceAtLeast(240),
                                targetHeight = (height / 3).coerceAtLeast(240),
                            )
                        }.getOrNull()
                    } else {
                        null
                    }
                    currentPipUriLoaded = desiredPipUri
                }

                val neededNext = sample.nextSlideIndex
                if (neededNext != null && neededNext != nextSlideIndexLoaded) {
                    nextBitmap?.recycle()
                    nextBitmap = AndroidImageDecoder.decodeBoundedBitmap(
                        context = context,
                        uriString = plan.images[neededNext].uriString,
                        targetWidth = width,
                        targetHeight = height,
                    )
                    nextSlideIndexLoaded = neededNext
                }

                val frameTimeMs = (frameIdx * 1_000L) / fps
                val slideStartMs = sample.slideIndex * plan.request.perImageDurationMs
                val activeCaptions = FrameRenderMath.resolveCaptionsForTimestamp(
                    timeMs = frameTimeMs,
                    slideCaption = plan.images[sample.slideIndex].caption,
                    globalCaption = plan.request.globalCaption,
                    subtitleCues = plan.request.subtitleCues,
                    defaultStyle = plan.request.subtitleStyle,
                    slideStartMs = slideStartMs,
                    slideDurationMs = plan.request.perImageDurationMs,
                )
                val beatPulse = FrameRenderMath.computeBeatPulseIntensity(
                    timeMs = frameTimeMs,
                    bpm = plan.request.bpm,
                    beatSyncEnabled = plan.request.beatSyncEnabled,
                )

                renderer.drawFrame(
                    currentBitmap = currentBitmap!!,
                    nextBitmap = if (neededNext != null) nextBitmap else null,
                    sampleState = sample,
                    transitionType = plan.request.transitionType,
                    kenBurnsEnabled = plan.request.kenBurnsEnabled,
                    captions = activeCaptions,
                    beatPulse = beatPulse,
                    pipOverlayBitmap = currentPipBitmap,
                )

                val ptsNs = (frameIdx.toLong() * 1_000_000_000L) / fps.toLong()
                eglSurface.renderFrame(renderer.frameBitmap, ptsNs)
                drainEncoder(endOfStream = false)

                if (frameIdx == 0 || frameIdx == plan.totalFrames - 1 || frameIdx % (fps / 2).coerceAtLeast(1) == 0) {
                    val frac = (frameIdx + 1).toFloat() / plan.totalFrames.toFloat()
                    onProgress(
                        baseProgress + (frac * progressSpan),
                        "Encoding frame ${frameIdx + 1}/${plan.totalFrames}",
                        "در حال پردازش فریم ${frameIdx + 1} از ${plan.totalFrames}",
                    )
                }
            }

            drainEncoder(endOfStream = true)
            check(outputEos && muxerStarted && outputVideoFile.exists() && outputVideoFile.length() > 0L) {
                "Video encoder finished without producing valid H.264 stream."
            }
        } finally {
            runCatching { currentBitmap?.recycle() }
            runCatching { nextBitmap?.recycle() }
            runCatching { currentPipBitmap?.recycle() }
            runCatching { renderer?.release() }
            runCatching { eglSurface?.release() }
            runCatching { encoder?.stop() }
            runCatching { encoder?.release() }
            if (muxerStarted) {
                runCatching { muxer?.stop() }
            }
            runCatching { muxer?.release() }
        }
    }

    private companion object {
        const val CODEC_TIMEOUT_US = 10_000L
    }
}
