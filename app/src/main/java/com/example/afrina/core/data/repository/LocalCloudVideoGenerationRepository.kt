package com.example.afrina.core.data.repository

import android.content.Context
import android.net.Uri
import androidx.core.content.FileProvider
import androidx.room.withTransaction
import com.example.afrina.core.ai.PersonaAiRouter
import com.example.afrina.core.cloudvideo.CloudVideoAspectRatio
import com.example.afrina.core.cloudvideo.CloudVideoBackendTransport
import com.example.afrina.core.cloudvideo.CloudVideoCostBreakdown
import com.example.afrina.core.cloudvideo.CloudVideoExecutionMode
import com.example.afrina.core.cloudvideo.CloudVideoLimits
import com.example.afrina.core.cloudvideo.CloudVideoMode
import com.example.afrina.core.cloudvideo.CloudVideoOutputMetadata
import com.example.afrina.core.cloudvideo.CloudVideoProviderException
import com.example.afrina.core.cloudvideo.CloudVideoResolution
import com.example.afrina.core.cloudvideo.PreparedKtorCloudVideoTransport
import com.example.afrina.core.cloudvideo.ProviderOperationPollState
import com.example.afrina.core.cloudvideo.VideoGenerationJob
import com.example.afrina.core.cloudvideo.VideoGenerationPort
import com.example.afrina.core.cloudvideo.VideoGenerationProvider
import com.example.afrina.core.cloudvideo.VideoGenerationRequest
import com.example.afrina.core.cloudvideo.VideoGenerationStatus
import com.example.afrina.core.data.local.AfrinaDatabase
import com.example.afrina.core.data.local.AiUsageLedgerEntity
import com.example.afrina.core.data.local.AuditLogEntity
import com.example.afrina.core.data.local.CloudVideoGenerationJobEntity
import com.example.afrina.core.data.local.PaidInferenceApprovalEntity
import com.example.afrina.core.domain.CloudVideoGenerationRepository
import com.example.afrina.core.domain.CloudVideoSubmitOutcome
import com.example.afrina.core.model.AfrinaPersona
import com.example.afrina.core.model.AiModality
import com.example.afrina.core.model.ApprovalStatus
import com.example.afrina.core.model.DataClassification
import com.example.afrina.core.model.OwnerSpendingPolicy
import com.example.afrina.core.model.TaskComplexity
import com.example.afrina.core.model.UsageCostCategory
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Persistent asynchronous repository for Cloud Generative Video (Script 4).
 * Enforces:
 * - Owner $0.00 default spend gate & single-use PaidInferenceApprovalEntity execution claims
 * - DataClassification privacy restrictions (never logging sensitive prompts)
 * - Idempotency / duplicate submission prevention
 * - Bounded transient retries & timeout enforcement
 * - Restart recovery of non-terminal Room jobs using persisted providerJobId
 * - Strict MP4 verification before marking COMPLETED
 */
class LocalCloudVideoGenerationRepository(
    private val context: Context,
    private val db: AfrinaDatabase,
    private val personaAiRouter: PersonaAiRouter,
    private val videoPort: VideoGenerationPort,
    private val backendTransport: CloudVideoBackendTransport = PreparedKtorCloudVideoTransport(),
    private val workerDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val outputRootDir: File = File(context.filesDir, "afrina_cloud_videos"),
    private val tempWorkingRootDir: File = File(context.cacheDir, "afrina_cloud_video_tmp"),
    private val pollIntervalMs: Long = videoPort.activeProvider().capabilities.pollIntervalMs,
    private val pollTimeoutMs: Long = videoPort.activeProvider().capabilities.maxPollTimeoutMs,
    private val maxRetries: Int = CloudVideoLimits.DEFAULT_MAX_RETRIES,
    private val autoRecoverOnInit: Boolean = true,
    private val uriBuilder: (Context, File) -> Uri = { ctx, file ->
        runCatching {
            FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", file)
        }.getOrElse { Uri.fromFile(file) }
    },
) : CloudVideoGenerationRepository {

    private val repoScope = CoroutineScope(SupervisorJob() + workerDispatcher)
    private val activeJobs = ConcurrentHashMap<String, RunningVideoHandle>()
    private val submitMutex = Mutex()
    private val generationSemaphore = Semaphore(permits = 2)
    private val spendingPolicyState = MutableStateFlow(personaAiRouter.spendingPolicy())

    private data class RunningVideoHandle(
        val cancelledFlag: AtomicBoolean,
        val approvalId: String?,
        val coroutineJob: Job,
    )

    init {
        if (autoRecoverOnInit) {
            repoScope.launch {
                runCatching { recoverInterruptedJobs() }
            }
        }
    }

    override fun providerMetadata(): VideoGenerationProvider = videoPort.activeProvider()

    override fun transportMetadata(): CloudVideoBackendTransport = backendTransport

    override fun observeSpendingPolicy(): Flow<OwnerSpendingPolicy> =
        spendingPolicyState.asStateFlow()

    override fun observeJobs(): Flow<List<VideoGenerationJob>> =
        db.cloudVideoGenerationJobDao().observeAll().map { entities ->
            entities.map { it.toDomain() }
        }

    override fun estimateCost(request: VideoGenerationRequest): CloudVideoCostBreakdown =
        videoPort.estimateCost(request)

    override suspend fun submitCloudVideoJob(request: VideoGenerationRequest): Result<CloudVideoSubmitOutcome> {
        val validated = videoPort.validate(request).getOrElse { err ->
            db.auditLogDao().insert(
                AuditLogEntity(
                    id = "aud-${UUID.randomUUID().toString().take(8)}",
                    actor = "CloudVideoStudio:${request.persona.name}",
                    action = "CLOUD_VIDEO_VALIDATION_REJECTED",
                    target = request.modelId,
                    outcome = err.message?.take(80) ?: "INVALID_VIDEO_REQUEST",
                    timestampEpochMs = System.currentTimeMillis(),
                )
            )
            return Result.failure(err)
        }

        // Enforce DataClassification privacy gate before any external cloud transmission
        if (validated.dataClassification.isSensitiveOwnerData && !validated.explicitSensitiveDataAuthorized) {
            db.auditLogDao().insert(
                AuditLogEntity(
                    id = "aud-${UUID.randomUUID().toString().take(8)}",
                    actor = "CloudVideoStudio:${validated.persona.name}",
                    action = "CLOUD_VIDEO_PRIVACY_EXTERNAL_BLOCKED",
                    target = "classification=${validated.dataClassification.name};provider=${providerMetadata().providerId}",
                    outcome = "REJECTED_UNAUTH_SENSITIVE_DATA",
                    timestampEpochMs = System.currentTimeMillis(),
                )
            )
            return Result.failure(
                IllegalStateException(
                    "Sensitive ${validated.dataClassification.name} video prompt blocked from external cloud providers. Authorize external transmission explicitly or choose PUBLIC_OR_SYNTHETIC / PROJECT_CODE."
                )
            )
        }

        val hasExplicitIdempotency = validated.idempotencyKey.isNotBlank()
        val resolvedIdempotencyKey = if (hasExplicitIdempotency) {
            validated.idempotencyKey.trim()
        } else {
            derivePayloadIdempotencyKey(validated)
        }

        return submitMutex.withLock {
            val reusable = db.cloudVideoGenerationJobDao().findReusableByIdempotencyKey(resolvedIdempotencyKey)
            if (reusable != null) {
                val parsedStatus = runCatching { VideoGenerationStatus.valueOf(reusable.status) }
                    .getOrDefault(VideoGenerationStatus.FAILED)
                val shouldDeduplicate = hasExplicitIdempotency || !parsedStatus.isTerminal
                if (shouldDeduplicate) {
                    return@withLock Result.success(
                        CloudVideoSubmitOutcome(
                            jobId = reusable.jobId,
                            requiresBudgetApproval = reusable.awaitingBudgetApproval,
                            estimatedCostUsd = reusable.estimatedCostUsd,
                            approvalId = reusable.approvalId,
                            deduplicated = true,
                        )
                    )
                }
            }

            if (!outputRootDir.exists()) outputRootDir.mkdirs()
            if (!tempWorkingRootDir.exists()) tempWorkingRootDir.mkdirs()

            val jobId = validated.jobId.ifBlank { "cvid-${UUID.randomUUID().toString().take(8)}" }
            val safeTitle = buildSafeJobTitle(validated)
            val provider = providerMetadata()
            val cost = videoPort.estimateCost(validated)
            val policy = personaAiRouter.spendingPolicy()
            spendingPolicyState.value = policy

            val preApprovedGrantId = validated.explicitBudgetApprovalId?.takeIf { it.isNotBlank() }
            if (preApprovedGrantId != null) {
                val approval = db.paidInferenceApprovalDao().getById(preApprovedGrantId)
                if (approval == null ||
                    approval.status != ApprovalStatus.APPROVED.name ||
                    approval.isExecuted ||
                    approval.targetProviderId != provider.providerId ||
                    approval.targetModelId != validated.modelId ||
                    cost.estimatedCostUsd > approval.estimatedCostUsd + COST_EPSILON
                ) {
                    return@withLock Result.failure(
                        IllegalStateException(
                            "Provided budget approval '$preApprovedGrantId' is missing, unapproved, consumed, or insufficient."
                        )
                    )
                }
                val now = System.currentTimeMillis()
                val claimed = db.paidInferenceApprovalDao().claimForExecution(
                    proposalId = preApprovedGrantId,
                    expectedStatus = ApprovalStatus.APPROVED.name,
                    executingStatus = ApprovalStatus.EXECUTING.name,
                    updatedAt = now,
                )
                if (claimed != 1) {
                    return@withLock Result.failure(
                        IllegalStateException("Could not claim budget approval '$preApprovedGrantId'.")
                    )
                }
                requireTransition(VideoGenerationStatus.CREATED, VideoGenerationStatus.APPROVED)
                requireTransition(VideoGenerationStatus.APPROVED, VideoGenerationStatus.SUBMITTED)
                val entity = createJobEntity(
                    jobId = jobId,
                    idempotencyKey = resolvedIdempotencyKey,
                    safeTitle = safeTitle,
                    request = validated,
                    provider = provider,
                    cost = cost,
                    status = VideoGenerationStatus.SUBMITTED,
                    awaitingBudgetApproval = false,
                    stageEn = "Approved grant ($preApprovedGrantId); ready to submit",
                    stageFa = "آماده ارسال با مجوز بودجه ($preApprovedGrantId)",
                    approvalId = preApprovedGrantId,
                    now = now,
                )
                db.cloudVideoGenerationJobDao().upsert(entity)
                launchExecution(entity = entity, request = validated.copy(jobId = jobId, idempotencyKey = resolvedIdempotencyKey))
                return@withLock Result.success(
                    CloudVideoSubmitOutcome(
                        jobId = jobId,
                        requiresBudgetApproval = false,
                        estimatedCostUsd = cost.estimatedCostUsd,
                        approvalId = preApprovedGrantId,
                        deduplicated = false,
                    )
                )
            }

            val autoAllowed = policy.allowAutomaticPaidCalls &&
                policy.defaultAutoBudgetUsd > 0.0 &&
                policy.currentAutoSpendLimitUsd > 0.0 &&
                cost.estimatedCostUsd <= policy.currentAutoSpendLimitUsd + COST_EPSILON

            if (autoAllowed) {
                val now = System.currentTimeMillis()
                requireTransition(VideoGenerationStatus.CREATED, VideoGenerationStatus.APPROVED)
                requireTransition(VideoGenerationStatus.APPROVED, VideoGenerationStatus.SUBMITTED)
                val entity = createJobEntity(
                    jobId = jobId,
                    idempotencyKey = resolvedIdempotencyKey,
                    safeTitle = safeTitle,
                    request = validated,
                    provider = provider,
                    cost = cost,
                    status = VideoGenerationStatus.SUBMITTED,
                    awaitingBudgetApproval = false,
                    stageEn = "Dispatching within auto-spend policy ($${"%.2f".format(cost.estimatedCostUsd)} est.)",
                    stageFa = "در حال ارسال در چارچوب سقف بودجه خودکار",
                    approvalId = null,
                    now = now,
                )
                db.cloudVideoGenerationJobDao().upsert(entity)
                launchExecution(entity = entity, request = validated.copy(jobId = jobId, idempotencyKey = resolvedIdempotencyKey))
                return@withLock Result.success(
                    CloudVideoSubmitOutcome(
                        jobId = jobId,
                        requiresBudgetApproval = false,
                        estimatedCostUsd = cost.estimatedCostUsd,
                        approvalId = null,
                        deduplicated = false,
                    )
                )
            }

            // Default Owner Mode ($0.00 auto-spend): CREATED -> PENDING_APPROVAL awaiting explicit owner spend consent
            val now = System.currentTimeMillis()
            val approvalId = "vidpay-${UUID.randomUUID().toString().take(8)}"
            requireTransition(VideoGenerationStatus.CREATED, VideoGenerationStatus.PENDING_APPROVAL)
            val jobEntity = createJobEntity(
                jobId = jobId,
                idempotencyKey = resolvedIdempotencyKey,
                safeTitle = safeTitle,
                request = validated,
                provider = provider,
                cost = cost,
                status = VideoGenerationStatus.PENDING_APPROVAL,
                awaitingBudgetApproval = true,
                stageEn = "Pending owner approval under $${"%.2f".format(policy.currentAutoSpendLimitUsd)} auto-spend policy (~$${"%.2f".format(cost.estimatedCostUsd)} est.)",
                stageFa = "در انتظار تایید مالک (سقف بودجه خودکار $${"%.2f".format(policy.currentAutoSpendLimitUsd)} دلار، برآورد ~$${"%.2f".format(cost.estimatedCostUsd)})",
                approvalId = approvalId,
                now = now,
            )
            val approvalEntity = PaidInferenceApprovalEntity(
                id = approvalId,
                persona = validated.persona.name,
                taskTitle = safeTitle,
                complexity = TaskComplexity.STANDARD.name,
                requiresCoding = false,
                requiredModalitiesCsv = AiModality.VIDEO.name,
                dataClassification = validated.dataClassification.name,
                explicitSensitiveAuthorized = validated.explicitSensitiveDataAuthorized,
                targetProviderId = provider.providerId,
                targetModelId = validated.modelId,
                estimatedCostUsd = cost.estimatedCostUsd,
                reasonEn = "Cloud AI video (${validated.modelId}, ${validated.durationSeconds}s, ${validated.resolution.apiLabel}) requires owner spend approval under $${"%.2f".format(policy.currentAutoSpendLimitUsd)} policy.",
                reasonFa = "تولید ویدیوی ابری (${validated.modelId}، ${validated.durationSeconds} ثانیه) نیازمند تایید هزینه مالک است.",
                status = ApprovalStatus.PENDING.name,
                isExecuted = false,
                isSimulated = false,
                createdAtEpochMs = now,
                updatedAtEpochMs = now,
            )

            db.withTransaction {
                db.paidInferenceApprovalDao().insert(approvalEntity)
                db.cloudVideoGenerationJobDao().upsert(jobEntity)
                db.auditLogDao().insert(
                    AuditLogEntity(
                        id = "aud-${UUID.randomUUID().toString().take(8)}",
                        actor = "CloudVideoStudio:${validated.persona.name}",
                        action = "CLOUD_VIDEO_BUDGET_APPROVAL_REQUIRED",
                        target = "$jobId -> $approvalId (${validated.modelId})",
                        outcome = "PAUSED_ZERO_BUDGET_EST_${"%.2f".format(cost.estimatedCostUsd)}",
                        timestampEpochMs = now,
                    )
                )
            }

            Result.success(
                CloudVideoSubmitOutcome(
                    jobId = jobId,
                    requiresBudgetApproval = true,
                    estimatedCostUsd = cost.estimatedCostUsd,
                    approvalId = approvalId,
                    deduplicated = false,
                )
            )
        }
    }

    override suspend fun approveJobBudget(jobId: String): Boolean {
        val job = db.cloudVideoGenerationJobDao().getById(jobId) ?: return false
        val approvalId = job.approvalId ?: return false
        val currentStatus = runCatching { VideoGenerationStatus.valueOf(job.status) }.getOrNull() ?: return false
        if (!currentStatus.canTransitionTo(VideoGenerationStatus.APPROVED)) return false
        val now = System.currentTimeMillis()
        var approved = false
        db.withTransaction {
            val updated = db.paidInferenceApprovalDao().transitionStatus(
                proposalId = approvalId,
                expectedStatus = ApprovalStatus.PENDING.name,
                newStatus = ApprovalStatus.APPROVED.name,
                updatedAt = now,
            )
            if (updated == 1) {
                approved = true
                db.cloudVideoGenerationJobDao().upsert(
                    job.copy(
                        status = VideoGenerationStatus.APPROVED.name,
                        awaitingBudgetApproval = false,
                        stageLabelEn = "Owner spend approved ($approvalId); ready to dispatch",
                        stageLabelFa = "هزینه توسط مالک تایید شد ($approvalId)؛ آماده ارسال",
                        updatedAtEpochMs = now,
                    )
                )
                db.auditLogDao().insert(
                    AuditLogEntity(
                        id = "aud-${UUID.randomUUID().toString().take(8)}",
                        actor = "Founder (Spending Gate)",
                        action = "CLOUD_VIDEO_BUDGET_APPROVED_NOT_EXECUTED",
                        target = "$jobId/$approvalId",
                        outcome = "APPROVED_AWAITING_EXECUTION",
                        timestampEpochMs = now,
                    )
                )
            }
        }
        return approved
    }

    override suspend fun executeApprovedJob(jobId: String): Result<Unit> {
        val job = db.cloudVideoGenerationJobDao().getById(jobId)
            ?: return Result.failure(IllegalArgumentException("Cloud video job '$jobId' not found."))
        val approvalId = job.approvalId
            ?: return Result.failure(IllegalStateException("Cloud video job '$jobId' has no budget approval record."))
        val currentStatus = runCatching { VideoGenerationStatus.valueOf(job.status) }.getOrNull()
            ?: return Result.failure(IllegalStateException("Invalid persisted status '${job.status}' for job '$jobId'."))
        if (!currentStatus.canTransitionTo(VideoGenerationStatus.SUBMITTED)) {
            return Result.failure(IllegalStateException("Job '$jobId' in status ${currentStatus.name} cannot transition to SUBMITTED."))
        }

        val now = System.currentTimeMillis()
        val claimed = db.paidInferenceApprovalDao().claimForExecution(
            proposalId = approvalId,
            expectedStatus = ApprovalStatus.APPROVED.name,
            executingStatus = ApprovalStatus.EXECUTING.name,
            updatedAt = now,
        )
        if (claimed != 1) {
            return Result.failure(
                IllegalStateException("Budget approval '$approvalId' is missing, unapproved, already running, or already consumed.")
            )
        }

        val submittedJob = job.copy(
            status = VideoGenerationStatus.SUBMITTED.name,
            awaitingBudgetApproval = false,
            stageLabelEn = "Budget approved; submitting to cloud video provider...",
            stageLabelFa = "بودجه تایید شد؛ در حال ارسال به سرویس ویدیوی ابری...",
            errorMessage = null,
            updatedAtEpochMs = now,
        )
        db.cloudVideoGenerationJobDao().upsert(submittedJob)
        launchExecution(entity = submittedJob, request = submittedJob.toGenerationRequest())
        return Result.success(Unit)
    }

    override suspend fun approveAndExecuteJob(jobId: String): Result<Unit> {
        val job = db.cloudVideoGenerationJobDao().getById(jobId)
            ?: return Result.failure(IllegalArgumentException("Cloud video job '$jobId' not found."))
        val approvalId = job.approvalId
            ?: return Result.failure(IllegalStateException("Cloud video job '$jobId' does not require separate budget approval."))
        val approval = db.paidInferenceApprovalDao().getById(approvalId)
            ?: return Result.failure(IllegalStateException("Approval record '$approvalId' not found."))

        if (approval.status == ApprovalStatus.PENDING.name) {
            approveJobBudget(jobId)
        }
        return executeApprovedJob(jobId)
    }

    override suspend fun rejectJobBudget(jobId: String): Boolean {
        val job = db.cloudVideoGenerationJobDao().getById(jobId) ?: return false
        val approvalId = job.approvalId ?: return false
        val now = System.currentTimeMillis()
        var rejected = false
        db.withTransaction {
            val updated = db.paidInferenceApprovalDao().transitionStatus(
                proposalId = approvalId,
                expectedStatus = ApprovalStatus.PENDING.name,
                newStatus = ApprovalStatus.REJECTED.name,
                updatedAt = now,
            )
            if (updated == 1) {
                rejected = true
                db.cloudVideoGenerationJobDao().upsert(
                    job.copy(
                        status = VideoGenerationStatus.CANCELLED.name,
                        awaitingBudgetApproval = false,
                        stageLabelEn = "Spend approval rejected ($0.00 spent)",
                        stageLabelFa = "درخواست هزینه رد شد (هزینه ۰.۰۰ دلار)",
                        errorMessage = null,
                        updatedAtEpochMs = now,
                    )
                )
                db.auditLogDao().insert(
                    AuditLogEntity(
                        id = "aud-${UUID.randomUUID().toString().take(8)}",
                        actor = "Founder (Spending Gate)",
                        action = "CLOUD_VIDEO_BUDGET_REJECTED",
                        target = "$jobId/$approvalId",
                        outcome = "REJECTED_ZERO_SPEND",
                        timestampEpochMs = now,
                    )
                )
            }
        }
        return rejected
    }

    override suspend fun cancelJob(jobId: String): Boolean {
        val handle = activeJobs[jobId]
        val existing = db.cloudVideoGenerationJobDao().getById(jobId)
        if (handle != null) {
            handle.cancelledFlag.set(true)
            withTimeoutOrNull(2_500L) {
                handle.coroutineJob.cancelAndJoin()
            } ?: handle.coroutineJob.cancel()
            existing?.providerJobId?.let { opId ->
                runCatching { videoPort.cancelRemote(opId, existing.modelId) }
            }
            cleanupFiles(jobId, existing?.filePath)
            finalizeApprovalCancelledIfExecuting(handle.approvalId)
            markCancelled(jobId, "Cancelled by user")
            return true
        }
        if (existing != null && !runCatching { VideoGenerationStatus.valueOf(existing.status).isTerminal }.getOrDefault(true)) {
            existing.providerJobId?.let { opId ->
                runCatching { videoPort.cancelRemote(opId, existing.modelId) }
            }
            cleanupFiles(jobId, existing.filePath)
            existing.approvalId?.let { approvalId ->
                val approval = db.paidInferenceApprovalDao().getById(approvalId)
                when (approval?.status) {
                    ApprovalStatus.PENDING.name -> {
                        db.paidInferenceApprovalDao().transitionStatus(
                            proposalId = approvalId,
                            expectedStatus = ApprovalStatus.PENDING.name,
                            newStatus = ApprovalStatus.REJECTED.name,
                            updatedAt = System.currentTimeMillis(),
                        )
                    }
                    ApprovalStatus.EXECUTING.name -> {
                        finalizeApprovalCancelledIfExecuting(approvalId)
                    }
                }
            }
            markCancelled(jobId, "Cancelled before completion")
            return true
        }
        return false
    }

    override suspend fun deleteJob(jobId: String): Boolean {
        cancelJob(jobId)
        val existing = db.cloudVideoGenerationJobDao().getById(jobId)
        cleanupFiles(jobId, existing?.filePath)
        return db.cloudVideoGenerationJobDao().deleteById(jobId) > 0
    }

    override suspend fun recoverInterruptedJobs(): Int {
        val nonTerminal = db.cloudVideoGenerationJobDao().getNonTerminalJobs()
        var resumedCount = 0
        for (entity in nonTerminal) {
            if (activeJobs.containsKey(entity.jobId)) continue
            if (entity.awaitingBudgetApproval) continue
            val parsedStatus = runCatching { VideoGenerationStatus.valueOf(entity.status) }.getOrNull() ?: continue
            // Never auto-dispatch unstarted CREATED / PENDING_APPROVAL / APPROVED jobs on restart
            if (parsedStatus !in setOf(
                    VideoGenerationStatus.SUBMITTED,
                    VideoGenerationStatus.QUEUED,
                    VideoGenerationStatus.RUNNING,
                )
            ) {
                continue
            }
            val approvalId = entity.approvalId
            if (approvalId != null) {
                val approval = db.paidInferenceApprovalDao().getById(approvalId)
                if (approval == null || approval.isExecuted) continue
                if (approval.status != ApprovalStatus.EXECUTING.name) continue
            }
            launchExecution(entity = entity, request = entity.toGenerationRequest())
            resumedCount += 1
        }
        return resumedCount
    }

    private fun launchExecution(
        entity: CloudVideoGenerationJobEntity,
        request: VideoGenerationRequest,
    ) {
        val jobId = entity.jobId
        if (activeJobs.containsKey(jobId)) return

        val cancelledFlag = AtomicBoolean(false)
        val jobTempFile = File(tempWorkingRootDir, "$jobId.tmp.mp4")
        val finalOutputFile = File(outputRootDir, "$jobId.mp4")
        val finalUriString = uriBuilder(context, finalOutputFile).toString()

        val coroutineJob = repoScope.launch {
            var currentEntity = entity
            try {
                generationSemaphore.withPermit {
                    if (cancelledFlag.get()) {
                        finalizeApprovalCancelledIfExecuting(currentEntity.approvalId)
                        markCancelled(jobId, "Cancelled before execution")
                        return@withPermit
                    }

                    var retryCount = currentEntity.retryCount
                    var providerJobId = currentEntity.providerJobId

                    // Step A: Submit to provider if not already submitted before an app restart
                    if (providerJobId.isNullOrBlank()) {
                        while (true) {
                            if (cancelledFlag.get()) {
                                finalizeApprovalCancelledIfExecuting(currentEntity.approvalId)
                                markCancelled(jobId, "Cancelled before submission")
                                return@withPermit
                            }
                            currentEntity = transitionEntity(
                                entity = currentEntity,
                                target = VideoGenerationStatus.SUBMITTED,
                                retryCount = retryCount,
                                stageEn = if (retryCount == 0) {
                                    "Submitting cloud video operation..."
                                } else {
                                    "Retrying submission (attempt ${retryCount + 1}/${maxRetries + 1})..."
                                },
                                stageFa = if (retryCount == 0) {
                                    "در حال ارسال درخواست ویدیوی ابری..."
                                } else {
                                    "تلاش مجدد ارسال (${retryCount + 1}/${maxRetries + 1})..."
                                },
                            )
                            db.cloudVideoGenerationJobDao().upsert(currentEntity)

                            val subResult = videoPort.submitOperation(request)
                            if (subResult.isSuccess) {
                                val submission = subResult.getOrThrow()
                                val remoteOpId = submission.providerJobId
                                providerJobId = remoteOpId
                                currentEntity = transitionEntity(
                                    entity = currentEntity,
                                    target = submission.initialStatus,
                                    providerJobId = remoteOpId,
                                    progressFraction = submission.progressFraction,
                                    progressAvailable = submission.progressFraction != null,
                                    stageEn = submission.stageLabelEn,
                                    stageFa = submission.stageLabelFa,
                                    retryCount = retryCount,
                                )
                                db.cloudVideoGenerationJobDao().upsert(currentEntity)
                                break
                            }

                            val err = subResult.exceptionOrNull()
                            val isRetryable = (err as? CloudVideoProviderException)?.isRetryable == true
                            if (isRetryable && retryCount < maxRetries) {
                                retryCount += 1
                                currentEntity = currentEntity.copy(
                                    retryCount = retryCount,
                                    updatedAtEpochMs = System.currentTimeMillis(),
                                )
                                db.cloudVideoGenerationJobDao().upsert(currentEntity)
                                delay(pollIntervalMs.coerceAtLeast(10L))
                            } else {
                                throw (err ?: IllegalStateException("Cloud video submission failed."))
                            }
                        }
                    }

                    val activeProviderJobId = providerJobId.takeIf { it.isNotBlank() }
                        ?: throw IllegalStateException("Missing provider operation ID after submission.")

                    // Step B: Poll operation until completion, failure, cancellation, or timeout
                    val pollStartMs = System.currentTimeMillis()
                    var succeededState: ProviderOperationPollState.Succeeded? = null

                    while (succeededState == null) {
                        if (cancelledFlag.get()) {
                            runCatching { videoPort.cancelRemote(activeProviderJobId, request.modelId) }
                            finalizeApprovalCancelledIfExecuting(currentEntity.approvalId)
                            markCancelled(jobId, "Cancelled while polling")
                            return@withPermit
                        }

                        if (System.currentTimeMillis() - pollStartMs > pollTimeoutMs) {
                            throw CloudVideoProviderException(
                                message = "Cloud video operation timed out after ${pollTimeoutMs / 1000}s.",
                                isRetryable = false,
                            )
                        }

                        val pollResult = videoPort.pollOperation(activeProviderJobId, request.modelId)
                        if (pollResult.isFailure) {
                            val err = pollResult.exceptionOrNull()
                            val isRetryable = (err as? CloudVideoProviderException)?.isRetryable == true
                            if (isRetryable && retryCount < maxRetries) {
                                retryCount += 1
                                currentEntity = transitionEntity(
                                    entity = currentEntity,
                                    target = VideoGenerationStatus.RUNNING,
                                    retryCount = retryCount,
                                    stageEn = "Transient poll error; retrying (${retryCount}/${maxRetries})...",
                                    stageFa = "خطای موقت استعلام؛ تلاش مجدد (${retryCount}/${maxRetries})...",
                                )
                                db.cloudVideoGenerationJobDao().upsert(currentEntity)
                                delay(pollIntervalMs.coerceAtLeast(10L))
                                continue
                            } else {
                                throw (err ?: IllegalStateException("Polling failed."))
                            }
                        }

                        when (val pollState = pollResult.getOrThrow()) {
                            is ProviderOperationPollState.Running -> {
                                val hasProgress = pollState.progressFraction != null
                                val nextStatus = if (pollState.status == VideoGenerationStatus.QUEUED) {
                                    VideoGenerationStatus.QUEUED
                                } else {
                                    VideoGenerationStatus.RUNNING
                                }
                                currentEntity = transitionEntity(
                                    entity = currentEntity,
                                    target = nextStatus,
                                    progressFraction = pollState.progressFraction,
                                    progressAvailable = hasProgress,
                                    stageEn = pollState.stageLabelEn,
                                    stageFa = pollState.stageLabelFa,
                                )
                                db.cloudVideoGenerationJobDao().upsert(currentEntity)
                                delay(pollIntervalMs.coerceAtLeast(10L))
                            }

                            is ProviderOperationPollState.Failed -> {
                                if (pollState.isRetryable && retryCount < maxRetries) {
                                    retryCount += 1
                                    currentEntity = currentEntity.copy(
                                        retryCount = retryCount,
                                        stageLabelEn = "Provider transient error; retrying (${retryCount}/${maxRetries})...",
                                        stageLabelFa = "خطای موقت سرویس؛ تلاش مجدد...",
                                        updatedAtEpochMs = System.currentTimeMillis(),
                                    )
                                    db.cloudVideoGenerationJobDao().upsert(currentEntity)
                                    delay(pollIntervalMs.coerceAtLeast(10L))
                                } else {
                                    throw CloudVideoProviderException(
                                        message = pollState.message,
                                        isRetryable = false,
                                    )
                                }
                            }

                            is ProviderOperationPollState.Succeeded -> {
                                succeededState = pollState
                            }
                        }
                    }

                    // Step C: Download MP4 and run strict MediaExtractor + MediaMetadataRetriever verification
                    currentEntity = transitionEntity(
                        entity = currentEntity,
                        target = VideoGenerationStatus.RUNNING,
                        progressFraction = currentEntity.progressFraction,
                        progressAvailable = currentEntity.progressAvailable,
                        stageEn = "Downloading and verifying real MP4 container...",
                        stageFa = "در حال دریافت و راستی‌آزمایی فایل واقعی MP4...",
                    )
                    db.cloudVideoGenerationJobDao().upsert(currentEntity)

                    val verifiedResult = videoPort.downloadAndVerify(
                        providerJobId = activeProviderJobId,
                        request = request,
                        succeeded = succeededState,
                        tempOutputFile = jobTempFile,
                        finalOutputFile = finalOutputFile,
                        finalOutputUriString = finalUriString,
                        isCancelled = { cancelledFlag.get() },
                    )

                    if (cancelledFlag.get()) {
                        cleanupFiles(jobId, finalOutputFile.absolutePath)
                        finalizeApprovalCancelledIfExecuting(currentEntity.approvalId)
                        markCancelled(jobId, "Cancelled during download")
                        return@withPermit
                    }

                    val generated = verifiedResult.getOrElse { err ->
                        throw err
                    }

                    val doneAt = System.currentTimeMillis()
                    val latest = db.cloudVideoGenerationJobDao().getById(jobId) ?: currentEntity
                    db.withTransaction {
                        val approvalId = latest.approvalId
                        if (approvalId != null) {
                            val marked = db.paidInferenceApprovalDao().markExecutedFromExecuting(
                                proposalId = approvalId,
                                executingStatus = ApprovalStatus.EXECUTING.name,
                                finalStatus = ApprovalStatus.APPROVED.name,
                                updatedAt = doneAt,
                            )
                            if (marked != 1) {
                                throw IllegalStateException("Failed to finalize budget approval '$approvalId'")
                            }
                        }
                        db.cloudVideoGenerationJobDao().upsert(
                            latest.copy(
                                providerJobId = generated.providerJobId,
                                status = VideoGenerationStatus.COMPLETED.name,
                                awaitingBudgetApproval = false,
                                progressFraction = 1.0f,
                                progressAvailable = true,
                                stageLabelEn = "Verified cloud MP4 (${generated.outputMetadata.width}×${generated.outputMetadata.height}, ${generated.outputMetadata.durationMs / 1000.0}s)",
                                stageLabelFa = "ویدیوی ابری تولید و راستی‌آزمایی شد (${generated.outputMetadata.width}×${generated.outputMetadata.height})",
                                executionMode = generated.executionMode.name,
                                estimatedCostUsd = generated.costBreakdown.estimatedCostUsd,
                                actualChargedCostUsd = generated.costBreakdown.actualChargedCostUsd,
                                actualCostAvailableFromProvider = generated.costBreakdown.actualCostAvailableFromProvider,
                                pricingNoteEn = generated.costBreakdown.pricingNoteEn,
                                pricingNoteFa = generated.costBreakdown.pricingNoteFa,
                                outputUriString = generated.outputMetadata.outputUriString,
                                filePath = generated.outputMetadata.filePath,
                                fileSizeBytes = generated.outputMetadata.fileSizeBytes,
                                durationMs = generated.outputMetadata.durationMs,
                                width = generated.outputMetadata.width,
                                height = generated.outputMetadata.height,
                                hasAudioTrack = generated.outputMetadata.hasAudioTrack,
                                videoMimeType = generated.outputMetadata.videoMimeType,
                                sha256Hex = generated.outputMetadata.sha256Hex,
                                verifiedAtEpochMs = generated.outputMetadata.verifiedAtEpochMs,
                                errorMessage = null,
                                updatedAtEpochMs = doneAt,
                            )
                        )
                        db.aiUsageLedgerDao().insert(
                            AiUsageLedgerEntity(
                                id = "ldg-${UUID.randomUUID().toString().take(8)}",
                                persona = request.persona.name,
                                providerId = generated.providerId,
                                modelId = generated.modelId,
                                taskTitle = latest.title,
                                usageCategory = UsageCostCategory.PAID_API.name,
                                dataClassification = request.dataClassification.name,
                                routingKind = "EXTERNAL_CLOUD_VIDEO",
                                fallbackTriggered = false,
                                fallbackReason = null,
                                inputTokens = request.prompt.length / 4,
                                outputTokens = request.durationSeconds,
                                estimatedApiCostUsd = generated.costBreakdown.estimatedCostUsd,
                                estimatedInfraCostUsd = 0.0,
                                isSimulated = generated.executionMode != CloudVideoExecutionMode.REAL_PROVIDER_GENERATION,
                                timestampEpochMs = doneAt,
                            )
                        )
                        db.auditLogDao().insert(
                            AuditLogEntity(
                                id = "aud-${UUID.randomUUID().toString().take(8)}",
                                actor = "CloudVideoStudio:${request.persona.name}",
                                action = "CLOUD_VIDEO_COMPLETED",
                                target = "$jobId (${generated.modelId}, ${generated.outputMetadata.width}x${generated.outputMetadata.height})",
                                outcome = "VERIFIED_MP4_${generated.outputMetadata.fileSizeBytes}B",
                                timestampEpochMs = doneAt,
                            )
                        )
                    }
                }
            } catch (t: Throwable) {
                withContext(NonCancellable) {
                    cleanupFiles(jobId, finalOutputFile.absolutePath)
                    if (cancelledFlag.get() || t is CancellationException || t is InterruptedException) {
                        finalizeApprovalCancelledIfExecuting(currentEntity.approvalId)
                        markCancelled(jobId, "Cancelled by user")
                    } else {
                        finalizeApprovalFailedIfExecuting(currentEntity.approvalId)
                        markFailed(jobId, currentEntity, t.message ?: "Cloud video generation failed.")
                    }
                }
            } finally {
                withContext(NonCancellable) {
                    runCatching { jobTempFile.delete() }
                    activeJobs.remove(jobId)
                }
            }
        }

        activeJobs[jobId] = RunningVideoHandle(
            cancelledFlag = cancelledFlag,
            approvalId = entity.approvalId,
            coroutineJob = coroutineJob,
        )
    }

    private suspend fun finalizeApprovalFailedIfExecuting(approvalId: String?) {
        if (approvalId == null) return
        db.paidInferenceApprovalDao().transitionStatus(
            proposalId = approvalId,
            expectedStatus = ApprovalStatus.EXECUTING.name,
            newStatus = ApprovalStatus.FAILED.name,
            updatedAt = System.currentTimeMillis(),
        )
    }

    private suspend fun finalizeApprovalCancelledIfExecuting(approvalId: String?) {
        if (approvalId == null) return
        db.paidInferenceApprovalDao().transitionStatus(
            proposalId = approvalId,
            expectedStatus = ApprovalStatus.EXECUTING.name,
            newStatus = ApprovalStatus.FAILED.name,
            updatedAt = System.currentTimeMillis(),
        )
    }

    private suspend fun markCancelled(jobId: String, reason: String) {
        val now = System.currentTimeMillis()
        val existing = db.cloudVideoGenerationJobDao().getById(jobId) ?: return
        if (existing.status == VideoGenerationStatus.COMPLETED.name) return
        db.cloudVideoGenerationJobDao().upsert(
            existing.copy(
                status = VideoGenerationStatus.CANCELLED.name,
                awaitingBudgetApproval = false,
                stageLabelEn = reason,
                stageLabelFa = "تولید ویدیوی ابری لغو شد",
                errorMessage = null,
                updatedAtEpochMs = now,
            )
        )
        db.auditLogDao().insert(
            AuditLogEntity(
                id = "aud-${UUID.randomUUID().toString().take(8)}",
                actor = "CloudVideoStudio",
                action = "CLOUD_VIDEO_CANCELLED",
                target = jobId,
                outcome = "CANCELLED_CLEANUP",
                timestampEpochMs = now,
            )
        )
    }

    private suspend fun markFailed(
        jobId: String,
        fallback: CloudVideoGenerationJobEntity,
        message: String,
    ) {
        val now = System.currentTimeMillis()
        val existing = db.cloudVideoGenerationJobDao().getById(jobId) ?: fallback
        db.cloudVideoGenerationJobDao().upsert(
            existing.copy(
                status = VideoGenerationStatus.FAILED.name,
                awaitingBudgetApproval = false,
                stageLabelEn = "Cloud video generation failed",
                stageLabelFa = "خطا در تولید ویدیوی ابری",
                errorMessage = message,
                updatedAtEpochMs = now,
            )
        )
        db.auditLogDao().insert(
            AuditLogEntity(
                id = "aud-${UUID.randomUUID().toString().take(8)}",
                actor = "CloudVideoStudio",
                action = "CLOUD_VIDEO_FAILED",
                target = jobId,
                outcome = message.take(80),
                timestampEpochMs = now,
            )
        )
    }

    private fun requireTransition(from: VideoGenerationStatus, to: VideoGenerationStatus) {
        check(from.canTransitionTo(to)) {
            "Illegal CloudVideo status transition: ${from.name} -> ${to.name}"
        }
    }

    private fun transitionEntity(
        entity: CloudVideoGenerationJobEntity,
        target: VideoGenerationStatus,
        providerJobId: String? = entity.providerJobId,
        progressFraction: Float? = entity.progressFraction,
        progressAvailable: Boolean = entity.progressAvailable,
        retryCount: Int = entity.retryCount,
        stageEn: String,
        stageFa: String,
    ): CloudVideoGenerationJobEntity {
        val current = runCatching { VideoGenerationStatus.valueOf(entity.status) }
            .getOrDefault(VideoGenerationStatus.CREATED)
        requireTransition(current, target)
        return entity.copy(
            providerJobId = providerJobId,
            status = target.name,
            progressFraction = progressFraction,
            progressAvailable = progressAvailable,
            retryCount = retryCount,
            stageLabelEn = stageEn,
            stageLabelFa = stageFa,
            updatedAtEpochMs = System.currentTimeMillis(),
        )
    }

    private fun cleanupFiles(jobId: String, finalFilePath: String?) {
        runCatching { File(tempWorkingRootDir, "$jobId.tmp.mp4").delete() }
        runCatching { File(outputRootDir, "$jobId.mp4").delete() }
        finalFilePath?.let { path -> runCatching { File(path).delete() } }
    }

    private fun buildSafeJobTitle(request: VideoGenerationRequest): String {
        val explicit = request.title.trim()
        if (explicit.isNotEmpty()) return explicit.take(64)
        return if (request.dataClassification.isSensitiveOwnerData) {
            "Protected Owner Video (${request.durationSeconds}s ${request.aspectRatio.apiLabel})"
        } else {
            request.prompt.trim().take(48)
        }
    }

    private fun derivePayloadIdempotencyKey(request: VideoGenerationRequest): String {
        val raw = listOf(
            request.persona.name,
            request.providerId,
            request.modelId,
            request.aspectRatio.name,
            request.durationSeconds.toString(),
            request.resolution.name,
            request.prompt.trim(),
            request.referenceImageUriString.orEmpty().trim(),
            request.motionGuidance.trim(),
            request.styleGuidance.trim(),
        ).joinToString("|")
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(raw.toByteArray(StandardCharsets.UTF_8))
        return "auto-" + digest.joinToString("") { "%02x".format(it) }.take(32)
    }

    private fun createJobEntity(
        jobId: String,
        idempotencyKey: String,
        safeTitle: String,
        request: VideoGenerationRequest,
        provider: VideoGenerationProvider,
        cost: CloudVideoCostBreakdown,
        status: VideoGenerationStatus,
        awaitingBudgetApproval: Boolean,
        stageEn: String,
        stageFa: String,
        approvalId: String?,
        now: Long,
    ): CloudVideoGenerationJobEntity = CloudVideoGenerationJobEntity(
        jobId = jobId,
        idempotencyKey = idempotencyKey,
        providerJobId = null,
        title = safeTitle,
        prompt = request.prompt,
        mode = request.effectiveMode.name,
        referenceImageUriString = request.referenceImageUriString,
        motionGuidance = request.motionGuidance,
        styleGuidance = request.styleGuidance,
        persona = request.persona.name,
        aspectRatio = request.aspectRatio.name,
        durationSeconds = request.durationSeconds,
        resolution = request.resolution.name,
        providerId = provider.providerId,
        modelId = request.modelId,
        status = status.name,
        awaitingBudgetApproval = awaitingBudgetApproval,
        progressFraction = null,
        progressAvailable = false,
        stageLabelEn = stageEn,
        stageLabelFa = stageFa,
        executionMode = provider.executionMode.name,
        retryCount = 0,
        maxRetries = maxRetries,
        estimatedCostUsd = cost.estimatedCostUsd,
        actualChargedCostUsd = cost.actualChargedCostUsd,
        actualCostAvailableFromProvider = cost.actualCostAvailableFromProvider,
        pricingNoteEn = cost.pricingNoteEn,
        pricingNoteFa = cost.pricingNoteFa,
        approvalId = approvalId,
        dataClassification = request.dataClassification.name,
        explicitSensitiveAuthorized = request.explicitSensitiveDataAuthorized,
        outputUriString = null,
        filePath = null,
        fileSizeBytes = null,
        durationMs = null,
        width = null,
        height = null,
        hasAudioTrack = null,
        videoMimeType = null,
        sha256Hex = null,
        verifiedAtEpochMs = null,
        errorMessage = null,
        createdAtEpochMs = now,
        updatedAtEpochMs = now,
    )

    private companion object {
        const val COST_EPSILON = 1e-9
    }
}

private fun CloudVideoGenerationJobEntity.toGenerationRequest(): VideoGenerationRequest =
    VideoGenerationRequest(
        jobId = jobId,
        idempotencyKey = idempotencyKey,
        persona = runCatching { AfrinaPersona.valueOf(persona) }.getOrDefault(AfrinaPersona.ARCHITECT_STRATEGIST),
        title = title,
        prompt = prompt,
        referenceImageUriString = referenceImageUriString,
        motionGuidance = motionGuidance,
        styleGuidance = styleGuidance,
        aspectRatio = runCatching { CloudVideoAspectRatio.valueOf(aspectRatio) }.getOrDefault(CloudVideoAspectRatio.LANDSCAPE_16_9),
        durationSeconds = durationSeconds,
        resolution = runCatching { CloudVideoResolution.valueOf(resolution) }.getOrDefault(CloudVideoResolution.RES_720P),
        providerId = providerId,
        modelId = modelId,
        dataClassification = runCatching { DataClassification.valueOf(dataClassification) }.getOrDefault(DataClassification.PUBLIC_OR_SYNTHETIC),
        explicitSensitiveDataAuthorized = explicitSensitiveAuthorized,
        explicitBudgetApprovalId = approvalId,
    )

private fun CloudVideoGenerationJobEntity.toDomain(): VideoGenerationJob {
    val parsedStatus = runCatching { VideoGenerationStatus.valueOf(status) }.getOrDefault(VideoGenerationStatus.FAILED)
    val parsedMode = runCatching { CloudVideoMode.valueOf(mode) }.getOrDefault(CloudVideoMode.TEXT_TO_VIDEO)
    val parsedPersona = runCatching { AfrinaPersona.valueOf(persona) }.getOrDefault(AfrinaPersona.ARCHITECT_STRATEGIST)
    val parsedAspect = runCatching { CloudVideoAspectRatio.valueOf(aspectRatio) }.getOrDefault(CloudVideoAspectRatio.LANDSCAPE_16_9)
    val parsedRes = runCatching { CloudVideoResolution.valueOf(resolution) }.getOrDefault(CloudVideoResolution.RES_720P)
    val parsedExecMode = runCatching { CloudVideoExecutionMode.valueOf(executionMode) }.getOrDefault(CloudVideoExecutionMode.REAL_PROVIDER_GENERATION)
    val parsedCls = runCatching { DataClassification.valueOf(dataClassification) }.getOrDefault(DataClassification.PUBLIC_OR_SYNTHETIC)

    val metadata = if (parsedStatus == VideoGenerationStatus.COMPLETED &&
        outputUriString != null &&
        filePath != null &&
        fileSizeBytes != null &&
        durationMs != null &&
        width != null &&
        height != null &&
        hasAudioTrack != null &&
        videoMimeType != null &&
        sha256Hex != null &&
        verifiedAtEpochMs != null
    ) {
        CloudVideoOutputMetadata(
            outputUriString = outputUriString,
            filePath = filePath,
            fileSizeBytes = fileSizeBytes,
            durationMs = durationMs,
            width = width,
            height = height,
            hasAudioTrack = hasAudioTrack,
            videoMimeType = videoMimeType,
            sha256Hex = sha256Hex,
            verifiedAtEpochMs = verifiedAtEpochMs,
        )
    } else {
        null
    }

    return VideoGenerationJob(
        jobId = jobId,
        idempotencyKey = idempotencyKey,
        providerJobId = providerJobId,
        title = title,
        prompt = prompt,
        mode = parsedMode,
        referenceImageUriString = referenceImageUriString,
        motionGuidance = motionGuidance,
        styleGuidance = styleGuidance,
        persona = parsedPersona,
        aspectRatio = parsedAspect,
        durationSeconds = durationSeconds,
        resolution = parsedRes,
        providerId = providerId,
        modelId = modelId,
        status = parsedStatus,
        awaitingBudgetApproval = awaitingBudgetApproval,
        progressFraction = progressFraction,
        progressAvailable = progressAvailable,
        stageLabelEn = stageLabelEn,
        stageLabelFa = stageLabelFa,
        executionMode = parsedExecMode,
        retryCount = retryCount,
        maxRetries = maxRetries,
        costBreakdown = CloudVideoCostBreakdown(
            estimatedCostUsd = estimatedCostUsd,
            actualChargedCostUsd = actualChargedCostUsd,
            actualCostAvailableFromProvider = actualCostAvailableFromProvider,
            pricingNoteEn = pricingNoteEn,
            pricingNoteFa = pricingNoteFa,
        ),
        approvalId = approvalId,
        dataClassification = parsedCls,
        outputMetadata = metadata,
        errorMessage = errorMessage,
        createdAtEpochMs = createdAtEpochMs,
        updatedAtEpochMs = updatedAtEpochMs,
    )
}
