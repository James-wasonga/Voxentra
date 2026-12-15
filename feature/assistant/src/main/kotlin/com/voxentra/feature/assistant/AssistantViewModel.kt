package com.voxentra.feature.assistant

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.voxentra.core.model.AppSettings
import com.voxentra.core.model.CapabilityLevel
import com.voxentra.core.model.LanguagePreference
import com.voxentra.core.model.OperatingMode
import com.voxentra.provider.mpesa.MpesaAdapter
import com.voxentra.core.storage.SettingsRepository
import com.voxentra.core.voice.WakeEvents
import com.voxentra.core.voice.WakeWordService
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

enum class ProviderStatus { SIMULATOR, LIVE_ASSISTED, LIVE_LAUNCH_AND_GUIDE, LIVE_GUIDE_ONLY }

@HiltViewModel
class AssistantViewModel @Inject constructor(
    val coordinator: AssistantCoordinator,
    private val settingsRepo: SettingsRepository,
) : ViewModel() {

    val ui: StateFlow<AssistantUiState> = coordinator.ui
    val settings: StateFlow<AppSettings> = settingsRepo.settings.stateIn(viewModelScope, SharingStarted.Eagerly, AppSettings())
    val wakeRunning: StateFlow<Boolean> = WakeEvents.running

    fun providerStatus(): ProviderStatus {
        val a = coordinator.adapter
        return when {
            a.isSimulation -> ProviderStatus.SIMULATOR
            a is MpesaAdapter && a.canAssist() -> ProviderStatus.LIVE_ASSISTED
            a.capabilities().allows(CapabilityLevel.SUPPORTED_LAUNCH) -> ProviderStatus.LIVE_LAUNCH_AND_GUIDE
            else -> ProviderStatus.LIVE_GUIDE_ONLY
        }
    }

    /** Live mode, SIM Toolkit present, but Voxentra can't fill it in yet (service off or disclosure not accepted). */
    fun assistNeedsAccessibility(): Boolean {
        if (settings.value.operatingMode != OperatingMode.LIVE_HANDOFF) return false
        val stk = coordinator.providers.mpesaStk
        return stk.installedPackage != null && !stk.canAssist()
    }

    fun proceed() = coordinator.proceed()
    fun startOver() = coordinator.startOver()
    fun mic() = coordinator.toggleListening()
    fun type(text: String) = coordinator.submitText(text)
    fun cancel() = coordinator.cancel()
    fun clearChat() = coordinator.clearConversation()
    fun reportLive(done: Boolean) = coordinator.reportLiveOutcome(done)
    fun finishResult() = coordinator.finishResult()

    fun cycleLanguage() = viewModelScope.launch {
        settingsRepo.update {
            it.copy(
                language = when (it.language) {
                    LanguagePreference.AUTO -> LanguagePreference.ENGLISH
                    LanguagePreference.ENGLISH -> LanguagePreference.KISWAHILI
                    LanguagePreference.KISWAHILI -> LanguagePreference.AUTO
                },
            )
        }
    }

    /** Wake sessions must be started from the visible app (Android FGS rule). */
    fun startWakeIfEnabled(context: Context) {
        val s = settings.value
        if (s.wakeWordEnabled && !WakeEvents.running.value) {
            runCatching { WakeWordService.start(context, s.wakeSensitivity, s.wakeSessionMinutes, s.language) }
        }
    }

    fun stopWake(context: Context) = WakeWordService.stop(context)
}
