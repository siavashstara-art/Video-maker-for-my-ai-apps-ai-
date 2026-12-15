package com.afrina.server.store

import com.afrina.server.config.ServerConfig
import com.afrina.server.errors.AuthenticationException
import com.afrina.server.errors.AuthorizationException
import com.afrina.server.errors.ValidationException
import com.afrina.server.models.ApplicationCredentialIssued
import com.afrina.server.models.ApplicationStatus
import com.afrina.server.models.ApplicationSummary
import com.afrina.server.models.AuthTokenResponse
import com.afrina.server.models.BootstrapOwnerRequest
import com.afrina.server.models.BootstrapOwnerResponse
import com.afrina.server.models.CapabilityStatusSummary
import com.afrina.server.models.CapabilityType
import com.afrina.server.models.HealthStatusResponse
import com.afrina.server.models.LoginRequest
import com.afrina.server.models.LogoutResponse
import com.afrina.server.models.RefreshTokenRequest
import com.afrina.server.models.Role
import com.afrina.server.models.UserSummary
import com.afrina.server.security.PasswordHasher
import com.afrina.server.security.SecretRedactor
import com.afrina.server.security.TokenCrypto
import com.afrina.server.uaps.ClientDelegatedGrant
import com.afrina.server.uaps.ConnectSocialAccountRequest
import com.afrina.server.uaps.CreateClientGrantRequest
import com.afrina.server.uaps.CreateSocialContentRequest
import com.afrina.server.uaps.PublishSocialContentRequest
import com.afrina.server.uaps.PublishingMode
import com.afrina.server.uaps.SocialAccountSummary
import com.afrina.server.uaps.SocialAnalyticsSummary
import com.afrina.server.uaps.SocialContentSummary
import com.afrina.server.uaps.SocialPlatform
import com.afrina.server.uaps.SocialPublishState
import com.afrina.server.uaps.SocialWorkflowStage
import com.afrina.server.uaps.UapsAuthorityRole
import com.afrina.server.uaps.UapsAuthorizeDecision
import com.afrina.server.uaps.UapsAuthorizeRequest
import com.afrina.server.uaps.UniversalAuditEntry
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

@Serializable
enum class ExecutionLevel {
    LEVEL_1_READ_ANALYZE,
    LEVEL_2_CONTROLLED_ENGINEERING,
    LEVEL_3_FOUNDER_APPROVAL,
}

@Serializable
data class AccessTokenClaims(
    val sub: String,
    val email: String,
    val role: Role,
    val founderVerified: Boolean,
    val appId: String,
    val jti: String,
    val iatEpochSec: Long,
    val expEpochSec: Long,
    val scopes: List<String>,
)

@Serializable
data class GatewayEvaluationRequest(
    val actionName: String,
    val targetResource: String,
    val level: ExecutionLevel,
    val requiredScope: String,
    val approvalId: String? = null,
    val payloadSummary: String = "",
)

@Serializable
data class GatewayEvaluationResponse(
    val decision: String, // ALLOWED, AWAITING_FOUNDER_APPROVAL, DENIED
    val level: ExecutionLevel,
    val reason: String,
    val approvalId: String? = null,
    val verifiedActorUserId: String? = null,
    val verifiedRole: Role? = null,
)

@Serializable
data class PendingGatewayApproval(
    val approvalId: String,
    val requestedByUserId: String,
    val actionName: String,
    val targetResource: String,
    val requiredScope: String,
    val status: String, // PENDING, APPROVED, REJECTED, CONSUMED
    val createdAtEpochMs: Long,
    val resolvedAtEpochMs: Long? = null,
    val resolvedByUserId: String? = null,
)

@Serializable
data class GatewayAuditRecord(
    val auditId: String,
    val actorUserId: String,
    val actorRole: String,
    val action: String,
    val target: String,
    val outcome: String,
    val timestampEpochMs: Long,
)

@Serializable
data class BackendCapabilityMatrix(
    val founderBootstrapped: Boolean,
    val persistentSigningSecretConfigured: Boolean,
    val geminiKeyConfigured: Boolean,
    val githubTokenConfigured: Boolean,
    val videoProviderConfigured: Boolean,
    val storageBackend: String,
    val activeSessionsCount: Int,
    val revokedTokensCount: Int,
)

private data class StoredUser(
    val userId: String,
    val email: String,
    val displayName: String,
    val role: Role,
    val saltHex: String,
    val passwordHashHex: String,
    val status: String,
    val createdAtEpochMs: Long,
)

private data class StoredRefreshSession(
    val tokenHash: String,
    val userId: String,
    val appId: String,
    val expiresAtEpochMs: Long,
    var revoked: Boolean = false,
)

/**
 * Thread-safe Founder Authentication, 3-Level Policy Enforcement,
 * Token Expiration/Revocation, and Audit Log store for the Ktor Control Plane.
 */
class GatewayBackendStore(
    private val config: ServerConfig,
    private val clockEpochMs: () -> Long = { System.currentTimeMillis() },
) {
    private val json = Json { ignoreUnknownKeys = true }

    private val usersByEmail = ConcurrentHashMap<String, StoredUser>()
    private val usersById = ConcurrentHashMap<String, StoredUser>()
    private val appsById = ConcurrentHashMap<String, ApplicationSummary>()
    private val refreshSessions = ConcurrentHashMap<String, StoredRefreshSession>()
    private val revokedAccessTokenIds = ConcurrentHashMap<String, Long>()
    private val pendingApprovals = ConcurrentHashMap<String, PendingGatewayApproval>()
    private val auditRecords = java.util.Collections.synchronizedList(mutableListOf<GatewayAuditRecord>())
    private val clientGrants = ConcurrentHashMap<String, ClientDelegatedGrant>()
    private val universalAuditEntries = java.util.Collections.synchronizedList(mutableListOf<UniversalAuditEntry>())
    private val socialAccounts = ConcurrentHashMap<String, SocialAccountSummary>()
    private val socialContentItems = ConcurrentHashMap<String, SocialContentSummary>()

    @Volatile
    private var ownerUserId: String? = null

    fun bootstrapOwner(req: BootstrapOwnerRequest): BootstrapOwnerResponse {
        if (ownerUserId != null) {
            throw AuthorizationException("Founder account is already bootstrapped.")
        }
        val expectedSecret = config.ownerBootstrapSecret
        if (expectedSecret != null && req.bootstrapSecret != expectedSecret) {
            throw AuthorizationException("Invalid founder bootstrap secret.")
        }
        validateEmailAndPassword(req.email, req.password)
        if (req.displayName.isBlank()) {
            throw ValidationException("Display name must not be blank.")
        }

        val now = clockEpochMs()
        val userId = "usr-founder-${UUID.randomUUID().toString().take(8)}"
        val salt = PasswordHasher.generateSaltHex()
        val hash = PasswordHasher.hashPassword(req.password, salt)
        val user = StoredUser(
            userId = userId,
            email = req.email.trim().lowercase(),
            displayName = req.displayName.trim(),
            role = Role.OWNER,
            saltHex = salt,
            passwordHashHex = hash,
            status = "ACTIVE",
            createdAtEpochMs = now,
        )
        usersByEmail[user.email] = user
        usersById[user.userId] = user
        ownerUserId = userId

        val appId = "app-founder-core"
        val appSummary = ApplicationSummary(
            appId = appId,
            name = req.defaultAppName.ifBlank { "AFRINA Android Core Client" },
            ownerUserId = userId,
            status = ApplicationStatus.ACTIVE,
            allowedCapabilities = listOf(
                CapabilityType.IMAGE_GENERATION,
                CapabilityType.CLOUD_GENERATIVE_VIDEO,
            ),
            rateLimitPerMinute = config.appRateLimitPerMinute,
            callerUserId = userId,
            callerRole = Role.OWNER,
            createdAtEpochMs = now,
        )
        appsById[appId] = appSummary

        val secret = TokenCrypto.generateOpaqueToken("afsec_")
        appendAudit(
            actorUserId = userId,
            actorRole = Role.OWNER.name,
            action = "FOUNDER_BOOTSTRAPPED",
            target = appId,
            outcome = "OWNER_REGISTERED",
        )

        return BootstrapOwnerResponse(
            owner = user.toSummary(),
            application = appSummary,
            appClientId = "cli_${appId}",
            appClientSecret = secret,
        )
    }

    fun registerStandardUser(email: String, displayName: String, password: String): UserSummary {
        validateEmailAndPassword(email, password)
        val normalized = email.trim().lowercase()
        if (usersByEmail.containsKey(normalized)) {
            throw ValidationException("Email already registered.")
        }
        val now = clockEpochMs()
        val userId = "usr-${UUID.randomUUID().toString().take(8)}"
        val salt = PasswordHasher.generateSaltHex()
        val hash = PasswordHasher.hashPassword(password, salt)
        val user = StoredUser(
            userId = userId,
            email = normalized,
            displayName = displayName.trim().ifBlank { "AFRINA User" },
            role = Role.USER,
            saltHex = salt,
            passwordHashHex = hash,
            status = "ACTIVE",
            createdAtEpochMs = now,
        )
        usersByEmail[normalized] = user
        usersById[userId] = user
        appendAudit(userId, Role.USER.name, "USER_REGISTERED", normalized, "ACTIVE")
        return user.toSummary()
    }

    fun login(req: LoginRequest, appId: String = "app-founder-core"): AuthTokenResponse {
        val user = usersByEmail[req.email.trim().lowercase()]
            ?: throw AuthenticationException("Invalid credentials.")
        if (!PasswordHasher.verifyPassword(req.password, user.saltHex, user.passwordHashHex)) {
            appendAudit(user.userId, user.role.name, "LOGIN_FAILED", user.email, "INVALID_PASSWORD")
            throw AuthenticationException("Invalid credentials.")
        }
        return issueTokenPair(user, appId)
    }

    fun refresh(req: RefreshTokenRequest): AuthTokenResponse {
        val hash = TokenCrypto.sha256Hex(req.refreshToken)
        val session = refreshSessions[hash]
            ?: throw AuthenticationException("Refresh token unrecognized.")
        if (session.revoked) {
            throw AuthenticationException("Refresh session has been revoked.")
        }
        if (clockEpochMs() >= session.expiresAtEpochMs) {
            session.revoked = true
            throw AuthenticationException("Refresh token expired.")
        }
        val user = usersById[session.userId]
            ?: throw AuthenticationException("User not found.")
        session.revoked = true
        return issueTokenPair(user, session.appId)
    }

    fun logout(bearerToken: String?, refreshToken: String?): LogoutResponse {
        var revoked = false
        if (!bearerToken.isNullOrBlank()) {
            val claims = runCatching { verifyAccessToken(bearerToken) }.getOrNull()
            if (claims != null) {
                revokedAccessTokenIds[claims.jti] = claims.expEpochSec * 1000L
                revoked = true
                appendAudit(claims.sub, claims.role.name, "TOKEN_REVOKED", claims.jti, "LOGGED_OUT")
            }
        }
        if (!refreshToken.isNullOrBlank()) {
            val hash = TokenCrypto.sha256Hex(refreshToken)
            refreshSessions[hash]?.let {
                it.revoked = true
                revoked = true
            }
        }
        return LogoutResponse(loggedOut = true, revokedSession = revoked)
    }

    fun verifyAccessToken(rawBearerOrJwt: String): AccessTokenClaims {
        val token = rawBearerOrJwt.removePrefix("Bearer ").trim()
        if (token.isBlank()) throw AuthenticationException("Missing Bearer token.")
        val payloadJson = TokenCrypto.verifyAndExtractPayload(token, config.tokenSigningSecret)
            ?: throw AuthenticationException("Invalid or tampered token signature.")
        val claims = runCatching { json.decodeFromString<AccessTokenClaims>(payloadJson) }.getOrNull()
            ?: throw AuthenticationException("Malformed token claims.")

        val nowSec = clockEpochMs() / 1000L
        if (nowSec >= claims.expEpochSec) {
            throw AuthenticationException("Access token expired.")
        }
        if (revokedAccessTokenIds.containsKey(claims.jti)) {
            throw AuthenticationException("Access token has been revoked.")
        }
        val storedUser = usersById[claims.sub]
            ?: throw AuthenticationException("Token subject no longer exists.")
        // Re-verify role and founder status against authoritative server user store (never trust unverified claims)
        if (storedUser.role != claims.role || (claims.founderVerified && storedUser.role != Role.OWNER)) {
            throw AuthorizationException("Token privilege mismatch.")
        }
        return claims
    }

    fun evaluateGatewayAction(
        claims: AccessTokenClaims,
        request: GatewayEvaluationRequest,
    ): GatewayEvaluationResponse {
        val safeSummary = SecretRedactor.redactText(request.payloadSummary).take(120)
        val hasScope = claims.scopes.contains("*") || claims.scopes.contains(request.requiredScope)
        if (!hasScope) {
            appendAudit(claims.sub, claims.role.name, "GATEWAY_DENIED_SCOPE", request.actionName, "MISSING_${request.requiredScope}")
            return GatewayEvaluationResponse(
                decision = "DENIED",
                level = request.level,
                reason = "Missing required permission scope '${request.requiredScope}'.",
                verifiedActorUserId = claims.sub,
                verifiedRole = claims.role,
            )
        }

        // Only OWNER may trigger Level 2 engineering or Level 3 sensitive actions
        if (request.level != ExecutionLevel.LEVEL_1_READ_ANALYZE && (!claims.founderVerified || claims.role != Role.OWNER)) {
            appendAudit(claims.sub, claims.role.name, "GATEWAY_DENIED_ROLE", request.actionName, "OWNER_REQUIRED")
            return GatewayEvaluationResponse(
                decision = "DENIED",
                level = request.level,
                reason = "Only server-verified OWNER identity can perform Level 2/3 actions.",
                verifiedActorUserId = claims.sub,
                verifiedRole = claims.role,
            )
        }

        if (request.level == ExecutionLevel.LEVEL_3_FOUNDER_APPROVAL) {
            val suppliedApprovalId = request.approvalId?.takeIf { it.isNotBlank() }
            if (suppliedApprovalId == null) {
                val approvalId = "gw-apr-${UUID.randomUUID().toString().take(8)}"
                val pending = PendingGatewayApproval(
                    approvalId = approvalId,
                    requestedByUserId = claims.sub,
                    actionName = request.actionName,
                    targetResource = SecretRedactor.redactText(request.targetResource),
                    requiredScope = request.requiredScope,
                    status = "PENDING",
                    createdAtEpochMs = clockEpochMs(),
                )
                pendingApprovals[approvalId] = pending
                appendAudit(claims.sub, claims.role.name, "LEVEL_3_APPROVAL_REQUIRED", request.actionName, approvalId)
                return GatewayEvaluationResponse(
                    decision = "AWAITING_FOUNDER_APPROVAL",
                    level = request.level,
                    reason = "Sensitive Level-3 operation requires explicit Founder approval ($approvalId).",
                    approvalId = approvalId,
                    verifiedActorUserId = claims.sub,
                    verifiedRole = claims.role,
                )
            }

            val approval = pendingApprovals[suppliedApprovalId]
                ?: throw AuthorizationException("Approval '$suppliedApprovalId' does not exist.")
            if (approval.status != "APPROVED") {
                throw AuthorizationException("Approval '$suppliedApprovalId' is '${approval.status}', not APPROVED.")
            }
            if (approval.actionName != request.actionName) {
                throw AuthorizationException("Approval '$suppliedApprovalId' was issued for '${approval.actionName}', not '${request.actionName}'.")
            }
            pendingApprovals[suppliedApprovalId] = approval.copy(status = "CONSUMED")
            appendAudit(claims.sub, claims.role.name, "LEVEL_3_EXECUTED", request.actionName, "CONSUMED_$suppliedApprovalId")
            return GatewayEvaluationResponse(
                decision = "ALLOWED",
                level = request.level,
                reason = "Verified Founder identity and consumed single-use approval '$suppliedApprovalId'. $safeSummary".trim(),
                approvalId = suppliedApprovalId,
                verifiedActorUserId = claims.sub,
                verifiedRole = claims.role,
            )
        }

        appendAudit(claims.sub, claims.role.name, "GATEWAY_ALLOWED_${request.level.name}", request.actionName, "GRANTED")
        return GatewayEvaluationResponse(
            decision = "ALLOWED",
            level = request.level,
            reason = "Authorized for ${claims.role.name} (${request.level.name}).",
            verifiedActorUserId = claims.sub,
            verifiedRole = claims.role,
        )
    }

    fun resolveApproval(claims: AccessTokenClaims, approvalId: String, approved: Boolean): PendingGatewayApproval {
        if (!claims.founderVerified || claims.role != Role.OWNER) {
            throw AuthorizationException("Only verified OWNER may approve or reject Level-3 requests.")
        }
        val existing = pendingApprovals[approvalId]
            ?: throw ValidationException("Approval '$approvalId' not found.")
        if (existing.status != "PENDING") {
            throw ValidationException("Approval '$approvalId' already resolved (${existing.status}).")
        }
        val updated = existing.copy(
            status = if (approved) "APPROVED" else "REJECTED",
            resolvedAtEpochMs = clockEpochMs(),
            resolvedByUserId = claims.sub,
        )
        pendingApprovals[approvalId] = updated
        appendAudit(claims.sub, claims.role.name, "LEVEL_3_DECISION", approvalId, updated.status)
        return updated
    }

    fun listPendingApprovals(): List<PendingGatewayApproval> =
        pendingApprovals.values.sortedByDescending { it.createdAtEpochMs }

    fun listAuditLogs(limit: Int = 50): List<GatewayAuditRecord> =
        synchronized(auditRecords) {
            auditRecords.take(limit)
        }

    fun healthStatus(): HealthStatusResponse =
        HealthStatusResponse(
            status = "UP",
            readiness = if (ownerUserId != null) "OWNER_BOOTSTRAPPED" else "AWAITING_FOUNDER_BOOTSTRAP",
            databaseConnected = true,
            schemaVersion = 1,
            storageBackend = config.storageMode,
            persistentSigningSecretConfigured = config.persistentSigningSecretConfigured,
            defaultOwnerAutoSpendLimitUsd = 0.0,
            capabilities = listOf(
                CapabilityStatusSummary(
                    capability = CapabilityType.IMAGE_GENERATION,
                    providerId = "gemini-server-proxy",
                    available = !config.geminiApiKey.isNullOrBlank(),
                    reason = if (!config.geminiApiKey.isNullOrBlank()) "Configured on server" else "AFRINA_GEMINI_API_KEY not set",
                ),
                CapabilityStatusSummary(
                    capability = CapabilityType.CLOUD_GENERATIVE_VIDEO,
                    providerId = "vertex-veo-proxy",
                    available = !config.videoProviderUrl.isNullOrBlank() && !config.videoProviderKey.isNullOrBlank(),
                    reason = if (!config.videoProviderUrl.isNullOrBlank()) "Configured on server" else "Video provider env not set",
                ),
            ),
            timestampEpochMs = clockEpochMs(),
        )

    fun capabilityMatrix(): BackendCapabilityMatrix =
        BackendCapabilityMatrix(
            founderBootstrapped = ownerUserId != null,
            persistentSigningSecretConfigured = config.persistentSigningSecretConfigured,
            geminiKeyConfigured = !config.geminiApiKey.isNullOrBlank(),
            githubTokenConfigured = !System.getenv("AFRINA_GITHUB_TOKEN").isNullOrBlank(),
            videoProviderConfigured = !config.videoProviderUrl.isNullOrBlank() && !config.videoProviderKey.isNullOrBlank(),
            storageBackend = config.storageMode,
            activeSessionsCount = refreshSessions.values.count { !it.revoked && it.expiresAtEpochMs > clockEpochMs() },
            revokedTokensCount = revokedAccessTokenIds.size,
        )

    private fun issueTokenPair(user: StoredUser, appId: String): AuthTokenResponse {
        val nowMs = clockEpochMs()
        val nowSec = nowMs / 1000L
        val expSec = nowSec + config.accessTokenTtlSeconds
        val scopes = if (user.role == Role.OWNER) {
            listOf(
                "founder:admin",
                "github:read",
                "github:branch_pr",
                "github:merge_release",
                "engineering:analyze",
                "engineering:patch_isolated",
                "engineering:self_improve",
                "firebase:diagnose",
            )
        } else {
            listOf("engineering:analyze")
        }
        val claims = AccessTokenClaims(
            sub = user.userId,
            email = user.email,
            role = user.role,
            founderVerified = user.role == Role.OWNER,
            appId = appId,
            jti = "jti-${UUID.randomUUID().toString().take(12)}",
            iatEpochSec = nowSec,
            expEpochSec = expSec,
            scopes = scopes,
        )
        val accessToken = TokenCrypto.signJwtLikePayload(json.encodeToString(claims), config.tokenSigningSecret)
        val refreshToken = TokenCrypto.generateOpaqueToken("afrt_")
        val refreshHash = TokenCrypto.sha256Hex(refreshToken)
        refreshSessions[refreshHash] = StoredRefreshSession(
            tokenHash = refreshHash,
            userId = user.userId,
            appId = appId,
            expiresAtEpochMs = nowMs + (config.refreshTokenTtlSeconds * 1000L),
        )
        appendAudit(user.userId, user.role.name, "TOKEN_ISSUED", appId, "EXP_${config.accessTokenTtlSeconds}S")
        return AuthTokenResponse(
            accessToken = accessToken,
            refreshToken = refreshToken,
            expiresInSeconds = config.accessTokenTtlSeconds,
            user = user.toSummary(),
            appId = appId,
        )
    }

    private fun validateEmailAndPassword(email: String, password: String) {
        if (!email.contains("@") || email.trim().length < 5) {
            throw ValidationException("Invalid email format.")
        }
        if (password.length < 10) {
            throw ValidationException("Password must be at least 10 characters.")
        }
    }

    private fun appendAudit(
        actorUserId: String,
        actorRole: String,
        action: String,
        target: String,
        outcome: String,
    ) {
        synchronized(auditRecords) {
            auditRecords.add(
                0,
                GatewayAuditRecord(
                    auditId = "baud-${UUID.randomUUID().toString().take(8)}",
                    actorUserId = actorUserId,
                    actorRole = actorRole,
                    action = action,
                    target = SecretRedactor.redactText(target).take(120),
                    outcome = outcome,
                    timestampEpochMs = clockEpochMs(),
                )
            )
            if (auditRecords.size > 200) {
                auditRecords.removeAt(auditRecords.lastIndex)
            }
        }
    }

    fun grantClientPermission(
        claims: AccessTokenClaims,
        request: CreateClientGrantRequest,
    ): ClientDelegatedGrant {
        if (!claims.founderVerified || claims.role != Role.OWNER) {
            recordUniversalAudit(
                actorId = claims.sub,
                actorRole = authorityRoleFor(claims),
                targetSubject = request.clientId,
                platform = request.platform?.name ?: "UAPS",
                resource = request.resource,
                operation = "UAPS_GRANT_CREATE",
                decision = "DENIED",
                grantedScope = null,
                result = "FOUNDER_AUTHORITY_REQUIRED",
                projectId = request.projectId,
            )
            throw AuthorizationException("Only verified FOUNDER may grant delegated client permissions.")
        }
        val targetClient = usersById[request.clientId]
            ?: throw ValidationException("Target client '${request.clientId}' does not exist.")
        if (targetClient.role == Role.OWNER) {
            throw ValidationException("Founder does not use customer delegated grants.")
        }
        val now = clockEpochMs()
        val grant = ClientDelegatedGrant(
            grantId = "uaps-gr-${UUID.randomUUID().toString().take(8)}",
            clientId = request.clientId,
            connectedAccountId = request.connectedAccountId?.takeIf { it.isNotBlank() },
            platform = request.platform,
            projectId = request.projectId?.takeIf { it.isNotBlank() },
            resource = request.resource.trim().ifBlank { "*" },
            operation = request.operation.trim().ifBlank { "*" },
            scope = request.scope.trim(),
            expiresAtEpochMs = request.ttlSeconds?.let { now + it.coerceAtLeast(1L) * 1000L },
            revoked = false,
            grantedByFounderId = claims.sub,
            createdAtEpochMs = now,
        )
        clientGrants[grant.grantId] = grant
        recordUniversalAudit(
            actorId = claims.sub,
            actorRole = UapsAuthorityRole.FOUNDER,
            targetSubject = request.clientId,
            platform = request.platform?.name ?: "UAPS",
            resource = grant.resource,
            operation = "UAPS_GRANT_CREATE",
            decision = "ALLOWED",
            grantedScope = grant.scope,
            result = grant.grantId,
            projectId = grant.projectId,
        )
        return grant
    }

    fun revokeClientPermission(claims: AccessTokenClaims, grantId: String): ClientDelegatedGrant {
        val existing = clientGrants[grantId]
            ?: throw ValidationException("Grant '$grantId' not found.")
        val isFounder = claims.founderVerified && claims.role == Role.OWNER
        if (!isFounder && existing.clientId != claims.sub) {
            recordUniversalAudit(
                actorId = claims.sub,
                actorRole = authorityRoleFor(claims),
                targetSubject = existing.clientId,
                platform = existing.platform?.name ?: "UAPS",
                resource = existing.resource,
                operation = "UAPS_GRANT_REVOKE",
                decision = "DENIED",
                grantedScope = null,
                result = "CROSS_TENANT_FORBIDDEN",
                projectId = existing.projectId,
            )
            throw AuthorizationException("Cannot revoke another client's permission grant.")
        }
        val updated = existing.copy(revoked = true, revokedAtEpochMs = clockEpochMs())
        clientGrants[grantId] = updated
        recordUniversalAudit(
            actorId = claims.sub,
            actorRole = authorityRoleFor(claims),
            targetSubject = existing.clientId,
            platform = existing.platform?.name ?: "UAPS",
            resource = existing.resource,
            operation = "UAPS_GRANT_REVOKE",
            decision = "ALLOWED",
            grantedScope = existing.scope,
            result = "REVOKED",
            projectId = existing.projectId,
        )
        return updated
    }

    fun listClientGrants(claims: AccessTokenClaims): List<ClientDelegatedGrant> {
        val isFounder = claims.founderVerified && claims.role == Role.OWNER
        return clientGrants.values
            .filter { isFounder || it.clientId == claims.sub }
            .sortedByDescending { it.createdAtEpochMs }
    }

    fun authorizeUniversalAction(
        claims: AccessTokenClaims,
        request: UapsAuthorizeRequest,
    ): UapsAuthorizeDecision {
        val actorRole = authorityRoleFor(claims)
        val now = clockEpochMs()
        val corrId = request.correlationId?.takeIf { it.isNotBlank() } ?: "corr-${UUID.randomUUID().toString().take(8)}"

        if (actorRole == UapsAuthorityRole.FOUNDER && claims.founderVerified) {
            val audit = recordUniversalAudit(
                actorId = claims.sub,
                actorRole = UapsAuthorityRole.FOUNDER,
                targetSubject = request.targetTenantId,
                platform = request.platform,
                resource = request.resource,
                operation = request.operation,
                decision = "ALLOWED",
                grantedScope = request.requiredScope,
                result = "FOUNDER_SUPER_AUTHORITY",
                projectId = request.projectId,
                correlationId = corrId,
            )
            return UapsAuthorizeDecision(
                allowed = true,
                actorId = claims.sub,
                actorRole = actorRole,
                targetTenantId = request.targetTenantId,
                grantedScope = request.requiredScope,
                reason = "Authorized via server-verified FOUNDER super authority.",
                auditId = audit.auditId,
            )
        }

        // Strict cross-tenant isolation for non-founder actors
        if (request.targetTenantId != claims.sub) {
            val audit = recordUniversalAudit(
                actorId = claims.sub,
                actorRole = actorRole,
                targetSubject = request.targetTenantId,
                platform = request.platform,
                resource = request.resource,
                operation = request.operation,
                decision = "DENIED",
                grantedScope = null,
                result = "CROSS_TENANT_ACCESS_BLOCKED",
                projectId = request.projectId,
                correlationId = corrId,
            )
            return UapsAuthorizeDecision(
                allowed = false,
                actorId = claims.sub,
                actorRole = actorRole,
                targetTenantId = request.targetTenantId,
                grantedScope = null,
                reason = "Cross-client access denied: actor '${claims.sub}' cannot access tenant '${request.targetTenantId}'.",
                auditId = audit.auditId,
            )
        }

        // Check client delegated grant matching scope, platform, connected account, project, resource, operation, expiry & revocation
        val matchingGrant = clientGrants.values.firstOrNull { grant ->
            grant.clientId == claims.sub &&
                !grant.revoked &&
                (grant.expiresAtEpochMs == null || now < grant.expiresAtEpochMs) &&
                (grant.platform == null || grant.platform.name.equals(request.platform, ignoreCase = true)) &&
                (grant.connectedAccountId == null || grant.connectedAccountId == request.connectedAccountId) &&
                (grant.projectId == null || grant.projectId == request.projectId) &&
                (grant.resource == "*" || grant.resource == request.resource) &&
                (grant.operation == "*" || grant.operation == request.operation) &&
                (grant.scope == "*" || grant.scope == request.requiredScope)
        }

        if (matchingGrant == null) {
            val audit = recordUniversalAudit(
                actorId = claims.sub,
                actorRole = actorRole,
                targetSubject = request.targetTenantId,
                platform = request.platform,
                resource = request.resource,
                operation = request.operation,
                decision = "DENIED",
                grantedScope = null,
                result = "MISSING_OR_REVOKED_DELEGATED_SCOPE",
                projectId = request.projectId,
                correlationId = corrId,
            )
            return UapsAuthorizeDecision(
                allowed = false,
                actorId = claims.sub,
                actorRole = actorRole,
                targetTenantId = request.targetTenantId,
                grantedScope = null,
                reason = "Client '${claims.sub}' lacks active delegated scope '${request.requiredScope}' for ${request.platform}/${request.resource}/${request.operation}.",
                auditId = audit.auditId,
            )
        }

        val audit = recordUniversalAudit(
            actorId = claims.sub,
            actorRole = actorRole,
            targetSubject = request.targetTenantId,
            platform = request.platform,
            resource = request.resource,
            operation = request.operation,
            decision = "ALLOWED",
            grantedScope = matchingGrant.scope,
            result = "DELEGATED_GRANT_${matchingGrant.grantId}",
            projectId = request.projectId,
            correlationId = corrId,
        )
        return UapsAuthorizeDecision(
            allowed = true,
            actorId = claims.sub,
            actorRole = actorRole,
            targetTenantId = request.targetTenantId,
            grantedScope = matchingGrant.scope,
            grantId = matchingGrant.grantId,
            reason = "Authorized via scoped client grant '${matchingGrant.grantId}'.",
            auditId = audit.auditId,
        )
    }

    fun listUniversalAuditEntries(claims: AccessTokenClaims, limit: Int = 100): List<UniversalAuditEntry> {
        val isFounder = claims.founderVerified && claims.role == Role.OWNER
        return synchronized(universalAuditEntries) {
            universalAuditEntries
                .filter { isFounder || it.actorId == claims.sub || it.targetSubject == claims.sub }
                .take(limit)
                .toList()
        }
    }

    fun connectSocialAccount(
        claims: AccessTokenClaims,
        request: ConnectSocialAccountRequest,
        targetTenantId: String = claims.sub,
    ): SocialAccountSummary {
        val decision = authorizeUniversalAction(
            claims,
            UapsAuthorizeRequest(
                targetTenantId = targetTenantId,
                platform = request.platform.name,
                projectId = request.projectId,
                resource = "social_account",
                operation = "connect",
                requiredScope = "social:${request.platform.name.lowercase()}:manage_account",
            ),
        )
        if (!decision.allowed) throw AuthorizationException(decision.reason)
        if (request.accountHandle.isBlank() || request.externalAccountId.isBlank()) {
            throw ValidationException("Account handle and external account ID are required.")
        }
        val now = clockEpochMs()
        val account = SocialAccountSummary(
            accountId = "soc-acc-${UUID.randomUUID().toString().take(8)}",
            ownerTenantId = targetTenantId,
            platform = request.platform,
            accountHandle = request.accountHandle.trim(),
            displayName = request.displayName.trim().ifBlank { request.accountHandle.trim() },
            externalAccountId = request.externalAccountId.trim(),
            isProfessionalOrChannel = request.isProfessionalOrChannel,
            grantedScopes = request.grantedScopes,
            status = if (request.expiresAtEpochMs != null && request.expiresAtEpochMs <= now) "EXPIRED" else "CONNECTED",
            expiresAtEpochMs = request.expiresAtEpochMs,
            projectId = request.projectId,
            createdAtEpochMs = now,
        )
        socialAccounts[account.accountId] = account
        return account
    }

    fun listSocialAccounts(claims: AccessTokenClaims): List<SocialAccountSummary> {
        val isFounder = claims.founderVerified && claims.role == Role.OWNER
        val now = clockEpochMs()
        return socialAccounts.values
            .filter { isFounder || it.ownerTenantId == claims.sub }
            .map { acc ->
                if (acc.status == "CONNECTED" && acc.expiresAtEpochMs != null && acc.expiresAtEpochMs <= now) {
                    acc.copy(status = "EXPIRED")
                } else {
                    acc
                }
            }
            .sortedByDescending { it.createdAtEpochMs }
    }

    fun revokeSocialAccount(claims: AccessTokenClaims, accountId: String): SocialAccountSummary {
        val existing = socialAccounts[accountId]
            ?: throw ValidationException("Social account '$accountId' not found.")
        val decision = authorizeUniversalAction(
            claims,
            UapsAuthorizeRequest(
                targetTenantId = existing.ownerTenantId,
                platform = existing.platform.name,
                connectedAccountId = accountId,
                projectId = existing.projectId,
                resource = "social_account",
                operation = "revoke",
                requiredScope = "social:${existing.platform.name.lowercase()}:manage_account",
            ),
        )
        if (!decision.allowed) throw AuthorizationException(decision.reason)
        val updated = existing.copy(status = "REVOKED")
        socialAccounts[accountId] = updated
        return updated
    }

    fun createSocialContent(
        claims: AccessTokenClaims,
        request: CreateSocialContentRequest,
        targetTenantId: String = claims.sub,
    ): SocialContentSummary {
        val account = socialAccounts[request.accountId]
            ?: throw ValidationException("Connected account '${request.accountId}' not found.")
        if (account.ownerTenantId != targetTenantId) {
            throw AuthorizationException("Account '${request.accountId}' does not belong to target tenant.")
        }
        if (account.platform != request.platform) {
            throw ValidationException("Account '${request.accountId}' is on ${account.platform}, not ${request.platform}.")
        }
        val requiredScope = when (request.publishingMode) {
            PublishingMode.AUTHORIZED_AUTOMATION -> "social:${request.platform.name.lowercase()}:publish_auto"
            PublishingMode.APPROVAL, PublishingMode.DRAFT -> "social:${request.platform.name.lowercase()}:prepare_content"
        }
        val decision = authorizeUniversalAction(
            claims,
            UapsAuthorizeRequest(
                targetTenantId = targetTenantId,
                platform = request.platform.name,
                connectedAccountId = account.accountId,
                projectId = request.projectId,
                resource = "social_content",
                operation = if (request.publishingMode == PublishingMode.DRAFT) "draft" else "prepare",
                requiredScope = requiredScope,
            ),
        )
        if (!decision.allowed) throw AuthorizationException(decision.reason)

        val now = clockEpochMs()
        val initialState = when (request.publishingMode) {
            PublishingMode.DRAFT -> SocialPublishState.DRAFT
            PublishingMode.APPROVAL -> SocialPublishState.AWAITING_APPROVAL
            PublishingMode.AUTHORIZED_AUTOMATION ->
                if (request.scheduledAtEpochMs != null) SocialPublishState.SCHEDULED else SocialPublishState.APPROVED
        }
        val item = SocialContentSummary(
            itemId = "soc-item-${UUID.randomUUID().toString().take(8)}",
            ownerTenantId = targetTenantId,
            platform = request.platform,
            accountId = account.accountId,
            projectId = request.projectId,
            title = request.title.trim(),
            contentBrief = request.contentBrief.trim(),
            scriptText = request.scriptText.trim(),
            captionText = request.captionText.trim(),
            assetReferences = request.assetReferences,
            publishingMode = request.publishingMode,
            workflowStage = request.workflowStage,
            publishState = initialState,
            scheduledAtEpochMs = request.scheduledAtEpochMs,
            createdAtEpochMs = now,
            updatedAtEpochMs = now,
        )
        socialContentItems[item.itemId] = item
        return item
    }

    fun listSocialContent(claims: AccessTokenClaims): List<SocialContentSummary> {
        val isFounder = claims.founderVerified && claims.role == Role.OWNER
        return socialContentItems.values
            .filter { isFounder || it.ownerTenantId == claims.sub }
            .sortedByDescending { it.createdAtEpochMs }
    }

    fun approveSocialContent(claims: AccessTokenClaims, itemId: String, approved: Boolean): SocialContentSummary {
        val existing = socialContentItems[itemId]
            ?: throw ValidationException("Social content item '$itemId' not found.")
        val decision = authorizeUniversalAction(
            claims,
            UapsAuthorizeRequest(
                targetTenantId = existing.ownerTenantId,
                platform = existing.platform.name,
                connectedAccountId = existing.accountId,
                projectId = existing.projectId,
                resource = "social_content",
                operation = "approve",
                requiredScope = "social:${existing.platform.name.lowercase()}:approve",
            ),
        )
        if (!decision.allowed) throw AuthorizationException(decision.reason)
        val now = clockEpochMs()
        val nextState = when {
            !approved -> SocialPublishState.FAILED
            existing.scheduledAtEpochMs != null -> SocialPublishState.SCHEDULED
            else -> SocialPublishState.APPROVED
        }
        val updated = existing.copy(
            publishState = nextState,
            workflowStage = if (approved) SocialWorkflowStage.APPROVAL else existing.workflowStage,
            approvedByUserId = if (approved) claims.sub else null,
            lastError = if (approved) null else "Rejected by owner.",
            updatedAtEpochMs = now,
        )
        socialContentItems[itemId] = updated
        return updated
    }

    fun publishSocialContent(
        claims: AccessTokenClaims,
        itemId: String,
        req: PublishSocialContentRequest,
    ): SocialContentSummary {
        val existing = socialContentItems[itemId]
            ?: throw ValidationException("Social content item '$itemId' not found.")
        val account = socialAccounts[existing.accountId]
            ?: throw ValidationException("Connected account '${existing.accountId}' not found.")

        val requiredScope = if (existing.publishingMode == PublishingMode.AUTHORIZED_AUTOMATION) {
            "social:${existing.platform.name.lowercase()}:publish_auto"
        } else {
            "social:${existing.platform.name.lowercase()}:publish"
        }
        val decision = authorizeUniversalAction(
            claims,
            UapsAuthorizeRequest(
                targetTenantId = existing.ownerTenantId,
                platform = existing.platform.name,
                connectedAccountId = existing.accountId,
                projectId = existing.projectId,
                resource = "social_content",
                operation = "publish",
                requiredScope = requiredScope,
            ),
        )
        if (!decision.allowed) throw AuthorizationException(decision.reason)

        val now = clockEpochMs()
        if (account.status == "REVOKED" || (account.expiresAtEpochMs != null && account.expiresAtEpochMs <= now)) {
            val failed = existing.copy(
                publishState = SocialPublishState.FAILED,
                lastError = "Account token is revoked or expired.",
                updatedAtEpochMs = now,
            )
            socialContentItems[itemId] = failed
            throw AuthorizationException("Connected account credential is revoked or expired.")
        }

        // Draft mode MUST NEVER auto-publish!
        if (existing.publishingMode == PublishingMode.DRAFT || existing.publishState == SocialPublishState.DRAFT) {
            throw ValidationException("DRAFT content cannot be published until moved out of DRAFT and approved.")
        }
        // Approval mode MUST block publication until approved!
        if (existing.publishingMode == PublishingMode.APPROVAL && existing.approvedByUserId == null) {
            throw AuthorizationException("APPROVAL mode blocks publication until explicit owner approval.")
        }

        // Never mark PUBLISHED without actual verified platform ID (or explicit platform rejection)
        val rejection = req.platformRejectedReason?.takeIf { it.isNotBlank() }
        val verifiedId = req.platformVerifiedResponseId?.takeIf { it.isNotBlank() }
        val updated = if (rejection != null || verifiedId == null) {
            existing.copy(
                publishState = SocialPublishState.FAILED,
                lastError = rejection ?: "Platform API did not confirm publication ID.",
                updatedAtEpochMs = now,
            )
        } else {
            existing.copy(
                publishState = SocialPublishState.PUBLISHED,
                workflowStage = SocialWorkflowStage.PUBLISHING,
                publishedExternalId = verifiedId,
                lastError = null,
                updatedAtEpochMs = now,
            )
        }
        socialContentItems[itemId] = updated
        recordUniversalAudit(
            actorId = claims.sub,
            actorRole = authorityRoleFor(claims),
            targetSubject = existing.ownerTenantId,
            platform = existing.platform.name,
            resource = existing.itemId,
            operation = "PUBLISH_${existing.publishingMode.name}",
            decision = if (updated.publishState == SocialPublishState.PUBLISHED) "ALLOWED" else "FAILED",
            grantedScope = decision.grantedScope,
            result = updated.publishedExternalId ?: (updated.lastError ?: "FAILED"),
            projectId = existing.projectId,
        )
        return updated
    }

    fun socialAnalytics(claims: AccessTokenClaims): SocialAnalyticsSummary {
        val accounts = listSocialAccounts(claims)
        val items = listSocialContent(claims)
        return SocialAnalyticsSummary(
            tenantId = if (claims.founderVerified && claims.role == Role.OWNER) "founder-all" else claims.sub,
            totalAccounts = accounts.size,
            activeAccounts = accounts.count { it.status == "CONNECTED" },
            totalContentItems = items.size,
            draftsCount = items.count { it.publishState == SocialPublishState.DRAFT },
            awaitingApprovalCount = items.count { it.publishState == SocialPublishState.AWAITING_APPROVAL },
            scheduledCount = items.count { it.publishState == SocialPublishState.SCHEDULED },
            publishedCount = items.count { it.publishState == SocialPublishState.PUBLISHED },
            failedCount = items.count { it.publishState == SocialPublishState.FAILED },
        )
    }

    private fun authorityRoleFor(claims: AccessTokenClaims): UapsAuthorityRole =
        when {
            claims.founderVerified && claims.role == Role.OWNER -> UapsAuthorityRole.FOUNDER
            claims.role == Role.SERVICE -> UapsAuthorityRole.SERVICE
            else -> UapsAuthorityRole.CLIENT
        }

    private fun recordUniversalAudit(
        actorId: String,
        actorRole: UapsAuthorityRole,
        targetSubject: String,
        platform: String,
        resource: String,
        operation: String,
        decision: String,
        grantedScope: String?,
        result: String,
        projectId: String?,
        correlationId: String = "corr-${UUID.randomUUID().toString().take(8)}",
    ): UniversalAuditEntry {
        val entry = UniversalAuditEntry(
            auditId = "uaud-${UUID.randomUUID().toString().take(8)}",
            actorId = actorId,
            actorRole = actorRole,
            targetSubject = SecretRedactor.redactText(targetSubject).take(120),
            platform = platform,
            resource = SecretRedactor.redactText(resource).take(120),
            operation = operation,
            authorizationDecision = decision,
            grantedScope = grantedScope,
            executionResult = SecretRedactor.redactText(result).take(160),
            projectId = projectId,
            correlationId = correlationId,
            timestampEpochMs = clockEpochMs(),
        )
        synchronized(universalAuditEntries) {
            universalAuditEntries.add(0, entry)
            if (universalAuditEntries.size > 500) {
                universalAuditEntries.removeAt(universalAuditEntries.lastIndex)
            }
        }
        return entry
    }

    private fun StoredUser.toSummary() = UserSummary(
        userId = userId,
        email = email,
        displayName = displayName,
        role = role,
        status = status,
        createdAtEpochMs = createdAtEpochMs,
    )
}
