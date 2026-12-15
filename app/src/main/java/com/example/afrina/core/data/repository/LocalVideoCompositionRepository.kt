package com.example.afrina.core.data.repository

import android.content.Context
import android.net.Uri
import androidx.core.content.FileProvider
import com.example.afrina.core.data.local.AfrinaDatabase
import com.example.afrina.core.data.local.AuditLogEntity
import com.example.afrina.core.data.local.VideoCompositionJobEntity
import com.example.afrina.core.domain.VideoCompositionRepository
import com.example.afrina.core.video.AudioMuxStatus
import com.example.afrina.core.video.VideoCompositionJob
import com.example.afrina.core.video.VideoCompositionPort
import com.example.afrina.core.video.VideoCompositionRequest
import com.example.afrina.core.video.VideoExecutionMode
import com.example.afrina.core.video.VideoJobStatus
import com.example.afrina.core.video.VideoOrientation
import com.example.afrina.core.video.VideoOutputMetadata
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.Flow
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
 * Persistent asynchronous local video/audio composition repository.
 * - Retains job identity & state in Room [AfrinaDatabase.videoCompositionJobDao] across Activity/UI lifecycles
 * - Runs encoding on bounded background dispatcher (never blocking main thread)
 * - Enforces single active encode concurrency (`Semaphore(1)`) for mid-range device thermal/RAM safety
 * - Guarantees temp-file cleanup on cancellation or failure and verifies MP4 output before COMPLETED
 */
class LocalVideoCompositionRepository(
    private val context: Context,
    private val db: AfrinaDatabase,
    private val composer: VideoCompositionPort,
    private val workerDispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val outputRootDir: File = File(context.filesDir, "afrina_videos"),
    private val tempWorkingRootDir: File = File(context.cacheDir, "afrina_video_tmp"),
    private val uriBuilder: (Context, File) -> Uri = { ctx, file ->
        runCatching {
            FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", file)
        }.getOrElse { Uri.fromFile(file) }
    },
) : VideoCompositionRepository {

    private val repoScope = CoroutineScope(SupervisorJob() + workerDispatcher)
    private val activeJobs = ConcurrentHashMap<String, RunningJobHandle>()
    private val encodeSemaphore = Semaphore(permits = 1)

    private data class RunningJobHandle(
        val cancelledFlag: AtomicBoolean,
        val coroutineJob: Job,
    )

    override fun observeJobs(): Flow<List<VideoCompositionJob>> =
        db.videoCompositionJobDao().observeAll().map { entities ->
            entities.map { it.toDomain() }
        }

    override suspend fun submitComposition(request: VideoCompositionRequest): Result<String> {
        val jobId = request.jobId.ifBlank { "vid-${UUID.randomUUID().toString().take(8)}" }
        val normalizedRequest = request.copy(jobId = jobId)

        if (!outputRootDir.exists()) outputRootDir.mkdirs()
        if (!tempWorkingRootDir.exists()) tempWorkingRootDir.mkdirs()

        // Validate inputs, codecs, dimensions, and free storage BEFORE queuing a job
        val validation = withContext(workerDispatcher) {
            composer.validateRequest(normalizedRequest, outputRootDir)
        }
        val validatedPlan = validation.getOrElse { err ->
            val now = System.currentTimeMillis()
            db.auditLogDao().insert(
                AuditLogEntity(
                    id = "aud-${UUID.randomUUID().toString().take(8)}",
                    actor = "VideoStudio",
                    action = "LOCAL_VIDEO_VALIDATION_REJECTED",
                    target = jobId,
                    outcome = err.message?.take(80) ?: "INVALID_REQUEST",
                    timestampEpochMs = now,
                )
            )
            return Result.failure(err)
        }

        val now = System.currentTimeMillis()
        val initialAudioStatus = if (validatedPlan.audio != null) {
            AudioMuxStatus.NO_AUDIO_REQUESTED // becomes AUDIO_MUXED_AAC only after actual mux & verification
        } else {
            AudioMuxStatus.NO_AUDIO_REQUESTED
        }

        val queuedEntity = VideoCompositionJobEntity(
            jobId = jobId,
            title = normalizedRequest.title.ifBlank { "AFRINA Video Export" },
            status = VideoJobStatus.QUEUED.name,
            progress = 0f,
            stageLabelEn = "Queued for local MediaCodec export",
            stageLabelFa = "در صف کدگذاری محلی MP4",
            executionMode = composer.executionMode.name,
            engineLabel = composer.engineName,
            orientation = normalizedRequest.orientation.name,
            imageCount = validatedPlan.images.size,
            audioAttached = validatedPlan.audio != null,
            audioStatus = initialAudioStatus.name,
            outputUriString = null,
            filePath = null,
            fileSizeBytes = null,
            durationMs = null,
            width = null,
            height = null,
            hasVideoTrack = null,
            hasAudioTrack = null,
            videoMimeType = null,
            audioMimeType = null,
            verifiedAtEpochMs = null,
            errorMessage = null,
            createdAtEpochMs = now,
            updatedAtEpochMs = now,
        )
        db.videoCompositionJobDao().upsert(queuedEntity)

        val cancelledFlag = AtomicBoolean(false)
        val jobTempDir = File(tempWorkingRootDir, jobId)
        val finalMp4File = File(outputRootDir, "$jobId.mp4")
        val finalUriString = uriBuilder(context, finalMp4File).toString()

        val coroutineJob = repoScope.launch {
            try {
                encodeSemaphore.withPermit {
                    if (cancelledFlag.get()) {
                        markCancelled(jobId, "Cancelled before encoding started")
                        return@withPermit
                    }

                    db.videoCompositionJobDao().updateProgress(
                        jobId = jobId,
                        status = VideoJobStatus.RUNNING.name,
                        progress = 0.02f,
                        stageEn = "Initializing MediaCodec encoder...",
                        stageFa = "در حال آماده‌سازی کدگذار ویدیو...",
                        updatedAt = System.currentTimeMillis(),
                    )

                    var lastPersistedProgress = 0f
                    val result = composer.compose(
                        plan = validatedPlan,
                        tempWorkingDir = jobTempDir,
                        finalOutputFile = finalMp4File,
                        finalOutputUriString = finalUriString,
                        onProgress = { progress, stageEn, stageFa ->
                            if (!cancelledFlag.get()) {
                                val clamped = progress.coerceIn(0f, 0.99f)
                                if (clamped >= lastPersistedProgress + 0.03f || clamped >= 0.95f) {
                                    lastPersistedProgress = clamped
                                    db.videoCompositionJobDao().updateProgress(
                                        jobId = jobId,
                                        status = VideoJobStatus.RUNNING.name,
                                        progress = clamped,
                                        stageEn = stageEn,
                                        stageFa = stageFa,
                                        updatedAt = System.currentTimeMillis(),
                                    )
                                }
                            }
                        },
                        isCancelled = { cancelledFlag.get() },
                    )

                    if (cancelledFlag.get()) {
                        runCatching { finalMp4File.delete() }
                        markCancelled(jobId, "Cancelled by user")
                        return@withPermit
                    }

                    result.onSuccess { meta ->
                        val doneAt = System.currentTimeMillis()
                        val existing = db.videoCompositionJobDao().getById(jobId) ?: queuedEntity
                        db.videoCompositionJobDao().upsert(
                            existing.copy(
                                status = VideoJobStatus.COMPLETED.name,
                                progress = 1.0f,
                                stageLabelEn = "Exported & verified playable MP4",
                                stageLabelFa = "فایل MP4 ساخته و راستی‌آزمایی شد",
                                audioStatus = meta.audioStatus.name,
                                outputUriString = meta.outputUriString,
                                filePath = meta.filePath,
                                fileSizeBytes = meta.fileSizeBytes,
                                durationMs = meta.durationMs,
                                width = meta.width,
                                height = meta.height,
                                hasVideoTrack = meta.hasVideoTrack,
                                hasAudioTrack = meta.hasAudioTrack,
                                videoMimeType = meta.videoMimeType,
                                audioMimeType = meta.audioMimeType,
                                verifiedAtEpochMs = meta.verifiedAtEpochMs,
                                errorMessage = null,
                                updatedAtEpochMs = doneAt,
                            )
                        )
                        runCatching {
                            db.auditLogDao().insert(
                                AuditLogEntity(
                                    id = "aud-${UUID.randomUUID().toString().take(8)}",
                                    actor = "VideoStudio",
                                    action = "LOCAL_VIDEO_EXPORT_COMPLETED",
                                    target = "$jobId (${meta.width}x${meta.height}, audio=${meta.hasAudioTrack})",
                                    outcome = "VERIFIED_MP4_${meta.fileSizeBytes}B",
                                    timestampEpochMs = doneAt,
                                )
                            )
                        }
                    }.onFailure { err ->
                        runCatching { finalMp4File.delete() }
                        if (cancelledFlag.get() || err is CancellationException || err is InterruptedException) {
                            markCancelled(jobId, "Cancelled by user")
                        } else {
                            markFailed(jobId, queuedEntity, err.message ?: "Local MP4 export failed")
                        }
                    }
                }
            } catch (t: Throwable) {
                withContext(NonCancellable) {
                    runCatching { finalMp4File.delete() }
                    if (cancelledFlag.get() || t is CancellationException || t is InterruptedException) {
                        markCancelled(jobId, "Cancelled by user")
                    } else {
                        markFailed(jobId, queuedEntity, t.message ?: "Unexpected composition error")
                    }
                }
            } finally {
                withContext(NonCancellable) {
                    runCatching { jobTempDir.deleteRecursively() }
                    activeJobs.remove(jobId)
                }
            }
        }

        activeJobs[jobId] = RunningJobHandle(cancelledFlag = cancelledFlag, coroutineJob = coroutineJob)
        return Result.success(jobId)
    }

    suspend fun awaitJobFinished(jobId: String) {
        activeJobs[jobId]?.coroutineJob?.join()
    }

    fun cancelAll() {
        repoScope.cancel()
    }

    override suspend fun cancelJob(jobId: String): Boolean {
        val handle = activeJobs[jobId]
        val existing = runCatching { db.videoCompositionJobDao().getById(jobId) }.getOrNull()
        if (handle != null) {
            handle.cancelledFlag.set(true)
            withTimeoutOrNull(2_000L) {
                handle.coroutineJob.cancelAndJoin()
            } ?: handle.coroutineJob.cancel()
            runCatching { File(tempWorkingRootDir, jobId).deleteRecursively() }
            runCatching { File(outputRootDir, "$jobId.mp4").delete() }
            markCancelled(jobId, "Cancelled by user")
            return true
        }
        if (existing != null && !VideoJobStatus.valueOf(existing.status).isTerminal) {
            runCatching { File(tempWorkingRootDir, jobId).deleteRecursively() }
            markCancelled(jobId, "Cancelled before execution")
            return true
        }
        return false
    }

    override suspend fun deleteJob(jobId: String): Boolean {
        cancelJob(jobId)
        val existing = runCatching { db.videoCompositionJobDao().getById(jobId) }.getOrNull()
        existing?.filePath?.let { path ->
            runCatching { File(path).delete() }
        }
        runCatching { File(tempWorkingRootDir, jobId).deleteRecursively() }
        return runCatching { db.videoCompositionJobDao().deleteById(jobId) }.getOrDefault(0) > 0
    }

    private suspend fun markCancelled(jobId: String, reason: String) {
        val now = System.currentTimeMillis()
        runCatching {
            val existing = db.videoCompositionJobDao().getById(jobId) ?: return
            if (existing.status == VideoJobStatus.COMPLETED.name) return
            db.videoCompositionJobDao().upsert(
                existing.copy(
                    status = VideoJobStatus.CANCELLED.name,
                    stageLabelEn = reason,
                    stageLabelFa = "ساخت ویدیو لغو شد",
                    errorMessage = null,
                    updatedAtEpochMs = now,
                )
            )
            db.auditLogDao().insert(
                AuditLogEntity(
                    id = "aud-${UUID.randomUUID().toString().take(8)}",
                    actor = "VideoStudio",
                    action = "LOCAL_VIDEO_EXPORT_CANCELLED",
                    target = jobId,
                    outcome = "CANCELLED_CLEANUP",
                    timestampEpochMs = now,
                )
            )
        }
    }

    private suspend fun markFailed(jobId: String, fallback: VideoCompositionJobEntity, message: String) {
        val now = System.currentTimeMillis()
        runCatching {
            val existing = db.videoCompositionJobDao().getById(jobId) ?: fallback
            val failedAudioStatus = if (existing.audioAttached) AudioMuxStatus.FAILED.name else AudioMuxStatus.NO_AUDIO_REQUESTED.name
            db.videoCompositionJobDao().upsert(
                existing.copy(
                    status = VideoJobStatus.FAILED.name,
                    stageLabelEn = "Export failed",
                    stageLabelFa = "خطا در ساخت ویدیو",
                    audioStatus = failedAudioStatus,
                    errorMessage = message,
                    updatedAtEpochMs = now,
                )
            )
            db.auditLogDao().insert(
                AuditLogEntity(
                    id = "aud-${UUID.randomUUID().toString().take(8)}",
                    actor = "VideoStudio",
                    action = "LOCAL_VIDEO_EXPORT_FAILED",
                    target = jobId,
                    outcome = message.take(80),
                    timestampEpochMs = now,
                )
            )
        }
    }
}

private fun VideoCompositionJobEntity.toDomain(): VideoCompositionJob {
    val parsedStatus = runCatching { VideoJobStatus.valueOf(status) }.getOrDefault(VideoJobStatus.FAILED)
    val parsedMode = runCatching { VideoExecutionMode.valueOf(executionMode) }.getOrDefault(VideoExecutionMode.LOCAL_COMPOSITION)
    val parsedOrientation = runCatching { VideoOrientation.valueOf(orientation) }.getOrDefault(VideoOrientation.PORTRAIT_720P)
    val parsedAudioStatus = runCatching { AudioMuxStatus.valueOf(audioStatus) }.getOrDefault(AudioMuxStatus.NO_AUDIO_REQUESTED)

    val metadata = if (parsedStatus == VideoJobStatus.COMPLETED &&
        outputUriString != null &&
        filePath != null &&
        fileSizeBytes != null &&
        durationMs != null &&
        width != null &&
        height != null &&
        hasVideoTrack == true &&
        videoMimeType != null &&
        verifiedAtEpochMs != null
    ) {
        VideoOutputMetadata(
            outputUriString = outputUriString,
            filePath = filePath,
            fileSizeBytes = fileSizeBytes,
            durationMs = durationMs,
            width = width,
            height = height,
            hasVideoTrack = true,
            hasAudioTrack = hasAudioTrack == true,
            videoMimeType = videoMimeType,
            audioMimeType = audioMimeType,
            audioStatus = parsedAudioStatus,
            verifiedAtEpochMs = verifiedAtEpochMs,
        )
    } else {
        null
    }

    return VideoCompositionJob(
        jobId = jobId,
        title = title,
        status = parsedStatus,
        progress = progress,
        stageLabelEn = stageLabelEn,
        stageLabelFa = stageLabelFa,
        executionMode = parsedMode,
        engineLabel = engineLabel,
        orientation = parsedOrientation,
        imageCount = imageCount,
        audioAttached = audioAttached,
        audioStatus = parsedAudioStatus,
        outputMetadata = metadata,
        errorMessage = errorMessage,
        createdAtEpochMs = createdAtEpochMs,
        updatedAtEpochMs = updatedAtEpochMs,
    )
}
