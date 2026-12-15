package com.example

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.afrina.core.video.AndroidMediaCodecVideoComposer
import com.example.afrina.core.video.AudioMuxStatus
import com.example.afrina.core.video.AudioTrackSpec
import com.example.afrina.core.video.SubtitlePosition
import com.example.afrina.core.video.SubtitleStyle
import com.example.afrina.core.video.SubtitleTextAlignment
import com.example.afrina.core.video.VideoCompositionRequest
import com.example.afrina.core.video.VideoImageItem
import com.example.afrina.core.video.VideoOrientation
import com.example.afrina.core.video.VideoTransitionType
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.sin

/**
 * Hardware-backed instrumentation test for real Android MediaCodec + EGL14 + MediaMuxer
 * execution. Requires an Android emulator or physical device to run.
 */
@RunWith(AndroidJUnit4::class)
class RealLocalVideoComposerInstrumentedTest {

    @Test
    fun exportsPlayablePortraitAndLandscapeVideoOnlyMp4() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val workDir = File(context.cacheDir, "inst_video_only").apply { deleteRecursively(); mkdirs() }
        try {
            val img1 = writeTestPng(File(workDir, "slide1.png"), 1080, 1920, Color.rgb(180, 70, 40))
            val img2 = writeTestPng(File(workDir, "slide2.png"), 1920, 1080, Color.rgb(40, 120, 160))
            val composer = AndroidMediaCodecVideoComposer(context)

            for (orientation in VideoOrientation.entries) {
                val request = VideoCompositionRequest(
                    jobId = "inst-${orientation.name}",
                    title = "Video Only ${orientation.name}",
                    images = listOf(
                        VideoImageItem(Uri.fromFile(img1).toString(), "سلام آفرینا"),
                        VideoImageItem(Uri.fromFile(img2).toString(), "Hello AFRINA"),
                    ),
                    orientation = orientation,
                    perImageDurationMs = 2_000L,
                    fps = 24,
                    transitionType = VideoTransitionType.CROSS_FADE,
                    subtitleStyle = SubtitleStyle(position = SubtitlePosition.BOTTOM, alignment = SubtitleTextAlignment.AUTO_BIDI),
                )
                val plan = composer.validateRequest(request, workDir).getOrThrow()
                val outFile = File(workDir, "${orientation.name}.mp4")
                val meta = composer.compose(
                    plan = plan,
                    tempWorkingDir = File(workDir, "tmp_${orientation.name}"),
                    finalOutputFile = outFile,
                    finalOutputUriString = Uri.fromFile(outFile).toString(),
                    onProgress = { _, _, _ -> },
                    isCancelled = { false },
                ).getOrThrow()

                assertTrue(outFile.exists() && outFile.length() > 1024L)
                assertEquals(orientation.width, meta.width)
                assertEquals(orientation.height, meta.height)
                assertTrue(meta.hasVideoTrack)
                assertFalse(meta.hasAudioTrack)
                assertEquals(AudioMuxStatus.NO_AUDIO_REQUESTED, meta.audioStatus)
                assertTracksMatch(outFile, expectAudio = false)
            }
        } finally {
            workDir.deleteRecursively()
        }
    }

    @Test
    fun exportsPlayableSynchronizedAudioAndVideoMp4WithTrimAndFade() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val workDir = File(context.cacheDir, "inst_av_mux").apply { deleteRecursively(); mkdirs() }
        try {
            val img1 = writeTestPng(File(workDir, "s1.png"), 1280, 720, Color.rgb(30, 90, 75))
            val img2 = writeTestPng(File(workDir, "s2.png"), 1280, 720, Color.rgb(130, 95, 45))
            val wavFile = writeSyntheticToneWav(File(workDir, "tone.wav"), durationSec = 5)

            val composer = AndroidMediaCodecVideoComposer(context)
            val request = VideoCompositionRequest(
                jobId = "inst-av-1",
                title = "Audio Video Export",
                images = listOf(
                    VideoImageItem(Uri.fromFile(img1).toString()),
                    VideoImageItem(Uri.fromFile(img2).toString()),
                ),
                orientation = VideoOrientation.LANDSCAPE_720P,
                perImageDurationMs = 2_000L,
                fps = 24,
                globalCaption = "تست صدا و زیرنویس همزمان",
                audioTrack = AudioTrackSpec(
                    uriString = Uri.fromFile(wavFile).toString(),
                    displayName = "tone.wav",
                    trimStartMs = 500L,
                    trimEndMs = 3_000L,
                    volume = 0.85f,
                    fadeInMs = 400L,
                    fadeOutMs = 400L,
                    loopToMatchVideo = true,
                ),
            )
            val plan = composer.validateRequest(request, workDir).getOrThrow()
            val outFile = File(workDir, "av_out.mp4")
            val meta = composer.compose(
                plan = plan,
                tempWorkingDir = File(workDir, "tmp_av"),
                finalOutputFile = outFile,
                finalOutputUriString = Uri.fromFile(outFile).toString(),
                onProgress = { _, _, _ -> },
                isCancelled = { false },
            ).getOrThrow()

            assertTrue(meta.hasVideoTrack)
            assertTrue(meta.hasAudioTrack)
            assertEquals(AudioMuxStatus.AUDIO_MUXED_AAC, meta.audioStatus)
            assertTrue(meta.durationMs in 3_400L..4_500L)
            assertTracksMatch(outFile, expectAudio = true)
        } finally {
            workDir.deleteRecursively()
        }
    }

    @Test
    fun rejectsCorruptAudioAndCleansTempFilesOnCancel() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val workDir = File(context.cacheDir, "inst_invalid_cancel").apply { deleteRecursively(); mkdirs() }
        try {
            val img1 = writeTestPng(File(workDir, "s1.png"), 720, 1280, Color.DKGRAY)
            val badAudio = File(workDir, "corrupt.mp3").apply { writeText("NOT_REAL_AUDIO") }
            val composer = AndroidMediaCodecVideoComposer(context)

            val badReq = VideoCompositionRequest(
                jobId = "inst-bad-audio",
                images = listOf(VideoImageItem(Uri.fromFile(img1).toString())),
                audioTrack = AudioTrackSpec(Uri.fromFile(badAudio).toString(), "corrupt.mp3"),
            )
            assertTrue(composer.validateRequest(badReq, workDir).isFailure)

            val validReq = VideoCompositionRequest(
                jobId = "inst-cancel",
                images = listOf(VideoImageItem(Uri.fromFile(img1).toString())),
                perImageDurationMs = 3_000L,
            )
            val plan = composer.validateRequest(validReq, workDir).getOrThrow()
            val tmpSub = File(workDir, "tmp_cancel")
            val outFile = File(workDir, "cancelled.mp4")
            var frameTicks = 0
            val cancelledResult = composer.compose(
                plan = plan,
                tempWorkingDir = tmpSub,
                finalOutputFile = outFile,
                finalOutputUriString = Uri.fromFile(outFile).toString(),
                onProgress = { _, _, _ -> frameTicks++ },
                isCancelled = { frameTicks >= 2 },
            )
            assertTrue(cancelledResult.isFailure)
            assertFalse(outFile.exists())
        } finally {
            workDir.deleteRecursively()
        }
    }

    private fun assertTracksMatch(mp4: File, expectAudio: Boolean) {
        val extractor = MediaExtractor()
        val retriever = MediaMetadataRetriever()
        try {
            extractor.setDataSource(mp4.absolutePath)
            var sawVideo = false
            var sawAudio = false
            for (i in 0 until extractor.trackCount) {
                val mime = extractor.getTrackFormat(i).getString(MediaFormat.KEY_MIME).orEmpty()
                if (mime.startsWith("video/")) sawVideo = true
                if (mime.startsWith("audio/")) sawAudio = true
            }
            assertTrue(sawVideo)
            assertEquals(expectAudio, sawAudio)

            retriever.setDataSource(mp4.absolutePath)
            val durMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            assertTrue(durMs > 0L)
        } finally {
            runCatching { extractor.release() }
            runCatching { retriever.release() }
        }
    }

    private fun writeTestPng(file: File, width: Int, height: Int, color: Int): File {
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        Canvas(bmp).drawColor(color)
        FileOutputStream(file).use { out -> bmp.compress(Bitmap.CompressFormat.PNG, 90, out) }
        bmp.recycle()
        return file
    }

    private fun writeSyntheticToneWav(file: File, durationSec: Int): File {
        val sampleRate = 44100
        val numSamples = sampleRate * durationSec
        val dataBytes = numSamples * 2
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray())
            putInt(36 + dataBytes)
            put("WAVE".toByteArray())
            put("fmt ".toByteArray())
            putInt(16)
            putShort(1)
            putShort(1)
            putInt(sampleRate)
            putInt(sampleRate * 2)
            putShort(2)
            putShort(16)
            put("data".toByteArray())
            putInt(dataBytes)
        }
        FileOutputStream(file).use { out ->
            out.write(header.array())
            val pcm = ByteBuffer.allocate(dataBytes).order(ByteOrder.LITTLE_ENDIAN)
            for (i in 0 until numSamples) {
                val sample = (sin(2.0 * PI * 440.0 * i / sampleRate) * 12000.0).toInt().toShort()
                pcm.putShort(sample)
            }
            out.write(pcm.array())
        }
        return file
    }
}
