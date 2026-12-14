package com.voxentra.feature.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.voxentra.core.model.AppSettings
import com.voxentra.core.storage.HistoryEntity
import com.voxentra.core.storage.HistoryRepository
import com.voxentra.core.storage.LocalDataEraser
import com.voxentra.core.storage.SettingsRepository
import com.voxentra.feature.assistant.AssistantCoordinator
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class SettingsViewModel @Inject constructor(
    private val repo: SettingsRepository,
    private val history: HistoryRepository,
    private val eraser: LocalDataEraser,
    private val coordinator: AssistantCoordinator,
) : ViewModel() {

    val settings: StateFlow<AppSettings> = repo.settings.stateIn(viewModelScope, SharingStarted.Eagerly, AppSettings())
    val historyItems: StateFlow<List<HistoryEntity>> = history.observe().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val _erased = MutableStateFlow(false)
    val erased: StateFlow<Boolean> = _erased.asStateFlow()

    fun update(transform: (AppSettings) -> AppSettings) = viewModelScope.launch { repo.update(transform) }

    fun clearHistory() = viewModelScope.launch { history.clear() }

    fun eraseAll() = viewModelScope.launch {
        coordinator.cancel(silent = true)
        coordinator.clearConversation()
        eraser.eraseAll()
        _erased.value = true
    }
}
