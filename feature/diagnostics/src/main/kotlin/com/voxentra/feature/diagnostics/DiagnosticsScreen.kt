package com.voxentra.feature.diagnostics

import android.Manifest
import android.content.Intent
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.Info
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel

@Composable
fun DiagnosticsScreen(
    onBiometricTest: ((String) -> Unit) -> Unit,
    modifier: Modifier = Modifier,
    vm: DiagnosticsViewModel = viewModel(),
) {
    val state by vm.state.collectAsStateWithLifecycle()
    val snapshots by vm.probeSnapshots.collectAsStateWithLifecycle()
    val observing by vm.observationOpen.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var locale by remember { mutableStateOf("en-KE") }
    val micLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        vm.note("Microphone permission ${if (ok) "granted" else "denied"}")
        vm.runAll()
    }

    LaunchedEffect(Unit) { vm.runAll() }

    LazyColumn(modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Text(stringResource(R.string.diag_title), style = MaterialTheme.typography.headlineSmall)
            Text(stringResource(R.string.diag_privacy_note), style = MaterialTheme.typography.bodySmall)
        }
        item {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = vm::runAll, enabled = !state.running) { Text(stringResource(R.string.diag_rerun)) }
                OutlinedButton(onClick = { micLauncher.launch(Manifest.permission.RECORD_AUDIO) }) {
                    Text(stringResource(R.string.diag_request_mic))
                }
                OutlinedButton(onClick = {
                    val text = buildString {
                        appendLine("Voxentra diagnostics report")
                        state.items.forEach { appendLine("${it.section} | ${it.name} | ${it.value}") }
                        snapshots.values.forEach {
                            appendLine("Probe | ${it.packageName} | root=${it.rootAccessible} nodes=${it.nodeCountBucket} editable=${it.editableFields} clickable=${it.clickableNodes} ids=${it.exposesViewIds} sensitive=${it.sensitiveScreen}")
                        }
                    }
                    context.startActivity(
                        Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), null),
                    )
                }) { Text(stringResource(R.string.diag_share)) }
            }
        }
        // Speech test
        item {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.diag_speech_test), style = MaterialTheme.typography.titleMedium)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        PROBE_LOCALES.forEach { tag ->
                            FilterChip(selected = locale == tag, onClick = { locale = tag }, label = { Text(tag) })
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        val listening = state.speech?.listening == true
                        Button(onClick = { if (listening) vm.stopSpeechTest() else vm.startSpeechTest(locale) }) {
                            Text(if (listening) stringResource(R.string.diag_stop) else stringResource(R.string.diag_hold_speak))
                        }
                        OutlinedButton(onClick = {
                            vm.speak(locale, if (locale.startsWith("sw")) "Habari, mimi ni Voxentra." else "Hello, I am Voxentra.")
                        }) { Text(stringResource(R.string.diag_tts_test)) }
                    }
                    state.speech?.let { s ->
                        if (s.listening) Text(stringResource(R.string.diag_listening) + " " + s.partial)
                        s.error?.let { Text("Error: $it", color = MaterialTheme.colorScheme.error) }
                        s.transcripts.forEachIndexed { i, t ->
                            val c = s.confidences.getOrNull(i)?.let { " (conf %.2f)".format(it) } ?: ""
                            Text("${i + 1}. $t$c")
                        }
                        s.latencyMs?.let { Text("Latency after end of speech: $it ms") }
                    }
                }
            }
        }
        // Biometric + accessibility probe
        item {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.diag_live_tests), style = MaterialTheme.typography.titleMedium)
                    OutlinedButton(onClick = { onBiometricTest { vm.note("Biometric: $it") } }) {
                        Text(stringResource(R.string.diag_biometric_test))
                    }
                    OutlinedButton(onClick = {
                        context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    }) { Text(stringResource(R.string.diag_open_a11y)) }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(R.string.diag_probe_toggle), Modifier.weight(1f))
                        Switch(checked = observing, onCheckedChange = vm::setObservation)
                    }
                    Text(stringResource(R.string.diag_probe_explain), style = MaterialTheme.typography.bodySmall)
                    snapshots.values.forEach {
                        Text(
                            "${it.packageName}: root=${it.rootAccessible}, nodes=${it.nodeCountBucket}, editable=${it.editableFields}, " +
                                "clickable=${it.clickableNodes}, viewIds=${it.exposesViewIds}, sensitive=${it.sensitiveScreen}",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    if (snapshots.isNotEmpty()) OutlinedButton(onClick = vm::clearProbe) { Text(stringResource(R.string.diag_clear)) }
                }
            }
        }
        // Results
        items(state.items) { item -> DiagRow(item, onLaunch = vm::launchProvider) }
        if (state.log.isNotEmpty()) {
            item { Text(stringResource(R.string.diag_events), style = MaterialTheme.typography.titleMedium) }
            items(state.log) { Text(it, style = MaterialTheme.typography.bodySmall) }
        }
        item { Spacer(Modifier.padding(24.dp)) }
    }
}

@Composable
private fun DiagRow(item: DiagItem, onLaunch: (String) -> Unit) {
    val desc = "${item.section}: ${item.name}: ${item.value}"
    Row(Modifier.fillMaxWidth().semantics(mergeDescendants = true) { contentDescription = desc }, verticalAlignment = Alignment.CenterVertically) {
        Icon(
            when (item.ok) { true -> Icons.Filled.CheckCircle; false -> Icons.Filled.Error; null -> Icons.Filled.Info },
            contentDescription = null,
            tint = when (item.ok) {
                true -> MaterialTheme.colorScheme.primary
                false -> MaterialTheme.colorScheme.error
                null -> MaterialTheme.colorScheme.outline
            },
        )
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text("${item.section} · ${item.name}", style = MaterialTheme.typography.labelMedium)
            Text(item.value, style = MaterialTheme.typography.bodyMedium)
        }
        val pkg = PROVIDER_CANDIDATES.firstOrNull { item.name == "${it.label}: launcher intent" }?.packageName
        if (pkg != null && item.ok == true) {
            OutlinedButton(onClick = { onLaunch(pkg) }) { Text(stringResource(R.string.diag_launch)) }
        }
    }
}
