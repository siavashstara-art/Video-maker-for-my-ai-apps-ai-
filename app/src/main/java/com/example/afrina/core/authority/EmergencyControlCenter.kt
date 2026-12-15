package com.example.afrina.core.authority

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.UUID

data class EmergencyControlState(
    val globalPublishingPaused: Boolean = false,
    val automatedWorkflowsSuspended: Boolean = false,
    val pausedTenantIds: Set<String> = emptySet(),
    val lastEmergencyEvent: EmergencyStopReport? = null,
)

data class EmergencyStopReport(
    val eventId: String,
    val triggeredByActorId: String,
    val reason: String,
    val cancelledJobIds: List<String>,
    val stoppedSocialItemIds: List<String>,
    val irreversibleItemIds: List<String>,
    val timestampEpochMs: Long,
)

/**
 * AFRINA EMERGENCY CONTROL
 *
 * Preempts all automated workflows across Content Factory, Creative Studios, and Social Hub.
 * - Supports natural-language triggers such as "AFRINA, STOP ALL PUBLISHING".
 * - Preserves completed assets and project history cleanly.
 * - Honestly reports already-completed / external-platform-irreversible tasks.
 */
class EmergencyControlCenter(
    private val uaps: UniversalAuthoritySystem,
    private val clockEpochMs: () -> Long = { System.currentTimeMillis() },
) {
    private val mutex = Mutex()
    private val stateFlow = MutableStateFlow(EmergencyControlState())

    private val publishingSuspendHooks = mutableListOf<suspend (actor: UapsActorContext, targetTenantId: String?, reason: String) -> EmergencyHookOutcome>()
    private val jobCancelHooks = mutableListOf<suspend (actor: UapsActorContext, targetTenantId: String?, reason: String) -> EmergencyHookOutcome>()

    data class EmergencyHookOutcome(
        val cancelledIds: List<String> = emptyList(),
        val stoppedItemIds: List<String> = emptyList(),
        val irreversibleIds: List<String> = emptyList(),
    )

    fun observeState(): StateFlow<EmergencyControlState> = stateFlow.asStateFlow()

    fun currentState(): EmergencyControlState = stateFlow.value

    fun registerPublishingHook(
        hook: suspend (actor: UapsActorContext, targetTenantId: String?, reason: String) -> EmergencyHookOutcome,
    ) {
        synchronized(publishingSuspendHooks) {
            publishingSuspendHooks += hook
        }
    }

    fun registerJobCancellationHook(
        hook: suspend (actor: UapsActorContext, targetTenantId: String?, reason: String) -> EmergencyHookOutcome,
    ) {
        synchronized(jobCancelHooks) {
            jobCancelHooks += hook
        }
    }

    fun isPublishingSuspendedFor(tenantId: String): Boolean {
        val st = stateFlow.value
        return st.globalPublishingPaused || st.automatedWorkflowsSuspended || tenantId in st.pausedTenantIds
    }

    /**
     * Global or tenant-scoped emergency halt ("AFRINA, STOP ALL PUBLISHING").
     * Verified FOUNDER halts system-wide publishing & workflows; CLIENT can halt strictly their own tenant.
     */
    suspend fun stopAllPublishing(
        actor: UapsActorContext,
        targetTenantId: String? = null,
        reason: String = "Founder invoked AFRINA Emergency Control: STOP ALL PUBLISHING",
    ): Result<EmergencyStopReport> {
        val isGlobal = targetTenantId.isNullOrBlank()
        val effectiveTarget = targetTenantId ?: "ALL_TENANTS"
        val decision = uaps.authorize(
            actor = actor,
            request = UapsAuthorizationRequest(
                targetTenantId = if (isGlobal) "founder-primary" else effectiveTarget,
                platform = "EMERGENCY_CONTROL",
                resource = "publishing_automation",
                operation = "stop_all",
                requiredScope = "emergency:stop_all",
                founderOnlyAction = isGlobal,
            ),
        )
        if (decision !is UapsPermissionDecision.Allowed) {
            val msg = (decision as? UapsPermissionDecision.Denied)?.reasonFa
                ?: "دسترسی اجرای توقف اضطراری مسدود شد."
            return Result.failure(SecurityException(msg))
        }

        mutex.withLock {
            val current = stateFlow.value
            stateFlow.value = if (isGlobal) {
                current.copy(
                    globalPublishingPaused = true,
                    automatedWorkflowsSuspended = true,
                )
            } else {
                current.copy(
                    pausedTenantIds = current.pausedTenantIds + effectiveTarget,
                )
            }
        }

        val cancelledJobs = mutableListOf<String>()
        val stoppedItems = mutableListOf<String>()
        val irreversibleItems = mutableListOf<String>()

        val pubHooks = synchronized(publishingSuspendHooks) { publishingSuspendHooks.toList() }
        pubHooks.forEach { hook ->
            val out = hook(actor, if (isGlobal) null else effectiveTarget, reason)
            cancelledJobs += out.cancelledIds
            stoppedItems += out.stoppedItemIds
            irreversibleItems += out.irreversibleIds
        }

        val jHooks = synchronized(jobCancelHooks) { jobCancelHooks.toList() }
        jHooks.forEach { hook ->
            val out = hook(actor, if (isGlobal) null else effectiveTarget, reason)
            cancelledJobs += out.cancelledIds
            stoppedItems += out.stoppedItemIds
            irreversibleItems += out.irreversibleIds
        }

        val report = EmergencyStopReport(
            eventId = "emg-${UUID.randomUUID().toString().take(8)}",
            triggeredByActorId = decision.actorId,
            reason = UapsSecretRedactor.redact(reason),
            cancelledJobIds = cancelledJobs.distinct(),
            stoppedSocialItemIds = stoppedItems.distinct(),
            irreversibleItemIds = irreversibleItems.distinct(),
            timestampEpochMs = clockEpochMs(),
        )
        stateFlow.value = stateFlow.value.copy(lastEmergencyEvent = report)

        uaps.recordExecutionOutcomeAudit(
            actor = actor,
            targetSubject = effectiveTarget,
            platform = "EMERGENCY_CONTROL",
            resource = "all_publishing_and_automation",
            operation = "STOP_ALL_PUBLISHING",
            decision = "EXECUTED",
            grantedScope = decision.grantedScope,
            executionResult = "stopped=${stoppedItems.size},cancelled=${cancelledJobs.size},irreversible=${irreversibleItems.size}",
        )
        return Result.success(report)
    }

    suspend fun resumePublishingWorkflows(
        actor: UapsActorContext,
        targetTenantId: String? = null,
    ): Result<Unit> {
        val isGlobal = targetTenantId.isNullOrBlank()
        val decision = uaps.authorize(
            actor = actor,
            request = UapsAuthorizationRequest(
                targetTenantId = targetTenantId ?: "founder-primary",
                platform = "EMERGENCY_CONTROL",
                resource = "publishing_automation",
                operation = "resume",
                requiredScope = "emergency:resume",
                founderOnlyAction = isGlobal,
            ),
        )
        if (decision !is UapsPermissionDecision.Allowed) {
            return Result.failure(SecurityException((decision as? UapsPermissionDecision.Denied)?.reasonFa ?: "اجازه ازسرگیری صادر نشد."))
        }
        mutex.withLock {
            val current = stateFlow.value
            stateFlow.value = if (isGlobal) {
                current.copy(
                    globalPublishingPaused = false,
                    automatedWorkflowsSuspended = false,
                    pausedTenantIds = emptySet(),
                )
            } else {
                current.copy(pausedTenantIds = current.pausedTenantIds - targetTenantId!!)
            }
        }
        uaps.recordExecutionOutcomeAudit(
            actor = actor,
            targetSubject = targetTenantId ?: "ALL_TENANTS",
            platform = "EMERGENCY_CONTROL",
            resource = "publishing_automation",
            operation = "RESUME",
            decision = "ALLOWED",
            grantedScope = decision.grantedScope,
            executionResult = "RESUMED",
        )
        return Result.success(Unit)
    }
}
