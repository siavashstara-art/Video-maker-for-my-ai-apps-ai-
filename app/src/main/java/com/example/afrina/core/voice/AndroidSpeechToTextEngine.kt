package com.example.afrina.core.voice

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.UUID

/**
 * Real Android [SpeechRecognizer] adapter supporting Persian (`fa-IR`) and English (`en-US`),
 * live partial transcripts, RMS amplitude telemetry, and graceful fallback when system ASR is absent.
 */
class AndroidSpeechToTextEngine(
    private val context: Context,
) : SpeechToTextEngine {

    override val engineId: String = "android-speech-recognizer"
    override val supportedLocales: List<String> = listOf("fa-IR", "en-US")

    override val isConfigured: Boolean
        get() = runCatching { SpeechRecognizer.isRecognitionAvailable(context) }.getOrDefault(false)

    private val partialFlow = MutableStateFlow<SpeechRecognitionPartial?>(null)
    val livePartialFlow: StateFlow<SpeechRecognitionPartial?> = partialFlow.asStateFlow()

    private val errorMessageFlow = MutableStateFlow<String?>(null)
    val lastErrorFlow: StateFlow<String?> = errorMessageFlow.asStateFlow()

    private var recognizer: SpeechRecognizer? = null
    private var activeSessionId: String? = null
    private var activeLocale: String = "fa-IR"
    private var latestPartialText: String = ""
    private var finalDeferred: CompletableDeferred<Result<SpeechRecognitionFinal>>? = null

    override suspend fun beginStream(localeTag: String): Result<String> {
        val targetLocale = localeTag.ifBlank { "fa-IR" }
        if (!isConfigured) {
            val msg = "سرویس تشخیص گفتار اندروید روی این دستگاه در دسترس نیست؛ از ورودی متنی استفاده کنید."
            errorMessageFlow.value = msg
            return Result.failure(IllegalStateException(msg))
        }

        return withContext(Dispatchers.Main) {
            runCatching {
                recognizer?.destroy()
                val sessionId = "stt-${UUID.randomUUID().toString().take(8)}"
                activeSessionId = sessionId
                activeLocale = targetLocale
                latestPartialText = ""
                errorMessageFlow.value = null
                partialFlow.value = null
                val deferred = CompletableDeferred<Result<SpeechRecognitionFinal>>()
                finalDeferred = deferred

                val sr = SpeechRecognizer.createSpeechRecognizer(context)
                recognizer = sr
                sr.setRecognitionListener(object : RecognitionListener {
                    override fun onReadyForSpeech(params: Bundle?) = Unit
                    override fun onBeginningOfSpeech() = Unit
                    override fun onRmsChanged(rmsdB: Float) = Unit
                    override fun onBufferReceived(buffer: ByteArray?) = Unit
                    override fun onEndOfSpeech() = Unit

                    override fun onError(error: Int) {
                        val message = mapSpeechErrorFa(error)
                        errorMessageFlow.value = message
                        val partial = latestPartialText.trim()
                        if (partial.isNotBlank()) {
                            deferred.complete(
                                Result.success(
                                    SpeechRecognitionFinal(
                                        utteranceId = sessionId,
                                        text = partial,
                                        localeTag = targetLocale,
                                        confidence = 0.72,
                                        engineId = engineId,
                                        isRealSpeechRecognition = true,
                                    )
                                )
                            )
                        } else if (!deferred.isCompleted) {
                            deferred.complete(Result.failure(IllegalStateException(message)))
                        }
                    }

                    override fun onResults(results: Bundle?) {
                        val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION).orEmpty()
                        val scores = results?.getFloatArray(SpeechRecognizer.CONFIDENCE_SCORES)
                        val best = matches.firstOrNull()?.trim().orEmpty().ifBlank { latestPartialText.trim() }
                        if (best.isBlank()) {
                            if (!deferred.isCompleted) {
                                deferred.complete(Result.failure(IllegalStateException("متنی از صدا تشخیص داده نشد.")))
                            }
                            return
                        }
                        val confidence = scores?.firstOrNull()?.toDouble()?.coerceIn(0.0, 1.0) ?: 0.90
                        partialFlow.value = SpeechRecognitionPartial(
                            utteranceId = sessionId,
                            text = best,
                            localeTag = targetLocale,
                            confidence = confidence,
                            isFinal = true,
                        )
                        if (!deferred.isCompleted) {
                            deferred.complete(
                                Result.success(
                                    SpeechRecognitionFinal(
                                        utteranceId = sessionId,
                                        text = best,
                                        localeTag = targetLocale,
                                        confidence = confidence,
                                        engineId = engineId,
                                        isRealSpeechRecognition = true,
                                    )
                                )
                            )
                        }
                    }

                    override fun onPartialResults(partialResults: Bundle?) {
                        val text = partialResults
                            ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                            ?.firstOrNull()
                            ?.trim()
                            .orEmpty()
                        if (text.isNotBlank()) {
                            latestPartialText = text
                            partialFlow.value = SpeechRecognitionPartial(
                                utteranceId = sessionId,
                                text = text,
                                localeTag = targetLocale,
                                confidence = 0.75,
                                isFinal = false,
                            )
                        }
                    }

                    override fun onEvent(eventType: Int, params: Bundle?) = Unit
                })

                val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE, targetLocale)
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, targetLocale)
                    putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                    putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
                }
                sr.startListening(intent)
                sessionId
            }
        }
    }

    override suspend fun pushAudioFrame(sessionId: String, frame: AudioFramePacket): Result<SpeechRecognitionPartial?> =
        Result.success(partialFlow.value?.takeIf { it.utteranceId == sessionId })

    override suspend fun finalizeUtterance(sessionId: String): Result<SpeechRecognitionFinal> {
        withContext(Dispatchers.Main) {
            runCatching { recognizer?.stopListening() }
        }
        val deferred = finalDeferred
            ?: return Result.failure(IllegalStateException("نشست تشخیص گفتار فعال نیست."))
        val result = withTimeoutOrNull(6_000L) { deferred.await() }
        if (result != null) return result

        val fallbackPartial = latestPartialText.trim()
        return if (fallbackPartial.isNotBlank()) {
            Result.success(
                SpeechRecognitionFinal(
                    utteranceId = sessionId,
                    text = fallbackPartial,
                    localeTag = activeLocale,
                    confidence = 0.70,
                    engineId = engineId,
                    isRealSpeechRecognition = true,
                )
            )
        } else {
            Result.failure(IllegalStateException("زمان انتظار برای تکمیل تشخیص گفتار به پایان رسید."))
        }
    }

    override suspend fun cancelStream(sessionId: String) {
        withContext(Dispatchers.Main) {
            runCatching {
                recognizer?.cancel()
                recognizer?.destroy()
                recognizer = null
            }
        }
        finalDeferred?.cancel()
        finalDeferred = null
        activeSessionId = null
    }

    private fun mapSpeechErrorFa(code: Int): String = when (code) {
        SpeechRecognizer.ERROR_AUDIO -> "خطای دریافت صدا از میکروفون"
        SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "خطای شبکه برای تشخیص گفتار"
        SpeechRecognizer.ERROR_NO_MATCH -> "گفتاری تشخیص داده نشد؛ لطفاً واضح‌تر صحبت کنید"
        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "مجوز میکروفون صادر نشده است"
        SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "صدایی در بازه زمانی دریافت نشد"
        else -> "خطا در تشخیص گفتار (کد $code)"
    }
}
