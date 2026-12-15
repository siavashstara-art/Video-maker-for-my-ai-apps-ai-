package com.example.afrina.feature.video

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.outlined.RecordVoiceOver
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.afrina.core.designsystem.AfrinaPalette
import com.example.afrina.core.designsystem.AfrinaSurfaceCard
import com.example.afrina.core.designsystem.MonoChip
import com.example.afrina.core.designsystem.SectionHeader
import com.example.afrina.core.video.ScriptToneBand
import com.example.afrina.core.video.ToneScriptGenerator
import kotlin.math.roundToInt

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SmartCreativeStudioCard(
    uiState: VideoStudioUiState,
    isFa: Boolean,
    onKineticCaptionsChange: (Boolean) -> Unit,
    onKineticHighlightColorChange: (Int) -> Unit,
    onBeatSyncChange: (Boolean) -> Unit,
    onBpmChange: (Int) -> Unit,
    onSnapDurationToBeat: () -> Unit,
    onToneDialChange: (Float) -> Unit,
    onApplyToneScript: () -> Unit,
    onAutoMatchBRoll: () -> Unit,
) {
    val toneBand = ToneScriptGenerator.bandFor(uiState.toneDial)
    val toneLabel = when (toneBand) {
        ScriptToneBand.SCIENTIFIC_FORMAL -> if (isFa) "علمی و رسمی" else "Scientific & Formal"
        ScriptToneBand.BALANCED_STORY -> if (isFa) "داستانی و صمیمی" else "Warm Storytelling"
        ScriptToneBand.VIRAL_ENERGETIC -> if (isFa) "هیجانی و تبلیغاتی" else "Viral & Energetic"
    }

    AfrinaSurfaceCard(highlightColor = AfrinaPalette.ChampagneGold) {
        SectionHeader(
            title = if (isFa) "افزودنی‌های خلاقانه موتور ویدیو" else "Smart Creative Video Enhancements",
            icon = Icons.Outlined.AutoAwesome,
        )
        Spacer(Modifier.height(10.dp))

        // 1. Kinetic Word-by-Word Captions
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = if (isFa) "زیرنویس داینامیک کلمه‌به‌کلمه (Kinetic)" else "Kinetic Word-by-Word Captions",
                    style = MaterialTheme.typography.titleSmall,
                )
                Text(
                    text = if (isFa) "هایلایت زنده کلمه فعال در پیش‌نمایش و MP4 نهایی" else "Highlights active spoken word in preview & MP4 export",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Switch(
                checked = uiState.subtitleStyle.kineticCaptionsEnabled,
                onCheckedChange = onKineticCaptionsChange,
                modifier = Modifier.testTag("kinetic_captions_switch"),
            )
        }

        if (uiState.subtitleStyle.kineticCaptionsEnabled) {
            Spacer(Modifier.height(6.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val presets = listOf(
                    (if (isFa) "طلایی شامپاینی" else "Champagne Gold") to 0xFFD6B58A.toInt(),
                    (if (isFa) "مسی گرم" else "Terracotta Copper") to 0xFFE58F6B.toInt(),
                    (if (isFa) "سبز مریم‌گلی" else "Sage Glow") to 0xFFB7C9A2.toInt(),
                )
                presets.forEach { (label, argb) ->
                    FilterChip(
                        selected = uiState.subtitleStyle.kineticHighlightColorArgb == argb,
                        onClick = { onKineticHighlightColorChange(argb) },
                        label = { Text(label) },
                        modifier = Modifier.minimumInteractiveComponentSize(),
                    )
                }
            }
        }

        Spacer(Modifier.height(10.dp))
        HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.35f))
        Spacer(Modifier.height(10.dp))

        // 2. Audio Beat Sync & BPM Snap
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.GraphicEq,
                        contentDescription = null,
                        tint = AfrinaPalette.TerracottaCopper,
                    )
                    Text(
                        text = if (isFa) "همگام‌سازی ضرب‌آهنگ موسیقی (Beat Sync)" else "Audio Beat Sync & Pulse",
                        style = MaterialTheme.typography.titleSmall,
                    )
                }
                Text(
                    text = if (isFa) "تطبیق مدت اسلایدها و پالس زوم با ضرب موزیک" else "Snaps slide cuts & subtle zoom pulse to musical BPM",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Switch(
                checked = uiState.beatSyncEnabled,
                onCheckedChange = onBeatSyncChange,
                modifier = Modifier.testTag("beat_sync_switch"),
            )
        }

        Spacer(Modifier.height(6.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = if (isFa) "ضرب‌آهنگ (BPM)" else "Tempo (BPM)",
                style = MaterialTheme.typography.labelMedium,
            )
            MonoChip(text = "${uiState.bpm} BPM")
        }
        Slider(
            value = uiState.bpm.toFloat(),
            onValueChange = { onBpmChange(it.roundToInt()) },
            valueRange = 60f..180f,
            modifier = Modifier.testTag("bpm_slider"),
        )
        OutlinedButton(
            onClick = onSnapDurationToBeat,
            enabled = uiState.slides.isNotEmpty(),
            modifier = Modifier
                .minimumInteractiveComponentSize()
                .testTag("snap_to_beat_button"),
        ) {
            Icon(Icons.Outlined.GraphicEq, contentDescription = null)
            Spacer(Modifier.width(6.dp))
            Text(if (isFa) "تنظیم خودکار مدت اسلاید روی ضرب" else "Snap Slide Duration to Beat")
        }

        Spacer(Modifier.height(10.dp))
        HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.35f))
        Spacer(Modifier.height(10.dp))

        // 3. Script Tone Dial Slider
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(
                    imageVector = Icons.Outlined.RecordVoiceOver,
                    contentDescription = null,
                    tint = AfrinaPalette.ChampagneGold,
                )
                Text(
                    text = if (isFa) "اسلایدر لحن سناریو (Tone Dial)" else "Script Tone Dial",
                    style = MaterialTheme.typography.titleSmall,
                )
            }
            MonoChip(text = toneLabel)
        }
        Slider(
            value = uiState.toneDial,
            onValueChange = onToneDialChange,
            valueRange = 0f..1f,
            modifier = Modifier.testTag("tone_dial_slider"),
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedButton(
                onClick = onApplyToneScript,
                enabled = uiState.slides.isNotEmpty(),
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .testTag("apply_tone_script_button"),
            ) {
                Icon(Icons.Outlined.AutoAwesome, contentDescription = null)
                Spacer(Modifier.width(6.dp))
                Text(if (isFa) "تولید زیرنویس و سناریوی لحن" else "Draft Tone Captions & Cues")
            }
            OutlinedButton(
                onClick = onAutoMatchBRoll,
                enabled = uiState.slides.isNotEmpty(),
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .testTag("auto_match_broll_button"),
            ) {
                Icon(Icons.Outlined.Layers, contentDescription = null)
                Spacer(Modifier.width(6.dp))
                Text(if (isFa) "اتصال خودکار B-Roll" else "Auto-Match Smart B-Roll")
            }
        }
    }
}
