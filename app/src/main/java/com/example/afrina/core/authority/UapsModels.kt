package com.example.afrina.core.authority

import com.example.afrina.core.gateway.ExecutionPermissionLevel
import com.example.afrina.core.gateway.FounderSessionToken

/**
 * Universal role hierarchy across all AFRINA modules, agents, studios, and APIs.
 */
enum class UapsAuthorityRole {
    FOUNDER,
    CLIENT,
    SERVICE,
}

/**
 * Supported external social platforms in AFRINA Social Hub.
 * Strictly limited to Instagram, YouTube, and Telegram.
 */
enum class SocialPlatform(
    val displayNameEn: String,
    val displayNameFa: String,
) {
    INSTAGRAM("Instagram", "اینستاگرام"),
    YOUTUBE("YouTube", "یوتیوب"),
    TELEGRAM("Telegram", "تلگرام"),
}

/**
 * Cryptographically grounded actor context passed into UAPS authorization gates.
 *
 * Security invariant:
 * - [FounderActor] carries a signed [FounderSessionToken] that MUST pass
 *   [com.example.afrina.core.gateway.FounderExecutionGateway.verifySessionToken].
 * - [ClientActor] is strictly bound to [clientId] and can never access other tenants
 *   or grant founder privileges.
 * - [ServiceWorkerActor] delegates strictly inside an authorized [actingTenantId] without
 *   privilege escalation (never allowed for FOUNDER-only governance).
 */
sealed interface UapsActorContext {
    val actorId: String
    val role: UapsAuthorityRole

    data class FounderActor(
        val sessionToken: FounderSessionToken?,
        val label: String = sessionToken?.subjectId ?: "founder-unverified",
    ) : UapsActorContext {
        override val actorId: String get() = label
        override val role: UapsAuthorityRole get() = UapsAuthorityRole.FOUNDER
    }

    data class ClientActor(
        val clientId: String,
        val authenticated: Boolean = true,
        val tokenExpiresAtEpochMs: Long? = null,
    ) : UapsActorContext {
        override val actorId: String get() = clientId
        override val role: UapsAuthorityRole get() = UapsAuthorityRole.CLIENT
    }

    data class ServiceWorkerActor(
        val serviceId: String,
        val actingTenantId: String,
        val delegateGrantId: String? = null,
        val founderSessionToken: FounderSessionToken? = null,
    ) : UapsActorContext {
        override val actorId: String get() = serviceId
        override val role: UapsAuthorityRole get() = UapsAuthorityRole.SERVICE
    }
}

data class UapsAuthorizationRequest(
    val targetTenantId: String,
    val platform: String,
    val connectedAccountId: String? = null,
    val projectId: String? = null,
    val resource: String,
    val operation: String,
    val requiredScope: String,
    val permissionLevel: ExecutionPermissionLevel = ExecutionPermissionLevel.LEVEL_1_READ_ANALYZE,
    val approvalId: String? = null,
    val founderOnlyAction: Boolean = false,
    val correlationId: String? = null,
    val summaryEn: String = "",
    val summaryFa: String = "",
)

sealed interface UapsPermissionDecision {
    val auditId: String
    val grantedScope: String?

    data class Allowed(
        val actorId: String,
        val actorRole: UapsAuthorityRole,
        val targetTenantId: String,
        override val grantedScope: String,
        val grantId: String? = null,
        override val auditId: String,
        val reasonEn: String,
        val reasonFa: String,
    ) : UapsPermissionDecision

    data class AwaitingFounderApproval(
        val approvalId: String,
        override val auditId: String,
        override val grantedScope: String? = null,
        val reasonEn: String,
        val reasonFa: String,
    ) : UapsPermissionDecision

    data class Denied(
        val actorId: String,
        val actorRole: UapsAuthorityRole,
        override val auditId: String,
        override val grantedScope: String? = null,
        val reasonEn: String,
        val reasonFa: String,
        val requiresAuthentication: Boolean = false,
    ) : UapsPermissionDecision
}

data class ClientDelegatedGrant(
    val grantId: String,
    val clientId: String,
    val connectedAccountId: String?,
    val platform: SocialPlatform?,
    val projectId: String?,
    val resource: String,
    val operation: String,
    val scope: String,
    val expiresAtEpochMs: Long?,
    val revoked: Boolean,
    val grantedByFounderId: String,
    val createdAtEpochMs: Long,
    val revokedAtEpochMs: Long? = null,
)

data class UniversalAuditRecord(
    val auditId: String,
    val actorId: String,
    val actorRole: UapsAuthorityRole,
    val targetSubject: String,
    val platform: String,
    val resource: String,
    val operation: String,
    val authorizationDecision: String,
    val grantedScope: String?,
    val executionResult: String,
    val projectId: String?,
    val correlationId: String,
    val timestampEpochMs: Long,
    val previousHashHex: String,
    val entryHashHex: String,
)

object UapsScopes {
    const val SOCIAL_INSTAGRAM_MANAGE = "social:instagram:manage_account"
    const val SOCIAL_INSTAGRAM_PREPARE = "social:instagram:prepare_content"
    const val SOCIAL_INSTAGRAM_APPROVE = "social:instagram:approve"
    const val SOCIAL_INSTAGRAM_PUBLISH = "social:instagram:publish"
    const val SOCIAL_INSTAGRAM_PUBLISH_AUTO = "social:instagram:publish_auto"
    const val SOCIAL_INSTAGRAM_ANALYTICS = "social:instagram:analytics"

    const val SOCIAL_YOUTUBE_MANAGE = "social:youtube:manage_account"
    const val SOCIAL_YOUTUBE_PREPARE = "social:youtube:prepare_content"
    const val SOCIAL_YOUTUBE_APPROVE = "social:youtube:approve"
    const val SOCIAL_YOUTUBE_PUBLISH = "social:youtube:publish"
    const val SOCIAL_YOUTUBE_PUBLISH_AUTO = "social:youtube:publish_auto"
    const val SOCIAL_YOUTUBE_ANALYTICS = "social:youtube:analytics"

    const val SOCIAL_TELEGRAM_MANAGE = "social:telegram:manage_account"
    const val SOCIAL_TELEGRAM_PREPARE = "social:telegram:prepare_content"
    const val SOCIAL_TELEGRAM_APPROVE = "social:telegram:approve"
    const val SOCIAL_TELEGRAM_PUBLISH = "social:telegram:publish"
    const val SOCIAL_TELEGRAM_PUBLISH_AUTO = "social:telegram:publish_auto"
    const val SOCIAL_TELEGRAM_ANALYTICS = "social:telegram:analytics"

    const val AI_ROUTER_EXECUTE = "ai:router:execute"
    const val MEMORY_READ = "memory:shared:read"
    const val MEMORY_WRITE = "memory:shared:write"
    const val STUDIO_GENERATE = "studio:media:generate"
    const val FACTORY_CREATE = "factory:content:create"
}

/**
 * Redacts tokens, OAuth bearer strings, Telegram bot tokens, GitHub PATs, and keys
 * before writing any audit or diagnostic text to Room or UI state.
 */
object UapsSecretRedactor {
    private val patterns = listOf(
        Regex("(?i)Bearer\\s+[A-Za-z0-9._\\-+/=]+") to "Bearer [REDACTED]",
        Regex("gh[pou]_[A-Za-z0-9_]+") to "[REDACTED_GITHUB_TOKEN]",
        Regex("github_pat_[A-Za-z0-9_]+") to "[REDACTED_GITHUB_PAT]",
        Regex("AIza[0-9A-Za-z\\-_]{16,}") to "[REDACTED_GOOGLE_KEY]",
        Regex("IGQ[0-9A-Za-z\\-_]{16,}") to "[REDACTED_IG_TOKEN]",
        Regex("EAA[0-9A-Za-z]{16,}") to "[REDACTED_META_TOKEN]",
        Regex("ya29\\.[0-9A-Za-z\\-_]{16,}") to "[REDACTED_OAUTH_TOKEN]",
        Regex("\\b\\d{6,12}:[A-Za-z0-9_-]{20,}\\b") to "[REDACTED_BOT_TOKEN]",
        Regex("(?i)(token|secret|password|passcode|api[_-]?key)\\s*[:=]\\s*[^\\s,;]+") to "$1=[REDACTED]",
    )

    fun redact(raw: String): String {
        var result = raw
        patterns.forEach { (regex, replacement) ->
            result = result.replace(regex, replacement)
        }
        return result
    }
}
