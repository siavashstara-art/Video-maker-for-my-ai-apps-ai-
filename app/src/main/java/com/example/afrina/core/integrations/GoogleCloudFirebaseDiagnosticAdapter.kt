package com.example.afrina.core.integrations

import android.content.Context
import android.speech.SpeechRecognizer
import com.example.BuildConfig
import com.example.afrina.core.cloudvideo.VertexAiEndpointConfig
import com.example.afrina.core.domain.VaultTransportSecretProvider
import com.example.afrina.core.gateway.CapabilityVerificationStatus
import com.example.afrina.core.gateway.ExternalServiceDiagnostic
import com.example.afrina.core.gateway.ExternalServiceKind
import com.example.afrina.core.gateway.FounderExecutionGateway
import com.example.afrina.core.voice.VoiceConversationSnapshot
import com.google.firebase.FirebaseApp

/**
 * Real diagnostic service checking the actual runtime status of every external Google,
 * Firebase, GitHub, Backend, and Android Voice service — NEVER fabricates "connected".
 */
class GoogleCloudFirebaseDiagnosticAdapter(
    private val context: Context,
    private val vaultSecretProvider: VaultTransportSecretProvider,
    private val vertexConfigProvider: () -> VertexAiEndpointConfig = { VertexAiEndpointConfig() },
    private val backendBaseUrlProvider: () -> String = { "" },
) {
    fun runFullDiagnostics(
        voiceSnapshot: VoiceConversationSnapshot? = null,
        ttsInitialized: Boolean = false,
    ): List<ExternalServiceDiagnostic> {
        val results = mutableListOf<ExternalServiceDiagnostic>()

        // 1. GitHub REST API
        val hasGithubToken = !vaultSecretProvider
            .readCredentialForAuthorizedTransport(FounderExecutionGateway.GITHUB_TOKEN_ALIAS)
            .isNullOrBlank()
        results += ExternalServiceDiagnostic(
            service = ExternalServiceKind.GITHUB_API,
            status = if (hasGithubToken) {
                CapabilityVerificationStatus.IMPLEMENTED_NOT_VERIFIED
            } else {
                CapabilityVerificationStatus.BLOCKED_BY_PERMISSION
            },
            evidenceEn = if (hasGithubToken) {
                "GitHub token present in AndroidKeystoreVault; Retrofit adapter ready for live REST calls."
            } else {
                "GitHub REST adapter implemented, but no GitHub OAuth/PAT token is stored in Keystore Vault."
            },
            evidenceFa = if (hasGithubToken) {
                "توکن گیت‌هاب در گاوصندوق رمزنگاری‌شده ذخیره شده و آداپتور REST آماده بررسی زنده مخازن است."
            } else {
                "آداپتور واقعی گیت‌هاب پیاده‌سازی شده، اما هنوز توکن دسترسی گیت‌هاب وارد نشده است."
            },
            founderActionRequiredEn = if (hasGithubToken) null else "Add a least-privilege GitHub token in Settings -> Encrypted Vault.",
            founderActionRequiredFa = if (hasGithubToken) null else "در بخش تنظیمات، توکن دسترسی گیت‌هاب با حداقل مجوز را ذخیره کنید.",
        )

        // 2. Control-Plane Backend (:backend Ktor module)
        val backendUrl = backendBaseUrlProvider().trim()
        val hasBackendToken = !vaultSecretProvider
            .readCredentialForAuthorizedTransport(FounderExecutionGateway.BACKEND_TOKEN_ALIAS)
            .isNullOrBlank()
        results += ExternalServiceDiagnostic(
            service = ExternalServiceKind.CONTROL_PLANE_BACKEND,
            status = when {
                backendUrl.isNotBlank() && hasBackendToken -> CapabilityVerificationStatus.IMPLEMENTED_NOT_VERIFIED
                backendUrl.isNotBlank() -> CapabilityVerificationStatus.BLOCKED_BY_PERMISSION
                else -> CapabilityVerificationStatus.BLOCKED_BY_MISSING_SERVICE
            },
            evidenceEn = "Ktor backend module implemented & tested locally; live URL=${backendUrl.ifBlank { "not configured" }}.",
            evidenceFa = if (backendUrl.isBlank()) {
                "کد سرور مرکزی Ktor آماده و تست‌شده است، اما هنوز روی VPS یا آدرس آنلاین مستقر و متصل نشده است."
            } else {
                "آدرس بک‌اند روی $backendUrl تنظیم شده است."
            },
            founderActionRequiredEn = if (backendUrl.isBlank()) "Deploy :backend to your Linux VPS and set the live URL." else null,
            founderActionRequiredFa = if (backendUrl.isBlank()) "در صورت نیاز به اجرای ابری ۲۴ساعته، ماژول :backend را روی سرور لینوکس مستقر کنید." else null,
        )

        // 3. Google AI Studio & Gemini API (BuildConfig.GEMINI_API_KEY check)
        val geminiKey = runCatching { BuildConfig.GEMINI_API_KEY }.getOrDefault("").trim()
        val geminiKeyConfigured = geminiKey.isNotBlank() && geminiKey != "your_api_key_here"
        results += ExternalServiceDiagnostic(
            service = ExternalServiceKind.GOOGLE_AI_STUDIO,
            status = if (geminiKeyConfigured) {
                CapabilityVerificationStatus.IMPLEMENTED_NOT_VERIFIED
            } else {
                CapabilityVerificationStatus.BLOCKED_BY_MISSING_SERVICE
            },
            evidenceEn = if (geminiKeyConfigured) {
                "AI Studio GEMINI_API_KEY configured via BuildConfig."
            } else {
                "AI Studio API key is placeholder/empty in .env / Secrets."
            },
            evidenceFa = if (geminiKeyConfigured) {
                "کلید Google AI Studio از طریق BuildConfig تنظیم شده است."
            } else {
                "کلید Google AI Studio تنظیم نشده است (مقدار پیش‌فرض/خالی)."
            },
            founderActionRequiredFa = if (geminiKeyConfigured) null else "در صورت استفاده مستقیم، کلید را در بخش Secrets وارد کنید یا از Firebase AI Logic استفاده کنید.",
        )

        results += ExternalServiceDiagnostic(
            service = ExternalServiceKind.GEMINI_API,
            status = if (geminiKeyConfigured || hasFirebaseApp()) {
                CapabilityVerificationStatus.IMPLEMENTED_NOT_VERIFIED
            } else {
                CapabilityVerificationStatus.BLOCKED_BY_MISSING_SERVICE
            },
            evidenceEn = "Gemini API access checked via Firebase AI Logic & BuildConfig.",
            evidenceFa = if (geminiKeyConfigured || hasFirebaseApp()) {
                "دسترسی به Gemini API از طریق تنظیمات موجود آماده بررسی است."
            } else {
                "برای فراخوانی زنده Gemini API، اتصال Firebase (google-services.json) یا کلید AI Studio لازم است."
            },
        )

        // 4. Google Cloud (Vertex AI)
        val vertexConfig = vertexConfigProvider()
        val hasVertexProject = vertexConfig.projectId.isNotBlank()
        results += ExternalServiceDiagnostic(
            service = ExternalServiceKind.GOOGLE_CLOUD,
            status = if (hasVertexProject) {
                CapabilityVerificationStatus.PARTIALLY_IMPLEMENTED
            } else {
                CapabilityVerificationStatus.BLOCKED_BY_MISSING_SERVICE
            },
            evidenceEn = "Vertex AI projectId='${vertexConfig.projectId.ifBlank { "empty" }}', location='${vertexConfig.location}'.",
            evidenceFa = if (hasVertexProject) {
                "پروژه Google Cloud (${vertexConfig.projectId}) تنظیم شده و نیازمند توکن OAuth2 درگاه است."
            } else {
                "شناسه پروژه Google Cloud / Vertex AI تنظیم نشده است."
            },
            founderActionRequiredFa = if (hasVertexProject) null else "در صورت نیاز به Vertex AI Veo، پروژه Google Cloud و درگاه OAuth2 را متصل کنید.",
        )

        // 5. Firebase Core & Auth (google-services.json check)
        val googleAppIdRes = context.resources.getIdentifier("google_app_id", "string", context.packageName)
        val hasGoogleServicesRes = googleAppIdRes != 0 && runCatching { context.getString(googleAppIdRes).isNotBlank() }.getOrDefault(false)
        val firebaseInitialized = hasFirebaseApp()
        results += ExternalServiceDiagnostic(
            service = ExternalServiceKind.FIREBASE_CORE,
            status = when {
                firebaseInitialized && hasGoogleServicesRes -> CapabilityVerificationStatus.IMPLEMENTED_NOT_VERIFIED
                else -> CapabilityVerificationStatus.BLOCKED_BY_MISSING_SERVICE
            },
            evidenceEn = "FirebaseApp initialized=$firebaseInitialized, google_app_id resource present=$hasGoogleServicesRes (google-services.json check).",
            evidenceFa = if (firebaseInitialized && hasGoogleServicesRes) {
                "فایربیس با فایل google-services.json مقداردهی شده است."
            } else {
                "فایل google-services.json در app/ وجود ندارد؛ سرویس زنده فایربیس متصل نیست."
            },
            founderActionRequiredFa = if (firebaseInitialized && hasGoogleServicesRes) null else "فایل google-services.json پروژه فایربیس خود را در پوشه app/ قرار دهید (یا Firebase را از پنل AI Studio متصل کنید).",
        )

        // 6. Firebase AI Logic
        results += ExternalServiceDiagnostic(
            service = ExternalServiceKind.FIREBASE_AI_LOGIC,
            status = if (firebaseInitialized && hasGoogleServicesRes) {
                CapabilityVerificationStatus.IMPLEMENTED_NOT_VERIFIED
            } else {
                CapabilityVerificationStatus.BLOCKED_BY_MISSING_SERVICE
            },
            evidenceEn = "Firebase AI Logic SDK (Firebase.ai + AppCheck) integrated in code; requires google-services.json & Blaze plan for live calls.",
            evidenceFa = if (firebaseInitialized && hasGoogleServicesRes) {
                "SDK فایربیس AI Logic و App Check نصب است و آماده اجرای زنده روی پلن Blaze می‌باشد."
            } else {
                "کد Firebase AI Logic پیاده‌سازی شده ولی بدون google-services.json غیرفعال است."
            },
        )

        // 7. Firebase Studio
        results += ExternalServiceDiagnostic(
            service = ExternalServiceKind.FIREBASE_STUDIO,
            status = CapabilityVerificationStatus.NOT_IMPLEMENTED,
            evidenceEn = "Firebase Studio is an external cloud IDE workspace with no public mobile device API; not connected inside Android app.",
            evidenceFa = "Firebase Studio یک محیط توسعه وب خارجی است و API اتصال مستقیم موبایل ندارد (متصل نیست).",
        )

        // 8. Android Speech Recognizer (STT)
        val sttAvailable = runCatching { SpeechRecognizer.isRecognitionAvailable(context) }.getOrDefault(false)
        results += ExternalServiceDiagnostic(
            service = ExternalServiceKind.ANDROID_SPEECH_RECOGNIZER,
            status = if (sttAvailable) {
                CapabilityVerificationStatus.IMPLEMENTED_AND_VERIFIED
            } else {
                CapabilityVerificationStatus.PARTIALLY_IMPLEMENTED
            },
            evidenceEn = "SpeechRecognizer.isRecognitionAvailable=$sttAvailable, locale=fa-IR, fallback text mode active=${!sttAvailable}.",
            evidenceFa = if (sttAvailable) {
                "موتور تشخیص گفتار فارسی (fa-IR) اندروید روی دستگاه در دسترس است."
            } else {
                "تشخیص گفتار سیستمی در این دستگاه/امولاتور در دسترس نیست؛ حالت نوشتاری و شبیه‌ساز متن فعال است."
            },
        )

        // 9. Android TTS
        results += ExternalServiceDiagnostic(
            service = ExternalServiceKind.ANDROID_TTS,
            status = if (ttsInitialized) {
                CapabilityVerificationStatus.IMPLEMENTED_AND_VERIFIED
            } else {
                CapabilityVerificationStatus.PARTIALLY_IMPLEMENTED
            },
            evidenceEn = "Android TextToSpeech fa-IR engine initialized=$ttsInitialized, barge-in stop() wired.",
            evidenceFa = if (ttsInitialized) {
                "موتور گفتار فارسی (TTS) با قابلیت قطع فوری صدا (Barge-in) آماده است."
            } else {
                "آداپتور Android TextToSpeech متصل شده و در انتظار مقداردهی سرویس صوتی دستگاه است."
            },
        )

        return results
    }

    private fun hasFirebaseApp(): Boolean =
        runCatching { FirebaseApp.getApps(context).isNotEmpty() }.getOrDefault(false)
}
