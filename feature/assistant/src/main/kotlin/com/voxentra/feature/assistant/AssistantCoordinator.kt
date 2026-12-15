package com.voxentra.feature.assistant

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.core.content.ContextCompat
import com.voxentra.core.interaction.ActionOutcome
import com.voxentra.core.interaction.FailureReason
import com.voxentra.core.interaction.ForegroundTracker
import com.voxentra.core.interaction.InteractionConsent
import com.voxentra.core.interaction.InteractionController
import com.voxentra.core.interaction.ObservationGate
import com.voxentra.core.interaction.ProviderAdapter
import com.voxentra.core.interaction.ProviderScreen
import com.voxentra.core.interaction.guidanceTopic
import com.voxentra.core.language.CommandParser
import com.voxentra.core.language.ConversationPlanner
import com.voxentra.core.language.DialogState
import com.voxentra.core.language.DraftFactory
import com.voxentra.core.language.Expectation
import com.voxentra.core.model.AppSettings
import com.voxentra.core.model.Lang
import com.voxentra.core.model.LanguagePreference
import com.voxentra.core.model.OperatingMode
import com.voxentra.core.model.OutcomeSource
import com.voxentra.core.model.PlannedAction
import com.voxentra.core.model.Reply
import com.voxentra.core.model.SessionState
import com.voxentra.core.model.TransactionDraft
import com.voxentra.core.security.HandoffDecision
import com.voxentra.core.security.Redactor
import com.voxentra.core.security.ReviewToken
import com.voxentra.core.security.SessionPolicy
import com.voxentra.core.security.TransactionSession
import com.voxentra.core.storage.AndroidContactDirectory
import com.voxentra.core.storage.HistoryOutcome
import com.voxentra.core.storage.HistoryRepository
import com.voxentra.core.storage.SettingsRepository
import com.voxentra.core.voice.AlternativeSelector
import com.voxentra.core.voice.ListenRequest
import com.voxentra.core.voice.MicrophoneGate
import com.voxentra.core.voice.SpeechEngine
import com.voxentra.core.voice.SpeechError
import com.voxentra.core.voice.SpeechEvent
import com.voxentra.core.voice.VoiceFeedback
import com.voxentra.core.voice.WakeEvents
import com.voxentra.provider.mock.MockOutcome
import com.voxentra.provider.mock.MockProviderAdapter
import com.voxentra.provider.mpesa.MpesaAdapter
import com.voxentra.provider.mpesa.StkRunResult
import com.voxentra.provider.mpesa.StkStopReason
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.security.SecureRandom
import javax.inject.Inject
import javax.inject.Singleton

enum class MicPhase { IDLE, LISTENING, PROCESSING, SPEAKING, PAUSED_SENSITIVE }

enum class ChatRole { USER, ASSISTANT, SYSTEM }

data class ChatLine(val id: Long, val role: ChatRole, val text: String, val steps: List<String> = emptyList())

/** What the result screen should say after handoff. Never claims a real payment succeeded. */
enum class ResultKind { NONE, SIMULATED_APPROVED, SIMULATED_DECLINED, LIVE_AWAITING_USER, LIVE_USER_REPORTED_DONE, LIVE_NOT_COMPLETED, FAILED }

data class AssistantUiState(
    val mic: MicPhase = MicPhase.IDLE,
    val partial: String = "",
    val chat: List<ChatLine> = emptyList(),
    val mode: OperatingMode = OperatingMode.MOCK,
    val providerId: String = MockProviderAdapter.ID,
    val draft: TransactionDraft? = null,
    val session: SessionState = SessionState.IDLE,
    val expecting: Expectation = Expectation.NONE,
    val reviewRequested: Boolean = false,
    val result: ResultKind = ResultKind.NONE,
    val lastErrorKey: String? = null,
    val replyLang: Lang = Lang.EN,
)

/**
 * Runtime orchestrator: voice → parser → planner → session → controller → feedback.
 * Holds no secrets; transcripts are kept in memory only for the visible conversation.
 */
@Singleton
class AssistantCoordinator @Inject constructor(
    @ApplicationContext private val context: Context,
    private val settingsRepo: SettingsRepository,
    val session: TransactionSession,
    private val speech: SpeechEngine,
    private val voice: VoiceFeedback,
    private val contacts: AndroidContactDirectory,
    private val history: HistoryRepository,
    val providers: ProviderRegistry,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val parser = CommandParser()
    private val controller = InteractionController(session)
    private val turnLock = Mutex()
    private var listenJob: Job? = null
    private var lineId = 0L
    private var dialog = DialogState()
    private val random = SecureRandom()

    private val _ui = MutableStateFlow(AssistantUiState())
    val ui: StateFlow<AssistantUiState> = _ui.asStateFlow()

    @Volatile var settings: AppSettings = AppSettings()
        private set

    val adapter: ProviderAdapter get() = providers.active(settings.operatingMode)

    private val planner = ConversationPlanner(
        contacts,
        DraftFactory { type, providerId ->
            val now = System.currentTimeMillis()
            TransactionDraft(
                id = ByteArray(9).also(random::nextBytes).joinToString("") { "%02x".format(it) },
                version = 1, type = type, providerId = providerId,
                createdAtMillis = now, expiresAtMillis = now + session.policy.draftTtlMillis,
            )
        },
        providerId = { adapter.id },
        isSimulation = { adapter.isSimulation },
    )

    init {
        scope.launch {
            settingsRepo.migrate()
            settingsRepo.settings.collect { s ->
                val modeChanged = s.operatingMode != settings.operatingMode
                settings = s
                voice.rate = s.speechRate
                voice.enabled = s.spokenFeedback
                contacts.userEnabled = s.contactsEnabled
                session.policy = SessionPolicy(requireDeviceAuth = s.requireDeviceAuth)
                providers.assistConsent = s.accessibilityDisclosureAccepted
                providers.liveInterface = s.liveInterface
                if (modeChanged) cancel(silent = true) // never carry a draft across mock/live
                _ui.update { it.copy(mode = s.operatingMode, providerId = adapter.id) }
            }
        }
        scope.launch { session.state.collect { st -> _ui.update { it.copy(session = st) } } }
        scope.launch { session.draft.collect { d -> _ui.update { it.copy(draft = d) } } }
        scope.launch { WakeEvents.events.collect { m -> onWake(m.trailingCommand) } }
        scope.launch {
            ForegroundTracker.topActivity.collect { top ->
                // Voxentra is on screen again, so the user is no longer typing a PIN in M-PESA.
                if (top != null && top != MockProviderAdapter.ACTIVITY_NAME && _ui.value.mic == MicPhase.PAUSED_SENSITIVE && session.state.value != SessionState.PREPARING) exitSensitive()
            }
        }
        scope.launch { watchProviderScreens() }
        registerScreenOffReceiver()
    }

    // ------------------------------------------------------------------ voice input

    /** Push-to-talk toggle. */
    fun toggleListening() {
        if (_ui.value.mic == MicPhase.LISTENING) { speech.stop(); return }
        startListening()
    }

    fun startListening() {
        if (!MicrophoneGate.mayCapture) {
            _ui.update { it.copy(mic = MicPhase.PAUSED_SENSITIVE) }
            return
        }
        if (!speech.isAvailable) { system(Reply("No speech recognition service is available. You can type instead.", "Hakuna huduma ya kutambua sauti. Unaweza kuandika badala yake.")); return }
        voice.stop() // echo suppression: never listen while speaking
        listenJob?.cancel()
        listenJob = scope.launch {
            MicrophoneGate.setAssistantBusy(true)
            session.onListening()
            _ui.update { it.copy(mic = MicPhase.LISTENING, partial = "", lastErrorKey = null) }
            var finalText: com.voxentra.core.model.Transcript? = null
            var error: SpeechError? = null
            for (attempt in 0..2) {
                var ready = false
                error = null
                speech.listen(ListenRequest(settings.language)).collect { ev ->
                    when (ev) {
                        SpeechEvent.Ready, SpeechEvent.SpeechStarted -> ready = true
                        is SpeechEvent.Partial -> _ui.update { it.copy(partial = if (Redactor.mentionsSecret(ev.text)) "…" else ev.text) }
                        is SpeechEvent.Final -> finalText = ev.transcript
                        is SpeechEvent.Error -> error = ev.kind
                        else -> Unit
                    }
                }
                // The recogniser was still being released by the wake-phrase loop: retry quietly
                // instead of making the user tap twice.
                val transient = !ready && finalText == null && error in setOf(SpeechError.BUSY, SpeechError.OTHER, SpeechError.AUDIO)
                if (!transient) break
                kotlinx.coroutines.delay(300L * (attempt + 1))
            }
            _ui.update { it.copy(partial = "") }
            val t = finalText
            if (t == null) {
                session.onListeningAborted()
                MicrophoneGate.setAssistantBusy(false)
                _ui.update { it.copy(mic = MicPhase.IDLE, lastErrorKey = error?.name) }
                if (error == SpeechError.PERMISSION) system(Reply("Microphone permission is needed. You can allow it in Settings or type instead.", "Ruhusa ya maikrofoni inahitajika. Iruhusu kwenye Mipangilio au andika badala yake."))
                return@launch
            }
            session.onParsing()
            _ui.update { it.copy(mic = MicPhase.PROCESSING) }
            handleTranscript(t.text, t.alternatives, fromVoice = true)
        }
    }

    /** Typed input (text fallback, spec §7). */
    fun submitText(text: String) {
        if (text.isBlank()) return
        scope.launch { handleTranscript(text, emptyList(), fromVoice = false) }
    }

    private fun onWake(trailing: String) {
        if (!MicrophoneGate.mayCapture) return
        if (trailing.isNotBlank()) {
            scope.launch {
                MicrophoneGate.setAssistantBusy(true)
                handleTranscript(trailing, emptyList(), fromVoice = true)
            }
        } else {
            scope.launch {
                MicrophoneGate.setAssistantBusy(true)
                speakReply(Reply("Yes?", "Naam?"))
                startListening()
            }
        }
    }

    // ------------------------------------------------------------------ turn handling

    private suspend fun handleTranscript(text: String, alternatives: List<String>, fromVoice: Boolean) = turnLock.withLock {
        try {
            if (Redactor.mentionsSecret(text) || alternatives.any(Redactor::mentionsSecret)) {
                // Never display, store or process an utterance that mentions a secret.
                add(ChatRole.USER, "•••")
                session.onListeningAborted()
                respond(com.voxentra.core.language.Phrases.secret, emptyList())
                return@withLock
            }
            if (session.state.value == SessionState.PREPARING) {
                add(ChatRole.USER, text)
                respond(Reply("One moment — I'm still filling in M-PESA.", "Subiri kidogo — bado ninajaza M-PESA."), emptyList())
                return@withLock
            }
            closeFinishedHandoff()
            add(ChatRole.USER, text)
            val (_, cmd) = AlternativeSelector.select(
                com.voxentra.core.model.Transcript(text, "", null, alternatives), parser, dialog.expecting,
            )
            val plan = planner.handle(cmd, dialog.copy(lang = preferredLang(cmd.lang)))
            dialog = plan.state

            if (plan.cancelled) {
                cancel(silent = true)
                respond(plan.reply, emptyList())
                return@withLock
            }
            val pd = plan.state.draft
            if (pd != null && (plan.draftChanged || session.draft.value?.id != pd.id || session.draft.value?.fingerprint() != pd.fingerprint())) {
                val stored = session.putDraft(pd)
                dialog = dialog.copy(draft = stored)
                if (_ui.value.reviewRequested) _ui.update { it.copy(reviewRequested = false) } // stale review closes
            } else if (pd == null) {
                if (session.state.value == SessionState.LISTENING || session.state.value == SessionState.PARSING) session.onListeningAborted()
            } else {
                session.onListeningAborted()
            }

            if (plan.draftChanged) duplicatePending = false
            val guidance = mutableListOf<Reply>()
            var proceed = false
            for (action in plan.actions) {
                when (action) {
                    // Navigation/preparation of the provider happen only after the user said yes (handoff).
                    is PlannedAction.NavigateTo, is PlannedAction.PrepareFields -> Unit
                    PlannedAction.OpenReview -> {
                        if (session.draft.value?.isComplete == true) _ui.update { it.copy(reviewRequested = true) }
                    }
                    PlannedAction.Proceed -> proceed = session.draft.value?.isComplete == true
                    else -> when (val o = controller.execute(action, adapter, consent())) {
                        is ActionOutcome.Guided -> guidance += o.steps
                        is ActionOutcome.Refused -> guidance += failureReply(o.reason)
                        is ActionOutcome.Stopped -> guidance += failureReply(o.reason)
                        else -> Unit
                    }
                }
            }
            _ui.update { it.copy(expecting = dialog.expecting) }
            if (proceed) {
                // Go straight on; the handoff runs outside this turn's lock.
                scope.launch { proceedNow(fromVoice) }
                return@withLock
            }
            respond(plan.reply, guidance)
            // Sequential conversation: re-open the mic for the answer when we asked a question by voice.
            if (fromVoice && dialog.expecting != Expectation.NONE && !_ui.value.reviewRequested) {
                startListening()
                return@withLock
            }
        } finally {
            if (_ui.value.mic != MicPhase.LISTENING) {
                MicrophoneGate.setAssistantBusy(false)
                _ui.update { it.copy(mic = if (MicrophoneGate.mayCapture) MicPhase.IDLE else MicPhase.PAUSED_SENSITIVE) }
            }
        }
    }

    private fun preferredLang(detected: Lang): Lang = when (settings.language) {
        LanguagePreference.ENGLISH -> Lang.EN
        LanguagePreference.KISWAHILI -> Lang.SW
        LanguagePreference.AUTO -> if (detected == Lang.MIXED) dialog.lang else detected
    }

    private fun consent() = InteractionConsent(assistedInteraction = settings.accessibilityDisclosureAccepted)

    private suspend fun respond(reply: Reply, steps: List<Reply>) {
        val lang = dialog.lang
        _ui.update { it.copy(replyLang = lang) }
        add(ChatRole.ASSISTANT, reply.forLang(lang), steps.map { it.forLang(lang) })
        speakReply(Reply(reply.en + steps.joinToString("") { " " + it.en }, reply.sw + steps.joinToString("") { " " + it.sw }))
    }

    private suspend fun speakReply(r: Reply) {
        if (!settings.spokenFeedback || !MicrophoneGate.mayCapture) return
        _ui.update { it.copy(mic = MicPhase.SPEAKING) }
        voice.speak(r.forLang(dialog.lang), dialog.lang)
    }

    private fun add(role: ChatRole, text: String, steps: List<String> = emptyList()) =
        _ui.update { it.copy(chat = (it.chat + ChatLine(++lineId, role, text, steps)).takeLast(60)) }

    private fun system(r: Reply) = add(ChatRole.SYSTEM, r.forLang(dialog.lang))

    // ------------------------------------------------------------------ review & handoff

    /** Called when the review screen is shown; returns the one-time token bound to this draft version. */
    fun openReview(): ReviewToken? = session.openReview()

    fun reviewDismissed() = _ui.update { it.copy(reviewRequested = false) }

    fun onDeviceAuthenticated(t: ReviewToken): Boolean = session.onDeviceAuthenticated(t)

    /** Set when the last attempt was refused as a recent duplicate; the next "yes" acknowledges it. */
    @Volatile private var duplicatePending = false

    /** "Send with M-PESA" on the draft card, or a spoken "yes" after the read-back. */
    fun proceed() { scope.launch { proceedNow(fromVoice = false) } }

    private suspend fun proceedNow(fromVoice: Boolean) {
        val d = session.draft.value ?: return
        if (!d.isComplete) return
        if (session.policy.requireDeviceAuth) {
            // Optional extra check chosen by the user: the review screen asks for the phone lock,
            // then continues to M-PESA by itself.
            _ui.update { it.copy(reviewRequested = true) }
            return
        }
        val token = session.openReview() ?: run { system(failureReply(FailureReason.STALE_DRAFT)); return }
        when (val reason = handoff(token, acknowledgeDuplicate = duplicatePending)) {
            null -> duplicatePending = false
            HandoffDecision.Reason.DUPLICATE_RECENT -> {
                duplicatePending = true
                dialog = dialog.copy(expecting = Expectation.CONFIRMATION)
                _ui.update { it.copy(expecting = Expectation.CONFIRMATION) }
                respond(Reply(
                    "You already sent this same payment a few minutes ago. Say yes again if you really want to send it again, or say cancel.",
                    "Tayari ulituma malipo haya haya dakika chache zilizopita. Sema ndiyo tena kama kweli unataka kutuma tena, au sema acha.",
                ), emptyList())
                if (fromVoice) startListening()
            }
            HandoffDecision.Reason.DEBOUNCED, HandoffDecision.Reason.IN_PROGRESS -> Unit
            else -> system(failureReply(FailureReason.STALE_DRAFT))
        }
    }

    /** The single handoff (after "yes", or after the optional review screen). Returns the refusal reason, or null on success. */
    suspend fun handoff(token: ReviewToken, acknowledgeDuplicate: Boolean): HandoffDecision.Reason? {
        val a = adapter
        val decision = session.beginHandoff(token, acknowledgeDuplicate)
        if (decision is HandoffDecision.Refused) return decision.reason
        val draft = (decision as HandoffDecision.Allowed).draft
        _ui.update { it.copy(reviewRequested = false, result = ResultKind.NONE) }
        dialog = DialogState(lang = dialog.lang)
        voice.stop()

        if (a.isSimulation) {
            providers.mock.resetSimulator()
            simulatorSeen = false
            val nav = controller.execute(PlannedAction.NavigateTo(draft.type), a, consent())
            val prep = if (nav == ActionOutcome.Executed) controller.execute(PlannedAction.PrepareFields(draft.id, draft.version), a, consent()) else nav
            if (prep != ActionOutcome.Executed) {
                session.onHandoffFailed()
                _ui.update { it.copy(result = ResultKind.FAILED) }
                history.record(draft, "MOCK", HistoryOutcome.ERROR)
                system(failureReply(reasonOf(prep)))
                return null
            }
            session.onHandoffLaunched()
            history.record(draft, "MOCK", HistoryOutcome.HANDOFF_STARTED)
            // Simulator now shows the prepared form; the user taps Continue/Approve there themselves.
        } else if (a is MpesaAdapter && a.canAssist()) {
            assistInStk(a, draft)
        } else {
            val steps = a.guidance(draft.type.guidanceTopic(), draft)
            add(ChatRole.ASSISTANT, Reply("Opening M-PESA. Follow these steps:", "Ninafungua M-PESA. Fuata hatua hizi:").forLang(dialog.lang), steps.map { it.forLang(dialog.lang) })
            speakReply(Reply("Opening M-PESA. " + steps.joinToString(" ") { it.en }, "Ninafungua M-PESA. " + steps.joinToString(" ") { it.sw }))
            val launched = controller.execute(PlannedAction.LaunchProvider, a, consent())
            if (launched != ActionOutcome.Executed) {
                // Could not open: the user opens M-PESA manually with the same guidance; still a handoff.
                system(Reply("Please open M-PESA yourself and follow the steps above.", "Tafadhali fungua M-PESA wewe mwenyewe na ufuate hatua hapo juu."))
            }
            session.onHandoffLaunched()
            enterSensitive()
            session.onAwaitingProvider()
            _ui.update { it.copy(result = ResultKind.LIVE_AWAITING_USER) }
            history.record(draft, "LIVE", HistoryOutcome.HANDOFF_STARTED)
        }
        return null
    }

    /**
     * Live SIM Toolkit assistance: open the STK on a fresh menu, let the agent walk the menus and fill
     * the reviewed details, and stop at the PIN. The user enters the PIN and confirms in M-PESA.
     */
    private suspend fun assistInStk(a: MpesaAdapter, draft: TransactionDraft) {
        val lang = dialog.lang
        add(ChatRole.ASSISTANT, Reply("Opening M-PESA in SIM Toolkit and filling in the details…", "Ninafungua M-PESA kwenye SIM Toolkit na kujaza maelezo…").forLang(lang))
        ObservationGate.openGate()
        val launched = controller.execute(PlannedAction.LaunchProvider, a, consent())
        val result: StkRunResult = if (launched == ActionOutcome.Executed) {
            a.assist(draft) {
                val cur = session.draft.value
                cur != null && cur.id == draft.id && cur.version == draft.version && session.state.value == SessionState.PREPARING
            }
        } else {
            StkRunResult.Stopped(StkStopReason.APP_SWITCHED, emptyList())
        }
        ObservationGate.close()
        session.onHandoffLaunched()
        when (result) {
            is StkRunResult.ReachedPin -> {
                val r = Reply(
                    "Done. Check the details M-PESA shows, then enter your PIN in M-PESA yourself. I've stopped listening.",
                    "Tayari. Kagua maelezo ambayo M-PESA inaonyesha, kisha weka PIN yako ndani ya M-PESA wewe mwenyewe. Nimeacha kusikiliza.",
                )
                add(ChatRole.ASSISTANT, r.forLang(lang))
                speakReply(r)
                history.record(draft, "LIVE", HistoryOutcome.HANDOFF_STARTED)
            }
            is StkRunResult.Stopped -> {
                val remaining = a.guidance(draft.type.guidanceTopic(), draft)
                val why = stkStopReply(result.why)
                add(ChatRole.ASSISTANT, why.forLang(lang), remaining.map { it.forLang(lang) })
                speakReply(Reply(why.en + " " + remaining.joinToString(" ") { it.en }, why.sw + " " + remaining.joinToString(" ") { it.sw }))
                history.record(draft, "LIVE", HistoryOutcome.HANDOFF_STARTED)
            }
        }
        enterSensitive()
        session.onAwaitingProvider()
        _ui.update { it.copy(result = ResultKind.LIVE_AWAITING_USER) }
    }

    private fun stkStopReply(why: StkStopReason): Reply = when (why) {
        StkStopReason.AMBIGUOUS_SIM -> Reply("You have more than one Safaricom line. Pick the SIM yourself, then continue:", "Una laini zaidi ya moja za Safaricom. Chagua SIM wewe mwenyewe, kisha endelea:")
        StkStopReason.REPROMPT -> Reply("M-PESA asked for the same detail again, so it may have been rejected. Please check and continue yourself:", "M-PESA imeuliza maelezo yale yale tena, huenda yamekataliwa. Tafadhali kagua na uendelee mwenyewe:")
        StkStopReason.SERVICE_OFF -> Reply("I can't fill in M-PESA because Voxentra's accessibility service is off. Please continue yourself:", "Siwezi kujaza M-PESA kwa sababu huduma ya ufikivu ya Voxentra imezimwa. Tafadhali endelea mwenyewe:")
        StkStopReason.DRAFT_CHANGED -> Reply("The details changed, so I stopped. Please check M-PESA:", "Maelezo yamebadilika, kwa hiyo nimesimama. Tafadhali angalia M-PESA:")
        StkStopReason.UNSUPPORTED_AMOUNT -> Reply("M-PESA only takes whole shillings. Please continue yourself:", "M-PESA hupokea shilingi kamili tu. Tafadhali endelea mwenyewe:")
        else -> Reply("SIM Toolkit showed something I didn't expect, so I stopped. Please continue yourself:", "SIM Toolkit imeonyesha kitu nisichotarajia, kwa hiyo nimesimama. Tafadhali endelea mwenyewe:")
    }

    /** Live mode: the user explicitly reports what M-PESA showed. Never treated as verified. */
    fun reportLiveOutcome(done: Boolean) {
        val d = session.draft.value
        session.onOutcome(if (done) OutcomeSource.USER_REPORTED else OutcomeSource.NONE)
        exitSensitive()
        _ui.update { it.copy(result = if (done) ResultKind.LIVE_USER_REPORTED_DONE else ResultKind.LIVE_NOT_COMPLETED) }
        scope.launch { d?.let { history.record(it, "LIVE", HistoryOutcome.UNKNOWN_RESULT) } }
    }

    /**
     * A new request after a handoff: the previous one is over (the user either finished in M-PESA or
     * abandoned it). Close it as "not verified" and start clean, so nothing ever gets stuck.
     */
    private fun closeFinishedHandoff() {
        val st = session.state.value
        if (st.isPreHandoff && _ui.value.result == ResultKind.NONE) return
        if (st == SessionState.HANDOFF || st == SessionState.AWAITING_PROVIDER) session.onOutcome(OutcomeSource.NONE)
        exitSensitive()
        session.reset()
        dialog = DialogState(lang = dialog.lang)
        duplicatePending = false
        _ui.update { it.copy(result = ResultKind.NONE, expecting = Expectation.NONE, reviewRequested = false) }
    }

    /** "Start over" / back on the home screen: drop whatever is in progress and return to idle. */
    fun startOver() {
        if (session.state.value == SessionState.PREPARING) adapter.safeStop()
        if (session.state.value.isPreHandoff) cancel(silent = true) else closeFinishedHandoff()
        session.reset()
        listenJob?.cancel()
        speech.stop()
        voice.stop()
        MicrophoneGate.setAssistantBusy(false)
        _ui.update { it.copy(result = ResultKind.NONE, expecting = Expectation.NONE, reviewRequested = false, partial = "", mic = if (MicrophoneGate.mayCapture) MicPhase.IDLE else it.mic) }
    }

    fun finishResult() {
        exitSensitive()
        session.reset()
        dialog = DialogState(lang = dialog.lang)
        _ui.update { it.copy(result = ResultKind.NONE, expecting = Expectation.NONE) }
    }

    /** True once the simulator has been visible during the current handoff. */
    @Volatile private var simulatorSeen = false

    private suspend fun watchProviderScreens() {
        ui.map { it.mode }.distinctUntilChanged().collectLatest {
            val a = adapter
            a.screen.collect { ctx ->
                if (!a.isSimulation) return@collect
                val st = session.state.value
                if (st !in setOf(SessionState.PREPARING, SessionState.HANDOFF, SessionState.AWAITING_PROVIDER)) return@collect
                if (ctx.screen != ProviderScreen.NOT_VISIBLE) simulatorSeen = true
                if (st == SessionState.PREPARING) return@collect
                when (ctx.screen) {
                    ProviderScreen.SENSITIVE_AUTHORIZATION -> {
                        enterSensitive()
                        session.onAwaitingProvider()
                    }
                    ProviderScreen.RESULT -> {
                        val outcome = providers.mock.simulatedOutcome
                        val d = session.draft.value
                        session.onOutcome(OutcomeSource.SIMULATION)
                        exitSensitive()
                        val kind = if (outcome == MockOutcome.APPROVED_SIMULATED) ResultKind.SIMULATED_APPROVED else ResultKind.SIMULATED_DECLINED
                        _ui.update { it.copy(result = kind) }
                        d?.let { history.record(it, "MOCK", if (kind == ResultKind.SIMULATED_APPROVED) HistoryOutcome.SIMULATED_APPROVED else HistoryOutcome.SIMULATED_DECLINED) }
                    }
                    ProviderScreen.HOME, ProviderScreen.NOT_VISIBLE -> if (st == SessionState.AWAITING_PROVIDER || (ctx.screen == ProviderScreen.NOT_VISIBLE && simulatorSeen)) {
                        // Left the simulator flow without a result: not completed, nothing moved.
                        session.onOutcome(OutcomeSource.NONE)
                        exitSensitive()
                        _ui.update { it.copy(result = ResultKind.SIMULATED_DECLINED) }
                    }
                    else -> Unit
                }
            }
        }
    }

    /** Spec §2/§10: stop microphone and accessibility observation during sensitive authorization. */
    private fun enterSensitive() {
        listenJob?.cancel()
        speech.stop()
        MicrophoneGate.pauseForSensitive()
        ObservationGate.close()
        _ui.update { it.copy(mic = MicPhase.PAUSED_SENSITIVE) }
    }

    private fun exitSensitive() {
        MicrophoneGate.resumeAfterSensitive()
        _ui.update { it.copy(mic = MicPhase.IDLE) }
    }

    // ------------------------------------------------------------------ cancel / lifecycle

    fun cancel(silent: Boolean = false) {
        val d = session.draft.value
        val pre = session.state.value.isPreHandoff
        listenJob?.cancel()
        speech.stop()
        voice.stop()
        adapter.safeStop()
        session.cancel()
        duplicatePending = false
        dialog = DialogState(lang = dialog.lang)
        MicrophoneGate.setAssistantBusy(false)
        _ui.update { it.copy(reviewRequested = false, expecting = Expectation.NONE, mic = if (MicrophoneGate.mayCapture) MicPhase.IDLE else it.mic) }
        if (d != null && pre) scope.launch { history.record(d, settings.operatingMode.name, HistoryOutcome.CANCELLED) }
        if (!silent && !pre) system(Reply(
            "Voxentra stopped. If you already confirmed in M-PESA, that payment cannot be cancelled from here — check M-PESA.",
            "Voxentra imesimama. Kama ulishathibitisha ndani ya M-PESA, malipo hayo hayawezi kughairiwa hapa — angalia M-PESA.",
        ))
    }

    /** Speak arbitrary on-screen text (review read-aloud). Not spoken during sensitive authorization. */
    fun readAloud(r: Reply) { scope.launch { speakReply(r); if (_ui.value.mic == MicPhase.SPEAKING) _ui.update { it.copy(mic = MicPhase.IDLE) } } }

    fun clearConversation() = _ui.update { it.copy(chat = emptyList()) }

    /** Lost/locked device threat: discard any pre-handoff draft when the screen turns off. */
    private fun registerScreenOffReceiver() {
        val r = object : BroadcastReceiver() {
            override fun onReceive(c: Context?, i: Intent?) {
                if (session.state.value.isPreHandoff && session.draft.value != null) cancel(silent = true)
                listenJob?.cancel()
                speech.stop()
            }
        }
        ContextCompat.registerReceiver(context, r, IntentFilter(Intent.ACTION_SCREEN_OFF), ContextCompat.RECEIVER_NOT_EXPORTED)
    }

    // ------------------------------------------------------------------ helpers

    private fun reasonOf(o: ActionOutcome): FailureReason = when (o) {
        is ActionOutcome.Refused -> o.reason
        is ActionOutcome.Stopped -> o.reason
        else -> FailureReason.UNEXPECTED_SCREEN
    }

    fun failureReply(r: FailureReason): Reply = when (r) {
        FailureReason.NOT_INSTALLED -> Reply("I couldn't find the payment app on this phone.", "Sikupata programu ya malipo kwenye simu hii.")
        FailureReason.LAUNCH_BLOCKED -> Reply("Android didn't let me open it. Please open it yourself.", "Android haikuniruhusu kuifungua. Tafadhali ifungue wewe mwenyewe.")
        FailureReason.SENSITIVE_SCREEN -> Reply("A PIN or authorization screen is open, so I stopped.", "Skrini ya PIN au idhini iko wazi, kwa hiyo nimesimama.")
        FailureReason.APP_SWITCHED -> Reply("The app changed, so I stopped for safety.", "Programu imebadilika, kwa hiyo nimesimama kwa usalama.")
        FailureReason.WRONG_PACKAGE -> Reply("That app doesn't look like the genuine provider app, so I stopped.", "Programu hiyo haionekani kuwa halisi, kwa hiyo nimesimama.")
        FailureReason.STALE_DRAFT -> Reply("The details changed or expired. Please review again.", "Maelezo yamebadilika au muda umeisha. Tafadhali kagua tena.")
        FailureReason.NO_CONSENT -> Reply("Assisted interaction is off. I'll guide you instead.", "Usaidizi umezimwa. Nitakuongoza badala yake.")
        FailureReason.TIMEOUT -> Reply("That took too long, so I stopped.", "Imechukua muda mrefu, kwa hiyo nimesimama.")
        else -> Reply("The screen wasn't what I expected, so I stopped.", "Skrini haikuwa kama nilivyotarajia, kwa hiyo nimesimama.")
    }

    val isAppVisible: Boolean get() = ForegroundTracker.appVisible
}
