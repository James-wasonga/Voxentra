package com.voxentra.core.voice

import com.voxentra.core.model.LanguagePreference
import com.voxentra.core.model.Transcript
import kotlinx.coroutines.flow.Flow

sealed interface SpeechEvent {
    data object Ready : SpeechEvent
    data object SpeechStarted : SpeechEvent
    data class Level(val rmsDb: Float) : SpeechEvent
    data class Partial(val text: String) : SpeechEvent
    data class Final(val transcript: Transcript) : SpeechEvent
    data class Error(val kind: SpeechError, val code: Int) : SpeechEvent
}

enum class SpeechError { NO_MATCH, TIMEOUT, PERMISSION, NETWORK, BUSY, LANGUAGE_UNSUPPORTED, LANGUAGE_UNAVAILABLE, AUDIO, UNAVAILABLE, OTHER }

data class ListenRequest(
    val language: LanguagePreference,
    val partialResults: Boolean = true,
    val maxAlternatives: Int = 5,
    val preferOffline: Boolean = false,
)

/**
 * Speech-to-text abstraction (spec §7): returns transcript, locale, confidence when available and
 * alternatives. Audio is never retained by Voxentra.
 */
interface SpeechEngine {
    val isAvailable: Boolean
    /** Cold flow: collecting starts a recognition session; cancelling the collector stops it. */
    fun listen(request: ListenRequest): Flow<SpeechEvent>
    fun stop()
}

/** Locale tags used for each preference. AUTO uses Kenyan English plus language switching where supported. */
object VoiceLocales {
    const val EN = "en-KE"
    const val SW = "sw-KE"
    fun primary(pref: LanguagePreference): String = when (pref) {
        LanguagePreference.ENGLISH -> EN
        LanguagePreference.KISWAHILI -> SW
        LanguagePreference.AUTO -> EN
    }
}
