package com.voxentra.feature.diagnostics

import android.app.Application
import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.voxentra.core.interaction.ObservationGate
import com.voxentra.core.interaction.probe.ProviderProbeStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.Locale

data class SpeechTestResult(
    val locale: String,
    val transcripts: List<String> = emptyList(),
    val confidences: List<Float> = emptyList(),
    val latencyMs: Long? = null,
    val error: String? = null,
    val listening: Boolean = false,
    val partial: String = "",
)

data class DiagnosticsState(
    val items: List<DiagItem> = emptyList(),
    val running: Boolean = false,
    val speech: SpeechTestResult? = null,
    val log: List<String> = emptyList(),
)

class DiagnosticsViewModel(app: Application) : AndroidViewModel(app) {
    private val probes = DiagnosticsProbes(app)
    private val _state = MutableStateFlow(DiagnosticsState())
    val state: StateFlow<DiagnosticsState> = _state.asStateFlow()
    val probeSnapshots = ProviderProbeStore.snapshots
    val observationOpen = ObservationGate.open

    private var recognizer: SpeechRecognizer? = null
    private var tts: TextToSpeech? = null

    fun runAll() {
        if (_state.value.running) return
        _state.update { it.copy(running = true) }
        viewModelScope.launch {
            val items = buildList {
                addAll(probes.device())
                addAll(probes.permissions())
                addAll(probes.speech())
                addAll(probes.tts())
                addAll(probes.biometrics())
                addAll(probes.providers())
                addAll(probes.accessibility(ProviderProbeStore.serviceConnected.value))
            }
            // Report lines are capability facts only; safe to log for adb collection.
            items.forEach { Log.i(TAG, "${it.section} | ${it.name} | ${it.value}") }
            _state.update { it.copy(items = items, running = false) }
        }
    }

    fun note(msg: String) {
        Log.i(TAG, "event | $msg")
        _state.update { it.copy(log = (it.log + msg).takeLast(20)) }
    }

    fun launchProvider(pkg: String) {
        val ok = probes.launch(pkg)
        note("Launch $pkg: ${if (ok) "intent sent" else "no launcher intent"}")
    }

    fun setObservation(enabled: Boolean) {
        if (enabled) ObservationGate.openGate() else ObservationGate.close()
        note("Accessibility probing ${if (enabled) "enabled" else "paused"}")
    }

    fun clearProbe() = ProviderProbeStore.clear()

    /** Push-to-talk speech test. Audio is streamed to the platform recognizer only; nothing is stored. */
    fun startSpeechTest(localeTag: String) {
        val app = getApplication<Application>()
        if (!SpeechRecognizer.isRecognitionAvailable(app)) {
            _state.update { it.copy(speech = SpeechTestResult(localeTag, error = "No recognition service on this device")) }
            return
        }
        recognizer?.destroy()
        val r = SpeechRecognizer.createSpeechRecognizer(app)
        recognizer = r
        val start = SystemClock.elapsedRealtime()
        var endOfSpeech = start
        _state.update { it.copy(speech = SpeechTestResult(localeTag, listening = true)) }
        r.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) = Unit
            override fun onBeginningOfSpeech() = Unit
            override fun onRmsChanged(rmsdB: Float) = Unit
            override fun onBufferReceived(buffer: ByteArray?) = Unit
            override fun onEndOfSpeech() { endOfSpeech = SystemClock.elapsedRealtime() }
            override fun onEvent(eventType: Int, params: Bundle?) = Unit
            override fun onPartialResults(partialResults: Bundle?) {
                val p = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
                _state.update { s -> s.copy(speech = s.speech?.copy(partial = p)) }
            }

            override fun onResults(results: Bundle?) {
                val texts = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION).orEmpty()
                val conf = results?.getFloatArray(SpeechRecognizer.CONFIDENCE_SCORES)?.toList().orEmpty()
                val latency = SystemClock.elapsedRealtime() - endOfSpeech
                // Transcript shown on screen only. Logged: locale, count and latency — not the words.
                Log.i(TAG, "speech | locale=$localeTag alternatives=${texts.size} latencyMs=$latency")
                _state.update {
                    it.copy(speech = SpeechTestResult(localeTag, texts, conf, latency, listening = false))
                }
            }

            override fun onError(error: Int) {
                Log.i(TAG, "speech | locale=$localeTag error=${speechErrorName(error)}")
                _state.update {
                    it.copy(speech = SpeechTestResult(localeTag, error = speechErrorName(error), listening = false))
                }
            }
        })
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE, localeTag)
            .putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 5)
            .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
        r.startListening(intent)
    }

    fun stopSpeechTest() {
        recognizer?.stopListening()
    }

    fun speak(localeTag: String, text: String) {
        val app = getApplication<Application>()
        val existing = tts
        if (existing != null) {
            speakWith(existing, localeTag, text)
            return
        }
        var created: TextToSpeech? = null
        created = TextToSpeech(app) { status ->
            if (status == TextToSpeech.SUCCESS) created?.let { speakWith(it, localeTag, text) }
            else note("TTS init failed: $status")
        }
        tts = created
    }

    private fun speakWith(t: TextToSpeech, localeTag: String, text: String) {
        val res = t.setLanguage(Locale.forLanguageTag(localeTag))
        note("TTS $localeTag setLanguage=$res")
        t.speak(text, TextToSpeech.QUEUE_FLUSH, null, "diag")
    }

    override fun onCleared() {
        recognizer?.destroy()
        tts?.shutdown()
        super.onCleared()
    }

    companion object { const val TAG = "VoxentraDiag" }
}
