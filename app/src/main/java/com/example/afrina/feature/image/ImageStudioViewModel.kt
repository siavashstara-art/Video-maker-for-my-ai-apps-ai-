package com.example.afrina.feature.image

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.afrina.core.domain.ImageGenerationRepository
import com.example.afrina.core.image.DEFAULT_IMAGE_MODEL_ID
import com.example.afrina.core.image.ImageAspectRatioOption
import com.example.afrina.core.image.ImageCostBreakdown
import com.example.afrina.core.image.ImageExecutionMode
import com.example.afrina.core.image.ImageGenerationCapabilities
import com.example.afrina.core.image.ImageGenerationJob
import com.example.afrina.core.image.ImageGenerationRequest
import com.example.afrina.core.image.ImageResolutionOption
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

data class ImageStudioUiState(
    val prompt: String = "",
    val negativePrompt: String = "",
    val selectedPersona: AfrinaPersona = AfrinaPersona.ARCHITECT_STRATEGIST,
    val selectedModelId: String = DEFAULT_IMAGE_MODEL_ID,
    val selectedAspectRatio: ImageAspectRatioOption = ImageAspectRatioOption.SQUARE_1_1,
    val selectedResolution: ImageResolutionOption = ImageResolutionOption.RES_1K,
    val dataClassification: DataClassification = DataClassification.PUBLIC_OR_SYNTHETIC,
    val explicitSensitiveAuthorized: Boolean = false,
    val providerId: String = "",
    val providerDisplayName: String = "",
    val providerExecutionMode: ImageExecutionMode = ImageExecutionMode.REAL_PROVIDER_GENERATION,
    val providerConfigured: Boolean = false,
    val providerStatusNoteEn: String = "",
    val providerStatusNoteFa: String = "",
    val capabilities: ImageGenerationCapabilities = ImageGenerationCapabilities(),
    val spendingPolicy: OwnerSpendingPolicy = OwnerSpendingPolicy(),
    val liveCostEstimate: ImageCostBreakdown? = null,
    val isSubmitting: Boolean = false,
    val feedbackMessage: String? = null,
    val jobs: List<ImageGenerationJob> = emptyList(),
)

class ImageStudioViewModel(
    private val appContext: Context,
    private val repository: ImageGenerationRepository,
) : ViewModel() {

    private val draftState = MutableStateFlow(createInitialDraft())

    val uiState: StateFlow<ImageStudioUiState> = combine(
        draftState,
        repository.observeSpendingPolicy(),
        repository.observeJobs(),
    ) { draft, policy, jobs ->
        val estimate = repository.estimateCost(draft.toRequest())
        draft.copy(
            spendingPolicy = policy,
            liveCostEstimate = estimate,
            jobs = jobs,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = createInitialDraft(),
    )

    private fun createInitialDraft(): ImageStudioUiState {
        val provider = repository.providerMetadata()
        val base = ImageStudioUiState(
            providerId = provider.providerId,
            providerDisplayName = provider.displayName,
            providerExecutionMode = provider.executionMode,
            providerConfigured = provider.isConfiguredForRuntime(),
            providerStatusNoteEn = provider.configurationStatusNoteEn(),
            providerStatusNoteFa = provider.configurationStatusNoteFa(),
            capabilities = provider.capabilities,
        )
        return base.copy(liveCostEstimate = repository.estimateCost(base.toRequest()))
    }

    fun updatePrompt(value: String) {
        draftState.update { it.copy(prompt = value, feedbackMessage = null) }
    }

    fun updateNegativePrompt(value: String) {
        draftState.update { it.copy(negativePrompt = value, feedbackMessage = null) }
    }

    fun selectPersona(persona: AfrinaPersona) {
        draftState.update { it.copy(selectedPersona = persona, feedbackMessage = null) }
    }

    fun selectModel(modelId: String) {
        draftState.update { it.copy(selectedModelId = modelId, feedbackMessage = null) }
    }

    fun selectAspectRatio(aspectRatio: ImageAspectRatioOption) {
        draftState.update { it.copy(selectedAspectRatio = aspectRatio, feedbackMessage = null) }
    }

    fun selectResolution(resolution: ImageResolutionOption) {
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

    fun submitImageRequest() {
        val snapshot = uiState.value
        if (snapshot.isSubmitting) return
        viewModelScope.launch {
            draftState.update { it.copy(isSubmitting = true, feedbackMessage = null) }
            val result = repository.submitImageJob(snapshot.toRequest())
            result.onSuccess { outcome ->
                val message = if (outcome.requiresBudgetApproval) {
                    "Job queued for owner spend approval (~$${"%.3f".format(outcome.estimatedCostUsd)} USD est.). Tap Approve Spend & Generate below."
                } else {
                    "Image generation queued (${outcome.jobId})."
                }
                draftState.update { it.copy(isSubmitting = false, feedbackMessage = message) }
            }.onFailure { err ->
                draftState.update {
                    it.copy(
                        isSubmitting = false,
                        feedbackMessage = err.message ?: "Image request could not be submitted.",
                    )
                }
            }
        }
    }

    fun approveAndExecuteJob(jobId: String) {
        viewModelScope.launch {
            val result = repository.approveAndExecuteJob(jobId)
            result.onFailure { err ->
                draftState.update {
                    it.copy(feedbackMessage = err.message ?: "Could not execute approved job.")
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

    fun copyImageToUri(job: ImageGenerationJob, destinationUri: Uri) {
        val path = job.outputMetadata?.filePath ?: return
        viewModelScope.launch {
            val copyResult = withContext(Dispatchers.IO) {
                runCatching {
                    val sourceFile = File(path)
                    check(sourceFile.exists()) { "Image file missing on disk." }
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
                        onSuccess = { "PNG saved to selected location." },
                        onFailure = { err -> err.message ?: "Failed to export PNG." },
                    )
                )
            }
        }
    }
}

private fun ImageStudioUiState.toRequest(): ImageGenerationRequest =
    ImageGenerationRequest(
        persona = selectedPersona,
        title = prompt.trim().take(48),
        prompt = prompt,
        negativePrompt = negativePrompt,
        aspectRatio = selectedAspectRatio,
        resolution = selectedResolution,
        modelId = selectedModelId,
        dataClassification = dataClassification,
        explicitSensitiveDataAuthorized = explicitSensitiveAuthorized,
    )
