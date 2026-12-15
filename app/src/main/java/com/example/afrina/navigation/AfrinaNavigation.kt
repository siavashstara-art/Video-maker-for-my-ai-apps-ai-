package com.example.afrina.navigation

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.BuildCircle
import androidx.compose.material.icons.outlined.Dashboard
import androidx.compose.material.icons.outlined.FolderCopy
import androidx.compose.material.icons.outlined.MovieCreation
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.SmartToy
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.example.afrina.core.designsystem.AfrinaPalette
import com.example.afrina.core.designsystem.AfrinaSurfaceCard
import com.example.afrina.core.designsystem.StatusPill
import com.example.afrina.core.i18n.LocalAfrinaStrings
import com.example.afrina.core.i18n.LocalAppLanguage
import com.example.afrina.core.model.AppLanguage
import com.example.afrina.core.model.CloudNotification
import com.example.afrina.core.model.NotificationSeverity
import com.example.afrina.feature.agents.AgentsScreen
import com.example.afrina.feature.agents.AgentsViewModel
import com.example.afrina.feature.dashboard.DashboardScreen
import com.example.afrina.feature.dashboard.DashboardViewModel
import com.example.afrina.feature.pipelines.PipelinesScreen
import com.example.afrina.feature.pipelines.PipelinesViewModel
import com.example.afrina.feature.projects.ProjectsScreen
import com.example.afrina.feature.projects.ProjectsViewModel
import com.example.afrina.feature.settings.SettingsScreen
import com.example.afrina.feature.settings.SettingsViewModel
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import com.example.afrina.feature.cloudvideo.CloudVideoStudioScreen
import com.example.afrina.feature.cloudvideo.CloudVideoStudioViewModel
import com.example.afrina.feature.image.ImageStudioScreen
import com.example.afrina.feature.image.ImageStudioViewModel
import com.example.afrina.feature.video.VideoStudioScreen
import com.example.afrina.feature.video.VideoStudioViewModel

enum class AfrinaDestination(val route: String, val icon: ImageVector) {
    Dashboard("dashboard", Icons.Outlined.Dashboard),
    Projects("projects", Icons.Outlined.FolderCopy),
    Agents("agents", Icons.Outlined.SmartToy),
    VideoStudio("video", Icons.Outlined.MovieCreation),
    Pipelines("pipelines", Icons.Outlined.BuildCircle),
    Settings("settings", Icons.Outlined.Settings),
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AfrinaRootShell(
    dashboardViewModel: DashboardViewModel,
    projectsViewModel: ProjectsViewModel,
    agentsViewModel: AgentsViewModel,
    videoStudioViewModel: VideoStudioViewModel,
    imageStudioViewModel: ImageStudioViewModel,
    cloudVideoStudioViewModel: CloudVideoStudioViewModel,
    pipelinesViewModel: PipelinesViewModel,
    settingsViewModel: SettingsViewModel,
) {
    val strings = LocalAfrinaStrings.current
    val isFa = LocalAppLanguage.current == AppLanguage.PERSIAN
    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route ?: AfrinaDestination.Dashboard.route

    val dashboardState by dashboardViewModel.uiState.collectAsStateWithLifecycle()
    val projectsState by projectsViewModel.uiState.collectAsStateWithLifecycle()
    val agentsState by agentsViewModel.uiState.collectAsStateWithLifecycle()
    val videoStudioState by videoStudioViewModel.uiState.collectAsStateWithLifecycle()
    val imageStudioState by imageStudioViewModel.uiState.collectAsStateWithLifecycle()
    val cloudVideoStudioState by cloudVideoStudioViewModel.uiState.collectAsStateWithLifecycle()
    val pipelinesState by pipelinesViewModel.uiState.collectAsStateWithLifecycle()
    val settingsState by settingsViewModel.uiState.collectAsStateWithLifecycle()

    var showNotifications by remember { mutableStateOf(false) }
    var studioTabIndex by remember { mutableStateOf(0) }

    val navigateTo: (AfrinaDestination) -> Unit = { dest ->
        navController.navigate(dest.route) {
            popUpTo(navController.graph.findStartDestination().id) { saveState = true }
            launchSingleTop = true
            restoreState = true
        }
    }

    fun labelFor(dest: AfrinaDestination): String = when (dest) {
        AfrinaDestination.Dashboard -> strings.navDashboard
        AfrinaDestination.Projects -> strings.navProjects
        AfrinaDestination.Agents -> strings.navAgents
        AfrinaDestination.VideoStudio -> strings.navVideoStudio
        AfrinaDestination.Pipelines -> strings.navPipelines
        AfrinaDestination.Settings -> strings.navSettings
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useRail = maxWidth >= 600.dp

        Scaffold(
            contentWindowInsets = WindowInsets.safeDrawing,
            topBar = {
                Column {
                    TopAppBar(
                        colors = TopAppBarDefaults.topAppBarColors(
                            containerColor = MaterialTheme.colorScheme.background,
                            titleContentColor = MaterialTheme.colorScheme.onBackground,
                        ),
                        title = {
                            Column {
                                Text(
                                    text = strings.appTitle,
                                    style = MaterialTheme.typography.titleMedium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = strings.appSubtitle,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        },
                        actions = {
                            IconButton(
                                onClick = { showNotifications = true },
                                modifier = Modifier.testTag("notifications_button"),
                            ) {
                                BadgedBox(
                                    badge = {
                                        if (dashboardState.unreadNotificationsCount > 0) {
                                            Badge(
                                                containerColor = MaterialTheme.colorScheme.primary,
                                                contentColor = MaterialTheme.colorScheme.onPrimary,
                                            ) {
                                                Text(dashboardState.unreadNotificationsCount.toString())
                                            }
                                        }
                                    }
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.Notifications,
                                        contentDescription = strings.notificationsTitle,
                                        tint = MaterialTheme.colorScheme.onBackground,
                                    )
                                }
                            }
                        },
                    )
                    HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.55f))
                }
            },
            bottomBar = {
                if (!useRail) {
                    Column {
                        HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.55f))
                        NavigationBar(
                            containerColor = MaterialTheme.colorScheme.surface,
                            tonalElevation = 0.dp,
                        ) {
                            val navItemColors = NavigationBarItemDefaults.colors(
                                selectedIconColor = MaterialTheme.colorScheme.primary,
                                selectedTextColor = MaterialTheme.colorScheme.primary,
                                indicatorColor = MaterialTheme.colorScheme.primaryContainer,
                                unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            AfrinaDestination.entries.forEach { dest ->
                                val selected = currentRoute == dest.route
                                NavigationBarItem(
                                    selected = selected,
                                    onClick = { navigateTo(dest) },
                                    colors = navItemColors,
                                    icon = { Icon(dest.icon, contentDescription = labelFor(dest)) },
                                    label = {
                                        Text(
                                            text = labelFor(dest),
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    },
                                    modifier = Modifier.testTag("nav_${dest.route}"),
                                )
                            }
                        }
                    }
                }
            },
        ) { innerPadding ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
            ) {
                if (useRail) {
                    NavigationRail(
                        modifier = Modifier.fillMaxHeight(),
                        containerColor = MaterialTheme.colorScheme.surface,
                    ) {
                        val railColors = NavigationRailItemDefaults.colors(
                            selectedIconColor = MaterialTheme.colorScheme.primary,
                            selectedTextColor = MaterialTheme.colorScheme.primary,
                            indicatorColor = MaterialTheme.colorScheme.primaryContainer,
                            unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                            unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.height(12.dp))
                        AfrinaDestination.entries.forEach { dest ->
                            val selected = currentRoute == dest.route
                            NavigationRailItem(
                                selected = selected,
                                onClick = { navigateTo(dest) },
                                colors = railColors,
                                icon = { Icon(dest.icon, contentDescription = labelFor(dest)) },
                                label = { Text(labelFor(dest)) },
                                modifier = Modifier.testTag("rail_${dest.route}"),
                            )
                        }
                    }
                }

                Box(modifier = Modifier.weight(1f).fillMaxHeight()) {
                    NavHost(
                        navController = navController,
                        startDestination = AfrinaDestination.Dashboard.route,
                    ) {
                        composable(AfrinaDestination.Dashboard.route) {
                            DashboardScreen(
                                uiState = dashboardState,
                                onToggleTask = dashboardViewModel::toggleTaskCompletion,
                                onNavigateProjects = { navigateTo(AfrinaDestination.Projects) },
                                onNavigateAgents = { navigateTo(AfrinaDestination.Agents) },
                                onNavigatePipelines = { navigateTo(AfrinaDestination.Pipelines) },
                                onMicPermissionResult = dashboardViewModel::onMicrophonePermissionChanged,
                                onStartVoiceListening = dashboardViewModel::startVoiceListening,
                                onStopAndSubmitVoice = dashboardViewModel::stopAndSubmitVoice,
                                onInterruptSpeech = dashboardViewModel::interruptSpeech,
                                onSubmitTextCommand = dashboardViewModel::submitTextCommand,
                                onAskWhatNext = dashboardViewModel::askWhatNext,
                                onConfigurePasscode = dashboardViewModel::configureAndUnlockFounder,
                                onUnlockFounder = dashboardViewModel::unlockFounderSession,
                                onRevokeSession = dashboardViewModel::revokeFounderSession,
                                onResolveGatewayApproval = dashboardViewModel::resolveGatewayApproval,
                                onResolveAgentApproval = dashboardViewModel::resolveAgentApproval,
                                onActivateCandidate = dashboardViewModel::activateCandidateWithFounderGate,
                                onRollbackCandidate = dashboardViewModel::rollbackCandidate,
                                onCancelMission = dashboardViewModel::cancelActiveMission,
                                onRefreshDiagnostics = dashboardViewModel::refreshAssistantAndDiagnostics,
                            )
                        }
                        composable(AfrinaDestination.Projects.route) {
                            ProjectsScreen(
                                uiState = projectsState,
                                onSearchChange = projectsViewModel::onSearchQueryChanged,
                                onCreateProject = projectsViewModel::createProject,
                                onCreateTask = projectsViewModel::createTask,
                                onToggleTask = projectsViewModel::toggleTask,
                            )
                        }
                        composable(AfrinaDestination.Agents.route) {
                            AgentsScreen(
                                uiState = agentsState,
                                onResolveApproval = agentsViewModel::resolveApproval,
                                onSimulateAgent = agentsViewModel::triggerSimulatedRun,
                                onSelectPersona = agentsViewModel::selectPersona,
                                onSelectComplexity = agentsViewModel::selectComplexity,
                                onSelectClassification = agentsViewModel::selectClassification,
                                onToggleVideoModality = agentsViewModel::toggleVideoModality,
                                onToggleLocalOpenWeight = agentsViewModel::toggleLocalOpenWeight,
                                onRunRouterTask = agentsViewModel::runSimulatedRouterTask,
                                onExhaustPrimaryQuota = agentsViewModel::simulateExhaustPrimaryQuota,
                                onResetQuotas = agentsViewModel::resetSimulatedQuotas,
                                onApprovePaidInference = agentsViewModel::approvePaidInference,
                                onRejectPaidInference = agentsViewModel::rejectPaidInference,
                                onExecuteApprovedPaidTask = agentsViewModel::executeApprovedPaidTask,
                                onToggleAffectiveFreeze = agentsViewModel::toggleAffectiveFreeze,
                                onResetAffectiveState = agentsViewModel::resetAffectiveState,
                            )
                        }
                        composable(AfrinaDestination.VideoStudio.route) {
                            Column(modifier = Modifier.fillMaxSize()) {
                                SingleChoiceSegmentedButtonRow(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 16.dp, vertical = 8.dp),
                                ) {
                                    SegmentedButton(
                                        selected = studioTabIndex == 0,
                                        onClick = { studioTabIndex = 0 },
                                        shape = SegmentedButtonDefaults.itemShape(index = 0, count = 3),
                                        modifier = Modifier.testTag("studio_mode_video"),
                                    ) {
                                        Text(
                                            text = strings.studioTabVideoLabel,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                    SegmentedButton(
                                        selected = studioTabIndex == 1,
                                        onClick = { studioTabIndex = 1 },
                                        shape = SegmentedButtonDefaults.itemShape(index = 1, count = 3),
                                        modifier = Modifier.testTag("studio_mode_image"),
                                    ) {
                                        Text(
                                            text = strings.studioTabImageLabel,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                    SegmentedButton(
                                        selected = studioTabIndex == 2,
                                        onClick = { studioTabIndex = 2 },
                                        shape = SegmentedButtonDefaults.itemShape(index = 2, count = 3),
                                        modifier = Modifier.testTag("studio_mode_cloud_video"),
                                    ) {
                                        Text(
                                            text = strings.studioTabCloudVideoLabel,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                                Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                                    when (studioTabIndex) {
                                        0 -> {
                                            VideoStudioScreen(
                                                uiState = videoStudioState,
                                                onTitleChange = videoStudioViewModel::updateTitle,
                                                onAddImages = videoStudioViewModel::addSelectedImages,
                                                onMoveSlide = videoStudioViewModel::moveSlide,
                                                onRemoveSlide = videoStudioViewModel::removeSlide,
                                                onSlideCaptionChange = videoStudioViewModel::updateSlideCaption,
                                                onSlideBRollOverlayChange = videoStudioViewModel::setSlideBRollOverlay,
                                                onOrientationChange = videoStudioViewModel::setOrientation,
                                                onPerImageDurationChange = videoStudioViewModel::setPerImageDurationMs,
                                                onTransitionChange = videoStudioViewModel::setTransitionType,
                                                onKenBurnsChange = videoStudioViewModel::setKenBurnsEnabled,
                                                onGlobalCaptionChange = videoStudioViewModel::setGlobalCaption,
                                                onSubtitlePositionChange = videoStudioViewModel::setSubtitlePosition,
                                                onSubtitleAlignmentChange = videoStudioViewModel::setSubtitleAlignment,
                                                onSubtitleFontSizeChange = videoStudioViewModel::setSubtitleFontSizeSp,
                                                onSubtitleBoldChange = videoStudioViewModel::setSubtitleBold,
                                                onKineticCaptionsChange = videoStudioViewModel::setKineticCaptionsEnabled,
                                                onKineticHighlightColorChange = videoStudioViewModel::setKineticHighlightColor,
                                                onBeatSyncChange = videoStudioViewModel::setBeatSyncEnabled,
                                                onBpmChange = videoStudioViewModel::setBpm,
                                                onSnapDurationToBeat = videoStudioViewModel::snapDurationToBeat,
                                                onToneDialChange = videoStudioViewModel::setToneDial,
                                                onApplyToneScript = videoStudioViewModel::applyToneScript,
                                                onAutoMatchBRoll = videoStudioViewModel::autoMatchSmartBRoll,
                                                onAddTimedCue = videoStudioViewModel::addTimedCue,
                                                onRemoveTimedCue = videoStudioViewModel::removeTimedCue,
                                                onAudioSelected = videoStudioViewModel::loadSelectedAudio,
                                                onClearAudio = videoStudioViewModel::clearAudio,
                                                onAudioVolumeChange = videoStudioViewModel::updateAudioVolume,
                                                onAudioTrimChange = videoStudioViewModel::updateAudioTrim,
                                                onAudioFadesChange = videoStudioViewModel::updateAudioFades,
                                                onAudioLoopChange = videoStudioViewModel::toggleAudioLoop,
                                                onSeekPreviewMs = videoStudioViewModel::setPreviewTimeMs,
                                                onTogglePreviewPlay = videoStudioViewModel::togglePreviewPlayback,
                                                onStopPreviewPlay = videoStudioViewModel::stopPreviewPlayback,
                                                onExportClick = videoStudioViewModel::startExport,
                                                onCancelJob = videoStudioViewModel::cancelJob,
                                                onDeleteJob = videoStudioViewModel::deleteJob,
                                                onSaveJobToUri = videoStudioViewModel::copyJobMp4ToUri,
                                                onDismissFeedback = videoStudioViewModel::dismissFeedback,
                                            )
                                        }
                                        1 -> {
                                            ImageStudioScreen(
                                                uiState = imageStudioState,
                                                onPromptChange = imageStudioViewModel::updatePrompt,
                                                onNegativePromptChange = imageStudioViewModel::updateNegativePrompt,
                                                onSelectPersona = imageStudioViewModel::selectPersona,
                                                onSelectModel = imageStudioViewModel::selectModel,
                                                onSelectAspectRatio = imageStudioViewModel::selectAspectRatio,
                                                onSelectResolution = imageStudioViewModel::selectResolution,
                                                onSelectClassification = imageStudioViewModel::selectDataClassification,
                                                onSensitiveConsentChange = imageStudioViewModel::setSensitiveDataAuthorized,
                                                onSubmitClick = imageStudioViewModel::submitImageRequest,
                                                onApproveAndExecuteJob = imageStudioViewModel::approveAndExecuteJob,
                                                onRejectJobBudget = imageStudioViewModel::rejectJobBudget,
                                                onCancelJob = imageStudioViewModel::cancelJob,
                                                onDeleteJob = imageStudioViewModel::deleteJob,
                                                onSaveImageToUri = imageStudioViewModel::copyImageToUri,
                                                onUseImageInVideo = { uri ->
                                                    videoStudioViewModel.addSelectedImages(listOf(uri))
                                                    studioTabIndex = 0
                                                },
                                                onDismissFeedback = imageStudioViewModel::dismissFeedback,
                                            )
                                        }
                                        else -> {
                                            CloudVideoStudioScreen(
                                                uiState = cloudVideoStudioState,
                                                onPromptChange = cloudVideoStudioViewModel::updatePrompt,
                                                onMotionChange = cloudVideoStudioViewModel::updateMotionGuidance,
                                                onStyleChange = cloudVideoStudioViewModel::updateStyleGuidance,
                                                onReferenceImagePicked = cloudVideoStudioViewModel::setReferenceImageUri,
                                                onSelectPersona = cloudVideoStudioViewModel::selectPersona,
                                                onSelectModel = cloudVideoStudioViewModel::selectModel,
                                                onSelectAspectRatio = cloudVideoStudioViewModel::selectAspectRatio,
                                                onSelectDurationSeconds = cloudVideoStudioViewModel::selectDurationSeconds,
                                                onSelectResolution = cloudVideoStudioViewModel::selectResolution,
                                                onSelectClassification = cloudVideoStudioViewModel::selectDataClassification,
                                                onSensitiveConsentChange = cloudVideoStudioViewModel::setSensitiveDataAuthorized,
                                                onSubmitClick = cloudVideoStudioViewModel::submitCloudVideoRequest,
                                                onApproveAndExecuteJob = cloudVideoStudioViewModel::approveAndExecuteJob,
                                                onRejectJobBudget = cloudVideoStudioViewModel::rejectJobBudget,
                                                onCancelJob = cloudVideoStudioViewModel::cancelJob,
                                                onDeleteJob = cloudVideoStudioViewModel::deleteJob,
                                                onSaveVideoToUri = cloudVideoStudioViewModel::copyVideoToUri,
                                                onDismissFeedback = cloudVideoStudioViewModel::dismissFeedback,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                        composable(AfrinaDestination.Pipelines.route) {
                            PipelinesScreen(
                                uiState = pipelinesState,
                                onSimulateBuild = pipelinesViewModel::simulateBuild,
                                onSimulateDeploy = pipelinesViewModel::simulateDryRunDeploy,
                            )
                        }
                        composable(AfrinaDestination.Settings.route) {
                            SettingsScreen(
                                uiState = settingsState,
                                onLanguageSelected = settingsViewModel::setLanguage,
                                onThemeSelected = settingsViewModel::setTheme,
                                onSaveCredential = settingsViewModel::saveCredential,
                                onClearCredential = settingsViewModel::clearCredential,
                                onSaveGitHubToken = settingsViewModel::saveGitHubToken,
                                onClearGitHubToken = settingsViewModel::clearGitHubToken,
                                onConfigureFounderPasscode = settingsViewModel::configureFounderPasscode,
                                onUnlockFounderSession = settingsViewModel::unlockFounderSession,
                                onRevokeFounderSession = settingsViewModel::revokeFounderSession,
                                onRefreshDiagnostics = settingsViewModel::refreshDiagnostics,
                                onSaveBackendUrl = settingsViewModel::saveBackendUrl,
                                onClearBackendUrl = settingsViewModel::clearBackendUrl,
                                onTestBackendConnection = { settingsViewModel.testBackendConnection() },
                            )
                        }
                    }
                }
            }
        }
    }

    if (showNotifications) {
        NotificationsSheet(
            notifications = dashboardState.notifications,
            isFa = isFa,
            onMarkAllRead = dashboardViewModel::markNotificationsRead,
            onDismiss = { showNotifications = false },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun NotificationsSheet(
    notifications: List<CloudNotification>,
    isFa: Boolean,
    onMarkAllRead: () -> Unit,
    onDismiss: () -> Unit,
) {
    val strings = LocalAfrinaStrings.current
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface,
        contentColor = MaterialTheme.colorScheme.onSurface,
        shape = MaterialTheme.shapes.large,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = strings.notificationsTitle,
                    style = MaterialTheme.typography.titleMedium,
                )
                TextButton(onClick = onMarkAllRead) {
                    Text(strings.markAllRead)
                }
            }
            if (notifications.isEmpty()) {
                Text(
                    text = strings.noNotifications,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    items(notifications, key = { it.id }) { item ->
                        val sevColor = when (item.severity) {
                            NotificationSeverity.SUCCESS -> AfrinaPalette.SageHealthy
                            NotificationSeverity.WARNING -> AfrinaPalette.OchreWarning
                            NotificationSeverity.CRITICAL -> AfrinaPalette.RustAlert
                            NotificationSeverity.INFO -> AfrinaPalette.TerracottaCopper
                        }
                        AfrinaSurfaceCard(highlightColor = sevColor) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = if (isFa) item.titleFa else item.titleEn,
                                    style = MaterialTheme.typography.titleSmall,
                                    modifier = Modifier.weight(1f),
                                )
                                StatusPill(label = item.timestampLabel, color = sevColor, mono = true)
                            }
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = if (isFa) item.bodyFa else item.bodyEn,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
            Spacer(Modifier.height(16.dp))
        }
    }
}
