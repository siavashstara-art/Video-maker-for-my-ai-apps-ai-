package com.example.afrina.feature.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.FactCheck
import androidx.compose.material.icons.outlined.AccountTree
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.Security
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.example.afrina.core.designsystem.AfrinaPalette
import com.example.afrina.core.designsystem.AfrinaSurfaceCard
import com.example.afrina.core.designsystem.MonoChip
import com.example.afrina.core.designsystem.OriginBadge
import com.example.afrina.core.designsystem.SectionHeader
import com.example.afrina.core.designsystem.StatusPill
import com.example.afrina.core.i18n.LocalAfrinaStrings
import com.example.afrina.core.i18n.LocalAppLanguage
import com.example.afrina.core.model.AppLanguage
import com.example.afrina.core.model.ImplementationOrigin
import com.example.afrina.core.model.ThemePreference
import com.example.afrina.feature.dashboard.capabilityColor

@Composable
fun SettingsScreen(
    uiState: SettingsUiState,
    onLanguageSelected: (AppLanguage) -> Unit,
    onThemeSelected: (ThemePreference) -> Unit,
    onSaveCredential: (String) -> Unit,
    onClearCredential: () -> Unit,
    modifier: Modifier = Modifier,
    onSaveGitHubToken: (String) -> Unit = {},
    onClearGitHubToken: () -> Unit = {},
    onConfigureFounderPasscode: (String) -> Unit = {},
    onUnlockFounderSession: (String) -> Unit = {},
    onRevokeFounderSession: () -> Unit = {},
    onRefreshDiagnostics: () -> Unit = {},
    onSaveBackendUrl: (String) -> Unit = {},
    onClearBackendUrl: () -> Unit = {},
    onTestBackendConnection: () -> Unit = {},
) {
    val strings = LocalAfrinaStrings.current
    val isFa = LocalAppLanguage.current == AppLanguage.PERSIAN
    var secretInput by remember { mutableStateOf("") }
    var githubTokenInput by remember { mutableStateOf("") }
    var founderPasscodeInput by remember { mutableStateOf("") }
    var backendUrlInput by remember { mutableStateOf("") }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .testTag("settings_list"),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        // Language & RTL/LTR Toggle
        item {
            SectionHeader(
                title = strings.languageSectionTitle,
                icon = Icons.Outlined.Language,
                origin = ImplementationOrigin.LOCAL_PERSISTED,
            )
        }
        item {
            AfrinaSurfaceCard(modifier = Modifier.widthIn(max = 760.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    FilterChip(
                        selected = uiState.preferences.language == AppLanguage.PERSIAN,
                        onClick = { onLanguageSelected(AppLanguage.PERSIAN) },
                        label = { Text(strings.persianLabel) },
                        modifier = Modifier.testTag("lang_fa_chip"),
                    )
                    FilterChip(
                        selected = uiState.preferences.language == AppLanguage.ENGLISH,
                        onClick = { onLanguageSelected(AppLanguage.ENGLISH) },
                        label = { Text(strings.englishLabel) },
                        modifier = Modifier.testTag("lang_en_chip"),
                    )
                }
            }
        }

        // Theme Preference
        item {
            SectionHeader(
                title = strings.themeSectionTitle,
                icon = Icons.Outlined.Palette,
                origin = ImplementationOrigin.LOCAL_PERSISTED,
            )
        }
        item {
            AfrinaSurfaceCard(modifier = Modifier.widthIn(max = 760.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = uiState.preferences.theme == ThemePreference.DARK,
                        onClick = { onThemeSelected(ThemePreference.DARK) },
                        label = { Text(strings.themeDark) },
                    )
                    FilterChip(
                        selected = uiState.preferences.theme == ThemePreference.LIGHT,
                        onClick = { onThemeSelected(ThemePreference.LIGHT) },
                        label = { Text(strings.themeLight) },
                    )
                    FilterChip(
                        selected = uiState.preferences.theme == ThemePreference.SYSTEM,
                        onClick = { onThemeSelected(ThemePreference.SYSTEM) },
                        label = { Text(strings.themeSystem) },
                    )
                }
            }
        }

        // Founder Gateway Passcode & Session Controls
        item {
            SectionHeader(
                title = if (isFa) "امنیت درگاه بنیان‌گذار (PBKDF2 + HMAC)" else "Founder Gateway Security (PBKDF2 + HMAC)",
                icon = Icons.Outlined.Security,
                origin = ImplementationOrigin.LOCAL_PERSISTED,
            )
        }
        item {
            val gw = uiState.gatewaySnapshot
            AfrinaSurfaceCard(
                modifier = Modifier.widthIn(max = 760.dp),
                highlightColor = if (gw.isFounderVerified) AfrinaPalette.SageHealthy else AfrinaPalette.OchreWarning,
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = if (gw.isFounderVerified) "نشست بنیان‌گذار تأییدشده (OWNER)" else "نشست تأیید نشده",
                        style = MaterialTheme.typography.titleSmall,
                    )
                    StatusPill(
                        label = if (gw.founderPasscodeConfigured) "رمز تنظیم‌شده" else "بدون رمز",
                        color = if (gw.founderPasscodeConfigured) AfrinaPalette.SageHealthy else AfrinaPalette.OchreWarning,
                    )
                }
                uiState.lastSecurityFeedbackFa?.let { fb ->
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = fb,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = founderPasscodeInput,
                    onValueChange = { founderPasscodeInput = it },
                    label = {
                        Text(
                            if (gw.founderPasscodeConfigured) {
                                "ورود رمز بنیان‌گذار برای امضای نشست"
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
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = {
                            if (gw.founderPasscodeConfigured) {
                                onUnlockFounderSession(founderPasscodeInput)
                            } else {
                                onConfigureFounderPasscode(founderPasscodeInput)
                            }
                            founderPasscodeInput = ""
                        },
                        enabled = founderPasscodeInput.trim().length >= 6,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("founder_passcode_save_btn"),
                    ) {
                        Text(if (gw.founderPasscodeConfigured) "تأیید هویت" else "ذخیره رمز امنیتی")
                    }
                    if (gw.isFounderVerified) {
                        OutlinedButton(
                            onClick = onRevokeFounderSession,
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("founder_revoke_btn"),
                        ) {
                            Text("ابطال توکن نشست")
                        }
                    }
                }
            }
        }

        // GitHub Token Vault (Keystore AES-GCM)
        item {
            SectionHeader(
                title = if (isFa) "اتصال واقعی گیت‌هاب (توکن رمزنگاری‌شده)" else "GitHub REST Token Vault",
                icon = Icons.Outlined.AccountTree,
                origin = ImplementationOrigin.LOCAL_PERSISTED,
            )
        }
        item {
            AfrinaSurfaceCard(
                modifier = Modifier.widthIn(max = 760.dp),
                highlightColor = if (uiState.maskedGitHubToken != null) AfrinaPalette.SageHealthy else AfrinaPalette.BronzeSimulated,
            ) {
                Text(
                    text = "توکن گیت‌هاب فقط داخل AndroidKeystoreVault رمزنگاری می‌شود و هرگز در کد، Room یا گزارش ممیزی ذخیره نمی‌شود.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                uiState.maskedGitHubToken?.let { masked ->
                    Spacer(Modifier.height(8.dp))
                    StatusPill(
                        label = "GitHub PAT Encrypted: $masked",
                        color = AfrinaPalette.SageHealthy,
                        mono = true,
                    )
                }
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = githubTokenInput,
                    onValueChange = { githubTokenInput = it },
                    label = { Text("GitHub Personal Access Token (ghp_... / github_pat_...)") },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("github_vault_input"),
                )
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(
                        onClick = {
                            onSaveGitHubToken(githubTokenInput)
                            githubTokenInput = ""
                        },
                        enabled = githubTokenInput.isNotBlank(),
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("github_vault_save_btn"),
                    ) {
                        Text(strings.saveEncrypted)
                    }
                    if (uiState.maskedGitHubToken != null) {
                        OutlinedButton(
                            onClick = onClearGitHubToken,
                            modifier = Modifier.minimumInteractiveComponentSize(),
                        ) {
                            Text(strings.clearCredential)
                        }
                    }
                }
            }
        }

        // Keystore Encrypted Vault (Control Plane Token)
        item {
            SectionHeader(
                title = strings.vaultSectionTitle,
                icon = Icons.Outlined.Key,
                origin = ImplementationOrigin.LOCAL_PERSISTED,
            )
        }
        item {
            AfrinaSurfaceCard(
                modifier = Modifier.widthIn(max = 760.dp),
                highlightColor = if (uiState.hardwareVaultReady) AfrinaPalette.SageHealthy else AfrinaPalette.OchreWarning,
            ) {
                Text(
                    text = strings.vaultReadyText,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(8.dp))
                uiState.maskedStoredToken?.let { masked ->
                    StatusPill(
                        label = "AES-GCM Stored: $masked",
                        color = AfrinaPalette.SageHealthy,
                        mono = true,
                    )
                    Spacer(Modifier.height(8.dp))
                }
                OutlinedTextField(
                    value = secretInput,
                    onValueChange = { secretInput = it },
                    label = { Text(strings.vaultInputHint) },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("vault_secret_input"),
                )
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(
                        onClick = {
                            onSaveCredential(secretInput)
                            secretInput = ""
                        },
                        enabled = secretInput.isNotBlank(),
                        modifier = Modifier.testTag("vault_save_btn"),
                    ) {
                        Text(strings.saveEncrypted)
                    }
                    if (uiState.maskedStoredToken != null) {
                        OutlinedButton(onClick = onClearCredential) {
                            Text(strings.clearCredential)
                        }
                    }
                }
            }
        }

        // Control-Plane Backend URL (:backend Ktor Server)
        item {
            SectionHeader(
                title = if (isFa) "سرور مرکزی Control-Plane (:backend)" else "Control-Plane Backend URL",
                icon = Icons.Outlined.Security,
                origin = ImplementationOrigin.LOCAL_PERSISTED,
            )
        }
        item {
            AfrinaSurfaceCard(
                modifier = Modifier.widthIn(max = 760.dp),
                highlightColor = if (uiState.configuredBackendUrl.isNotBlank()) AfrinaPalette.SageHealthy else AfrinaPalette.BronzeSimulated,
            ) {
                Text(
                    text = "در صورت استقرار ماژول :backend روی VPS لینوکس، نشانی HTTPS آن را برای همگام‌سازی ابری وارد و بررسی کنید.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (uiState.configuredBackendUrl.isNotBlank()) {
                    Spacer(Modifier.height(6.dp))
                    StatusPill(
                        label = "Backend Configured",
                        color = AfrinaPalette.SageHealthy,
                    )
                }
                uiState.backendHealthSummaryFa?.let { summary ->
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = summary,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = backendUrlInput,
                    onValueChange = { backendUrlInput = it },
                    label = { Text("https://api.yourdomain.com یا http://10.0.2.2:8080") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("backend_url_input"),
                )
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = {
                            onSaveBackendUrl(backendUrlInput)
                            backendUrlInput = ""
                        },
                        enabled = backendUrlInput.isNotBlank(),
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("backend_url_save_btn"),
                    ) {
                        Text("ذخیره و تست اتصال")
                    }
                    if (uiState.configuredBackendUrl.isNotBlank()) {
                        OutlinedButton(
                            onClick = onTestBackendConnection,
                            modifier = Modifier.minimumInteractiveComponentSize(),
                        ) {
                            Text("تست سلامت")
                        }
                        OutlinedButton(
                            onClick = onClearBackendUrl,
                            modifier = Modifier.minimumInteractiveComponentSize(),
                        ) {
                            Text("حذف")
                        }
                    }
                }
            }
        }

        // Live Service Truth Diagnostics Matrix
        item {
            SectionHeader(
                title = if (isFa) "تشخیص صادقانه سرویس‌های ابری و دستگاه" else strings.capabilityMatrixTitle,
                icon = Icons.AutoMirrored.Outlined.FactCheck,
                actionLabel = if (isFa) "بروزرسانی" else "Refresh",
                onActionClick = onRefreshDiagnostics,
            )
        }
        item {
            AfrinaSurfaceCard(
                modifier = Modifier
                    .widthIn(max = 760.dp)
                    .testTag("service_diagnostics_card"),
            ) {
                if (uiState.serviceDiagnostics.isEmpty()) {
                    Text(
                        text = "تشخیص زنده سرویس‌ها بارگذاری نشده است.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                } else {
                    uiState.serviceDiagnostics.forEachIndexed { idx, diag ->
                        Column(modifier = Modifier.fillMaxWidth()) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = if (isFa) diag.service.displayNameFa else diag.service.displayNameEn,
                                    style = MaterialTheme.typography.titleSmall,
                                    modifier = Modifier.weight(1f),
                                )
                                StatusPill(
                                    label = diag.status.labelFa,
                                    color = capabilityColor(diag.status),
                                )
                            }
                            Spacer(Modifier.height(2.dp))
                            Text(
                                text = diag.evidenceFa,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            val actionReq = if (isFa) diag.founderActionRequiredFa else diag.founderActionRequiredEn
                            if (!actionReq.isNullOrBlank()) {
                                Text(
                                    text = if (isFa) "قدم بعدی: $actionReq" else "Next step: $actionReq",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                            }
                        }
                        if (idx < uiState.serviceDiagnostics.lastIndex) Spacer(Modifier.height(10.dp))
                    }
                }
            }
        }

        // Security Audit Log
        item {
            SectionHeader(
                title = strings.auditTrailTitle,
                icon = Icons.Outlined.History,
                origin = ImplementationOrigin.LOCAL_PERSISTED,
            )
        }
        items(uiState.auditLogs.take(10), key = { it.id }) { log ->
            AfrinaSurfaceCard(modifier = Modifier.widthIn(max = 760.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    MonoChip(text = log.action)
                    MonoChip(text = log.outcome)
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "${log.actor} -> ${log.target}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}
