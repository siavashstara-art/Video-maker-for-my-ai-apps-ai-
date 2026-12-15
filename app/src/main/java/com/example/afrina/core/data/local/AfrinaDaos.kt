package com.example.afrina.core.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface ProjectDao {
    @Query("SELECT * FROM projects ORDER BY updatedAtEpochMs DESC")
    fun observeAll(): Flow<List<ProjectEntity>>

    @Query("SELECT COUNT(*) FROM projects")
    suspend fun count(): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(items: List<ProjectEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(item: ProjectEntity)
}

@Dao
interface DevTaskDao {
    @Query("SELECT * FROM dev_tasks ORDER BY updatedAtEpochMs DESC")
    fun observeAll(): Flow<List<DevTaskEntity>>

    @Query("UPDATE dev_tasks SET status = :status, updatedAtEpochMs = :updatedAt WHERE id = :taskId")
    suspend fun updateStatus(taskId: String, status: String, updatedAt: Long)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(items: List<DevTaskEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(item: DevTaskEntity)
}

@Dao
interface ApprovalDao {
    @Query("SELECT * FROM approval_requests ORDER BY createdAtEpochMs DESC")
    fun observeAll(): Flow<List<ApprovalRequestEntity>>

    @Query("UPDATE approval_requests SET status = :status WHERE id = :approvalId")
    suspend fun updateStatus(approvalId: String, status: String)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(items: List<ApprovalRequestEntity>)
}

@Dao
interface AgentActivityDao {
    @Query("SELECT * FROM agent_activities ORDER BY createdAtEpochMs DESC")
    fun observeAll(): Flow<List<AgentActivityEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(items: List<AgentActivityEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(item: AgentActivityEntity)
}

@Dao
interface NotificationDao {
    @Query("SELECT * FROM notifications ORDER BY createdAtEpochMs DESC")
    fun observeAll(): Flow<List<NotificationEntity>>

    @Query("UPDATE notifications SET isRead = 1")
    suspend fun markAllRead()

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(items: List<NotificationEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(item: NotificationEntity)
}

@Dao
interface AuditLogDao {
    @Query("SELECT * FROM audit_logs ORDER BY timestampEpochMs DESC LIMIT 50")
    fun observeRecent(): Flow<List<AuditLogEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(entry: AuditLogEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(entries: List<AuditLogEntity>)
}

@Dao
interface AiUsageLedgerDao {
    @Query("SELECT * FROM ai_usage_ledger ORDER BY timestampEpochMs DESC")
    fun observeAll(): Flow<List<AiUsageLedgerEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(entry: AiUsageLedgerEntity)
}

@Dao
interface PaidInferenceApprovalDao {
    @Query("SELECT * FROM paid_inference_approvals ORDER BY createdAtEpochMs DESC")
    fun observeAll(): Flow<List<PaidInferenceApprovalEntity>>

    @Query("SELECT * FROM paid_inference_approvals WHERE id = :proposalId LIMIT 1")
    suspend fun getById(proposalId: String): PaidInferenceApprovalEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(item: PaidInferenceApprovalEntity)

    @Query(
        "UPDATE paid_inference_approvals SET status = :newStatus, updatedAtEpochMs = :updatedAt " +
            "WHERE id = :proposalId AND status = :expectedStatus"
    )
    suspend fun transitionStatus(
        proposalId: String,
        expectedStatus: String,
        newStatus: String,
        updatedAt: Long,
    ): Int

    @Query(
        "UPDATE paid_inference_approvals SET status = :executingStatus, updatedAtEpochMs = :updatedAt " +
            "WHERE id = :proposalId AND status = :expectedStatus AND isExecuted = 0"
    )
    suspend fun claimForExecution(
        proposalId: String,
        expectedStatus: String,
        executingStatus: String,
        updatedAt: Long,
    ): Int

    @Query(
        "UPDATE paid_inference_approvals SET status = :finalStatus, isExecuted = 1, updatedAtEpochMs = :updatedAt " +
            "WHERE id = :proposalId AND status = :executingStatus AND isExecuted = 0"
    )
    suspend fun markExecutedFromExecuting(
        proposalId: String,
        executingStatus: String,
        finalStatus: String,
        updatedAt: Long,
    ): Int
}


@Dao
interface PersonaIdentityDao {
    @Query("SELECT * FROM persona_identities WHERE tenantKey = :tenantKey")
    suspend fun getForTenant(tenantKey: String): List<PersonaIdentityConfigEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(entity: PersonaIdentityConfigEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(entities: List<PersonaIdentityConfigEntity>)

    @Query("SELECT * FROM persona_identity_revisions WHERE tenantKey = :tenantKey AND persona = :persona ORDER BY version DESC")
    suspend fun getRevisions(tenantKey: String, persona: String): List<PersonaIdentityRevisionEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertRevision(revision: PersonaIdentityRevisionEntity)
}

@Dao
interface IdentityMediaAssetDao {
    @Query("SELECT * FROM identity_media_assets WHERE ownerTenantKey = :tenantKey")
    suspend fun getForTenant(tenantKey: String): List<IdentityMediaAssetEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(asset: IdentityMediaAssetEntity)

    @Query("DELETE FROM identity_media_assets WHERE id = :assetId AND ownerTenantKey = :tenantKey")
    suspend fun deleteById(assetId: String, tenantKey: String): Int

    @Query("UPDATE identity_media_assets SET explicitLikenessOrVoiceAuthorized = 0 WHERE id = :assetId AND ownerTenantKey = :tenantKey")
    suspend fun revokeAuthorization(assetId: String, tenantKey: String): Int
}

@Dao
interface DigitalTwinProfileDao {
    @Query("SELECT * FROM digital_twin_profiles WHERE tenantKey = :tenantKey LIMIT 1")
    suspend fun getForTenant(tenantKey: String): DigitalTwinProfileEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(profile: DigitalTwinProfileEntity)
}

@Dao
interface CustomerOnboardingDao {
    @Query("SELECT * FROM customer_onboardings WHERE customerId = :customerId LIMIT 1")
    suspend fun getById(customerId: String): CustomerOnboardingEntity?

    @Query("SELECT * FROM customer_onboardings")
    suspend fun getAll(): List<CustomerOnboardingEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(profile: CustomerOnboardingEntity)
}

@Dao
interface SharedMemoryDao {
    @Query("SELECT * FROM shared_memories WHERE tenantKey = :tenantKey ORDER BY updatedAtEpochMs DESC")
    suspend fun getForTenant(tenantKey: String): List<SharedMemoryEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(memory: SharedMemoryEntity)

    @Query("DELETE FROM shared_memories WHERE id = :id")
    suspend fun deleteById(id: String): Int
}

@Dao
interface VideoCompositionJobDao {
    @Query("SELECT * FROM video_composition_jobs ORDER BY createdAtEpochMs DESC")
    fun observeAll(): Flow<List<VideoCompositionJobEntity>>

    @Query("SELECT * FROM video_composition_jobs WHERE jobId = :jobId LIMIT 1")
    suspend fun getById(jobId: String): VideoCompositionJobEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(job: VideoCompositionJobEntity)

    @Query(
        "UPDATE video_composition_jobs SET status = :status, progress = :progress, " +
            "stageLabelEn = :stageEn, stageLabelFa = :stageFa, updatedAtEpochMs = :updatedAt " +
            "WHERE jobId = :jobId"
    )
    suspend fun updateProgress(
        jobId: String,
        status: String,
        progress: Float,
        stageEn: String,
        stageFa: String,
        updatedAt: Long,
    )

    @Query("DELETE FROM video_composition_jobs WHERE jobId = :jobId")
    suspend fun deleteById(jobId: String): Int
}

@Dao
interface ImageGenerationJobDao {
    @Query("SELECT * FROM image_generation_jobs ORDER BY createdAtEpochMs DESC")
    fun observeAll(): Flow<List<ImageGenerationJobEntity>>

    @Query("SELECT * FROM image_generation_jobs WHERE jobId = :jobId LIMIT 1")
    suspend fun getById(jobId: String): ImageGenerationJobEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(job: ImageGenerationJobEntity)

    @Query(
        "UPDATE image_generation_jobs SET status = :status, progress = :progress, " +
            "stageLabelEn = :stageEn, stageLabelFa = :stageFa, updatedAtEpochMs = :updatedAt " +
            "WHERE jobId = :jobId"
    )
    suspend fun updateProgress(
        jobId: String,
        status: String,
        progress: Float,
        stageEn: String,
        stageFa: String,
        updatedAt: Long,
    )

    @Query("DELETE FROM image_generation_jobs WHERE jobId = :jobId")
    suspend fun deleteById(jobId: String): Int
}

@Dao
interface CloudVideoGenerationJobDao {
    @Query("SELECT * FROM cloud_video_generation_jobs ORDER BY createdAtEpochMs DESC")
    fun observeAll(): Flow<List<CloudVideoGenerationJobEntity>>

    @Query("SELECT * FROM cloud_video_generation_jobs WHERE jobId = :jobId LIMIT 1")
    suspend fun getById(jobId: String): CloudVideoGenerationJobEntity?

    @Query(
        "SELECT * FROM cloud_video_generation_jobs " +
            "WHERE idempotencyKey = :idempotencyKey " +
            "AND status NOT IN ('FAILED', 'CANCELLED') " +
            "ORDER BY createdAtEpochMs DESC LIMIT 1"
    )
    suspend fun findReusableByIdempotencyKey(idempotencyKey: String): CloudVideoGenerationJobEntity?

    @Query(
        "SELECT * FROM cloud_video_generation_jobs " +
            "WHERE status IN ('CREATED', 'PENDING_APPROVAL', 'APPROVED', 'SUBMITTED', 'QUEUED', 'RUNNING') " +
            "ORDER BY createdAtEpochMs ASC"
    )
    suspend fun getNonTerminalJobs(): List<CloudVideoGenerationJobEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(job: CloudVideoGenerationJobEntity)

    @Query(
        "UPDATE cloud_video_generation_jobs SET status = :status, progressFraction = :progressFraction, " +
            "progressAvailable = :progressAvailable, stageLabelEn = :stageEn, stageLabelFa = :stageFa, " +
            "updatedAtEpochMs = :updatedAt WHERE jobId = :jobId"
    )
    suspend fun updatePollProgress(
        jobId: String,
        status: String,
        progressFraction: Float?,
        progressAvailable: Boolean,
        stageEn: String,
        stageFa: String,
        updatedAt: Long,
    )

    @Query("DELETE FROM cloud_video_generation_jobs WHERE jobId = :jobId")
    suspend fun deleteById(jobId: String): Int
}

@Dao
interface StrategicPolicyMemoryDao {
    @Query("SELECT * FROM strategic_policy_memory ORDER BY policyKey ASC")
    fun observeAll(): Flow<List<StrategicPolicyMemoryEntity>>

    @Query("SELECT COUNT(*) FROM strategic_policy_memory")
    suspend fun count(): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(items: List<StrategicPolicyMemoryEntity>)
}

@Dao
interface ProviderNetworkDao {
    @Query("SELECT * FROM provider_network_entries ORDER BY capability ASC, priorityRank ASC")
    fun observeAll(): Flow<List<ProviderNetworkEntryEntity>>

    @Query("SELECT * FROM provider_network_entries WHERE capability = :capability ORDER BY priorityRank ASC")
    suspend fun getForCapability(capability: String): List<ProviderNetworkEntryEntity>

    @Query("SELECT * FROM provider_network_entries WHERE entryId = :entryId LIMIT 1")
    suspend fun getById(entryId: String): ProviderNetworkEntryEntity?

    @Query("SELECT COUNT(*) FROM provider_network_entries")
    suspend fun count(): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entry: ProviderNetworkEntryEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(entries: List<ProviderNetworkEntryEntity>)
}

@Dao
interface ExternalDependencyRoadmapDao {
    @Query("SELECT * FROM external_dependency_roadmaps ORDER BY capability ASC")
    fun observeAll(): Flow<List<ExternalDependencyRoadmapEntity>>

    @Query("SELECT * FROM external_dependency_roadmaps WHERE dependencyId = :dependencyId LIMIT 1")
    suspend fun getById(dependencyId: String): ExternalDependencyRoadmapEntity?

    @Query("SELECT COUNT(*) FROM external_dependency_roadmaps")
    suspend fun count(): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(item: ExternalDependencyRoadmapEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(items: List<ExternalDependencyRoadmapEntity>)
}

@Dao
interface EngineeringCandidateDao {
    @Query("SELECT * FROM engineering_candidates ORDER BY updatedAtEpochMs DESC")
    fun observeAll(): Flow<List<EngineeringCandidateEntity>>

    @Query("SELECT * FROM engineering_candidates WHERE candidateId = :candidateId LIMIT 1")
    suspend fun getById(candidateId: String): EngineeringCandidateEntity?

    @Query("SELECT COUNT(*) FROM engineering_candidates")
    suspend fun count(): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(item: EngineeringCandidateEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(items: List<EngineeringCandidateEntity>)
}

@Dao
interface InterventionFindingDao {
    @Query("SELECT * FROM intervention_findings ORDER BY lastSeenEpochMs DESC")
    fun observeAll(): Flow<List<InterventionFindingEntity>>

    @Query("SELECT * FROM intervention_findings WHERE fingerprintKey = :fingerprintKey AND status != 'RESOLVED' AND status != 'DISMISSED' LIMIT 1")
    suspend fun findActiveByFingerprint(fingerprintKey: String): InterventionFindingEntity?

    @Query("SELECT * FROM intervention_findings WHERE findingId = :findingId LIMIT 1")
    suspend fun getById(findingId: String): InterventionFindingEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(item: InterventionFindingEntity)
}

@Dao
interface UapsClientGrantDao {
    @Query("SELECT * FROM uaps_client_grants ORDER BY createdAtEpochMs DESC")
    fun observeAll(): Flow<List<UapsClientGrantEntity>>

    @Query("SELECT * FROM uaps_client_grants ORDER BY createdAtEpochMs DESC")
    suspend fun getAll(): List<UapsClientGrantEntity>

    @Query("SELECT * FROM uaps_client_grants WHERE clientId = :clientId ORDER BY createdAtEpochMs DESC")
    suspend fun getForClient(clientId: String): List<UapsClientGrantEntity>

    @Query("SELECT * FROM uaps_client_grants WHERE grantId = :grantId LIMIT 1")
    suspend fun getById(grantId: String): UapsClientGrantEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(grant: UapsClientGrantEntity)
}

@Dao
interface UapsAuditDao {
    @Query("SELECT * FROM uaps_audit_entries ORDER BY timestampEpochMs DESC LIMIT 250")
    fun observeRecent(): Flow<List<UapsAuditEntity>>

    @Query("SELECT * FROM uaps_audit_entries ORDER BY timestampEpochMs DESC LIMIT 250")
    suspend fun getRecentOrdered(): List<UapsAuditEntity>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(entry: UapsAuditEntity)
}

@Dao
interface SocialAccountDao {
    @Query("SELECT * FROM social_accounts ORDER BY createdAtEpochMs DESC")
    fun observeAll(): Flow<List<SocialAccountEntity>>

    @Query("SELECT * FROM social_accounts ORDER BY createdAtEpochMs DESC")
    suspend fun getAll(): List<SocialAccountEntity>

    @Query("SELECT * FROM social_accounts WHERE ownerTenantId = :tenantId ORDER BY createdAtEpochMs DESC")
    suspend fun getForTenant(tenantId: String): List<SocialAccountEntity>

    @Query("SELECT * FROM social_accounts WHERE accountId = :accountId LIMIT 1")
    suspend fun getById(accountId: String): SocialAccountEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(account: SocialAccountEntity)
}

@Dao
interface SocialContentItemDao {
    @Query("SELECT * FROM social_content_items ORDER BY createdAtEpochMs DESC")
    fun observeAll(): Flow<List<SocialContentItemEntity>>

    @Query("SELECT * FROM social_content_items ORDER BY createdAtEpochMs DESC")
    suspend fun getAll(): List<SocialContentItemEntity>

    @Query("SELECT * FROM social_content_items WHERE ownerTenantId = :tenantId ORDER BY createdAtEpochMs DESC")
    suspend fun getForTenant(tenantId: String): List<SocialContentItemEntity>

    @Query("SELECT * FROM social_content_items WHERE itemId = :itemId LIMIT 1")
    suspend fun getById(itemId: String): SocialContentItemEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(item: SocialContentItemEntity)
}

@Dao
interface FactoryMediaAssetDao {
    @Query("SELECT * FROM factory_media_assets ORDER BY createdAtEpochMs DESC")
    fun observeAll(): Flow<List<FactoryMediaAssetEntity>>

    @Query("SELECT * FROM factory_media_assets ORDER BY createdAtEpochMs DESC")
    suspend fun getAll(): List<FactoryMediaAssetEntity>

    @Query("SELECT * FROM factory_media_assets WHERE assetId = :assetId LIMIT 1")
    suspend fun getById(assetId: String): FactoryMediaAssetEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(asset: FactoryMediaAssetEntity)
}

@Dao
interface ContentFactoryJobDao {
    @Query("SELECT * FROM factory_jobs ORDER BY createdAtEpochMs DESC")
    fun observeAll(): Flow<List<ContentFactoryJobEntity>>

    @Query("SELECT * FROM factory_jobs ORDER BY createdAtEpochMs DESC")
    suspend fun getAll(): List<ContentFactoryJobEntity>

    @Query("SELECT * FROM factory_jobs WHERE jobId = :jobId LIMIT 1")
    suspend fun getById(jobId: String): ContentFactoryJobEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(job: ContentFactoryJobEntity)
}

