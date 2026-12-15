package com.example.afrina.core.gateway

import com.example.afrina.core.data.local.ApprovalDao
import com.example.afrina.core.data.local.AuditLogDao
import com.example.afrina.core.data.local.AuditLogEntity
import com.example.afrina.core.domain.VaultCryptoManager
import com.example.afrina.core.domain.VaultTransportSecretProvider
import com.example.afrina.core.model.TaskPriority
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.UUID
import javax.crypto.Mac
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Unified FOUNDER AUTHORIZATION & EXECUTION GATEWAY.
 *
 * Security invariants enforced in code:
 * 1. Never trusts an unsigned/client-mutable boolean flag for Founder authority.
 * 2. Requires a valid HMAC-SHA256 signed [FounderSessionToken] bound to either:
 *    - Backend server attestation, OR
 *    - Local device Founder passcode hashed with PBKDF2 & stored inside [AndroidKeystoreVault].
 * 3. Enforces Token Expiration & Revocation on every Gateway evaluation.
 * 4. Enforces 3 execution levels:
 *    - Level 1: Read & Analyze
 *    - Level 2: Controlled Engineering (isolated branch, PR, tests, self-improvement candidate)
 *    - Level 3: Explicit Founder Approval required (merge, release, delete, billing, permission changes)
 * 5. Never writes secrets/tokens into Room or audit logs.
 */
class FounderExecutionGateway(
    private val vaultCryptoManager: VaultCryptoManager,
    private val vaultSecretProvider: VaultTransportSecretProvider,
    private val auditLogDao: AuditLogDao? = null,
    private val approvalDao: ApprovalDao? = null,
    private val clockEpochMs: () -> Long = { System.currentTimeMillis() },
) {
    private val mutex = Mutex()
    private val revokedTokenIds = mutableSetOf<String>()
    private val approvalsById = linkedMapOf<String, GatewayApprovalRecord>()
    private val toolsRegistry = linkedMapOf<String, GatewayToolDescriptor>()

    private val snapshotFlow = MutableStateFlow(
        GatewayStateSnapshot(
            founderPasscodeConfigured = vaultCryptoManager.hasStoredCredential(PASSCODE_HASH_ALIAS),
        )
    )

    // Ephemeral runtime HMAC key seeded from Keystore-encrypted vault or CSPRNG per install
    private val localSigningKey: ByteArray by lazy {
        val existingHex = vaultSecretProvider.readCredentialForAuthorizedTransport(LOCAL_HMAC_KEY_ALIAS)
        if (!existingHex.isNullOrBlank() && existingHex.length >= 64) {
            hexToBytes(existingHex)
        } else {
            val fresh = ByteArray(32).also { SecureRandom().nextBytes(it) }
            vaultCryptoManager.storeEncryptedCredential(LOCAL_HMAC_KEY_ALIAS, fresh.toHex())
            fresh
        }
    }

    fun observeSnapshot(): StateFlow<GatewayStateSnapshot> = snapshotFlow.asStateFlow()

    fun currentSnapshot(): GatewayStateSnapshot = snapshotFlow.value

    suspend fun registerTools(tools: List<GatewayToolDescriptor>) {
        mutex.withLock {
            tools.forEach { toolsRegistry[it.toolId] = it }
            publishLocked()
        }
    }

    suspend fun updateServiceDiagnostics(diagnostics: List<ExternalServiceDiagnostic>) {
        mutex.withLock {
            snapshotFlow.value = snapshotFlow.value.copy(serviceDiagnostics = diagnostics)
        }
    }

    /**
     * Configures a Founder passcode (min 6 chars) stored as PBKDF2-HMAC-SHA256 hash inside AndroidKeystoreVault.
     */
    suspend fun configureFounderPasscode(passcode: String): Result<Unit> {
        if (passcode.trim().length < 6) {
            return Result.failure(IllegalArgumentException("رمز بنیان‌گذار باید حداقل ۶ کاراکتر باشد."))
        }
        val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }.toHex()
        val hash = pbkdf2Hex(passcode.trim(), salt)
        val combined = "$salt:$hash"
        val storeRes = vaultCryptoManager.storeEncryptedCredential(PASSCODE_HASH_ALIAS, combined)
        if (storeRes.isFailure) return storeRes

        mutex.withLock {
            snapshotFlow.value = snapshotFlow.value.copy(
                founderPasscodeConfigured = true,
                lastAuthNoticeFa = "رمز امنیتی بنیان‌گذار در گاوصندوق سخت‌افزاری ذخیره شد.",
            )
        }
        recordAudit("FounderSetup", "FOUNDER_PASSCODE_CONFIGURED", "AndroidKeystoreVault", "STORED_PBKDF2")
        return Result.success(Unit)
    }

    /**
     * Verifies the Founder passcode against Keystore-stored PBKDF2 hash and issues a signed [FounderSessionToken].
     */
    suspend fun authenticateWithFounderPasscode(
        passcode: String,
        displayName: String = "Founder",
        ttlMillis: Long = DEFAULT_SESSION_TTL_MS,
    ): Result<FounderSessionToken> {
        val stored = vaultSecretProvider.readCredentialForAuthorizedTransport(PASSCODE_HASH_ALIAS)
            ?: return Result.failure(IllegalStateException("رمز بنیان‌گذار هنوز تنظیم نشده است."))

        val parts = stored.split(":")
        if (parts.size != 2) {
            return Result.failure(IllegalStateException("ساختار رمز ذخیره‌شده نامعتبر است."))
        }
        val expectedHash = parts[1]
        val actualHash = pbkdf2Hex(passcode.trim(), parts[0])
        val matches = MessageDigest.isEqual(
            expectedHash.toByteArray(StandardCharsets.UTF_8),
            actualHash.toByteArray(StandardCharsets.UTF_8),
        )
        if (!matches) {
            recordAudit("UnverifiedCaller", "FOUNDER_AUTH_FAILED", "LOCAL_KEYSTORE", "INVALID_PASSCODE")
            return Result.failure(SecurityException("رمز بنیان‌گذار نادرست است."))
        }

        val token = issueSignedSessionToken(
            subjectId = "founder-primary",
            displayName = displayName.ifBlank { "Founder" },
            roleLabel = "OWNER",
            authMode = FounderAuthMode.LOCAL_KEYSTORE_ATTESTED,
            scopes = GatewayScopes.ALL_FOUNDER_SCOPES,
            ttlMillis = ttlMillis,
        )
        mutex.withLock {
            snapshotFlow.value = snapshotFlow.value.copy(
                activeSession = token,
                isFounderVerified = true,
                founderPasscodeConfigured = true,
                lastAuthNoticeFa = "هویت بنیان‌گذار به‌صورت رمزنگاری‌شده تأیید شد.",
            )
        }
        recordAudit(token.subjectId, "FOUNDER_SESSION_ISSUED", token.authMode.name, "VERIFIED")
        return Result.success(token)
    }

    /**
     * Attests a pre-verified backend session token (e.g., returned by Control Plane /v1/auth/login)
     * with local Keystore HMAC binding. Rejects blank or expired server tokens.
     */
    suspend fun acceptBackendFounderSession(
        subjectId: String,
        displayName: String,
        roleLabel: String,
        backendAccessToken: String,
        expiresInSeconds: Long,
    ): Result<FounderSessionToken> {
        if (backendAccessToken.isBlank() || roleLabel != "OWNER" || expiresInSeconds <= 0L) {
            return Result.failure(SecurityException("توکن سرور معتبر نیست یا نقش OWNER ندارد."))
        }
        vaultCryptoManager.storeEncryptedCredential(BACKEND_TOKEN_ALIAS, backendAccessToken)
        val token = issueSignedSessionToken(
            subjectId = subjectId,
            displayName = displayName,
            roleLabel = roleLabel,
            authMode = FounderAuthMode.BACKEND_HMAC_SIGNED,
            scopes = GatewayScopes.ALL_FOUNDER_SCOPES,
            ttlMillis = expiresInSeconds * 1000L,
        )
        mutex.withLock {
            snapshotFlow.value = snapshotFlow.value.copy(
                activeSession = token,
                isFounderVerified = true,
                lastAuthNoticeFa = "نشست بنیان‌گذار از طریق سرور مرکزی تأیید شد.",
            )
        }
        recordAudit(subjectId, "BACKEND_FOUNDER_SESSION_BOUND", "OWNER", "VERIFIED")
        return Result.success(token)
    }

    /**
     * Cryptographically verifies that [token] was signed by this Gateway, belongs to OWNER,
     * has not expired, and has not been revoked. Prevents any client-side boolean spoofing!
     */
    suspend fun verifySessionToken(token: FounderSessionToken?): Boolean {
        if (token == null) return false
        if (token.roleLabel != "OWNER") return false
        if (token.authMode == FounderAuthMode.UNAUTHENTICATED) return false
        val now = clockEpochMs()
        if (now >= token.expiresAtEpochMs) {
            mutex.withLock {
                if (snapshotFlow.value.activeSession?.tokenId == token.tokenId) {
                    snapshotFlow.value = snapshotFlow.value.copy(
                        activeSession = null,
                        isFounderVerified = false,
                        lastAuthNoticeFa = "نشست بنیان‌گذار منقضی شده است؛ لطفاً دوباره تأیید هویت کنید.",
                    )
                }
            }
            return false
        }
        val revoked = mutex.withLock { token.tokenId in revokedTokenIds }
        if (revoked) return false

        val expectedSig = signTokenPayload(
            tokenId = token.tokenId,
            subjectId = token.subjectId,
            roleLabel = token.roleLabel,
            authMode = token.authMode,
            scopes = token.scopes,
            issuedAt = token.issuedAtEpochMs,
            expiresAt = token.expiresAtEpochMs,
        )
        return MessageDigest.isEqual(
            expectedSig.toByteArray(StandardCharsets.UTF_8),
            token.signatureHex.toByteArray(StandardCharsets.UTF_8),
        )
    }

    suspend fun revokeActiveSession(reason: String = "Founder revoked active session") {
        val current = mutex.withLock {
            val active = snapshotFlow.value.activeSession
            if (active != null) {
                revokedTokenIds += active.tokenId
            }
            snapshotFlow.value = snapshotFlow.value.copy(
                activeSession = null,
                isFounderVerified = false,
                revokedTokenCount = revokedTokenIds.size,
                lastAuthNoticeFa = "توکن دسترسی ابطال شد ($reason).",
            )
            active
        }
        vaultCryptoManager.deleteCredential(BACKEND_TOKEN_ALIAS)
        if (current != null) {
            recordAudit(current.subjectId, "FOUNDER_TOKEN_REVOKED", current.tokenId, "REVOKED")
        }
    }

    suspend fun revokeTokenById(tokenId: String) {
        mutex.withLock {
            revokedTokenIds += tokenId
            val current = snapshotFlow.value.activeSession
            val clearCurrent = current?.tokenId == tokenId
            snapshotFlow.value = snapshotFlow.value.copy(
                activeSession = if (clearCurrent) null else current,
                isFounderVerified = if (clearCurrent) false else snapshotFlow.value.isFounderVerified,
                revokedTokenCount = revokedTokenIds.size,
            )
        }
        recordAudit("Gateway", "TOKEN_REVOKED", tokenId, "REVOKED")
    }

    /**
     * Evaluates any action against the 3-level policy engine using ONLY cryptographically verified tokens.
     */
    suspend fun evaluateAction(
        request: GatewayActionRequest,
        suppliedToken: FounderSessionToken? = snapshotFlow.value.activeSession,
    ): GatewayExecutionDecision {
        val verified = verifySessionToken(suppliedToken)
        if (!verified || suppliedToken == null) {
            recordAudit("Unverified", "GATEWAY_DENIED_UNAUTH", request.actionName, "NO_VALID_FOUNDER_TOKEN")
            return GatewayExecutionDecision.Denied(
                reasonEn = "Action '${request.actionName}' denied: missing, expired, or unverified Founder session token.",
                reasonFa = "عملیات «${request.actionName}» متوقف شد: توکن تأییدشده بنیان‌گذار وجود ندارد یا منقضی/باطل شده است.",
                requiresFounderLogin = true,
            )
        }

        if (request.requiredScope !in suppliedToken.scopes && GatewayScopes.FOUNDER_ADMIN !in suppliedToken.scopes) {
            recordAudit(suppliedToken.subjectId, "GATEWAY_DENIED_SCOPE", request.actionName, request.requiredScope)
            return GatewayExecutionDecision.Denied(
                reasonEn = "Missing permission scope '${request.requiredScope}'.",
                reasonFa = "دسترسی «${request.requiredScope}» در توکن فعلی فعال نیست.",
            )
        }

        return when (request.level) {
            ExecutionPermissionLevel.LEVEL_1_READ_ANALYZE,
            ExecutionPermissionLevel.LEVEL_2_CONTROLLED_ENGINEERING -> {
                recordAudit(
                    actor = suppliedToken.subjectId,
                    action = "GATEWAY_ALLOW_${request.level.name}",
                    target = request.actionName,
                    outcome = "ALLOWED",
                )
                GatewayExecutionDecision.Allowed(
                    verifiedSubjectId = suppliedToken.subjectId,
                    authMode = suppliedToken.authMode,
                    level = request.level,
                    reasonEn = "Authorized (${request.level.titleEn}) for ${request.actionName}.",
                    reasonFa = "مجاز (${request.level.titleFa}) برای ${request.actionName}.",
                )
            }

            ExecutionPermissionLevel.LEVEL_3_FOUNDER_APPROVAL -> {
                val suppliedApprovalId = request.approvalId?.takeIf { it.isNotBlank() }
                if (suppliedApprovalId == null) {
                    val approval = createPendingApproval(request)
                    recordAudit(
                        actor = suppliedToken.subjectId,
                        action = "LEVEL_3_AWAITING_APPROVAL",
                        target = request.actionName,
                        outcome = approval.approvalId,
                    )
                    GatewayExecutionDecision.AwaitingFounderApproval(
                        approval = approval,
                        reasonEn = "Level-3 sensitive operation '${request.actionName}' halted pending explicit Founder approval (${approval.approvalId}).",
                        reasonFa = "عملیات حساس سطح ۳ («${request.summaryFa.ifBlank { request.actionName }}») تا تأیید صریح بنیان‌گذار متوقف شد.",
                    )
                } else {
                    val consumeRes = mutex.withLock {
                        val existing = approvalsById[suppliedApprovalId]
                        when {
                            existing == null -> "Approval ID '$suppliedApprovalId' not found."
                            existing.status != GatewayApprovalStatus.APPROVED ->
                                "Approval '$suppliedApprovalId' status is ${existing.status}, not APPROVED."
                            existing.actionName != request.actionName ->
                                "Approval '$suppliedApprovalId' mismatch for '${request.actionName}'."
                            else -> {
                                approvalsById[suppliedApprovalId] = existing.copy(
                                    status = GatewayApprovalStatus.CONSUMED,
                                )
                                publishLocked()
                                null
                            }
                        }
                    }
                    if (consumeRes != null) {
                        recordAudit(suppliedToken.subjectId, "LEVEL_3_REJECTED", request.actionName, consumeRes)
                        GatewayExecutionDecision.Denied(
                            reasonEn = consumeRes,
                            reasonFa = "اجرای عملیات سطح ۳ رد شد: $consumeRes",
                        )
                    } else {
                        recordAudit(suppliedToken.subjectId, "LEVEL_3_EXECUTED", request.actionName, "CONSUMED_$suppliedApprovalId")
                        GatewayExecutionDecision.Allowed(
                            verifiedSubjectId = suppliedToken.subjectId,
                            authMode = suppliedToken.authMode,
                            level = request.level,
                            reasonEn = "Level-3 operation authorized using single-use Founder approval '$suppliedApprovalId'.",
                            reasonFa = "عملیات حساس سطح ۳ با تأیید صریح بنیان‌گذار ($suppliedApprovalId) مجاز شد.",
                            consumedApprovalId = suppliedApprovalId,
                        )
                    }
                }
            }
        }
    }

    suspend fun resolveApproval(
        approvalId: String,
        approved: Boolean,
        suppliedToken: FounderSessionToken? = snapshotFlow.value.activeSession,
    ): Result<GatewayApprovalRecord> {
        if (!verifySessionToken(suppliedToken) || suppliedToken == null) {
            return Result.failure(SecurityException("تأیید یا رد درخواست‌های حساس نیازمند نشست تأییدشده بنیان‌گذار است."))
        }
        if (GatewayScopes.GATEWAY_APPROVE !in suppliedToken.scopes) {
            return Result.failure(SecurityException("اسکوپ مجوز تأیید در این نشست وجود ندارد."))
        }

        val updated = mutex.withLock {
            val existing = approvalsById[approvalId]
                ?: return Result.failure(IllegalArgumentException("درخواست تأیید $approvalId یافت نشد."))
            if (existing.status != GatewayApprovalStatus.PENDING) {
                return Result.failure(IllegalStateException("این درخواست قبلاً تعیین تکلیف شده است (${existing.status})."))
            }
            val next = existing.copy(
                status = if (approved) GatewayApprovalStatus.APPROVED else GatewayApprovalStatus.REJECTED,
                resolvedAtEpochMs = clockEpochMs(),
            )
            approvalsById[approvalId] = next
            publishLocked()
            next
        }
        approvalDao?.updateStatus(approvalId, updated.status.name)
        recordAudit(suppliedToken.subjectId, "FOUNDER_APPROVAL_DECISION", approvalId, updated.status.name)
        return Result.success(updated)
    }

    /**
     * Convenience helper for storing external OAuth / PAT credentials strictly in hardware-backed AndroidKeystoreVault.
     */
    suspend fun storeExternalCredential(alias: String, secret: String): Result<Unit> {
        val token = snapshotFlow.value.activeSession
        if (vaultCryptoManager.hasStoredCredential(PASSCODE_HASH_ALIAS) && !verifySessionToken(token)) {
            return Result.failure(SecurityException("برای ذخیره توکن خارجی ابتدا هویت بنیان‌گذار را تأیید کنید."))
        }
        val res = vaultCryptoManager.storeEncryptedCredential(alias, secret.trim())
        if (res.isSuccess) {
            recordAudit("Founder", "VAULT_CREDENTIAL_STORED", alias, "ENCRYPTED_AES_GCM")
        }
        return res
    }

    fun hasExternalCredential(alias: String): Boolean = vaultCryptoManager.hasStoredCredential(alias)

    fun readMaskedCredential(alias: String): String? = vaultCryptoManager.readDecryptedCredentialMasked(alias)

    suspend fun clearExternalCredential(alias: String) {
        vaultCryptoManager.deleteCredential(alias)
        recordAudit("Founder", "VAULT_CREDENTIAL_CLEARED", alias, "DELETED")
    }

    private suspend fun createPendingApproval(request: GatewayActionRequest): GatewayApprovalRecord {
        val approval = GatewayApprovalRecord(
            approvalId = "apr-gw-${UUID.randomUUID().toString().take(8)}",
            actionName = request.actionName,
            targetResource = request.targetResource,
            requiredScope = request.requiredScope,
            summaryEn = request.summaryEn.ifBlank { request.actionName },
            summaryFa = request.summaryFa.ifBlank { request.actionName },
            riskLevel = request.riskLevel,
            status = GatewayApprovalStatus.PENDING,
            createdAtEpochMs = clockEpochMs(),
        )
        mutex.withLock {
            approvalsById[approval.approvalId] = approval
            publishLocked()
        }
        return approval
    }

    private fun issueSignedSessionToken(
        subjectId: String,
        displayName: String,
        roleLabel: String,
        authMode: FounderAuthMode,
        scopes: Set<String>,
        ttlMillis: Long,
    ): FounderSessionToken {
        val tokenId = "fst-${UUID.randomUUID().toString().take(10)}"
        val issued = clockEpochMs()
        val expires = issued + ttlMillis.coerceAtLeast(1_000L)
        val sig = signTokenPayload(tokenId, subjectId, roleLabel, authMode, scopes, issued, expires)
        return FounderSessionToken(
            tokenId = tokenId,
            subjectId = subjectId,
            displayName = displayName,
            roleLabel = roleLabel,
            authMode = authMode,
            scopes = scopes,
            issuedAtEpochMs = issued,
            expiresAtEpochMs = expires,
            signatureHex = sig,
        )
    }

    private fun signTokenPayload(
        tokenId: String,
        subjectId: String,
        roleLabel: String,
        authMode: FounderAuthMode,
        scopes: Set<String>,
        issuedAt: Long,
        expiresAt: Long,
    ): String {
        val canonical = "$tokenId|$subjectId|$roleLabel|${authMode.name}|${scopes.sorted().joinToString(",")}|$issuedAt|$expiresAt"
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(localSigningKey, "HmacSHA256"))
        return mac.doFinal(canonical.toByteArray(StandardCharsets.UTF_8)).toHex()
    }

    private fun publishLocked() {
        snapshotFlow.value = snapshotFlow.value.copy(
            pendingApprovals = approvalsById.values.filter { it.status == GatewayApprovalStatus.PENDING },
            registeredTools = toolsRegistry.values.toList(),
            revokedTokenCount = revokedTokenIds.size,
        )
    }

    private suspend fun recordAudit(actor: String, action: String, target: String, outcome: String) {
        auditLogDao?.insert(
            AuditLogEntity(
                id = "aud-${UUID.randomUUID().toString().take(8)}",
                actor = actor,
                action = action,
                target = target,
                outcome = outcome,
                timestampEpochMs = clockEpochMs(),
            )
        )
    }

    private fun pbkdf2Hex(passcode: String, saltHex: String): String {
        val spec = PBEKeySpec(passcode.toCharArray(), hexToBytes(saltHex), 65_536, 256)
        return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded.toHex()
    }

    private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }

    private fun hexToBytes(hex: String): ByteArray {
        val clean = hex.trim()
        return ByteArray(clean.length / 2) { i ->
            clean.substring(i * 2, i * 2 + 2).toInt(16).toByte()
        }
    }

    companion object {
        const val PASSCODE_HASH_ALIAS = "founder_passcode_pbkdf2"
        const val LOCAL_HMAC_KEY_ALIAS = "founder_gateway_hmac_key"
        const val BACKEND_TOKEN_ALIAS = "founder_backend_access_token"
        const val BACKEND_URL_ALIAS = "founder_control_plane_backend_url"
        const val GITHUB_TOKEN_ALIAS = "github_oauth_or_pat_token"
        const val DEFAULT_SESSION_TTL_MS = 12 * 60 * 60 * 1000L
    }
}
