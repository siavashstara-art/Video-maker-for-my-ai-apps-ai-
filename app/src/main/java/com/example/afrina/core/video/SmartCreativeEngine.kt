package com.example.afrina.core.video

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import java.nio.ByteOrder
import java.util.UUID
import kotlin.math.roundToInt
import kotlin.math.sqrt

enum class ScriptToneBand {
    SCIENTIFIC_FORMAL,
    BALANCED_STORY,
    VIRAL_ENERGETIC,
}

data class ToneScriptPlan(
    val toneBand: ScriptToneBand,
    val globalCaption: String,
    val slideCaptions: List<String>,
    val timedCues: List<TimedSubtitleCue>,
    val bRollTags: List<String>,
)

object ToneScriptGenerator {

    fun bandFor(toneDial: Float): ScriptToneBand {
        val clamped = toneDial.coerceIn(0f, 1f)
        return when {
            clamped < 0.34f -> ScriptToneBand.SCIENTIFIC_FORMAL
            clamped <= 0.67f -> ScriptToneBand.BALANCED_STORY
            else -> ScriptToneBand.VIRAL_ENERGETIC
        }
    }

    fun generate(
        projectTitle: String,
        slideCount: Int,
        toneDial: Float,
        isFa: Boolean,
        perSlideDurationMs: Long,
        bpm: Int,
        beatSyncEnabled: Boolean,
    ): ToneScriptPlan {
        val band = bandFor(toneDial)
        val cleanTitle = projectTitle.trim().ifEmpty { if (isFa) "پروژه آفرینا" else "AFRINA Showcase" }
        val safeCount = slideCount.coerceAtLeast(1)
        val effectiveSlideMs = if (beatSyncEnabled) {
            FrameRenderMath.computeBeatSnappedDurationMs(perSlideDurationMs, bpm)
        } else {
            perSlideDurationMs.coerceIn(
                VideoExportLimits.MIN_IMAGE_DURATION_MS,
                VideoExportLimits.MAX_IMAGE_DURATION_MS,
            )
        }

        val slideCaptions = List(safeCount) { idx ->
            buildSlideCaption(cleanTitle, idx, safeCount, band, isFa)
        }
        val bRollTags = slideCaptions.mapIndexed { idx, caption ->
            SmartBRollPlanner.suggestTag(caption = caption, projectTitle = cleanTitle, slideIndex = idx, isFa = isFa)
        }

        val cues = mutableListOf<TimedSubtitleCue>()
        slideCaptions.forEachIndexed { idx, caption ->
            val startMs = idx * effectiveSlideMs
            val endMs = ((idx + 1) * effectiveSlideMs - 80L).coerceAtLeast(startMs + 400L)
            cues += TimedSubtitleCue(
                id = "tone-${UUID.randomUUID().toString().take(6)}",
                text = caption,
                startTimeMs = startMs,
                endTimeMs = endMs,
            )
        }

        val globalCaption = when (band) {
            ScriptToneBand.SCIENTIFIC_FORMAL -> if (isFa) {
                "تحلیل فنی و مستند: $cleanTitle"
            } else {
                "Technical Overview: $cleanTitle"
            }
            ScriptToneBand.BALANCED_STORY -> if (isFa) {
                "داستان ساخت $cleanTitle • روایت خلاقانه"
            } else {
                "The Story of $cleanTitle • Crafted with Precision"
            }
            ScriptToneBand.VIRAL_ENERGETIC -> if (isFa) {
                "$cleanTitle — سریع، قدرتمند و آماده انتشار!"
            } else {
                "$cleanTitle — Bold, Fast & Built to Stand Out!"
            }
        }

        return ToneScriptPlan(
            toneBand = band,
            globalCaption = globalCaption,
            slideCaptions = slideCaptions,
            timedCues = cues,
            bRollTags = bRollTags,
        )
    }

    private fun buildSlideCaption(
        title: String,
        index: Int,
        total: Int,
        band: ScriptToneBand,
        isFa: Boolean,
    ): String {
        val isFirst = index == 0
        val isLast = index == total - 1 && total > 1
        return when (band) {
            ScriptToneBand.SCIENTIFIC_FORMAL -> when {
                isFirst -> if (isFa) "فصل ۱: معرفی ساختار و معماری $title" else "Phase 1: Architecture & Core Specification of $title"
                isLast -> if (isFa) "جمع‌بندی فنی و شاخص‌های کلیدی عملکرد" else "Technical Summary & Verified Performance Benchmarks"
                else -> if (isFa) "بخش ${index + 1}: تحلیل داده‌ها و جریان پردازش دقیق" else "Module ${index + 1}: Precision Workflow & Metric Validation"
            }
            ScriptToneBand.BALANCED_STORY -> when {
                isFirst -> if (isFa) "شروع یک ایده تازه در $title" else "Where the vision behind $title begins"
                isLast -> if (isFa) "قدم بعدی را با قدرت بسازید" else "Ready to bring the next chapter to life"
                else -> if (isFa) "نمایی از جزئیات و ظرافت طراحی در صحنه ${index + 1}" else "Scene ${index + 1}: Every detail shaped with purpose"
            }
            ScriptToneBand.VIRAL_ENERGETIC -> when {
                isFirst -> if (isFa) "توقف کن! این تحول $title را ببین" else "STOP SCROLLING! Watch $title in action"
                isLast -> if (isFa) "همین الان ذخیره کن و با تیم خودت بساز!" else "SAVE THIS NOW & Build Yours Today!"
                else -> if (isFa) "قدرت واقعی صحنه ${index + 1} را از دست نده!" else "Level ${index + 1}: Pure Speed & Next-Gen Energy!"
            }
        }
    }
}

object SmartBRollPlanner {

    private data class KeywordRule(
        val keywords: List<String>,
        val tagFa: String,
        val tagEn: String,
    )

    private val RULES = listOf(
        KeywordRule(
            keywords = listOf("هوش", "معماری", "کد", "الگوریتم", "تحلیل", "داده", "ai", "code", "arch", "data", "tech", "module"),
            tagFa = "B-Roll: نمای کلوزآپ رابط کاربری و جریان داده",
            tagEn = "B-Roll: UI & Data Telemetry Close-Up",
        ),
        KeywordRule(
            keywords = listOf("داستان", "شروع", "ایده", "طراحی", "ظرافت", "story", "vision", "design", "detail", "craft"),
            tagFa = "B-Roll: نمای سینمایی استودیو و نورپردازی نرم",
            tagEn = "B-Roll: Warm Studio Atmosphere Cutaway",
        ),
        KeywordRule(
            keywords = listOf("سریع", "قدرت", "تحول", "وایرال", "ببین", "scroll", "speed", "energy", "action", "bold", "now"),
            tagFa = "B-Roll: کات سریع محصول با زوم پویا",
            tagEn = "B-Roll: High-Tempo Product Macro Cutaway",
        ),
        KeywordRule(
            keywords = listOf("صدا", "موزیک", "ضرب", "آهنگ", "audio", "music", "beat", "sound"),
            tagFa = "B-Roll: موج صدا و میکسر استودیو",
            tagEn = "B-Roll: Studio Waveform & Rhythm Overlay",
        ),
    )

    fun suggestTag(
        caption: String,
        projectTitle: String,
        slideIndex: Int,
        isFa: Boolean,
    ): String {
        val haystack = "$caption $projectTitle".lowercase()
        val matched = RULES.firstOrNull { rule ->
            rule.keywords.any { kw -> haystack.contains(kw) }
        }
        if (matched != null) {
            return if (isFa) matched.tagFa else matched.tagEn
        }
        return if (isFa) {
            when (slideIndex % 3) {
                0 -> "B-Roll: نمای افتتاحیه و کادر باز"
                1 -> "B-Roll: تصویر کمکی جزئیات صحنه"
                else -> "B-Roll: نمای جمع‌بندی و برندینگ"
            }
        } else {
            when (slideIndex % 3) {
                0 -> "B-Roll: Establishing Wide Inset"
                1 -> "B-Roll: Complementary Detail PiP"
                else -> "B-Roll: Closing Showcase Overlay"
            }
        }
    }

    /**
     * Pairs each slide with a complementary PiP B-Roll URI from the deck (if >= 2 slides and no
     * manual PiP image is already set) plus its semantic B-Roll keyword tag.
     */
    fun <T> computeAutoBRollAssignments(
        items: List<T>,
        uriSelector: (T) -> String,
        existingPipSelector: (T) -> String?,
        captionSelector: (T) -> String,
        projectTitle: String,
        isFa: Boolean,
    ): List<Pair<String?, String>> {
        if (items.isEmpty()) return emptyList()
        return items.mapIndexed { idx, item ->
            val tag = suggestTag(
                caption = captionSelector(item),
                projectTitle = projectTitle,
                slideIndex = idx,
                isFa = isFa,
            )
            val existingPip = existingPipSelector(item)?.takeIf { it.isNotBlank() }
            val resolvedPip = existingPip ?: if (items.size >= 2) {
                // Pair with complementary slide (next or wrap-around) so PiP adds visual richness
                val partnerIdx = (idx + 1) % items.size
                uriSelector(items[partnerIdx])
            } else {
                null
            }
            resolvedPip to tag
        }
    }
}

object AudioBeatAnalyzer {

    private const val DEFAULT_BPM = 120
    private const val MIN_BPM = 72
    private const val MAX_BPM = 168

    /**
     * Lightweight bounded on-device BPM estimator.
     * Samples up to ~6 seconds of PCM audio energy frames (20ms windows) and estimates
     * rhythmic tempo from onset peaks. Safely falls back to 120 BPM on decode errors or
     * headless environments where hardware decoders are absent.
     */
    fun estimateBpm(context: Context, uriString: String): Int {
        return runCatching {
            val uri = Uri.parse(uriString)
            val extractor = MediaExtractor()
            var decoder: MediaCodec? = null
            try {
                extractor.setDataSource(context, uri, null)
                var audioTrack = -1
                for (i in 0 until extractor.trackCount) {
                    val mime = extractor.getTrackFormat(i).getString(MediaFormat.KEY_MIME)
                    if (mime != null && mime.startsWith("audio/")) {
                        audioTrack = i
                        break
                    }
                }
                if (audioTrack < 0) return@runCatching DEFAULT_BPM
                extractor.selectTrack(audioTrack)
                val format = extractor.getTrackFormat(audioTrack)
                val mime = format.getString(MediaFormat.KEY_MIME) ?: return@runCatching DEFAULT_BPM
                var sampleRate = if (format.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                    format.getInteger(MediaFormat.KEY_SAMPLE_RATE).coerceAtLeast(8_000)
                } else 44_100
                var channels = if (format.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                    format.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceIn(1, 8)
                } else 1
                var pcmEncoding = AudioFormat.ENCODING_PCM_16BIT

                decoder = MediaCodec.createDecoderByType(mime).apply {
                    configure(format, null, null, 0)
                    start()
                }

                val windowMs = 20L
                val samplesPerWindow = ((sampleRate * windowMs) / 1_000L).toInt().coerceAtLeast(160)
                val maxWindows = 300 // ~6 seconds max
                val energies = ArrayList<Float>(maxWindows)

                var accumSq = 0.0
                var accumCount = 0
                var inputDone = false
                var outputDone = false
                val info = MediaCodec.BufferInfo()
                var loopGuard = 0

                while (!outputDone && energies.size < maxWindows && loopGuard < 2000) {
                    loopGuard++
                    if (!inputDone) {
                        val inIdx = decoder.dequeueInputBuffer(5_000L)
                        if (inIdx >= 0) {
                            val buf = decoder.getInputBuffer(inIdx)!!
                            val size = extractor.readSampleData(buf, 0)
                            if (size < 0) {
                                decoder.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                inputDone = true
                            } else {
                                decoder.queueInputBuffer(inIdx, 0, size, extractor.sampleTime, 0)
                                extractor.advance()
                            }
                        }
                    }

                    val outIdx = decoder.dequeueOutputBuffer(info, 5_000L)
                    when {
                        outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            val outFmt = decoder.outputFormat
                            if (outFmt.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                                sampleRate = outFmt.getInteger(MediaFormat.KEY_SAMPLE_RATE).coerceAtLeast(8_000)
                            }
                            if (outFmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                                channels = outFmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceIn(1, 8)
                            }
                            if (outFmt.containsKey(MediaFormat.KEY_PCM_ENCODING)) {
                                pcmEncoding = outFmt.getInteger(MediaFormat.KEY_PCM_ENCODING)
                            }
                        }
                        outIdx >= 0 -> {
                            val outBuf = decoder.getOutputBuffer(outIdx)
                            if (outBuf != null && info.size > 0) {
                                outBuf.position(info.offset)
                                outBuf.limit(info.offset + info.size)
                                val ordered = outBuf.slice().order(ByteOrder.LITTLE_ENDIAN)
                                val isFloat = pcmEncoding == AudioFormat.ENCODING_PCM_FLOAT
                                val bytesPerSample = if (isFloat) 4 else 2
                                val frames = info.size / (bytesPerSample * channels)
                                for (f in 0 until frames) {
                                    val sample = if (isFloat) {
                                        val s = ordered.float
                                        for (c in 1 until channels) ordered.float
                                        s.toDouble()
                                    } else {
                                        val s = ordered.short / 32768.0
                                        for (c in 1 until channels) ordered.short
                                        s
                                    }
                                    accumSq += sample * sample
                                    accumCount++
                                    if (accumCount >= samplesPerWindow) {
                                        energies += sqrt(accumSq / accumCount).toFloat()
                                        accumSq = 0.0
                                        accumCount = 0
                                        if (energies.size >= maxWindows) break
                                    }
                                }
                            }
                            val eos = (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0
                            decoder.releaseOutputBuffer(outIdx, false)
                            if (eos) outputDone = true
                        }
                    }
                }

                estimateBpmFromEnergyCurve(energies, windowMs)
            } finally {
                runCatching { decoder?.stop() }
                runCatching { decoder?.release() }
                runCatching { extractor.release() }
            }
        }.getOrDefault(DEFAULT_BPM)
    }

    internal fun estimateBpmFromEnergyCurve(energies: List<Float>, windowMs: Long = 20L): Int {
        if (energies.size < 25) return DEFAULT_BPM
        val mean = energies.average().toFloat()
        if (mean <= 0.0001f) return DEFAULT_BPM

        val threshold = mean * 1.28f
        val minPeakGapWindows = (280L / windowMs).toInt().coerceAtLeast(4)
        var lastPeakIdx = -minPeakGapWindows
        var peakCount = 0
        var firstPeakIdx = -1

        for (i in 1 until energies.lastIndex) {
            val cur = energies[i]
            if (cur > threshold && cur >= energies[i - 1] && cur > energies[i + 1]) {
                if (i - lastPeakIdx >= minPeakGapWindows) {
                    if (firstPeakIdx < 0) firstPeakIdx = i
                    lastPeakIdx = i
                    peakCount++
                }
            }
        }
        if (peakCount < 3 || lastPeakIdx <= firstPeakIdx) return DEFAULT_BPM

        val spanMinutes = ((lastPeakIdx - firstPeakIdx) * windowMs) / 60_000.0
        if (spanMinutes <= 0.0) return DEFAULT_BPM
        var rawBpm = ((peakCount - 1) / spanMinutes)
        while (rawBpm < MIN_BPM) rawBpm *= 2.0
        while (rawBpm > MAX_BPM) rawBpm /= 2.0
        return rawBpm.roundToInt().coerceIn(MIN_BPM, MAX_BPM)
    }
}
