package com.example.afrina.core.voice

import android.content.Context
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale

/**
 * Real Android [TextToSpeech] implementation with Persian (`fa-IR`) & English (`en-US`) support,
 * persona pitch/rate tuning, and immediate owner barge-in interruption via [interruptPlayback].
 */
class AndroidTextToSpeechOutputPort(
    context: Context,
) : SpeechOutputPort {

    override val portId: String = "android-system-tts"

    private val appContext = context.applicationContext
    private val playingFlow = MutableStateFlow(false)
    override val isPlaying: StateFlow<Boolean> = playingFlow.asStateFlow()

    @Volatile
    private var engineReady: Boolean = false

    @Volatile
    private var currentDeferred: CompletableDeferred<Boolean>? = null

    @Volatile
    private var currentTurnId: String? = null

    private var tts: TextToSpeech? = null

    init {
        runCatching {
            tts = TextToSpeech(appContext) { status ->
                if (status == TextToSpeech.SUCCESS) {
                    val faResult = tts?.setLanguage(Locale.forLanguageTag("fa-IR"))
                    if (faResult == TextToSpeech.LANG_MISSING_DATA || faResult == TextToSpeech.LANG_NOT_SUPPORTED) {
                        tts?.setLanguage(Locale.US)
                    }
                    engineReady = true
                } else {
                    engineReady = false
                }
            }.apply {
                setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(utteranceId: String?) {
                        playingFlow.value = true
                    }

                    override fun onDone(utteranceId: String?) {
                        playingFlow.value = false
                        currentDeferred?.complete(true)
                    }

                    @Deprecated("Deprecated in Java")
                    override fun onError(utteranceId: String?) {
                        playingFlow.value = false
                        currentDeferred?.complete(false)
                    }

                    override fun onStop(utteranceId: String?, interrupted: Boolean) {
                        playingFlow.value = false
                        currentDeferred?.complete(!interrupted)
                    }
                })
            }
        }
    }

    override val isSynthesisEngineConfigured: Boolean
        get() = engineReady

    override suspend fun synthesizeAndPlay(request: SpeechSynthesisRequest): Result<SpeechPlaybackResult> {
        val textToSpeak = if (request.localeTag.startsWith("fa", ignoreCase = true)) {
            request.textFa.ifBlank { request.textEn }
        } else {
            request.textEn.ifBlank { request.textFa }
        }

        val engine = tts
        if (!engineReady || engine == null) {
            return Result.success(
                SpeechPlaybackResult(
                    turnId = request.turnId,
                    portId = portId,
                    isSynthesisEngineConfigured = false,
                    completedNaturally = false,
                    interruptedByOwner = false,
                    durationMs = 0L,
                    statusNoteEn = "Android TextToSpeech initializing or unavailable on device; text response shown.",
                    statusNoteFa = "موتور گفتار دستگاه در حال آماده‌سازی یا غیرفعال است؛ پاسخ متنی نمایش داده شد.",
                )
            )
        }

        val startMs = System.currentTimeMillis()
        val deferred = CompletableDeferred<Boolean>()
        currentDeferred = deferred
        currentTurnId = request.turnId

        val locale = if (request.localeTag.startsWith("fa", ignoreCase = true)) {
            Locale.forLanguageTag("fa-IR")
        } else {
            Locale.US
        }
        val langCheck = engine.setLanguage(locale)
        if (langCheck == TextToSpeech.LANG_MISSING_DATA || langCheck == TextToSpeech.LANG_NOT_SUPPORTED) {
            engine.setLanguage(Locale.US)
        }

        engine.setPitch((1.0f + request.activeTuning.pitchShift.toFloat()).coerceIn(0.6f, 1.5f))
        engine.setSpeechRate(request.activeTuning.speakingRate.toFloat().coerceIn(0.6f, 1.8f))

        playingFlow.value = true
        val params = Bundle().apply {
            putString(TextToSpeech.Engine.KEY_PARAM_UTTERANCE_ID, request.turnId)
        }
        val queued = engine.speak(textToSpeak, TextToSpeech.QUEUE_FLUSH, params, request.turnId)
        if (queued == TextToSpeech.ERROR) {
            playingFlow.value = false
            return Result.failure(IllegalStateException("خطا در شروع پخش صوتی TTS."))
        }

        val completedNaturally = withTimeoutOrNull(30_000L) { deferred.await() } ?: false
        playingFlow.value = false
        currentDeferred = null
        currentTurnId = null

        return Result.success(
            SpeechPlaybackResult(
                turnId = request.turnId,
                portId = portId,
                isSynthesisEngineConfigured = true,
                completedNaturally = completedNaturally,
                interruptedByOwner = !completedNaturally,
                durationMs = (System.currentTimeMillis() - startMs).coerceAtLeast(1L),
                statusNoteEn = if (completedNaturally) "Spoken via Android TTS ($locale)" else "Speech interrupted immediately",
                statusNoteFa = if (completedNaturally) "پخش صوتی با موفقیت انجام شد" else "پخش صدا فوراً متوقف شد",
            )
        )
    }

    override suspend fun interruptPlayback(): Boolean {
        val wasPlaying = playingFlow.value || tts?.isSpeaking == true
        runCatching { tts?.stop() }
        playingFlow.value = false
        currentDeferred?.complete(false)
        currentDeferred = null
        currentTurnId = null
        return wasPlaying
    }

    fun shutdown() {
        runCatching {
            tts?.stop()
            tts?.shutdown()
            tts = null
        }
        engineReady = false
    }
}
