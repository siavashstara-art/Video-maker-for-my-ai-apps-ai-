package com.example.afrina.core.integrations

import com.example.afrina.core.network.SecureHttpClientFactory
import com.squareup.moshi.JsonClass
import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

@JsonClass(generateAdapter = true)
data class BackendHealthResponse(
    val service: String = "",
    val status: String = "",
    val founderBootstrapped: Boolean = false,
)

@JsonClass(generateAdapter = true)
data class BackendLoginRequest(
    val email: String,
    val password: String,
)

@JsonClass(generateAdapter = true)
data class BackendAuthResponse(
    val accessToken: String = "",
    val refreshToken: String = "",
    val tokenType: String = "Bearer",
    val expiresInSeconds: Long = 0L,
    val role: String = "",
    val subjectId: String = "",
)

/**
 * Real HTTP client connecting the Android app to the `:backend` Ktor Control-Plane Server
 * when the Founder configures a live VPS/Cloud backend URL. Fails closed if URL is blank or unreachable.
 */
class ControlPlaneBackendClient(
    private val okHttpClient: OkHttpClient = SecureHttpClientFactory.createClient(enableBodyLogs = false),
) {
    private val moshi = Moshi.Builder().addLast(KotlinJsonAdapterFactory()).build()
    private val healthAdapter = moshi.adapter(BackendHealthResponse::class.java)
    private val loginReqAdapter = moshi.adapter(BackendLoginRequest::class.java)
    private val authRespAdapter = moshi.adapter(BackendAuthResponse::class.java)

    suspend fun checkHealth(baseUrl: String): Result<BackendHealthResponse> = withContext(Dispatchers.IO) {
        val normalized = normalizeUrl(baseUrl)
            ?: return@withContext Result.failure(IllegalArgumentException("آدرس سرور بک‌اند وارد نشده یا نامعتبر است."))
        runCatching {
            val req = Request.Builder().url("$normalized/v1/system/health").get().build()
            okHttpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    throw IllegalStateException("خطای سلامت بک‌اند: HTTP ${resp.code}")
                }
                val body = resp.body?.string().orEmpty()
                healthAdapter.fromJson(body) ?: throw IllegalStateException("پاسخ سلامت بک‌اند نامعتبر است.")
            }
        }
    }

    suspend fun loginFounder(
        baseUrl: String,
        email: String,
        password: String,
    ): Result<BackendAuthResponse> = withContext(Dispatchers.IO) {
        val normalized = normalizeUrl(baseUrl)
            ?: return@withContext Result.failure(IllegalArgumentException("آدرس سرور بک‌اند نامعتبر است."))
        runCatching {
            val payload = loginReqAdapter.toJson(BackendLoginRequest(email.trim(), password))
            val req = Request.Builder()
                .url("$normalized/v1/auth/login")
                .post(payload.toRequestBody("application/json".toMediaType()))
                .build()
            okHttpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    throw IllegalStateException("احراز هویت بک‌اند رد شد (HTTP ${resp.code}).")
                }
                val body = resp.body?.string().orEmpty()
                authRespAdapter.fromJson(body) ?: throw IllegalStateException("پاسخ ورود بک‌اند نامعتبر است.")
            }
        }
    }

    private fun normalizeUrl(raw: String): String? {
        val trimmed = raw.trim().trimEnd('/')
        if (trimmed.isBlank()) return null
        if (!trimmed.startsWith("https://") && !trimmed.startsWith("http://localhost") && !trimmed.startsWith("http://127.0.0.1") && !trimmed.startsWith("http://10.0.2.2")) {
            return null
        }
        return trimmed
    }
}
