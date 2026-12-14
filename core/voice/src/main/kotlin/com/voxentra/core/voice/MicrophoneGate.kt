package com.voxentra.core.voice

import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Process-wide microphone policy (spec §2/§10): closed while a provider performs sensitive
 * authorization, so neither push-to-talk nor the wake-word session can capture audio.
 */
object MicrophoneGate {
    private val _sensitivePause = MutableStateFlow(false)
    val sensitivePause: StateFlow<Boolean> = _sensitivePause.asStateFlow()

    /** True while the assistant itself is in a conversation turn (wake loop yields the mic). */
    private val _assistantBusy = MutableStateFlow(false)
    val assistantBusy: StateFlow<Boolean> = _assistantBusy.asStateFlow()

    fun pauseForSensitive() { _sensitivePause.value = true }
    fun resumeAfterSensitive() { _sensitivePause.value = false }
    fun setAssistantBusy(busy: Boolean) { _assistantBusy.value = busy }

    val mayCapture: Boolean get() = !_sensitivePause.value
}

/** Wake detections, consumed by the assistant. */
object WakeEvents {
    private val _events = MutableSharedFlow<WakePhraseMatcher.Match>(extraBufferCapacity = 1)
    val events: SharedFlow<WakePhraseMatcher.Match> = _events.asSharedFlow()
    fun emit(m: WakePhraseMatcher.Match) { _events.tryEmit(m) }

    private val _running = MutableStateFlow(false)
    val running: StateFlow<Boolean> = _running.asStateFlow()
    internal fun setRunning(r: Boolean) { _running.value = r }
}
