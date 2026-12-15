# Database Design & Phased Development Roadmap

## 1. Database Design
### Local Mobile Database (Room — Implemented through v7)
- `projects`, `dev_tasks`, `approval_requests`, `agent_activities`, `notifications`, `audit_logs` (v1 baseline).
- `ai_usage_ledger`, `paid_inference_approvals` (v2 spend & routing governance).
- `persona_identities`, `persona_identity_revisions`, `identity_media_assets`, `digital_twin_profiles`, `customer_onboardings`, `shared_memories` (v3 persona & twin governance).
- `video_composition_jobs` (v4 local MediaCodec/MediaMuxer MP4 engine).
- `image_generation_jobs` (v5 Firebase AI Logic image engine).
- `cloud_video_generation_jobs` (v6 Vertex AI Veo async cloud video engine).
- `strategic_policy_memory`, `provider_network_entries`, `external_dependency_roadmaps`, `engineering_candidates`, `intervention_findings` (v7 permanent strategic memory, 4–5 provider pool, independence roadmap, engineering rollback governance, and smart intervention engine).

### Cloud PostgreSQL Schema (Planned Phase 1)
Mirrors the local Room entities with `workspace_id`, `actor_user_id`, `created_at`, `updated_at`, plus `git_connections`, `ci_runs`, `deployments`, and `ai_usage_ledger` (token & cost tracking per provider).

## 2. Phased Roadmap
- **Phase 0 (Delivered)**: Architecture, ADRs, Room + DataStore + Keystore vault, bilingual Persian RTL/English LTR Jetpack Compose shell, 5-tab adaptive navigation, local/simulated adapters clearly labeled.
- **Phase 1 (Core Backend & Auth)**: Deploy `afrina-api` + PostgreSQL on self-managed Linux VPS, device/token auth (Ed25519 / OIDC), real-time project & task sync.
- **Phase 2 (GitHub & AI Provider Adapters)**: GitHub App/OAuth repo inspector, real `AiProviderGateway` adapters (OpenAI/Anthropic/Gemini/vLLM) with token/cost metering.
- **Phase 3 (Sandboxed Runner & CI Quality)**: Rootless Docker/gVisor job runner, live streaming logs via WebSocket/SSE, automated test & SAST gates.
- **Phase 4 (CD & Mobile IDE Extensions)**: Container/PWA/API deployment with one-tap rollback, mobile diff viewer, and controlled terminal session viewer.
- **Phase 5 (Multi-User & Hardening)**: Team RBAC, hardware passkeys, external audit export, and high-availability worker nodes.
