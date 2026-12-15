package com.example

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollToNode
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.afrina.core.ai.CentralAiProviderRouter
import com.example.afrina.core.ai.FreeTierPrimaryProxyAdapter
import com.example.afrina.core.data.local.AfrinaDatabase
import com.example.afrina.core.data.repository.LocalImageGenerationRepository
import com.example.afrina.core.designsystem.AfrinaTheme
import com.example.afrina.core.image.AndroidImageGenerationOutputVerifier
import com.example.afrina.core.image.DEFAULT_IMAGE_MODELS
import com.example.afrina.core.image.DEFAULT_IMAGE_MODEL_ID
import com.example.afrina.core.image.DefaultImageGenerationPort
import com.example.afrina.core.image.FirebaseAiImageGenerationProvider
import com.example.afrina.core.image.GeneratedProviderImage
import com.example.afrina.core.image.ImageAspectRatioOption
import com.example.afrina.core.image.ImageCostBreakdown
import com.example.afrina.core.image.ImageExecutionMode
import com.example.afrina.core.image.ImageGenerationCapabilities
import com.example.afrina.core.image.ImageGenerationProvider
import com.example.afrina.core.image.ImageGenerationRequest
import com.example.afrina.core.image.ImageGenerationStatus
import com.example.afrina.core.image.ImageResolutionOption
import com.example.afrina.core.model.AfrinaPersona
import com.example.afrina.core.model.AppLanguage
import com.example.afrina.core.model.ApprovalStatus
import com.example.afrina.core.model.DataClassification
import com.example.afrina.core.model.OwnerSpendingPolicy
import com.example.afrina.core.model.ThemePreference
import com.example.afrina.feature.image.ImageStudioScreen
import com.example.afrina.feature.image.ImageStudioUiState
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.io.FileOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ImageGenerationRepositoryTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `firebase provider validates prompts, negative prompts, models, and distinguishes estimated cost`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val provider = FirebaseAiImageGenerationProvider(context)

        assertTrue(provider.validateRequest(ImageGenerationRequest(prompt = "  ")).isFailure)
        assertTrue(provider.validateRequest(ImageGenerationRequest(prompt = "ok")).isFailure)
        assertTrue(
            provider.validateRequest(
                ImageGenerationRequest(prompt = "A geometric terracotta courtyard", modelId = "invented-fake-model")
            ).isFailure
        )

        val valid = provider.validateRequest(
            ImageGenerationRequest(
                prompt = "A sunlit Persian courtyard studio",
                negativePrompt = "blurry watermark",
                aspectRatio = ImageAspectRatioOption.LANDSCAPE_16_9,
                resolution = ImageResolutionOption.RES_2K,
            )
        )
        assertTrue(valid.isSuccess)
        val cost = provider.estimateCost(valid.getOrThrow())
        assertTrue(cost.estimatedCostUsd > 0.0)
        assertFalse(cost.actualCostAvailableFromProvider)
        assertNull(cost.actualChargedCostUsd)
    }

    @Test
    fun `output verifier rejects missing or corrupt files and verifies real PNG bitmaps with SHA256`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val verifier = AndroidImageGenerationOutputVerifier()
        val missing = File(context.cacheDir, "does_not_exist.png")
        assertTrue(verifier.verify(missing, "file://missing").isFailure)

        val corrupt = File(context.cacheDir, "corrupt_image.png").apply {
            writeText("NOT_A_REAL_PNG_FILE_PAYLOAD_CORRUPTED_BYTES_0123456789ABCDEF")
        }
        try {
            assertTrue(verifier.verify(corrupt, "file://corrupt").isFailure)
        } finally {
            corrupt.delete()
        }

        val realPng = File(context.cacheDir, "valid_test_image.png")
        try {
            writeValidPng(realPng, width = 128, height = 96)
            val verified = verifier.verify(realPng, "content://afrina/valid_test_image.png")
            assertTrue(verified.isSuccess)
            val meta = verified.getOrThrow()
            assertEquals(128, meta.width)
            assertEquals(96, meta.height)
            assertEquals("image/png", meta.mimeType)
            assertEquals(64, meta.sha256Hex.length)
            assertTrue(meta.fileSizeBytes > 64L)
        } finally {
            realPng.delete()
        }
    }

    @Test
    fun `privacy gate blocks sensitive prompts without explicit consent and omits raw prompt from audit log`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, AfrinaDatabase::class.java).allowMainThreadQueries().build()
        val outDir = File(context.cacheDir, "img_privacy_out").apply { deleteRecursively(); mkdirs() }
        val tmpDir = File(context.cacheDir, "img_privacy_tmp").apply { deleteRecursively(); mkdirs() }

        try {
            val harnessProvider = HarnessImageProvider(mode = HarnessBehavior.WRITE_VALID_PNG)
            val repo = createRepo(context, db, harnessProvider, outDir, tmpDir)
            val secretPhrase = "SECRET_OWNER_PASSPORT_IMAGE_9911"

            val res = repo.submitImageJob(
                ImageGenerationRequest(
                    prompt = secretPhrase,
                    dataClassification = DataClassification.DIGITAL_TWIN_SENSITIVE,
                    explicitSensitiveDataAuthorized = false,
                )
            )
            assertTrue(res.isFailure)
            assertEquals(0, harnessProvider.callCount)
            assertTrue(db.imageGenerationJobDao().observeAll().first().isEmpty())

            val logs = db.auditLogDao().observeRecent().first()
            assertTrue(logs.any { it.action == "IMAGE_PRIVACY_EXTERNAL_BLOCKED" })
            assertTrue(logs.none { it.target.contains(secretPhrase) || it.outcome.contains(secretPhrase) })
        } finally {
            db.close()
            outDir.deleteRecursively()
            tmpDir.deleteRecursively()
        }
    }

    @Test
    fun `zero auto budget blocks auto execution and completes only after approval and verified output`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, AfrinaDatabase::class.java).allowMainThreadQueries().build()
        val outDir = File(context.cacheDir, "img_budget_out").apply { deleteRecursively(); mkdirs() }
        val tmpDir = File(context.cacheDir, "img_budget_tmp").apply { deleteRecursively(); mkdirs() }

        try {
            val harnessProvider = HarnessImageProvider(mode = HarnessBehavior.WRITE_VALID_PNG)
            val repo = createRepo(context, db, harnessProvider, outDir, tmpDir)

            // 1. Submit under default $0.00 auto-spend policy -> pauses cleanly for budget approval
            val submitResult = repo.submitImageJob(
                ImageGenerationRequest(
                    persona = AfrinaPersona.ARCHITECT_STRATEGIST,
                    prompt = "Minimal warm architectural studio desk",
                    aspectRatio = ImageAspectRatioOption.SQUARE_1_1,
                    resolution = ImageResolutionOption.RES_1K,
                    dataClassification = DataClassification.PUBLIC_OR_SYNTHETIC,
                )
            )
            assertTrue(submitResult.isSuccess)
            val outcome = submitResult.getOrThrow()
            assertTrue(outcome.requiresBudgetApproval)
            assertNotNull(outcome.approvalId)
            assertEquals(0, harnessProvider.callCount)

            val pausedJob = repo.observeJobs().first().first { it.jobId == outcome.jobId }
            assertEquals(ImageGenerationStatus.AWAITING_BUDGET_APPROVAL, pausedJob.status)

            // 2. Approving budget transitions approval PENDING -> APPROVED without auto-calling provider
            assertTrue(repo.approveJobBudget(outcome.jobId))
            assertEquals(0, harnessProvider.callCount)
            val approvalRow = db.paidInferenceApprovalDao().getById(outcome.approvalId!!)!!
            assertEquals(ApprovalStatus.APPROVED.name, approvalRow.status)
            assertFalse(approvalRow.isExecuted)
            assertFalse(approvalRow.isSimulated)

            // 3. Explicit execution calls provider once, verifies PNG, records ledger, marks COMPLETED
            val execResult = repo.executeApprovedJob(outcome.jobId)
            assertTrue(execResult.isSuccess)

            val completedJob = waitForTerminalStatus(repo, outcome.jobId)
            assertEquals(ImageGenerationStatus.COMPLETED, completedJob.status)
            assertEquals(ImageExecutionMode.REAL_PROVIDER_GENERATION, completedJob.executionMode)
            assertEquals(1, harnessProvider.callCount)
            val meta = completedJob.outputMetadata
            assertNotNull(meta)
            assertTrue(File(meta!!.filePath).exists())
            assertEquals(160, meta.width)
            assertEquals(160, meta.height)
            assertFalse(completedJob.costBreakdown.actualCostAvailableFromProvider)

            val ledger = db.aiUsageLedgerDao().observeAll().first()
            assertEquals(1, ledger.size)
            assertFalse(ledger.first().isSimulated)
            assertEquals(harnessProvider.providerId, ledger.first().providerId)

            val finalApproval = db.paidInferenceApprovalDao().getById(outcome.approvalId)!!
            assertTrue(finalApproval.isExecuted)

            // 4. Re-executing consumed approval fails cleanly
            assertTrue(repo.executeApprovedJob(outcome.jobId).isFailure)
        } finally {
            db.close()
            outDir.deleteRecursively()
            tmpDir.deleteRecursively()
        }
    }

    @Test
    fun `corrupt provider bytes fail verification and never report COMPLETED`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, AfrinaDatabase::class.java).allowMainThreadQueries().build()
        val outDir = File(context.cacheDir, "img_corrupt_out").apply { deleteRecursively(); mkdirs() }
        val tmpDir = File(context.cacheDir, "img_corrupt_tmp").apply { deleteRecursively(); mkdirs() }

        try {
            val harnessProvider = HarnessImageProvider(mode = HarnessBehavior.WRITE_CORRUPT_FILE)
            val repo = createRepo(context, db, harnessProvider, outDir, tmpDir)
            val jobId = repo.submitImageJob(
                ImageGenerationRequest(prompt = "Architectural elevation sketch")
            ).getOrThrow().jobId

            assertTrue(repo.approveAndExecuteJob(jobId).isSuccess)
            val failedJob = waitForTerminalStatus(repo, jobId)
            assertEquals(ImageGenerationStatus.FAILED, failedJob.status)
            assertNull(failedJob.outputMetadata)
            assertFalse(File(outDir, "$jobId.png").exists())
            assertTrue(db.aiUsageLedgerDao().observeAll().first().isEmpty())
        } finally {
            db.close()
            outDir.deleteRecursively()
            tmpDir.deleteRecursively()
        }
    }

    @Test
    fun `cancellation during slow generation cleans up files and marks job CANCELLED`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, AfrinaDatabase::class.java).allowMainThreadQueries().build()
        val outDir = File(context.cacheDir, "img_cancel_out").apply { deleteRecursively(); mkdirs() }
        val tmpDir = File(context.cacheDir, "img_cancel_tmp").apply { deleteRecursively(); mkdirs() }

        try {
            val harnessProvider = HarnessImageProvider(mode = HarnessBehavior.SLOW_GENERATION)
            val repo = createRepo(context, db, harnessProvider, outDir, tmpDir)
            val jobId = repo.submitImageJob(
                ImageGenerationRequest(prompt = "Slow landscape illustration")
            ).getOrThrow().jobId

            assertTrue(repo.approveAndExecuteJob(jobId).isSuccess)
            var runningSeen = false
            repeat(60) {
                val job = repo.observeJobs().first().firstOrNull { it.jobId == jobId }
                if (job?.status == ImageGenerationStatus.RUNNING) {
                    runningSeen = true
                    return@repeat
                }
                delay(25L)
            }
            assertTrue(runningSeen)
            assertTrue(repo.cancelJob(jobId))

            val cancelledJob = repo.observeJobs().first().first { it.jobId == jobId }
            assertEquals(ImageGenerationStatus.CANCELLED, cancelledJob.status)
            assertFalse(File(outDir, "$jobId.png").exists())
            assertFalse(File(tmpDir, "$jobId.tmp.png").exists())
        } finally {
            db.close()
            outDir.deleteRecursively()
            tmpDir.deleteRecursively()
        }
    }

    @Test
    fun `image studio compose UI renders prompt controls and submit action in English and Persian`() {
        composeRule.setContent {
            AfrinaTheme(language = AppLanguage.ENGLISH, themePreference = ThemePreference.LIGHT) {
                ImageStudioScreen(
                    uiState = ImageStudioUiState(
                        prompt = "Geometric terracotta courtyard",
                        providerId = "firebase-ai-logic-gemini",
                        providerDisplayName = "Firebase AI Logic (Gemini Image)",
                        providerConfigured = true,
                        providerStatusNoteEn = "Configured for Blaze project",
                        liveCostEstimate = ImageCostBreakdown(
                            estimatedCostUsd = 0.039,
                            pricingNoteEn = "Est $0.039 USD",
                            pricingNoteFa = "برآورد ۰.۰۳۹ دلار",
                        ),
                    ),
                    onPromptChange = {},
                    onNegativePromptChange = {},
                    onSelectPersona = {},
                    onSelectModel = {},
                    onSelectAspectRatio = {},
                    onSelectResolution = {},
                    onSelectClassification = {},
                    onSensitiveConsentChange = {},
                    onSubmitClick = {},
                    onApproveAndExecuteJob = {},
                    onRejectJobBudget = {},
                    onCancelJob = {},
                    onDeleteJob = {},
                    onSaveImageToUri = { _, _ -> },
                    onUseImageInVideo = {},
                    onDismissFeedback = {},
                )
            }
        }
        composeRule.onNodeWithTag("image_studio_list").performScrollToNode(hasTestTag("image_prompt_input"))
        composeRule.onNodeWithTag("image_prompt_input").assertIsDisplayed()
        composeRule.onNodeWithTag("image_studio_list").performScrollToNode(hasTestTag("generate_image_button"))
        composeRule.onNodeWithTag("generate_image_button").assertIsDisplayed()
    }

    private fun createRepo(
        context: Context,
        db: AfrinaDatabase,
        provider: ImageGenerationProvider,
        outDir: File,
        tmpDir: File,
    ): LocalImageGenerationRepository = LocalImageGenerationRepository(
        context = context,
        db = db,
        personaAiRouter = CentralAiProviderRouter(
            adapters = listOf(FreeTierPrimaryProxyAdapter()),
            policy = OwnerSpendingPolicy(),
        ),
        imagePort = DefaultImageGenerationPort(
            provider = provider,
            verifier = AndroidImageGenerationOutputVerifier(),
        ),
        outputRootDir = outDir,
        tempWorkingRootDir = tmpDir,
    )

    private suspend fun waitForTerminalStatus(
        repo: LocalImageGenerationRepository,
        jobId: String,
    ) = run {
        var found = repo.observeJobs().first().first { it.jobId == jobId }
        repeat(120) {
            found = repo.observeJobs().first().first { it.jobId == jobId }
            if (found.status.isTerminal) return@run found
            delay(25L)
        }
        found
    }

    private fun writeValidPng(file: File, width: Int, height: Int) {
        file.parentFile?.mkdirs()
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        bmp.eraseColor(Color.rgb(184, 92, 56))
        try {
            FileOutputStream(file).use { out ->
                assertTrue(bmp.compress(Bitmap.CompressFormat.PNG, 100, out))
                out.flush()
            }
        } finally {
            bmp.recycle()
        }
    }

    private enum class HarnessBehavior {
        WRITE_VALID_PNG,
        WRITE_CORRUPT_FILE,
        SLOW_GENERATION,
    }

    private inner class HarnessImageProvider(
        private val mode: HarnessBehavior,
    ) : ImageGenerationProvider {

        var callCount: Int = 0
            private set

        override val providerId: String = "firebase-ai-logic-gemini"
        override val displayName: String = "Firebase AI Logic (Test Harness)"
        override val executionMode: ImageExecutionMode = ImageExecutionMode.REAL_PROVIDER_GENERATION
        override val capabilities = ImageGenerationCapabilities()

        override fun isConfiguredForRuntime(): Boolean = true
        override fun configurationStatusNoteEn(): String = "Test harness configured."
        override fun configurationStatusNoteFa(): String = "پیکربندی تست."

        override fun validateRequest(request: ImageGenerationRequest): Result<ImageGenerationRequest> =
            if (request.prompt.trim().length < 3) {
                Result.failure(IllegalArgumentException("Prompt too short"))
            } else {
                Result.success(request.copy(prompt = request.prompt.trim(), modelId = request.modelId.ifBlank { DEFAULT_IMAGE_MODEL_ID }))
            }

        override fun estimateCost(request: ImageGenerationRequest): ImageCostBreakdown = ImageCostBreakdown(
            estimatedCostUsd = request.resolution.baselineEstimatedCostUsd,
            actualChargedCostUsd = null,
            actualCostAvailableFromProvider = false,
            pricingNoteEn = "Estimated cost only",
            pricingNoteFa = "فقط برآورد هزینه",
        )

        override suspend fun generate(
            request: ImageGenerationRequest,
            tempOutputFile: File,
            onProgress: suspend (Float, String, String) -> Unit,
            isCancelled: () -> Boolean,
        ): Result<GeneratedProviderImage> {
            callCount += 1
            onProgress(0.35f, "Test harness generating...", "در حال تولید تستی...")
            return when (mode) {
                HarnessBehavior.WRITE_VALID_PNG -> {
                    writeValidPng(tempOutputFile, width = 160, height = 160)
                    Result.success(
                        GeneratedProviderImage(
                            tempFile = tempOutputFile,
                            mimeType = "image/png",
                            costBreakdown = estimateCost(request),
                        )
                    )
                }

                HarnessBehavior.WRITE_CORRUPT_FILE -> {
                    tempOutputFile.parentFile?.mkdirs()
                    tempOutputFile.writeText("CORRUPTED_NON_IMAGE_BYTES_1234567890_QWERTYUIOP_ASDFGHJKL_ZXCVBNM")
                    Result.success(
                        GeneratedProviderImage(
                            tempFile = tempOutputFile,
                            mimeType = "image/png",
                            costBreakdown = estimateCost(request),
                        )
                    )
                }

                HarnessBehavior.SLOW_GENERATION -> {
                    while (!isCancelled()) {
                        delay(40L)
                    }
                    Result.failure(IllegalStateException("Cancelled during slow test generation"))
                }
            }
        }
    }
}
