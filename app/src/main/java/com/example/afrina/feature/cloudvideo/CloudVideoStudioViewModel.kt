package com.example.afrina.feature.cloudvideo

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.afrina.core.cloudvideo.CloudVideoAspectRatio
import com.example.afrina.core.cloudvideo.CloudVideoCostBreakdown
import com.example.afrina.core.cloudvideo.CloudVideoExecutionMode
import com.example.afrina.core.cloudvideo.CloudVideoModelCatalogEntry
import com.example.afrina.core.cloudvideo.CloudVideoResolution
import com.example.afrina.core.cloudvideo.DEFAULT_CLOUD_VIDEO_MODEL_ID
import com.example.afrina.core.cloudvideo.VideoGenerationJob
import com.example.afrina.core.cloudvideo.VideoGenerationProviderCapabilities
import com.example.afrina.core.cloudvideo.VideoGenerationRequest
import com.example.afrina.core.domain.CloudVideoGenerationRepository
import com.example.afrina.core.model.AfrinaPersona
import com.example.afrina.core.model.DataClassification
import com.example.afrina.core.model.OwnerSpendingPolicy
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

data class CloudVideoStudioUiState(
    val prompt: String = "",
    val referenceImageUriString: String? = null,
    val motionGuidance: String = "",
    val styleGuidance: String = "",
    val selectedPersona: AfrinaPersona = AfrinaPersona.ARCHITECT_STRATEGIST,
    val selectedModelId: String = DEFAULT_CLOUD_VIDEO_MODEL_ID,
    val selectedAspectRatio: CloudVideoAspectRatio = CloudVideoAspectRatio.LANDSCAPE_16_9,
    val selectedDurationSeconds: Int = 5,
    val selectedResolution: CloudVideoResolution = CloudVideoResolution.RES_720P,
    val dataClassification: DataClassification = DataClassification.PUBLIC_OR_SYNTHETIC,
    val explicitSensitiveAuthorized: Boolean = false,
    val providerId: String = "",
    val providerDisplayName: String = "",
    val providerExecutionMode: CloudVideoExecutionMode = CloudVideoExecutionMode.BACKEND_GATEWAY_REQUIRED,
    val providerConfigured: Boolean = false,
    val gatewayConnected: Boolean = false,
    val requiredEndpointContract: String = "",
    val providerStatusNoteEn: String = "",
    val providerStatusNoteFa: String = "",
    val transportStatusNoteEn: String = "",
    val transportStatusNoteFa: String = "",
    val capabilities: VideoGenerationProviderCapabilities = VideoGenerationProviderCapabilities(),
    val spendingPolicy: OwnerSpendingPolicy = OwnerSpendingPolicy(),
    val liveCostEstimate: CloudVideoCostBreakdown? = null,
    val isSubmitting: Boolean = false,
    val feedbackMessage: String? = null,
    val jobs: List<VideoGenerationJob> = emptyList(),
) {
    val activeModelSpec: CloudVideoModelCatalogEntry?
        get() = capabilities.modelOrNull(selectedModelId) ?: capabilities.supportedModels.firstOrNull()
}

class CloudVideoStudioViewModel(
    private val appContext: Context,
    private val repository: CloudVideoGenerationRepository,
) : ViewModel() {

    private val draftState = MutableStateFlow(createInitialDraft())

    val uiState: StateFlow<CloudVideoStudioUiState> = combine(
        draftState,
        repository.observeSpendingPolicy(),
        repository.observeJobs(),
    ) { draft, policy, jobs ->
        val estimate = repository.estimateCost(draft.toRequest())
        val provider = repository.providerMetadata()
        val transport = repository.transportMetadata()
        draft.copy(
            providerExecutionMode = provider.executionMode,
            providerConfigured = provider.isConfiguredForRuntime(),
            gatewayConnected = transport.isGatewayConnected,
            requiredEndpointContract = transport.requiredEndpointContract,
            providerStatusNoteEn = provider.configurationStatusNoteEn(),
            providerStatusNoteFa = provider.configurationStatusNoteFa(),
            transportStatusNoteEn = transport.statusDescriptionEn(),
            transportStatusNoteFa = transport.statusDescriptionFa(),
            spendingPolicy = policy,
            liveCostEstimate = estimate,
            jobs = jobs,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = createInitialDraft(),
    )

    private fun createInitialDraft(): CloudVideoStudioUiState {
        val provider = repository.providerMetadata()
        val transport = repository.transportMetadata()
        val caps = provider.capabilities
        val firstModel = caps.modelOrNull(DEFAULT_CLOUD_VIDEO_MODEL_ID) ?: caps.supportedModels.firstOrNull()
        val base = CloudVideoStudioUiState(
            providerId = provider.providerId,
            providerDisplayName = provider.displayName,
            providerExecutionMode = provider.executionMode,
            providerConfigured = provider.isConfiguredForRuntime(),
            gatewayConnected = transport.isGatewayConnected,
            requiredEndpointContract = transport.requiredEndpointContract,
            providerStatusNoteEn = provider.configurationStatusNoteEn(),
            providerStatusNoteFa = provider.configurationStatusNoteFa(),
            transportStatusNoteEn = transport.statusDescriptionEn(),
            transportStatusNoteFa = transport.statusDescriptionFa(),
            capabilities = caps,
            selectedModelId = firstModel?.modelId ?: DEFAULT_CLOUD_VIDEO_MODEL_ID,
            selectedAspectRatio = firstModel?.supportedAspectRatios?.firstOrNull() ?: CloudVideoAspectRatio.LANDSCAPE_16_9,
            selectedDurationSeconds = firstModel?.supportedDurationsSeconds?.firstOrNull() ?: 5,
            selectedResolution = firstModel?.supportedResolutions?.firstOrNull() ?: CloudVideoResolution.RES_720P,
        )
        return base.copy(liveCostEstimate = repository.estimateCost(base.toRequest()))
    }

    fun updatePrompt(value: String) {
        draftState.update { it.copy(prompt = value, feedbackMessage = null) }
    }

    fun updateMotionGuidance(value: String) {
        draftState.update { it.copy(motionGuidance = value, feedbackMessage = null) }
    }

    fun updateStyleGuidance(value: String) {
        draftState.update { it.copy(styleGuidance = value, feedbackMessage = null) }
    }

    fun setReferenceImageUri(uri: Uri?) {
        draftState.update { it.copy(referenceImageUriString = uri?.toString(), feedbackMessage = null) }
    }

    fun selectPersona(persona: AfrinaPersona) {
        draftState.update { it.copy(selectedPersona = persona, feedbackMessage = null) }
    }

    fun selectModel(modelId: String) {
        draftState.update { current ->
            val modelSpec = current.capabilities.modelOrNull(modelId)
            val safeAspect = if (modelSpec != null && current.selectedAspectRatio !in modelSpec.supportedAspectRatios) {
                modelSpec.supportedAspectRatios.firstOrNull() ?: current.selectedAspectRatio
            } else {
                current.selectedAspectRatio
            }
            val safeDuration = if (modelSpec != null && current.selectedDurationSeconds !in modelSpec.supportedDurationsSeconds) {
                modelSpec.supportedDurationsSeconds.firstOrNull() ?: current.selectedDurationSeconds
            } else {
                current.selectedDurationSeconds
            }
            val safeResolution = if (modelSpec != null && current.selectedResolution !in modelSpec.supportedResolutions) {
                modelSpec.supportedResolutions.firstOrNull() ?: current.selectedResolution
            } else {
                current.selectedResolution
            }
            current.copy(
                selectedModelId = modelId,
                selectedAspectRatio = safeAspect,
                selectedDurationSeconds = safeDuration,
                selectedResolution = safeResolution,
                feedbackMessage = null,
            )
        }
    }

    fun selectAspectRatio(aspectRatio: CloudVideoAspectRatio) {
        draftState.update { it.copy(selectedAspectRatio = aspectRatio, feedbackMessage = null) }
    }

    fun selectDurationSeconds(seconds: Int) {
        draftState.update { it.copy(selectedDurationSeconds = seconds, feedbackMessage = null) }
    }

    fun selectResolution(resolution: CloudVideoResolution) {
        draftState.update { it.copy(selectedResolution = resolution, feedbackMessage = null) }
    }

    fun selectDataClassification(classification: DataClassification) {
        draftState.update {
            it.copy(
                dataClassification = classification,
                explicitSensitiveAuthorized = if (!classification.isSensitiveOwnerData) false else it.explicitSensitiveAuthorized,
                feedbackMessage = null,
            )
        }
    }

    fun setSensitiveDataAuthorized(authorized: Boolean) {
        draftState.update { it.copy(explicitSensitiveAuthorized = authorized, feedbackMessage = null) }
    }

    fun dismissFeedback() {
        draftState.update { it.copy(feedbackMessage = null) }
    }

    fun submitCloudVideoRequest() {
        val snapshot = uiState.value
        if (snapshot.isSubmitting) return
        viewModelScope.launch {
            draftState.update { it.copy(isSubmitting = true, feedbackMessage = null) }
            val result = repository.submitCloudVideoJob(snapshot.toRequest())
            result.onSuccess { outcome ->
                val message = when {
                    outcome.deduplicated -> "Existing matching job reused (${outcome.jobId}) to prevent duplicate billing."
                    outcome.requiresBudgetApproval -> "Pending owner approval under $${"%.2f".format(snapshot.spendingPolicy.currentAutoSpendLimitUsd)} budget policy (~$${"%.2f".format(outcome.estimatedCostUsd)} est.). Tap Approve Spend & Generate Video below."
                    else -> "Cloud video operation submitted (${outcome.jobId})."
                }
                draftState.update { it.copy(isSubmitting = false, feedbackMessage = message) }
            }.onFailure { err ->
                draftState.update {
                    it.copy(
                        isSubmitting = false,
                        feedbackMessage = err.message ?: "Cloud video request could not be submitted.",
                    )
                }
            }
        }
    }

    fun approveAndExecuteJob(jobId: String) {
        viewModelScope.launch {
            val res = repository.approveAndExecuteJob(jobId)
            res.onFailure { err ->
                draftState.update {
                    it.copy(feedbackMessage = err.message ?: "Failed to execute approved cloud video job.")
                }
            }
        }
    }

    fun rejectJobBudget(jobId: String) {
        viewModelScope.launch {
            repository.rejectJobBudget(jobId)
        }
    }

    fun cancelJob(jobId: String) {
        viewModelScope.launch {
            repository.cancelJob(jobId)
        }
    }

    fun deleteJob(jobId: String) {
        viewModelScope.launch {
            repository.deleteJob(jobId)
        }
    }

    fun copyVideoToUri(job: VideoGenerationJob, destinationUri: Uri) {
        val path = job.outputMetadata?.filePath ?: return
        viewModelScope.launch {
            val copyResult = withContext(Dispatchers.IO) {
                runCatching {
                    val sourceFile = File(path)
                    check(sourceFile.exists()) { "Video file missing on disk." }
                    appContext.contentResolver.openOutputStream(destinationUri)?.use { out ->
                        sourceFile.inputStream().use { input ->
                            input.copyTo(out)
                        }
                    } ?: error("Cannot open destination output stream.")
                }
            }
            draftState.update {
                it.copy(
                    feedbackMessage = copyResult.fold(
                        onSuccess = { "MP4 saved to selected location." },
                        onFailure = { err -> err.message ?: "Failed to export MP4." },
                    )
                )
            }
        }
    }
}

private fun CloudVideoStudioUiState.toRequest(): VideoGenerationRequest =
    VideoGenerationRequest(
        persona = selectedPersona,
        title = prompt.trim().take(48),
        prompt = prompt,
        referenceImageUriString = referenceImageUriString,
        motionGuidance = motionGuidance,
        styleGuidance = styleGuidance,
        aspectRatio = selectedAspectRatio,
        durationSeconds = selectedDurationSeconds,
        resolution = selectedResolution,
        providerId = providerId,
        modelId = selectedModelId,
        dataClassification = dataClassification,
        explicitSensitiveDataAuthorized = explicitSensitiveAuthorized,
    )
