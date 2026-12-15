package com.example.afrina.feature.social

import android.Manifest
import android.content.pm.PackageManager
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Security
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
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
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.example.afrina.core.authority.SocialPlatform
import com.example.afrina.core.designsystem.AfrinaPalette
import com.example.afrina.core.designsystem.AfrinaSurfaceCard
import com.example.afrina.core.designsystem.MonoChip
import com.example.afrina.core.designsystem.StatusPill
import com.example.afrina.core.factory.ContentDeliverableType
import com.example.afrina.core.factory.ProductionMode
import com.example.afrina.core.social.PublishingMode
import com.example.afrina.core.social.SocialPublishState

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SocialAndFactoryScreen(
    uiState: SocialAndFactoryUiState,
    onSelectTab: (Int) -> Unit,
    onSelectDeliverableType: (ContentDeliverableType) -> Unit,
    onSelectProductionMode: (ProductionMode) -> Unit,
    onSelectPublishingMode: (PublishingMode) -> Unit,
    onSelectPlatform: (SocialPlatform) -> Unit,
    onSetMicrophonePermission: (Boolean) -> Unit,
    onStartVoiceRecording: () -> Unit,
    onStopVoiceAndSubmit: (String?, String) -> Unit,
    onCreateContentFromCommand: (String, Boolean) -> Unit,
    onExportJobMp4: (String) -> Unit,
    onStageJobToSocial: (String, String) -> Unit,
    onSearchMedia: (com.example.afrina.core.factory.AssetSourceKind, String) -> Unit,
    onConnectSocialAccount: (SocialPlatform, String, String, Boolean) -> Unit,
    onApproveSocialItem: (String, Boolean) -> Unit,
    onPublishSocialItem: (String) -> Unit,
    onTriggerEmergencyStop: () -> Unit,
    onResumeWorkflows: () -> Unit,
    onPhotoUrisPicked: (List<android.net.Uri>) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    var commandInput by remember { mutableStateOf("") }
    var accountHandleInput by remember { mutableStateOf("") }
    var accountSecretInput by remember { mutableStateOf("") }
    var mediaSearchQuery by remember { mutableStateOf("") }

    val photoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetMultipleContents(),
    ) { uris ->
        if (uris.isNotEmpty()) onPhotoUrisPicked(uris)
    }

    val micPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        onSetMicrophonePermission(granted)
        if (granted) onStartVoiceRecording()
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .testTag("social_and_factory_screen"),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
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
                        imageVector = Icons.Outlined.Security,
                        contentDescription = null,
                        tint = if (uiState.emergencyState.globalPublishingPaused) AfrinaPalette.RustAlert else AfrinaPalette.SageHealthy,
                    )
                    Text(
                        text = if (uiState.emergencyState.globalPublishingPaused) "توقف اضطراری فعال است" else "کارخانه محتوا و سوشال هاب امن",
                        style = MaterialTheme.typography.titleSmall,
                    )
                }
                Button(
                    onClick = {
                        if (uiState.emergencyState.globalPublishingPaused) {
                            onResumeWorkflows()
                        } else {
                            onTriggerEmergencyStop()
                        }
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (uiState.emergencyState.globalPublishingPaused) AfrinaPalette.SageHealthy else AfrinaPalette.RustAlert,
                    ),
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("emergency_stop_all_button"),
                ) {
                    Icon(
                        imageVector = if (uiState.emergencyState.globalPublishingPaused) Icons.Outlined.CheckCircle else Icons.Outlined.Warning,
                        contentDescription = null,
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(if (uiState.emergencyState.globalPublishingPaused) "ازسرگیری انتشار" else "توقف انتشار (Emergency)")
                }
            }

            uiState.feedbackMessage?.let { msg ->
                AfrinaSurfaceCard(
                    highlightColor = AfrinaPalette.TerracottaCopper,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(text = msg, style = MaterialTheme.typography.bodySmall)
                }
            }

            ScrollableTabRow(
                selectedTabIndex = uiState.selectedTab,
                edgePadding = 0.dp,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Tab(
                    selected = uiState.selectedTab == 0,
                    onClick = { onSelectTab(0) },
                    text = { Text("ساخت سریع ریلز و استوری") },
                    modifier = Modifier.testTag("tab_reels_story"),
                )
                Tab(
                    selected = uiState.selectedTab == 1,
                    onClick = { onSelectTab(1) },
                    text = { Text("کارخانه محتوا و کپی‌رایت") },
                    modifier = Modifier.testTag("tab_content_factory"),
                )
                Tab(
                    selected = uiState.selectedTab == 2,
                    onClick = { onSelectTab(2) },
                    text = { Text("سوشال هاب (اینستا/یوتیوب/تلگرام)") },
                    modifier = Modifier.testTag("tab_social_hub"),
                )
                Tab(
                    selected = uiState.selectedTab == 3,
                    onClick = { onSelectTab(3) },
                    text = { Text("مجوزها و UAPS") },
                    modifier = Modifier.testTag("tab_uaps"),
                )
            }
        }

        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
        ) {
            when (uiState.selectedTab) {
                0 -> ReelsAndStoryStudioTab(
                    uiState = uiState,
                    commandInput = commandInput,
                    onCommandChanged = { commandInput = it },
                    onSelectDeliverableType = onSelectDeliverableType,
                    onSelectPlatform = onSelectPlatform,
                    onPickPhotos = { photoPickerLauncher.launch("*/*") },
                    onStartVoice = {
                        val hasPermission = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
                        if (!hasPermission) {
                            micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                        } else {
                            onStartVoiceRecording()
                        }
                    },
                    onStopVoice = { onStopVoiceAndSubmit(null, commandInput) },
                    onSubmitText = {
                        if (commandInput.isNotBlank()) {
                            onCreateContentFromCommand(commandInput, false)
                            commandInput = ""
                        }
                    },
                    onExportMp4 = onExportJobMp4,
                    onStageToSocial = onStageJobToSocial,
                    socialAccounts = uiState.socialAccounts,
                )

                1 -> ContentFactoryTab(
                    uiState = uiState,
                    mediaSearchQuery = mediaSearchQuery,
                    onQueryChanged = { mediaSearchQuery = it },
                    onSelectProductionMode = onSelectProductionMode,
                    onSearchMedia = onSearchMedia,
                    onExportMp4 = onExportJobMp4,
                )

                2 -> SocialHubTab(
                    uiState = uiState,
                    handleInput = accountHandleInput,
                    onHandleChanged = { accountHandleInput = it },
                    secretInput = accountSecretInput,
                    onSecretChanged = { accountSecretInput = it },
                    onConnectAccount = { platform, handle, secret, pro ->
                        onConnectSocialAccount(platform, handle, secret, pro)
                        accountHandleInput = ""
                        accountSecretInput = ""
                    },
                    onApproveItem = onApproveSocialItem,
                    onPublishItem = onPublishSocialItem,
                )

                else -> UapsGovernanceTab(
                    uiState = uiState,
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ReelsAndStoryStudioTab(
    uiState: SocialAndFactoryUiState,
    commandInput: String,
    onCommandChanged: (String) -> Unit,
    onSelectDeliverableType: (ContentDeliverableType) -> Unit,
    onSelectPlatform: (SocialPlatform) -> Unit,
    onPickPhotos: () -> Unit,
    onStartVoice: () -> Unit,
    onStopVoice: () -> Unit,
    onSubmitText: () -> Unit,
    onExportMp4: (String) -> Unit,
    onStageToSocial: (String, String) -> Unit,
    socialAccounts: List<com.example.afrina.core.social.SocialAccountProfile>,
) {
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .testTag("reels_story_studio_list"),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("انتخاب قالب خروجی (9:16 عمودی یا 16:9 افقی):", style = MaterialTheme.typography.titleSmall)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    ContentDeliverableType.entries.forEach { type ->
                        val selected = uiState.deliverableType == type
                        OutlinedButton(
                            onClick = { onSelectDeliverableType(type) },
                            modifier = Modifier.testTag("deliverable_pill_${type.name}"),
                        ) {
                            if (selected) {
                                Icon(Icons.Outlined.CheckCircle, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                            }
                            Text(type.displayNameFa)
                        }
                    }
                }
            }
        }

        item {
            AfrinaSurfaceCard(
                modifier = Modifier.fillMaxWidth(),
                highlightColor = if (uiState.isVoiceListening) AfrinaPalette.RustAlert else MaterialTheme.colorScheme.primary,
            ) {
                Text("ساخت هوشمند ریلز و استوری با صدا یا دستور متنی", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Button(
                        onClick = {
                            if (uiState.isVoiceListening) onStopVoice() else onStartVoice()
                        },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (uiState.isVoiceListening) AfrinaPalette.RustAlert else MaterialTheme.colorScheme.primary,
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("studio_voice_mic_button"),
                    ) {
                        Icon(
                            imageVector = if (uiState.isVoiceListening) Icons.Filled.Stop else Icons.Filled.Mic,
                            contentDescription = null,
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(if (uiState.isVoiceListening) "پایان صحبت و تولید" else "صحبت با میکروفون")
                    }

                    OutlinedButton(
                        onClick = onPickPhotos,
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("studio_pick_photos_button"),
                    ) {
                        Icon(Icons.Outlined.PhotoLibrary, contentDescription = null)
                        Spacer(Modifier.width(4.dp))
                        Text("تصاویر (${uiState.selectedPhotoUris.size})")
                    }
                }

                if (uiState.isVoiceListening && uiState.livePartialTranscript.isNotBlank()) {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = "در حال شنیدن: ${uiState.livePartialTranscript}",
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
                        onValueChange = onCommandChanged,
                        label = { Text("مثال: یک ریلز ۳۰ ثانیه‌ای برای معرفی محصول با زیرنویس فارسی...") },
                        singleLine = true,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("studio_command_input"),
                    )
                    Button(
                        onClick = onSubmitText,
                        enabled = commandInput.isNotBlank() && !uiState.isProcessing,
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("studio_create_reel_story_button"),
                    ) {
                        Icon(Icons.AutoMirrored.Outlined.Send, contentDescription = null)
                    }
                }

                Spacer(Modifier.height(8.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    OutlinedButton(onClick = { onCommandChanged("یه ریلز ۳۰ ثانیه‌ای جذاب برای معرفی اپلیکیشن آفرینا بساز") }) {
                        Text("✨ ریلز معرفی آفرینا")
                    }
                    OutlinedButton(onClick = { onCommandChanged("یک استوری ۱۵ ثانیه‌ای با کپشن و هشتگ وایرال بساز") }) {
                        Text("⚡ استوری وایرال")
                    }
                }
            }
        }

        item {
            Text("خروجی‌ها و پروژه‌های آماده رندر و انتشار:", style = MaterialTheme.typography.titleMedium)
        }

        if (uiState.jobs.isEmpty()) {
            item {
                AfrinaSurfaceCard(modifier = Modifier.fillMaxWidth()) {
                    Text("هنوز پروژه‌ای در کارخانه محتوا ایجاد نشده است. از بالا دستور صوتی یا متنی خود را وارد کنید.", style = MaterialTheme.typography.bodyMedium)
                }
            }
        } else {
            items(uiState.jobs, key = { it.jobId }) { job ->
                AfrinaSurfaceCard(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("factory_job_card_${job.jobId}"),
                    highlightColor = if (job.status == com.example.afrina.core.factory.FactoryJobStatus.COMPLETED) AfrinaPalette.SageHealthy else AfrinaPalette.TerracottaCopper,
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(text = job.title, style = MaterialTheme.typography.titleSmall)
                            Text(
                                text = "${job.deliverableType.displayNameFa} • ${job.targetPlatform.displayNameFa} • ${job.scriptGenerationOrigin}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        StatusPill(
                            label = job.status.displayNameFa,
                            color = if (job.status == com.example.afrina.core.factory.FactoryJobStatus.COMPLETED) AfrinaPalette.SageHealthy else AfrinaPalette.OchreWarning,
                        )
                    }

                    job.scriptPlan?.let { script ->
                        Spacer(Modifier.height(8.dp))
                        Text(text = script.centralMessage, style = MaterialTheme.typography.bodySmall)
                    }

                    job.localization?.let { loc ->
                        Spacer(Modifier.height(6.dp))
                        MonoChip(text = "زیرنویس SRT آماده (${loc.subtitleSrt.take(40)}...)")
                    }

                    Spacer(Modifier.height(10.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Button(
                            onClick = { onExportMp4(job.jobId) },
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("factory_export_mp4_button_${job.jobId}"),
                        ) {
                            Icon(Icons.Outlined.PlayArrow, contentDescription = null)
                            Spacer(Modifier.width(4.dp))
                            Text("رندر MP4 عمودی")
                        }

                        if (socialAccounts.isNotEmpty()) {
                            OutlinedButton(
                                onClick = { onStageToSocial(job.jobId, socialAccounts.first().accountId) },
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("factory_stage_social_button_${job.jobId}"),
                            ) {
                                Icon(Icons.Outlined.Share, contentDescription = null)
                                Spacer(Modifier.width(4.dp))
                                Text("سوشال هاب")
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ContentFactoryTab(
    uiState: SocialAndFactoryUiState,
    mediaSearchQuery: String,
    onQueryChanged: (String) -> Unit,
    onSelectProductionMode: (ProductionMode) -> Unit,
    onSearchMedia: (com.example.afrina.core.factory.AssetSourceKind, String) -> Unit,
    onExportMp4: (String) -> Unit,
) {
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .testTag("content_factory_tab_list"),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item {
            Text("حالت‌های تولید و جستجوی رسانه (Wikimedia, Internet Archive, Pixabay):", style = MaterialTheme.typography.titleMedium)
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                ProductionMode.entries.forEach { mode ->
                    val selected = uiState.productionMode == mode
                    OutlinedButton(
                        onClick = { onSelectProductionMode(mode) },
                    ) {
                        if (selected) {
                            Icon(Icons.Outlined.CheckCircle, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                        }
                        Text(mode.displayNameFa)
                    }
                }
            }
        }

        item {
            AfrinaSurfaceCard(modifier = Modifier.fillMaxWidth()) {
                Text("جستجوی منابع تصویری و ویدیویی با مجوز پاکسازی حقوقی:", style = MaterialTheme.typography.titleSmall)
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = mediaSearchQuery,
                    onValueChange = onQueryChanged,
                    label = { Text("عبارت جستجو (مثلاً Nature, Technology)...") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Button(
                        onClick = { onSearchMedia(com.example.afrina.core.factory.AssetSourceKind.WIKIMEDIA_COMMONS, mediaSearchQuery) },
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                    ) {
                        Text("ویکی‌مدیا")
                    }
                    Button(
                        onClick = { onSearchMedia(com.example.afrina.core.factory.AssetSourceKind.PIXABAY, mediaSearchQuery) },
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                    ) {
                        Text("پیکسابای")
                    }
                }
            }
        }

        item {
            Text("دارایی‌های رسانه‌ای ثبت‌شده و بررسی کپی‌رایت:", style = MaterialTheme.typography.titleMedium)
        }

        items(uiState.assets, key = { it.assetId }) { asset ->
            AfrinaSurfaceCard(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(asset.title, style = MaterialTheme.typography.titleSmall)
                    StatusPill(
                        label = asset.verificationStatus.name,
                        color = if (asset.verificationStatus == com.example.afrina.core.factory.RightsVerificationStatus.VERIFIED_COMMERCIAL_REMIX) AfrinaPalette.SageHealthy else AfrinaPalette.OchreWarning,
                    )
                }
                Spacer(Modifier.height(4.dp))
                Text("مجوز: ${asset.licenseType.name} • سازنده: ${asset.originalCreator ?: "ناشناس"}", style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@Composable
private fun SocialHubTab(
    uiState: SocialAndFactoryUiState,
    handleInput: String,
    onHandleChanged: (String) -> Unit,
    secretInput: String,
    onSecretChanged: (String) -> Unit,
    onConnectAccount: (SocialPlatform, String, String, Boolean) -> Unit,
    onApproveItem: (String, Boolean) -> Unit,
    onPublishItem: (String) -> Unit,
) {
    var selectedPlatformToConnect by remember { mutableStateOf(SocialPlatform.INSTAGRAM) }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .testTag("social_hub_tab_list"),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item {
            Text("مدیریت حساب‌ها (فقط اینستاگرام، یوتیوب و تلگرام):", style = MaterialTheme.typography.titleMedium)
        }

        item {
            AfrinaSurfaceCard(modifier = Modifier.fillMaxWidth()) {
                Text("اتصال حساب جدید با توکن امن Keystore:", style = MaterialTheme.typography.titleSmall)
                Spacer(Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    listOf(SocialPlatform.INSTAGRAM, SocialPlatform.YOUTUBE, SocialPlatform.TELEGRAM).forEach { plt ->
                        OutlinedButton(
                            onClick = { selectedPlatformToConnect = plt },
                        ) {
                            if (selectedPlatformToConnect == plt) {
                                Icon(Icons.Outlined.CheckCircle, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                            }
                            Text(plt.displayNameFa)
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = handleInput,
                    onValueChange = onHandleChanged,
                    label = { Text("نام کاربری یا شناسه کانال (${selectedPlatformToConnect.displayNameFa})...") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = secretInput,
                    onValueChange = onSecretChanged,
                    label = { Text("توکن دسترسی / بات API (ذخیره رمزنگاری‌شده در گاوصندوق)...") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(8.dp))
                Button(
                    onClick = { onConnectAccount(selectedPlatformToConnect, handleInput, secretInput, true) },
                    enabled = handleInput.isNotBlank(),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp),
                ) {
                    Text("اتصال امن حساب ${selectedPlatformToConnect.displayNameFa}")
                }
            }
        }

        item {
            Text("صف اقلام محتوا و وضعیت انتشار (سوشال هاب):", style = MaterialTheme.typography.titleMedium)
        }

        if (uiState.socialItems.isEmpty()) {
            item {
                AfrinaSurfaceCard(modifier = Modifier.fillMaxWidth()) {
                    Text("هیچ قلم محتوایی برای انتشار در سوشال هاب آماده نشده است.", style = MaterialTheme.typography.bodyMedium)
                }
            }
        } else {
            items(uiState.socialItems, key = { it.itemId }) { item ->
                AfrinaSurfaceCard(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(item.title, style = MaterialTheme.typography.titleSmall)
                        StatusPill(
                            label = item.publishState.name,
                            color = if (item.publishState == SocialPublishState.PUBLISHED) AfrinaPalette.SageHealthy else AfrinaPalette.OchreWarning,
                        )
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(item.captionText, style = MaterialTheme.typography.bodySmall)
                    Spacer(Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        if (item.publishState == SocialPublishState.AWAITING_APPROVAL) {
                            Button(
                                onClick = { onApproveItem(item.itemId, true) },
                                modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                            ) {
                                Text("تایید انتشار")
                            }
                        }
                        if (item.publishState == SocialPublishState.APPROVED || item.publishState == SocialPublishState.SCHEDULED) {
                            Button(
                                onClick = { onPublishItem(item.itemId) },
                                modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                            ) {
                                Text("انتشار مستقیم")
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun UapsGovernanceTab(
    uiState: SocialAndFactoryUiState,
) {
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .testTag("uaps_governance_tab_list"),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item {
            Text("مدیریت جامع مجوزها (UAPS) و ممیزی رمزنگاری‌شده SHA-256:", style = MaterialTheme.typography.titleMedium)
        }

        item {
            AfrinaSurfaceCard(modifier = Modifier.fillMaxWidth()) {
                Text("تعداد مجوزهای اعطایی فعال: ${uiState.clientGrants.size}", style = MaterialTheme.typography.bodyMedium)
                Spacer(Modifier.height(4.dp))
                Text("تعداد وقایع ممیزی زنجیره‌ای: ${uiState.auditRecords.size}", style = MaterialTheme.typography.bodyMedium)
            }
        }

        items(uiState.auditRecords.take(10), key = { it.auditId }) { audit ->
            AfrinaSurfaceCard(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    MonoChip(text = audit.operation)
                    StatusPill(
                        label = audit.authorizationDecision,
                        color = if (audit.authorizationDecision == "ALLOWED" || audit.authorizationDecision == "EXECUTED") AfrinaPalette.SageHealthy else AfrinaPalette.RustAlert,
                    )
                }
                Spacer(Modifier.height(4.dp))
                Text("منبع: ${audit.platform} / ${audit.resource}", style = MaterialTheme.typography.bodySmall)
                Text("هش ممیزی: ${audit.entryHashHex.take(24)}...", style = MaterialTheme.typography.labelSmall)
            }
        }
    }
}
