package com.voxentra.core.interaction

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Global switch that pauses ALL accessibility observation (spec §2, §10).
 * Closed while a provider is performing sensitive authorization (PIN entry) and whenever the
 * user has not explicitly enabled provider assistance.
 */
object ObservationGate {
    private val _open = MutableStateFlow(false)
    val open: StateFlow<Boolean> = _open.asStateFlow()

    fun openGate() { _open.value = true }
    fun close() { _open.value = false }
    val isOpen: Boolean get() = _open.value
}
