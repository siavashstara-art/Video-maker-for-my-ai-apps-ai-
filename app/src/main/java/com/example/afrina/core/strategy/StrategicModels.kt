package com.example.afrina.core.strategy

import com.example.afrina.core.model.AfrinaCapabilityDomain
import com.example.afrina.core.model.ProviderOwnershipKind
import com.example.afrina.core.model.ProviderTier

enum class IndependenceStage {
    EXTERNAL_ONLY,
    DUAL_SHADOW_READY,
    INTERNAL_PILOT,
    INTERNAL_PRIMARY,
    RETIRED,
}

enum class EngineeringCandidateStatus {
    DISCOVERED,
    ISOLATED_PATCHED,
    TESTS_VERIFIED,
    AWAITING_OWNER_APPROVAL,
    ACTIVATED,
    ROLLED_BACK,
}

enum class InterventionSeverity {
    LOW_OBSERVATION,
    MATERIAL,
    REPEATED,
    URGENT,
    OPERATIONAL_CRITICAL,
}

enum class InterventionStatus {
    OBSERVING,
    PENDING_OWNER_ACTION,
    RESOLVED,
    DISMISSED,
}

enum class OwnerMaintenanceCommand {
    FULL_INSPECTION,
    REPAIR_STUCK_JOBS,
    OPERATIONAL_RECOVERY,
}

data class OperationalCommandReport(
    val command: OwnerMaintenanceCommand,
    val summaryEn: String,
    val summaryFa: String,
    val recoveredJobsCount: Int,
    val timestampEpochMs: Long,
)

enum class CapabilityTruthLevel {
    IMPLEMENTED_VERIFIED,
    PARTIALLY_WORKING,
    SIMULATED,
    TESTED_IN_SUITE,
}

data class CapabilityTruthReport(
    val capability: AfrinaCapabilityDomain,
    val truthLevel: CapabilityTruthLevel,
    val providerName: String,
    val retentionSummaryEn: String,
    val retentionSummaryFa: String,
    val actualCostPerUnitUsd: Double,
    val isIndependent: Boolean,
)

data class AfrinaServiceRequest(
    val capability: AfrinaCapabilityDomain,
    val taskTitle: String,
    val prompt: String,
    val allowExternalFallback: Boolean = false,
    val explicitSensitiveAuthorized: Boolean = false,
    val explicitPaidApprovalId: String? = null,
)

data class AfrinaServiceDisclosures(
    val providerId: String,
    val modelId: String,
    val ownershipKind: ProviderOwnershipKind,
    val retentionSummaryEn: String,
    val retentionSummaryFa: String,
    val estimatedCostUsd: Double,
    val isSimulated: Boolean,
)

data class AfrinaServiceResponse(
    val capability: AfrinaCapabilityDomain,
    val outputEn: String,
    val outputFa: String,
    val disclosures: AfrinaServiceDisclosures,
)
