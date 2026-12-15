# AFRINA AI CORE — Strategic Architecture: Free-First, Provider-First & Complete Independence

This document preserves AFRINA AI CORE's permanent strategic, operational, and governance invariants across application restarts, engineering sessions, and future upgrades. It is mirrored structurally in Room (`AfrinaDatabase` v7: `strategic_policy_memory`, `provider_network_entries`, `external_dependency_roadmaps`, `engineering_candidates`, `intervention_findings`) and enforced in Kotlin code under `com.example.afrina.core.strategy` and `com.example.afrina.core.ai`.

---

## 1. Provider-First Mission
- AFRINA is engineered to operate as an **independent AI service provider**.
- AFRINA-owned engines and self-hosted infrastructure (`AndroidMediaCodecVideoComposer`, Room/Keystore core, future self-hosted open-weight/GPU inference nodes) are AFRINA's **primary production identity**.
- External cloud providers (Firebase AI Logic, Vertex AI Veo, Free-Tier Cloud LLM proxies) are **temporary or supplementary capacity** managed behind provider-neutral contracts, never AFRINA's permanent identity.

## 2. Free-First Multi-Provider Network
- Every core capability (`TEXT_REASONING`, `CODING_DEVELOPMENT`, `IMAGE_GENERATION`, `VIDEO_LOCAL_COMPOSITION`, `VIDEO_CLOUD_GENERATIVE`, `VOICE_STT`, `VOICE_TTS_SYNTHESIS`) maintains **4–5 legitimate free or self-hosted alternatives** whenever available.
- When an eligible free provider exhausts its legitimate quota or hits an RPM/RPD limit, `CentralAiProviderRouter` and `AfrinaStrategicEngine` automatically fail over to the next eligible free/self-hosted alternative.
- **Hard Invariants:**
  - Never automatically switch to paid APIs (`$0.00` default `OwnerSpendingPolicy`).
  - Never automatically activate paid subscriptions, paid trials that could create charges, or financial commitments.
  - Strictly respect vendor Terms of Service, rate limits, cooldowns, and quotas; multi-account bypass / fake accounts are prohibited (`noMultiAccountBypass = true`).

## 3. Unified AFRINA Service Layer
- Customer-facing callers communicate exclusively with AFRINA's provider-neutral contract (`AfrinaUnifiedServiceGateway` / `AfrinaServiceRequest` -> `AfrinaServiceResponse`).
- External providers can be swapped, promoted, or retired without changing customer application interfaces.
- Internal provider IDs, exact costs, quota telemetry, fallback reasons, and routing logs remain recorded inside AFRINA's internal management tables (`ai_usage_ledger`, `provider_network_entries`, `audit_logs`).
- Customer-facing responses include honest, non-misleading disclosures (`CapabilityTruthLevel`: `IMPLEMENTED_VERIFIED`, `PARTIALLY_WORKING`, `SIMULATED`, `TESTED_IN_SUITE`), licensing summary, and data-handling notice.

## 4. Permanent Independence Roadmap
For every external dependency, AFRINA tracks in `external_dependency_roadmaps`:
1. Current provider and capability.
2. Free quota and vendor limitations.
3. Actual vs. estimated operating cost.
4. Technical dependency coupling.
5. Internal replacement options & candidate engine ID.
6. Required hardware, software, and engineering expertise.
7. Measurable promotion thresholds (`qualityScore`, `reliabilityPct`, `latencyMs`, `costPerUnitUsd`) and explicit owner approval before replacing or retiring an external dependency.

## 5. Engineering Agent Authority
- Engineering agents may independently discover, research, create isolated branch/workspace patches, repair defects, and run isolated tests (`EngineeringCandidateEntity` lifecycle: `DISCOVERED -> ISOLATED_PATCHED -> TESTS_VERIFIED -> AWAITING_OWNER_APPROVAL -> ACTIVATED | ROLLED_BACK`).
- Rollback snapshots (`rollbackSnapshotId`) and existing working versions are preserved before any candidate progression.
- **Zero autonomous activation:** Primary project mutations and agent version activation strictly fail-closed without explicit `ownerApprovedActivation`, passing tests, and a recorded rollback snapshot.

## 6. Smart Intervention Policy
- Observations are aggregated by canonical `fingerprintKey` in `intervention_findings` with occurrence counts and cooldown windows.
- Low-severity single-occurrence noise is logged quietly without triggering duplicate notifications or permission spam.
- Escalation to owner intervention occurs only for `MATERIAL`, `REPEATED` (threshold reached), `URGENT`, or `OPERATIONAL_CRITICAL` findings.
- Explicit owner commands are supported at any time:
  - `FULL_INSPECTION`
  - `REPAIR_STUCK_JOBS`
  - `OPERATIONAL_RECOVERY`

## 7. Operational Priority & Truthfulness
- Existing AFRINA engines (`AndroidMediaCodecVideoComposer`, `FirebaseAiImageGenerationProvider`, `VertexAiVeoCloudVideoProvider`, Room persistence, crash recovery) are prioritized for real output verification.
- Every capability explicitly classifies whether it is `IMPLEMENTED_VERIFIED`, `PARTIALLY_WORKING`, `SIMULATED`, and/or `TESTED_IN_SUITE`. No unexecuted test may ever be reported as passing.

## 8. Owner Financial Authority
- Only the owner authorizes paid services, financial commitments, paid trials, or paid API consumption.
- When all eligible free/self-hosted providers are exhausted, AFRINA pauses at `$0.00` spend and returns a structured comparison (`PaidOptionComparison`) listing all available paid options, estimated unit/call prices, technical advantages, and billing warnings, waiting for explicit owner decision (`APPROVE` + separate `EXECUTE`).
