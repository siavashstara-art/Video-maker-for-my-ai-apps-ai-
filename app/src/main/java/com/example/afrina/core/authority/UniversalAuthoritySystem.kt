package com.example.afrina.core.authority

import com.example.afrina.core.data.local.AuditLogDao
import com.example.afrina.core.data.local.AuditLogEntity
import com.example.afrina.core.data.local.UapsAuditDao
import com.example.afrina.core.data.local.UapsAuditEntity
import com.example.afrina.core.data.local.UapsClientGrantDao
import com.example.afrina.core.data.local.UapsClientGrantEntity
import com.example.afrina.core.gateway.ExecutionPermissionLevel
import com.example.afrina.core.gateway.FounderExecutionGateway
import com.example.afrina.core.gateway.FounderSessionToken
import com.example.afrina.core.gateway.GatewayActionRequest
import com.example.afrina.core.gateway.GatewayExecutionDecision
import com.example.afrina.core.gateway.GatewayScopes
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.UUID

/**
 * AFRINA UNIVERSAL AUTHORITY & PERMISSION SYSTEM (UAPS).
 *
 * Central identity, role, delegated-permission, tenant-isolation, and tamper-evident
 * audit enforcement hub shared across AFRINA AI CORE, Creative Studios, GitHub,
 * Shared Memory, Agents, and AFRINA Social Hub.
 */
class UniversalAuthoritySystem(
    private val gateway: FounderExecutionGateway,
    private val grantDao: UapsClientGrantDao? = null,
    private val uapsAuditDao: UapsAuditDao? = null,
    private val legacyAuditDao: AuditLogDao? = null,
    private val clockEpochMs: () -> Long = { System.currentTimeMillis() },
) {
    private val mutex = Mutex()
    private val inMemoryGrants = linkedMapOf<String, ClientDelegatedGrant>()
    private val inMemoryAudits = mutableListOf<UniversalAuditRecord>()
    private var lastAuditHashHex: String = GENESIS_HASH

    private val grantsFlow = MutableStateFlow<List<ClientDelegatedGrant>>(emptyList())
    private val auditsFlow = MutableStateFlow<List<UniversalAuditRecord>>(emptyList())

    suspend fun hydrateFromDatabase() {
        val grants = grantDao?.getAll().orEmpty().map { it.toDomain() }
        val audits = uapsAuditDao?.getRecentOrdered().orEmpty().map { it.toDomain() }
        mutex.withLock {
            inMemoryGrants.clear()
            grants.forEach { inMemoryGrants[it.grantId] = it }
            inMemoryAudits.clear()
            inMemoryAudits.addAll(audits)
            lastAuditHashHex = audits.firstOrNull()?.entryHashHex ?: GENESIS_HASH
            grantsFlow.value = grants
            auditsFlow.value = audits
        }
    }

    fun observeClientGrants(): Flow<List<ClientDelegatedGrant>> =
        grantDao?.observeAll()?.map { list -> list.map { it.toDomain() } } ?: grantsFlow.asStateFlow()

    fun observeUniversalAudits(): Flow<List<UniversalAuditRecord>> =
        uapsAuditDao?.observeRecent()?.map { list -> list.map { it.toDomain() } } ?: auditsFlow.asStateFlow()

    fun currentAuditsSnapshot(): List<UniversalAuditRecord> = auditsFlow.value

    /**
     * Convenience helper for building an authenticated [UapsActorContext.FounderActor]
     * anchored strictly in the live cryptographic gateway session (never a spoofable flag).
     */
    fun currentFounderActor(): UapsActorContext.FounderActor =
        UapsActorContext.FounderActor(sessionToken = gateway.currentSnapshot().activeSession)

    /**
     * Central authorization entry point enforced by all AFRINA engines and repositories.
     */
    suspend fun authorize(
        actor: UapsActorContext,
        request: UapsAuthorizationRequest,
    ): UapsPermissionDecision {
        val corrId = request.correlationId?.takeIf { it.isNotBlank() }
            ?: "corr-${UUID.randomUUID().toString().take(8)}"
        val now = clockEpochMs()

        when (actor) {
            is UapsActorContext.FounderActor -> {
                val verified = gateway.verifySessionToken(actor.sessionToken)
                if (!verified || actor.sessionToken == null) {
                    val audit = appendTamperEvidentAudit(
                        actorId = actor.actorId,
                        actorRole = UapsAuthorityRole.FOUNDER,
                        targetSubject = request.targetTenantId,
                        platform = request.platform,
                        resource = request.resource,
                        operation = request.operation,
                        decision = "DENIED",
                        grantedScope = null,
                        result = "UNAUTHENTICATED_OR_EXPIRED_FOUNDER_SESSION",
                        projectId = request.projectId,
                        correlationId = corrId,
                    )
                    return UapsPermissionDecision.Denied(
                        actorId = actor.actorId,
                        actorRole = UapsAuthorityRole.FOUNDER,
                        auditId = audit.auditId,
                        reasonEn = "Unauthenticated or expired Founder session for ${request.platform}/${request.resource}.",
                        reasonFa = "نشست بنیان‌گذار تأیید نشده یا منقضی شده است.",
                        requiresAuthentication = true,
                    )
                }

                // Respect Level 3 Founder confirmation gate for sensitive/destructive actions
                if (request.permissionLevel == ExecutionPermissionLevel.LEVEL_3_FOUNDER_APPROVAL) {
                    val gwDecision = gateway.evaluateAction(
                        request = GatewayActionRequest(
                            actionName = "${request.platform.lowercase()}.${request.resource}.${request.operation}",
                            targetResource = request.connectedAccountId ?: request.targetTenantId,
                            level = ExecutionPermissionLevel.LEVEL_3_FOUNDER_APPROVAL,
                            requiredScope = GatewayScopes.FOUNDER_ADMIN,
                            approvalId = request.approvalId,
                            summaryEn = request.summaryEn.ifBlank { "${request.platform} ${request.operation}" },
                            summaryFa = request.summaryFa.ifBlank { "${request.platform} / ${request.operation}" },
                        ),
                        suppliedToken = actor.sessionToken,
                    )
                    when (gwDecision) {
                        is GatewayExecutionDecision.AwaitingFounderApproval -> {
                            val audit = appendTamperEvidentAudit(
                                actorId = actor.sessionToken.subjectId,
                                actorRole = UapsAuthorityRole.FOUNDER,
                                targetSubject = request.targetTenantId,
                                platform = request.platform,
                                resource = request.resource,
                                operation = request.operation,
                                decision = "AWAITING_FOUNDER_APPROVAL",
                                grantedScope = request.requiredScope,
                                result = gwDecision.approval.approvalId,
                                projectId = request.projectId,
                                correlationId = corrId,
                            )
                            return UapsPermissionDecision.AwaitingFounderApproval(
                                approvalId = gwDecision.approval.approvalId,
                                auditId = audit.auditId,
                                grantedScope = request.requiredScope,
                                reasonEn = gwDecision.reasonEn,
                                reasonFa = gwDecision.reasonFa,
                            )
                        }

                        is GatewayExecutionDecision.Denied -> {
                            val audit = appendTamperEvidentAudit(
                                actorId = actor.sessionToken.subjectId,
                                actorRole = UapsAuthorityRole.FOUNDER,
                                targetSubject = request.targetTenantId,
                                platform = request.platform,
                                resource = request.resource,
                                operation = request.operation,
                                decision = "DENIED",
                                grantedScope = null,
                                result = gwDecision.reasonEn,
                                projectId = request.projectId,
                                correlationId = corrId,
                            )
                            return UapsPermissionDecision.Denied(
                                actorId = actor.sessionToken.subjectId,
                                actorRole = UapsAuthorityRole.FOUNDER,
                                auditId = audit.auditId,
                                reasonEn = gwDecision.reasonEn,
                                reasonFa = gwDecision.reasonFa,
                            )
                        }

                        is GatewayExecutionDecision.Allowed -> Unit
                    }
                }

                // Founder super authority: full internal access across modules, tenants, and studios
                val audit = appendTamperEvidentAudit(
                    actorId = actor.sessionToken.subjectId,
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
                return UapsPermissionDecision.Allowed(
                    actorId = actor.sessionToken.subjectId,
                    actorRole = UapsAuthorityRole.FOUNDER,
                    targetTenantId = request.targetTenantId,
                    grantedScope = request.requiredScope,
                    auditId = audit.auditId,
                    reasonEn = "Authorized under verified FOUNDER super authority.",
                    reasonFa = "مجاز با اختیارات کامل بنیان‌گذار.",
                )
            }

            is UapsActorContext.ClientActor -> {
                if (!actor.authenticated || actor.clientId.isBlank() ||
                    (actor.tokenExpiresAtEpochMs != null && now >= actor.tokenExpiresAtEpochMs)
                ) {
                    val audit = appendTamperEvidentAudit(
                        actorId = actor.clientId.ifBlank { "anonymous-client" },
                        actorRole = UapsAuthorityRole.CLIENT,
                        targetSubject = request.targetTenantId,
                        platform = request.platform,
                        resource = request.resource,
                        operation = request.operation,
                        decision = "DENIED",
                        grantedScope = null,
                        result = "UNAUTHENTICATED_OR_EXPIRED_CLIENT",
                        projectId = request.projectId,
                        correlationId = corrId,
                    )
                    return UapsPermissionDecision.Denied(
                        actorId = actor.actorId,
                        actorRole = UapsAuthorityRole.CLIENT,
                        auditId = audit.auditId,
                        reasonEn = "Client session is missing or expired.",
                        reasonFa = "نشست مشتری معتبر نیست یا منقضی شده است.",
                        requiresAuthentication = true,
                    )
                }

                if (request.founderOnlyAction || request.permissionLevel == ExecutionPermissionLevel.LEVEL_3_FOUNDER_APPROVAL) {
                    val audit = appendTamperEvidentAudit(
                        actorId = actor.clientId,
                        actorRole = UapsAuthorityRole.CLIENT,
                        targetSubject = request.targetTenantId,
                        platform = request.platform,
                        resource = request.resource,
                        operation = request.operation,
                        decision = "DENIED",
                        grantedScope = null,
                        result = "CLIENT_BLOCKED_FROM_FOUNDER_ACTION",
                        projectId = request.projectId,
                        correlationId = corrId,
                    )
                    return UapsPermissionDecision.Denied(
                        actorId = actor.clientId,
                        actorRole = UapsAuthorityRole.CLIENT,
                        auditId = audit.auditId,
                        reasonEn = "Client actor cannot execute Founder-level action '${request.operation}'.",
                        reasonFa = "کاربر مشتری اجازه اجرای عملیات سطح بنیان‌گذار را ندارد.",
                    )
                }

                // Multi-tenant isolation: Client A can NEVER access Client B or Master Founder tenant
                if (actor.clientId != request.targetTenantId) {
                    val audit = appendTamperEvidentAudit(
                        actorId = actor.clientId,
                        actorRole = UapsAuthorityRole.CLIENT,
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
                    return UapsPermissionDecision.Denied(
                        actorId = actor.clientId,
                        actorRole = UapsAuthorityRole.CLIENT,
                        auditId = audit.auditId,
                        reasonEn = "Tenant isolation violation: client '${actor.clientId}' cannot access '${request.targetTenantId}'.",
                        reasonFa = "ایزولاسیون مشتری: دسترسی بین فضای کاری دو مشتری مسدود شد.",
                    )
                }

                val grant = findMatchingActiveGrant(
                    clientId = actor.clientId,
                    platform = request.platform,
                    connectedAccountId = request.connectedAccountId,
                    projectId = request.projectId,
                    resource = request.resource,
                    operation = request.operation,
                    requiredScope = request.requiredScope,
                    nowEpochMs = now,
                )

                if (grant == null) {
                    val audit = appendTamperEvidentAudit(
                        actorId = actor.clientId,
                        actorRole = UapsAuthorityRole.CLIENT,
                        targetSubject = request.targetTenantId,
                        platform = request.platform,
                        resource = request.resource,
                        operation = request.operation,
                        decision = "DENIED",
                        grantedScope = null,
                        result = "NO_ACTIVE_SCOPED_GRANT",
                        projectId = request.projectId,
                        correlationId = corrId,
                    )
                    return UapsPermissionDecision.Denied(
                        actorId = actor.clientId,
                        actorRole = UapsAuthorityRole.CLIENT,
                        auditId = audit.auditId,
                        reasonEn = "Client '${actor.clientId}' lacks active scoped permission '${request.requiredScope}' for ${request.platform}/${request.resource}/${request.operation}.",
                        reasonFa = "مجوز فعال و هم‌حوزه برای انجام این عملیات روی ${request.platform} وجود ندارد یا ابطال/منقضی شده است.",
                    )
                }

                val audit = appendTamperEvidentAudit(
                    actorId = actor.clientId,
                    actorRole = UapsAuthorityRole.CLIENT,
                    targetSubject = request.targetTenantId,
                    platform = request.platform,
                    resource = request.resource,
                    operation = request.operation,
                    decision = "ALLOWED",
                    grantedScope = grant.scope,
                    result = "GRANT_${grant.grantId}",
                    projectId = request.projectId,
                    correlationId = corrId,
                )
                return UapsPermissionDecision.Allowed(
                    actorId = actor.clientId,
                    actorRole = UapsAuthorityRole.CLIENT,
                    targetTenantId = request.targetTenantId,
                    grantedScope = grant.scope,
                    grantId = grant.grantId,
                    auditId = audit.auditId,
                    reasonEn = "Authorized via scoped client grant '${grant.grantId}'.",
                    reasonFa = "مجاز از طریق دسترسی محدود مشتری (${grant.grantId}).",
                )
            }

            is UapsActorContext.ServiceWorkerActor -> {
                if (request.founderOnlyAction || request.permissionLevel == ExecutionPermissionLevel.LEVEL_3_FOUNDER_APPROVAL) {
                    val audit = appendTamperEvidentAudit(
                        actorId = actor.serviceId,
                        actorRole = UapsAuthorityRole.SERVICE,
                        targetSubject = request.targetTenantId,
                        platform = request.platform,
                        resource = request.resource,
                        operation = request.operation,
                        decision = "DENIED",
                        grantedScope = null,
                        result = "SERVICE_ESCALATION_BLOCKED",
                        projectId = request.projectId,
                        correlationId = corrId,
                    )
                    return UapsPermissionDecision.Denied(
                        actorId = actor.serviceId,
                        actorRole = UapsAuthorityRole.SERVICE,
                        auditId = audit.auditId,
                        reasonEn = "Service worker '${actor.serviceId}' cannot escalate to Founder-level action.",
                        reasonFa = "سرویس پس‌زمینه نمی‌تواند بدون تأیید مستقیم بنیان‌گذار عملیات حساس اجرا کند.",
                    )
                }
                if (actor.actingTenantId != request.targetTenantId) {
                    val audit = appendTamperEvidentAudit(
                        actorId = actor.serviceId,
                        actorRole = UapsAuthorityRole.SERVICE,
                        targetSubject = request.targetTenantId,
                        platform = request.platform,
                        resource = request.resource,
                        operation = request.operation,
                        decision = "DENIED",
                        grantedScope = null,
                        result = "SERVICE_CROSS_TENANT_BLOCKED",
                        projectId = request.projectId,
                        correlationId = corrId,
                    )
                    return UapsPermissionDecision.Denied(
                        actorId = actor.serviceId,
                        actorRole = UapsAuthorityRole.SERVICE,
                        auditId = audit.auditId,
                        reasonEn = "Service worker bound to '${actor.actingTenantId}' cannot touch '${request.targetTenantId}'.",
                        reasonFa = "ایزولاسیون سرویس نقض شد.",
                    )
                }
                // Service workers acting for Founder must carry verified FounderSessionToken; acting for a client must hold an active grant
                val founderVerified = actor.founderSessionToken != null && gateway.verifySessionToken(actor.founderSessionToken)
                val grant = if (!founderVerified) {
                    findMatchingActiveGrant(
                        clientId = actor.actingTenantId,
                        platform = request.platform,
                        connectedAccountId = request.connectedAccountId,
                        projectId = request.projectId,
                        resource = request.resource,
                        operation = request.operation,
                        requiredScope = request.requiredScope,
                        nowEpochMs = now,
                    )?.takeIf { actor.delegateGrantId == null || it.grantId == actor.delegateGrantId }
                } else null

                if (!founderVerified && grant == null) {
                    val audit = appendTamperEvidentAudit(
                        actorId = actor.serviceId,
                        actorRole = UapsAuthorityRole.SERVICE,
                        targetSubject = request.targetTenantId,
                        platform = request.platform,
                        resource = request.resource,
                        operation = request.operation,
                        decision = "DENIED",
                        grantedScope = null,
                        result = "SERVICE_UNVERIFIED_DELEGATION",
                        projectId = request.projectId,
                        correlationId = corrId,
                    )
                    return UapsPermissionDecision.Denied(
                        actorId = actor.serviceId,
                        actorRole = UapsAuthorityRole.SERVICE,
                        auditId = audit.auditId,
                        reasonEn = "Service delegation lacks verified Founder session or active client grant.",
                        reasonFa = "واگذاری سرویس فاقد نشست معتبر یا مجوز فعال است.",
                    )
                }
                val scope = grant?.scope ?: request.requiredScope
                val audit = appendTamperEvidentAudit(
                    actorId = actor.serviceId,
                    actorRole = UapsAuthorityRole.SERVICE,
                    targetSubject = request.targetTenantId,
                    platform = request.platform,
                    resource = request.resource,
                    operation = request.operation,
                    decision = "ALLOWED",
                    grantedScope = scope,
                    result = if (founderVerified) "SERVICE_ON_FOUNDER_BEHALF" else "SERVICE_ON_GRANT_${grant?.grantId}",
                    projectId = request.projectId,
                    correlationId = corrId,
                )
                return UapsPermissionDecision.Allowed(
                    actorId = actor.serviceId,
                    actorRole = UapsAuthorityRole.SERVICE,
                    targetTenantId = request.targetTenantId,
                    grantedScope = scope,
                    grantId = grant?.grantId,
                    auditId = audit.auditId,
                    reasonEn = "Authorized delegated service execution.",
                    reasonFa = "اجرای سرویس مجاز با اعتبارسنجی مرکزی انجام شد.",
                )
            }
        }
    }

    /**
     * Grants a narrow, revocable, expirable permission to a specific Client.
     * Strictly requires a verified [UapsActorContext.FounderActor].
     */
    suspend fun grantClientPermission(
        actor: UapsActorContext,
        clientId: String,
        platform: SocialPlatform? = null,
        connectedAccountId: String? = null,
        projectId: String? = null,
        resource: String = "*",
        operation: String = "*",
        scope: String,
        ttlMillis: Long? = 30L * 24L * 3600L * 1000L,
    ): Result<ClientDelegatedGrant> {
        val founderActor = actor as? UapsActorContext.FounderActor
        if (founderActor == null || !gateway.verifySessionToken(founderActor.sessionToken)) {
            appendTamperEvidentAudit(
                actorId = actor.actorId,
                actorRole = actor.role,
                targetSubject = clientId,
                platform = platform?.name ?: "UAPS",
                resource = resource,
                operation = "GRANT_PERMISSION",
                decision = "DENIED",
                grantedScope = null,
                result = "FOUNDER_AUTHORITY_REQUIRED",
                projectId = projectId,
            )
            return Result.failure(SecurityException("فقط بنیان‌گذار تأییدشده می‌تواند مجوز مشتری صادر کند."))
        }
        if (clientId.isBlank() || scope.isBlank()) {
            return Result.failure(IllegalArgumentException("شناسه مشتری و اسکوپ مجوز الزامی است."))
        }
        val now = clockEpochMs()
        val grant = ClientDelegatedGrant(
            grantId = "uaps-gr-${UUID.randomUUID().toString().take(8)}",
            clientId = clientId.trim(),
            connectedAccountId = connectedAccountId?.takeIf { it.isNotBlank() },
            platform = platform,
            projectId = projectId?.takeIf { it.isNotBlank() },
            resource = resource.trim().ifBlank { "*" },
            operation = operation.trim().ifBlank { "*" },
            scope = scope.trim(),
            expiresAtEpochMs = ttlMillis?.let { now + it.coerceAtLeast(1_000L) },
            revoked = false,
            grantedByFounderId = founderActor.sessionToken?.subjectId ?: "founder",
            createdAtEpochMs = now,
        )
        val entity = grant.toEntity()
        grantDao?.upsert(entity)
        mutex.withLock {
            inMemoryGrants[grant.grantId] = grant
            grantsFlow.value = inMemoryGrants.values.sortedByDescending { it.createdAtEpochMs }
        }
        appendTamperEvidentAudit(
            actorId = grant.grantedByFounderId,
            actorRole = UapsAuthorityRole.FOUNDER,
            targetSubject = grant.clientId,
            platform = platform?.name ?: "UAPS",
            resource = grant.resource,
            operation = "GRANT_PERMISSION",
            decision = "ALLOWED",
            grantedScope = grant.scope,
            result = grant.grantId,
            projectId = grant.projectId,
        )
        return Result.success(grant)
    }

    /**
     * Immediately revokes a delegated client permission (Founder or the owning Client itself).
     */
    suspend fun revokeClientPermission(
        actor: UapsActorContext,
        grantId: String,
    ): Result<ClientDelegatedGrant> {
        val existing = mutex.withLock { inMemoryGrants[grantId] }
            ?: grantDao?.getById(grantId)?.toDomain()
            ?: return Result.failure(IllegalArgumentException("مجوز $grantId یافت نشد."))

        val allowedToRevoke = when (actor) {
            is UapsActorContext.FounderActor -> gateway.verifySessionToken(actor.sessionToken)
            is UapsActorContext.ClientActor -> actor.authenticated && actor.clientId == existing.clientId
            is UapsActorContext.ServiceWorkerActor -> false
        }
        if (!allowedToRevoke) {
            appendTamperEvidentAudit(
                actorId = actor.actorId,
                actorRole = actor.role,
                targetSubject = existing.clientId,
                platform = existing.platform?.name ?: "UAPS",
                resource = existing.resource,
                operation = "REVOKE_PERMISSION",
                decision = "DENIED",
                grantedScope = null,
                result = "FORBIDDEN_REVOKE",
                projectId = existing.projectId,
            )
            return Result.failure(SecurityException("اجازه ابطال این مجوز برای این هویت وجود ندارد."))
        }

        val now = clockEpochMs()
        val updated = existing.copy(revoked = true, revokedAtEpochMs = now)
        grantDao?.upsert(updated.toEntity())
        mutex.withLock {
            inMemoryGrants[grantId] = updated
            grantsFlow.value = inMemoryGrants.values.sortedByDescending { it.createdAtEpochMs }
        }
        appendTamperEvidentAudit(
            actorId = actor.actorId,
            actorRole = actor.role,
            targetSubject = updated.clientId,
            platform = updated.platform?.name ?: "UAPS",
            resource = updated.resource,
            operation = "REVOKE_PERMISSION",
            decision = "ALLOWED",
            grantedScope = updated.scope,
            result = "REVOKED_IMMEDIATELY",
            projectId = updated.projectId,
        )
        return Result.success(updated)
    }

    /**
     * Enforces multi-tenant read isolation (Founder sees all; Client sees strictly own tenant records).
     */
    suspend fun requireTenantIsolation(
        actor: UapsActorContext,
        targetTenantId: String,
        resource: String,
    ): Boolean {
        return when (actor) {
            is UapsActorContext.FounderActor -> gateway.verifySessionToken(actor.sessionToken)
            is UapsActorContext.ClientActor -> actor.authenticated && actor.clientId == targetTenantId
            is UapsActorContext.ServiceWorkerActor -> actor.actingTenantId == targetTenantId
        }.also { allowed ->
            if (!allowed) {
                appendTamperEvidentAudit(
                    actorId = actor.actorId,
                    actorRole = actor.role,
                    targetSubject = targetTenantId,
                    platform = "TENANT_ISOLATION",
                    resource = resource,
                    operation = "READ",
                    decision = "DENIED",
                    grantedScope = null,
                    result = "ISOLATION_ENFORCED",
                    projectId = null,
                )
            }
        }
    }

    /**
     * Verifies cryptographic hash chain continuity across recorded universal audit logs.
     */
    suspend fun verifyAuditChainIntegrity(): Boolean = mutex.withLock {
        val chronological = inMemoryAudits.asReversed()
        var expectedPrev = GENESIS_HASH
        for (entry in chronological) {
            if (entry.previousHashHex != expectedPrev) return@withLock false
            val recomputed = computeAuditHash(
                previousHashHex = entry.previousHashHex,
                auditId = entry.auditId,
                actorId = entry.actorId,
                actorRole = entry.actorRole,
                targetSubject = entry.targetSubject,
                platform = entry.platform,
                resource = entry.resource,
                operation = entry.operation,
                decision = entry.authorizationDecision,
                grantedScope = entry.grantedScope,
                executionResult = entry.executionResult,
                projectId = entry.projectId,
                correlationId = entry.correlationId,
                timestampEpochMs = entry.timestampEpochMs,
            )
            if (recomputed != entry.entryHashHex) return@withLock false
            expectedPrev = entry.entryHashHex
        }
        true
    }

    suspend fun recordExecutionOutcomeAudit(
        actor: UapsActorContext,
        targetSubject: String,
        platform: String,
        resource: String,
        operation: String,
        decision: String,
        grantedScope: String?,
        executionResult: String,
        projectId: String? = null,
        correlationId: String? = null,
    ): UniversalAuditRecord = appendTamperEvidentAudit(
        actorId = actor.actorId,
        actorRole = actor.role,
        targetSubject = targetSubject,
        platform = platform,
        resource = resource,
        operation = operation,
        decision = decision,
        grantedScope = grantedScope,
        result = executionResult,
        projectId = projectId,
        correlationId = correlationId ?: "corr-${UUID.randomUUID().toString().take(8)}",
    )

    private suspend fun findMatchingActiveGrant(
        clientId: String,
        platform: String,
        connectedAccountId: String?,
        projectId: String?,
        resource: String,
        operation: String,
        requiredScope: String,
        nowEpochMs: Long,
    ): ClientDelegatedGrant? {
        val candidates = mutex.withLock {
            if (inMemoryGrants.isEmpty() && grantDao != null) {
                grantDao.getForClient(clientId).forEach { inMemoryGrants[it.grantId] = it.toDomain() }
            }
            inMemoryGrants.values.toList()
        }
        return candidates.firstOrNull { grant ->
            grant.clientId == clientId &&
                !grant.revoked &&
                (grant.expiresAtEpochMs == null || nowEpochMs < grant.expiresAtEpochMs) &&
                (grant.platform == null || grant.platform.name.equals(platform, ignoreCase = true)) &&
                (grant.connectedAccountId == null || grant.connectedAccountId == connectedAccountId) &&
                (grant.projectId == null || grant.projectId == projectId) &&
                (grant.resource == "*" || grant.resource == resource) &&
                (grant.operation == "*" || grant.operation == operation) &&
                (grant.scope == "*" || grant.scope == requiredScope)
        }
    }

    private suspend fun appendTamperEvidentAudit(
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
    ): UniversalAuditRecord {
        val safeTarget = UapsSecretRedactor.redact(targetSubject).take(120)
        val safeResource = UapsSecretRedactor.redact(resource).take(120)
        val safeResult = UapsSecretRedactor.redact(result).take(180)
        val safeActor = UapsSecretRedactor.redact(actorId).take(80)
        val now = clockEpochMs()
        val auditId = "uaud-${UUID.randomUUID().toString().take(8)}"

        val record = mutex.withLock {
            val prev = lastAuditHashHex
            val hash = computeAuditHash(
                previousHashHex = prev,
                auditId = auditId,
                actorId = safeActor,
                actorRole = actorRole,
                targetSubject = safeTarget,
                platform = platform,
                resource = safeResource,
                operation = operation,
                decision = decision,
                grantedScope = grantedScope,
                executionResult = safeResult,
                projectId = projectId,
                correlationId = correlationId,
                timestampEpochMs = now,
            )
            val entry = UniversalAuditRecord(
                auditId = auditId,
                actorId = safeActor,
                actorRole = actorRole,
                targetSubject = safeTarget,
                platform = platform,
                resource = safeResource,
                operation = operation,
                authorizationDecision = decision,
                grantedScope = grantedScope,
                executionResult = safeResult,
                projectId = projectId,
                correlationId = correlationId,
                timestampEpochMs = now,
                previousHashHex = prev,
                entryHashHex = hash,
            )
            lastAuditHashHex = hash
            inMemoryAudits.add(0, entry)
            if (inMemoryAudits.size > 500) {
                inMemoryAudits.removeAt(inMemoryAudits.lastIndex)
            }
            auditsFlow.value = inMemoryAudits.toList()
            entry
        }

        uapsAuditDao?.insert(record.toEntity())
        legacyAuditDao?.insert(
            AuditLogEntity(
                id = "aud-${record.auditId}",
                actor = "${record.actorRole.name}:${record.actorId}",
                action = "${record.platform}.${record.operation}",
                target = "${record.targetSubject}/${record.resource}",
                outcome = "${record.authorizationDecision}:${record.executionResult}".take(120),
                timestampEpochMs = record.timestampEpochMs,
            )
        )
        return record
    }

    private fun computeAuditHash(
        previousHashHex: String,
        auditId: String,
        actorId: String,
        actorRole: UapsAuthorityRole,
        targetSubject: String,
        platform: String,
        resource: String,
        operation: String,
        decision: String,
        grantedScope: String?,
        executionResult: String,
        projectId: String?,
        correlationId: String,
        timestampEpochMs: Long,
    ): String {
        val payload = listOf(
            previousHashHex,
            auditId,
            actorId,
            actorRole.name,
            targetSubject,
            platform,
            resource,
            operation,
            decision,
            grantedScope.orEmpty(),
            executionResult,
            projectId.orEmpty(),
            correlationId,
            timestampEpochMs.toString(),
        ).joinToString("|")
        val digest = MessageDigest.getInstance("SHA-256").digest(payload.toByteArray(StandardCharsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }

    private fun ClientDelegatedGrant.toEntity() = UapsClientGrantEntity(
        grantId = grantId,
        clientId = clientId,
        connectedAccountId = connectedAccountId,
        platform = platform?.name,
        projectId = projectId,
        resource = resource,
        operation = operation,
        scope = scope,
        expiresAtEpochMs = expiresAtEpochMs,
        revoked = revoked,
        grantedByFounderId = grantedByFounderId,
        createdAtEpochMs = createdAtEpochMs,
        revokedAtEpochMs = revokedAtEpochMs,
    )

    private fun UapsClientGrantEntity.toDomain() = ClientDelegatedGrant(
        grantId = grantId,
        clientId = clientId,
        connectedAccountId = connectedAccountId,
        platform = platform?.let { runCatching { SocialPlatform.valueOf(it) }.getOrNull() },
        projectId = projectId,
        resource = resource,
        operation = operation,
        scope = scope,
        expiresAtEpochMs = expiresAtEpochMs,
        revoked = revoked,
        grantedByFounderId = grantedByFounderId,
        createdAtEpochMs = createdAtEpochMs,
        revokedAtEpochMs = revokedAtEpochMs,
    )

    private fun UniversalAuditRecord.toEntity() = UapsAuditEntity(
        auditId = auditId,
        actorId = actorId,
        actorRole = actorRole.name,
        targetSubject = targetSubject,
        platform = platform,
        resource = resource,
        operation = operation,
        authorizationDecision = authorizationDecision,
        grantedScope = grantedScope,
        executionResult = executionResult,
        projectId = projectId,
        correlationId = correlationId,
        timestampEpochMs = timestampEpochMs,
        previousHashHex = previousHashHex,
        entryHashHex = entryHashHex,
    )

    private fun UapsAuditEntity.toDomain() = UniversalAuditRecord(
        auditId = auditId,
        actorId = actorId,
        actorRole = runCatching { UapsAuthorityRole.valueOf(actorRole) }.getOrDefault(UapsAuthorityRole.CLIENT),
        targetSubject = targetSubject,
        platform = platform,
        resource = resource,
        operation = operation,
        authorizationDecision = authorizationDecision,
        grantedScope = grantedScope,
        executionResult = executionResult,
        projectId = projectId,
        correlationId = correlationId,
        timestampEpochMs = timestampEpochMs,
        previousHashHex = previousHashHex,
        entryHashHex = entryHashHex,
    )

    companion object {
        private const val GENESIS_HASH = "0000000000000000000000000000000000000000000000000000000000000000"
    }
}
