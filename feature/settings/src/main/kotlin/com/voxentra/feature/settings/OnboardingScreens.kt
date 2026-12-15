package com.voxentra.feature.settings

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.RecordVoiceOver
import androidx.compose.material.icons.filled.Science
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.voxentra.core.storage.HistoryEntity
import java.text.DateFormat
import java.util.Date

@Composable
fun OnboardingScreen(onDone: () -> Unit, vm: SettingsViewModel = hiltViewModel()) {
    val context = LocalContext.current
    var page by rememberSaveable { mutableIntStateOf(0) }
    fun granted(p: String) = ContextCompat.checkSelfPermission(context, p) == PackageManager.PERMISSION_GRANTED
    var micOk by rememberSaveable { mutableStateOf(granted(Manifest.permission.RECORD_AUDIO)) }
    var notifOk by rememberSaveable { mutableStateOf(Build.VERSION.SDK_INT < 33 || granted("android.permission.POST_NOTIFICATIONS")) }
    val micLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { micOk = it }
    val notifLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { notifOk = it }

    fun finish() { vm.update { it.copy(onboardingDone = true) }; onDone() }

    val pages = listOf(
        Triple(Icons.Filled.RecordVoiceOver, R.string.ob_title_1, R.string.ob_body_1),
        Triple(Icons.Filled.Shield, R.string.ob_title_2, R.string.ob_body_2),
        Triple(Icons.Filled.Mic, R.string.ob_title_3, R.string.ob_body_3),
        Triple(Icons.Filled.Science, R.string.ob_title_4, R.string.ob_body_4),
    )
    val (icon, title, body) = pages[page]
    Scaffold { pad ->
        Column(
            Modifier.fillMaxSize().padding(pad).padding(24.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Spacer(Modifier.heightIn(min = 32.dp))
            Icon(icon, null, Modifier.size(96.dp), tint = MaterialTheme.colorScheme.primary)
            Text(stringResource(title), style = MaterialTheme.typography.headlineMedium, modifier = Modifier.semantics { heading() })
            Text(stringResource(body), style = MaterialTheme.typography.bodyLarge)
            if (page == 2) {
                PermissionButton(stringResource(R.string.ob_allow_mic), micOk) { micLauncher.launch(Manifest.permission.RECORD_AUDIO) }
                if (Build.VERSION.SDK_INT >= 33) {
                    PermissionButton(stringResource(R.string.ob_allow_notif), notifOk) { notifLauncher.launch("android.permission.POST_NOTIFICATIONS") }
                }
            }
            Text("${page + 1} / ${pages.size}", style = MaterialTheme.typography.labelMedium)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                TextButton(onClick = ::finish, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.ob_skip)) }
                Button(
                    onClick = { if (page < pages.lastIndex) page++ else finish() },
                    modifier = Modifier.heightIn(min = 48.dp),
                ) { Text(stringResource(if (page < pages.lastIndex) R.string.ob_next else R.string.ob_done)) }
            }
        }
    }
}

@Composable
private fun PermissionButton(label: String, granted: Boolean, onClick: () -> Unit) {
    if (granted) {
        Text("✓ " + stringResource(R.string.ob_granted) + ": " + label, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
    } else {
        Button(onClick = onClick, modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)) { Text(label) }
    }
}

/** Prominent disclosure (Google Play User Data policy) shown before the accessibility service is enabled. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AccessibilityDisclosureScreen(onBack: () -> Unit, vm: SettingsViewModel = hiltViewModel()) {
    val s by vm.settings.collectAsStateWithLifecycle()
    val context = LocalContext.current
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.ad_title)) },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.st_back)) } },
            )
        },
    ) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).padding(16.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            listOf(R.string.ad_what to R.string.ad_what_body, R.string.ad_why to R.string.ad_why_body, R.string.ad_data to R.string.ad_data_body).forEach { (h, b) ->
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(stringResource(h), style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
                        Text(stringResource(b), style = MaterialTheme.typography.bodyLarge)
                    }
                }
            }
            Text(stringResource(R.string.ad_optional), style = MaterialTheme.typography.bodyMedium)
            if (s.accessibilityDisclosureAccepted) {
                Button(
                    onClick = { context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
                ) { Text(stringResource(R.string.ad_open_settings)) }
                if (Build.VERSION.SDK_INT >= 33) Text(stringResource(R.string.ad_restricted), style = MaterialTheme.typography.bodySmall)
                OutlinedButton(
                    onClick = { vm.update { it.copy(accessibilityDisclosureAccepted = false) } },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                ) { Text(stringResource(R.string.ad_withdraw)) }
            } else {
                // Consent requires an affirmative tap; declining is equally prominent.
                Button(
                    onClick = { vm.update { it.copy(accessibilityDisclosureAccepted = true) } },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
                ) { Text(stringResource(R.string.ad_accept)) }
                OutlinedButton(onClick = onBack, modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)) { Text(stringResource(R.string.ad_decline)) }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HistoryScreen(onBack: () -> Unit, vm: SettingsViewModel = hiltViewModel()) {
    val items by vm.historyItems.collectAsStateWithLifecycle()
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.hi_title)) },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.st_back)) } },
                actions = { if (items.isNotEmpty()) TextButton(onClick = { vm.clearHistory() }) { Text(stringResource(R.string.hi_clear)) } },
            )
        },
    ) { pad ->
        if (items.isEmpty()) {
            Text(stringResource(R.string.hi_empty), Modifier.padding(pad).padding(24.dp), style = MaterialTheme.typography.bodyLarge)
        } else {
            LazyColumn(Modifier.padding(pad)) { items(items, key = { it.id }) { HistoryRow(it) } }
        }
    }
}

@Composable
private fun HistoryRow(h: HistoryEntity) {
    val outcome = stringResource(outcomeRes(h.outcome))
    val mode = stringResource(if (h.mode == "MOCK") R.string.hi_sim else R.string.hi_live)
    val amount = h.amountMinor?.let { com.voxentra.core.model.Money(it).display() } ?: "—"
    ListItem(
        headlineContent = { Text("$amount · ${h.maskedRecipient}") },
        supportingContent = { Text("$outcome · $mode") },
        overlineContent = { Text(DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(h.timestampMillis))) },
    )
}

private fun outcomeRes(o: String) = when (o) {
    "HANDOFF_STARTED" -> R.string.hi_outcome_HANDOFF_STARTED
    "CANCELLED" -> R.string.hi_outcome_CANCELLED
    "UNKNOWN_RESULT" -> R.string.hi_outcome_UNKNOWN_RESULT
    "SIMULATED_APPROVED" -> R.string.hi_outcome_SIMULATED_APPROVED
    "SIMULATED_DECLINED" -> R.string.hi_outcome_SIMULATED_DECLINED
    else -> R.string.hi_outcome_ERROR
}

