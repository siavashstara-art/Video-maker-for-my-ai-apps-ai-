package com.example.afrina.feature.video

import android.net.Uri
import android.widget.MediaController
import android.widget.VideoView
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Replay
import androidx.compose.material.icons.outlined.Slideshow
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.example.afrina.core.designsystem.AfrinaPalette
import com.example.afrina.core.designsystem.AfrinaSurfaceCard
import com.example.afrina.core.designsystem.MonoChip
import com.example.afrina.core.designsystem.SectionHeader
import com.example.afrina.core.i18n.LocalAfrinaStrings
import com.example.afrina.core.video.FrameRenderMath
import com.example.afrina.core.video.SubtitlePosition
import com.example.afrina.core.video.SubtitleTextAlignment
import com.example.afrina.core.video.VideoOrientation
import com.example.afrina.core.video.VideoTransitionType
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

@Composable
fun CompositionPreviewCard(
    uiState: VideoStudioUiState,
    isFa: Boolean,
    onSeekMs: (Long) -> Unit,
    onTogglePlay: () -> Unit,
    onStopPlay: () -> Unit,
) {
    val strings = LocalAfrinaStrings.current
    val totalMs = uiState.totalDurationMs

    LaunchedEffect(uiState.isPreviewPlaying, totalMs) {
        if (!uiState.isPreviewPlaying || totalMs <= 0L) return@LaunchedEffect
        var cursor = uiState.previewTimeMs
        while (cursor < totalMs) {
            delay(33L)
            cursor = (cursor + 33L).coerceAtMost(totalMs)
            onSeekMs(cursor)
            if (cursor >= totalMs) {
                onStopPlay()
                break
            }
        }
    }

    AfrinaSurfaceCard {
        SectionHeader(
            title = strings.videoPreviewTitle,
            icon = Icons.Outlined.Slideshow,
        )
        Spacer(Modifier.height(10.dp))

        if (uiState.slides.isEmpty()) {
            Text(
                text = strings.videoNoImagesHint,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            return@AfrinaSurfaceCard
        }

        val ratio = if (uiState.orientation == VideoOrientation.PORTRAIT_720P) 9f / 16f else 16f / 9f
        val maxFrameWidth = if (uiState.orientation == VideoOrientation.PORTRAIT_720P) 250.dp else 440.dp

        val clampedTime = uiState.previewTimeMs.coerceIn(0L, (totalMs - 1L).coerceAtLeast(0L))
        val fps = 24
        val frameIndex = ((clampedTime * fps) / 1_000L).toInt().coerceAtLeast(0)
        val sample = FrameRenderMath.sampleFrameState(
            frameIndex = frameIndex,
            fps = fps,
            imageCount = uiState.slides.size,
            perImageDurationMs = uiState.perImageDurationMs,
            effectiveTransitionMs = uiState.effectiveTransitionMs,
        )
        val currentSlide = uiState.slides.getOrNull(sample.slideIndex)
        val nextSlide = sample.nextSlideIndex?.let { uiState.slides.getOrNull(it) }
        val slideStartMs = sample.slideIndex * uiState.perImageDurationMs
        val activeCaptions = FrameRenderMath.resolveCaptionsForTimestamp(
            timeMs = clampedTime,
            slideCaption = currentSlide?.caption.orEmpty(),
            globalCaption = uiState.globalCaption,
            subtitleCues = uiState.subtitleCues,
            defaultStyle = uiState.subtitleStyle,
            slideStartMs = slideStartMs,
            slideDurationMs = uiState.perImageDurationMs,
        )
        val beatPulse = FrameRenderMath.computeBeatPulseIntensity(
            timeMs = clampedTime,
            bpm = uiState.bpm,
            beatSyncEnabled = uiState.beatSyncEnabled,
        )

        val audioGain = uiState.audioDraft?.let { audio ->
            FrameRenderMath.computeAudioEnvelopeGain(
                timelineTimeMs = clampedTime,
                totalAudioDurationMs = totalMs,
                baseVolume = audio.volume,
                fadeInMs = audio.fadeInMs,
                fadeOutMs = audio.fadeOutMs,
            )
        }

        Box(
            modifier = Modifier
                .align(Alignment.CenterHorizontally)
                .widthIn(max = maxFrameWidth)
                .fillMaxWidth()
                .aspectRatio(ratio)
                .clip(RoundedCornerShape(14.dp))
                .background(Color(0xFF1A1613)),
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val dstW = size.width.roundToInt().coerceAtLeast(1)
                val dstH = size.height.roundToInt().coerceAtLeast(1)

                fun drawPreviewSlide(
                    slide: SelectedSlideDraft?,
                    slideIndex: Int,
                    slideProgress: Float,
                    alpha: Float,
                    translateX: Float,
                ) {
                    val bmp = slide?.previewThumbnail ?: return
                    if (alpha <= 0.01f) return
                    val backdrop = FrameRenderMath.computeCoverBackdropRect(
                        srcWidth = bmp.width,
                        srcHeight = bmp.height,
                        dstWidth = dstW,
                        dstHeight = dstH,
                    )
                    drawImage(
                        image = bmp,
                        srcOffset = IntOffset.Zero,
                        srcSize = IntSize(bmp.width, bmp.height),
                        dstOffset = IntOffset((backdrop.left + translateX).roundToInt(), backdrop.top.roundToInt()),
                        dstSize = IntSize(backdrop.width.roundToInt().coerceAtLeast(1), backdrop.height.roundToInt().coerceAtLeast(1)),
                        alpha = alpha * 0.28f,
                    )

                    val fg = FrameRenderMath.computeAspectPreservingForegroundRect(
                        srcWidth = bmp.width,
                        srcHeight = bmp.height,
                        dstWidth = dstW,
                        dstHeight = dstH,
                        slideIndex = slideIndex,
                        slideProgress = slideProgress,
                        kenBurnsEnabled = uiState.kenBurnsEnabled,
                        beatPulse = beatPulse,
                    )
                    drawImage(
                        image = bmp,
                        srcOffset = IntOffset.Zero,
                        srcSize = IntSize(bmp.width, bmp.height),
                        dstOffset = IntOffset((fg.left + translateX).roundToInt(), fg.top.roundToInt()),
                        dstSize = IntSize(fg.width.roundToInt().coerceAtLeast(1), fg.height.roundToInt().coerceAtLeast(1)),
                        alpha = alpha,
                    )
                }

                val t = sample.transitionProgress
                when {
                    nextSlide == null || t <= 0f || uiState.transitionType == VideoTransitionType.CUT -> {
                        drawPreviewSlide(currentSlide, sample.slideIndex, sample.slideProgress, 1f, 0f)
                    }
                    uiState.transitionType == VideoTransitionType.CROSS_FADE -> {
                        drawPreviewSlide(currentSlide, sample.slideIndex, sample.slideProgress, (1f - t).coerceIn(0f, 1f), 0f)
                        drawPreviewSlide(nextSlide, sample.nextSlideIndex, 0f, t.coerceIn(0f, 1f), 0f)
                    }
                    uiState.transitionType == VideoTransitionType.SLIDE_LEFT -> {
                        val smooth = t * t * (3f - 2f * t)
                        val shift = size.width * smooth
                        drawPreviewSlide(currentSlide, sample.slideIndex, sample.slideProgress, 1f, -shift)
                        drawPreviewSlide(nextSlide, sample.nextSlideIndex, 0f, 1f, size.width - shift)
                    }
                }
            }

            // Smart B-Roll Picture-in-Picture (PiP) overlay preview
            val pipThumb = currentSlide?.overlayPreviewThumbnail
            if (pipThumb != null) {
                Image(
                    bitmap = pipThumb,
                    contentDescription = "B-Roll PiP Overlay",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(12.dp)
                        .size(width = 64.dp, height = 64.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .border(1.5.dp, AfrinaPalette.ChampagneGold, RoundedCornerShape(10.dp)),
                )
            }

            if (uiState.beatSyncEnabled) {
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = Color(0xAA1A1613),
                    border = BorderStroke(
                        1.dp,
                        if (beatPulse > 0.35f) AfrinaPalette.ChampagneGold else AfrinaPalette.WarmTaupe.copy(alpha = 0.5f),
                    ),
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(10.dp),
                ) {
                    Text(
                        text = "${uiState.bpm} BPM",
                        color = if (beatPulse > 0.35f) AfrinaPalette.ChampagneGold else AfrinaPalette.IvoryInkDark,
                        style = MaterialTheme.typography.labelSmall,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                    )
                }
            }

            // Subtitle overlay matching chosen position, alignment, BiDi direction, and Kinetic highlights
            activeCaptions.forEach { caption ->
                val isRtl = when (caption.style.alignment) {
                    SubtitleTextAlignment.RTL -> true
                    SubtitleTextAlignment.LTR -> false
                    SubtitleTextAlignment.CENTER,
                    SubtitleTextAlignment.AUTO_BIDI -> FrameRenderMath.containsRtlCharacters(caption.text)
                }
                val boxAlignment = when (caption.style.position) {
                    SubtitlePosition.TOP -> Alignment.TopCenter
                    SubtitlePosition.CENTER -> Alignment.Center
                    SubtitlePosition.BOTTOM -> Alignment.BottomCenter
                }
                val textAlign = when (caption.style.alignment) {
                    SubtitleTextAlignment.CENTER -> TextAlign.Center
                    SubtitleTextAlignment.RTL -> TextAlign.Start
                    SubtitleTextAlignment.LTR -> TextAlign.Start
                    SubtitleTextAlignment.AUTO_BIDI -> TextAlign.Center
                }
                val layoutDir = if (isRtl) LayoutDirection.Rtl else LayoutDirection.Ltr
                val annotatedCaption = buildAnnotatedString {
                    if (!caption.style.kineticCaptionsEnabled) {
                        append(caption.text)
                    } else {
                        val words = FrameRenderMath.resolveKineticWords(caption.text, caption.windowProgress)
                        if (words.isEmpty()) {
                            append(caption.text)
                        } else {
                            var cursor = 0
                            for (span in words) {
                                if (span.startOffset > cursor) {
                                    append(caption.text.substring(cursor, span.startOffset))
                                }
                                if (span.isHighlighted) {
                                    withStyle(
                                        SpanStyle(
                                            color = Color(caption.style.kineticHighlightColorArgb),
                                            fontWeight = FontWeight.ExtraBold,
                                            fontSize = (caption.style.fontSizeSp * 0.62f).sp,
                                        )
                                    ) {
                                        append(span.word)
                                    }
                                } else {
                                    append(span.word)
                                }
                                cursor = span.endOffset
                            }
                            if (cursor < caption.text.length) {
                                append(caption.text.substring(cursor))
                            }
                        }
                    }
                }
                CompositionLocalProvider(LocalLayoutDirection provides layoutDir) {
                    Surface(
                        modifier = Modifier
                            .align(boxAlignment)
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        shape = RoundedCornerShape(if (caption.style.roundedPill) 10.dp else 2.dp),
                        color = Color(caption.style.backgroundColorArgb),
                    ) {
                        Text(
                            text = annotatedCaption,
                            color = Color(caption.style.textColorArgb),
                            fontWeight = if (caption.style.bold) FontWeight.Bold else FontWeight.Normal,
                            style = MaterialTheme.typography.bodyMedium.copy(
                                fontSize = (caption.style.fontSizeSp * 0.54f).sp,
                                textDirection = if (isRtl) TextDirection.Rtl else TextDirection.Ltr,
                            ),
                            textAlign = textAlign,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        )
                    }
                }
            }
        }

        Spacer(Modifier.height(10.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            FilledTonalIconButton(
                onClick = onTogglePlay,
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .testTag("preview_play_pause_button"),
            ) {
                Icon(
                    imageVector = if (uiState.isPreviewPlaying) Icons.Outlined.Pause else Icons.Outlined.PlayArrow,
                    contentDescription = if (uiState.isPreviewPlaying) "Pause preview" else "Play preview",
                )
            }
            Slider(
                value = uiState.previewTimeMs.toFloat(),
                onValueChange = { onSeekMs(it.roundToInt().toLong()) },
                valueRange = 0f..totalMs.coerceAtLeast(1L).toFloat(),
                modifier = Modifier
                    .weight(1f)
                    .testTag("preview_timeline_slider"),
            )
            MonoChip(
                text = "${formatSeconds(uiState.previewTimeMs)} / ${formatSeconds(totalMs)}",
            )
        }

        if (audioGain != null) {
            Spacer(Modifier.height(4.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = if (isFa) "بهره صدا در لحظه: ${(audioGain * 100).roundToInt()}%" else "Audio envelope gain: ${(audioGain * 100).roundToInt()}%",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                MonoChip(
                    text = "${uiState.audioDraft.mimeType.substringAfter('/')} • ${formatSeconds(uiState.audioDraft.trimStartMs)}-${formatSeconds(uiState.audioDraft.trimEndMs)}",
                )
            }
        }
    }
}

@Composable
fun ExportedMp4PlayerBox(
    mp4UriString: String,
    isFa: Boolean,
) {
    var videoViewRef by remember { mutableStateOf<VideoView?>(null) }
    var isPlaying by remember { mutableStateOf(false) }

    DisposableEffect(mp4UriString) {
        onDispose {
            runCatching { videoViewRef?.stopPlayback() }
        }
    }

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = Color(0xFF14110F),
        border = BorderStroke(1.dp, AfrinaPalette.SageHealthy.copy(alpha = 0.45f)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            AndroidView(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(220.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .testTag("exported_mp4_video_view"),
                factory = { ctx ->
                    VideoView(ctx).apply {
                        val controller = MediaController(ctx)
                        controller.setAnchorView(this)
                        setMediaController(controller)
                        setVideoURI(Uri.parse(mp4UriString))
                        setOnPreparedListener { mp ->
                            mp.isLooping = false
                            start()
                            isPlaying = true
                        }
                        setOnCompletionListener {
                            isPlaying = false
                        }
                        videoViewRef = this
                    }
                },
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Button(
                    onClick = {
                        val vv = videoViewRef ?: return@Button
                        if (vv.isPlaying) {
                            vv.pause()
                            isPlaying = false
                        } else {
                            vv.start()
                            isPlaying = true
                        }
                    },
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("mp4_player_toggle_button"),
                ) {
                    Icon(
                        imageVector = if (isPlaying) Icons.Outlined.Pause else Icons.Outlined.PlayArrow,
                        contentDescription = null,
                    )
                    Spacer(Modifier.widthIn(min = 6.dp))
                    Text(
                        text = if (isPlaying) {
                            if (isFa) "توقف" else "Pause"
                        } else {
                            if (isFa) "پخش MP4" else "Play MP4"
                        }
                    )
                }
                FilledTonalIconButton(
                    onClick = {
                        videoViewRef?.let { vv ->
                            vv.seekTo(0)
                            vv.start()
                            isPlaying = true
                        }
                    },
                    modifier = Modifier.minimumInteractiveComponentSize(),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Replay,
                        contentDescription = if (isFa) "پخش مجدد" else "Replay MP4",
                    )
                }
            }
        }
    }
}

internal fun formatSeconds(ms: Long): String {
    val tenths = (ms.coerceAtLeast(0L) / 100L)
    val secs = tenths / 10L
    val remTenths = tenths % 10L
    return "${secs}.${remTenths}s"
}
