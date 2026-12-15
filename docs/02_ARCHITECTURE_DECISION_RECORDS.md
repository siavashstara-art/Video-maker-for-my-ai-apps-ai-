# Architecture Decision Records (ADRs) — Phase 0

## ADR-001: Native Kotlin + Jetpack Compose (No WebView / Cross-Platform Wrapper)
- **Status**: Accepted
- **Decision**: Build exclusively with Kotlin, Jetpack Compose, Material 3, Coroutines, and StateFlow.
- **Rationale**: Native performance, first-class RTL (`LocalLayoutDirection`), direct Android Keystore access, and zero bridge overhead on smartphones.

## ADR-002: Package-by-Module Boundaries in `:app` for Phase 0
- **Status**: Accepted
- **Decision**: Organize `:app` with strict unidirectional package boundaries (`core.model`, `core.domain`, `core.data`, `core.network`, `core.ai`, `core.security`, `core.designsystem`, `feature.*`) rather than splitting 8+ Gradle subprojects in Phase 0.
- **Rationale**: Keeps Phase 0 builds fast and deterministic while enabling 1:1 extraction into `:core:*` and `:feature:*` Gradle modules in Phase 1 without changing ViewModels or repositories.

## ADR-003: Lightweight Constructor Injection via `AfrinaContainer`
- **Status**: Accepted
- **Decision**: Use manual constructor injection (`AfrinaContainer` + `ViewModelProvider.Factory`) in Phase 0.
- **Rationale**: Zero annotation-processor overhead, instant debuggability, and clean migration path to Hilt if multi-module complexity warrants it in Phase 2+.

## ADR-004: Provider-Independent Backend & AI Interfaces
- **Status**: Accepted
- **Decision**: Avoid Firebase lock-in or specific cloud-vendor SDKs in Phase 0; define `ControlPlaneApiContract` (Retrofit/Moshi) and `AiProviderGateway` backed by `LocalSimulated*` adapters.
- **Rationale**: Ensures the founder can deploy the backend onto any self-managed Linux VPS and swap LLM providers at any time.

## ADR-005: Human-in-the-Loop Approval Gate for Sensitive Operations
- **Status**: Accepted
- **Decision**: All destructive, privileged, or external-side-effect tool calls (`deploy.production`, `vps.exec_shell`, `git.push_protected`, `vault.rotate_keys`) require explicit founder confirmation recorded in `audit_logs`.
- **Rationale**: Prevents autonomous agent escalation or unintended infrastructure changes.

## ADR-006: Free-First Multi-Provider Network & Exclusive Owner Financial Authority
- **Status**: Accepted
- **Decision**: Maintain 4–5 legitimate free/self-hosted provider alternatives per key capability in `provider_network_entries`, fail over automatically across free quotas while honoring RPM/RPD limits and vendor terms (zero multi-account bypass), and never auto-activate paid APIs, trials, or subscriptions under the `$0.00` owner budget cap. When all free alternatives are exhausted, surface ranked `PaidOptionComparison` choices with prices and technical advantages and wait for explicit owner approval + execution.
- **Rationale**: Protects founder capital while preventing single-vendor outage or rate-limit lock-in.

## ADR-007: Provider-First Independence & Measurable Replacement Gates
- **Status**: Accepted
- **Decision**: Track every external dependency in `external_dependency_roadmaps` with free quotas, operating costs, required hardware/software/expertise, and measurable promotion targets (`quality`, `reliability`, `latency`, `unit cost`). Promote AFRINA-owned engines to `INTERNAL_PRIMARY` only when metrics pass and the owner approves.
- **Rationale**: Transitions AFRINA systematically from external API consumption to an independent AI service provider.

## ADR-008: Unified Provider-Neutral Service Gateway & Honest Disclosures
- **Status**: Accepted
- **Decision**: Customer-facing consumers invoke `AfrinaUnifiedServiceGateway` without provider coupling. Internal provider identities, routing records, and costs stay in Room management tables, while responses carry explicit `CapabilityTruthLevel`, licensing, and data-handling disclosures.

## ADR-009: Isolated Engineering Agent Authority with Mandatory Rollback & Owner Activation Gate
- **Status**: Accepted
- **Decision**: Track engineering candidates in `engineering_candidates`. Agents may discover, research, patch, and test inside isolated workspaces, but primary-branch activation requires verified passing tests, a preserved `rollbackSnapshotId`, and explicit owner approval.

## ADR-010: Smart Intervention & Deduplicated Operational Recovery
- **Status**: Accepted
- **Decision**: Aggregate observations in `intervention_findings` by `fingerprintKey` to suppress duplicate notifications and low-severity noise; escalate only material/repeated/urgent/critical issues and expose explicit owner commands (`FULL_INSPECTION`, `REPAIR_STUCK_JOBS`, `OPERATIONAL_RECOVERY`).

