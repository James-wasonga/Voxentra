package com.voxentra.core.voice

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import com.voxentra.core.model.LanguagePreference
import com.voxentra.core.model.Transcript
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flowOn
import javax.inject.Inject
import javax.inject.Singleton

/** Platform [SpeechRecognizer] implementation. Must run on the main thread (handled by flowOn). */
@Singleton
class AndroidSpeechEngine @Inject constructor(@ApplicationContext private val context: Context) : SpeechEngine {

    @Volatile private var current: SpeechRecognizer? = null
    /** The session currently holding the microphone; a new session always replaces it (newest wins). */
    private var active: kotlinx.coroutines.channels.ProducerScope<SpeechEvent>? = null

    override val isAvailable: Boolean get() = SpeechRecognizer.isRecognitionAvailable(context)

    override fun listen(request: ListenRequest): Flow<SpeechEvent> = callbackFlow {
        // Only one recogniser may hold the mic: end any other session (e.g. the wake-phrase loop)
        // first, so a single tap on the mic always starts listening instead of failing as "busy".
        active?.takeIf { it !== this }?.close()
        active = this
        val recognizer = SpeechRecognizer.createSpeechRecognizer(context)
        current = recognizer
        val locale = VoiceLocales.primary(request.language)
        recognizer.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) { trySend(SpeechEvent.Ready) }
            override fun onBeginningOfSpeech() { trySend(SpeechEvent.SpeechStarted) }
            override fun onRmsChanged(rmsdB: Float) { trySend(SpeechEvent.Level(rmsdB)) }
            override fun onBufferReceived(buffer: ByteArray?) = Unit // never retained
            override fun onEndOfSpeech() = Unit
            override fun onEvent(eventType: Int, params: Bundle?) = Unit
            override fun onPartialResults(partialResults: Bundle?) {
                partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
                    ?.takeIf { it.isNotBlank() }?.let { trySend(SpeechEvent.Partial(it)) }
            }
            override fun onResults(results: Bundle?) {
                val texts = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION).orEmpty().filter { it.isNotBlank() }
                val conf = results?.getFloatArray(SpeechRecognizer.CONFIDENCE_SCORES)
                if (texts.isEmpty()) {
                    trySend(SpeechEvent.Error(SpeechError.NO_MATCH, SpeechRecognizer.ERROR_NO_MATCH))
                } else {
                    trySend(
                        SpeechEvent.Final(
                            Transcript(
                                text = texts.first(), localeTag = locale,
                                confidence = conf?.firstOrNull()?.takeIf { it >= 0f },
                                alternatives = texts.drop(1),
                            ),
                        ),
                    )
                }
                close()
            }
            override fun onError(error: Int) {
                trySend(SpeechEvent.Error(mapError(error), error))
                close()
            }
        })
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE, locale)
            .putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, request.maxAlternatives)
            .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, request.partialResults)
            .putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, request.preferOffline)
            .putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, context.packageName)
        if (request.language == LanguagePreference.AUTO && Build.VERSION.SDK_INT >= 34) {
            // Ask the recogniser to switch between Kenyan English and Kiswahili where it supports it.
            // Implementations may ignore this (documented); actual behaviour is measured on device.
            intent.putExtra(RecognizerIntent.EXTRA_ENABLE_LANGUAGE_SWITCH, RecognizerIntent.LANGUAGE_SWITCH_BALANCED)
            intent.putStringArrayListExtra(
                RecognizerIntent.EXTRA_LANGUAGE_SWITCH_ALLOWED_LANGUAGES, arrayListOf(VoiceLocales.EN, VoiceLocales.SW),
            )
        }
        recognizer.startListening(intent)
        awaitClose {
            runCatching { recognizer.cancel() }
            recognizer.destroy()
            if (current === recognizer) current = null
            if (active === this) active = null
        }
    }.flowOn(Dispatchers.Main.immediate)

    override fun stop() {
        current?.stopListening()
    }

    private fun mapError(e: Int): SpeechError = when (e) {
        SpeechRecognizer.ERROR_NO_MATCH -> SpeechError.NO_MATCH
        SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> SpeechError.TIMEOUT
        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> SpeechError.PERMISSION
        SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT, SpeechRecognizer.ERROR_SERVER -> SpeechError.NETWORK
        SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> SpeechError.BUSY
        SpeechRecognizer.ERROR_AUDIO -> SpeechError.AUDIO
        12 -> SpeechError.LANGUAGE_UNSUPPORTED // ERROR_LANGUAGE_NOT_SUPPORTED (API 31)
        13 -> SpeechError.LANGUAGE_UNAVAILABLE // ERROR_LANGUAGE_UNAVAILABLE (API 31)
        else -> SpeechError.OTHER
    }
}
