package com.voxentra.core.interaction

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Minimal, non-content signal from the accessibility service about external provider windows:
 * which allowed package is in front and whether a secret field is present. No text is kept.
 */
data class ExternalWindowSignal(val packageName: String?, val sensitive: Boolean, val atMillis: Long)

object ExternalScreenObserver {
    private val _signal = MutableStateFlow(ExternalWindowSignal(null, false, 0))
    val signal: StateFlow<ExternalWindowSignal> = _signal.asStateFlow()

    fun publish(pkg: String?, sensitive: Boolean, now: Long = System.currentTimeMillis()) {
        _signal.value = ExternalWindowSignal(pkg, sensitive, now)
    }
}
