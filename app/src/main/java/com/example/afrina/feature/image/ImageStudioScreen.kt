package com.example.afrina.feature.image

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.layout.aspectRatio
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
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Cancel
import androidx.compose.material.icons.outlined.CheckCircleOutline
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.MovieCreation
import androidx.compose.material.icons.outlined.PrivacyTip
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.Verified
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
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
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
import com.example.afrina.core.image.ImageAspectRatioOption
import com.example.afrina.core.image.ImageGenerationJob
import com.example.afrina.core.image.ImageGenerationLimits
import com.example.afrina.core.image.ImageGenerationStatus
import com.example.afrina.core.image.ImageResolutionOption
import com.example.afrina.core.model.AfrinaPersona
import com.example.afrina.core.model.AppLanguage
import com.example.afrina.core.model.DataClassification
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ImageStudioScreen(
    uiState: ImageStudioUiState,
    onPromptChange: (String) -> Unit,
    onNegativePromptChange: (String) -> Unit,
    onSelectPersona: (AfrinaPersona) -> Unit,
    onSelectModel: (String) -> Unit,
    onSelectAspectRatio: (ImageAspectRatioOption) -> Unit,
    onSelectResolution: (ImageResolutionOption) -> Unit,
    onSelectClassification: (DataClassification) -> Unit,
    onSensitiveConsentChange: (Boolean) -> Unit,
    onSubmitClick: () -> Unit,
    onApproveAndExecuteJob: (String) -> Unit,
    onRejectJobBudget: (String) -> Unit,
    onCancelJob: (String) -> Unit,
    onDeleteJob: (String) -> Unit,
    onSaveImageToUri: (ImageGenerationJob, Uri) -> Unit,
    onUseImageInVideo: (Uri) -> Unit,
    onDismissFeedback: () -> Unit,
) {
    val strings = LocalAfrinaStrings.current
    val isFa = LocalAppLanguage.current == AppLanguage.PERSIAN
    val context = LocalContext.current

    var pendingSaveJob by remember { mutableStateOf<ImageGenerationJob?>(null) }
    val saveDocumentLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("image/png"),
    ) { destinationUri ->
        val job = pendingSaveJob
        pendingSaveJob = null
        if (destinationUri != null && job != null) {
            onSaveImageToUri(job, destinationUri)
        }
    }

    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter,
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 760.dp)
                .testTag("image_studio_list"),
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
                                text = strings.imageStudioTitle,
                                style = MaterialTheme.typography.titleLarge,
                            )
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = strings.imageStudioSubtitle,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Spacer(Modifier.width(8.dp))
                        StatusPill(
                            label = strings.imageRealProviderBadge,
                            color = AfrinaPalette.SageHealthy,
                            mono = true,
                        )
                    }
                    Spacer(Modifier.height(10.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        MonoChip(text = uiState.providerDisplayName)
                        MonoChip(
                            text = if (uiState.providerConfigured) "Firebase + App Check READY" else "Firebase NOT initialized",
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
                AfrinaSurfaceCard {
                    OutlinedTextField(
                        value = uiState.prompt,
                        onValueChange = onPromptChange,
                        label = { Text(strings.imagePromptHint) },
                        supportingText = {
                            Text("${uiState.prompt.trim().length}/${ImageGenerationLimits.MAX_PROMPT_LENGTH}")
                        },
                        minLines = 3,
                        maxLines = 6,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("image_prompt_input"),
                    )
                    Spacer(Modifier.height(10.dp))
                    OutlinedTextField(
                        value = uiState.negativePrompt,
                        onValueChange = onNegativePromptChange,
                        label = { Text(strings.imageNegativePromptHint) },
                        supportingText = { Text(strings.imageNegativePromptNote) },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("image_negative_prompt_input"),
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
                                    .testTag("image_persona_${persona.name}"),
                            )
                        }
                    }

                    Spacer(Modifier.height(12.dp))
                    Text(
                        text = strings.imageModelLabel,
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
                                    .testTag("image_model_${model.modelId}"),
                            )
                        }
                    }

                    Spacer(Modifier.height(12.dp))
                    Text(
                        text = strings.imageAspectRatioLabel,
                        style = MaterialTheme.typography.labelLarge,
                    )
                    Spacer(Modifier.height(6.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        uiState.capabilities.supportedAspectRatios.forEach { aspect ->
                            FilterChip(
                                selected = uiState.selectedAspectRatio == aspect,
                                onClick = { onSelectAspectRatio(aspect) },
                                label = { Text(if (isFa) aspect.labelFa else aspect.labelEn) },
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .testTag("image_aspect_${aspect.name}"),
                            )
                        }
                    }

                    Spacer(Modifier.height(12.dp))
                    Text(
                        text = strings.imageResolutionLabel,
                        style = MaterialTheme.typography.labelLarge,
                    )
                    Spacer(Modifier.height(6.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        uiState.capabilities.supportedResolutions.forEach { res ->
                            FilterChip(
                                selected = uiState.selectedResolution == res,
                                onClick = { onSelectResolution(res) },
                                label = { Text("${res.label} (${res.approxDimensionLabel})") },
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .testTag("image_res_${res.name}"),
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
                                    .testTag("image_cls_${cls.name}"),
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
                                modifier = Modifier.testTag("image_sensitive_consent_switch"),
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
                        enabled = !uiState.isSubmitting && uiState.prompt.trim().length >= ImageGenerationLimits.MIN_PROMPT_LENGTH,
                        modifier = Modifier
                            .fillMaxWidth()
                            .minimumInteractiveComponentSize()
                            .testTag("generate_image_button"),
                    ) {
                        Icon(Icons.Outlined.AutoAwesome, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text(strings.imageGenerateAction)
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
                            title = strings.imageJobsTitle,
                            icon = Icons.Outlined.AutoAwesome,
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
                                "هنوز تصویری ثبت نشده است. پرامپت را بنویسید و درخواست تولید واقعی بدهید."
                            } else {
                                "No image jobs submitted yet. Enter a prompt above to queue a real Firebase AI generation job."
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            } else {
                items(uiState.jobs, key = { it.jobId }) { job ->
                    ImageJobCard(
                        job = job,
                        isFa = isFa,
                        onApproveAndExecute = { onApproveAndExecuteJob(job.jobId) },
                        onRejectBudget = { onRejectJobBudget(job.jobId) },
                        onCancel = { onCancelJob(job.jobId) },
                        onDelete = { onDeleteJob(job.jobId) },
                        onSave = {
                            pendingSaveJob = job
                            saveDocumentLauncher.launch("${job.jobId}.png")
                        },
                        onShare = {
                            val uriStr = job.outputMetadata?.outputUriString ?: return@ImageJobCard
                            val shareIntent = Intent(Intent.ACTION_SEND).apply {
                                type = "image/png"
                                putExtra(Intent.EXTRA_STREAM, Uri.parse(uriStr))
                                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            }
                            context.startActivity(Intent.createChooser(shareIntent, strings.imageShareAction))
                        },
                        onUseInVideo = {
                            val filePath = job.outputMetadata?.filePath ?: return@ImageJobCard
                            onUseImageInVideo(Uri.fromFile(File(filePath)))
                        },
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ImageJobCard(
    job: ImageGenerationJob,
    isFa: Boolean,
    onApproveAndExecute: () -> Unit,
    onRejectBudget: () -> Unit,
    onCancel: () -> Unit,
    onDelete: () -> Unit,
    onSave: () -> Unit,
    onShare: () -> Unit,
    onUseInVideo: () -> Unit,
) {
    val strings = LocalAfrinaStrings.current
    val statusColor = when (job.status) {
        ImageGenerationStatus.COMPLETED -> AfrinaPalette.SageHealthy
        ImageGenerationStatus.AWAITING_BUDGET_APPROVAL -> AfrinaPalette.OchreWarning
        ImageGenerationStatus.QUEUED, ImageGenerationStatus.RUNNING -> AfrinaPalette.TerracottaCopper
        ImageGenerationStatus.FAILED -> AfrinaPalette.RustAlert
        ImageGenerationStatus.CANCELLED -> AfrinaPalette.WarmTaupe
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
            MonoChip(text = job.executionMode.name)
            MonoChip(text = job.modelId)
            MonoChip(text = "${job.aspectRatio.apiLabel} • ${job.resolution.label}")
            MonoChip(
                text = if (job.costBreakdown.actualCostAvailableFromProvider && job.costBreakdown.actualChargedCostUsd != null) {
                    "Actual: $${"%.3f".format(job.costBreakdown.actualChargedCostUsd)}"
                } else {
                    "Est: $${"%.3f".format(job.costBreakdown.estimatedCostUsd)} (actual via Blaze)"
                }
            )
        }

        if (job.status == ImageGenerationStatus.QUEUED || job.status == ImageGenerationStatus.RUNNING) {
            Spacer(Modifier.height(10.dp))
            LinearProgressIndicator(
                progress = { job.progress.coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(8.dp))
            OutlinedButton(
                onClick = onCancel,
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .testTag("cancel_image_${job.jobId}"),
            ) {
                Icon(Icons.Outlined.Cancel, contentDescription = null)
                Spacer(Modifier.width(6.dp))
                Text(strings.cancelAction)
            }
        }

        if (job.status == ImageGenerationStatus.AWAITING_BUDGET_APPROVAL) {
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
                        .testTag("approve_execute_image_${job.jobId}"),
                ) {
                    Icon(Icons.Outlined.CheckCircleOutline, contentDescription = null)
                    Spacer(Modifier.width(6.dp))
                    Text(strings.imageApproveExecuteAction)
                }
                OutlinedButton(
                    onClick = onRejectBudget,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("reject_image_${job.jobId}"),
                ) {
                    Text(strings.imageRejectBudgetAction)
                }
            }
        }

        if (job.status == ImageGenerationStatus.FAILED && !job.errorMessage.isNullOrBlank()) {
            Spacer(Modifier.height(10.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Outlined.WarningAmber,
                    contentDescription = "Generation error",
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
        if (job.status == ImageGenerationStatus.COMPLETED && metadata != null) {
            Spacer(Modifier.height(12.dp))
            VerifiedImagePreview(
                filePath = metadata.filePath,
                sha256Hex = metadata.sha256Hex,
                aspectRatio = job.aspectRatio.ratio,
                description = job.title,
            )
            Spacer(Modifier.height(8.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                StatusPill(
                    label = strings.imageVerifiedBadge,
                    color = AfrinaPalette.SageHealthy,
                    mono = true,
                )
                MonoChip(text = "${metadata.width}×${metadata.height}")
                MonoChip(text = "${(metadata.fileSizeBytes / 1024L).coerceAtLeast(1)} KB")
                MonoChip(text = "SHA256: ${metadata.sha256Hex.take(10)}")
            }
            Spacer(Modifier.height(10.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Button(
                    onClick = onUseInVideo,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("use_image_in_video_${job.jobId}"),
                ) {
                    Icon(Icons.Outlined.MovieCreation, contentDescription = null)
                    Spacer(Modifier.width(6.dp))
                    Text(strings.imageUseInVideoAction)
                }
                OutlinedButton(
                    onClick = onSave,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("save_image_${job.jobId}"),
                ) {
                    Icon(Icons.Outlined.Download, contentDescription = null)
                    Spacer(Modifier.width(6.dp))
                    Text(strings.imageSaveAction)
                }
                OutlinedButton(
                    onClick = onShare,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("share_image_${job.jobId}"),
                ) {
                    Icon(Icons.Outlined.Share, contentDescription = null)
                    Spacer(Modifier.width(6.dp))
                    Text(strings.imageShareAction)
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
                        .testTag("delete_image_${job.jobId}"),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.DeleteOutline,
                        contentDescription = "Delete image job",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
private fun VerifiedImagePreview(
    filePath: String,
    sha256Hex: String,
    aspectRatio: Float,
    description: String,
) {
    val loadedBitmap by produceState<ImageBitmap?>(initialValue = null, key1 = filePath, key2 = sha256Hex) {
        value = withContext(Dispatchers.IO) {
            decodePreviewBitmap(filePath, maxDimension = 1280)?.asImageBitmap()
        }
    }

    val safeAspect = aspectRatio.coerceIn(0.45f, 2.2f)
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(safeAspect)
            .clip(RoundedCornerShape(14.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant),
        contentAlignment = Alignment.Center,
    ) {
        val bitmap = loadedBitmap
        if (bitmap != null) {
            Image(
                bitmap = bitmap,
                contentDescription = description,
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .fillMaxSize()
                    .testTag("verified_generated_image"),
            )
        } else {
            Icon(
                imageVector = Icons.Outlined.Verified,
                contentDescription = description,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(32.dp),
            )
        }
    }
}

private fun decodePreviewBitmap(filePath: String, maxDimension: Int): Bitmap? {
    val file = File(filePath)
    if (!file.exists()) return null
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(filePath, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

    var sampleSize = 1
    var longest = maxOf(bounds.outWidth, bounds.outHeight)
    while (longest / sampleSize > maxDimension) {
        sampleSize *= 2
    }
    val decodeOpts = BitmapFactory.Options().apply {
        inSampleSize = sampleSize
        inPreferredConfig = Bitmap.Config.ARGB_8888
    }
    return BitmapFactory.decodeFile(filePath, decodeOpts)
}
