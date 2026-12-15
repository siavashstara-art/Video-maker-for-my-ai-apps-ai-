package com.example.afrina.core.assistant

import com.example.afrina.core.data.local.SharedMemoryDao
import com.example.afrina.core.data.local.SharedMemoryEntity
import com.example.afrina.core.model.AfrinaPersona
import com.example.afrina.core.model.DataClassification
import com.example.afrina.core.persona.MemoryLayer
import com.example.afrina.core.persona.MemoryProvenance
import com.example.afrina.core.persona.MemoryReviewStatus
import com.example.afrina.core.persona.MemorySourceKind
import com.example.afrina.core.persona.SharedMemoryEntry
import com.example.afrina.core.persona.SharedMemoryManager
import com.example.afrina.core.persona.TenantScope

/**
 * Bridges [SharedMemoryManager] with Room [SharedMemoryDao] so AFRINA's
 * shared long-term memory is persistent, searchable, versioned, and auditable across restarts.
 */
class PersistentSharedMemoryBridge(
    private val memoryManager: SharedMemoryManager,
    private val sharedMemoryDao: SharedMemoryDao,
    private val tenantKey: String = TenantScope.MasterOwner.key,
) {
    suspend fun hydrateFromDatabase() {
        val persisted = sharedMemoryDao.getForTenant(tenantKey)
        persisted.reversed().forEach { entity ->
            memoryManager.restoreEntry(entity.toDomain())
        }
    }

    suspend fun recordAndPersist(
        layer: MemoryLayer,
        contentSummary: String,
        sourcePersona: AfrinaPersona,
        sourceKind: MemorySourceKind = MemorySourceKind.OWNER_DIRECT,
        sourceReferenceId: String = "assistant",
        dataClassification: DataClassification = DataClassification.PROJECT_CODE,
        projectId: String? = null,
        preferenceKey: String? = null,
        ownerDirect: Boolean = true,
    ): Pair<SharedMemoryEntry, List<SharedMemoryEntry>> {
        val contradictions = if (!preferenceKey.isNullOrBlank()) {
            memoryManager.findPotentialContradictions(preferenceKey, contentSummary)
        } else {
            emptyList()
        }
        val entry = memoryManager.recordMemory(
            layer = layer,
            contentSummary = contentSummary,
            sourcePersona = sourcePersona,
            sourceKind = sourceKind,
            sourceReferenceId = sourceReferenceId,
            dataClassification = dataClassification,
            initialConfidence = if (ownerDirect) 0.92 else 0.68,
            projectId = projectId,
            preferenceKey = preferenceKey,
            ownerDirect = ownerDirect,
        )
        sharedMemoryDao.insert(entry.toEntity(tenantKey))
        return entry to contradictions
    }

    fun search(query: String, includeSensitive: Boolean = false): List<SharedMemoryEntry> =
        memoryManager.searchMemories(query = query, includeSensitiveOwnerData = includeSensitive)

    private fun SharedMemoryEntry.toEntity(tenantKey: String) = SharedMemoryEntity(
        id = id,
        tenantKey = tenantKey,
        layer = layer.name,
        contentSummary = contentSummary,
        dataClassification = dataClassification.name,
        sourcePersona = provenance.sourcePersona.name,
        sourceKind = provenance.sourceKind.name,
        sourceReferenceId = provenance.sourceReferenceId,
        lastReviewedByOwner = provenance.lastReviewedByOwner,
        recordedAtEpochMs = provenance.recordedAtEpochMs,
        confidence = confidence,
        reviewStatus = reviewStatus.name,
        ownerCorrectionNote = ownerCorrectionNote,
        projectId = projectId,
        preferenceKey = preferenceKey,
        verifiedExperienceCount = verifiedExperienceCount,
        updatedAtEpochMs = updatedAtEpochMs,
    )

    private fun SharedMemoryEntity.toDomain() = SharedMemoryEntry(
        id = id,
        layer = runCatching { MemoryLayer.valueOf(layer) }.getOrDefault(MemoryLayer.SHORT_TERM_WORKING),
        contentSummary = contentSummary,
        dataClassification = runCatching { DataClassification.valueOf(dataClassification) }.getOrDefault(DataClassification.PROJECT_CODE),
        provenance = MemoryProvenance(
            sourcePersona = runCatching { AfrinaPersona.valueOf(sourcePersona) }.getOrDefault(AfrinaPersona.COMPANION_EMPATHY),
            sourceKind = runCatching { MemorySourceKind.valueOf(sourceKind) }.getOrDefault(MemorySourceKind.INTERACTION),
            sourceReferenceId = sourceReferenceId,
            lastReviewedByOwner = lastReviewedByOwner,
            recordedAtEpochMs = recordedAtEpochMs,
        ),
        confidence = confidence,
        reviewStatus = runCatching { MemoryReviewStatus.valueOf(reviewStatus) }.getOrDefault(MemoryReviewStatus.UNREVIEWED),
        ownerCorrectionNote = ownerCorrectionNote,
        projectId = projectId,
        preferenceKey = preferenceKey,
        verifiedExperienceCount = verifiedExperienceCount,
        updatedAtEpochMs = updatedAtEpochMs,
    )
}
