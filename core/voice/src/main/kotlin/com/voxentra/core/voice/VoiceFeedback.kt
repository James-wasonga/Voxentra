package com.voxentra.core.voice

import android.content.Context
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import com.voxentra.core.model.Lang
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Contextual spoken feedback (TTS). [speak] suspends until the utterance finishes so the caller
 * never opens the microphone while Voxentra is talking (echo suppression, spec §7).
 * Callers must never pass secrets; replies are built from masked values only.
 */
@Singleton
class VoiceFeedback @Inject constructor(@ApplicationContext private val context: Context) {

    private var tts: TextToSpeech? = null
    private val ready = CompletableDeferred<Boolean>()
    private val pending = ConcurrentHashMap<String, CompletableDeferred<Unit>>()
    private val _speaking = MutableStateFlow(false)
    val speaking: StateFlow<Boolean> = _speaking.asStateFlow()

    var rate: Float = 1.0f
    var enabled: Boolean = true

    /** Result of locale selection, exposed for diagnostics/settings. */
    var swahiliVoiceAvailable: Boolean? = null
        private set

    private fun ensure() {
        if (tts != null) return
        tts = TextToSpeech(context) { status ->
            ready.complete(status == TextToSpeech.SUCCESS)
            if (status == TextToSpeech.SUCCESS) {
                swahiliVoiceAvailable = tts?.isLanguageAvailable(Locale.forLanguageTag("sw-KE"))?.let { it >= TextToSpeech.LANG_AVAILABLE }
            }
        }.apply {
            setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) { _speaking.value = true }
                override fun onDone(utteranceId: String?) = finish(utteranceId)
                @Deprecated("Deprecated in Java")
                override fun onError(utteranceId: String?) = finish(utteranceId)
                override fun onError(utteranceId: String?, errorCode: Int) = finish(utteranceId)
                override fun onStop(utteranceId: String?, interrupted: Boolean) = finish(utteranceId)
            })
        }
    }

    private fun finish(id: String?) {
        id?.let { pending.remove(it)?.complete(Unit) }
        if (pending.isEmpty()) _speaking.value = false
    }

    /** Speak and wait (max ~20 s). Returns false if TTS is disabled or unavailable. */
    suspend fun speak(text: String, lang: Lang): Boolean {
        if (!enabled || text.isBlank()) return false
        ensure()
        val ok = withTimeoutOrNull(5_000) { ready.await() } ?: false
        val engine = tts
        if (!ok || engine == null) return false
        val locale = when (lang) {
            Lang.SW -> pickLocale(engine, "sw-KE", "sw-TZ", "sw")
            else -> pickLocale(engine, "en-KE", "en-GB", "en-US")
        }
        engine.language = locale
        engine.setSpeechRate(rate)
        val id = UUID.randomUUID().toString()
        val done = CompletableDeferred<Unit>()
        pending[id] = done
        engine.speak(text, TextToSpeech.QUEUE_FLUSH, null, id)
        withTimeoutOrNull(20_000) { done.await() }
        pending.remove(id)
        if (pending.isEmpty()) _speaking.value = false
        return true
    }

    private fun pickLocale(engine: TextToSpeech, vararg tags: String): Locale =
        tags.map(Locale::forLanguageTag).firstOrNull { engine.isLanguageAvailable(it) >= TextToSpeech.LANG_AVAILABLE }
            ?: Locale.forLanguageTag(tags.first())

    /** Stop immediately (e.g. user pressed stop, or a sensitive provider screen appeared). */
    fun stop() {
        tts?.stop()
        pending.values.forEach { it.complete(Unit) }
        pending.clear()
        _speaking.value = false
    }

    fun shutdown() {
        stop()
        tts?.shutdown()
        tts = null
    }
}
