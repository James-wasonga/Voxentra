package com.voxentra.feature.assistant

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Hearing
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Translate
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.voxentra.core.model.DraftField
import com.voxentra.core.model.LanguagePreference
import com.voxentra.core.model.OperatingMode
import com.voxentra.core.model.PaymentType
import com.voxentra.core.model.ResolvedRecipient
import com.voxentra.core.model.TransactionDraft
import com.voxentra.core.ui.MicButton
import com.voxentra.core.ui.MicVisualState
import com.voxentra.core.ui.ModeBanner

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AssistantScreen(
    onOpenReview: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenHistory: () -> Unit,
    onOpenAccessibility: () -> Unit = onOpenSettings,
    vm: AssistantViewModel = hiltViewModel(),
) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    val wakeRunning by vm.wakeRunning.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var micDenied by rememberSaveable { mutableStateOf(false) }
    val micLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        micDenied = !ok
        if (ok) vm.mic()
    }
    fun onMic() {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) vm.mic()
        else micLauncher.launch(Manifest.permission.RECORD_AUDIO)
    }

    LaunchedEffect(ui.reviewRequested) { if (ui.reviewRequested) onOpenReview() }
    // Something in progress (a request, a result, a question): Back starts over instead of leaving.
    val busy = ui.draft != null || ui.result != ResultKind.NONE || ui.expecting != com.voxentra.core.language.Expectation.NONE
    BackHandler(enabled = busy) { vm.startOver() }
    // Wake phrase: (re)start every time Voxentra comes to the front while it is enabled.
    LifecycleResumeEffect(settings.wakeWordEnabled, settings.language) {
        vm.startWakeIfEnabled(context)
        onPauseOrDispose { }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.as_title), fontWeight = FontWeight.SemiBold) },
                navigationIcon = {
                    if (busy) IconButton(onClick = vm::startOver) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.as_start_over)) }
                },
                actions = {
                    val langLabel = stringResource(
                        when (settings.language) {
                            LanguagePreference.ENGLISH -> R.string.as_lang_en
                            LanguagePreference.KISWAHILI -> R.string.as_lang_sw
                            LanguagePreference.AUTO -> R.string.as_lang_auto
                        },
                    )
                    val langDesc = stringResource(R.string.as_language) + ": " + langLabel
                    TextButton(onClick = { vm.cycleLanguage() }, modifier = Modifier.semantics { contentDescription = langDesc }) {
                        Icon(Icons.Filled.Translate, contentDescription = null)
                        Text(" $langLabel")
                    }
                    if (ui.chat.isNotEmpty()) IconButton(onClick = vm::clearChat) { Icon(Icons.Filled.DeleteSweep, stringResource(R.string.as_clear_chat)) }
                    IconButton(onClick = onOpenHistory) { Icon(Icons.Filled.History, stringResource(R.string.as_history)) }
                    IconButton(onClick = onOpenSettings) { Icon(Icons.Filled.Settings, stringResource(R.string.as_settings)) }
                },
            )
        },
    ) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).imePadding()) {
            ModeBanner(settings.operatingMode, stringResource(R.string.as_mode_sim), stringResource(R.string.as_mode_live))
            Text(
                stringResource(
                    when (vm.providerStatus()) {
                        ProviderStatus.SIMULATOR -> R.string.as_provider_sim
                        ProviderStatus.LIVE_ASSISTED -> R.string.as_provider_live_assist
                        ProviderStatus.LIVE_LAUNCH_AND_GUIDE -> R.string.as_provider_live_launch
                        ProviderStatus.LIVE_GUIDE_ONLY -> R.string.as_provider_live_guide
                    },
                ),
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
            )
            if (vm.assistNeedsAccessibility()) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.as_assist_off), Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.tertiary)
                    TextButton(onClick = onOpenAccessibility) { Text(stringResource(R.string.as_assist_turn_on)) }
                }
            }
            if (wakeRunning) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.Hearing, contentDescription = null, tint = MaterialTheme.colorScheme.secondary)
                    Text(stringResource(R.string.as_wake_running), Modifier.weight(1f).padding(start = 8.dp), style = MaterialTheme.typography.labelLarge)
                    TextButton(onClick = { vm.stopWake(context) }) { Text(stringResource(R.string.as_wake_stop)) }
                }
            }

            Conversation(ui, Modifier.weight(1f))

            ResultCard(ui.result, vm::reportLive, vm::finishResult)
            ui.draft?.takeIf { ui.result == ResultKind.NONE && ui.session.isPreHandoff }?.let { d ->
                DraftCard(d, live = settings.operatingMode == OperatingMode.LIVE_HANDOFF, onSend = vm::proceed, onDetails = onOpenReview, onCancel = vm::cancel)
            }

            if (micDenied) {
                Text(stringResource(R.string.as_mic_needed), color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(horizontal = 16.dp))
            }
            if (ui.partial.isNotBlank()) {
                Text(
                    "“${ui.partial}”",
                    style = MaterialTheme.typography.bodyLarge,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp).semantics { liveRegion = LiveRegionMode.Polite },
                )
            }
            Shortcuts(vm::type)
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                val (visual, label) = when (ui.mic) {
                    MicPhase.IDLE -> MicVisualState.IDLE to R.string.as_state_idle
                    MicPhase.LISTENING -> MicVisualState.LISTENING to R.string.as_state_listening
                    MicPhase.PROCESSING -> MicVisualState.PROCESSING to R.string.as_state_processing
                    MicPhase.SPEAKING -> MicVisualState.SPEAKING to R.string.as_state_speaking
                    MicPhase.PAUSED_SENSITIVE -> MicVisualState.PAUSED to R.string.as_state_paused
                }
                val stateText = stringResource(label)
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    MicButton(
                        state = visual, label = stringResource(R.string.as_mic_label), stateLabel = stateText,
                        onClick = ::onMic, enabled = ui.mic != MicPhase.PAUSED_SENSITIVE && ui.mic != MicPhase.PROCESSING,
                    )
                    Text(stateText, style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                }
            }
            TypeBar(onSend = vm::type)
        }
    }
}

@Composable
private fun Conversation(ui: AssistantUiState, modifier: Modifier) {
    val list = rememberLazyListState()
    LaunchedEffect(ui.chat.size) { if (ui.chat.isNotEmpty()) list.animateScrollToItem(ui.chat.size - 1) }
    LazyColumn(modifier.fillMaxWidth().padding(horizontal = 12.dp), state = list, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (ui.chat.isEmpty()) {
            item {
                Card(Modifier.fillMaxWidth().padding(top = 12.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)) {
                    Text(stringResource(R.string.as_greeting), Modifier.padding(16.dp), style = MaterialTheme.typography.bodyLarge)
                }
            }
        }
        items(ui.chat, key = { it.id }) { line -> Bubble(line) }
    }
}

@Composable
private fun Bubble(line: ChatLine) {
    val mine = line.role == ChatRole.USER
    val who = stringResource(if (mine) R.string.as_you else R.string.as_assistant)
    Row(Modifier.fillMaxWidth(), horizontalArrangement = if (mine) Arrangement.End else Arrangement.Start) {
        Column(
            Modifier.widthIn(max = 340.dp)
                .background(
                    when (line.role) {
                        ChatRole.USER -> MaterialTheme.colorScheme.primary
                        ChatRole.ASSISTANT -> MaterialTheme.colorScheme.surfaceContainerHigh
                        ChatRole.SYSTEM -> MaterialTheme.colorScheme.errorContainer
                    },
                    RoundedCornerShape(18.dp),
                )
                .padding(horizontal = 14.dp, vertical = 10.dp)
                .semantics(mergeDescendants = true) { contentDescription = "$who: ${line.text} ${line.steps.joinToString(" ")}" },
        ) {
            Text(
                line.text,
                color = if (mine) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
                style = MaterialTheme.typography.bodyLarge,
            )
            line.steps.forEachIndexed { i, s -> Text("${i + 1}. $s", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 4.dp)) }
        }
    }
}

@Composable
private fun Shortcuts(onCommand: (String) -> Unit) {
    val chips = listOf(
        R.string.as_chip_send to R.string.as_cmd_send,
        R.string.as_chip_till to R.string.as_cmd_till,
        R.string.as_chip_paybill to R.string.as_cmd_paybill,
        R.string.as_chip_airtime to R.string.as_cmd_airtime,
        R.string.as_chip_open to R.string.as_cmd_open,
        R.string.as_chip_help to R.string.as_cmd_help,
    )
    val resolved = chips.map { (l, c) -> stringResource(l) to stringResource(c) }
    LazyRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 12.dp)) {
        items(resolved) { (label, cmd) ->
            AssistChip(onClick = { onCommand(cmd) }, label = { Text(label) }, modifier = Modifier.heightIn(min = 48.dp))
        }
    }
}

@Composable
private fun TypeBar(onSend: (String) -> Unit) {
    var text by remember { mutableStateOf("") }
    Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(
            value = text, onValueChange = { text = it.take(200) },
            placeholder = { Text(stringResource(R.string.as_type_hint)) },
            singleLine = true, modifier = Modifier.weight(1f),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
            keyboardActions = KeyboardActions(onSend = { onSend(text); text = "" }),
        )
        IconButton(onClick = { onSend(text); text = "" }, enabled = text.isNotBlank()) {
            Icon(Icons.AutoMirrored.Filled.Send, stringResource(R.string.as_send))
        }
    }
}

@Composable
fun fieldName(f: DraftField) = stringResource(
    when (f) {
        DraftField.RECIPIENT -> R.string.as_field_recipient
        DraftField.AMOUNT -> R.string.as_field_amount
        DraftField.TILL -> R.string.as_field_till
        DraftField.BUSINESS_NUMBER -> R.string.as_field_business
        DraftField.ACCOUNT -> R.string.as_field_account
    },
)

@Composable
fun typeLabel(t: PaymentType) = stringResource(
    when (t) {
        PaymentType.SEND_MONEY -> R.string.as_chip_send
        PaymentType.BUY_GOODS -> R.string.as_chip_till
        PaymentType.PAYBILL -> R.string.as_chip_paybill
        PaymentType.AIRTIME -> R.string.as_chip_airtime
    },
)

@Composable
fun targetLabel(d: TransactionDraft): String = when (d.type) {
    PaymentType.SEND_MONEY, PaymentType.AIRTIME -> when (val r = d.recipient) {
        is ResolvedRecipient.Phone -> listOfNotNull(r.label, r.phone.masked()).joinToString(" · ")
        ResolvedRecipient.OwnNumber -> stringResource(R.string.as_own_number)
        null -> "—"
    }
    PaymentType.BUY_GOODS -> "Till ${d.till ?: "—"}"
    PaymentType.PAYBILL -> "PayBill ${d.businessNumber ?: "—"} · ${d.accountRef ?: "—"}"
}

@Composable
private fun DraftCard(d: TransactionDraft, live: Boolean, onSend: () -> Unit, onDetails: () -> Unit, onCancel: () -> Unit) {
    Card(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(stringResource(R.string.as_draft_title), style = MaterialTheme.typography.labelLarge, modifier = Modifier.semantics { heading() })
            Text("${typeLabel(d.type)} · ${d.amount?.display() ?: "—"}", style = MaterialTheme.typography.titleLarge)
            Text(targetLabel(d), style = MaterialTheme.typography.bodyLarge)
            if (!d.isComplete) {
                Text(stringResource(R.string.as_missing, d.missing.map { fieldName(it) }.joinToString(", ")), style = MaterialTheme.typography.bodyMedium)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 4.dp)) {
                Button(onClick = onSend, enabled = d.isComplete, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text(stringResource(if (live) R.string.as_send_live else R.string.as_send_sim))
                }
                TextButton(onClick = onDetails, enabled = d.isComplete, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.as_review)) }
                OutlinedButton(onClick = onCancel, modifier = Modifier.heightIn(min = 48.dp)) {
                    Icon(Icons.Filled.Close, contentDescription = null); Text(" " + stringResource(R.string.as_cancel))
                }
            }
        }
    }
}

@Composable
private fun ResultCard(kind: ResultKind, onReport: (Boolean) -> Unit, onDone: () -> Unit) {
    if (kind == ResultKind.NONE) return
    Card(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp).semantics { liveRegion = LiveRegionMode.Assertive },
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                stringResource(
                    when (kind) {
                        ResultKind.SIMULATED_APPROVED -> R.string.as_result_sim_ok
                        ResultKind.SIMULATED_DECLINED -> R.string.as_result_sim_no
                        ResultKind.LIVE_AWAITING_USER -> R.string.as_result_live_wait
                        ResultKind.LIVE_USER_REPORTED_DONE -> R.string.as_result_live_done
                        ResultKind.LIVE_NOT_COMPLETED -> R.string.as_result_live_not
                        ResultKind.FAILED, ResultKind.NONE -> R.string.as_result_failed
                    },
                ),
                style = MaterialTheme.typography.bodyLarge,
            )
            if (kind == ResultKind.LIVE_AWAITING_USER) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { onReport(true) }, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.as_result_saw_confirmation)) }
                    OutlinedButton(onClick = { onReport(false) }, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.as_result_not_done)) }
                }
            } else {
                Button(onClick = onDone, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.as_result_ok)) }
            }
        }
    }
}

