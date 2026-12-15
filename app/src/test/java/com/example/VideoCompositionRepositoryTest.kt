package com.example

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollToNode
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.afrina.core.data.local.AfrinaDatabase
import com.example.afrina.core.data.repository.LocalVideoCompositionRepository
import com.example.afrina.core.designsystem.AfrinaTheme
import com.example.afrina.core.model.AppLanguage
import com.example.afrina.core.model.ThemePreference
import com.example.afrina.core.video.AudioMuxStatus
import com.example.afrina.core.video.AudioTrackSpec
import com.example.afrina.core.video.FrameRenderMath
import com.example.afrina.core.video.SubtitlePosition
import com.example.afrina.core.video.SubtitleStyle
import com.example.afrina.core.video.SubtitleTextAlignment
import com.example.afrina.core.video.ValidatedAudioMetadata
import com.example.afrina.core.video.ValidatedImageMetadata
import com.example.afrina.core.video.ValidatedVideoPlan
import com.example.afrina.core.video.VideoCompositionPort
import com.example.afrina.core.video.VideoCompositionRequest
import com.example.afrina.core.video.VideoExecutionMode
import com.example.afrina.core.video.VideoFrameCanvasRenderer
import com.example.afrina.core.video.VideoImageItem
import com.example.afrina.core.video.VideoJobStatus
import com.example.afrina.core.video.VideoOrientation
import com.example.afrina.core.video.VideoOutputMetadata
import com.example.afrina.core.video.VideoOutputVerifier
import com.example.afrina.core.video.VideoTransitionType
import com.example.afrina.feature.video.VideoStudioScreen
import com.example.afrina.feature.video.VideoStudioUiState
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class VideoCompositionRepositoryTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `job completes only when output verifier passes and persists Room metadata`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, AfrinaDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val outDir = File(context.cacheDir, "repo_test_out_ok").apply { deleteRecursively(); mkdirs() }
        val tmpDir = File(context.cacheDir, "repo_test_tmp_ok").apply { deleteRecursively(); mkdirs() }

        try {
            val strictVerifier = MinimalHeaderVerifier()
            val port = TestHarnessComposerPort(verifier = strictVerifier, writeValidHeader = true)
            val repo = LocalVideoCompositionRepository(
                context = context,
                db = db,
                composer = port,
                outputRootDir = outDir,
                tempWorkingRootDir = tmpDir,
            )

            val jobId = repo.submitComposition(sampleRequest()).getOrThrow()
            val finalJob = awaitTerminalJob(repo, jobId)
            assertEquals(VideoJobStatus.COMPLETED, finalJob.status)
            assertEquals(VideoExecutionMode.LOCAL_COMPOSITION, finalJob.executionMode)
            assertTrue(finalJob.outputMetadata != null)
            assertEquals(720, finalJob.outputMetadata?.width)
            assertEquals(1280, finalJob.outputMetadata?.height)
            assertTrue(File(finalJob.outputMetadata!!.filePath).exists())
        } finally {
            db.close()
            outDir.deleteRecursively()
            tmpDir.deleteRecursively()
        }
    }

    @Test
    fun `corrupt or unverified output fails job and never reports COMPLETED`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, AfrinaDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val outDir = File(context.cacheDir, "repo_test_out_bad").apply { deleteRecursively(); mkdirs() }
        val tmpDir = File(context.cacheDir, "repo_test_tmp_bad").apply { deleteRecursively(); mkdirs() }

        try {
            val strictVerifier = MinimalHeaderVerifier()
            val port = TestHarnessComposerPort(verifier = strictVerifier, writeValidHeader = false)
            val repo = LocalVideoCompositionRepository(
                context = context,
                db = db,
                composer = port,
                outputRootDir = outDir,
                tempWorkingRootDir = tmpDir,
            )

            val jobId = repo.submitComposition(sampleRequest()).getOrThrow()
            val finalJob = awaitTerminalJob(repo, jobId)
            assertEquals(VideoJobStatus.FAILED, finalJob.status)
            assertEquals(null, finalJob.outputMetadata)
            assertFalse(File(outDir, "$jobId.mp4").exists())
        } finally {
            db.close()
            outDir.deleteRecursively()
            tmpDir.deleteRecursively()
        }
    }

    @Test
    fun `missing audio track fails verification when audio was requested`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, AfrinaDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val outDir = File(context.cacheDir, "repo_test_out_noaudio").apply { deleteRecursively(); mkdirs() }
        val tmpDir = File(context.cacheDir, "repo_test_tmp_noaudio").apply { deleteRecursively(); mkdirs() }

        try {
            val port = TestHarnessComposerPort(
                verifier = MinimalHeaderVerifier(),
                writeValidHeader = true,
                simulateAudioTrackMissing = true,
            )
            val repo = LocalVideoCompositionRepository(
                context = context,
                db = db,
                composer = port,
                outputRootDir = outDir,
                tempWorkingRootDir = tmpDir,
            )

            val request = sampleRequest().copy(
                audioTrack = AudioTrackSpec(
                    uriString = "content://media/audio/1",
                    displayName = "track.mp3",
                    trimStartMs = 0L,
                    trimEndMs = 3_000L,
                )
            )
            val jobId = repo.submitComposition(request).getOrThrow()
            val finalJob = awaitTerminalJob(repo, jobId)
            assertEquals(VideoJobStatus.FAILED, finalJob.status)
            assertEquals(AudioMuxStatus.FAILED, finalJob.audioStatus)
        } finally {
            db.close()
            outDir.deleteRecursively()
            tmpDir.deleteRecursively()
        }
    }

    @Test
    fun `cancelling running composition transitions to CANCELLED and cleans temporary files`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, AfrinaDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val outDir = File(context.cacheDir, "repo_test_out_cancel").apply { deleteRecursively(); mkdirs() }
        val tmpDir = File(context.cacheDir, "repo_test_tmp_cancel").apply { deleteRecursively(); mkdirs() }

        try {
            val port = TestHarnessComposerPort(
                verifier = MinimalHeaderVerifier(),
                writeValidHeader = true,
                slowEncodeSteps = 40,
            )
            val repo = LocalVideoCompositionRepository(
                context = context,
                db = db,
                composer = port,
                outputRootDir = outDir,
                tempWorkingRootDir = tmpDir,
            )

            val jobId = repo.submitComposition(sampleRequest()).getOrThrow()
            java.lang.Thread.sleep(50L)
            assertTrue(repo.cancelJob(jobId))
            val finalJob = awaitTerminalJob(repo, jobId)
            assertEquals(VideoJobStatus.CANCELLED, finalJob.status)
            assertFalse(File(outDir, "$jobId.mp4").exists())
            assertFalse(File(tmpDir, jobId).exists())
        } finally {
            db.close()
            outDir.deleteRecursively()
            tmpDir.deleteRecursively()
        }
    }

    @Test
    fun `canvas renderer renders slides and persian rtl plus english ltr captions`() {
        val renderer = VideoFrameCanvasRenderer(targetWidth = 360, targetHeight = 640, context = null)
        val slide1 = Bitmap.createBitmap(100, 100, Bitmap.Config.ARGB_8888).apply { eraseColor(0xFFCC4422.toInt()) }
        val slide2 = Bitmap.createBitmap(100, 100, Bitmap.Config.ARGB_8888).apply { eraseColor(0xFF2288AA.toInt()) }
        try {
            val sample1 = FrameRenderMath.sampleFrameState(0, 24, 2, 3000L, 500L)
            val captions = FrameRenderMath.resolveCaptionsForTimestamp(
                timeMs = 500L,
                slideCaption = "سلام آفرینا",
                globalCaption = "English LTR",
                subtitleCues = emptyList(),
                defaultStyle = SubtitleStyle(position = SubtitlePosition.BOTTOM, alignment = SubtitleTextAlignment.AUTO_BIDI),
            )
            renderer.drawFrame(slide1, slide2, sample1, VideoTransitionType.CROSS_FADE, true, captions)
            val pixelFirst = renderer.frameBitmap.getPixel(180, 320)

            val sample2 = FrameRenderMath.sampleFrameState(90, 24, 2, 3000L, 500L)
            renderer.drawFrame(slide2, null, sample2, VideoTransitionType.CROSS_FADE, true, emptyList())
            val pixelSecond = renderer.frameBitmap.getPixel(180, 320)
            assertNotEquals(pixelFirst, pixelSecond)
        } finally {
            slide1.recycle()
            slide2.recycle()
            renderer.release()
        }
    }

    @Test
    fun `video studio screen renders bilingual persian rtl controls cleanly`() {
        composeRule.setContent {
            AfrinaTheme(language = AppLanguage.PERSIAN, themePreference = ThemePreference.DARK) {
                VideoStudioScreen(
                    uiState = VideoStudioUiState(),
                    onTitleChange = {},
                    onAddImages = {},
                    onMoveSlide = { _, _ -> },
                    onRemoveSlide = {},
                    onSlideCaptionChange = { _, _ -> },
                    onOrientationChange = {},
                    onPerImageDurationChange = {},
                    onTransitionChange = {},
                    onKenBurnsChange = {},
                    onGlobalCaptionChange = {},
                    onSubtitlePositionChange = {},
                    onSubtitleAlignmentChange = {},
                    onSubtitleFontSizeChange = {},
                    onSubtitleBoldChange = {},
                    onAddTimedCue = { _, _, _ -> },
                    onRemoveTimedCue = {},
                    onAudioSelected = {},
                    onClearAudio = {},
                    onAudioVolumeChange = {},
                    onAudioTrimChange = { _, _ -> },
                    onAudioFadesChange = { _, _ -> },
                    onAudioLoopChange = {},
                    onSeekPreviewMs = {},
                    onTogglePreviewPlay = {},
                    onStopPreviewPlay = {},
                    onExportClick = {},
                    onCancelJob = {},
                    onDeleteJob = {},
                    onSaveJobToUri = { _, _ -> },
                    onDismissFeedback = {},
                )
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("pick_images_button").assertIsDisplayed()
        composeRule.onNodeWithTag("pick_audio_button").assertIsDisplayed()
        composeRule.onNodeWithTag("video_studio_list")
            .performScrollToNode(hasTestTag("export_mp4_button"))
        composeRule.onNodeWithTag("export_mp4_button").assertIsDisplayed()
    }

    private suspend fun awaitTerminalJob(
        repo: LocalVideoCompositionRepository,
        jobId: String,
    ): com.example.afrina.core.video.VideoCompositionJob {
        repeat(300) {
            val found = repo.observeJobs().first().firstOrNull { it.jobId == jobId }
            if (found != null && found.status.isTerminal) {
                repo.awaitJobFinished(jobId)
                return found
            }
            java.lang.Thread.sleep(50L)
        }
        error("Timed out waiting for job $jobId to reach terminal status")
    }

    private fun sampleRequest() = VideoCompositionRequest(
        jobId = "",
        title = "Test Reel",
        images = listOf(VideoImageItem("content://img/1"), VideoImageItem("content://img/2")),
        orientation = VideoOrientation.PORTRAIT_720P,
    )

    private class MinimalHeaderVerifier : VideoOutputVerifier {
        override fun verify(
            outputFile: File,
            outputUriString: String,
            expectedWidth: Int,
            expectedHeight: Int,
            expectAudioTrack: Boolean,
            audioStatus: AudioMuxStatus,
        ): Result<VideoOutputMetadata> = verifyWithOverride(
            outputFile = outputFile,
            outputUriString = outputUriString,
            expectedWidth = expectedWidth,
            expectedHeight = expectedHeight,
            expectAudioTrack = expectAudioTrack,
            audioStatus = audioStatus,
            hasActualAudioTrackOverride = null,
        )

        fun verifyWithOverride(
            outputFile: File,
            outputUriString: String,
            expectedWidth: Int,
            expectedHeight: Int,
            expectAudioTrack: Boolean,
            audioStatus: AudioMuxStatus,
            hasActualAudioTrackOverride: Boolean?,
        ): Result<VideoOutputMetadata> = runCatching {
            require(outputFile.exists() && outputFile.length() >= 32L) { "Empty output MP4" }
            val bytes = outputFile.readBytes()
            val ftyp = String(bytes.copyOfRange(4, 8), Charsets.US_ASCII)
            require(ftyp == "ftyp") { "Missing MP4 ftyp header" }
            val hasAudio = hasActualAudioTrackOverride ?: expectAudioTrack
            if (expectAudioTrack) {
                require(hasAudio) { "Missing required AAC audio track" }
            }
            VideoOutputMetadata(
                outputUriString = outputUriString,
                filePath = outputFile.absolutePath,
                fileSizeBytes = outputFile.length(),
                durationMs = 6_000L,
                width = expectedWidth,
                height = expectedHeight,
                hasVideoTrack = true,
                hasAudioTrack = hasAudio,
                videoMimeType = "video/avc",
                audioMimeType = if (hasAudio) "audio/mp4a-latm" else null,
                audioStatus = if (hasAudio) audioStatus else AudioMuxStatus.NO_AUDIO_REQUESTED,
                verifiedAtEpochMs = System.currentTimeMillis(),
            )
        }
    }

    private class TestHarnessComposerPort(
        private val verifier: MinimalHeaderVerifier,
        private val writeValidHeader: Boolean,
        private val simulateAudioTrackMissing: Boolean = false,
        private val slowEncodeSteps: Int = 2,
    ) : VideoCompositionPort {
        override val executionMode: VideoExecutionMode = VideoExecutionMode.LOCAL_COMPOSITION
        override val engineName: String = "Test Harness Port"

        override suspend fun validateRequest(
            request: VideoCompositionRequest,
            outputDirectory: File,
        ): Result<ValidatedVideoPlan> = runCatching {
            require(request.images.isNotEmpty()) { "At least one image required." }
            ValidatedVideoPlan(
                request = request,
                images = request.images.map { ValidatedImageMetadata(it.uriString, "image/jpeg", 1080, 1920, it.caption) },
                audio = request.audioTrack?.let {
                    ValidatedAudioMetadata(
                        uriString = it.uriString,
                        mimeType = "audio/mpeg",
                        sourceDurationMs = 5_000L,
                        trimStartMs = it.trimStartMs,
                        trimEndMs = it.trimEndMs ?: 5_000L,
                        volume = it.volume,
                        fadeInMs = it.fadeInMs,
                        fadeOutMs = it.fadeOutMs,
                        loopToMatchVideo = it.loopToMatchVideo,
                    )
                },
                effectiveTransitionMs = 500L,
                totalFrames = 48,
                totalDurationMs = 2_000L,
            )
        }

        override suspend fun compose(
            plan: ValidatedVideoPlan,
            tempWorkingDir: File,
            finalOutputFile: File,
            finalOutputUriString: String,
            onProgress: suspend (Float, String, String) -> Unit,
            isCancelled: () -> Boolean,
        ): Result<VideoOutputMetadata> {
            tempWorkingDir.mkdirs()
            val tempFile = File(tempWorkingDir, "wip.tmp.mp4")
            return runCatching {
                repeat(slowEncodeSteps) { step ->
                    if (isCancelled()) throw InterruptedException("Cancelled")
                    onProgress((step + 1f) / slowEncodeSteps, "Step $step", "مرحله $step")
                    delay(20L)
                }
                if (writeValidHeader) {
                    val header = byteArrayOf(0, 0, 0, 24, 'f'.code.toByte(), 't'.code.toByte(), 'y'.code.toByte(), 'p'.code.toByte()) + ByteArray(64)
                    tempFile.writeBytes(header)
                } else {
                    tempFile.writeBytes(byteArrayOf(1, 2, 3))
                }
                tempFile.copyTo(finalOutputFile, overwrite = true)
                val expectAudio = plan.audio != null
                verifier.verifyWithOverride(
                    outputFile = finalOutputFile,
                    outputUriString = finalOutputUriString,
                    expectedWidth = plan.request.orientation.width,
                    expectedHeight = plan.request.orientation.height,
                    expectAudioTrack = expectAudio,
                    audioStatus = if (expectAudio) AudioMuxStatus.AUDIO_MUXED_AAC else AudioMuxStatus.NO_AUDIO_REQUESTED,
                    hasActualAudioTrackOverride = if (expectAudio && simulateAudioTrackMissing) false else expectAudio,
                ).getOrThrow()
            }.onFailure {
                finalOutputFile.delete()
            }
        }
    }

    @Test
    fun `long form segmented production plan tracks chapters and allows checkpoint resume`() {
        val plan = com.example.afrina.core.video.LongFormProductionPlan(
            projectId = "proj-long-1",
            projectTitle = "Advanced Persian Architecture Course",
            totalDurationSeconds = 120,
            orientation = VideoOrientation.LANDSCAPE_720P,
            chapters = listOf(
                com.example.afrina.core.video.VideoChapterSegment(
                    chapterId = "ch-1",
                    chapterTitle = "Introduction",
                    segmentIndex = 0,
                    startTimeMs = 0L,
                    durationMs = 30_000L,
                    prompt = "Arch intro",
                    isCompleted = true,
                    outputFilePath = "/tmp/ch1.mp4",
                ),
                com.example.afrina.core.video.VideoChapterSegment(
                    chapterId = "ch-2",
                    chapterTitle = "Domed Vaults",
                    segmentIndex = 1,
                    startTimeMs = 30_000L,
                    durationMs = 30_000L,
                    prompt = "Domed vaults analysis",
                    isCompleted = false,
                ),
            ),
            currentCheckpointIndex = 1,
        )
        assertEquals(2, plan.chapters.size)
        assertEquals(1, plan.currentCheckpointIndex)
        assertTrue(plan.chapters[0].isCompleted)
        assertFalse(plan.chapters[1].isCompleted)
        assertEquals(VideoOrientation.LANDSCAPE_720P, plan.orientation)
    }
}

