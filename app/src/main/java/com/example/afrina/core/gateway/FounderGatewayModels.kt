package com.example.afrina.core.gateway

import com.example.afrina.core.model.AgentRole
import com.example.afrina.core.model.TaskPriority

enum class ExecutionPermissionLevel(
    val titleEn: String,
    val titleFa: String,
) {
    LEVEL_1_READ_ANALYZE(
        titleEn = "Level 1 • Read & Analyze",
        titleFa = "سطح ۱ • خواندن و تحلیل",
    ),
    LEVEL_2_CONTROLLED_ENGINEERING(
        titleEn = "Level 2 • Controlled Branch / PR / Build",
        titleFa = "سطح ۲ • مهندسی کنترل‌شده (شاخه/PR/ساخت)",
    ),
    LEVEL_3_FOUNDER_APPROVAL(
        titleEn = "Level 3 • Explicit Founder Approval",
        titleFa = "سطح ۳ • نیازمند تأیید صریح بنیان‌گذار",
    ),
}

enum class CapabilityVerificationStatus(
    val labelFa: String,
) {
    IMPLEMENTED_AND_VERIFIED("پیاده‌سازی و راستی‌آزمایی شده"),
    IMPLEMENTED_NOT_VERIFIED("پیاده‌سازی شده (در انتظار راستی‌آزمایی زنده)"),
    PARTIALLY_IMPLEMENTED("پیاده‌سازی ناقص"),
    BLOCKED_BY_PERMISSION("مسدود به‌علت نبود مجوز / توکن"),
    BLOCKED_BY_MISSING_SERVICE("مسدود به‌علت نبود سرویس یا کلید ابری"),
    NOT_IMPLEMENTED("پیاده‌سازی نشده"),
}

enum class GuidedMissionStatus(
    val labelEn: String,
    val labelFa: String,
) {
    READY_TO_START("Ready to Start", "آماده شروع"),
    RUNNING("Running", "در حال اجرا"),
    NEEDS_APPROVAL("Needs Approval", "نیازمند تأیید"),
    NEEDS_FOUNDER_ACTION("Needs Founder Action", "نیازمند اقدام بنیان‌گذار"),
    SUCCEEDED("Succeeded", "موفق"),
    FAILED("Failed", "ناموفق"),
    NEEDS_FURTHER_REVIEW("Needs Further Review", "نیازمند بررسی بیشتر"),
}

enum class ExternalServiceKind(
    val displayNameEn: String,
    val displayNameFa: String,
) {
    GITHUB_API("GitHub REST API", "سرویس GitHub API"),
    CONTROL_PLANE_BACKEND("AFRINA Control-Plane Backend", "بک‌اند مرکزی آفرینا"),
    GOOGLE_AI_STUDIO("Google AI Studio", "Google AI Studio"),
    GEMINI_API("Gemini API", "Gemini API"),
    GOOGLE_CLOUD("Google Cloud (Vertex AI)", "Google Cloud"),
    FIREBASE_CORE("Firebase Core & Auth", "Firebase پایه و احراز هویت"),
    FIREBASE_AI_LOGIC("Firebase AI Logic", "Firebase AI Logic"),
    FIREBASE_STUDIO("Firebase Studio", "Firebase Studio"),
    ANDROID_SPEECH_RECOGNIZER("Android Speech Recognizer (STT)", "تشخیص گفتار اندروید (STT)"),
    ANDROID_TTS("Android Text-to-Speech (TTS)", "تبدیل متن به گفتار اندروید (TTS)"),
}

data class ExternalServiceDiagnostic(
    val service: ExternalServiceKind,
    val status: CapabilityVerificationStatus,
    val evidenceEn: String,
    val evidenceFa: String,
    val founderActionRequiredEn: String? = null,
    val founderActionRequiredFa: String? = null,
)

enum class FounderAuthMode {
    UNAUTHENTICATED,
    LOCAL_KEYSTORE_ATTESTED,
    BACKEND_HMAC_SIGNED,
}

data class FounderSessionToken(
    val tokenId: String,
    val subjectId: String,
    val displayName: String,
    val roleLabel: String,
    val authMode: FounderAuthMode,
    val scopes: Set<String>,
    val issuedAtEpochMs: Long,
    val expiresAtEpochMs: Long,
    val signatureHex: String,
)

data class GatewayToolDescriptor(
    val toolId: String,
    val titleEn: String,
    val titleFa: String,
    val defaultLevel: ExecutionPermissionLevel,
    val requiredScope: String,
    val available: Boolean,
    val status: CapabilityVerificationStatus,
)

data class GatewayActionRequest(
    val actionName: String,
    val targetResource: String,
    val level: ExecutionPermissionLevel,
    val requiredScope: String,
    val approvalId: String? = null,
    val agentRole: AgentRole = AgentRole.ARCHITECT,
    val riskLevel: TaskPriority = TaskPriority.HIGH,
    val summaryEn: String = "",
    val summaryFa: String = "",
)

data class GatewayApprovalRecord(
    val approvalId: String,
    val actionName: String,
    val targetResource: String,
    val requiredScope: String,
    val summaryEn: String,
    val summaryFa: String,
    val riskLevel: TaskPriority,
    val status: GatewayApprovalStatus,
    val createdAtEpochMs: Long,
    val resolvedAtEpochMs: Long? = null,
)

enum class GatewayApprovalStatus {
    PENDING,
    APPROVED,
    REJECTED,
    CONSUMED,
}

sealed interface GatewayExecutionDecision {
    data class Allowed(
        val verifiedSubjectId: String,
        val authMode: FounderAuthMode,
        val level: ExecutionPermissionLevel,
        val reasonEn: String,
        val reasonFa: String,
        val consumedApprovalId: String? = null,
    ) : GatewayExecutionDecision

    data class AwaitingFounderApproval(
        val approval: GatewayApprovalRecord,
        val reasonEn: String,
        val reasonFa: String,
    ) : GatewayExecutionDecision

    data class Denied(
        val reasonEn: String,
        val reasonFa: String,
        val requiresFounderLogin: Boolean = false,
    ) : GatewayExecutionDecision
}

data class GatewayStateSnapshot(
    val activeSession: FounderSessionToken? = null,
    val isFounderVerified: Boolean = false,
    val founderPasscodeConfigured: Boolean = false,
    val revokedTokenCount: Int = 0,
    val pendingApprovals: List<GatewayApprovalRecord> = emptyList(),
    val registeredTools: List<GatewayToolDescriptor> = emptyList(),
    val serviceDiagnostics: List<ExternalServiceDiagnostic> = emptyList(),
    val lastAuthNoticeFa: String? = null,
)

object GatewayScopes {
    const val FOUNDER_ADMIN = "founder:admin"
    const val GITHUB_READ = "github:read"
    const val GITHUB_BRANCH_PR = "github:branch_pr"
    const val GITHUB_MERGE_RELEASE = "github:merge_release"
    const val ENGINEERING_ANALYZE = "engineering:analyze"
    const val ENGINEERING_PATCH_ISOLATED = "engineering:patch_isolated"
    const val ENGINEERING_SELF_IMPROVE = "engineering:self_improve"
    const val FIREBASE_DIAGNOSE = "firebase:diagnose"
    const val GATEWAY_APPROVE = "gateway:approve"
    const val VOICE_ASSISTANT = "voice:assistant"

    val ALL_FOUNDER_SCOPES: Set<String> = setOf(
        FOUNDER_ADMIN,
        GITHUB_READ,
        GITHUB_BRANCH_PR,
        GITHUB_MERGE_RELEASE,
        ENGINEERING_ANALYZE,
        ENGINEERING_PATCH_ISOLATED,
        ENGINEERING_SELF_IMPROVE,
        FIREBASE_DIAGNOSE,
        GATEWAY_APPROVE,
        VOICE_ASSISTANT,
    )
}
