package com.example.afrina.feature.video

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material.icons.outlined.AddPhotoAlternate
import androidx.compose.material.icons.outlined.Audiotrack
import androidx.compose.material.icons.outlined.Cancel
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.MovieCreation
import androidx.compose.material.icons.outlined.PlayCircleOutline
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.Subtitles
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.Verified
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.afrina.core.designsystem.AfrinaPalette
import com.example.afrina.core.designsystem.AfrinaSurfaceCard
import com.example.afrina.core.designsystem.MonoChip
import com.example.afrina.core.designsystem.SectionHeader
import com.example.afrina.core.designsystem.StatusPill
import com.example.afrina.core.i18n.LocalAfrinaStrings
import com.example.afrina.core.i18n.LocalAppLanguage
import com.example.afrina.core.model.AppLanguage
import com.example.afrina.core.video.SubtitlePosition
import com.example.afrina.core.video.SubtitleTextAlignment
import com.example.afrina.core.video.VideoCompositionJob
import com.example.afrina.core.video.VideoExportLimits
import com.example.afrina.core.video.VideoJobStatus
import com.example.afrina.core.video.VideoOrientation
import com.example.afrina.core.video.VideoTransitionType
import kotlin.math.roundToInt

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun VideoStudioScreen(
    uiState: VideoStudioUiState,
    onTitleChange: (String) -> Unit,
    onAddImages: (List<Uri>) -> Unit,
    onMoveSlide: (Int, Int) -> Unit,
    onRemoveSlide: (String) -> Unit,
    onSlideCaptionChange: (String, String) -> Unit,
    onSlideBRollOverlayChange: (String, Uri?) -> Unit = { _, _ -> },
    onOrientationChange: (VideoOrientation) -> Unit,
    onPerImageDurationChange: (Long) -> Unit,
    onTransitionChange: (VideoTransitionType) -> Unit,
    onKenBurnsChange: (Boolean) -> Unit,
    onGlobalCaptionChange: (String) -> Unit,
    onSubtitlePositionChange: (SubtitlePosition) -> Unit,
    onSubtitleAlignmentChange: (SubtitleTextAlignment) -> Unit,
    onSubtitleFontSizeChange: (Float) -> Unit,
    onSubtitleBoldChange: (Boolean) -> Unit,
    onKineticCaptionsChange: (Boolean) -> Unit = {},
    onKineticHighlightColorChange: (Int) -> Unit = {},
    onBeatSyncChange: (Boolean) -> Unit = {},
    onBpmChange: (Int) -> Unit = {},
    onSnapDurationToBeat: () -> Unit = {},
    onToneDialChange: (Float) -> Unit = {},
    onApplyToneScript: (Boolean) -> Unit = {},
    onAutoMatchBRoll: (Boolean) -> Unit = {},
    onAddTimedCue: (String, Long, Long) -> Unit,
    onRemoveTimedCue: (String) -> Unit,
    onAudioSelected: (Uri) -> Unit,
    onClearAudio: () -> Unit,
    onAudioVolumeChange: (Float) -> Unit,
    onAudioTrimChange: (Long, Long) -> Unit,
    onAudioFadesChange: (Long, Long) -> Unit,
    onAudioLoopChange: (Boolean) -> Unit,
    onSeekPreviewMs: (Long) -> Unit,
    onTogglePreviewPlay: () -> Unit,
    onStopPreviewPlay: () -> Unit,
    onExportClick: () -> Unit,
    onCancelJob: (String) -> Unit,
    onDeleteJob: (String) -> Unit,
    onSaveJobToUri: (VideoCompositionJob, Uri) -> Unit,
    onDismissFeedback: () -> Unit,
) {
    val strings = LocalAfrinaStrings.current
    val isFa = LocalAppLanguage.current == AppLanguage.PERSIAN
    val context = LocalContext.current

    var jobPendingSave by remember { mutableStateOf<VideoCompositionJob?>(null) }
    var slideIdPendingBRoll by remember { mutableStateOf<String?>(null) }
    var playingJobId by remember { mutableStateOf<String?>(null) }
    var cueTextDraft by remember { mutableStateOf("") }
    var cueStartMsDraft by remember { mutableStateOf(0L) }
    var cueEndMsDraft by remember { mutableStateOf(2_500L) }

    val imagePickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickMultipleVisualMedia(VideoExportLimits.MAX_IMAGES)
    ) { uris ->
        if (uris.isNotEmpty()) onAddImages(uris)
    }

    val bRollPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        val targetSlideId = slideIdPendingBRoll
        slideIdPendingBRoll = null
        if (targetSlideId != null && uri != null) {
            onSlideBRollOverlayChange(targetSlideId, uri)
        }
    }

    val audioPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) onAudioSelected(uri)
    }

    val saveDocumentLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("video/mp4")
    ) { destUri ->
        val job = jobPendingSave
        jobPendingSave = null
        if (destUri != null && job != null) {
            onSaveJobToUri(job, destUri)
        }
    }

    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        LazyColumn(
            modifier = Modifier
                .widthIn(max = 820.dp)
                .fillMaxSize()
                .testTag("video_studio_list"),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            // Honest capability header
            item {
                AfrinaSurfaceCard(highlightColor = AfrinaPalette.SageHealthy) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        StatusPill(label = strings.videoLocalBadge, color = AfrinaPalette.SageHealthy)
                        MonoChip(text = "H.264 + AAC • 720p MP4")
                    }
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = strings.videoStudioTitle,
                        style = MaterialTheme.typography.titleMedium,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = strings.videoStudioSubtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            if (uiState.feedbackMessage != null) {
                item {
                    AfrinaSurfaceCard(highlightColor = AfrinaPalette.OchreWarning) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = uiState.feedbackMessage,
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.weight(1f),
                            )
                            TextButton(
                                onClick = onDismissFeedback,
                                modifier = Modifier.minimumInteractiveComponentSize(),
                            ) {
                                Text(strings.cancelAction)
                            }
                        }
                    }
                }
            }

            // Media Selection (Photo Picker + Audio Document Picker)
            item {
                AfrinaSurfaceCard {
                    SectionHeader(
                        title = strings.videoPickImagesAction,
                        icon = Icons.Outlined.AddPhotoAlternate,
                    )
                    Spacer(Modifier.height(10.dp))
                    OutlinedTextField(
                        value = uiState.projectTitle,
                        onValueChange = onTitleChange,
                        label = { Text(if (isFa) "عنوان ویدیو" else "Export Title") },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("video_title_input"),
                    )
                    Spacer(Modifier.height(10.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Button(
                            onClick = {
                                imagePickerLauncher.launch(
                                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                                )
                            },
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("pick_images_button"),
                        ) {
                            Icon(Icons.Outlined.AddPhotoAlternate, contentDescription = null)
                            Spacer(Modifier.width(6.dp))
                            Text("${strings.videoPickImagesAction} (${uiState.slides.size}/${VideoExportLimits.MAX_IMAGES})")
                        }
                        OutlinedButton(
                            onClick = { audioPickerLauncher.launch(arrayOf("audio/*")) },
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("pick_audio_button"),
                        ) {
                            Icon(Icons.Outlined.Audiotrack, contentDescription = null)
                            Spacer(Modifier.width(6.dp))
                            Text(strings.videoPickAudioAction)
                        }
                    }

                    if (uiState.slides.isNotEmpty()) {
                        Spacer(Modifier.height(12.dp))
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            uiState.slides.forEachIndexed { index, slide ->
                                SlideDraftRow(
                                    index = index,
                                    total = uiState.slides.size,
                                    slide = slide,
                                    isFa = isFa,
                                    onMoveLeft = { onMoveSlide(index, -1) },
                                    onMoveRight = { onMoveSlide(index, +1) },
                                    onRemove = { onRemoveSlide(slide.id) },
                                    onCaptionChange = { onSlideCaptionChange(slide.id, it) },
                                    onPickBRoll = {
                                        slideIdPendingBRoll = slide.id
                                        bRollPickerLauncher.launch(
                                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                                        )
                                    },
                                    onClearBRoll = { onSlideBRollOverlayChange(slide.id, null) },
                                )
                            }
                        }
                    }
                }
            }

            // Pre-export visual & caption preview
            item {
                CompositionPreviewCard(
                    uiState = uiState,
                    isFa = isFa,
                    onSeekMs = onSeekPreviewMs,
                    onTogglePlay = onTogglePreviewPlay,
                    onStopPlay = onStopPreviewPlay,
                )
            }

            // Smart Creative Studio Enhancements (Kinetic Captions, Beat Sync, Tone Dial, B-Roll)
            item {
                SmartCreativeStudioCard(
                    uiState = uiState,
                    isFa = isFa,
                    onKineticCaptionsChange = onKineticCaptionsChange,
                    onKineticHighlightColorChange = onKineticHighlightColorChange,
                    onBeatSyncChange = onBeatSyncChange,
                    onBpmChange = onBpmChange,
                    onSnapDurationToBeat = onSnapDurationToBeat,
                    onToneDialChange = onToneDialChange,
                    onApplyToneScript = { onApplyToneScript(isFa) },
                    onAutoMatchBRoll = { onAutoMatchBRoll(isFa) },
                )
            }

            // Composition Settings (Orientation, Duration, Transitions, Ken Burns)
            item {
                AfrinaSurfaceCard {
                    SectionHeader(
                        title = if (isFa) "تنظیمات تصویر و گذار" else "Video & Motion Controls",
                        icon = Icons.Outlined.Tune,
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(strings.videoOrientationLabel, style = MaterialTheme.typography.labelMedium)
                    Spacer(Modifier.height(6.dp))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(
                            selected = uiState.orientation == VideoOrientation.PORTRAIT_720P,
                            onClick = { onOrientationChange(VideoOrientation.PORTRAIT_720P) },
                            label = { Text(strings.videoPortraitLabel) },
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("orientation_portrait_chip"),
                        )
                        FilterChip(
                            selected = uiState.orientation == VideoOrientation.LANDSCAPE_720P,
                            onClick = { onOrientationChange(VideoOrientation.LANDSCAPE_720P) },
                            label = { Text(strings.videoLandscapeLabel) },
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("orientation_landscape_chip"),
                        )
                    }

                    Spacer(Modifier.height(10.dp))
                    Text(
                        text = "${strings.videoDurationPerImageLabel}: ${formatSeconds(uiState.perImageDurationMs)} (${if (isFa) "کل" else "Total"}: ${formatSeconds(uiState.totalDurationMs)})",
                        style = MaterialTheme.typography.labelMedium,
                    )
                    Slider(
                        value = uiState.perImageDurationMs.toFloat(),
                        onValueChange = { onPerImageDurationChange(it.roundToInt().toLong()) },
                        valueRange = VideoExportLimits.MIN_IMAGE_DURATION_MS.toFloat()..VideoExportLimits.MAX_IMAGE_DURATION_MS.toFloat(),
                        modifier = Modifier.testTag("slide_duration_slider"),
                    )

                    Spacer(Modifier.height(6.dp))
                    Text(strings.videoTransitionLabel, style = MaterialTheme.typography.labelMedium)
                    Spacer(Modifier.height(6.dp))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        VideoTransitionType.entries.forEach { tType ->
                            FilterChip(
                                selected = uiState.transitionType == tType,
                                onClick = { onTransitionChange(tType) },
                                label = { Text(tType.name.replace('_', ' ')) },
                                modifier = Modifier.minimumInteractiveComponentSize(),
                            )
                        }
                    }

                    Spacer(Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(strings.videoKenBurnsLabel, style = MaterialTheme.typography.bodyMedium)
                        Switch(
                            checked = uiState.kenBurnsEnabled,
                            onCheckedChange = onKenBurnsChange,
                            modifier = Modifier.testTag("ken_burns_switch"),
                        )
                    }
                }
            }

            // Subtitles & Captions (Persian RTL & English LTR)
            item {
                AfrinaSurfaceCard {
                    SectionHeader(
                        title = if (isFa) "زیرنویس دوزبانه (RTL / LTR)" else "Bilingual Subtitles & Captions",
                        icon = Icons.Outlined.Subtitles,
                    )
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = uiState.globalCaption,
                        onValueChange = onGlobalCaptionChange,
                        label = { Text(strings.videoGlobalCaptionHint) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("global_caption_input"),
                    )
                    Spacer(Modifier.height(10.dp))
                    Text(strings.videoSubtitlePositionLabel, style = MaterialTheme.typography.labelMedium)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        SubtitlePosition.entries.forEach { pos ->
                            FilterChip(
                                selected = uiState.subtitleStyle.position == pos,
                                onClick = { onSubtitlePositionChange(pos) },
                                label = { Text(pos.name) },
                                modifier = Modifier.minimumInteractiveComponentSize(),
                            )
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                    Text(strings.videoSubtitleAlignmentLabel, style = MaterialTheme.typography.labelMedium)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        SubtitleTextAlignment.entries.forEach { align ->
                            FilterChip(
                                selected = uiState.subtitleStyle.alignment == align,
                                onClick = { onSubtitleAlignmentChange(align) },
                                label = { Text(align.name) },
                                modifier = Modifier.minimumInteractiveComponentSize(),
                            )
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "${strings.videoSubtitleSizeLabel}: ${uiState.subtitleStyle.fontSizeSp.roundToInt()}sp",
                            style = MaterialTheme.typography.labelMedium,
                        )
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(if (isFa) "ضخیم" else "Bold", style = MaterialTheme.typography.labelMedium)
                            Spacer(Modifier.width(6.dp))
                            Switch(
                                checked = uiState.subtitleStyle.bold,
                                onCheckedChange = onSubtitleBoldChange,
                            )
                        }
                    }
                    Slider(
                        value = uiState.subtitleStyle.fontSizeSp,
                        onValueChange = onSubtitleFontSizeChange,
                        valueRange = 16f..40f,
                    )

                    Spacer(Modifier.height(8.dp))
                    val maxTotalMs = uiState.totalDurationMs.coerceAtLeast(3_000L)
                    OutlinedTextField(
                        value = cueTextDraft,
                        onValueChange = { cueTextDraft = it },
                        label = { Text(if (isFa) "متن زیرنویس زمان‌بندی‌شده" else "Timed subtitle text") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = "${formatSeconds(cueStartMsDraft)} → ${formatSeconds(cueEndMsDraft.coerceAtLeast(cueStartMsDraft + 250L))}",
                        style = MaterialTheme.typography.labelSmall,
                    )
                    Slider(
                        value = cueStartMsDraft.toFloat(),
                        onValueChange = {
                            val s = it.roundToInt().toLong()
                            cueStartMsDraft = s
                            if (cueEndMsDraft <= s + 250L) {
                                cueEndMsDraft = (s + 1_000L).coerceAtMost(maxTotalMs)
                            }
                        },
                        valueRange = 0f..(maxTotalMs - 300L).coerceAtLeast(500L).toFloat(),
                    )
                    Slider(
                        value = cueEndMsDraft.coerceIn(cueStartMsDraft + 250L, maxTotalMs).toFloat(),
                        onValueChange = { cueEndMsDraft = it.roundToInt().toLong() },
                        valueRange = (cueStartMsDraft + 250L).coerceAtMost(maxTotalMs).toFloat()..maxTotalMs.toFloat(),
                    )
                    OutlinedButton(
                        onClick = {
                            onAddTimedCue(cueTextDraft, cueStartMsDraft, cueEndMsDraft)
                            cueTextDraft = ""
                        },
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("add_timed_cue_button"),
                    ) {
                        Text(strings.videoAddTimedCueAction)
                    }
                    if (uiState.subtitleCues.isNotEmpty()) {
                        Spacer(Modifier.height(8.dp))
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            uiState.subtitleCues.forEach { cue ->
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        text = "[${formatSeconds(cue.startTimeMs)}-${formatSeconds(cue.endTimeMs)}] ${cue.text}",
                                        style = MaterialTheme.typography.bodySmall,
                                        modifier = Modifier.weight(1f),
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    IconButton(
                                        onClick = { onRemoveTimedCue(cue.id) },
                                        modifier = Modifier.minimumInteractiveComponentSize(),
                                    ) {
                                        Icon(Icons.Outlined.DeleteOutline, contentDescription = "Remove cue")
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Audio Track Mixing, Trim & Fades
            if (uiState.audioDraft != null) {
                val audio = uiState.audioDraft
                item {
                    AfrinaSurfaceCard(highlightColor = AfrinaPalette.TerracottaCopper) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(audio.displayName, style = MaterialTheme.typography.titleSmall)
                                Text(
                                    text = "${audio.mimeType} • ${audio.sampleRateHz}Hz • ${formatSeconds(audio.sourceDurationMs)}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            TextButton(
                                onClick = onClearAudio,
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .testTag("remove_audio_button"),
                            ) {
                                Text(strings.videoRemoveAudioAction)
                            }
                        }

                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = "${strings.videoAudioVolumeLabel}: ${(audio.volume * 100).roundToInt()}%",
                            style = MaterialTheme.typography.labelMedium,
                        )
                        Slider(
                            value = audio.volume,
                            onValueChange = onAudioVolumeChange,
                            valueRange = 0f..VideoExportLimits.MAX_VOLUME,
                            modifier = Modifier.testTag("audio_volume_slider"),
                        )

                        Text(
                            text = "${strings.videoAudioTrimLabel}: ${formatSeconds(audio.trimStartMs)} → ${formatSeconds(audio.trimEndMs)}",
                            style = MaterialTheme.typography.labelMedium,
                        )
                        val maxAudioMs = audio.sourceDurationMs.coerceAtLeast(1_000L)
                        Slider(
                            value = audio.trimStartMs.toFloat(),
                            onValueChange = { onAudioTrimChange(it.roundToInt().toLong(), audio.trimEndMs) },
                            valueRange = 0f..(maxAudioMs - 250L).coerceAtLeast(250L).toFloat(),
                        )
                        Slider(
                            value = audio.trimEndMs.toFloat(),
                            onValueChange = { onAudioTrimChange(audio.trimStartMs, it.roundToInt().toLong()) },
                            valueRange = (audio.trimStartMs + 250L).coerceAtMost(maxAudioMs).toFloat()..maxAudioMs.toFloat(),
                        )

                        Text(
                            text = "${strings.videoAudioFadeInLabel}: ${audio.fadeInMs}ms  •  ${strings.videoAudioFadeOutLabel}: ${audio.fadeOutMs}ms",
                            style = MaterialTheme.typography.labelMedium,
                        )
                        Slider(
                            value = audio.fadeInMs.toFloat(),
                            onValueChange = { onAudioFadesChange(it.roundToInt().toLong(), audio.fadeOutMs) },
                            valueRange = 0f..VideoExportLimits.MAX_FADE_DURATION_MS.toFloat(),
                        )
                        Slider(
                            value = audio.fadeOutMs.toFloat(),
                            onValueChange = { onAudioFadesChange(audio.fadeInMs, it.roundToInt().toLong()) },
                            valueRange = 0f..VideoExportLimits.MAX_FADE_DURATION_MS.toFloat(),
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(strings.videoAudioLoopLabel, style = MaterialTheme.typography.bodyMedium)
                            Switch(
                                checked = audio.loopToMatchVideo,
                                onCheckedChange = onAudioLoopChange,
                                modifier = Modifier.testTag("audio_loop_switch"),
                            )
                        }
                    }
                }
            }

            // Primary Export Trigger
            item {
                Button(
                    onClick = onExportClick,
                    enabled = uiState.slides.isNotEmpty() && !uiState.isSubmitting,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp)
                        .testTag("export_mp4_button"),
                ) {
                    Icon(Icons.Outlined.MovieCreation, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text(strings.videoExportAction)
                }
            }

            // Active & Completed Jobs
            item {
                SectionHeader(
                    title = strings.videoJobsTitle,
                    icon = Icons.Outlined.Verified,
                )
            }

            if (uiState.jobs.isEmpty()) {
                item {
                    AfrinaSurfaceCard {
                        Text(
                            text = if (isFa) "هنوز خروجی MP4 ساخته نشده است." else "No MP4 exports yet.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            } else {
                items(uiState.jobs, key = { it.jobId }) { job ->
                    VideoJobCard(
                        job = job,
                        isFa = isFa,
                        isPlayingInline = playingJobId == job.jobId,
                        onToggleInlinePlay = {
                            playingJobId = if (playingJobId == job.jobId) null else job.jobId
                        },
                        onCancel = { onCancelJob(job.jobId) },
                        onDelete = {
                            if (playingJobId == job.jobId) playingJobId = null
                            onDeleteJob(job.jobId)
                        },
                        onSave = {
                            jobPendingSave = job
                            saveDocumentLauncher.launch("${job.jobId}.mp4")
                        },
                        onShare = {
                            val uriStr = job.outputMetadata?.outputUriString ?: return@VideoJobCard
                            val sendIntent = Intent(Intent.ACTION_SEND).apply {
                                type = "video/mp4"
                                putExtra(Intent.EXTRA_STREAM, Uri.parse(uriStr))
                                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            }
                            context.startActivity(Intent.createChooser(sendIntent, job.title))
                        },
                    )
                }
            }

            item { Spacer(Modifier.height(24.dp)) }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SlideDraftRow(
    index: Int,
    total: Int,
    slide: SelectedSlideDraft,
    isFa: Boolean,
    onMoveLeft: () -> Unit,
    onMoveRight: () -> Unit,
    onRemove: () -> Unit,
    onCaptionChange: (String) -> Unit,
    onPickBRoll: () -> Unit,
    onClearBRoll: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.5f)),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (slide.previewThumbnail != null) {
                    Image(
                        bitmap = slide.previewThumbnail,
                        contentDescription = "Slide ${index + 1}",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .size(58.dp)
                            .clip(RoundedCornerShape(8.dp)),
                    )
                } else {
                    Box(
                        modifier = Modifier
                            .size(58.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(MaterialTheme.colorScheme.surface),
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "#${index + 1} • ${slide.width}×${slide.height}",
                        style = MaterialTheme.typography.titleSmall,
                    )
                    MonoChip(text = slide.mimeType)
                }
                IconButton(
                    onClick = onMoveLeft,
                    enabled = index > 0,
                    modifier = Modifier.minimumInteractiveComponentSize(),
                ) {
                    Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Move earlier")
                }
                IconButton(
                    onClick = onMoveRight,
                    enabled = index < total - 1,
                    modifier = Modifier.minimumInteractiveComponentSize(),
                ) {
                    Icon(Icons.AutoMirrored.Outlined.ArrowForward, contentDescription = "Move later")
                }
                IconButton(
                    onClick = onRemove,
                    modifier = Modifier.minimumInteractiveComponentSize(),
                ) {
                    Icon(Icons.Outlined.DeleteOutline, contentDescription = "Remove slide")
                }
            }
            OutlinedTextField(
                value = slide.caption,
                onValueChange = onCaptionChange,
                singleLine = true,
                label = { Text(if (isFa) "کپشن اسلاید ${index + 1}" else "Slide ${index + 1} caption") },
                modifier = Modifier.fillMaxWidth(),
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (slide.overlayTag != null) {
                    MonoChip(text = slide.overlayTag)
                }
                OutlinedButton(
                    onClick = onPickBRoll,
                    modifier = Modifier.minimumInteractiveComponentSize(),
                ) {
                    Text(
                        text = if (slide.overlayPipUriString != null) {
                            if (isFa) "تغییر B-Roll" else "Change B-Roll PiP"
                        } else {
                            if (isFa) "افزودن B-Roll روی تصویر" else "Attach B-Roll PiP"
                        }
                    )
                }
                if (slide.overlayPipUriString != null) {
                    TextButton(
                        onClick = onClearBRoll,
                        modifier = Modifier.minimumInteractiveComponentSize(),
                    ) {
                        Text(if (isFa) "حذف B-Roll" else "Clear PiP")
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun VideoJobCard(
    job: VideoCompositionJob,
    isFa: Boolean,
    isPlayingInline: Boolean,
    onToggleInlinePlay: () -> Unit,
    onCancel: () -> Unit,
    onDelete: () -> Unit,
    onSave: () -> Unit,
    onShare: () -> Unit,
) {
    val strings = LocalAfrinaStrings.current
    val statusColor = when (job.status) {
        VideoJobStatus.COMPLETED -> AfrinaPalette.SageHealthy
        VideoJobStatus.RUNNING -> AfrinaPalette.TerracottaCopper
        VideoJobStatus.QUEUED -> AfrinaPalette.OchreWarning
        VideoJobStatus.FAILED -> AfrinaPalette.RustAlert
        VideoJobStatus.CANCELLED -> AfrinaPalette.WarmTaupe
    }

    AfrinaSurfaceCard(highlightColor = statusColor) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(job.title, style = MaterialTheme.typography.titleSmall)
                Text(
                    text = if (isFa) job.stageLabelFa else job.stageLabelEn,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            StatusPill(label = job.status.name, color = statusColor, mono = true)
        }

        Spacer(Modifier.height(6.dp))
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            MonoChip(text = job.executionMode.name)
            MonoChip(text = "${job.imageCount} slides • ${job.orientation.width}×${job.orientation.height}")
            MonoChip(text = job.audioStatus.name)
        }

        if (!job.status.isTerminal) {
            Spacer(Modifier.height(8.dp))
            LinearProgressIndicator(
                progress = { job.progress.coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(6.dp))
            OutlinedButton(
                onClick = onCancel,
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .testTag("cancel_job_${job.jobId}"),
            ) {
                Icon(Icons.Outlined.Cancel, contentDescription = null)
                Spacer(Modifier.width(6.dp))
                Text(strings.videoCancelExportAction)
            }
        }

        if (job.errorMessage != null) {
            Spacer(Modifier.height(8.dp))
            Text(
                text = job.errorMessage,
                style = MaterialTheme.typography.bodySmall,
                color = AfrinaPalette.RustAlert,
            )
        }

        val meta = job.outputMetadata
        if (job.status == VideoJobStatus.COMPLETED && meta != null) {
            Spacer(Modifier.height(8.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                StatusPill(label = strings.videoVerifiedOutputBadge, color = AfrinaPalette.SageHealthy, mono = true)
                MonoChip(text = "${meta.width}×${meta.height} • ${formatSeconds(meta.durationMs)}")
                MonoChip(text = "${(meta.fileSizeBytes / 1024L).coerceAtLeast(1L)} KB")
                MonoChip(text = meta.videoMimeType)
                if (meta.audioMimeType != null) {
                    MonoChip(text = meta.audioMimeType)
                }
            }
            Spacer(Modifier.height(10.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Button(
                    onClick = onToggleInlinePlay,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("play_job_${job.jobId}"),
                ) {
                    Icon(Icons.Outlined.PlayCircleOutline, contentDescription = null)
                    Spacer(Modifier.width(6.dp))
                    Text(if (isPlayingInline) (if (isFa) "بستن پخش" else "Hide Player") else (if (isFa) "پخش ویدیو" else "Play MP4"))
                }
                OutlinedButton(
                    onClick = onSave,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("save_job_${job.jobId}"),
                ) {
                    Icon(Icons.Outlined.Download, contentDescription = null)
                    Spacer(Modifier.width(6.dp))
                    Text(strings.videoSaveMp4Action)
                }
                OutlinedButton(
                    onClick = onShare,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("share_job_${job.jobId}"),
                ) {
                    Icon(Icons.Outlined.Share, contentDescription = null)
                    Spacer(Modifier.width(6.dp))
                    Text(strings.videoShareMp4Action)
                }
            }
            if (isPlayingInline) {
                Spacer(Modifier.height(10.dp))
                ExportedMp4PlayerBox(mp4UriString = meta.outputUriString, isFa = isFa)
            }
        }

        if (job.status.isTerminal) {
            Spacer(Modifier.height(6.dp))
            TextButton(
                onClick = onDelete,
                modifier = Modifier.minimumInteractiveComponentSize(),
            ) {
                Icon(Icons.Outlined.DeleteOutline, contentDescription = null)
                Spacer(Modifier.width(4.dp))
                Text(if (isFa) "حذف از تاریخچه" else "Remove")
            }
        }
    }
}
