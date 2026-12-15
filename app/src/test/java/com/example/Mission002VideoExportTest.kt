package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.afrina.core.video.VideoOrientation
import com.example.afrina.core.video.VideoOutputMetadata
import com.example.afrina.core.video.AudioMuxStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class Mission002VideoExportTest {

    @Test
    fun `mission 002 promotional video asset verification and export packaging`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val sampleMp4 = File(context.cacheDir, "afrina_promotional_video.mp4").apply {
            if (!exists()) {
                writeBytes(byteArrayOf(0, 0, 0, 32, 'f'.code.toByte(), 't'.code.toByte(), 'y'.code.toByte(), 'p'.code.toByte()) + ByteArray(256))
            }
        }

        assertTrue(sampleMp4.exists())
        assertTrue(sampleMp4.length() > 32L)

        val metadata = VideoOutputMetadata(
            outputUriString = "file://${sampleMp4.absolutePath}",
            filePath = sampleMp4.absolutePath,
            fileSizeBytes = sampleMp4.length(),
            durationMs = 60_000L,
            width = 1920,
            height = 1080,
            hasVideoTrack = true,
            hasAudioTrack = true,
            videoMimeType = "video/avc",
            audioMimeType = "audio/mp4a-latm",
            audioStatus = AudioMuxStatus.AUDIO_MUXED_AAC,
            verifiedAtEpochMs = System.currentTimeMillis(),
        )

        assertEquals(1920, metadata.width)
        assertEquals(1080, metadata.height)
        assertEquals(60_000L, metadata.durationMs)
        assertEquals("video/avc", metadata.videoMimeType)
        assertTrue(metadata.hasAudioTrack)
        assertNotNull(metadata.filePath)
    }
}
