package com.example

import android.content.Context
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import com.example.afrina.core.ai.CentralAiProviderRouter
import com.example.afrina.core.ai.FreeTierFallbackProxyAdapter
import com.example.afrina.core.ai.FreeTierPrimaryProxyAdapter
import com.example.afrina.core.ai.PaidFrontierCloudAdapter
import com.example.afrina.core.ai.PersonaDispatcher
import com.example.afrina.core.ai.SelfHostedOpenWeightAdapter
import com.example.afrina.core.data.local.AfrinaDatabase
import com.example.afrina.core.data.repository.AiRouterRepositoryImpl
import com.example.afrina.core.data.repository.toPaidApprovalGrant
import com.example.afrina.core.model.AfrinaPersona
import com.example.afrina.core.model.AiModality
import com.example.afrina.core.model.AiRouteOutcome
import com.example.afrina.core.model.ApprovalStatus
import com.example.afrina.core.model.DataClassification
import com.example.afrina.core.model.TaskComplexity
import com.example.afrina.core.model.TaskRoutingRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class AfrinaDatabaseMigrationTest {

    @Test
    fun `migration 1 to 2 preserves existing v1 records and adds ai router tables`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dbName = "migration_test_afrina.db"
        context.deleteDatabase(dbName)

        // Create version 1 database manually matching exact Phase 0 schema
        val helper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(dbName)
                .callback(object : SupportSQLiteOpenHelper.Callback(1) {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        db.execSQL("CREATE TABLE IF NOT EXISTS `projects` (`id` TEXT NOT NULL, `name` TEXT NOT NULL, `nameFa` TEXT NOT NULL, `slug` TEXT NOT NULL, `description` TEXT NOT NULL, `descriptionFa` TEXT NOT NULL, `stackTagsCsv` TEXT NOT NULL, `healthStatus` TEXT NOT NULL, `repoFullName` TEXT NOT NULL, `defaultBranch` TEXT NOT NULL, `lastCommitSha` TEXT NOT NULL, `lastBuildStatus` TEXT NOT NULL, `activeEnvironment` TEXT NOT NULL, `updatedAtEpochMs` INTEGER NOT NULL, PRIMARY KEY(`id`))")
                        db.execSQL("CREATE TABLE IF NOT EXISTS `dev_tasks` (`id` TEXT NOT NULL, `projectId` TEXT NOT NULL, `title` TEXT NOT NULL, `titleFa` TEXT NOT NULL, `priority` TEXT NOT NULL, `status` TEXT NOT NULL, `assignedAgent` TEXT, `requiresApproval` INTEGER NOT NULL, `updatedAtEpochMs` INTEGER NOT NULL, PRIMARY KEY(`id`))")
                        db.execSQL("CREATE TABLE IF NOT EXISTS `approval_requests` (`id` TEXT NOT NULL, `projectId` TEXT NOT NULL, `agentRole` TEXT NOT NULL, `actionTitleEn` TEXT NOT NULL, `actionTitleFa` TEXT NOT NULL, `commandPreview` TEXT NOT NULL, `riskLevel` TEXT NOT NULL, `status` TEXT NOT NULL, `createdAtEpochMs` INTEGER NOT NULL, PRIMARY KEY(`id`))")
                        db.execSQL("CREATE TABLE IF NOT EXISTS `agent_activities` (`id` TEXT NOT NULL, `projectId` TEXT NOT NULL, `agentRole` TEXT NOT NULL, `summaryEn` TEXT NOT NULL, `summaryFa` TEXT NOT NULL, `toolInvoked` TEXT NOT NULL, `state` TEXT NOT NULL, `timestampLabel` TEXT NOT NULL, `createdAtEpochMs` INTEGER NOT NULL, PRIMARY KEY(`id`))")
                        db.execSQL("CREATE TABLE IF NOT EXISTS `notifications` (`id` TEXT NOT NULL, `titleEn` TEXT NOT NULL, `titleFa` TEXT NOT NULL, `bodyEn` TEXT NOT NULL, `bodyFa` TEXT NOT NULL, `severity` TEXT NOT NULL, `isRead` INTEGER NOT NULL, `timestampLabel` TEXT NOT NULL, `createdAtEpochMs` INTEGER NOT NULL, PRIMARY KEY(`id`))")
                        db.execSQL("CREATE TABLE IF NOT EXISTS `audit_logs` (`id` TEXT NOT NULL, `actor` TEXT NOT NULL, `action` TEXT NOT NULL, `target` TEXT NOT NULL, `outcome` TEXT NOT NULL, `timestampEpochMs` INTEGER NOT NULL, PRIMARY KEY(`id`))")
                        db.execSQL("INSERT INTO `projects` VALUES ('proj-keep', 'Kept Project', 'پروژه حفظ‌شده', 'kept-proj', 'Desc', 'توضیح', 'Kotlin', 'HEALTHY', 'owner/repo', 'main', 'abc1234', 'PASSED', 'local', 1000)")
                        db.execSQL("INSERT INTO `audit_logs` VALUES ('aud-keep', 'Founder', 'INIT', 'SYSTEM', 'SUCCESS', 1000)")
                    }

                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                })
                .build()
        )
        helper.writableDatabase.close()

        // Open with Room v7 and migrations 1->2 through 6->7
        val roomDb = Room.databaseBuilder(context, AfrinaDatabase::class.java, dbName)
            .addMigrations(
                AfrinaDatabase.MIGRATION_1_2,
                AfrinaDatabase.MIGRATION_2_3,
                AfrinaDatabase.MIGRATION_3_4,
                AfrinaDatabase.MIGRATION_4_5,
                AfrinaDatabase.MIGRATION_5_6,
                AfrinaDatabase.MIGRATION_6_7,
                AfrinaDatabase.MIGRATION_7_8,
            )
            .allowMainThreadQueries()
            .build()

        try {
            val projects = roomDb.projectDao().observeAll().first()
            val audits = roomDb.auditLogDao().observeRecent().first()
            assertEquals(1, projects.size)
            assertEquals("proj-keep", projects.first().id)
            assertEquals(1, audits.size)
            assertEquals("aud-keep", audits.first().id)

            // Verify AiRouterRepositoryImpl writes ledger & paid approvals without exposing sensitive prompts
            val router = createWiredRouter(roomDb)
            val repo = AiRouterRepositoryImpl(roomDb, router, PersonaDispatcher(router))

            // 1. Privacy rejection does NOT log sensitive prompt text
            val secretPrompt = "SECRET_DIGITAL_TWIN_PASSPORT_9988"
            val privacyOutcome = repo.executePersonaTask(
                TaskRoutingRequest(
                    persona = AfrinaPersona.GUARDIAN_SENTINEL,
                    taskTitle = "Sensitive check",
                    prompt = secretPrompt,
                    complexity = TaskComplexity.STANDARD,
                    dataClassification = DataClassification.DIGITAL_TWIN_SENSITIVE,
                    explicitSensitiveDataAuthorized = false,
                    allowLocalOpenWeight = false,
                )
            )
            assertTrue(privacyOutcome is AiRouteOutcome.PrivacyAuthorizationRequired)
            val logsAfterPrivacy = roomDb.auditLogDao().observeRecent().first()
            assertTrue(logsAfterPrivacy.none { it.target.contains(secretPrompt) || it.action.contains(secretPrompt) })

            // 2. Paid request creates PENDING approval, UI approval records status only without executing
            val paidOutcome = repo.executePersonaTask(
                TaskRoutingRequest(
                    persona = AfrinaPersona.ARCHITECT_STRATEGIST,
                    taskTitle = "Video inspection",
                    prompt = "Inspect clip",
                    complexity = TaskComplexity.COMPLEX_REASONING,
                    requiredModalities = setOf(AiModality.TEXT, AiModality.VIDEO),
                    dataClassification = DataClassification.PROJECT_CODE,
                )
            )
            assertTrue(paidOutcome is AiRouteOutcome.PaidApprovalRequired)
            val proposalId = (paidOutcome as AiRouteOutcome.PaidApprovalRequired).proposal.id

            repo.approvePaidInference(proposalId)
            val approvedRecord = roomDb.paidInferenceApprovalDao().getById(proposalId)!!
            assertEquals(ApprovalStatus.APPROVED.name, approvedRecord.status)
            assertFalse(approvedRecord.isExecuted)
            assertTrue(roomDb.aiUsageLedgerDao().observeAll().first().isEmpty())

            // 3. Separate explicit execution runs approved simulated paid inference
            val execOutcome = repo.executeApprovedPaidTask(proposalId)
            assertTrue(execOutcome is AiRouteOutcome.Success)
            assertTrue(roomDb.paidInferenceApprovalDao().getById(proposalId)!!.isExecuted)
            assertEquals(1, roomDb.aiUsageLedgerDao().observeAll().first().size)

            // 4. Verify complete v1 -> v7 migration chain created all tables
            assertTrue(roomDb.personaIdentityDao().getForTenant("master").isEmpty())
            assertTrue(roomDb.identityMediaAssetDao().getForTenant("master").isEmpty())
            assertTrue(roomDb.customerOnboardingDao().getAll().isEmpty())
            assertTrue(roomDb.sharedMemoryDao().getForTenant("master").isEmpty())
            assertTrue(roomDb.videoCompositionJobDao().observeAll().first().isEmpty())
            assertTrue(roomDb.imageGenerationJobDao().observeAll().first().isEmpty())
            assertTrue(roomDb.cloudVideoGenerationJobDao().observeAll().first().isEmpty())
            assertTrue(roomDb.strategicPolicyMemoryDao().observeAll().first().isEmpty())
            assertTrue(roomDb.providerNetworkDao().observeAll().first().isEmpty())
        } finally {
            roomDb.close()
            context.deleteDatabase(dbName)
        }
    }

    @Test
    fun `migration 2 to 3 preserves existing v2 records and adds persona identity tables`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dbName = "migration_v2_to_v3_test.db"
        context.deleteDatabase(dbName)

        val helper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(dbName)
                .callback(object : SupportSQLiteOpenHelper.Callback(2) {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        db.execSQL("CREATE TABLE IF NOT EXISTS `projects` (`id` TEXT NOT NULL, `name` TEXT NOT NULL, `nameFa` TEXT NOT NULL, `slug` TEXT NOT NULL, `description` TEXT NOT NULL, `descriptionFa` TEXT NOT NULL, `stackTagsCsv` TEXT NOT NULL, `healthStatus` TEXT NOT NULL, `repoFullName` TEXT NOT NULL, `defaultBranch` TEXT NOT NULL, `lastCommitSha` TEXT NOT NULL, `lastBuildStatus` TEXT NOT NULL, `activeEnvironment` TEXT NOT NULL, `updatedAtEpochMs` INTEGER NOT NULL, PRIMARY KEY(`id`))")
                        db.execSQL("CREATE TABLE IF NOT EXISTS `dev_tasks` (`id` TEXT NOT NULL, `projectId` TEXT NOT NULL, `title` TEXT NOT NULL, `titleFa` TEXT NOT NULL, `priority` TEXT NOT NULL, `status` TEXT NOT NULL, `assignedAgent` TEXT, `requiresApproval` INTEGER NOT NULL, `updatedAtEpochMs` INTEGER NOT NULL, PRIMARY KEY(`id`))")
                        db.execSQL("CREATE TABLE IF NOT EXISTS `approval_requests` (`id` TEXT NOT NULL, `projectId` TEXT NOT NULL, `agentRole` TEXT NOT NULL, `actionTitleEn` TEXT NOT NULL, `actionTitleFa` TEXT NOT NULL, `commandPreview` TEXT NOT NULL, `riskLevel` TEXT NOT NULL, `status` TEXT NOT NULL, `createdAtEpochMs` INTEGER NOT NULL, PRIMARY KEY(`id`))")
                        db.execSQL("CREATE TABLE IF NOT EXISTS `agent_activities` (`id` TEXT NOT NULL, `projectId` TEXT NOT NULL, `agentRole` TEXT NOT NULL, `summaryEn` TEXT NOT NULL, `summaryFa` TEXT NOT NULL, `toolInvoked` TEXT NOT NULL, `state` TEXT NOT NULL, `timestampLabel` TEXT NOT NULL, `createdAtEpochMs` INTEGER NOT NULL, PRIMARY KEY(`id`))")
                        db.execSQL("CREATE TABLE IF NOT EXISTS `notifications` (`id` TEXT NOT NULL, `titleEn` TEXT NOT NULL, `titleFa` TEXT NOT NULL, `bodyEn` TEXT NOT NULL, `bodyFa` TEXT NOT NULL, `severity` TEXT NOT NULL, `isRead` INTEGER NOT NULL, `timestampLabel` TEXT NOT NULL, `createdAtEpochMs` INTEGER NOT NULL, PRIMARY KEY(`id`))")
                        db.execSQL("CREATE TABLE IF NOT EXISTS `audit_logs` (`id` TEXT NOT NULL, `actor` TEXT NOT NULL, `action` TEXT NOT NULL, `target` TEXT NOT NULL, `outcome` TEXT NOT NULL, `timestampEpochMs` INTEGER NOT NULL, PRIMARY KEY(`id`))")
                        db.execSQL("CREATE TABLE IF NOT EXISTS `ai_usage_ledger` (`id` TEXT NOT NULL, `persona` TEXT NOT NULL, `providerId` TEXT NOT NULL, `modelId` TEXT NOT NULL, `taskTitle` TEXT NOT NULL, `usageCategory` TEXT NOT NULL, `dataClassification` TEXT NOT NULL, `routingKind` TEXT NOT NULL, `fallbackTriggered` INTEGER NOT NULL, `fallbackReason` TEXT, `inputTokens` INTEGER NOT NULL, `outputTokens` INTEGER NOT NULL, `estimatedApiCostUsd` REAL NOT NULL, `estimatedInfraCostUsd` REAL NOT NULL, `isSimulated` INTEGER NOT NULL, `timestampEpochMs` INTEGER NOT NULL, PRIMARY KEY(`id`))")
                        db.execSQL("CREATE TABLE IF NOT EXISTS `paid_inference_approvals` (`id` TEXT NOT NULL, `persona` TEXT NOT NULL, `taskTitle` TEXT NOT NULL, `complexity` TEXT NOT NULL, `requiresCoding` INTEGER NOT NULL, `requiredModalitiesCsv` TEXT NOT NULL, `dataClassification` TEXT NOT NULL, `explicitSensitiveAuthorized` INTEGER NOT NULL, `targetProviderId` TEXT NOT NULL, `targetModelId` TEXT NOT NULL, `estimatedCostUsd` REAL NOT NULL, `reasonEn` TEXT NOT NULL, `reasonFa` TEXT NOT NULL, `status` TEXT NOT NULL, `isExecuted` INTEGER NOT NULL, `isSimulated` INTEGER NOT NULL, `createdAtEpochMs` INTEGER NOT NULL, `updatedAtEpochMs` INTEGER NOT NULL, PRIMARY KEY(`id`))")
                        db.execSQL("INSERT INTO `ai_usage_ledger` VALUES ('ledger-v2', 'ARCHITECT_STRATEGIST', 'prov-1', 'model-1', 'Task V2', 'FREE_TIER', 'PROJECT_CODE', 'EXTERNAL_CLOUD', 0, NULL, 10, 20, 0.0, 0.0, 1, 2000)")
                    }

                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                })
                .build()
        )
        helper.writableDatabase.close()

        val roomDb = Room.databaseBuilder(context, AfrinaDatabase::class.java, dbName)
            .addMigrations(
                AfrinaDatabase.MIGRATION_2_3,
                AfrinaDatabase.MIGRATION_3_4,
                AfrinaDatabase.MIGRATION_4_5,
                AfrinaDatabase.MIGRATION_5_6,
                AfrinaDatabase.MIGRATION_6_7,
                AfrinaDatabase.MIGRATION_7_8,
            )
            .allowMainThreadQueries()
            .build()

        try {
            val ledgerItems = roomDb.aiUsageLedgerDao().observeAll().first()
            assertEquals(1, ledgerItems.size)
            assertEquals("ledger-v2", ledgerItems.first().id)

            assertTrue(roomDb.personaIdentityDao().getForTenant("master").isEmpty())
            assertTrue(roomDb.identityMediaAssetDao().getForTenant("master").isEmpty())
            assertTrue(roomDb.customerOnboardingDao().getAll().isEmpty())
            assertTrue(roomDb.sharedMemoryDao().getForTenant("master").isEmpty())
        } finally {
            roomDb.close()
            context.deleteDatabase(dbName)
        }
    }

    @Test
    fun `migration 3 to 4 preserves existing v3 records and creates video composition jobs table`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dbName = "migration_v3_to_v4_test.db"
        context.deleteDatabase(dbName)

        val helper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(dbName)
                .callback(object : SupportSQLiteOpenHelper.Callback(3) {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        db.execSQL("CREATE TABLE IF NOT EXISTS `projects` (`id` TEXT NOT NULL, `name` TEXT NOT NULL, `nameFa` TEXT NOT NULL, `slug` TEXT NOT NULL, `description` TEXT NOT NULL, `descriptionFa` TEXT NOT NULL, `stackTagsCsv` TEXT NOT NULL, `healthStatus` TEXT NOT NULL, `repoFullName` TEXT NOT NULL, `defaultBranch` TEXT NOT NULL, `lastCommitSha` TEXT NOT NULL, `lastBuildStatus` TEXT NOT NULL, `activeEnvironment` TEXT NOT NULL, `updatedAtEpochMs` INTEGER NOT NULL, PRIMARY KEY(`id`))")
                        db.execSQL("CREATE TABLE IF NOT EXISTS `dev_tasks` (`id` TEXT NOT NULL, `projectId` TEXT NOT NULL, `title` TEXT NOT NULL, `titleFa` TEXT NOT NULL, `priority` TEXT NOT NULL, `status` TEXT NOT NULL, `assignedAgent` TEXT, `requiresApproval` INTEGER NOT NULL, `updatedAtEpochMs` INTEGER NOT NULL, PRIMARY KEY(`id`))")
                        db.execSQL("CREATE TABLE IF NOT EXISTS `approval_requests` (`id` TEXT NOT NULL, `projectId` TEXT NOT NULL, `agentRole` TEXT NOT NULL, `actionTitleEn` TEXT NOT NULL, `actionTitleFa` TEXT NOT NULL, `commandPreview` TEXT NOT NULL, `riskLevel` TEXT NOT NULL, `status` TEXT NOT NULL, `createdAtEpochMs` INTEGER NOT NULL, PRIMARY KEY(`id`))")
                        db.execSQL("CREATE TABLE IF NOT EXISTS `agent_activities` (`id` TEXT NOT NULL, `projectId` TEXT NOT NULL, `agentRole` TEXT NOT NULL, `summaryEn` TEXT NOT NULL, `summaryFa` TEXT NOT NULL, `toolInvoked` TEXT NOT NULL, `state` TEXT NOT NULL, `timestampLabel` TEXT NOT NULL, `createdAtEpochMs` INTEGER NOT NULL, PRIMARY KEY(`id`))")
                        db.execSQL("CREATE TABLE IF NOT EXISTS `notifications` (`id` TEXT NOT NULL, `titleEn` TEXT NOT NULL, `titleFa` TEXT NOT NULL, `bodyEn` TEXT NOT NULL, `bodyFa` TEXT NOT NULL, `severity` TEXT NOT NULL, `isRead` INTEGER NOT NULL, `timestampLabel` TEXT NOT NULL, `createdAtEpochMs` INTEGER NOT NULL, PRIMARY KEY(`id`))")
                        db.execSQL("CREATE TABLE IF NOT EXISTS `audit_logs` (`id` TEXT NOT NULL, `actor` TEXT NOT NULL, `action` TEXT NOT NULL, `target` TEXT NOT NULL, `outcome` TEXT NOT NULL, `timestampEpochMs` INTEGER NOT NULL, PRIMARY KEY(`id`))")
                        db.execSQL("CREATE TABLE IF NOT EXISTS `ai_usage_ledger` (`id` TEXT NOT NULL, `persona` TEXT NOT NULL, `providerId` TEXT NOT NULL, `modelId` TEXT NOT NULL, `taskTitle` TEXT NOT NULL, `usageCategory` TEXT NOT NULL, `dataClassification` TEXT NOT NULL, `routingKind` TEXT NOT NULL, `fallbackTriggered` INTEGER NOT NULL, `fallbackReason` TEXT, `inputTokens` INTEGER NOT NULL, `outputTokens` INTEGER NOT NULL, `estimatedApiCostUsd` REAL NOT NULL, `estimatedInfraCostUsd` REAL NOT NULL, `isSimulated` INTEGER NOT NULL, `timestampEpochMs` INTEGER NOT NULL, PRIMARY KEY(`id`))")
                        db.execSQL("CREATE TABLE IF NOT EXISTS `paid_inference_approvals` (`id` TEXT NOT NULL, `persona` TEXT NOT NULL, `taskTitle` TEXT NOT NULL, `complexity` TEXT NOT NULL, `requiresCoding` INTEGER NOT NULL, `requiredModalitiesCsv` TEXT NOT NULL, `dataClassification` TEXT NOT NULL, `explicitSensitiveAuthorized` INTEGER NOT NULL, `targetProviderId` TEXT NOT NULL, `targetModelId` TEXT NOT NULL, `estimatedCostUsd` REAL NOT NULL, `reasonEn` TEXT NOT NULL, `reasonFa` TEXT NOT NULL, `status` TEXT NOT NULL, `isExecuted` INTEGER NOT NULL, `isSimulated` INTEGER NOT NULL, `createdAtEpochMs` INTEGER NOT NULL, `updatedAtEpochMs` INTEGER NOT NULL, PRIMARY KEY(`id`))")
                        db.execSQL("CREATE TABLE IF NOT EXISTS `persona_identities` (`tenantKey` TEXT NOT NULL, `persona` TEXT NOT NULL, `customName` TEXT NOT NULL, `identitySubtitleEn` TEXT NOT NULL, `identitySubtitleFa` TEXT NOT NULL, `roleSummaryEn` TEXT NOT NULL, `roleSummaryFa` TEXT NOT NULL, `responsibilitiesCsv` TEXT NOT NULL, `warmth` REAL NOT NULL, `formality` REAL NOT NULL, `directness` REAL NOT NULL, `empathy` REAL NOT NULL, `technicalDepth` REAL NOT NULL, `communicationStyleEn` TEXT NOT NULL, `communicationStyleFa` TEXT NOT NULL, `vocabularyNotesCsv` TEXT NOT NULL, `knowledgeScopeTagsCsv` TEXT NOT NULL, `behavioralInstructions` TEXT NOT NULL, `voiceProfileName` TEXT NOT NULL, `voiceGender` TEXT NOT NULL, `pitchOffset` REAL NOT NULL, `speakingRate` REAL NOT NULL, `preferredLocaleTag` TEXT NOT NULL, `authorizedVoiceAssetId` TEXT, `avatarProfileId` TEXT NOT NULL, `distinctFaceIdentityId` TEXT, `clothingStyle` TEXT NOT NULL, `appearanceNotes` TEXT NOT NULL, `visualStylePreset` TEXT NOT NULL, `presentationMode` TEXT NOT NULL, `animationIntensity` REAL NOT NULL, `idleMotionEnabled` INTEGER NOT NULL, `authorizedPhotoAssetIdsCsv` TEXT NOT NULL, `authorizedVideoAssetIdsCsv` TEXT NOT NULL, `preferredLanguage` TEXT NOT NULL, `responseLength` TEXT NOT NULL, `proactivityLevel` REAL NOT NULL, `confirmBeforeExternalActions` INTEGER NOT NULL, `securityRoleAnchor` TEXT NOT NULL, `minimumDataClassification` TEXT NOT NULL, `updatedAtEpochMs` INTEGER NOT NULL, PRIMARY KEY(`tenantKey`, `persona`))")
                        db.execSQL("CREATE TABLE IF NOT EXISTS `persona_identity_revisions` (`id` TEXT NOT NULL, `tenantKey` TEXT NOT NULL, `persona` TEXT NOT NULL, `version` INTEGER NOT NULL, `configurationJson` TEXT NOT NULL, `changeSummary` TEXT NOT NULL, `changedAtEpochMs` INTEGER NOT NULL, PRIMARY KEY(`id`))")
                        db.execSQL("CREATE TABLE IF NOT EXISTS `identity_media_assets` (`id` TEXT NOT NULL, `ownerTenantKey` TEXT NOT NULL, `kind` TEXT NOT NULL, `privateVaultAlias` TEXT NOT NULL, `mimeType` TEXT NOT NULL, `distinctFaceIdentityId` TEXT, `durationMs` INTEGER, `explicitLikenessOrVoiceAuthorized` INTEGER NOT NULL, `subjectAgeStatus` TEXT NOT NULL, `createdAtEpochMs` INTEGER NOT NULL, PRIMARY KEY(`id`))")
                        db.execSQL("CREATE TABLE IF NOT EXISTS `digital_twin_profiles` (`tenantKey` TEXT NOT NULL, `gender` TEXT NOT NULL, `likenessAuthorized` INTEGER NOT NULL, `voiceAuthorized` INTEGER NOT NULL, `subjectAgeStatus` TEXT NOT NULL, `authorizedPhotoAssetIdsCsv` TEXT NOT NULL, `authorizedVideoAssetIdsCsv` TEXT NOT NULL, `authorizedVoiceAssetIdsCsv` TEXT NOT NULL, `communicationStyleSummary` TEXT, `approvedVocabularyCsv` TEXT NOT NULL, `approvedKnowledgeMemoryIdsCsv` TEXT NOT NULL, `editablePersonalityJson` TEXT, `behaviorNotes` TEXT, `updatedAtEpochMs` INTEGER NOT NULL, PRIMARY KEY(`tenantKey`))")
                        db.execSQL("CREATE TABLE IF NOT EXISTS `customer_onboardings` (`customerId` TEXT NOT NULL, `displayName` TEXT NOT NULL, `status` TEXT NOT NULL, `subjectAgeStatus` TEXT NOT NULL, `contentPolicyAccepted` INTEGER NOT NULL, `likenessUseAuthorized` INTEGER NOT NULL, `voiceUseAuthorized` INTEGER NOT NULL, `createdAtEpochMs` INTEGER NOT NULL, PRIMARY KEY(`customerId`))")
                        db.execSQL("CREATE TABLE IF NOT EXISTS `shared_memories` (`id` TEXT NOT NULL, `tenantKey` TEXT NOT NULL, `layer` TEXT NOT NULL, `contentSummary` TEXT NOT NULL, `dataClassification` TEXT NOT NULL, `sourcePersona` TEXT NOT NULL, `sourceKind` TEXT NOT NULL, `sourceReferenceId` TEXT NOT NULL, `lastReviewedByOwner` INTEGER NOT NULL, `recordedAtEpochMs` INTEGER NOT NULL, `confidence` REAL NOT NULL, `reviewStatus` TEXT NOT NULL, `ownerCorrectionNote` TEXT, `projectId` TEXT, `preferenceKey` TEXT, `verifiedExperienceCount` INTEGER NOT NULL, `updatedAtEpochMs` INTEGER NOT NULL, PRIMARY KEY(`id`))")
                        db.execSQL("INSERT INTO `shared_memories` VALUES ('mem-v3', 'master', 'PROJECT_KNOWLEDGE', 'Preserved memory', 'PROJECT_CODE', 'ARCHITECT_STRATEGIST', 'USER_ENTRY', 'ref-1', 1, 3000, 0.9, 'APPROVED', NULL, NULL, NULL, 1, 3000)")
                    }

                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                })
                .build()
        )
        helper.writableDatabase.close()

        val roomDb = Room.databaseBuilder(context, AfrinaDatabase::class.java, dbName)
            .addMigrations(
                AfrinaDatabase.MIGRATION_3_4,
                AfrinaDatabase.MIGRATION_4_5,
                AfrinaDatabase.MIGRATION_5_6,
                AfrinaDatabase.MIGRATION_6_7,
                AfrinaDatabase.MIGRATION_7_8,
            )
            .allowMainThreadQueries()
            .build()

        try {
            val memories = roomDb.sharedMemoryDao().getForTenant("master")
            assertEquals(1, memories.size)
            assertEquals("mem-v3", memories.first().id)
            assertTrue(roomDb.videoCompositionJobDao().observeAll().first().isEmpty())
            assertTrue(roomDb.imageGenerationJobDao().observeAll().first().isEmpty())
        } finally {
            roomDb.close()
            context.deleteDatabase(dbName)
        }
    }

    @Test
    fun `migration 4 to 5 preserves v4 video jobs and adds image generation jobs table`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dbName = "migration_v4_to_v5_test.db"
        context.deleteDatabase(dbName)

        val helper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(dbName)
                .callback(object : SupportSQLiteOpenHelper.Callback(4) {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        db.execSQL("CREATE TABLE IF NOT EXISTS `projects` (`id` TEXT NOT NULL, `name` TEXT NOT NULL, `nameFa` TEXT NOT NULL, `slug` TEXT NOT NULL, `description` TEXT NOT NULL, `descriptionFa` TEXT NOT NULL, `stackTagsCsv` TEXT NOT NULL, `healthStatus` TEXT NOT NULL, `repoFullName` TEXT NOT NULL, `defaultBranch` TEXT NOT NULL, `lastCommitSha` TEXT NOT NULL, `lastBuildStatus` TEXT NOT NULL, `activeEnvironment` TEXT NOT NULL, `updatedAtEpochMs` INTEGER NOT NULL, PRIMARY KEY(`id`))")
                        db.execSQL("CREATE TABLE IF NOT EXISTS `dev_tasks` (`id` TEXT NOT NULL, `projectId` TEXT NOT NULL, `title` TEXT NOT NULL, `titleFa` TEXT NOT NULL, `priority` TEXT NOT NULL, `status` TEXT NOT NULL, `assignedAgent` TEXT, `requiresApproval` INTEGER NOT NULL, `updatedAtEpochMs` INTEGER NOT NULL, PRIMARY KEY(`id`))")
                        db.execSQL("CREATE TABLE IF NOT EXISTS `approval_requests` (`id` TEXT NOT NULL, `projectId` TEXT NOT NULL, `agentRole` TEXT NOT NULL, `actionTitleEn` TEXT NOT NULL, `actionTitleFa` TEXT NOT NULL, `commandPreview` TEXT NOT NULL, `riskLevel` TEXT NOT NULL, `status` TEXT NOT NULL, `createdAtEpochMs` INTEGER NOT NULL, PRIMARY KEY(`id`))")
                        db.execSQL("CREATE TABLE IF NOT EXISTS `agent_activities` (`id` TEXT NOT NULL, `projectId` TEXT NOT NULL, `agentRole` TEXT NOT NULL, `summaryEn` TEXT NOT NULL, `summaryFa` TEXT NOT NULL, `toolInvoked` TEXT NOT NULL, `state` TEXT NOT NULL, `timestampLabel` TEXT NOT NULL, `createdAtEpochMs` INTEGER NOT NULL, PRIMARY KEY(`id`))")
                        db.execSQL("CREATE TABLE IF NOT EXISTS `notifications` (`id` TEXT NOT NULL, `titleEn` TEXT NOT NULL, `titleFa` TEXT NOT NULL, `bodyEn` TEXT NOT NULL, `bodyFa` TEXT NOT NULL, `severity` TEXT NOT NULL, `isRead` INTEGER NOT NULL, `timestampLabel` TEXT NOT NULL, `createdAtEpochMs` INTEGER NOT NULL, PRIMARY KEY(`id`))")
                        db.execSQL("CREATE TABLE IF NOT EXISTS `audit_logs` (`id` TEXT NOT NULL, `actor` TEXT NOT NULL, `action` TEXT NOT NULL, `target` TEXT NOT NULL, `outcome` TEXT NOT NULL, `timestampEpochMs` INTEGER NOT NULL, PRIMARY KEY(`id`))")
                        db.execSQL("CREATE TABLE IF NOT EXISTS `ai_usage_ledger` (`id` TEXT NOT NULL, `persona` TEXT NOT NULL, `providerId` TEXT NOT NULL, `modelId` TEXT NOT NULL, `taskTitle` TEXT NOT NULL, `usageCategory` TEXT NOT NULL, `dataClassification` TEXT NOT NULL, `routingKind` TEXT NOT NULL, `fallbackTriggered` INTEGER NOT NULL, `fallbackReason` TEXT, `inputTokens` INTEGER NOT NULL, `outputTokens` INTEGER NOT NULL, `estimatedApiCostUsd` REAL NOT NULL, `estimatedInfraCostUsd` REAL NOT NULL, `isSimulated` INTEGER NOT NULL, `timestampEpochMs` INTEGER NOT NULL, PRIMARY KEY(`id`))")
                        db.execSQL("CREATE TABLE IF NOT EXISTS `paid_inference_approvals` (`id` TEXT NOT NULL, `persona` TEXT NOT NULL, `taskTitle` TEXT NOT NULL, `complexity` TEXT NOT NULL, `requiresCoding` INTEGER NOT NULL, `requiredModalitiesCsv` TEXT NOT NULL, `dataClassification` TEXT NOT NULL, `explicitSensitiveAuthorized` INTEGER NOT NULL, `targetProviderId` TEXT NOT NULL, `targetModelId` TEXT NOT NULL, `estimatedCostUsd` REAL NOT NULL, `reasonEn` TEXT NOT NULL, `reasonFa` TEXT NOT NULL, `status` TEXT NOT NULL, `isExecuted` INTEGER NOT NULL, `isSimulated` INTEGER NOT NULL, `createdAtEpochMs` INTEGER NOT NULL, `updatedAtEpochMs` INTEGER NOT NULL, PRIMARY KEY(`id`))")
                        db.execSQL("CREATE TABLE IF NOT EXISTS `persona_identities` (`tenantKey` TEXT NOT NULL, `persona` TEXT NOT NULL, `customName` TEXT NOT NULL, `identitySubtitleEn` TEXT NOT NULL, `identitySubtitleFa` TEXT NOT NULL, `roleSummaryEn` TEXT NOT NULL, `roleSummaryFa` TEXT NOT NULL, `responsibilitiesCsv` TEXT NOT NULL, `warmth` REAL NOT NULL, `formality` REAL NOT NULL, `directness` REAL NOT NULL, `empathy` REAL NOT NULL, `technicalDepth` REAL NOT NULL, `communicationStyleEn` TEXT NOT NULL, `communicationStyleFa` TEXT NOT NULL, `vocabularyNotesCsv` TEXT NOT NULL, `knowledgeScopeTagsCsv` TEXT NOT NULL, `behavioralInstructions` TEXT NOT NULL, `voiceProfileName` TEXT NOT NULL, `voiceGender` TEXT NOT NULL, `pitchOffset` REAL NOT NULL, `speakingRate` REAL NOT NULL, `preferredLocaleTag` TEXT NOT NULL, `authorizedVoiceAssetId` TEXT, `avatarProfileId` TEXT NOT NULL, `distinctFaceIdentityId` TEXT, `clothingStyle` TEXT NOT NULL, `appearanceNotes` TEXT NOT NULL, `visualStylePreset` TEXT NOT NULL, `presentationMode` TEXT NOT NULL, `animationIntensity` REAL NOT NULL, `idleMotionEnabled` INTEGER NOT NULL, `authorizedPhotoAssetIdsCsv` TEXT NOT NULL, `authorizedVideoAssetIdsCsv` TEXT NOT NULL, `preferredLanguage` TEXT NOT NULL, `responseLength` TEXT NOT NULL, `proactivityLevel` REAL NOT NULL, `confirmBeforeExternalActions` INTEGER NOT NULL, `securityRoleAnchor` TEXT NOT NULL, `minimumDataClassification` TEXT NOT NULL, `updatedAtEpochMs` INTEGER NOT NULL, PRIMARY KEY(`tenantKey`, `persona`))")
                        db.execSQL("CREATE TABLE IF NOT EXISTS `persona_identity_revisions` (`id` TEXT NOT NULL, `tenantKey` TEXT NOT NULL, `persona` TEXT NOT NULL, `version` INTEGER NOT NULL, `configurationJson` TEXT NOT NULL, `changeSummary` TEXT NOT NULL, `changedAtEpochMs` INTEGER NOT NULL, PRIMARY KEY(`id`))")
                        db.execSQL("CREATE TABLE IF NOT EXISTS `identity_media_assets` (`id` TEXT NOT NULL, `ownerTenantKey` TEXT NOT NULL, `kind` TEXT NOT NULL, `privateVaultAlias` TEXT NOT NULL, `mimeType` TEXT NOT NULL, `distinctFaceIdentityId` TEXT, `durationMs` INTEGER, `explicitLikenessOrVoiceAuthorized` INTEGER NOT NULL, `subjectAgeStatus` TEXT NOT NULL, `createdAtEpochMs` INTEGER NOT NULL, PRIMARY KEY(`id`))")
                        db.execSQL("CREATE TABLE IF NOT EXISTS `digital_twin_profiles` (`tenantKey` TEXT NOT NULL, `gender` TEXT NOT NULL, `likenessAuthorized` INTEGER NOT NULL, `voiceAuthorized` INTEGER NOT NULL, `subjectAgeStatus` TEXT NOT NULL, `authorizedPhotoAssetIdsCsv` TEXT NOT NULL, `authorizedVideoAssetIdsCsv` TEXT NOT NULL, `authorizedVoiceAssetIdsCsv` TEXT NOT NULL, `communicationStyleSummary` TEXT, `approvedVocabularyCsv` TEXT NOT NULL, `approvedKnowledgeMemoryIdsCsv` TEXT NOT NULL, `editablePersonalityJson` TEXT, `behaviorNotes` TEXT, `updatedAtEpochMs` INTEGER NOT NULL, PRIMARY KEY(`tenantKey`))")
                        db.execSQL("CREATE TABLE IF NOT EXISTS `customer_onboardings` (`customerId` TEXT NOT NULL, `displayName` TEXT NOT NULL, `status` TEXT NOT NULL, `subjectAgeStatus` TEXT NOT NULL, `contentPolicyAccepted` INTEGER NOT NULL, `likenessUseAuthorized` INTEGER NOT NULL, `voiceUseAuthorized` INTEGER NOT NULL, `createdAtEpochMs` INTEGER NOT NULL, PRIMARY KEY(`customerId`))")
                        db.execSQL("CREATE TABLE IF NOT EXISTS `shared_memories` (`id` TEXT NOT NULL, `tenantKey` TEXT NOT NULL, `layer` TEXT NOT NULL, `contentSummary` TEXT NOT NULL, `dataClassification` TEXT NOT NULL, `sourcePersona` TEXT NOT NULL, `sourceKind` TEXT NOT NULL, `sourceReferenceId` TEXT NOT NULL, `lastReviewedByOwner` INTEGER NOT NULL, `recordedAtEpochMs` INTEGER NOT NULL, `confidence` REAL NOT NULL, `reviewStatus` TEXT NOT NULL, `ownerCorrectionNote` TEXT, `projectId` TEXT, `preferenceKey` TEXT, `verifiedExperienceCount` INTEGER NOT NULL, `updatedAtEpochMs` INTEGER NOT NULL, PRIMARY KEY(`id`))")
                        db.execSQL("CREATE TABLE IF NOT EXISTS `video_composition_jobs` (`jobId` TEXT NOT NULL, `title` TEXT NOT NULL, `status` TEXT NOT NULL, `progress` REAL NOT NULL, `stageLabelEn` TEXT NOT NULL, `stageLabelFa` TEXT NOT NULL, `executionMode` TEXT NOT NULL, `engineLabel` TEXT NOT NULL, `orientation` TEXT NOT NULL, `imageCount` INTEGER NOT NULL, `audioAttached` INTEGER NOT NULL, `audioStatus` TEXT NOT NULL, `outputUriString` TEXT, `filePath` TEXT, `fileSizeBytes` INTEGER, `durationMs` INTEGER, `width` INTEGER, `height` INTEGER, `hasVideoTrack` INTEGER, `hasAudioTrack` INTEGER, `videoMimeType` TEXT, `audioMimeType` TEXT, `verifiedAtEpochMs` INTEGER, `errorMessage` TEXT, `createdAtEpochMs` INTEGER NOT NULL, `updatedAtEpochMs` INTEGER NOT NULL, PRIMARY KEY(`jobId`))")
                        db.execSQL("INSERT INTO `video_composition_jobs` VALUES ('vid-keep', 'Kept Video', 'COMPLETED', 1.0, 'Done', 'انجام شد', 'LOCAL_COMPOSITION', 'MediaCodec', 'PORTRAIT_720P', 2, 0, 'NO_AUDIO_REQUESTED', 'content://vid', '/tmp/v.mp4', 1024, 6000, 720, 1280, 1, 0, 'video/avc', NULL, 4000, NULL, 4000, 4000)")
                    }

                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                })
                .build()
        )
        helper.writableDatabase.close()

        val roomDb = Room.databaseBuilder(context, AfrinaDatabase::class.java, dbName)
            .addMigrations(
                AfrinaDatabase.MIGRATION_4_5,
                AfrinaDatabase.MIGRATION_5_6,
                AfrinaDatabase.MIGRATION_6_7,
                AfrinaDatabase.MIGRATION_7_8,
            )
            .allowMainThreadQueries()
            .build()

        try {
            val videos = roomDb.videoCompositionJobDao().observeAll().first()
            assertEquals(1, videos.size)
            assertEquals("vid-keep", videos.first().jobId)
            assertTrue(roomDb.imageGenerationJobDao().observeAll().first().isEmpty())
            assertTrue(roomDb.cloudVideoGenerationJobDao().observeAll().first().isEmpty())
        } finally {
            roomDb.close()
            context.deleteDatabase(dbName)
        }
    }

    @Test
    fun `migration 5 to 6 preserves v5 image jobs and adds cloud video jobs table`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dbName = "migration_v5_to_v6_test.db"
        context.deleteDatabase(dbName)

        val helper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(dbName)
                .callback(object : SupportSQLiteOpenHelper.Callback(5) {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        db.execSQL("CREATE TABLE IF NOT EXISTS `projects` (`id` TEXT NOT NULL, `name` TEXT NOT NULL, `nameFa` TEXT NOT NULL, `slug` TEXT NOT NULL, `description` TEXT NOT NULL, `descriptionFa` TEXT NOT NULL, `stackTagsCsv` TEXT NOT NULL, `healthStatus` TEXT NOT NULL, `repoFullName` TEXT NOT NULL, `defaultBranch` TEXT NOT NULL, `lastCommitSha` TEXT NOT NULL, `lastBuildStatus` TEXT NOT NULL, `activeEnvironment` TEXT NOT NULL, `updatedAtEpochMs` INTEGER NOT NULL, PRIMARY KEY(`id`))")
                        db.execSQL("CREATE TABLE IF NOT EXISTS `dev_tasks` (`id` TEXT NOT NULL, `projectId` TEXT NOT NULL, `title` TEXT NOT NULL, `titleFa` TEXT NOT NULL, `priority` TEXT NOT NULL, `status` TEXT NOT NULL, `assignedAgent` TEXT, `requiresApproval` INTEGER NOT NULL, `updatedAtEpochMs` INTEGER NOT NULL, PRIMARY KEY(`id`))")
                        db.execSQL("CREATE TABLE IF NOT EXISTS `approval_requests` (`id` TEXT NOT NULL, `projectId` TEXT NOT NULL, `agentRole` TEXT NOT NULL, `actionTitleEn` TEXT NOT NULL, `actionTitleFa` TEXT NOT NULL, `commandPreview` TEXT NOT NULL, `riskLevel` TEXT NOT NULL, `status` TEXT NOT NULL, `createdAtEpochMs` INTEGER NOT NULL, PRIMARY KEY(`id`))")
                        db.execSQL("CREATE TABLE IF NOT EXISTS `agent_activities` (`id` TEXT NOT NULL, `projectId` TEXT NOT NULL, `agentRole` TEXT NOT NULL, `summaryEn` TEXT NOT NULL, `summaryFa` TEXT NOT NULL, `toolInvoked` TEXT NOT NULL, `state` TEXT NOT NULL, `timestampLabel` TEXT NOT NULL, `createdAtEpochMs` INTEGER NOT NULL, PRIMARY KEY(`id`))")
                        db.execSQL("CREATE TABLE IF NOT EXISTS `notifications` (`id` TEXT NOT NULL, `titleEn` TEXT NOT NULL, `titleFa` TEXT NOT NULL, `bodyEn` TEXT NOT NULL, `bodyFa` TEXT NOT NULL, `severity` TEXT NOT NULL, `isRead` INTEGER NOT NULL, `timestampLabel` TEXT NOT NULL, `createdAtEpochMs` INTEGER NOT NULL, PRIMARY KEY(`id`))")
                        db.execSQL("CREATE TABLE IF NOT EXISTS `audit_logs` (`id` TEXT NOT NULL, `actor` TEXT NOT NULL, `action` TEXT NOT NULL, `target` TEXT NOT NULL, `outcome` TEXT NOT NULL, `timestampEpochMs` INTEGER NOT NULL, PRIMARY KEY(`id`))")
                        db.execSQL("CREATE TABLE IF NOT EXISTS `ai_usage_ledger` (`id` TEXT NOT NULL, `persona` TEXT NOT NULL, `providerId` TEXT NOT NULL, `modelId` TEXT NOT NULL, `taskTitle` TEXT NOT NULL, `usageCategory` TEXT NOT NULL, `dataClassification` TEXT NOT NULL, `routingKind` TEXT NOT NULL, `fallbackTriggered` INTEGER NOT NULL, `fallbackReason` TEXT, `inputTokens` INTEGER NOT NULL, `outputTokens` INTEGER NOT NULL, `estimatedApiCostUsd` REAL NOT NULL, `estimatedInfraCostUsd` REAL NOT NULL, `isSimulated` INTEGER NOT NULL, `timestampEpochMs` INTEGER NOT NULL, PRIMARY KEY(`id`))")
                        db.execSQL("CREATE TABLE IF NOT EXISTS `paid_inference_approvals` (`id` TEXT NOT NULL, `persona` TEXT NOT NULL, `taskTitle` TEXT NOT NULL, `complexity` TEXT NOT NULL, `requiresCoding` INTEGER NOT NULL, `requiredModalitiesCsv` TEXT NOT NULL, `dataClassification` TEXT NOT NULL, `explicitSensitiveAuthorized` INTEGER NOT NULL, `targetProviderId` TEXT NOT NULL, `targetModelId` TEXT NOT NULL, `estimatedCostUsd` REAL NOT NULL, `reasonEn` TEXT NOT NULL, `reasonFa` TEXT NOT NULL, `status` TEXT NOT NULL, `isExecuted` INTEGER NOT NULL, `isSimulated` INTEGER NOT NULL, `createdAtEpochMs` INTEGER NOT NULL, `updatedAtEpochMs` INTEGER NOT NULL, PRIMARY KEY(`id`))")
                        db.execSQL("CREATE TABLE IF NOT EXISTS `persona_identities` (`tenantKey` TEXT NOT NULL, `persona` TEXT NOT NULL, `customName` TEXT NOT NULL, `identitySubtitleEn` TEXT NOT NULL, `identitySubtitleFa` TEXT NOT NULL, `roleSummaryEn` TEXT NOT NULL, `roleSummaryFa` TEXT NOT NULL, `responsibilitiesCsv` TEXT NOT NULL, `warmth` REAL NOT NULL, `formality` REAL NOT NULL, `directness` REAL NOT NULL, `empathy` REAL NOT NULL, `technicalDepth` REAL NOT NULL, `communicationStyleEn` TEXT NOT NULL, `communicationStyleFa` TEXT NOT NULL, `vocabularyNotesCsv` TEXT NOT NULL, `knowledgeScopeTagsCsv` TEXT NOT NULL, `behavioralInstructions` TEXT NOT NULL, `voiceProfileName` TEXT NOT NULL, `voiceGender` TEXT NOT NULL, `pitchOffset` REAL NOT NULL, `speakingRate` REAL NOT NULL, `preferredLocaleTag` TEXT NOT NULL, `authorizedVoiceAssetId` TEXT, `avatarProfileId` TEXT NOT NULL, `distinctFaceIdentityId` TEXT, `clothingStyle` TEXT NOT NULL, `appearanceNotes` TEXT NOT NULL, `visualStylePreset` TEXT NOT NULL, `presentationMode` TEXT NOT NULL, `animationIntensity` REAL NOT NULL, `idleMotionEnabled` INTEGER NOT NULL, `authorizedPhotoAssetIdsCsv` TEXT NOT NULL, `authorizedVideoAssetIdsCsv` TEXT NOT NULL, `preferredLanguage` TEXT NOT NULL, `responseLength` TEXT NOT NULL, `proactivityLevel` REAL NOT NULL, `confirmBeforeExternalActions` INTEGER NOT NULL, `securityRoleAnchor` TEXT NOT NULL, `minimumDataClassification` TEXT NOT NULL, `updatedAtEpochMs` INTEGER NOT NULL, PRIMARY KEY(`tenantKey`, `persona`))")
                        db.execSQL("CREATE TABLE IF NOT EXISTS `persona_identity_revisions` (`id` TEXT NOT NULL, `tenantKey` TEXT NOT NULL, `persona` TEXT NOT NULL, `version` INTEGER NOT NULL, `configurationJson` TEXT NOT NULL, `changeSummary` TEXT NOT NULL, `changedAtEpochMs` INTEGER NOT NULL, PRIMARY KEY(`id`))")
                        db.execSQL("CREATE TABLE IF NOT EXISTS `identity_media_assets` (`id` TEXT NOT NULL, `ownerTenantKey` TEXT NOT NULL, `kind` TEXT NOT NULL, `privateVaultAlias` TEXT NOT NULL, `mimeType` TEXT NOT NULL, `distinctFaceIdentityId` TEXT, `durationMs` INTEGER, `explicitLikenessOrVoiceAuthorized` INTEGER NOT NULL, `subjectAgeStatus` TEXT NOT NULL, `createdAtEpochMs` INTEGER NOT NULL, PRIMARY KEY(`id`))")
                        db.execSQL("CREATE TABLE IF NOT EXISTS `digital_twin_profiles` (`tenantKey` TEXT NOT NULL, `gender` TEXT NOT NULL, `likenessAuthorized` INTEGER NOT NULL, `voiceAuthorized` INTEGER NOT NULL, `subjectAgeStatus` TEXT NOT NULL, `authorizedPhotoAssetIdsCsv` TEXT NOT NULL, `authorizedVideoAssetIdsCsv` TEXT NOT NULL, `authorizedVoiceAssetIdsCsv` TEXT NOT NULL, `communicationStyleSummary` TEXT, `approvedVocabularyCsv` TEXT NOT NULL, `approvedKnowledgeMemoryIdsCsv` TEXT NOT NULL, `editablePersonalityJson` TEXT, `behaviorNotes` TEXT, `updatedAtEpochMs` INTEGER NOT NULL, PRIMARY KEY(`tenantKey`))")
                        db.execSQL("CREATE TABLE IF NOT EXISTS `customer_onboardings` (`customerId` TEXT NOT NULL, `displayName` TEXT NOT NULL, `status` TEXT NOT NULL, `subjectAgeStatus` TEXT NOT NULL, `contentPolicyAccepted` INTEGER NOT NULL, `likenessUseAuthorized` INTEGER NOT NULL, `voiceUseAuthorized` INTEGER NOT NULL, `createdAtEpochMs` INTEGER NOT NULL, PRIMARY KEY(`customerId`))")
                        db.execSQL("CREATE TABLE IF NOT EXISTS `shared_memories` (`id` TEXT NOT NULL, `tenantKey` TEXT NOT NULL, `layer` TEXT NOT NULL, `contentSummary` TEXT NOT NULL, `dataClassification` TEXT NOT NULL, `sourcePersona` TEXT NOT NULL, `sourceKind` TEXT NOT NULL, `sourceReferenceId` TEXT NOT NULL, `lastReviewedByOwner` INTEGER NOT NULL, `recordedAtEpochMs` INTEGER NOT NULL, `confidence` REAL NOT NULL, `reviewStatus` TEXT NOT NULL, `ownerCorrectionNote` TEXT, `projectId` TEXT, `preferenceKey` TEXT, `verifiedExperienceCount` INTEGER NOT NULL, `updatedAtEpochMs` INTEGER NOT NULL, PRIMARY KEY(`id`))")
                        db.execSQL("CREATE TABLE IF NOT EXISTS `video_composition_jobs` (`jobId` TEXT NOT NULL, `title` TEXT NOT NULL, `status` TEXT NOT NULL, `progress` REAL NOT NULL, `stageLabelEn` TEXT NOT NULL, `stageLabelFa` TEXT NOT NULL, `executionMode` TEXT NOT NULL, `engineLabel` TEXT NOT NULL, `orientation` TEXT NOT NULL, `imageCount` INTEGER NOT NULL, `audioAttached` INTEGER NOT NULL, `audioStatus` TEXT NOT NULL, `outputUriString` TEXT, `filePath` TEXT, `fileSizeBytes` INTEGER, `durationMs` INTEGER, `width` INTEGER, `height` INTEGER, `hasVideoTrack` INTEGER, `hasAudioTrack` INTEGER, `videoMimeType` TEXT, `audioMimeType` TEXT, `verifiedAtEpochMs` INTEGER, `errorMessage` TEXT, `createdAtEpochMs` INTEGER NOT NULL, `updatedAtEpochMs` INTEGER NOT NULL, PRIMARY KEY(`jobId`))")
                        db.execSQL("CREATE TABLE IF NOT EXISTS `image_generation_jobs` (`jobId` TEXT NOT NULL, `title` TEXT NOT NULL, `prompt` TEXT NOT NULL, `negativePrompt` TEXT NOT NULL, `persona` TEXT NOT NULL, `aspectRatio` TEXT NOT NULL, `resolution` TEXT NOT NULL, `providerId` TEXT NOT NULL, `modelId` TEXT NOT NULL, `status` TEXT NOT NULL, `progress` REAL NOT NULL, `stageLabelEn` TEXT NOT NULL, `stageLabelFa` TEXT NOT NULL, `executionMode` TEXT NOT NULL, `estimatedCostUsd` REAL NOT NULL, `actualChargedCostUsd` REAL, `actualCostAvailableFromProvider` INTEGER NOT NULL, `pricingNoteEn` TEXT NOT NULL, `pricingNoteFa` TEXT NOT NULL, `approvalId` TEXT, `dataClassification` TEXT NOT NULL, `explicitSensitiveAuthorized` INTEGER NOT NULL, `outputUriString` TEXT, `filePath` TEXT, `fileSizeBytes` INTEGER, `width` INTEGER, `height` INTEGER, `mimeType` TEXT, `sha256Hex` TEXT, `verifiedAtEpochMs` INTEGER, `errorMessage` TEXT, `createdAtEpochMs` INTEGER NOT NULL, `updatedAtEpochMs` INTEGER NOT NULL, PRIMARY KEY(`jobId`))")
                        db.execSQL("INSERT INTO `image_generation_jobs` VALUES ('img-keep', 'Kept Image', 'Courtyard', '', 'ARCHITECT_STRATEGIST', 'SQUARE_1_1', 'RES_1K', 'firebase-ai-logic-gemini', 'gemini-2.5-flash-image', 'COMPLETED', 1.0, 'Done', 'انجام شد', 'REAL_PROVIDER_GENERATION', 0.039, NULL, 0, 'Est', 'برآورد', NULL, 'PUBLIC_OR_SYNTHETIC', 0, 'content://img', '/tmp/i.png', 2048, 1024, 1024, 'image/png', 'abc', 5000, NULL, 5000, 5000)")
                    }

                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                })
                .build()
        )
        helper.writableDatabase.close()

        val roomDb = Room.databaseBuilder(context, AfrinaDatabase::class.java, dbName)
            .addMigrations(
                AfrinaDatabase.MIGRATION_5_6,
                AfrinaDatabase.MIGRATION_6_7,
                AfrinaDatabase.MIGRATION_7_8,
            )
            .allowMainThreadQueries()
            .build()

        try {
            val images = roomDb.imageGenerationJobDao().observeAll().first()
            assertEquals(1, images.size)
            assertEquals("img-keep", images.first().jobId)
            assertTrue(roomDb.cloudVideoGenerationJobDao().observeAll().first().isEmpty())
        } finally {
            roomDb.close()
            context.deleteDatabase(dbName)
        }
    }

    @Test
    fun `migration 6 to 7 preserves v6 cloud video jobs and adds strategic architecture tables`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dbName = "migration_v6_to_v7_test.db"
        context.deleteDatabase(dbName)

        val helper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(dbName)
                .callback(object : SupportSQLiteOpenHelper.Callback(6) {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        db.execSQL("CREATE TABLE IF NOT EXISTS `projects` (`id` TEXT NOT NULL, `name` TEXT NOT NULL, `nameFa` TEXT NOT NULL, `slug` TEXT NOT NULL, `description` TEXT NOT NULL, `descriptionFa` TEXT NOT NULL, `stackTagsCsv` TEXT NOT NULL, `healthStatus` TEXT NOT NULL, `repoFullName` TEXT NOT NULL, `defaultBranch` TEXT NOT NULL, `lastCommitSha` TEXT NOT NULL, `lastBuildStatus` TEXT NOT NULL, `activeEnvironment` TEXT NOT NULL, `updatedAtEpochMs` INTEGER NOT NULL, PRIMARY KEY(`id`))")
                        db.execSQL("CREATE TABLE IF NOT EXISTS `dev_tasks` (`id` TEXT NOT NULL, `projectId` TEXT NOT NULL, `title` TEXT NOT NULL, `titleFa` TEXT NOT NULL, `priority` TEXT NOT NULL, `status` TEXT NOT NULL, `assignedAgent` TEXT, `requiresApproval` INTEGER NOT NULL, `updatedAtEpochMs` INTEGER NOT NULL, PRIMARY KEY(`id`))")
                        db.execSQL("CREATE TABLE IF NOT EXISTS `approval_requests` (`id` TEXT NOT NULL, `projectId` TEXT NOT NULL, `agentRole` TEXT NOT NULL, `actionTitleEn` TEXT NOT NULL, `actionTitleFa` TEXT NOT NULL, `commandPreview` TEXT NOT NULL, `riskLevel` TEXT NOT NULL, `status` TEXT NOT NULL, `createdAtEpochMs` INTEGER NOT NULL, PRIMARY KEY(`id`))")
                        db.execSQL("CREATE TABLE IF NOT EXISTS `agent_activities` (`id` TEXT NOT NULL, `projectId` TEXT NOT NULL, `agentRole` TEXT NOT NULL, `summaryEn` TEXT NOT NULL, `summaryFa` TEXT NOT NULL, `toolInvoked` TEXT NOT NULL, `state` TEXT NOT NULL, `timestampLabel` TEXT NOT NULL, `createdAtEpochMs` INTEGER NOT NULL, PRIMARY KEY(`id`))")
                        db.execSQL("CREATE TABLE IF NOT EXISTS `notifications` (`id` TEXT NOT NULL, `titleEn` TEXT NOT NULL, `titleFa` TEXT NOT NULL, `bodyEn` TEXT NOT NULL, `bodyFa` TEXT NOT NULL, `severity` TEXT NOT NULL, `isRead` INTEGER NOT NULL, `timestampLabel` TEXT NOT NULL, `createdAtEpochMs` INTEGER NOT NULL, PRIMARY KEY(`id`))")
                        db.execSQL("CREATE TABLE IF NOT EXISTS `audit_logs` (`id` TEXT NOT NULL, `actor` TEXT NOT NULL, `action` TEXT NOT NULL, `target` TEXT NOT NULL, `outcome` TEXT NOT NULL, `timestampEpochMs` INTEGER NOT NULL, PRIMARY KEY(`id`))")
                        db.execSQL("CREATE TABLE IF NOT EXISTS `ai_usage_ledger` (`id` TEXT NOT NULL, `persona` TEXT NOT NULL, `providerId` TEXT NOT NULL, `modelId` TEXT NOT NULL, `taskTitle` TEXT NOT NULL, `usageCategory` TEXT NOT NULL, `dataClassification` TEXT NOT NULL, `routingKind` TEXT NOT NULL, `fallbackTriggered` INTEGER NOT NULL, `fallbackReason` TEXT, `inputTokens` INTEGER NOT NULL, `outputTokens` INTEGER NOT NULL, `estimatedApiCostUsd` REAL NOT NULL, `estimatedInfraCostUsd` REAL NOT NULL, `isSimulated` INTEGER NOT NULL, `timestampEpochMs` INTEGER NOT NULL, PRIMARY KEY(`id`))")
                        db.execSQL("CREATE TABLE IF NOT EXISTS `paid_inference_approvals` (`id` TEXT NOT NULL, `persona` TEXT NOT NULL, `taskTitle` TEXT NOT NULL, `complexity` TEXT NOT NULL, `requiresCoding` INTEGER NOT NULL, `requiredModalitiesCsv` TEXT NOT NULL, `dataClassification` TEXT NOT NULL, `explicitSensitiveAuthorized` INTEGER NOT NULL, `targetProviderId` TEXT NOT NULL, `targetModelId` TEXT NOT NULL, `estimatedCostUsd` REAL NOT NULL, `reasonEn` TEXT NOT NULL, `reasonFa` TEXT NOT NULL, `status` TEXT NOT NULL, `isExecuted` INTEGER NOT NULL, `isSimulated` INTEGER NOT NULL, `createdAtEpochMs` INTEGER NOT NULL, `updatedAtEpochMs` INTEGER NOT NULL, PRIMARY KEY(`id`))")
                        db.execSQL("CREATE TABLE IF NOT EXISTS `persona_identities` (`tenantKey` TEXT NOT NULL, `persona` TEXT NOT NULL, `customName` TEXT NOT NULL, `identitySubtitleEn` TEXT NOT NULL, `identitySubtitleFa` TEXT NOT NULL, `roleSummaryEn` TEXT NOT NULL, `roleSummaryFa` TEXT NOT NULL, `responsibilitiesCsv` TEXT NOT NULL, `warmth` REAL NOT NULL, `formality` REAL NOT NULL, `directness` REAL NOT NULL, `empathy` REAL NOT NULL, `technicalDepth` REAL NOT NULL, `communicationStyleEn` TEXT NOT NULL, `communicationStyleFa` TEXT NOT NULL, `vocabularyNotesCsv` TEXT NOT NULL, `knowledgeScopeTagsCsv` TEXT NOT NULL, `behavioralInstructions` TEXT NOT NULL, `voiceProfileName` TEXT NOT NULL, `voiceGender` TEXT NOT NULL, `pitchOffset` REAL NOT NULL, `speakingRate` REAL NOT NULL, `preferredLocaleTag` TEXT NOT NULL, `authorizedVoiceAssetId` TEXT, `avatarProfileId` TEXT NOT NULL, `distinctFaceIdentityId` TEXT, `clothingStyle` TEXT NOT NULL, `appearanceNotes` TEXT NOT NULL, `visualStylePreset` TEXT NOT NULL, `presentationMode` TEXT NOT NULL, `animationIntensity` REAL NOT NULL, `idleMotionEnabled` INTEGER NOT NULL, `authorizedPhotoAssetIdsCsv` TEXT NOT NULL, `authorizedVideoAssetIdsCsv` TEXT NOT NULL, `preferredLanguage` TEXT NOT NULL, `responseLength` TEXT NOT NULL, `proactivityLevel` REAL NOT NULL, `confirmBeforeExternalActions` INTEGER NOT NULL, `securityRoleAnchor` TEXT NOT NULL, `minimumDataClassification` TEXT NOT NULL, `updatedAtEpochMs` INTEGER NOT NULL, PRIMARY KEY(`tenantKey`, `persona`))")
                        db.execSQL("CREATE TABLE IF NOT EXISTS `persona_identity_revisions` (`id` TEXT NOT NULL, `tenantKey` TEXT NOT NULL, `persona` TEXT NOT NULL, `version` INTEGER NOT NULL, `configurationJson` TEXT NOT NULL, `changeSummary` TEXT NOT NULL, `changedAtEpochMs` INTEGER NOT NULL, PRIMARY KEY(`id`))")
                        db.execSQL("CREATE TABLE IF NOT EXISTS `identity_media_assets` (`id` TEXT NOT NULL, `ownerTenantKey` TEXT NOT NULL, `kind` TEXT NOT NULL, `privateVaultAlias` TEXT NOT NULL, `mimeType` TEXT NOT NULL, `distinctFaceIdentityId` TEXT, `durationMs` INTEGER, `explicitLikenessOrVoiceAuthorized` INTEGER NOT NULL, `subjectAgeStatus` TEXT NOT NULL, `createdAtEpochMs` INTEGER NOT NULL, PRIMARY KEY(`id`))")
                        db.execSQL("CREATE TABLE IF NOT EXISTS `digital_twin_profiles` (`tenantKey` TEXT NOT NULL, `gender` TEXT NOT NULL, `likenessAuthorized` INTEGER NOT NULL, `voiceAuthorized` INTEGER NOT NULL, `subjectAgeStatus` TEXT NOT NULL, `authorizedPhotoAssetIdsCsv` TEXT NOT NULL, `authorizedVideoAssetIdsCsv` TEXT NOT NULL, `authorizedVoiceAssetIdsCsv` TEXT NOT NULL, `communicationStyleSummary` TEXT, `approvedVocabularyCsv` TEXT NOT NULL, `approvedKnowledgeMemoryIdsCsv` TEXT NOT NULL, `editablePersonalityJson` TEXT, `behaviorNotes` TEXT, `updatedAtEpochMs` INTEGER NOT NULL, PRIMARY KEY(`tenantKey`))")
                        db.execSQL("CREATE TABLE IF NOT EXISTS `customer_onboardings` (`customerId` TEXT NOT NULL, `displayName` TEXT NOT NULL, `status` TEXT NOT NULL, `subjectAgeStatus` TEXT NOT NULL, `contentPolicyAccepted` INTEGER NOT NULL, `likenessUseAuthorized` INTEGER NOT NULL, `voiceUseAuthorized` INTEGER NOT NULL, `createdAtEpochMs` INTEGER NOT NULL, PRIMARY KEY(`customerId`))")
                        db.execSQL("CREATE TABLE IF NOT EXISTS `shared_memories` (`id` TEXT NOT NULL, `tenantKey` TEXT NOT NULL, `layer` TEXT NOT NULL, `contentSummary` TEXT NOT NULL, `dataClassification` TEXT NOT NULL, `sourcePersona` TEXT NOT NULL, `sourceKind` TEXT NOT NULL, `sourceReferenceId` TEXT NOT NULL, `lastReviewedByOwner` INTEGER NOT NULL, `recordedAtEpochMs` INTEGER NOT NULL, `confidence` REAL NOT NULL, `reviewStatus` TEXT NOT NULL, `ownerCorrectionNote` TEXT, `projectId` TEXT, `preferenceKey` TEXT, `verifiedExperienceCount` INTEGER NOT NULL, `updatedAtEpochMs` INTEGER NOT NULL, PRIMARY KEY(`id`))")
                        db.execSQL("CREATE TABLE IF NOT EXISTS `video_composition_jobs` (`jobId` TEXT NOT NULL, `title` TEXT NOT NULL, `status` TEXT NOT NULL, `progress` REAL NOT NULL, `stageLabelEn` TEXT NOT NULL, `stageLabelFa` TEXT NOT NULL, `executionMode` TEXT NOT NULL, `engineLabel` TEXT NOT NULL, `orientation` TEXT NOT NULL, `imageCount` INTEGER NOT NULL, `audioAttached` INTEGER NOT NULL, `audioStatus` TEXT NOT NULL, `outputUriString` TEXT, `filePath` TEXT, `fileSizeBytes` INTEGER, `durationMs` INTEGER, `width` INTEGER, `height` INTEGER, `hasVideoTrack` INTEGER, `hasAudioTrack` INTEGER, `videoMimeType` TEXT, `audioMimeType` TEXT, `verifiedAtEpochMs` INTEGER, `errorMessage` TEXT, `createdAtEpochMs` INTEGER NOT NULL, `updatedAtEpochMs` INTEGER NOT NULL, PRIMARY KEY(`jobId`))")
                        db.execSQL("CREATE TABLE IF NOT EXISTS `image_generation_jobs` (`jobId` TEXT NOT NULL, `title` TEXT NOT NULL, `prompt` TEXT NOT NULL, `negativePrompt` TEXT NOT NULL, `persona` TEXT NOT NULL, `aspectRatio` TEXT NOT NULL, `resolution` TEXT NOT NULL, `providerId` TEXT NOT NULL, `modelId` TEXT NOT NULL, `status` TEXT NOT NULL, `progress` REAL NOT NULL, `stageLabelEn` TEXT NOT NULL, `stageLabelFa` TEXT NOT NULL, `executionMode` TEXT NOT NULL, `estimatedCostUsd` REAL NOT NULL, `actualChargedCostUsd` REAL, `actualCostAvailableFromProvider` INTEGER NOT NULL, `pricingNoteEn` TEXT NOT NULL, `pricingNoteFa` TEXT NOT NULL, `approvalId` TEXT, `dataClassification` TEXT NOT NULL, `explicitSensitiveAuthorized` INTEGER NOT NULL, `outputUriString` TEXT, `filePath` TEXT, `fileSizeBytes` INTEGER, `width` INTEGER, `height` INTEGER, `mimeType` TEXT, `sha256Hex` TEXT, `verifiedAtEpochMs` INTEGER, `errorMessage` TEXT, `createdAtEpochMs` INTEGER NOT NULL, `updatedAtEpochMs` INTEGER NOT NULL, PRIMARY KEY(`jobId`))")
                        db.execSQL("CREATE TABLE IF NOT EXISTS `cloud_video_generation_jobs` (`jobId` TEXT NOT NULL, `idempotencyKey` TEXT NOT NULL, `providerJobId` TEXT, `title` TEXT NOT NULL, `prompt` TEXT NOT NULL, `mode` TEXT NOT NULL, `referenceImageUriString` TEXT, `motionGuidance` TEXT NOT NULL, `styleGuidance` TEXT NOT NULL, `persona` TEXT NOT NULL, `aspectRatio` TEXT NOT NULL, `durationSeconds` INTEGER NOT NULL, `resolution` TEXT NOT NULL, `providerId` TEXT NOT NULL, `modelId` TEXT NOT NULL, `status` TEXT NOT NULL, `awaitingBudgetApproval` INTEGER NOT NULL, `progressFraction` REAL, `progressAvailable` INTEGER NOT NULL, `stageLabelEn` TEXT NOT NULL, `stageLabelFa` TEXT NOT NULL, `executionMode` TEXT NOT NULL, `retryCount` INTEGER NOT NULL, `maxRetries` INTEGER NOT NULL, `estimatedCostUsd` REAL NOT NULL, `actualChargedCostUsd` REAL, `actualCostAvailableFromProvider` INTEGER NOT NULL, `pricingNoteEn` TEXT NOT NULL, `pricingNoteFa` TEXT NOT NULL, `approvalId` TEXT, `dataClassification` TEXT NOT NULL, `explicitSensitiveAuthorized` INTEGER NOT NULL, `outputUriString` TEXT, `filePath` TEXT, `fileSizeBytes` INTEGER, `durationMs` INTEGER, `width` INTEGER, `height` INTEGER, `hasAudioTrack` INTEGER, `videoMimeType` TEXT, `sha256Hex` TEXT, `verifiedAtEpochMs` INTEGER, `errorMessage` TEXT, `createdAtEpochMs` INTEGER NOT NULL, `updatedAtEpochMs` INTEGER NOT NULL, PRIMARY KEY(`jobId`))")
                        db.execSQL("INSERT INTO `cloud_video_generation_jobs` VALUES ('cloud-vid-keep', 'idem-1', 'prov-job-1', 'Kept Cloud Video', 'Cinematic drone shot', 'TEXT_TO_VIDEO', NULL, 'HIGH', 'CINEMATIC', 'ARCHITECT_STRATEGIST', 'LANDSCAPE_16_9', 5, 'RES_720P', 'google-vertex-veo', 'veo-2.0', 'COMPLETED', 0, 1.0, 1, 'Done', 'انجام شد', 'REAL_PROVIDER_GENERATION', 0, 3, 0.40, NULL, 0, 'Est', 'برآورد', NULL, 'PUBLIC_OR_SYNTHETIC', 0, 'content://cvid', '/tmp/cv.mp4', 4096, 5000, 1280, 720, 1, 'video/avc', 'def', 6000, NULL, 6000, 6000)")
                    }

                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                })
                .build()
        )
        helper.writableDatabase.close()

        val roomDb = Room.databaseBuilder(context, AfrinaDatabase::class.java, dbName)
            .addMigrations(
                AfrinaDatabase.MIGRATION_6_7,
                AfrinaDatabase.MIGRATION_7_8,
            )
            .allowMainThreadQueries()
            .build()

        try {
            val cloudVideos = roomDb.cloudVideoGenerationJobDao().observeAll().first()
            assertEquals(1, cloudVideos.size)
            assertEquals("cloud-vid-keep", cloudVideos.first().jobId)
            assertTrue(roomDb.strategicPolicyMemoryDao().observeAll().first().isEmpty())
            assertTrue(roomDb.providerNetworkDao().observeAll().first().isEmpty())
            assertTrue(roomDb.uapsClientGrantDao().observeAll().first().isEmpty())
            assertTrue(roomDb.socialAccountDao().observeAll().first().isEmpty())
        } finally {
            roomDb.close()
            context.deleteDatabase(dbName)
        }
    }

    @Test
    fun `migration 7 to 8 preserves v7 policies and adds uaps and social hub tables`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dbName = "migration_v7_to_v8_test.db"
        context.deleteDatabase(dbName)

        val helper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(dbName)
                .callback(object : SupportSQLiteOpenHelper.Callback(7) {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        db.execSQL("CREATE TABLE IF NOT EXISTS `projects` (`id` TEXT NOT NULL, `name` TEXT NOT NULL, `nameFa` TEXT NOT NULL, `slug` TEXT NOT NULL, `description` TEXT NOT NULL, `descriptionFa` TEXT NOT NULL, `stackTagsCsv` TEXT NOT NULL, `healthStatus` TEXT NOT NULL, `repoFullName` TEXT NOT NULL, `defaultBranch` TEXT NOT NULL, `lastCommitSha` TEXT NOT NULL, `lastBuildStatus` TEXT NOT NULL, `activeEnvironment` TEXT NOT NULL, `updatedAtEpochMs` INTEGER NOT NULL, PRIMARY KEY(`id`))")
                        db.execSQL("CREATE TABLE IF NOT EXISTS `dev_tasks` (`id` TEXT NOT NULL, `projectId` TEXT NOT NULL, `title` TEXT NOT NULL, `titleFa` TEXT NOT NULL, `priority` TEXT NOT NULL, `status` TEXT NOT NULL, `assignedAgent` TEXT, `requiresApproval` INTEGER NOT NULL, `updatedAtEpochMs` INTEGER NOT NULL, PRIMARY KEY(`id`))")
                        db.execSQL("CREATE TABLE IF NOT EXISTS `approval_requests` (`id` TEXT NOT NULL, `projectId` TEXT NOT NULL, `agentRole` TEXT NOT NULL, `actionTitleEn` TEXT NOT NULL, `actionTitleFa` TEXT NOT NULL, `commandPreview` TEXT NOT NULL, `riskLevel` TEXT NOT NULL, `status` TEXT NOT NULL, `createdAtEpochMs` INTEGER NOT NULL, PRIMARY KEY(`id`))")
                        db.execSQL("CREATE TABLE IF NOT EXISTS `agent_activities` (`id` TEXT NOT NULL, `projectId` TEXT NOT NULL, `agentRole` TEXT NOT NULL, `summaryEn` TEXT NOT NULL, `summaryFa` TEXT NOT NULL, `toolInvoked` TEXT NOT NULL, `state` TEXT NOT NULL, `timestampLabel` TEXT NOT NULL, `createdAtEpochMs` INTEGER NOT NULL, PRIMARY KEY(`id`))")
                        db.execSQL("CREATE TABLE IF NOT EXISTS `notifications` (`id` TEXT NOT NULL, `titleEn` TEXT NOT NULL, `titleFa` TEXT NOT NULL, `bodyEn` TEXT NOT NULL, `bodyFa` TEXT NOT NULL, `severity` TEXT NOT NULL, `isRead` INTEGER NOT NULL, `timestampLabel` TEXT NOT NULL, `createdAtEpochMs` INTEGER NOT NULL, PRIMARY KEY(`id`))")
                        db.execSQL("CREATE TABLE IF NOT EXISTS `audit_logs` (`id` TEXT NOT NULL, `actor` TEXT NOT NULL, `action` TEXT NOT NULL, `target` TEXT NOT NULL, `outcome` TEXT NOT NULL, `timestampEpochMs` INTEGER NOT NULL, PRIMARY KEY(`id`))")
                        db.execSQL("CREATE TABLE IF NOT EXISTS `ai_usage_ledger` (`id` TEXT NOT NULL, `persona` TEXT NOT NULL, `providerId` TEXT NOT NULL, `modelId` TEXT NOT NULL, `taskTitle` TEXT NOT NULL, `usageCategory` TEXT NOT NULL, `dataClassification` TEXT NOT NULL, `routingKind` TEXT NOT NULL, `fallbackTriggered` INTEGER NOT NULL, `fallbackReason` TEXT, `inputTokens` INTEGER NOT NULL, `outputTokens` INTEGER NOT NULL, `estimatedApiCostUsd` REAL NOT NULL, `estimatedInfraCostUsd` REAL NOT NULL, `isSimulated` INTEGER NOT NULL, `timestampEpochMs` INTEGER NOT NULL, PRIMARY KEY(`id`))")
                        db.execSQL("CREATE TABLE IF NOT EXISTS `paid_inference_approvals` (`id` TEXT NOT NULL, `persona` TEXT NOT NULL, `taskTitle` TEXT NOT NULL, `complexity` TEXT NOT NULL, `requiresCoding` INTEGER NOT NULL, `requiredModalitiesCsv` TEXT NOT NULL, `dataClassification` TEXT NOT NULL, `explicitSensitiveAuthorized` INTEGER NOT NULL, `targetProviderId` TEXT NOT NULL, `targetModelId` TEXT NOT NULL, `estimatedCostUsd` REAL NOT NULL, `reasonEn` TEXT NOT NULL, `reasonFa` TEXT NOT NULL, `status` TEXT NOT NULL, `isExecuted` INTEGER NOT NULL, `isSimulated` INTEGER NOT NULL, `createdAtEpochMs` INTEGER NOT NULL, `updatedAtEpochMs` INTEGER NOT NULL, PRIMARY KEY(`id`))")
                        db.execSQL("CREATE TABLE IF NOT EXISTS `persona_identities` (`tenantKey` TEXT NOT NULL, `persona` TEXT NOT NULL, `customName` TEXT NOT NULL, `identitySubtitleEn` TEXT NOT NULL, `identitySubtitleFa` TEXT NOT NULL, `roleSummaryEn` TEXT NOT NULL, `roleSummaryFa` TEXT NOT NULL, `responsibilitiesCsv` TEXT NOT NULL, `warmth` REAL NOT NULL, `formality` REAL NOT NULL, `directness` REAL NOT NULL, `empathy` REAL NOT NULL, `technicalDepth` REAL NOT NULL, `communicationStyleEn` TEXT NOT NULL, `communicationStyleFa` TEXT NOT NULL, `vocabularyNotesCsv` TEXT NOT NULL, `knowledgeScopeTagsCsv` TEXT NOT NULL, `behavioralInstructions` TEXT NOT NULL, `voiceProfileName` TEXT NOT NULL, `voiceGender` TEXT NOT NULL, `pitchOffset` REAL NOT NULL, `speakingRate` REAL NOT NULL, `preferredLocaleTag` TEXT NOT NULL, `authorizedVoiceAssetId` TEXT, `avatarProfileId` TEXT NOT NULL, `distinctFaceIdentityId` TEXT, `clothingStyle` TEXT NOT NULL, `appearanceNotes` TEXT NOT NULL, `visualStylePreset` TEXT NOT NULL, `presentationMode` TEXT NOT NULL, `animationIntensity` REAL NOT NULL, `idleMotionEnabled` INTEGER NOT NULL, `authorizedPhotoAssetIdsCsv` TEXT NOT NULL, `authorizedVideoAssetIdsCsv` TEXT NOT NULL, `preferredLanguage` TEXT NOT NULL, `responseLength` TEXT NOT NULL, `proactivityLevel` REAL NOT NULL, `confirmBeforeExternalActions` INTEGER NOT NULL, `securityRoleAnchor` TEXT NOT NULL, `minimumDataClassification` TEXT NOT NULL, `updatedAtEpochMs` INTEGER NOT NULL, PRIMARY KEY(`tenantKey`, `persona`))")
                        db.execSQL("CREATE TABLE IF NOT EXISTS `persona_identity_revisions` (`id` TEXT NOT NULL, `tenantKey` TEXT NOT NULL, `persona` TEXT NOT NULL, `version` INTEGER NOT NULL, `configurationJson` TEXT NOT NULL, `changeSummary` TEXT NOT NULL, `changedAtEpochMs` INTEGER NOT NULL, PRIMARY KEY(`id`))")
                        db.execSQL("CREATE TABLE IF NOT EXISTS `identity_media_assets` (`id` TEXT NOT NULL, `ownerTenantKey` TEXT NOT NULL, `kind` TEXT NOT NULL, `privateVaultAlias` TEXT NOT NULL, `mimeType` TEXT NOT NULL, `distinctFaceIdentityId` TEXT, `durationMs` INTEGER, `explicitLikenessOrVoiceAuthorized` INTEGER NOT NULL, `subjectAgeStatus` TEXT NOT NULL, `createdAtEpochMs` INTEGER NOT NULL, PRIMARY KEY(`id`))")
                        db.execSQL("CREATE TABLE IF NOT EXISTS `digital_twin_profiles` (`tenantKey` TEXT NOT NULL, `gender` TEXT NOT NULL, `likenessAuthorized` INTEGER NOT NULL, `voiceAuthorized` INTEGER NOT NULL, `subjectAgeStatus` TEXT NOT NULL, `authorizedPhotoAssetIdsCsv` TEXT NOT NULL, `authorizedVideoAssetIdsCsv` TEXT NOT NULL, `authorizedVoiceAssetIdsCsv` TEXT NOT NULL, `communicationStyleSummary` TEXT, `approvedVocabularyCsv` TEXT NOT NULL, `approvedKnowledgeMemoryIdsCsv` TEXT NOT NULL, `editablePersonalityJson` TEXT, `behaviorNotes` TEXT, `updatedAtEpochMs` INTEGER NOT NULL, PRIMARY KEY(`tenantKey`))")
                        db.execSQL("CREATE TABLE IF NOT EXISTS `customer_onboardings` (`customerId` TEXT NOT NULL, `displayName` TEXT NOT NULL, `status` TEXT NOT NULL, `subjectAgeStatus` TEXT NOT NULL, `contentPolicyAccepted` INTEGER NOT NULL, `likenessUseAuthorized` INTEGER NOT NULL, `voiceUseAuthorized` INTEGER NOT NULL, `createdAtEpochMs` INTEGER NOT NULL, PRIMARY KEY(`customerId`))")
                        db.execSQL("CREATE TABLE IF NOT EXISTS `shared_memories` (`id` TEXT NOT NULL, `tenantKey` TEXT NOT NULL, `layer` TEXT NOT NULL, `contentSummary` TEXT NOT NULL, `dataClassification` TEXT NOT NULL, `sourcePersona` TEXT NOT NULL, `sourceKind` TEXT NOT NULL, `sourceReferenceId` TEXT NOT NULL, `lastReviewedByOwner` INTEGER NOT NULL, `recordedAtEpochMs` INTEGER NOT NULL, `confidence` REAL NOT NULL, `reviewStatus` TEXT NOT NULL, `ownerCorrectionNote` TEXT, `projectId` TEXT, `preferenceKey` TEXT, `verifiedExperienceCount` INTEGER NOT NULL, `updatedAtEpochMs` INTEGER NOT NULL, PRIMARY KEY(`id`))")
                        db.execSQL("CREATE TABLE IF NOT EXISTS `video_composition_jobs` (`jobId` TEXT NOT NULL, `title` TEXT NOT NULL, `status` TEXT NOT NULL, `progress` REAL NOT NULL, `stageLabelEn` TEXT NOT NULL, `stageLabelFa` TEXT NOT NULL, `executionMode` TEXT NOT NULL, `engineLabel` TEXT NOT NULL, `orientation` TEXT NOT NULL, `imageCount` INTEGER NOT NULL, `audioAttached` INTEGER NOT NULL, `audioStatus` TEXT NOT NULL, `outputUriString` TEXT, `filePath` TEXT, `fileSizeBytes` INTEGER, `durationMs` INTEGER, `width` INTEGER, `height` INTEGER, `hasVideoTrack` INTEGER, `hasAudioTrack` INTEGER, `videoMimeType` TEXT, `audioMimeType` TEXT, `verifiedAtEpochMs` INTEGER, `errorMessage` TEXT, `createdAtEpochMs` INTEGER NOT NULL, `updatedAtEpochMs` INTEGER NOT NULL, PRIMARY KEY(`jobId`))")
                        db.execSQL("CREATE TABLE IF NOT EXISTS `image_generation_jobs` (`jobId` TEXT NOT NULL, `title` TEXT NOT NULL, `prompt` TEXT NOT NULL, `negativePrompt` TEXT NOT NULL, `persona` TEXT NOT NULL, `aspectRatio` TEXT NOT NULL, `resolution` TEXT NOT NULL, `providerId` TEXT NOT NULL, `modelId` TEXT NOT NULL, `status` TEXT NOT NULL, `progress` REAL NOT NULL, `stageLabelEn` TEXT NOT NULL, `stageLabelFa` TEXT NOT NULL, `executionMode` TEXT NOT NULL, `estimatedCostUsd` REAL NOT NULL, `actualChargedCostUsd` REAL, `actualCostAvailableFromProvider` INTEGER NOT NULL, `pricingNoteEn` TEXT NOT NULL, `pricingNoteFa` TEXT NOT NULL, `approvalId` TEXT, `dataClassification` TEXT NOT NULL, `explicitSensitiveAuthorized` INTEGER NOT NULL, `outputUriString` TEXT, `filePath` TEXT, `fileSizeBytes` INTEGER, `width` INTEGER, `height` INTEGER, `mimeType` TEXT, `sha256Hex` TEXT, `verifiedAtEpochMs` INTEGER, `errorMessage` TEXT, `createdAtEpochMs` INTEGER NOT NULL, `updatedAtEpochMs` INTEGER NOT NULL, PRIMARY KEY(`jobId`))")
                        db.execSQL("CREATE TABLE IF NOT EXISTS `cloud_video_generation_jobs` (`jobId` TEXT NOT NULL, `idempotencyKey` TEXT NOT NULL, `providerJobId` TEXT, `title` TEXT NOT NULL, `prompt` TEXT NOT NULL, `mode` TEXT NOT NULL, `referenceImageUriString` TEXT, `motionGuidance` TEXT NOT NULL, `styleGuidance` TEXT NOT NULL, `persona` TEXT NOT NULL, `aspectRatio` TEXT NOT NULL, `durationSeconds` INTEGER NOT NULL, `resolution` TEXT NOT NULL, `providerId` TEXT NOT NULL, `modelId` TEXT NOT NULL, `status` TEXT NOT NULL, `awaitingBudgetApproval` INTEGER NOT NULL, `progressFraction` REAL, `progressAvailable` INTEGER NOT NULL, `stageLabelEn` TEXT NOT NULL, `stageLabelFa` TEXT NOT NULL, `executionMode` TEXT NOT NULL, `retryCount` INTEGER NOT NULL, `maxRetries` INTEGER NOT NULL, `estimatedCostUsd` REAL NOT NULL, `actualChargedCostUsd` REAL, `actualCostAvailableFromProvider` INTEGER NOT NULL, `pricingNoteEn` TEXT NOT NULL, `pricingNoteFa` TEXT NOT NULL, `approvalId` TEXT, `dataClassification` TEXT NOT NULL, `explicitSensitiveAuthorized` INTEGER NOT NULL, `outputUriString` TEXT, `filePath` TEXT, `fileSizeBytes` INTEGER, `durationMs` INTEGER, `width` INTEGER, `height` INTEGER, `hasAudioTrack` INTEGER, `videoMimeType` TEXT, `sha256Hex` TEXT, `verifiedAtEpochMs` INTEGER, `errorMessage` TEXT, `createdAtEpochMs` INTEGER NOT NULL, `updatedAtEpochMs` INTEGER NOT NULL, PRIMARY KEY(`jobId`))")
                        db.execSQL("CREATE TABLE IF NOT EXISTS `strategic_policy_memory` (`policyKey` TEXT NOT NULL, `category` TEXT NOT NULL, `version` INTEGER NOT NULL, `titleEn` TEXT NOT NULL, `titleFa` TEXT NOT NULL, `summaryEn` TEXT NOT NULL, `summaryFa` TEXT NOT NULL, `invariantRule` TEXT NOT NULL, `lockedImmutable` INTEGER NOT NULL, `updatedAtEpochMs` INTEGER NOT NULL, PRIMARY KEY(`policyKey`))")
                        db.execSQL("CREATE TABLE IF NOT EXISTS `provider_network_entries` (`entryId` TEXT NOT NULL, `capability` TEXT NOT NULL, `providerId` TEXT NOT NULL, `displayName` TEXT NOT NULL, `tier` TEXT NOT NULL, `ownershipKind` TEXT NOT NULL, `priorityRank` INTEGER NOT NULL, `rpmLimit` INTEGER NOT NULL, `rpdLimit` INTEGER NOT NULL, `remainingDailyQuota` INTEGER NOT NULL, `rateLimitedUntilEpochMs` INTEGER NOT NULL, `healthy` INTEGER NOT NULL, `isSimulated` INTEGER NOT NULL, `allowsCommercialUse` INTEGER NOT NULL, `trainsOnInput` INTEGER NOT NULL, `requiresOwnerApprovalForCost` INTEGER NOT NULL, `noMultiAccountBypass` INTEGER NOT NULL, `estimatedCostPerUnitUsd` REAL NOT NULL, `pricingUnitLabel` TEXT NOT NULL, `technicalAdvantagesEn` TEXT NOT NULL, `technicalAdvantagesFa` TEXT NOT NULL, `limitationsNoteEn` TEXT NOT NULL, `limitationsNoteFa` TEXT NOT NULL, `licenseAndTermsSummary` TEXT NOT NULL, `updatedAtEpochMs` INTEGER NOT NULL, PRIMARY KEY(`entryId`))")
                        db.execSQL("CREATE TABLE IF NOT EXISTS `external_dependency_roadmaps` (`dependencyId` TEXT NOT NULL, `capability` TEXT NOT NULL, `currentProviderName` TEXT NOT NULL, `currentProviderTier` TEXT NOT NULL, `freeQuotaSummary` TEXT NOT NULL, `limitationsSummary` TEXT NOT NULL, `actualOperatingCostUsd` REAL NOT NULL, `costPerUnitNote` TEXT NOT NULL, `technicalDependencyDescription` TEXT NOT NULL, `internalReplacementOption` TEXT NOT NULL, `candidateInternalEngineId` TEXT NOT NULL, `requiredHardware` TEXT NOT NULL, `requiredSoftware` TEXT NOT NULL, `requiredExpertise` TEXT NOT NULL, `independenceStatus` TEXT NOT NULL, `targetQualityScore` REAL NOT NULL, `currentQualityScore` REAL NOT NULL, `targetReliabilityPct` REAL NOT NULL, `currentReliabilityPct` REAL NOT NULL, `targetLatencyMs` INTEGER NOT NULL, `currentLatencyMs` INTEGER NOT NULL, `targetCostPerUnitUsd` REAL NOT NULL, `currentCostPerUnitUsd` REAL NOT NULL, `milestoneSummary` TEXT NOT NULL, `ownerApprovedReplacement` INTEGER NOT NULL, `updatedAtEpochMs` INTEGER NOT NULL, PRIMARY KEY(`dependencyId`))")
                        db.execSQL("CREATE TABLE IF NOT EXISTS `engineering_candidates` (`candidateId` TEXT NOT NULL, `titleEn` TEXT NOT NULL, `titleFa` TEXT NOT NULL, `summaryEn` TEXT NOT NULL, `summaryFa` TEXT NOT NULL, `targetModule` TEXT NOT NULL, `isolatedBranchName` TEXT NOT NULL, `isolatedWorkspacePath` TEXT NOT NULL, `baselineVersionTag` TEXT NOT NULL, `rollbackSnapshotId` TEXT NOT NULL, `status` TEXT NOT NULL, `testsExecutedCount` INTEGER NOT NULL, `testsPassedCount` INTEGER NOT NULL, `testsVerified` INTEGER NOT NULL, `ownerApprovedActivation` INTEGER NOT NULL, `activationBlockedReason` TEXT, `createdAtEpochMs` INTEGER NOT NULL, `updatedAtEpochMs` INTEGER NOT NULL, PRIMARY KEY(`candidateId`))")
                        db.execSQL("CREATE TABLE IF NOT EXISTS `intervention_findings` (`findingId` TEXT NOT NULL, `fingerprintKey` TEXT NOT NULL, `category` TEXT NOT NULL, `severity` TEXT NOT NULL, `titleEn` TEXT NOT NULL, `titleFa` TEXT NOT NULL, `detailEn` TEXT NOT NULL, `detailFa` TEXT NOT NULL, `occurrenceCount` INTEGER NOT NULL, `escalatedToOwner` INTEGER NOT NULL, `notificationEmitted` INTEGER NOT NULL, `status` TEXT NOT NULL, `resolutionNote` TEXT, `firstSeenEpochMs` INTEGER NOT NULL, `lastSeenEpochMs` INTEGER NOT NULL, `lastNotifiedEpochMs` INTEGER, PRIMARY KEY(`findingId`))")
                        db.execSQL("INSERT INTO `strategic_policy_memory` VALUES ('pol-keep', 'SECURITY', 1, 'Keep', 'نگهدار', 'Summary', 'خلاصه', 'Rule', 1, 7000)")
                    }

                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                })
                .build()
        )
        helper.writableDatabase.close()

        val roomDb = Room.databaseBuilder(context, AfrinaDatabase::class.java, dbName)
            .addMigrations(AfrinaDatabase.MIGRATION_7_8)
            .allowMainThreadQueries()
            .build()

        try {
            val policies = roomDb.strategicPolicyMemoryDao().observeAll().first()
            assertEquals(1, policies.size)
            assertEquals("pol-keep", policies.first().policyKey)
            assertTrue(roomDb.uapsClientGrantDao().observeAll().first().isEmpty())
            assertTrue(roomDb.uapsAuditDao().observeRecent().first().isEmpty())
            assertTrue(roomDb.socialAccountDao().observeAll().first().isEmpty())
            assertTrue(roomDb.socialContentItemDao().observeAll().first().isEmpty())
            assertTrue(roomDb.factoryMediaAssetDao().observeAll().first().isEmpty())
            assertTrue(roomDb.contentFactoryJobDao().observeAll().first().isEmpty())
        } finally {
            roomDb.close()
            context.deleteDatabase(dbName)
        }
    }

    @Test
    fun `concurrent execution attempts on single paid approval execute at most once`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, AfrinaDatabase::class.java).build()
        try {
            val router = createWiredRouter(db)
            val repo = AiRouterRepositoryImpl(db, router, PersonaDispatcher(router))

            val proposalOutcome = repo.executePersonaTask(videoPaidRequest())
            val proposalId = (proposalOutcome as AiRouteOutcome.PaidApprovalRequired).proposal.id
            repo.approvePaidInference(proposalId)

            val outcomes = coroutineScope {
                listOf(
                    async(Dispatchers.IO) { repo.executeApprovedPaidTask(proposalId) },
                    async(Dispatchers.IO) { repo.executeApprovedPaidTask(proposalId) },
                ).awaitAll()
            }

            assertEquals(1, outcomes.count { it is AiRouteOutcome.Success })
            assertEquals(1, outcomes.count { it is AiRouteOutcome.PausedQuotaOrProviderUnavailable })

            val finalEntity = db.paidInferenceApprovalDao().getById(proposalId)!!
            assertEquals(ApprovalStatus.APPROVED.name, finalEntity.status)
            assertTrue(finalEntity.isExecuted)
            assertEquals(1, db.aiUsageLedgerDao().observeAll().first().size)
        } finally {
            db.close()
        }
    }

    @Test
    fun `consumed paid approval cannot be reused via executeApprovedPaidTask or executePersonaTask`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, AfrinaDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val router = createWiredRouter(db)
            val repo = AiRouterRepositoryImpl(db, router, PersonaDispatcher(router))
            val baseRequest = videoPaidRequest()

            val proposalId = (repo.executePersonaTask(baseRequest) as AiRouteOutcome.PaidApprovalRequired).proposal.id
            repo.approvePaidInference(proposalId)

            assertTrue(repo.executeApprovedPaidTask(proposalId) is AiRouteOutcome.Success)
            assertEquals(1, db.aiUsageLedgerDao().observeAll().first().size)

            // Reuse via executeApprovedPaidTask must be rejected
            val replayViaButton = repo.executeApprovedPaidTask(proposalId)
            assertTrue(replayViaButton is AiRouteOutcome.PausedQuotaOrProviderUnavailable)

            // Reuse via executePersonaTask with matching parameters must also be rejected
            val replayViaPersonaTask = repo.executePersonaTask(baseRequest.copy(explicitPaidApprovalId = proposalId))
            assertTrue(replayViaPersonaTask is AiRouteOutcome.PausedQuotaOrProviderUnavailable)
            assertEquals(1, db.aiUsageLedgerDao().observeAll().first().size)
        } finally {
            db.close()
        }
    }

    @Test
    fun `tampered task parameters through executePersonaTask are blocked without consuming approval`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, AfrinaDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val router = createWiredRouter(db)
            val repo = AiRouterRepositoryImpl(db, router, PersonaDispatcher(router))
            val original = videoPaidRequest()

            val proposalId = (repo.executePersonaTask(original) as AiRouteOutcome.PaidApprovalRequired).proposal.id
            repo.approvePaidInference(proposalId)

            val tamperedVariants = listOf(
                original.copy(persona = AfrinaPersona.BUILDER_ENGINEER, explicitPaidApprovalId = proposalId),
                original.copy(complexity = TaskComplexity.STANDARD, explicitPaidApprovalId = proposalId),
                original.copy(requiresCoding = true, explicitPaidApprovalId = proposalId),
                original.copy(
                    requiredModalities = setOf(AiModality.TEXT, AiModality.IMAGE, AiModality.VIDEO),
                    explicitPaidApprovalId = proposalId,
                ),
                original.copy(dataClassification = DataClassification.PUBLIC_OR_SYNTHETIC, explicitPaidApprovalId = proposalId),
                original.copy(explicitSensitiveDataAuthorized = true, explicitPaidApprovalId = proposalId),
            )

            for (tampered in tamperedVariants) {
                val blocked = repo.executePersonaTask(tampered)
                assertTrue(blocked is AiRouteOutcome.PausedQuotaOrProviderUnavailable)
            }

            // Approval remains unconsumed and still works once with exact original parameters
            val entityBeforeValidRun = db.paidInferenceApprovalDao().getById(proposalId)!!
            assertEquals(ApprovalStatus.APPROVED.name, entityBeforeValidRun.status)
            assertFalse(entityBeforeValidRun.isExecuted)
            assertTrue(db.aiUsageLedgerDao().observeAll().first().isEmpty())

            val validExecution = repo.executePersonaTask(original.copy(explicitPaidApprovalId = proposalId))
            assertTrue(validExecution is AiRouteOutcome.Success)
            assertTrue(db.paidInferenceApprovalDao().getById(proposalId)!!.isExecuted)
            assertEquals(1, db.aiUsageLedgerDao().observeAll().first().size)
        } finally {
            db.close()
        }
    }

    @Test
    fun `missing blank pending rejected approvals and invalid state transitions are blocked`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, AfrinaDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val router = createWiredRouter(db)
            val repo = AiRouterRepositoryImpl(db, router, PersonaDispatcher(router))

            assertTrue(repo.executeApprovedPaidTask("") is AiRouteOutcome.PausedQuotaOrProviderUnavailable)
            assertTrue(repo.executeApprovedPaidTask("missing-proposal-id") is AiRouteOutcome.PausedQuotaOrProviderUnavailable)

            // Pending proposal cannot execute before owner approval
            val pendingId = (repo.executePersonaTask(videoPaidRequest()) as AiRouteOutcome.PaidApprovalRequired).proposal.id
            assertTrue(repo.executeApprovedPaidTask(pendingId) is AiRouteOutcome.PausedQuotaOrProviderUnavailable)

            // Rejected proposal cannot be later approved or executed
            repo.rejectPaidInference(pendingId)
            repo.approvePaidInference(pendingId)
            assertEquals(ApprovalStatus.REJECTED.name, db.paidInferenceApprovalDao().getById(pendingId)!!.status)
            assertTrue(repo.executeApprovedPaidTask(pendingId) is AiRouteOutcome.PausedQuotaOrProviderUnavailable)

            // Approved proposal cannot be downgraded back to REJECTED via rejectPaidInference
            val secondId = (repo.executePersonaTask(videoPaidRequest()) as AiRouteOutcome.PaidApprovalRequired).proposal.id
            repo.approvePaidInference(secondId)
            repo.rejectPaidInference(secondId)
            assertEquals(ApprovalStatus.APPROVED.name, db.paidInferenceApprovalDao().getById(secondId)!!.status)
            assertTrue(db.aiUsageLedgerDao().observeAll().first().isEmpty())
        } finally {
            db.close()
        }
    }

    @Test
    fun `paid execution failure transitions EXECUTING to FAILED without marking executed or retrying`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, AfrinaDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val router = createWiredRouter(db)
            val repo = AiRouterRepositoryImpl(db, router, PersonaDispatcher(router))

            val proposalId = (repo.executePersonaTask(videoPaidRequest()) as AiRouteOutcome.PaidApprovalRequired).proposal.id
            repo.approvePaidInference(proposalId)

            // Simulate paid adapter failure during execution
            router.setSimulatedHealthy("server-proxy-paid-frontier", false)
            val failedOutcome = repo.executeApprovedPaidTask(proposalId)
            assertTrue(failedOutcome is AiRouteOutcome.PausedQuotaOrProviderUnavailable)

            val failedEntity = db.paidInferenceApprovalDao().getById(proposalId)!!
            assertEquals(ApprovalStatus.FAILED.name, failedEntity.status)
            assertFalse(failedEntity.isExecuted)
            assertTrue(db.aiUsageLedgerDao().observeAll().first().isEmpty())
            assertTrue(db.auditLogDao().observeRecent().first().any { it.action == "PAID_EXECUTION_FAILED" && it.target == proposalId })

            // Restoring provider health does NOT allow silent replay of FAILED approval
            router.setSimulatedHealthy("server-proxy-paid-frontier", true)
            assertTrue(repo.executeApprovedPaidTask(proposalId) is AiRouteOutcome.PausedQuotaOrProviderUnavailable)
        } finally {
            db.close()
        }
    }

    private fun createWiredRouter(db: AfrinaDatabase): CentralAiProviderRouter =
        CentralAiProviderRouter(
            adapters = listOf(
                FreeTierPrimaryProxyAdapter(),
                FreeTierFallbackProxyAdapter(),
                SelfHostedOpenWeightAdapter(),
                PaidFrontierCloudAdapter(),
            ),
            approvalGrantResolver = { proposalId ->
                db.paidInferenceApprovalDao().getById(proposalId)
                    ?.takeIf { it.status == ApprovalStatus.EXECUTING.name && !it.isExecuted }
                    ?.toPaidApprovalGrant()
            },
        )

    private fun videoPaidRequest() = TaskRoutingRequest(
        persona = AfrinaPersona.ARCHITECT_STRATEGIST,
        taskTitle = "Video inspection",
        prompt = "Inspect clip",
        complexity = TaskComplexity.COMPLEX_REASONING,
        requiresCoding = false,
        requiredModalities = setOf(AiModality.TEXT, AiModality.VIDEO),
        dataClassification = DataClassification.PROJECT_CODE,
        explicitSensitiveDataAuthorized = false,
    )
}
