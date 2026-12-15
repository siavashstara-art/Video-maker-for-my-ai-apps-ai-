package com.example

import com.example.afrina.core.video.AudioBeatAnalyzer
import com.example.afrina.core.video.FrameRenderMath
import com.example.afrina.core.video.ScriptToneBand
import com.example.afrina.core.video.SmartBRollPlanner
import com.example.afrina.core.video.SubtitlePosition
import com.example.afrina.core.video.SubtitleStyle
import com.example.afrina.core.video.TimedSubtitleCue
import com.example.afrina.core.video.ToneScriptGenerator
import com.example.afrina.core.video.VideoExportLimits
import com.example.afrina.core.video.VideoTransitionType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoFrameRenderMathTest {

    @Test
    fun `foreground rectangle preserves image aspect ratio across portrait and landscape targets`() {
        val portraitTargetW = 720
        val portraitTargetH = 1280
        val landscapeSrcW = 1920
        val landscapeSrcH = 1080
        val srcRatio = landscapeSrcW.toFloat() / landscapeSrcH.toFloat()

        for (step in listOf(0f, 0.5f, 1f)) {
            val rect = FrameRenderMath.computeAspectPreservingForegroundRect(
                srcWidth = landscapeSrcW,
                srcHeight = landscapeSrcH,
                dstWidth = portraitTargetW,
                dstHeight = portraitTargetH,
                slideIndex = 0,
                slideProgress = step,
                kenBurnsEnabled = true,
            )
            val drawnRatio = rect.width / rect.height
            assertEquals(srcRatio, drawnRatio, 0.002f)
        }

        val startRect = FrameRenderMath.computeAspectPreservingForegroundRect(
            srcWidth = landscapeSrcW,
            srcHeight = landscapeSrcH,
            dstWidth = portraitTargetW,
            dstHeight = portraitTargetH,
            slideIndex = 0,
            slideProgress = 0f,
            kenBurnsEnabled = true,
        )
        val endRect = FrameRenderMath.computeAspectPreservingForegroundRect(
            srcWidth = landscapeSrcW,
            srcHeight = landscapeSrcH,
            dstWidth = portraitTargetW,
            dstHeight = portraitTargetH,
            slideIndex = 0,
            slideProgress = 1f,
            kenBurnsEnabled = true,
        )
        assertTrue("Ken Burns zoom should expand slide 0", endRect.width > startRect.width)
    }

    @Test
    fun `cover backdrop fills destination viewport cleanly`() {
        val backdrop = FrameRenderMath.computeCoverBackdropRect(
            srcWidth = 800,
            srcHeight = 1200,
            dstWidth = 1280,
            dstHeight = 720,
        )
        assertTrue(backdrop.width >= 1280f)
        assertTrue(backdrop.height >= 720f)
    }

    @Test
    fun `transition timing clamps to slide duration and ignores cut or single slide`() {
        assertEquals(0L, FrameRenderMath.computeEffectiveTransitionMs(1, 3000L, 500L, VideoTransitionType.CROSS_FADE))
        assertEquals(0L, FrameRenderMath.computeEffectiveTransitionMs(3, 3000L, 500L, VideoTransitionType.CUT))
        assertEquals(800L, FrameRenderMath.computeEffectiveTransitionMs(3, 2000L, 1500L, VideoTransitionType.SLIDE_LEFT))
    }

    @Test
    fun `frame timeline sampler triggers transition only near slide boundary`() {
        val midFrame = FrameRenderMath.sampleFrameState(
            frameIndex = 24,
            fps = 24,
            imageCount = 2,
            perImageDurationMs = 3_000L,
            effectiveTransitionMs = 500L,
        )
        assertEquals(0, midFrame.slideIndex)
        assertNull(midFrame.nextSlideIndex)
        assertEquals(0f, midFrame.transitionProgress, 0.001f)

        val transitionFrame = FrameRenderMath.sampleFrameState(
            frameIndex = 66, // 2750ms inside 3000ms slide with 500ms transition
            fps = 24,
            imageCount = 2,
            perImageDurationMs = 3_000L,
            effectiveTransitionMs = 500L,
        )
        assertEquals(0, transitionFrame.slideIndex)
        assertEquals(1, transitionFrame.nextSlideIndex)
        assertEquals(0.5f, transitionFrame.transitionProgress, 0.02f)
    }

    @Test
    fun `persian rtl detection and timed subtitle cues resolve accurately`() {
        assertTrue(FrameRenderMath.containsRtlCharacters("سلام آفرینا 2026"))
        assertFalse(FrameRenderMath.containsRtlCharacters("Hello AFRINA 2026"))

        val defaultStyle = SubtitleStyle(position = SubtitlePosition.BOTTOM)
        val cues = listOf(
            TimedSubtitleCue(id = "c1", text = "زیرنویس اول", startTimeMs = 1_000L, endTimeMs = 2_500L),
        )
        val insideCue = FrameRenderMath.resolveCaptionsForTimestamp(
            timeMs = 1_500L,
            slideCaption = "Fallback",
            globalCaption = "Global",
            subtitleCues = cues,
            defaultStyle = defaultStyle,
        )
        assertEquals(1, insideCue.size)
        assertEquals("زیرنویس اول", insideCue.first().text)

        val outsideCue = FrameRenderMath.resolveCaptionsForTimestamp(
            timeMs = 3_000L,
            slideCaption = "",
            globalCaption = "English Global Caption",
            subtitleCues = cues,
            defaultStyle = defaultStyle,
        )
        assertNotNull(outsideCue.firstOrNull())
        assertEquals("English Global Caption", outsideCue.first().text)
    }

    @Test
    fun `audio envelope gain computes fade in plateau and fade out accurately`() {
        val total = 5_000L
        assertEquals(0f, FrameRenderMath.computeAudioEnvelopeGain(0L, total, 1.2f, 1_000L, 1_000L), 0.001f)
        assertEquals(0.6f, FrameRenderMath.computeAudioEnvelopeGain(500L, total, 1.2f, 1_000L, 1_000L), 0.001f)
        assertEquals(1.2f, FrameRenderMath.computeAudioEnvelopeGain(2_500L, total, 1.2f, 1_000L, 1_000L), 0.001f)
        assertEquals(0.6f, FrameRenderMath.computeAudioEnvelopeGain(4_500L, total, 1.2f, 1_000L, 1_000L), 0.001f)
        assertEquals(0f, FrameRenderMath.computeAudioEnvelopeGain(5_000L, total, 1.2f, 1_000L, 1_000L), 0.001f)
    }

    @Test
    fun `kinetic word spans highlight active persian and english words across progress`() {
        val persianWordsStart = FrameRenderMath.resolveKineticWords("موتور هوشمند آفرینا آماده است", 0.05f)
        assertEquals(5, persianWordsStart.size)
        assertTrue(persianWordsStart[0].isHighlighted)
        assertFalse(persianWordsStart[4].isHighlighted)

        val englishWordsEnd = FrameRenderMath.resolveKineticWords("Build fast with AFRINA", 0.95f)
        assertEquals(4, englishWordsEnd.size)
        assertTrue(englishWordsEnd[3].isHighlighted)
        assertEquals("AFRINA", englishWordsEnd[3].word)
    }

    @Test
    fun `beat sync snapping and pulse timing align to musical bpm`() {
        val snapped = FrameRenderMath.computeBeatSnappedDurationMs(
            requestedMs = 3_100L,
            bpm = 120, // 500ms per beat, 1000ms per 2 beats
            minMs = VideoExportLimits.MIN_IMAGE_DURATION_MS,
            maxMs = VideoExportLimits.MAX_IMAGE_DURATION_MS,
        )
        assertEquals(3_000L, snapped)

        val onBeatPulse = FrameRenderMath.computeBeatPulseIntensity(timeMs = 1_000L, bpm = 120, beatSyncEnabled = true)
        val offBeatPulse = FrameRenderMath.computeBeatPulseIntensity(timeMs = 1_250L, bpm = 120, beatSyncEnabled = true)
        assertEquals(1.0f, onBeatPulse, 0.001f)
        assertEquals(0.0f, offBeatPulse, 0.001f)

        // Synthetic 120 BPM energy curve (peak every 25 windows at 20ms/window = 500ms)
        val energies = MutableList(150) { idx -> if (idx % 25 == 0) 0.9f else 0.1f }
        val estimatedBpm = AudioBeatAnalyzer.estimateBpmFromEnergyCurve(energies, windowMs = 20L)
        assertTrue("Expected estimated BPM near 120, got $estimatedBpm", estimatedBpm in 115..125)
    }

    @Test
    fun `tone dial script generator and smart b-roll planner produce valid bilingual outputs`() {
        val formalPlan = ToneScriptGenerator.generate(
            projectTitle = "AFRINA Engine",
            slideCount = 3,
            toneDial = 0.1f,
            isFa = true,
            perSlideDurationMs = 3_000L,
            bpm = 120,
            beatSyncEnabled = true,
        )
        assertEquals(ScriptToneBand.SCIENTIFIC_FORMAL, formalPlan.toneBand)
        assertEquals(3, formalPlan.slideCaptions.size)
        assertEquals(3, formalPlan.timedCues.size)
        assertEquals(3, formalPlan.bRollTags.size)

        val viralPlan = ToneScriptGenerator.generate(
            projectTitle = "AFRINA Engine",
            slideCount = 2,
            toneDial = 0.9f,
            isFa = false,
            perSlideDurationMs = 2_500L,
            bpm = 120,
            beatSyncEnabled = false,
        )
        assertEquals(ScriptToneBand.VIRAL_ENERGETIC, viralPlan.toneBand)
        assertTrue(viralPlan.globalCaption.contains("AFRINA Engine"))

        val assignments = SmartBRollPlanner.computeAutoBRollAssignments(
            items = listOf("uri://1" to "AI Architecture", "uri://2" to "Studio Beat"),
            uriSelector = { it.first },
            existingPipSelector = { null },
            captionSelector = { it.second },
            projectTitle = "AFRINA",
            isFa = false,
        )
        assertEquals("uri://2", assignments[0].first)
        assertEquals("uri://1", assignments[1].first)
        assertTrue(assignments[0].second.contains("B-Roll"))
    }
}
