package com.example.afrina.feature.dashboard

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.HelpOutline
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.LockOpen
import androidx.compose.material.icons.outlined.MicOff
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Security
import androidx.compose.material.icons.outlined.VerifiedUser
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.example.afrina.core.assistant.GuidedMissionRecord
import com.example.afrina.core.data.local.EngineeringCandidateEntity
import com.example.afrina.core.designsystem.AfrinaPalette
import com.example.afrina.core.designsystem.AfrinaSurfaceCard
import com.example.afrina.core.designsystem.MonoChip
import com.example.afrina.core.designsystem.StatusPill
import com.example.afrina.core.gateway.CapabilityVerificationStatus
import com.example.afrina.core.gateway.ExternalServiceDiagnostic
import com.example.afrina.core.gateway.GatewayApprovalRecord
import com.example.afrina.core.gateway.GuidedMissionStatus
import com.example.afrina.core.model.ApprovalRequest
import com.example.afrina.core.strategy.EngineeringCandidateStatus

@Composable
fun FounderWelcomeAndAuthCard(
    uiState: DashboardUiState,
    onConfigurePasscode: (String) -> Unit,
    onUnlockFounder: (String) -> Unit,
    onRevokeSession: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var showAuthPanel by remember { mutableStateOf(false) }
    var passcodeInput by remember { mutableStateOf("") }
    val gw = uiState.gatewaySnapshot
    val greeting = uiState.assistantState.greetingFa.ifBlank {
        "سلام بنیان‌گذار عزیز؛ آفرینا آماده است. دستور صوتی یا متنی خود را بدهید."
    }

    AfrinaSurfaceCard(
        modifier = modifier
            .widthIn(max = 760.dp)
            .testTag("founder_welcome_card"),
        highlightColor = if (gw.isFounderVerified) AfrinaPalette.SageHealthy else AfrinaPalette.TerracottaCopper,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.weight(1f),
            ) {
                Icon(
                    imageVector = if (gw.isFounderVerified) Icons.Outlined.VerifiedUser else Icons.Outlined.Lock,
                    contentDescription = "Founder Security Status",
                    tint = if (gw.isFounderVerified) AfrinaPalette.SageHealthy else AfrinaPalette.OchreWarning,
                )
                Text(
                    text = if (gw.isFounderVerified) {
                        "هسته آفرینا • نشست بنیان‌گذار تأییدشده"
                    } else {
                        "خوش آمدید بنیان‌گذار • حالت خواندن محدود"
                    },
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
            TextButton(
                onClick = { showAuthPanel = !showAuthPanel },
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .testTag("founder_auth_chip"),
            ) {
                Icon(
                    imageVector = if (gw.isFounderVerified) Icons.Outlined.LockOpen else Icons.Outlined.Security,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(4.dp))
                Text(
                    text = when {
                        gw.isFounderVerified -> "مدیریت قفل"
                        gw.founderPasscodeConfigured -> "تأیید هویت"
                        else -> "تنظیم رمز"
                    }
                )
            }
        }

        Spacer(Modifier.height(6.dp))
        Text(
            text = greeting,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.testTag("founder_greeting_text"),
        )

        uiState.lastAuthFeedbackFa?.let { msg ->
            Spacer(Modifier.height(6.dp))
            Text(
                text = msg,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primary,
            )
        }

        AnimatedVisibility(visible = showAuthPanel) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = passcodeInput,
                    onValueChange = { passcodeInput = it },
                    label = {
                        Text(
                            if (gw.founderPasscodeConfigured) {
                                "رمز امنیتی بنیان‌گذار برای امضای توکن نشست"
                            } else {
                                "تعیین رمز جدید بنیان‌گذار (حداقل ۶ کاراکتر)"
                            }
                        )
                    },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("founder_passcode_input"),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = {
                            if (gw.founderPasscodeConfigured) {
                                onUnlockFounder(passcodeInput)
                            } else {
                                onConfigurePasscode(passcodeInput)
                            }
                            passcodeInput = ""
                        },
                        enabled = passcodeInput.trim().length >= 6,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("founder_unlock_button"),
                    ) {
                        Text(if (gw.founderPasscodeConfigured) "تأیید و باز کردن نشست" else "ثبت رمز و تأیید")
                    }
                    if (gw.isFounderVerified) {
                        OutlinedButton(
                            onClick = onRevokeSession,
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("founder_lock_button"),
                        ) {
                            Text("ابطال و قفل نشست")
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun VoiceFirstAssistantCard(
    uiState: DashboardUiState,
    onMicPermissionResult: (Boolean) -> Unit,
    onStartVoiceListening: () -> Unit,
    onStopAndSubmitVoice: (String?) -> Unit,
    onInterruptSpeech: () -> Unit,
    onSubmitTextCommand: (String, Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    var commandInput by remember { mutableStateOf("") }
    var speakReplies by remember { mutableStateOf(true) }

    LaunchedEffect(uiState.livePartialTranscript) {
        if (uiState.isVoiceListening && uiState.livePartialTranscript.isNotBlank()) {
            commandInput = uiState.livePartialTranscript
        }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        onMicPermissionResult(granted)
        if (granted) {
            onStartVoiceListening()
        }
    }

    val latestTurn = uiState.assistantState.conversationTurns.firstOrNull()

    AfrinaSurfaceCard(
        modifier = modifier
            .widthIn(max = 760.dp)
            .testTag("voice_first_card"),
        highlightColor = if (uiState.isVoiceListening) AfrinaPalette.TerracottaCopper else AfrinaPalette.MutedSage,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "دستیار اجرایی صوتی-محور آفرینا",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            StatusPill(
                label = when {
                    uiState.isVoiceListening -> "در حال شنیدن..."
                    uiState.isTtsPlaying -> "در حال صحبت..."
                    uiState.assistantState.isProcessing -> "در حال پردازش..."
                    else -> "آماده گفتگو"
                },
                color = when {
                    uiState.isVoiceListening || uiState.isTtsPlaying -> AfrinaPalette.TerracottaCopper
                    uiState.assistantState.isProcessing -> AfrinaPalette.OchreWarning
                    else -> AfrinaPalette.SageHealthy
                },
            )
        }

        Spacer(Modifier.height(6.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Button(
                onClick = {
                    val hasSystemPermission = ContextCompat.checkSelfPermission(
                        context,
                        Manifest.permission.RECORD_AUDIO,
                    ) == PackageManager.PERMISSION_GRANTED
                    val hasPermission = hasSystemPermission || uiState.microphonePermissionGranted
                    if (!hasPermission) {
                        permissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                    } else if (uiState.isVoiceListening) {
                        val toSend = commandInput.trim().ifBlank { null }
                        onStopAndSubmitVoice(toSend)
                        commandInput = ""
                    } else {
                        onMicPermissionResult(true)
                        onStartVoiceListening()
                    }
                },
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 48.dp)
                    .testTag("voice_mic_button"),
                colors = ButtonDefaults.buttonColors(
                    containerColor = if (uiState.isVoiceListening) {
                        AfrinaPalette.RustAlert
                    } else {
                        MaterialTheme.colorScheme.primary
                    },
                ),
            ) {
                Icon(
                    imageVector = if (uiState.isVoiceListening) Icons.Outlined.MicOff else Icons.Filled.Mic,
                    contentDescription = "Microphone voice command",
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = if (uiState.isVoiceListening) {
                        "پایان صحبت"
                    } else {
                        "صحبت با آفرینا"
                    },
                    style = MaterialTheme.typography.titleSmall,
                )
            }

            OutlinedButton(
                onClick = onInterruptSpeech,
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("voice_stop_tts_button"),
                colors = ButtonDefaults.outlinedButtonColors(
                    contentColor = if (uiState.isTtsPlaying) AfrinaPalette.RustAlert else MaterialTheme.colorScheme.onSurface,
                ),
            ) {
                Icon(
                    imageVector = Icons.Filled.Stop,
                    contentDescription = "Stop speech barge-in",
                )
                Spacer(Modifier.width(4.dp))
                Text("توقف صدا")
            }
        }

        uiState.lastVoiceErrorFa?.let { err ->
            Spacer(Modifier.height(6.dp))
            Text(
                text = err,
                style = MaterialTheme.typography.bodySmall,
                color = AfrinaPalette.OchreWarning,
            )
        }

        Spacer(Modifier.height(8.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OutlinedTextField(
                value = commandInput,
                onValueChange = { commandInput = it },
                label = { Text("دستور صوتی یا متنی به آفرینا...") },
                singleLine = true,
                modifier = Modifier
                    .weight(1f)
                    .testTag("voice_text_input"),
            )
            Button(
                onClick = {
                    val trimmed = commandInput.trim()
                    if (trimmed.isNotEmpty()) {
                        onSubmitTextCommand(trimmed, speakReplies)
                        commandInput = ""
                    }
                },
                enabled = commandInput.isNotBlank(),
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("voice_send_button"),
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Outlined.Send,
                    contentDescription = "Send command",
                )
            }
        }

        if (latestTurn != null) {
            Spacer(Modifier.height(12.dp))
            AfrinaSurfaceCard(
                highlightColor = missionStatusColor(latestTurn.missionStatus),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("assistant_latest_reply"),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    MonoChip(text = latestTurn.personaUsed.titleFa)
                    StatusPill(
                        label = latestTurn.missionStatus.labelFa,
                        color = missionStatusColor(latestTurn.missionStatus),
                    )
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    text = latestTurn.assistantReplyFa,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun GuidedModeCard(
    uiState: DashboardUiState,
    onAskWhatNext: () -> Unit,
    onSubmitQuickPrompt: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val rec = uiState.assistantState.latestRecommendation
    AfrinaSurfaceCard(
        modifier = modifier
            .widthIn(max = 760.dp)
            .testTag("guided_mode_card"),
        highlightColor = rec?.let { missionStatusColor(it.status) } ?: AfrinaPalette.MutedSage,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = rec?.headlineFa ?: "حالت راهنمای بنیان‌گذار",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f),
            )
            if (rec != null) {
                StatusPill(
                    label = rec.status.labelFa,
                    color = missionStatusColor(rec.status),
                )
            }
        }
        if (rec != null) {
            Spacer(Modifier.height(6.dp))
            Text(
                text = rec.explanationFa,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.height(10.dp))
        Button(
            onClick = onAskWhatNext,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .testTag("what_next_button"),
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Outlined.HelpOutline,
                contentDescription = null,
            )
            Spacer(Modifier.width(8.dp))
            Text("الان باید چه کار کنم؟")
        }
        Spacer(Modifier.height(8.dp))
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            val quickPrompts = listOf(
                "وضعیت پروژه‌های من را بررسی کن" to "وضعیت پروژه‌ها",
                "گیت‌هاب و خطای ساخت APK را بررسی کن" to "تحلیل گیت‌هاب و APK",
                "وضعیت سرویس‌ها و اتصالات را بررسی کن" to "وضعیت سرویس‌ها",
                "پیشنهاد بهبود در شاخه ایزوله بساز" to "بهبود ایزوله",
            )
            quickPrompts.forEach { (cmd, label) ->
                AssistChip(
                    onClick = { onSubmitQuickPrompt(cmd) },
                    label = { Text(label) },
                    modifier = Modifier.minimumInteractiveComponentSize(),
                )
            }
        }
    }
}

@Composable
fun FounderApprovalsAndMissionsCard(
    gatewayApprovals: List<GatewayApprovalRecord>,
    agentApprovals: List<ApprovalRequest>,
    candidates: List<EngineeringCandidateEntity>,
    isFounderVerified: Boolean,
    onResolveGatewayApproval: (String, Boolean) -> Unit,
    onResolveAgentApproval: (String, Boolean) -> Unit,
    onActivateCandidate: (String) -> Unit,
    onRollbackCandidate: (String) -> Unit,
    modifier: Modifier = Modifier,
    activeMissions: List<GuidedMissionRecord> = emptyList(),
    onCancelMission: (String) -> Unit = {},
) {
    val activeCandidates = candidates.take(3)
    val recentMissions = activeMissions.take(3)
    if (gatewayApprovals.isEmpty() && agentApprovals.isEmpty() && activeCandidates.isEmpty() && recentMissions.isEmpty()) return

    AfrinaSurfaceCard(
        modifier = modifier
            .widthIn(max = 760.dp)
            .testTag("founder_approvals_card"),
        highlightColor = if (gatewayApprovals.isNotEmpty() || agentApprovals.isNotEmpty()) {
            AfrinaPalette.OchreWarning
        } else {
            AfrinaPalette.SageHealthy
        },
    ) {
        Text(
            text = "تأییدیه‌های حساس و چرخه خودارتقایی ایزوله",
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurface,
        )
        if (!isFounderVerified && (gatewayApprovals.isNotEmpty() || activeCandidates.isNotEmpty())) {
            Spacer(Modifier.height(4.dp))
            Text(
                text = "توجه: برای تأیید عملیات سطح ۳، ابتدا هویت بنیان‌گذار را در کارت بالا باز کنید.",
                style = MaterialTheme.typography.bodySmall,
                color = AfrinaPalette.OchreWarning,
            )
        }

        gatewayApprovals.forEach { req ->
            Spacer(Modifier.height(10.dp))
            Text(
                text = req.summaryFa,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            MonoChip(text = "${req.actionName} • ${req.targetResource}")
            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = { onResolveGatewayApproval(req.approvalId, true) },
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("approve_gw_${req.approvalId}"),
                ) {
                    Text("تأیید بنیان‌گذار")
                }
                OutlinedButton(
                    onClick = { onResolveGatewayApproval(req.approvalId, false) },
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("reject_gw_${req.approvalId}"),
                ) {
                    Text("رد")
                }
            }
        }

        agentApprovals.forEach { req ->
            Spacer(Modifier.height(10.dp))
            Text(
                text = req.actionTitleFa,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = { onResolveAgentApproval(req.id, true) },
                    modifier = Modifier.minimumInteractiveComponentSize(),
                ) {
                    Text("تأیید عامل")
                }
                OutlinedButton(
                    onClick = { onResolveAgentApproval(req.id, false) },
                    modifier = Modifier.minimumInteractiveComponentSize(),
                ) {
                    Text("رد")
                }
            }
        }

        activeCandidates.forEach { cand ->
            Spacer(Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = cand.titleFa,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = "${cand.isolatedBranchName} • ${cand.rollbackSnapshotId}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                StatusPill(
                    label = if (cand.testsVerified) "تست‌شده" else cand.status,
                    color = if (cand.testsVerified) AfrinaPalette.SageHealthy else AfrinaPalette.OchreWarning,
                )
            }
            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (cand.status != EngineeringCandidateStatus.ACTIVATED.name) {
                    Button(
                        onClick = { onActivateCandidate(cand.candidateId) },
                        enabled = cand.testsVerified,
                        modifier = Modifier.minimumInteractiveComponentSize(),
                    ) {
                        Text("فعال‌سازی با تأیید مالک")
                    }
                }
                if (cand.status != EngineeringCandidateStatus.ROLLED_BACK.name) {
                    OutlinedButton(
                        onClick = { onRollbackCandidate(cand.candidateId) },
                        modifier = Modifier.minimumInteractiveComponentSize(),
                    ) {
                        Text("بازگشت نسخه (Rollback)")
                    }
                }
            }
        }

        if (recentMissions.isNotEmpty()) {
            Spacer(Modifier.height(10.dp))
            Text(
                text = "مأموریت‌های اخیر دستیار",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            recentMissions.forEach { mission ->
                Spacer(Modifier.height(6.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = mission.titleFa,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            text = mission.detailFa,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                        )
                    }
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        StatusPill(
                            label = mission.status.labelFa,
                            color = missionStatusColor(mission.status),
                        )
                        if (mission.status == GuidedMissionStatus.RUNNING || mission.status == GuidedMissionStatus.READY_TO_START) {
                            OutlinedButton(
                                onClick = { onCancelMission(mission.missionId) },
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .testTag("cancel_mission_${mission.missionId}"),
                            ) {
                                Text("توقف")
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ExternalServiceTruthCard(
    diagnostics: List<ExternalServiceDiagnostic>,
    onRefresh: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (diagnostics.isEmpty()) return
    AfrinaSurfaceCard(
        modifier = modifier
            .widthIn(max = 760.dp)
            .testTag("service_truth_summary_card"),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "وضعیت واقعی سرویس‌ها و اتصالات",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
            TextButton(
                onClick = onRefresh,
                modifier = Modifier.minimumInteractiveComponentSize(),
            ) {
                Icon(Icons.Outlined.Refresh, contentDescription = "Refresh diagnostics", modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text("بررسی مجدد")
            }
        }
        Spacer(Modifier.height(6.dp))
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            diagnostics.forEach { d ->
                StatusPill(
                    label = "${d.service.displayNameFa}: ${d.status.labelFa}",
                    color = capabilityColor(d.status),
                )
            }
        }
    }
}

fun missionStatusColor(status: GuidedMissionStatus): Color = when (status) {
    GuidedMissionStatus.READY_TO_START -> AfrinaPalette.MutedSage
    GuidedMissionStatus.RUNNING -> AfrinaPalette.TerracottaCopper
    GuidedMissionStatus.NEEDS_APPROVAL -> AfrinaPalette.OchreWarning
    GuidedMissionStatus.NEEDS_FOUNDER_ACTION -> AfrinaPalette.OchreWarning
    GuidedMissionStatus.SUCCEEDED -> AfrinaPalette.SageHealthy
    GuidedMissionStatus.FAILED -> AfrinaPalette.RustAlert
    GuidedMissionStatus.NEEDS_FURTHER_REVIEW -> AfrinaPalette.BronzeSimulated
}

fun capabilityColor(status: CapabilityVerificationStatus): Color = when (status) {
    CapabilityVerificationStatus.IMPLEMENTED_AND_VERIFIED -> AfrinaPalette.SageHealthy
    CapabilityVerificationStatus.IMPLEMENTED_NOT_VERIFIED -> AfrinaPalette.BronzeSimulated
    CapabilityVerificationStatus.PARTIALLY_IMPLEMENTED -> AfrinaPalette.OchreWarning
    CapabilityVerificationStatus.BLOCKED_BY_PERMISSION -> AfrinaPalette.OchreWarning
    CapabilityVerificationStatus.BLOCKED_BY_MISSING_SERVICE -> AfrinaPalette.RustAlert
    CapabilityVerificationStatus.NOT_IMPLEMENTED -> AfrinaPalette.MutedSage
}
