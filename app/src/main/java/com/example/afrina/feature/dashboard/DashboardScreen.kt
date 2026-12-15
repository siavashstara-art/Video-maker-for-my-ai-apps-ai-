package com.example.afrina.feature.dashboard

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AccountTree
import androidx.compose.material.icons.outlined.BuildCircle
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.CloudDone
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.FolderCopy
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.RadioButtonUnchecked
import androidx.compose.material.icons.outlined.Security
import androidx.compose.material.icons.outlined.SmartToy
import androidx.compose.material.icons.outlined.TaskAlt
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import com.example.afrina.core.designsystem.AfrinaPalette
import com.example.afrina.core.designsystem.AfrinaSurfaceCard
import com.example.afrina.core.designsystem.KpiMetricTile
import com.example.afrina.core.designsystem.MonoChip
import com.example.afrina.core.designsystem.SectionHeader
import com.example.afrina.core.designsystem.StatusPill
import com.example.afrina.core.designsystem.healthColor
import com.example.afrina.core.designsystem.pipelineColor
import com.example.afrina.core.i18n.LocalAfrinaStrings
import com.example.afrina.core.i18n.LocalAppLanguage
import com.example.afrina.core.model.AppLanguage
import com.example.afrina.core.model.DevTask
import com.example.afrina.core.model.ImplementationOrigin
import com.example.afrina.core.model.PipelineStatus
import com.example.afrina.core.model.ProjectHealthStatus
import com.example.afrina.core.model.TaskStatus

@Composable
fun DashboardScreen(
    uiState: DashboardUiState,
    onToggleTask: (DevTask) -> Unit,
    onNavigateProjects: () -> Unit,
    onNavigateAgents: () -> Unit,
    onNavigatePipelines: () -> Unit,
    modifier: Modifier = Modifier,
    onMicPermissionResult: (Boolean) -> Unit = {},
    onStartVoiceListening: () -> Unit = {},
    onStopAndSubmitVoice: (String?) -> Unit = {},
    onInterruptSpeech: () -> Unit = {},
    onSubmitTextCommand: (String, Boolean) -> Unit = { _, _ -> },
    onAskWhatNext: () -> Unit = {},
    onConfigurePasscode: (String) -> Unit = {},
    onUnlockFounder: (String) -> Unit = {},
    onRevokeSession: () -> Unit = {},
    onResolveGatewayApproval: (String, Boolean) -> Unit = { _, _ -> },
    onResolveAgentApproval: (String, Boolean) -> Unit = { _, _ -> },
    onActivateCandidate: (String) -> Unit = {},
    onRollbackCandidate: (String) -> Unit = {},
    onCancelMission: (String) -> Unit = {},
    onRefreshDiagnostics: () -> Unit = {},
) {
    val strings = LocalAfrinaStrings.current
    val isFa = LocalAppLanguage.current == AppLanguage.PERSIAN
    var showTechnicalDetails by remember { mutableStateOf(false) }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .testTag("dashboard_list"),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        // 1. Founder Welcome & Cryptographic Identity Status
        item {
            FounderWelcomeAndAuthCard(
                uiState = uiState,
                onConfigurePasscode = onConfigurePasscode,
                onUnlockFounder = onUnlockFounder,
                onRevokeSession = onRevokeSession,
            )
        }

        // 2. Voice-First Executive Assistant (Mic + RECORD_AUDIO permission + Barge-In + Text fallback)
        item {
            VoiceFirstAssistantCard(
                uiState = uiState,
                onMicPermissionResult = onMicPermissionResult,
                onStartVoiceListening = onStartVoiceListening,
                onStopAndSubmitVoice = onStopAndSubmitVoice,
                onInterruptSpeech = onInterruptSpeech,
                onSubmitTextCommand = onSubmitTextCommand,
            )
        }

        // 3. Primary KPI Metrics (Row 1: Projects & Pending Approvals, Row 2: Open Tasks & Sandboxes)
        item {
            val openTasks = uiState.tasks.count { it.status != TaskStatus.DONE }
            val totalPendingApprovals = uiState.pendingApprovals.size + uiState.gatewaySnapshot.pendingApprovals.size
            Column(
                modifier = Modifier.widthIn(max = 760.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    KpiMetricTile(
                        label = strings.projectsTotalLabel,
                        value = uiState.projects.size.toString(),
                        accent = MaterialTheme.colorScheme.primary,
                        icon = Icons.Outlined.FolderCopy,
                        modifier = Modifier
                            .weight(1f)
                            .clickable(onClick = onNavigateProjects)
                            .testTag("kpi_projects"),
                    )
                    KpiMetricTile(
                        label = strings.approvalsPendingLabel,
                        value = totalPendingApprovals.toString(),
                        accent = if (totalPendingApprovals > 0) AfrinaPalette.OchreWarning else AfrinaPalette.SageHealthy,
                        icon = Icons.Outlined.Security,
                        modifier = Modifier
                            .weight(1f)
                            .clickable(onClick = onNavigateAgents)
                            .testTag("kpi_approvals"),
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    KpiMetricTile(
                        label = strings.tasksOpenLabel,
                        value = openTasks.toString(),
                        accent = AfrinaPalette.BronzeSimulated,
                        icon = Icons.Outlined.TaskAlt,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("kpi_tasks"),
                    )
                    KpiMetricTile(
                        label = strings.activeSandboxLabel,
                        value = (uiState.systemHealth?.activeSandboxContainers ?: 0).toString(),
                        accent = AfrinaPalette.MutedSage,
                        icon = Icons.Outlined.Memory,
                        modifier = Modifier
                            .weight(1f)
                            .clickable(onClick = onNavigatePipelines)
                            .testTag("kpi_sandboxes"),
                    )
                }
            }
        }

        // 4. Guided Mode ("What should I do next?")
        item {
            GuidedModeCard(
                uiState = uiState,
                onAskWhatNext = onAskWhatNext,
                onSubmitQuickPrompt = { cmd -> onSubmitTextCommand(cmd, false) },
            )
        }

        // 5. Pending Founder Approvals & Isolated Engineering Candidates & Missions
        item {
            FounderApprovalsAndMissionsCard(
                gatewayApprovals = uiState.gatewaySnapshot.pendingApprovals,
                agentApprovals = uiState.pendingApprovals,
                candidates = uiState.engineeringCandidates,
                isFounderVerified = uiState.gatewaySnapshot.isFounderVerified,
                onResolveGatewayApproval = onResolveGatewayApproval,
                onResolveAgentApproval = onResolveAgentApproval,
                onActivateCandidate = onActivateCandidate,
                onRollbackCandidate = onRollbackCandidate,
                activeMissions = uiState.assistantState.activeMissions,
                onCancelMission = onCancelMission,
            )
        }

        // 6. Honest External Service Diagnostics Summary
        item {
            ExternalServiceTruthCard(
                diagnostics = uiState.assistantState.serviceDiagnostics,
                onRefresh = onRefreshDiagnostics,
            )
        }

        // 7. Project Summary (Concise Room DB cards)
        item {
            SectionHeader(
                title = strings.sectionProjectOverview,
                icon = Icons.Outlined.FolderCopy,
                origin = ImplementationOrigin.LOCAL_PERSISTED,
                actionLabel = strings.viewAll,
                onActionClick = onNavigateProjects,
            )
        }
        items(uiState.projects.take(3), key = { it.id }) { project ->
            AfrinaSurfaceCard(
                modifier = Modifier
                    .widthIn(max = 760.dp)
                    .clickable(onClick = onNavigateProjects)
                    .testTag("dashboard_project_${project.id}"),
                highlightColor = healthColor(project.healthStatus),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = if (isFa) project.nameFa else project.name,
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            text = project.repoFullName,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    StatusPill(
                        label = when (project.healthStatus) {
                            ProjectHealthStatus.HEALTHY -> strings.statusHealthy
                            ProjectHealthStatus.WARNING -> strings.statusWarning
                            ProjectHealthStatus.DEGRADED -> strings.statusDegraded
                            ProjectHealthStatus.IDLE -> strings.statusIdle
                        },
                        color = healthColor(project.healthStatus),
                    )
                }
            }
        }

        // 8. Collapsible Technical Details Section (keeps primary Founder Home clean)
        item {
            OutlinedButton(
                onClick = { showTechnicalDetails = !showTechnicalDetails },
                modifier = Modifier
                    .widthIn(max = 760.dp)
                    .fillMaxWidth()
                    .minimumInteractiveComponentSize()
                    .testTag("technical_details_toggle"),
            ) {
                Icon(
                    imageVector = if (showTechnicalDetails) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                    contentDescription = "Toggle technical details",
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    if (showTechnicalDetails) {
                        "بستن جزئیات فنی و تله‌متری"
                    } else {
                        "نمایش جزئیات فنی / Technical Details"
                    }
                )
            }
        }

        if (showTechnicalDetails) {
            item {
                AnimatedVisibility(visible = true) {
                    Column(
                        modifier = Modifier.widthIn(max = 760.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        // Active Development Tasks
                        SectionHeader(
                            title = strings.sectionActiveTasks,
                            icon = Icons.Outlined.TaskAlt,
                            origin = ImplementationOrigin.LOCAL_PERSISTED,
                        )
                        AfrinaSurfaceCard(modifier = Modifier.fillMaxWidth()) {
                            uiState.tasks.take(4).forEach { task ->
                                val isDone = task.status == TaskStatus.DONE
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    IconButton(
                                        onClick = { onToggleTask(task) },
                                        modifier = Modifier.testTag("toggle_task_${task.id}"),
                                    ) {
                                        Icon(
                                            imageVector = if (isDone) Icons.Outlined.CheckCircle else Icons.Outlined.RadioButtonUnchecked,
                                            contentDescription = strings.taskDoneToggleDesc,
                                            tint = if (isDone) AfrinaPalette.SageHealthy else MaterialTheme.colorScheme.primary,
                                        )
                                    }
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = if (isFa) task.titleFa else task.title,
                                            style = MaterialTheme.typography.bodyMedium,
                                            textDecoration = if (isDone) TextDecoration.LineThrough else null,
                                            color = if (isDone) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                                        )
                                        Row(
                                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                                            modifier = Modifier.padding(top = 4.dp),
                                        ) {
                                            MonoChip(text = task.priority.name)
                                            task.assignedAgent?.let { MonoChip(text = it.name) }
                                        }
                                    }
                                }
                            }
                        }

                        // Agent Activity
                        SectionHeader(
                            title = strings.sectionAgentActivity,
                            icon = Icons.Outlined.SmartToy,
                            origin = ImplementationOrigin.SIMULATED_PHASE_0,
                            actionLabel = strings.viewAll,
                            onActionClick = onNavigateAgents,
                        )
                        AfrinaSurfaceCard(
                            modifier = Modifier.fillMaxWidth(),
                            highlightColor = AfrinaPalette.TerracottaCopper,
                        ) {
                            uiState.activities.take(3).forEachIndexed { idx, activity ->
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    MonoChip(text = activity.agentRole.name)
                                    Text(
                                        text = activity.timestampLabel,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    text = if (isFa) activity.summaryFa else activity.summaryEn,
                                    style = MaterialTheme.typography.bodyMedium,
                                )
                                if (idx < uiState.activities.take(3).lastIndex) Spacer(Modifier.height(8.dp))
                            }
                        }

                        // Build & Deploy
                        SectionHeader(
                            title = strings.sectionBuildAndDeploy,
                            icon = Icons.Outlined.BuildCircle,
                            origin = ImplementationOrigin.SIMULATED_PHASE_0,
                            actionLabel = strings.viewAll,
                            onActionClick = onNavigatePipelines,
                        )
                        AfrinaSurfaceCard(modifier = Modifier.fillMaxWidth()) {
                            uiState.latestBuilds.firstOrNull()?.let { latestBuild ->
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = "CI: ${latestBuild.projectName}",
                                            style = MaterialTheme.typography.titleSmall,
                                        )
                                        Text(
                                            text = if (isFa) latestBuild.qualitySummaryFa else latestBuild.qualitySummaryEn,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                    StatusPill(
                                        label = pipelineLabel(latestBuild.status, strings),
                                        color = pipelineColor(latestBuild.status),
                                    )
                                }
                            }
                            uiState.githubConnections.firstOrNull()?.let { repo ->
                                Spacer(Modifier.height(8.dp))
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Icon(Icons.Outlined.AccountTree, contentDescription = null)
                                    Text(repo.repoFullName, style = MaterialTheme.typography.labelSmall)
                                    MonoChip(text = "${repo.branch}@${repo.commitSha}")
                                }
                            }
                        }

                        // System Health
                        uiState.systemHealth?.let { health ->
                            SectionHeader(
                                title = strings.sectionSystemHealth,
                                icon = Icons.Outlined.CloudDone,
                                origin = ImplementationOrigin.SIMULATED_PHASE_0,
                            )
                            AfrinaSurfaceCard(modifier = Modifier.fillMaxWidth()) {
                                Text(
                                    text = if (isFa) health.controlPlaneStatusFa else health.controlPlaneStatusEn,
                                    style = MaterialTheme.typography.titleSmall,
                                )
                                Spacer(Modifier.height(8.dp))
                                LinearProgressIndicator(
                                    progress = { health.cpuUsagePercent / 100f },
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }
                        }
                    }
                }
            }
        }

        item { Spacer(Modifier.height(16.dp)) }
    }
}

private fun pipelineLabel(
    status: PipelineStatus,
    strings: com.example.afrina.core.i18n.AfrinaStrings,
): String =
    when (status) {
        PipelineStatus.PASSED -> strings.statusPassed
        PipelineStatus.RUNNING -> strings.statusRunning
        PipelineStatus.FAILED -> strings.statusFailed
        PipelineStatus.QUEUED -> strings.statusQueued
    }
