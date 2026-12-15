package com.example.afrina.core.data.repository

import android.content.Context
import android.net.Uri
import androidx.core.content.FileProvider
import androidx.room.withTransaction
import com.example.afrina.core.ai.PersonaAiRouter
import com.example.afrina.core.data.local.AfrinaDatabase
import com.example.afrina.core.data.local.AiUsageLedgerEntity
import com.example.afrina.core.data.local.AuditLogEntity
import com.example.afrina.core.data.local.ImageGenerationJobEntity
import com.example.afrina.core.data.local.PaidInferenceApprovalEntity
import com.example.afrina.core.domain.ImageGenerationRepository
import com.example.afrina.core.domain.ImageGenerationSubmitOutcome
import com.example.afrina.core.image.ImageAspectRatioOption
import com.example.afrina.core.image.ImageCostBreakdown
import com.example.afrina.core.image.ImageExecutionMode
import com.example.afrina.core.image.ImageGenerationJob
import com.example.afrina.core.image.ImageGenerationPort
import com.example.afrina.core.image.ImageGenerationProvider
import com.example.afrina.core.image.ImageGenerationRequest
import com.example.afrina.core.image.ImageGenerationStatus
import com.example.afrina.core.image.ImageOutputMetadata
import com.example.afrina.core.image.ImageResolutionOption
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
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Persistent asynchronous repository for real AI image generation.
 * Integrates directly with [PersonaAiRouter.spendingPolicy], [PaidInferenceApprovalDao],
 * [AiUsageLedgerDao], and [AuditLogDao] so owner budget limits ($0.00 default) and
 * privacy classification rules are strictly enforced before paid provider execution.
 */
class LocalImageGenerationRepository(
    private val context: Context,
    private val db: AfrinaDatabase,
    private val personaAiRouter: PersonaAiRouter,
    private val imagePort: ImageGenerationPort,
    private val workerDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val outputRootDir: File = File(context.filesDir, "afrina_images"),
    private val tempWorkingRootDir: File = File(context.cacheDir, "afrina_image_tmp"),
    private val uriBuilder: (Context, File) -> Uri = { ctx, file ->
        runCatching {
            FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", file)
        }.getOrElse { Uri.fromFile(file) }
    },
) : ImageGenerationRepository {

    private val repoScope = CoroutineScope(SupervisorJob() + workerDispatcher)
    private val activeJobs = ConcurrentHashMap<String, RunningImageHandle>()
    private val generationSemaphore = Semaphore(permits = 2)
    private val spendingPolicyState = MutableStateFlow(personaAiRouter.spendingPolicy())

    private data class RunningImageHandle(
        val cancelledFlag: AtomicBoolean,
        val approvalId: String?,
        val coroutineJob: Job,
    )

    override fun providerMetadata(): ImageGenerationProvider = imagePort.activeProvider()

    override fun observeSpendingPolicy(): Flow<OwnerSpendingPolicy> =
        spendingPolicyState.asStateFlow()

    override fun observeJobs(): Flow<List<ImageGenerationJob>> =
        db.imageGenerationJobDao().observeAll().map { entities ->
            entities.map { it.toDomain() }
        }

    override fun estimateCost(request: ImageGenerationRequest): ImageCostBreakdown =
        imagePort.estimateCost(request)

    override suspend fun submitImageJob(request: ImageGenerationRequest): Result<ImageGenerationSubmitOutcome> {
        val validated = imagePort.validate(request).getOrElse { err ->
            db.auditLogDao().insert(
                AuditLogEntity(
                    id = "aud-${UUID.randomUUID().toString().take(8)}",
                    actor = "ImageStudio:${request.persona.name}",
                    action = "IMAGE_VALIDATION_REJECTED",
                    target = request.modelId,
                    outcome = err.message?.take(80) ?: "INVALID_IMAGE_REQUEST",
                    timestampEpochMs = System.currentTimeMillis(),
                )
            )
            return Result.failure(err)
        }

        // Enforce DataClassification privacy gate before external cloud transmission
        if (validated.dataClassification.isSensitiveOwnerData && !validated.explicitSensitiveDataAuthorized) {
            db.auditLogDao().insert(
                AuditLogEntity(
                    id = "aud-${UUID.randomUUID().toString().take(8)}",
                    actor = "ImageStudio:${validated.persona.name}",
                    action = "IMAGE_PRIVACY_EXTERNAL_BLOCKED",
                    target = "classification=${validated.dataClassification.name};provider=${providerMetadata().providerId}",
                    outcome = "REJECTED_UNAUTH_SENSITIVE_DATA",
                    timestampEpochMs = System.currentTimeMillis(),
                )
            )
            return Result.failure(
                IllegalStateException(
                    "Sensitive ${validated.dataClassification.name} prompt blocked from external cloud transmission. Authorize external transmission explicitly or switch to PUBLIC_OR_SYNTHETIC / PROJECT_CODE."
                )
            )
        }

        if (!outputRootDir.exists()) outputRootDir.mkdirs()
        if (!tempWorkingRootDir.exists()) tempWorkingRootDir.mkdirs()

        val jobId = validated.jobId.ifBlank { "img-${UUID.randomUUID().toString().take(8)}" }
        val safeTitle = buildSafeJobTitle(validated)
        val provider = providerMetadata()
        val cost = imagePort.estimateCost(validated)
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
                return Result.failure(
                    IllegalStateException(
                        "Provided budget approval '$preApprovedGrantId' is missing, unapproved, already consumed, or insufficient for estimated cost."
                    )
                )
            }
            val now = System.currentTimeMillis()
            val entity = createJobEntity(
                jobId = jobId,
                safeTitle = safeTitle,
                request = validated,
                provider = provider,
                cost = cost,
                status = ImageGenerationStatus.QUEUED,
                stageEn = "Queued with pre-approved budget ($preApprovedGrantId)",
                stageFa = "در صف اجرا با مجوز بودجه ($preApprovedGrantId)",
                approvalId = preApprovedGrantId,
                now = now,
            )
            db.imageGenerationJobDao().upsert(entity)
            val claimed = db.paidInferenceApprovalDao().claimForExecution(
                proposalId = preApprovedGrantId,
                expectedStatus = ApprovalStatus.APPROVED.name,
                executingStatus = ApprovalStatus.EXECUTING.name,
                updatedAt = now,
            )
            if (claimed != 1) {
                db.imageGenerationJobDao().deleteById(jobId)
                return Result.failure(IllegalStateException("Could not claim budget approval '$preApprovedGrantId'."))
            }
            launchExecution(jobId = jobId, entity = entity, request = validated.copy(jobId = jobId), approvalId = preApprovedGrantId)
            return Result.success(
                ImageGenerationSubmitOutcome(
                    jobId = jobId,
                    requiresBudgetApproval = false,
                    estimatedCostUsd = cost.estimatedCostUsd,
                    approvalId = preApprovedGrantId,
                )
            )
        }

        val autoAllowed = policy.allowAutomaticPaidCalls &&
            policy.defaultAutoBudgetUsd > 0.0 &&
            policy.currentAutoSpendLimitUsd > 0.0 &&
            cost.estimatedCostUsd <= policy.currentAutoSpendLimitUsd + COST_EPSILON

        if (autoAllowed) {
            val now = System.currentTimeMillis()
            val entity = createJobEntity(
                jobId = jobId,
                safeTitle = safeTitle,
                request = validated,
                provider = provider,
                cost = cost,
                status = ImageGenerationStatus.QUEUED,
                stageEn = "Queued within auto-spend policy ($${"%.3f".format(cost.estimatedCostUsd)} est.)",
                stageFa = "در صف اجرا در چارچوب سقف بودجه خودکار",
                approvalId = null,
                now = now,
            )
            db.imageGenerationJobDao().upsert(entity)
            launchExecution(jobId = jobId, entity = entity, request = validated.copy(jobId = jobId), approvalId = null)
            return Result.success(
                ImageGenerationSubmitOutcome(
                    jobId = jobId,
                    requiresBudgetApproval = false,
                    estimatedCostUsd = cost.estimatedCostUsd,
                    approvalId = null,
                )
            )
        }

        // Default Owner Mode ($0.00 auto-spend): create PENDING approval & persist job WITHOUT executing provider
        val now = System.currentTimeMillis()
        val approvalId = "imgpay-${UUID.randomUUID().toString().take(8)}"
        val jobEntity = createJobEntity(
            jobId = jobId,
            safeTitle = safeTitle,
            request = validated,
            provider = provider,
            cost = cost,
            status = ImageGenerationStatus.AWAITING_BUDGET_APPROVAL,
            stageEn = "Paused under $${"%.2f".format(policy.currentAutoSpendLimitUsd)} auto-spend limit — approval required (~$${"%.3f".format(cost.estimatedCostUsd)})",
            stageFa = "متوقف‌شده تحت سقف بودجه خودکار $${"%.2f".format(policy.currentAutoSpendLimitUsd)} — نیازمند تایید مالک (~$${"%.3f".format(cost.estimatedCostUsd)})",
            approvalId = approvalId,
            now = now,
        )
        val approvalEntity = PaidInferenceApprovalEntity(
            id = approvalId,
            persona = validated.persona.name,
            taskTitle = safeTitle,
            complexity = TaskComplexity.STANDARD.name,
            requiresCoding = false,
            requiredModalitiesCsv = AiModality.IMAGE.name,
            dataClassification = validated.dataClassification.name,
            explicitSensitiveAuthorized = validated.explicitSensitiveDataAuthorized,
            targetProviderId = provider.providerId,
            targetModelId = validated.modelId,
            estimatedCostUsd = cost.estimatedCostUsd,
            reasonEn = "Real AI image generation (${validated.modelId}, ${validated.aspectRatio.apiLabel}, ${validated.resolution.label}) requires owner spend approval under $${"%.2f".format(policy.currentAutoSpendLimitUsd)} policy.",
            reasonFa = "تولید تصویر واقعی با هوش مصنوعی (${validated.modelId}) تحت سیاست بودجه $${"%.2f".format(policy.currentAutoSpendLimitUsd)} نیازمند تایید هزینه مالک است.",
            status = ApprovalStatus.PENDING.name,
            isExecuted = false,
            isSimulated = false,
            createdAtEpochMs = now,
            updatedAtEpochMs = now,
        )

        db.withTransaction {
            db.paidInferenceApprovalDao().insert(approvalEntity)
            db.imageGenerationJobDao().upsert(jobEntity)
            db.auditLogDao().insert(
                AuditLogEntity(
                    id = "aud-${UUID.randomUUID().toString().take(8)}",
                    actor = "ImageStudio:${validated.persona.name}",
                    action = "IMAGE_BUDGET_APPROVAL_REQUIRED",
                    target = "$jobId -> $approvalId (${validated.modelId})",
                    outcome = "PAUSED_ZERO_BUDGET_EST_${"%.3f".format(cost.estimatedCostUsd)}",
                    timestampEpochMs = now,
                )
            )
        }

        return Result.success(
            ImageGenerationSubmitOutcome(
                jobId = jobId,
                requiresBudgetApproval = true,
                estimatedCostUsd = cost.estimatedCostUsd,
                approvalId = approvalId,
            )
        )
    }

    override suspend fun approveJobBudget(jobId: String): Boolean {
        val job = db.imageGenerationJobDao().getById(jobId) ?: return false
        val approvalId = job.approvalId ?: return false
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
                db.auditLogDao().insert(
                    AuditLogEntity(
                        id = "aud-${UUID.randomUUID().toString().take(8)}",
                        actor = "Founder (Spending Gate)",
                        action = "IMAGE_BUDGET_APPROVED_NOT_EXECUTED",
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
        val job = db.imageGenerationJobDao().getById(jobId)
            ?: return Result.failure(IllegalArgumentException("Image job '$jobId' not found."))
        val approvalId = job.approvalId
            ?: return Result.failure(IllegalStateException("Image job '$jobId' has no budget approval record."))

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

        val queuedJob = job.copy(
            status = ImageGenerationStatus.QUEUED.name,
            progress = 0.04f,
            stageLabelEn = "Budget approved; queued for Firebase AI Logic...",
            stageLabelFa = "بودجه تایید شد؛ در صف تولید تصویر جمینای...",
            errorMessage = null,
            updatedAtEpochMs = now,
        )
        db.imageGenerationJobDao().upsert(queuedJob)

        val request = queuedJob.toGenerationRequest()
        launchExecution(jobId = jobId, entity = queuedJob, request = request, approvalId = approvalId)
        return Result.success(Unit)
    }

    override suspend fun approveAndExecuteJob(jobId: String): Result<Unit> {
        val job = db.imageGenerationJobDao().getById(jobId)
            ?: return Result.failure(IllegalArgumentException("Image job '$jobId' not found."))
        val approvalId = job.approvalId
            ?: return Result.failure(IllegalStateException("Image job '$jobId' does not require separate budget approval."))
        val approval = db.paidInferenceApprovalDao().getById(approvalId)
            ?: return Result.failure(IllegalStateException("Approval record '$approvalId' not found."))

        if (approval.status == ApprovalStatus.PENDING.name) {
            approveJobBudget(jobId)
        }
        return executeApprovedJob(jobId)
    }

    override suspend fun rejectJobBudget(jobId: String): Boolean {
        val job = db.imageGenerationJobDao().getById(jobId) ?: return false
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
                db.imageGenerationJobDao().upsert(
                    job.copy(
                        status = ImageGenerationStatus.CANCELLED.name,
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
                        action = "IMAGE_BUDGET_REJECTED",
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
        val existing = db.imageGenerationJobDao().getById(jobId)
        if (handle != null) {
            handle.cancelledFlag.set(true)
            withTimeoutOrNull(2_000L) {
                handle.coroutineJob.cancelAndJoin()
            } ?: handle.coroutineJob.cancel()
            cleanupFiles(jobId, existing?.filePath)
            finalizeApprovalCancelledIfExecuting(handle.approvalId)
            markCancelled(jobId, "Cancelled by user")
            return true
        }
        if (existing != null && !runCatching { ImageGenerationStatus.valueOf(existing.status).isTerminal }.getOrDefault(true)) {
            cleanupFiles(jobId, existing.filePath)
            existing.approvalId?.let { approvalId ->
                val approval = db.paidInferenceApprovalDao().getById(approvalId)
                if (approval?.status == ApprovalStatus.PENDING.name) {
                    db.paidInferenceApprovalDao().transitionStatus(
                        proposalId = approvalId,
                        expectedStatus = ApprovalStatus.PENDING.name,
                        newStatus = ApprovalStatus.REJECTED.name,
                        updatedAt = System.currentTimeMillis(),
                    )
                }
            }
            markCancelled(jobId, "Cancelled before execution")
            return true
        }
        return false
    }

    override suspend fun deleteJob(jobId: String): Boolean {
        cancelJob(jobId)
        val existing = db.imageGenerationJobDao().getById(jobId)
        cleanupFiles(jobId, existing?.filePath)
        return db.imageGenerationJobDao().deleteById(jobId) > 0
    }

    private fun launchExecution(
        jobId: String,
        entity: ImageGenerationJobEntity,
        request: ImageGenerationRequest,
        approvalId: String?,
    ) {
        val cancelledFlag = AtomicBoolean(false)
        val jobTempFile = File(tempWorkingRootDir, "$jobId.tmp.png")
        val finalOutputFile = File(outputRootDir, "$jobId.png")
        val finalUriString = uriBuilder(context, finalOutputFile).toString()

        val coroutineJob = repoScope.launch {
            try {
                generationSemaphore.withPermit {
                    if (cancelledFlag.get()) {
                        finalizeApprovalCancelledIfExecuting(approvalId)
                        markCancelled(jobId, "Cancelled before provider execution")
                        return@withPermit
                    }

                    db.imageGenerationJobDao().updateProgress(
                        jobId = jobId,
                        status = ImageGenerationStatus.RUNNING.name,
                        progress = 0.08f,
                        stageEn = "Preparing real AI image request...",
                        stageFa = "در حال آماده‌سازی درخواست تولید تصویر واقعی...",
                        updatedAt = System.currentTimeMillis(),
                    )

                    val result = imagePort.execute(
                        request = request,
                        tempOutputFile = jobTempFile,
                        finalOutputFile = finalOutputFile,
                        finalOutputUriString = finalUriString,
                        onProgress = { progress, stageEn, stageFa ->
                            if (!cancelledFlag.get()) {
                                db.imageGenerationJobDao().updateProgress(
                                    jobId = jobId,
                                    status = ImageGenerationStatus.RUNNING.name,
                                    progress = progress.coerceIn(0.08f, 0.98f),
                                    stageEn = stageEn,
                                    stageFa = stageFa,
                                    updatedAt = System.currentTimeMillis(),
                                )
                            }
                        },
                        isCancelled = { cancelledFlag.get() },
                    )

                    if (cancelledFlag.get()) {
                        cleanupFiles(jobId, finalOutputFile.absolutePath)
                        finalizeApprovalCancelledIfExecuting(approvalId)
                        markCancelled(jobId, "Cancelled by user")
                        return@withPermit
                    }

                    result.onSuccess { generated ->
                        val doneAt = System.currentTimeMillis()
                        val latest = db.imageGenerationJobDao().getById(jobId) ?: entity
                        db.withTransaction {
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
                            db.imageGenerationJobDao().upsert(
                                latest.copy(
                                    status = ImageGenerationStatus.COMPLETED.name,
                                    progress = 1.0f,
                                    stageLabelEn = "Verified real AI image (${generated.outputMetadata.width}×${generated.outputMetadata.height})",
                                    stageLabelFa = "تصویر واقعی تولید و راستی‌آزمایی شد (${generated.outputMetadata.width}×${generated.outputMetadata.height})",
                                    executionMode = generated.executionMode.name,
                                    estimatedCostUsd = generated.costBreakdown.estimatedCostUsd,
                                    actualChargedCostUsd = generated.costBreakdown.actualChargedCostUsd,
                                    actualCostAvailableFromProvider = generated.costBreakdown.actualCostAvailableFromProvider,
                                    pricingNoteEn = generated.costBreakdown.pricingNoteEn,
                                    pricingNoteFa = generated.costBreakdown.pricingNoteFa,
                                    outputUriString = generated.outputMetadata.outputUriString,
                                    filePath = generated.outputMetadata.filePath,
                                    fileSizeBytes = generated.outputMetadata.fileSizeBytes,
                                    width = generated.outputMetadata.width,
                                    height = generated.outputMetadata.height,
                                    mimeType = generated.outputMetadata.mimeType,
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
                                    routingKind = "EXTERNAL_CLOUD_IMAGE",
                                    fallbackTriggered = false,
                                    fallbackReason = null,
                                    inputTokens = request.prompt.length / 4,
                                    outputTokens = 1,
                                    estimatedApiCostUsd = generated.costBreakdown.estimatedCostUsd,
                                    estimatedInfraCostUsd = 0.0,
                                    isSimulated = generated.executionMode != ImageExecutionMode.REAL_PROVIDER_GENERATION,
                                    timestampEpochMs = doneAt,
                                )
                            )
                            db.auditLogDao().insert(
                                AuditLogEntity(
                                    id = "aud-${UUID.randomUUID().toString().take(8)}",
                                    actor = "ImageStudio:${request.persona.name}",
                                    action = "REAL_AI_IMAGE_COMPLETED",
                                    target = "$jobId (${generated.modelId}, ${generated.outputMetadata.width}x${generated.outputMetadata.height})",
                                    outcome = "VERIFIED_IMAGE_${generated.outputMetadata.fileSizeBytes}B",
                                    timestampEpochMs = doneAt,
                                )
                            )
                        }
                    }.onFailure { err ->
                        cleanupFiles(jobId, finalOutputFile.absolutePath)
                        if (cancelledFlag.get() || err is CancellationException || err is InterruptedException) {
                            finalizeApprovalCancelledIfExecuting(approvalId)
                            markCancelled(jobId, "Cancelled by user")
                        } else {
                            finalizeApprovalFailedIfExecuting(approvalId)
                            markFailed(jobId, entity, err.message ?: "Real AI image generation failed.")
                        }
                    }
                }
            } catch (t: Throwable) {
                withContext(NonCancellable) {
                    cleanupFiles(jobId, finalOutputFile.absolutePath)
                    if (cancelledFlag.get() || t is CancellationException || t is InterruptedException) {
                        finalizeApprovalCancelledIfExecuting(approvalId)
                        markCancelled(jobId, "Cancelled by user")
                    } else {
                        finalizeApprovalFailedIfExecuting(approvalId)
                        markFailed(jobId, entity, t.message ?: "Unexpected image generation error.")
                    }
                }
            } finally {
                withContext(NonCancellable) {
                    runCatching { jobTempFile.delete() }
                    activeJobs.remove(jobId)
                }
            }
        }

        activeJobs[jobId] = RunningImageHandle(
            cancelledFlag = cancelledFlag,
            approvalId = approvalId,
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
        val existing = db.imageGenerationJobDao().getById(jobId) ?: return
        if (existing.status == ImageGenerationStatus.COMPLETED.name) return
        db.imageGenerationJobDao().upsert(
            existing.copy(
                status = ImageGenerationStatus.CANCELLED.name,
                stageLabelEn = reason,
                stageLabelFa = "تولید تصویر لغو شد",
                errorMessage = null,
                updatedAtEpochMs = now,
            )
        )
        db.auditLogDao().insert(
            AuditLogEntity(
                id = "aud-${UUID.randomUUID().toString().take(8)}",
                actor = "ImageStudio",
                action = "IMAGE_GENERATION_CANCELLED",
                target = jobId,
                outcome = "CANCELLED_CLEANUP",
                timestampEpochMs = now,
            )
        )
    }

    private suspend fun markFailed(jobId: String, fallback: ImageGenerationJobEntity, message: String) {
        val now = System.currentTimeMillis()
        val existing = db.imageGenerationJobDao().getById(jobId) ?: fallback
        db.imageGenerationJobDao().upsert(
            existing.copy(
                status = ImageGenerationStatus.FAILED.name,
                stageLabelEn = "Image generation failed",
                stageLabelFa = "خطا در تولید تصویر",
                errorMessage = message,
                updatedAtEpochMs = now,
            )
        )
        db.auditLogDao().insert(
            AuditLogEntity(
                id = "aud-${UUID.randomUUID().toString().take(8)}",
                actor = "ImageStudio",
                action = "REAL_AI_IMAGE_FAILED",
                target = jobId,
                outcome = message.take(80),
                timestampEpochMs = now,
            )
        )
    }

    private fun cleanupFiles(jobId: String, finalFilePath: String?) {
        runCatching { File(tempWorkingRootDir, "$jobId.tmp.png").delete() }
        runCatching { File(outputRootDir, "$jobId.png").delete() }
        finalFilePath?.let { path -> runCatching { File(path).delete() } }
    }

    private fun buildSafeJobTitle(request: ImageGenerationRequest): String {
        val explicit = request.title.trim()
        if (explicit.isNotEmpty()) return explicit.take(64)
        return if (request.dataClassification.isSensitiveOwnerData) {
            "Protected Owner Image (${request.aspectRatio.apiLabel})"
        } else {
            request.prompt.trim().take(48)
        }
    }

    private fun createJobEntity(
        jobId: String,
        safeTitle: String,
        request: ImageGenerationRequest,
        provider: ImageGenerationProvider,
        cost: ImageCostBreakdown,
        status: ImageGenerationStatus,
        stageEn: String,
        stageFa: String,
        approvalId: String?,
        now: Long,
    ): ImageGenerationJobEntity = ImageGenerationJobEntity(
        jobId = jobId,
        title = safeTitle,
        prompt = request.prompt,
        negativePrompt = request.negativePrompt,
        persona = request.persona.name,
        aspectRatio = request.aspectRatio.name,
        resolution = request.resolution.name,
        providerId = provider.providerId,
        modelId = request.modelId,
        status = status.name,
        progress = 0f,
        stageLabelEn = stageEn,
        stageLabelFa = stageFa,
        executionMode = provider.executionMode.name,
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
        width = null,
        height = null,
        mimeType = null,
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

private fun ImageGenerationJobEntity.toGenerationRequest(): ImageGenerationRequest =
    ImageGenerationRequest(
        jobId = jobId,
        persona = runCatching { AfrinaPersona.valueOf(persona) }.getOrDefault(AfrinaPersona.ARCHITECT_STRATEGIST),
        title = title,
        prompt = prompt,
        negativePrompt = negativePrompt,
        aspectRatio = runCatching { ImageAspectRatioOption.valueOf(aspectRatio) }.getOrDefault(ImageAspectRatioOption.SQUARE_1_1),
        resolution = runCatching { ImageResolutionOption.valueOf(resolution) }.getOrDefault(ImageResolutionOption.RES_1K),
        modelId = modelId,
        dataClassification = runCatching { DataClassification.valueOf(dataClassification) }.getOrDefault(DataClassification.PUBLIC_OR_SYNTHETIC),
        explicitSensitiveDataAuthorized = explicitSensitiveAuthorized,
        explicitBudgetApprovalId = approvalId,
    )

private fun ImageGenerationJobEntity.toDomain(): ImageGenerationJob {
    val parsedStatus = runCatching { ImageGenerationStatus.valueOf(status) }.getOrDefault(ImageGenerationStatus.FAILED)
    val parsedMode = runCatching { ImageExecutionMode.valueOf(executionMode) }.getOrDefault(ImageExecutionMode.REAL_PROVIDER_GENERATION)
    val parsedPersona = runCatching { AfrinaPersona.valueOf(persona) }.getOrDefault(AfrinaPersona.ARCHITECT_STRATEGIST)
    val parsedAspect = runCatching { ImageAspectRatioOption.valueOf(aspectRatio) }.getOrDefault(ImageAspectRatioOption.SQUARE_1_1)
    val parsedRes = runCatching { ImageResolutionOption.valueOf(resolution) }.getOrDefault(ImageResolutionOption.RES_1K)
    val parsedClassification = runCatching { DataClassification.valueOf(dataClassification) }.getOrDefault(DataClassification.PUBLIC_OR_SYNTHETIC)

    val metadata = if (parsedStatus == ImageGenerationStatus.COMPLETED &&
        outputUriString != null &&
        filePath != null &&
        fileSizeBytes != null &&
        width != null &&
        height != null &&
        mimeType != null &&
        sha256Hex != null &&
        verifiedAtEpochMs != null
    ) {
        ImageOutputMetadata(
            outputUriString = outputUriString,
            filePath = filePath,
            fileSizeBytes = fileSizeBytes,
            width = width,
            height = height,
            mimeType = mimeType,
            sha256Hex = sha256Hex,
            verifiedAtEpochMs = verifiedAtEpochMs,
        )
    } else {
        null
    }

    return ImageGenerationJob(
        jobId = jobId,
        title = title,
        prompt = prompt,
        negativePrompt = negativePrompt,
        persona = parsedPersona,
        aspectRatio = parsedAspect,
        resolution = parsedRes,
        providerId = providerId,
        modelId = modelId,
        status = parsedStatus,
        progress = progress,
        stageLabelEn = stageLabelEn,
        stageLabelFa = stageLabelFa,
        executionMode = parsedMode,
        costBreakdown = ImageCostBreakdown(
            estimatedCostUsd = estimatedCostUsd,
            actualChargedCostUsd = actualChargedCostUsd,
            actualCostAvailableFromProvider = actualCostAvailableFromProvider,
            pricingNoteEn = pricingNoteEn,
            pricingNoteFa = pricingNoteFa,
        ),
        approvalId = approvalId,
        dataClassification = parsedClassification,
        outputMetadata = metadata,
        errorMessage = errorMessage,
        createdAtEpochMs = createdAtEpochMs,
        updatedAtEpochMs = updatedAtEpochMs,
    )
}
