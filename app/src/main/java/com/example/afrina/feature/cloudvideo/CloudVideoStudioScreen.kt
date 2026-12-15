package com.example.afrina.feature.cloudvideo

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AddPhotoAlternate
import androidx.compose.material.icons.outlined.Cancel
import androidx.compose.material.icons.outlined.CheckCircleOutline
import androidx.compose.material.icons.outlined.CloudUpload
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.PrivacyTip
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.Videocam
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.afrina.core.cloudvideo.CloudVideoAspectRatio
import com.example.afrina.core.cloudvideo.CloudVideoLimits
import com.example.afrina.core.cloudvideo.CloudVideoMode
import com.example.afrina.core.cloudvideo.CloudVideoResolution
import com.example.afrina.core.cloudvideo.VideoGenerationJob
import com.example.afrina.core.cloudvideo.VideoGenerationStatus
import com.example.afrina.core.designsystem.AfrinaPalette
import com.example.afrina.core.designsystem.AfrinaSurfaceCard
import com.example.afrina.core.designsystem.MonoChip
import com.example.afrina.core.designsystem.SectionHeader
import com.example.afrina.core.designsystem.StatusPill
import com.example.afrina.core.i18n.LocalAfrinaStrings
import com.example.afrina.core.i18n.LocalAppLanguage
import com.example.afrina.core.model.AfrinaPersona
import com.example.afrina.core.model.AppLanguage
import com.example.afrina.core.model.DataClassification
import com.example.afrina.feature.video.ExportedMp4PlayerBox

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CloudVideoStudioScreen(
    uiState: CloudVideoStudioUiState,
    onPromptChange: (String) -> Unit,
    onMotionChange: (String) -> Unit,
    onStyleChange: (String) -> Unit,
    onReferenceImagePicked: (Uri?) -> Unit,
    onSelectPersona: (AfrinaPersona) -> Unit,
    onSelectModel: (String) -> Unit,
    onSelectAspectRatio: (CloudVideoAspectRatio) -> Unit,
    onSelectDurationSeconds: (Int) -> Unit,
    onSelectResolution: (CloudVideoResolution) -> Unit,
    onSelectClassification: (DataClassification) -> Unit,
    onSensitiveConsentChange: (Boolean) -> Unit,
    onSubmitClick: () -> Unit,
    onApproveAndExecuteJob: (String) -> Unit,
    onRejectJobBudget: (String) -> Unit,
    onCancelJob: (String) -> Unit,
    onDeleteJob: (String) -> Unit,
    onSaveVideoToUri: (VideoGenerationJob, Uri) -> Unit,
    onDismissFeedback: () -> Unit,
) {
    val strings = LocalAfrinaStrings.current
    val isFa = LocalAppLanguage.current == AppLanguage.PERSIAN
    val context = LocalContext.current

    var pendingSaveJob by remember { mutableStateOf<VideoGenerationJob?>(null) }

    val refImagePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia(),
    ) { pickedUri ->
        if (pickedUri != null) {
            onReferenceImagePicked(pickedUri)
        }
    }

    val saveDocumentLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("video/mp4"),
    ) { destinationUri ->
        val job = pendingSaveJob
        pendingSaveJob = null
        if (destinationUri != null && job != null) {
            onSaveVideoToUri(job, destinationUri)
        }
    }

    val activeModel = uiState.activeModelSpec
    val activeMode = if (uiState.referenceImageUriString.isNullOrBlank()) {
        CloudVideoMode.TEXT_TO_VIDEO
    } else {
        CloudVideoMode.IMAGE_TO_VIDEO
    }

    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter,
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 760.dp)
                .testTag("cloud_video_studio_list"),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            item {
                AfrinaSurfaceCard(highlightColor = AfrinaPalette.TerracottaCopper) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = strings.cloudVideoStudioTitle,
                                style = MaterialTheme.typography.titleLarge,
                            )
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = strings.cloudVideoStudioSubtitle,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Spacer(Modifier.width(8.dp))
                        StatusPill(
                            label = strings.cloudVideoRealProviderBadge,
                            color = if (uiState.providerConfigured && uiState.gatewayConnected) {
                                AfrinaPalette.SageHealthy
                            } else {
                                AfrinaPalette.OchreWarning
                            },
                            mono = true,
                        )
                    }
                    Spacer(Modifier.height(10.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        MonoChip(text = uiState.providerDisplayName)
                        MonoChip(text = if (isFa) activeMode.labelFa else activeMode.labelEn)
                        MonoChip(
                            text = if (uiState.providerConfigured && uiState.gatewayConnected) {
                                "OAuth2 Gateway READY"
                            } else {
                                "Script 5 Gateway REQUIRED"
                            },
                        )
                        MonoChip(
                            text = "Auto Budget: $${"%.2f".format(uiState.spendingPolicy.currentAutoSpendLimitUsd)}",
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = if (isFa) uiState.providerStatusNoteFa else uiState.providerStatusNoteEn,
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
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.weight(1f),
                            )
                            TextButton(
                                onClick = onDismissFeedback,
                                modifier = Modifier.minimumInteractiveComponentSize(),
                            ) {
                                Text("OK")
                            }
                        }
                    }
                }
            }

            item {
                AfrinaSurfaceCard(
                    highlightColor = if (uiState.gatewayConnected && uiState.providerConfigured) {
                        AfrinaPalette.SageHealthy
                    } else {
                        AfrinaPalette.OchreWarning
                    },
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Outlined.Lock, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = strings.cloudVideoGatewaySectionTitle,
                            style = MaterialTheme.typography.titleSmall,
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        StatusPill(
                            label = if (uiState.gatewayConnected) "GATEWAY CONNECTED" else "GATEWAY PENDING (SCRIPT 5)",
                            color = if (uiState.gatewayConnected) AfrinaPalette.SageHealthy else AfrinaPalette.OchreWarning,
                            mono = true,
                        )
                        MonoChip(text = "ZERO APK KEYS")
                    }
                    if (uiState.transportStatusNoteEn.isNotBlank()) {
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = if (isFa) uiState.transportStatusNoteFa else uiState.transportStatusNoteEn,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (uiState.requiredEndpointContract.isNotBlank()) {
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = uiState.requiredEndpointContract,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            item {
                AfrinaSurfaceCard {
                    OutlinedTextField(
                        value = uiState.prompt,
                        onValueChange = onPromptChange,
                        label = { Text(strings.cloudVideoPromptHint) },
                        supportingText = {
                            Text("${uiState.prompt.trim().length}/${CloudVideoLimits.MAX_PROMPT_LENGTH}")
                        },
                        minLines = 3,
                        maxLines = 6,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("cloud_video_prompt_input"),
                    )
                    Spacer(Modifier.height(10.dp))

                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        OutlinedButton(
                            onClick = {
                                refImagePicker.launch(
                                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                                )
                            },
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("cloud_video_pick_ref_image"),
                        ) {
                            Icon(Icons.Outlined.AddPhotoAlternate, contentDescription = null)
                            Spacer(Modifier.width(6.dp))
                            Text(strings.cloudVideoPickRefImageAction)
                        }
                        if (!uiState.referenceImageUriString.isNullOrBlank()) {
                            OutlinedButton(
                                onClick = { onReferenceImagePicked(null) },
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .testTag("cloud_video_clear_ref_image"),
                            ) {
                                Text(strings.cloudVideoClearRefImageAction)
                            }
                        }
                    }
                    if (!uiState.referenceImageUriString.isNullOrBlank()) {
                        Spacer(Modifier.height(6.dp))
                        MonoChip(
                            text = "I2V Ref: ${uiState.referenceImageUriString.takeLast(36)}",
                        )
                    }

                    Spacer(Modifier.height(10.dp))
                    OutlinedTextField(
                        value = uiState.motionGuidance,
                        onValueChange = onMotionChange,
                        label = { Text(strings.cloudVideoMotionHint) },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("cloud_video_motion_input"),
                    )
                    Spacer(Modifier.height(10.dp))
                    OutlinedTextField(
                        value = uiState.styleGuidance,
                        onValueChange = onStyleChange,
                        label = { Text(strings.cloudVideoStyleHint) },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("cloud_video_style_input"),
                    )

                    Spacer(Modifier.height(14.dp))
                    Text(
                        text = strings.routerPersonaLabel,
                        style = MaterialTheme.typography.labelLarge,
                    )
                    Spacer(Modifier.height(6.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        AfrinaPersona.entries.forEach { persona ->
                            FilterChip(
                                selected = uiState.selectedPersona == persona,
                                onClick = { onSelectPersona(persona) },
                                label = { Text(if (isFa) persona.titleFa else persona.titleEn) },
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .testTag("cloud_video_persona_${persona.name}"),
                            )
                        }
                    }

                    Spacer(Modifier.height(12.dp))
                    Text(
                        text = strings.cloudVideoModelLabel,
                        style = MaterialTheme.typography.labelLarge,
                    )
                    Spacer(Modifier.height(6.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        uiState.capabilities.supportedModels.forEach { model ->
                            FilterChip(
                                selected = uiState.selectedModelId == model.modelId,
                                onClick = { onSelectModel(model.modelId) },
                                label = { Text(if (isFa) model.displayNameFa else model.displayNameEn) },
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .testTag("cloud_video_model_${model.modelId}"),
                            )
                        }
                    }

                    Spacer(Modifier.height(12.dp))
                    Text(
                        text = strings.cloudVideoAspectRatioLabel,
                        style = MaterialTheme.typography.labelLarge,
                    )
                    Spacer(Modifier.height(6.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        (activeModel?.supportedAspectRatios ?: CloudVideoAspectRatio.entries).forEach { aspect ->
                            FilterChip(
                                selected = uiState.selectedAspectRatio == aspect,
                                onClick = { onSelectAspectRatio(aspect) },
                                label = { Text(if (isFa) aspect.labelFa else aspect.labelEn) },
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .testTag("cloud_video_aspect_${aspect.name}"),
                            )
                        }
                    }

                    Spacer(Modifier.height(12.dp))
                    Text(
                        text = strings.cloudVideoDurationLabel,
                        style = MaterialTheme.typography.labelLarge,
                    )
                    Spacer(Modifier.height(6.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        (activeModel?.supportedDurationsSeconds ?: listOf(5, 6, 8)).forEach { sec ->
                            FilterChip(
                                selected = uiState.selectedDurationSeconds == sec,
                                onClick = { onSelectDurationSeconds(sec) },
                                label = { Text("${sec}s") },
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .testTag("cloud_video_dur_${sec}"),
                            )
                        }
                    }

                    Spacer(Modifier.height(12.dp))
                    Text(
                        text = strings.cloudVideoResolutionLabel,
                        style = MaterialTheme.typography.labelLarge,
                    )
                    Spacer(Modifier.height(6.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        (activeModel?.supportedResolutions ?: listOf(CloudVideoResolution.RES_720P)).forEach { res ->
                            FilterChip(
                                selected = uiState.selectedResolution == res,
                                onClick = { onSelectResolution(res) },
                                label = { Text(res.apiLabel) },
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .testTag("cloud_video_res_${res.name}"),
                            )
                        }
                    }

                    Spacer(Modifier.height(12.dp))
                    Text(
                        text = strings.imagePrivacyLabel,
                        style = MaterialTheme.typography.labelLarge,
                    )
                    Spacer(Modifier.height(6.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        DataClassification.entries.forEach { cls ->
                            FilterChip(
                                selected = uiState.dataClassification == cls,
                                onClick = { onSelectClassification(cls) },
                                label = { Text(cls.name) },
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .testTag("cloud_video_cls_${cls.name}"),
                            )
                        }
                    }

                    if (uiState.dataClassification.isSensitiveOwnerData) {
                        Spacer(Modifier.height(8.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Row(
                                modifier = Modifier.weight(1f),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.PrivacyTip,
                                    contentDescription = strings.imageSensitiveConsentLabel,
                                    tint = AfrinaPalette.OchreWarning,
                                )
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    text = strings.imageSensitiveConsentLabel,
                                    style = MaterialTheme.typography.bodySmall,
                                )
                            }
                            Switch(
                                checked = uiState.explicitSensitiveAuthorized,
                                onCheckedChange = onSensitiveConsentChange,
                                modifier = Modifier.testTag("cloud_video_sensitive_switch"),
                            )
                        }
                    }
                }
            }

            item {
                AfrinaSurfaceCard {
                    uiState.liveCostEstimate?.let { cost ->
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                            shape = RoundedCornerShape(12.dp),
                        ) {
                            Column(modifier = Modifier.padding(12.dp)) {
                                Text(
                                    text = if (isFa) cost.pricingNoteFa else cost.pricingNoteEn,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                        Spacer(Modifier.height(12.dp))
                    }

                    Button(
                        onClick = onSubmitClick,
                        enabled = !uiState.isSubmitting && uiState.prompt.trim().length >= CloudVideoLimits.MIN_PROMPT_LENGTH,
                        modifier = Modifier
                            .fillMaxWidth()
                            .minimumInteractiveComponentSize()
                            .testTag("generate_cloud_video_button"),
                    ) {
                        Icon(Icons.Outlined.CloudUpload, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text(strings.cloudVideoGenerateAction)
                    }
                }
            }

            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(modifier = Modifier.weight(1f)) {
                        SectionHeader(
                            title = strings.cloudVideoJobsTitle,
                            icon = Icons.Outlined.Videocam,
                        )
                    }
                    MonoChip(text = uiState.jobs.size.toString())
                }
            }

            if (uiState.jobs.isEmpty()) {
                item {
                    AfrinaSurfaceCard {
                        Text(
                            text = if (isFa) {
                                "هنوز درخواست ویدیوی ابری ثبت نشده است."
                            } else {
                                "No cloud video jobs submitted yet."
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            } else {
                items(uiState.jobs, key = { it.jobId }) { job ->
                    CloudVideoJobCard(
                        job = job,
                        isFa = isFa,
                        onApproveAndExecute = { onApproveAndExecuteJob(job.jobId) },
                        onRejectBudget = { onRejectJobBudget(job.jobId) },
                        onCancel = { onCancelJob(job.jobId) },
                        onDelete = { onDeleteJob(job.jobId) },
                        onSave = {
                            pendingSaveJob = job
                            saveDocumentLauncher.launch("${job.jobId}.mp4")
                        },
                        onShare = {
                            val uriStr = job.outputMetadata?.outputUriString ?: return@CloudVideoJobCard
                            val shareIntent = Intent(Intent.ACTION_SEND).apply {
                                type = "video/mp4"
                                putExtra(Intent.EXTRA_STREAM, Uri.parse(uriStr))
                                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            }
                            context.startActivity(Intent.createChooser(shareIntent, strings.cloudVideoShareAction))
                        },
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CloudVideoJobCard(
    job: VideoGenerationJob,
    isFa: Boolean,
    onApproveAndExecute: () -> Unit,
    onRejectBudget: () -> Unit,
    onCancel: () -> Unit,
    onDelete: () -> Unit,
    onSave: () -> Unit,
    onShare: () -> Unit,
) {
    val strings = LocalAfrinaStrings.current
    val statusColor = when (job.status) {
        VideoGenerationStatus.CREATED,
        VideoGenerationStatus.PENDING_APPROVAL -> AfrinaPalette.OchreWarning
        VideoGenerationStatus.APPROVED -> AfrinaPalette.SageHealthy
        VideoGenerationStatus.SUBMITTED,
        VideoGenerationStatus.QUEUED,
        VideoGenerationStatus.RUNNING -> AfrinaPalette.TerracottaCopper
        VideoGenerationStatus.COMPLETED -> AfrinaPalette.SageHealthy
        VideoGenerationStatus.FAILED -> AfrinaPalette.RustAlert
        VideoGenerationStatus.CANCELLED -> AfrinaPalette.WarmTaupe
    }

    AfrinaSurfaceCard(highlightColor = statusColor) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = job.title,
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = if (isFa) job.stageLabelFa else job.stageLabelEn,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.width(8.dp))
            StatusPill(
                label = job.status.name,
                color = statusColor,
                mono = true,
            )
        }

        Spacer(Modifier.height(8.dp))
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            MonoChip(text = job.mode.name)
            MonoChip(text = job.modelId)
            MonoChip(text = "${job.aspectRatio.apiLabel} • ${job.durationSeconds}s • ${job.resolution.apiLabel}")
            if (job.retryCount > 0) {
                MonoChip(text = "Retries: ${job.retryCount}/${job.maxRetries}")
            }
            MonoChip(
                text = if (job.costBreakdown.actualCostAvailableFromProvider && job.costBreakdown.actualChargedCostUsd != null) {
                    "Actual: $${"%.2f".format(job.costBreakdown.actualChargedCostUsd)}"
                } else {
                    "Est: $${"%.2f".format(job.costBreakdown.estimatedCostUsd)}"
                }
            )
        }

        val isPendingGate = job.awaitingBudgetApproval || job.status == VideoGenerationStatus.PENDING_APPROVAL
        val isApprovedWaiting = job.status == VideoGenerationStatus.APPROVED && !isPendingGate
        val isActiveExecution = job.status in setOf(
            VideoGenerationStatus.SUBMITTED,
            VideoGenerationStatus.QUEUED,
            VideoGenerationStatus.RUNNING,
        ) && !isPendingGate

        if (isPendingGate) {
            Spacer(Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Button(
                    onClick = onApproveAndExecute,
                    modifier = Modifier
                        .weight(1f)
                        .minimumInteractiveComponentSize()
                        .testTag("approve_execute_cloud_video_${job.jobId}"),
                ) {
                    Icon(Icons.Outlined.CheckCircleOutline, contentDescription = null)
                    Spacer(Modifier.width(6.dp))
                    Text(strings.cloudVideoApproveExecuteAction)
                }
                OutlinedButton(
                    onClick = onRejectBudget,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("reject_cloud_video_${job.jobId}"),
                ) {
                    Text(strings.cloudVideoRejectBudgetAction)
                }
            }
        } else if (isApprovedWaiting) {
            Spacer(Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Button(
                    onClick = onApproveAndExecute,
                    modifier = Modifier
                        .weight(1f)
                        .minimumInteractiveComponentSize()
                        .testTag("execute_approved_cloud_video_${job.jobId}"),
                ) {
                    Icon(Icons.Outlined.PlayArrow, contentDescription = null)
                    Spacer(Modifier.width(6.dp))
                    Text(strings.cloudVideoExecuteApprovedAction)
                }
                OutlinedButton(
                    onClick = onCancel,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("cancel_cloud_video_${job.jobId}"),
                ) {
                    Icon(Icons.Outlined.Cancel, contentDescription = null)
                    Spacer(Modifier.width(6.dp))
                    Text(strings.cancelAction)
                }
            }
        } else if (isActiveExecution) {
            Spacer(Modifier.height(10.dp))
            val fraction = job.progressFraction
            if (job.progressAvailable && fraction != null) {
                LinearProgressIndicator(
                    progress = { fraction.coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth(),
                )
            } else {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }
            Spacer(Modifier.height(8.dp))
            OutlinedButton(
                onClick = onCancel,
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .testTag("cancel_cloud_video_${job.jobId}"),
            ) {
                Icon(Icons.Outlined.Cancel, contentDescription = null)
                Spacer(Modifier.width(6.dp))
                Text(strings.cancelAction)
            }
        }

        if (job.status == VideoGenerationStatus.FAILED && !job.errorMessage.isNullOrBlank()) {
            Spacer(Modifier.height(10.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Outlined.WarningAmber,
                    contentDescription = "Cloud video generation error",
                    tint = AfrinaPalette.RustAlert,
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = job.errorMessage,
                    style = MaterialTheme.typography.bodySmall,
                    color = AfrinaPalette.RustAlert,
                )
            }
        }

        val metadata = job.outputMetadata
        if (job.status == VideoGenerationStatus.COMPLETED && metadata != null) {
            Spacer(Modifier.height(12.dp))
            ExportedMp4PlayerBox(
                mp4UriString = metadata.outputUriString,
                isFa = isFa,
            )
            Spacer(Modifier.height(8.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                StatusPill(
                    label = strings.cloudVideoVerifiedBadge,
                    color = AfrinaPalette.SageHealthy,
                    mono = true,
                )
                MonoChip(text = "${metadata.width}×${metadata.height}")
                MonoChip(text = "${metadata.durationMs / 1000.0}s")
                MonoChip(text = metadata.videoMimeType)
                MonoChip(text = "${(metadata.fileSizeBytes / 1024L).coerceAtLeast(1)} KB")
            }
            Spacer(Modifier.height(10.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedButton(
                    onClick = onSave,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("save_cloud_video_${job.jobId}"),
                ) {
                    Icon(Icons.Outlined.Download, contentDescription = null)
                    Spacer(Modifier.width(6.dp))
                    Text(strings.cloudVideoSaveAction)
                }
                OutlinedButton(
                    onClick = onShare,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("share_cloud_video_${job.jobId}"),
                ) {
                    Icon(Icons.Outlined.Share, contentDescription = null)
                    Spacer(Modifier.width(6.dp))
                    Text(strings.cloudVideoShareAction)
                }
            }
        }

        if (job.status.isTerminal) {
            Spacer(Modifier.height(4.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
            ) {
                IconButton(
                    onClick = onDelete,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("delete_cloud_video_${job.jobId}"),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.DeleteOutline,
                        contentDescription = "Delete cloud video job",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}
