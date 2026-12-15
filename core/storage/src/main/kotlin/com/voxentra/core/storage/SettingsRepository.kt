package com.voxentra.core.storage

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.voxentra.core.model.AppSettings
import com.voxentra.core.model.LanguagePreference
import com.voxentra.core.model.LiveInterface
import com.voxentra.core.model.OperatingMode
import com.voxentra.core.model.ThemeMode
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

private val Context.settingsStore: DataStore<Preferences> by preferencesDataStore(name = "voxentra_settings")

@Singleton
class SettingsRepository @Inject constructor(@ApplicationContext private val context: Context) {

    private object K {
        val language = stringPreferencesKey("language")
        val mode = stringPreferencesKey("operating_mode")
        val theme = stringPreferencesKey("theme")
        val wake = booleanPreferencesKey("wake_enabled")
        val wakeSensitivity = intPreferencesKey("wake_sensitivity")
        val wakeMinutes = intPreferencesKey("wake_minutes")
        val rate = floatPreferencesKey("speech_rate")
        val spoken = booleanPreferencesKey("spoken_feedback")
        val history = booleanPreferencesKey("history_enabled")
        val auth = booleanPreferencesKey("require_device_auth")
        val contacts = booleanPreferencesKey("contacts_enabled")
        val onboarding = booleanPreferencesKey("onboarding_done")
        val a11y = booleanPreferencesKey("a11y_disclosure_accepted")
        val live = stringPreferencesKey("live_interface")
        val schema = intPreferencesKey("schema")
    }

    /**
     * Schema 2 (v0.9): voice-first flow. The phone-lock check before handoff becomes opt-in and the
     * wake phrase becomes opt-out, also for people who saved settings under v0.8.
     */
    suspend fun migrate() {
        context.settingsStore.edit { p ->
            if ((p[K.schema] ?: 1) < 2) {
                p[K.auth] = false
                p[K.wake] = true
                p[K.schema] = 2
            }
        }
    }

    val settings: Flow<AppSettings> = context.settingsStore.data.map(::read)

    private fun read(p: Preferences): AppSettings {
        val d = AppSettings()
        return AppSettings(
            language = p[K.language]?.let { runCatching { LanguagePreference.valueOf(it) }.getOrNull() } ?: d.language,
            operatingMode = p[K.mode]?.let { runCatching { OperatingMode.valueOf(it) }.getOrNull() } ?: d.operatingMode,
            themeMode = p[K.theme]?.let { runCatching { ThemeMode.valueOf(it) }.getOrNull() } ?: d.themeMode,
            wakeWordEnabled = p[K.wake] ?: d.wakeWordEnabled,
            wakeSensitivity = (p[K.wakeSensitivity] ?: d.wakeSensitivity).coerceIn(0, 2),
            wakeSessionMinutes = (p[K.wakeMinutes] ?: d.wakeSessionMinutes).coerceIn(1, 30),
            speechRate = (p[K.rate] ?: d.speechRate).coerceIn(0.5f, 2.0f),
            spokenFeedback = p[K.spoken] ?: d.spokenFeedback,
            historyEnabled = p[K.history] ?: d.historyEnabled,
            requireDeviceAuth = p[K.auth] ?: d.requireDeviceAuth,
            contactsEnabled = p[K.contacts] ?: d.contactsEnabled,
            onboardingDone = p[K.onboarding] ?: d.onboardingDone,
            accessibilityDisclosureAccepted = p[K.a11y] ?: d.accessibilityDisclosureAccepted,
            liveInterface = p[K.live]?.let { runCatching { LiveInterface.valueOf(it) }.getOrNull() } ?: d.liveInterface,
        )
    }

    suspend fun update(transform: (AppSettings) -> AppSettings) {
        context.settingsStore.edit { p ->
            val n = transform(read(p))
            p[K.language] = n.language.name
            p[K.mode] = n.operatingMode.name
            p[K.theme] = n.themeMode.name
            p[K.wake] = n.wakeWordEnabled
            p[K.wakeSensitivity] = n.wakeSensitivity.coerceIn(0, 2)
            p[K.wakeMinutes] = n.wakeSessionMinutes.coerceIn(1, 30)
            p[K.rate] = n.speechRate.coerceIn(0.5f, 2.0f)
            p[K.spoken] = n.spokenFeedback
            p[K.history] = n.historyEnabled
            p[K.auth] = n.requireDeviceAuth
            p[K.contacts] = n.contactsEnabled
            p[K.onboarding] = n.onboardingDone
            p[K.a11y] = n.accessibilityDisclosureAccepted
            p[K.live] = n.liveInterface.name
            p[K.schema] = 2
        }
    }

    suspend fun clear() { context.settingsStore.edit { it.clear() } }
}
