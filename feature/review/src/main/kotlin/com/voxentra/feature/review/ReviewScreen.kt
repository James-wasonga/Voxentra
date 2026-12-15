package com.voxentra.feature.review

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.voxentra.core.model.OperatingMode
import com.voxentra.core.model.PaymentType
import com.voxentra.core.model.ResolvedRecipient
import com.voxentra.core.ui.ModeBanner
import com.voxentra.feature.assistant.R as AR
import com.voxentra.feature.assistant.targetLabel
import com.voxentra.feature.assistant.typeLabel
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReviewScreen(onClose: () -> Unit, vm: ReviewViewModel = hiltViewModel()) {
    val st by vm.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    SecureWindow()

    LaunchedEffect(Unit) { vm.open() }
    LaunchedEffect(st.closed) { if (st.closed) onClose() }
    DisposableEffect(Unit) { onDispose { vm.dismissed() } }

    val unlockTitle = stringResource(R.string.rv_unlock_title)
    val unlockSubtitle = stringResource(R.string.rv_unlock_subtitle)

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.rv_title)) },
                navigationIcon = { IconButton(onClick = onClose) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.rv_back)) } },
            )
        },
    ) { pad ->
        val d = st.draft ?: return@Scaffold
        val sim = st.mode == OperatingMode.MOCK
        Column(
            Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            ModeBanner(st.mode, stringResource(AR.string.as_mode_sim), stringResource(AR.string.as_mode_live))
            Card(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
                Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Field(stringResource(R.string.rv_type), typeLabel(d.type))
                    Field(stringResource(R.string.rv_amount), d.amount?.display() ?: "—", big = true)
                    when (d.type) {
                        PaymentType.SEND_MONEY, PaymentType.AIRTIME -> Field(stringResource(R.string.rv_to), targetLabel(d))
                        PaymentType.BUY_GOODS -> Field(stringResource(R.string.rv_till), d.till ?: "—")
                        PaymentType.PAYBILL -> {
                            Field(stringResource(R.string.rv_business), d.businessNumber ?: "—")
                            Field(stringResource(R.string.rv_account), d.accountRef ?: "—")
                        }
                    }
                    Field(stringResource(R.string.rv_provider), stringResource(if (sim) R.string.rv_provider_sim else R.string.rv_provider_live))
                    if ((d.recipient as? ResolvedRecipient.Phone)?.fromContacts == true) {
                        Text(stringResource(R.string.rv_contact_note), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.tertiary)
                    }
                }
            }
            Notice(Icons.Filled.Shield, stringResource(R.string.rv_pin_notice))
            Notice(Icons.Filled.CheckCircle, stringResource(if (sim) R.string.rv_sim_notice else R.string.rv_live_notice))

            OutlinedButton(onClick = vm::readAloud, modifier = Modifier.padding(horizontal = 16.dp).heightIn(min = 48.dp)) {
                Icon(Icons.AutoMirrored.Filled.VolumeUp, null); Text("  " + stringResource(R.string.rv_read_aloud))
            }
            HorizontalDivider(Modifier.padding(horizontal = 16.dp))

            if (st.authRequired) {
                Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (st.authenticated) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Filled.CheckCircle, null, tint = MaterialTheme.colorScheme.primary)
                            Text("  " + stringResource(R.string.rv_unlocked), style = MaterialTheme.typography.titleSmall)
                        }
                    } else {
                        Button(
                            onClick = {
                                val act = context.findActivity() as? FragmentActivity ?: return@Button
                                scope.launch { vm.authenticate(DeviceAuthenticator(act), unlockTitle, unlockSubtitle) }
                            },
                            modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
                        ) { Icon(Icons.Filled.Lock, null); Text("  " + stringResource(R.string.rv_unlock)) }
                    }
                    Text(stringResource(R.string.rv_unlock_note), style = MaterialTheme.typography.bodySmall)
                    if (st.noDeviceLock) Text(stringResource(R.string.rv_no_lock), color = MaterialTheme.colorScheme.error)
                }
            }

            st.message?.let { m ->
                Text(
                    when (m) {
                        ReviewMessage.Expired -> stringResource(R.string.rv_expired)
                        ReviewMessage.AuthRequired -> stringResource(R.string.rv_auth_required)
                        is ReviewMessage.Refused -> stringResource(R.string.rv_refused, m.code)
                    },
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(horizontal = 16.dp).semantics { liveRegion = LiveRegionMode.Assertive },
                )
            }

            if (!st.authRequired || st.authenticated) {
                Button(
                    onClick = { vm.handoff(acknowledgeDuplicate = false) },
                    enabled = !st.busy,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).heightIn(min = 60.dp),
                ) { Text(stringResource(if (sim) R.string.rv_continue_sim else R.string.rv_continue_live), style = MaterialTheme.typography.titleMedium) }
            }
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedButton(onClick = onClose, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) { Text(stringResource(R.string.rv_edit)) }
                TextButton(onClick = vm::cancel, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) { Text(stringResource(R.string.rv_cancel)) }
            }
            Text(
                stringResource(R.string.rv_expires, st.secondsLeft),
                style = MaterialTheme.typography.labelSmall,
                modifier = Modifier.padding(16.dp),
            )
        }

        if (st.askDuplicate) {
            AlertDialog(
                onDismissRequest = vm::dismissDuplicate,
                title = { Text(stringResource(R.string.rv_dup_title)) },
                text = { Text(stringResource(R.string.rv_dup_body)) },
                confirmButton = { TextButton(onClick = { vm.handoff(acknowledgeDuplicate = true) }) { Text(stringResource(R.string.rv_dup_yes)) } },
                dismissButton = { TextButton(onClick = vm::dismissDuplicate) { Text(stringResource(R.string.rv_dup_no)) } },
            )
        }
    }
}

@Composable
private fun Field(label: String, value: String, big: Boolean = false) {
    Column(Modifier.semantics(mergeDescendants = true) {}) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(
            value,
            style = if (big) MaterialTheme.typography.headlineMedium else MaterialTheme.typography.titleMedium,
            fontWeight = if (big) FontWeight.Bold else FontWeight.Medium,
            modifier = if (big) Modifier.semantics { heading() } else Modifier,
        )
    }
}

@Composable
private fun Notice(icon: androidx.compose.ui.graphics.vector.ImageVector, text: String) {
    Card(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
    ) {
        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.Top) {
            Icon(icon, null, tint = MaterialTheme.colorScheme.primary)
            Text(text, Modifier.padding(start = 10.dp), style = MaterialTheme.typography.bodyMedium)
        }
    }
}
