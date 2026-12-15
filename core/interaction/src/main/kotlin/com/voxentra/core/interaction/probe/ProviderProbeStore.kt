package com.voxentra.core.interaction.probe

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * In-memory only store of the latest capability snapshots per package.
 * Never persisted, never logged with content; cleared on demand.
 */
object ProviderProbeStore {
    private val _snapshots = MutableStateFlow<Map<String, ScreenCapabilitySnapshot>>(emptyMap())
    val snapshots: StateFlow<Map<String, ScreenCapabilitySnapshot>> = _snapshots.asStateFlow()

    private val _serviceConnected = MutableStateFlow(false)
    val serviceConnected: StateFlow<Boolean> = _serviceConnected.asStateFlow()

    fun publish(s: ScreenCapabilitySnapshot) = _snapshots.update { it + (s.packageName to s) }
    fun setConnected(c: Boolean) { _serviceConnected.value = c }
    fun clear() { _snapshots.value = emptyMap() }
}
