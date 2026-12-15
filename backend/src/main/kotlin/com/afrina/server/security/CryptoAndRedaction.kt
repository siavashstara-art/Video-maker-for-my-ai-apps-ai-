package com.afrina.server.security

import com.afrina.server.models.DataClassification
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Mac
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

object PasswordHasher {
    private val secureRandom = SecureRandom()
    private const val ITERATIONS = 120_000
    private const val KEY_BITS = 256

    fun generateSaltHex(): String {
        val bytes = ByteArray(16)
        secureRandom.nextBytes(bytes)
        return bytes.joinToString("") { "%02x".format(it) }
    }

    fun hashPassword(password: String, saltHex: String): String {
        val spec = PBEKeySpec(password.toCharArray(), hexToBytes(saltHex), ITERATIONS, KEY_BITS)
        val encoded = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        return encoded.joinToString("") { "%02x".format(it) }
    }

    fun verifyPassword(candidate: String, saltHex: String, expectedHashHex: String): Boolean {
        val actual = hashPassword(candidate, saltHex)
        return MessageDigest.isEqual(
            actual.toByteArray(StandardCharsets.UTF_8),
            expectedHashHex.toByteArray(StandardCharsets.UTF_8),
        )
    }

    private fun hexToBytes(hex: String): ByteArray {
        val clean = hex.trim()
        require(clean.length % 2 == 0) { "Invalid hex salt" }
        return ByteArray(clean.length / 2) { i ->
            clean.substring(i * 2, i * 2 + 2).toInt(16).toByte()
        }
    }
}

object TokenCrypto {
    private val secureRandom = SecureRandom()
    private val urlEncoder = Base64.getUrlEncoder().withoutPadding()
    private val urlDecoder = Base64.getUrlDecoder()

    fun generateOpaqueToken(prefix: String): String {
        val bytes = ByteArray(32)
        secureRandom.nextBytes(bytes)
        return prefix + urlEncoder.encodeToString(bytes)
    }

    fun sha256Hex(raw: String): String = sha256Hex(raw.toByteArray(StandardCharsets.UTF_8))

    fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    fun signJwtLikePayload(payloadJson: String, signingSecret: ByteArray): String {
        val headerB64 = urlEncoder.encodeToString("""{"alg":"HS256","typ":"JWT"}""".toByteArray(StandardCharsets.UTF_8))
        val bodyB64 = urlEncoder.encodeToString(payloadJson.toByteArray(StandardCharsets.UTF_8))
        val signingInput = "$headerB64.$bodyB64"
        val sigB64 = hmacSha256Url(signingInput.toByteArray(StandardCharsets.UTF_8), signingSecret)
        return "$signingInput.$sigB64"
    }

    fun verifyAndExtractPayload(token: String, signingSecret: ByteArray): String? {
        val parts = token.split('.')
        if (parts.size != 3) return null
        val signingInput = "${parts[0]}.${parts[1]}"
        val expectedSig = hmacSha256Url(signingInput.toByteArray(StandardCharsets.UTF_8), signingSecret)
        val ok = MessageDigest.isEqual(
            expectedSig.toByteArray(StandardCharsets.UTF_8),
            parts[2].toByteArray(StandardCharsets.UTF_8),
        )
        if (!ok) return null
        return runCatching {
            String(urlDecoder.decode(parts[1]), StandardCharsets.UTF_8)
        }.getOrNull()
    }

    private fun hmacSha256Url(input: ByteArray, secret: ByteArray): String {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(secret, "HmacSHA256"))
        return urlEncoder.encodeToString(mac.doFinal(input))
    }
}

object SecretRedactor {
    private val sensitiveKeysRegex = Regex(
        """(?i)("?(?:password|secret|accessToken|refreshToken|appSecret|clientSecret|apiKey|api_key|private_key|prompt|referenceImageBase64|authorization)"?\s*[:=]\s*)("[^"]*"|[^\s,}]+)"""
    )
    private val bearerRegex = Regex("""(?i)(Bearer\s+)[A-Za-z0-9._\-+/=]+""")

    fun redactText(raw: String): String {
        var sanitized = bearerRegex.replace(raw, "$1[REDACTED]")
        sanitized = sensitiveKeysRegex.replace(sanitized, "$1\"[REDACTED]\"")
        return sanitized
    }

    fun sanitizePromptSummary(classification: DataClassification, length: Int): String =
        "[REDACTED_PROMPT classification=${classification.name} chars=$length]"
}
