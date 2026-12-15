package com.voxentra.feature.settings

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.voxentra.core.model.LanguagePreference
import com.voxentra.core.model.LiveInterface
import com.voxentra.core.model.OperatingMode
import com.voxentra.core.model.ThemeMode
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    onBack: () -> Unit,
    onDiagnostics: () -> Unit,
    onSimulator: () -> Unit,
    onOnboarding: () -> Unit,
    onDisclosure: () -> Unit,
    vm: SettingsViewModel = hiltViewModel(),
) {
    val s by vm.settings.collectAsStateWithLifecycle()
    val erased by vm.erased.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var confirmLive by rememberSaveable { mutableStateOf(false) }
    var confirmErase by rememberSaveable { mutableStateOf(false) }
    val contactsLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        vm.update { it.copy(contactsEnabled = ok) }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.st_title)) },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.st_back)) } },
            )
        },
    ) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState()).padding(bottom = 32.dp)) {
            Section(R.string.st_sec_voice)
            Label(R.string.st_language)
            listOf(
                LanguagePreference.AUTO to R.string.st_lang_auto,
                LanguagePreference.ENGLISH to R.string.st_lang_en,
                LanguagePreference.KISWAHILI to R.string.st_lang_sw,
            ).forEach { (v, l) -> Radio(stringResource(l), s.language == v) { vm.update { it.copy(language = v) } } }
            Toggle(stringResource(R.string.st_spoken), null, s.spokenFeedback) { on -> vm.update { it.copy(spokenFeedback = on) } }
            Text(
                stringResource(R.string.st_rate, String.format(Locale.US, "%.1f", s.speechRate)),
                Modifier.padding(horizontal = 16.dp),
            )
            Slider(
                value = s.speechRate, onValueChange = { v -> vm.update { it.copy(speechRate = (v * 10).toInt() / 10f) } },
                valueRange = 0.6f..1.6f, steps = 9, modifier = Modifier.padding(horizontal = 16.dp),
            )

            Section(R.string.st_sec_wake)
            Toggle(stringResource(R.string.st_wake), stringResource(R.string.st_wake_note), s.wakeWordEnabled) { on ->
                vm.update { it.copy(wakeWordEnabled = on) }
            }
            if (s.wakeWordEnabled) {
                Label(R.string.st_wake_sensitivity)
                listOf(0 to R.string.st_sens_strict, 1 to R.string.st_sens_normal, 2 to R.string.st_sens_lenient).forEach { (v, l) ->
                    Radio(stringResource(l), s.wakeSensitivity == v) { vm.update { it.copy(wakeSensitivity = v) } }
                }
                Text(stringResource(R.string.st_wake_minutes, s.wakeSessionMinutes), Modifier.padding(horizontal = 16.dp))
                Slider(
                    value = s.wakeSessionMinutes.toFloat(), onValueChange = { v -> vm.update { it.copy(wakeSessionMinutes = v.toInt()) } },
                    valueRange = 1f..15f, steps = 13, modifier = Modifier.padding(horizontal = 16.dp),
                )
            }

            Section(R.string.st_sec_mode)
            Radio(stringResource(R.string.st_mode_sim), s.operatingMode == OperatingMode.MOCK) { vm.update { it.copy(operatingMode = OperatingMode.MOCK) } }
            Radio(stringResource(R.string.st_mode_live), s.operatingMode == OperatingMode.LIVE_HANDOFF) {
                if (s.operatingMode != OperatingMode.LIVE_HANDOFF) confirmLive = true
            }
            if (s.operatingMode == OperatingMode.LIVE_HANDOFF) {
                Label(R.string.st_live_iface)
                listOf(
                    LiveInterface.AUTO to R.string.st_live_iface_auto,
                    LiveInterface.SIM_TOOLKIT to R.string.st_live_iface_stk,
                    LiveInterface.MPESA_APP to R.string.st_live_iface_app,
                ).forEach { (v, l) -> Radio(stringResource(l), s.liveInterface == v) { vm.update { it.copy(liveInterface = v) } } }
            }
            Toggle(stringResource(R.string.st_device_auth), stringResource(R.string.st_device_auth_note), s.requireDeviceAuth) { on ->
                vm.update { it.copy(requireDeviceAuth = on) }
            }

            Section(R.string.st_sec_privacy)
            Toggle(stringResource(R.string.st_contacts), stringResource(R.string.st_contacts_note), s.contactsEnabled) { on ->
                if (on) contactsLauncher.launch(Manifest.permission.READ_CONTACTS) else vm.update { it.copy(contactsEnabled = false) }
            }
            Toggle(stringResource(R.string.st_history), stringResource(R.string.st_history_note), s.historyEnabled) { on ->
                vm.update { it.copy(historyEnabled = on) }
                if (!on) vm.clearHistory()
            }
            LinkRow(stringResource(R.string.st_assist), stringResource(if (s.accessibilityDisclosureAccepted) R.string.st_assist_on else R.string.st_assist_off), onDisclosure)
            LinkRow(stringResource(R.string.st_permissions), null) {
                context.startActivity(
                    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                )
            }
            LinkRow(stringResource(R.string.st_erase), if (erased) stringResource(R.string.st_erased) else null) { confirmErase = true }

            Section(R.string.st_sec_appearance)
            listOf(ThemeMode.SYSTEM to R.string.st_theme_system, ThemeMode.LIGHT to R.string.st_theme_light, ThemeMode.DARK to R.string.st_theme_dark)
                .forEach { (v, l) -> Radio(stringResource(l), s.themeMode == v) { vm.update { it.copy(themeMode = v) } } }

            Section(R.string.st_sec_more)
            LinkRow(stringResource(R.string.st_simulator), null, onSimulator)
            LinkRow(stringResource(R.string.st_diagnostics), null, onDiagnostics)
            LinkRow(stringResource(R.string.st_onboarding), null) { vm.update { it.copy(onboardingDone = false) }; onOnboarding() }
            Text(
                stringResource(R.string.st_about),
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(16.dp),
            )
        }
    }

    if (confirmLive) {
        AlertDialog(
            onDismissRequest = { confirmLive = false },
            title = { Text(stringResource(R.string.st_live_confirm_title)) },
            text = { Text(stringResource(R.string.st_live_confirm_body)) },
            confirmButton = {
                TextButton(onClick = { confirmLive = false; vm.update { it.copy(operatingMode = OperatingMode.LIVE_HANDOFF) } }) {
                    Text(stringResource(R.string.st_live_confirm_yes))
                }
            },
            dismissButton = { TextButton(onClick = { confirmLive = false }) { Text(stringResource(R.string.st_live_confirm_no)) } },
        )
    }
    if (confirmErase) {
        AlertDialog(
            onDismissRequest = { confirmErase = false },
            title = { Text(stringResource(R.string.st_erase_title)) },
            text = { Text(stringResource(R.string.st_erase_body)) },
            confirmButton = { TextButton(onClick = { confirmErase = false; vm.eraseAll() }) { Text(stringResource(R.string.st_erase_yes)) } },
            dismissButton = { TextButton(onClick = { confirmErase = false }) { Text(stringResource(R.string.st_erase_no)) } },
        )
    }
}

@Composable
internal fun Section(res: Int) {
    HorizontalDivider(Modifier.padding(top = 12.dp))
    Text(
        stringResource(res),
        style = MaterialTheme.typography.titleMedium,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 16.dp, top = 16.dp, bottom = 4.dp).semantics { heading() },
    )
}

@Composable
private fun Label(res: Int) =
    Text(stringResource(res), style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))

@Composable
private fun Radio(label: String, selected: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).selectable(selected, onClick = onClick, role = Role.RadioButton).padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = null)
        Text(label, Modifier.padding(start = 12.dp), style = MaterialTheme.typography.bodyLarge)
    }
}

@Composable
private fun Toggle(label: String, note: String?, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).toggleable(checked, role = Role.Switch, onValueChange = onChange).padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(label, style = MaterialTheme.typography.bodyLarge)
            note?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        Switch(checked = checked, onCheckedChange = null)
    }
}

@Composable
private fun LinkRow(label: String, note: String?, onClick: () -> Unit) {
    Column(Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable(role = Role.Button, onClick = onClick).padding(horizontal = 16.dp, vertical = 10.dp)) {
        Text(label, style = MaterialTheme.typography.bodyLarge)
        note?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
}

