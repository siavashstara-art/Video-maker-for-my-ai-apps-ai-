package com.afrina.server.config

import java.io.File
import java.security.SecureRandom
import java.util.Base64

data class ServerConfig(
    val host: String = System.getenv("AFRINA_HOST")?.takeIf { it.isNotBlank() } ?: "0.0.0.0",
    val port: Int = (System.getenv("AFRINA_PORT") ?: System.getenv("PORT"))?.toIntOrNull() ?: 8080,
    val jdbcUrl: String = System.getenv("AFRINA_DB_URL")?.takeIf { it.isNotBlank() } ?: "jdbc:sqlite:./data/afrina_server.db",
    val dbUser: String = System.getenv("AFRINA_DB_USER") ?: "",
    val dbPassword: String = System.getenv("AFRINA_DB_PASSWORD") ?: "",
    val tokenSigningSecret: ByteArray = loadSigningSecret(),
    val persistentSigningSecretConfigured: Boolean = !System.getenv("AFRINA_TOKEN_SIGNING_SECRET").isNullOrBlank(),
    val ownerBootstrapSecret: String? = System.getenv("AFRINA_OWNER_BOOTSTRAP_SECRET")?.takeIf { it.isNotBlank() },
    val corsAllowedOrigins: List<String> = (System.getenv("AFRINA_CORS_ORIGINS") ?: "")
        .split(",")
        .map { it.trim() }
        .filter { it.isNotEmpty() },
    val storageMode: String = System.getenv("AFRINA_STORAGE_MODE")?.trim()?.lowercase() ?: "local",
    val localStorageDir: File = File(System.getenv("AFRINA_STORAGE_LOCAL_DIR")?.takeIf { it.isNotBlank() } ?: "./data/storage"),
    val mediaExpirationSeconds: Long = System.getenv("AFRINA_MEDIA_TTL_SECONDS")?.toLongOrNull()?.coerceAtLeast(60L) ?: 86_400L,
    val maxRequestBodyBytes: Long = System.getenv("AFRINA_MAX_REQUEST_BYTES")?.toLongOrNull()?.coerceAtLeast(1024L) ?: 1_048_576L,
    val accessTokenTtlSeconds: Long = System.getenv("AFRINA_ACCESS_TOKEN_TTL_SEC")?.toLongOrNull()?.coerceIn(60L, 86_400L) ?: 900L,
    val refreshTokenTtlSeconds: Long = System.getenv("AFRINA_REFRESH_TOKEN_TTL_SEC")?.toLongOrNull()?.coerceIn(300L, 2_592_000L) ?: 604_800L,
    val ipRateLimitPerMinute: Int = System.getenv("AFRINA_RL_IP_PER_MIN")?.toIntOrNull()?.coerceAtLeast(1) ?: 120,
    val userRateLimitPerMinute: Int = System.getenv("AFRINA_RL_USER_PER_MIN")?.toIntOrNull()?.coerceAtLeast(1) ?: 60,
    val appRateLimitPerMinute: Int = System.getenv("AFRINA_RL_APP_PER_MIN")?.toIntOrNull()?.coerceAtLeast(1) ?: 240,
    val endpointRateLimitPerMinute: Int = System.getenv("AFRINA_RL_ENDPOINT_PER_MIN")?.toIntOrNull()?.coerceAtLeast(1) ?: 30,
    val maxConcurrentJobsPerUser: Int = System.getenv("AFRINA_MAX_CONCURRENT_JOBS_PER_USER")?.toIntOrNull()?.coerceAtLeast(1) ?: 4,
    val geminiApiKey: String? = System.getenv("AFRINA_GEMINI_API_KEY")?.takeIf { it.isNotBlank() },
    val videoProviderUrl: String? = System.getenv("AFRINA_VIDEO_PROVIDER_URL")?.takeIf { it.isNotBlank() },
    val videoProviderKey: String? = System.getenv("AFRINA_VIDEO_PROVIDER_KEY")?.takeIf { it.isNotBlank() },
    val s3Endpoint: String? = System.getenv("AFRINA_S3_ENDPOINT")?.takeIf { it.isNotBlank() },
    val s3Bucket: String? = System.getenv("AFRINA_S3_BUCKET")?.takeIf { it.isNotBlank() },
) {
    companion object {
        private fun loadSigningSecret(): ByteArray {
            val env = System.getenv("AFRINA_TOKEN_SIGNING_SECRET")?.takeIf { it.isNotBlank() }
            if (env != null) {
                require(env.toByteArray().size >= 32) {
                    "AFRINA_TOKEN_SIGNING_SECRET must be at least 32 bytes."
                }
                return env.toByteArray(Charsets.UTF_8)
            }
            // Safe ephemeral runtime key when unset; never hardcodes a static signing key.
            return ByteArray(32).also { SecureRandom().nextBytes(it) }
        }

        fun generateRandomSigningKeyBase64(): String {
            val bytes = ByteArray(32).also { SecureRandom().nextBytes(it) }
            return Base64.getEncoder().encodeToString(bytes)
        }
    }
}
