package com.voxentra.provider.mock

import com.voxentra.core.interaction.ActionOutcome
import com.voxentra.core.interaction.InteractionConsent
import com.voxentra.core.interaction.InteractionController
import com.voxentra.core.interaction.ProviderScreen
import com.voxentra.core.language.CommandParser
import com.voxentra.core.language.ConversationPlanner
import com.voxentra.core.language.DialogState
import com.voxentra.core.language.DraftFactory
import com.voxentra.core.model.NoContacts
import com.voxentra.core.model.OutcomeSource
import com.voxentra.core.model.PlannedAction
import com.voxentra.core.model.SessionState
import com.voxentra.core.model.TransactionDraft
import com.voxentra.core.security.HandoffDecision
import com.voxentra.core.security.TransactionSession
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Whole simulated journey on the JVM, wired like AssistantCoordinator:
 * text → parser → planner → session → review token → handoff → simulator → user taps → outcome.
 * SIMULATED: proves composition and safety ordering, not device behaviour.
 */
class EndToEndSimulationTest {
    private var now = 1_000L
    private val session = TransactionSession(clock = { now })
    private val parser = CommandParser()
    private val planner = ConversationPlanner(
        NoContacts,
        DraftFactory { t, p -> TransactionDraft(session.newDraftId(), 1, t, p, createdAtMillis = now, expiresAtMillis = now + 300_000) },
        providerId = { MockProviderAdapter.ID }, isSimulation = { true },
    )

    private fun adapter(scope: CoroutineScope): Pair<MockProviderAdapter, MockProviderEngine> {
        val engine = MockProviderEngine { "SIMREF" }
        val top = MutableStateFlow<String?>(null)
        return MockProviderAdapter("com.voxentra.app", scope, engine, top) { top.value = MockProviderAdapter.ACTIVITY_NAME; true } to engine
    }

    private suspend fun say(text: String, st: DialogState): DialogState {
        session.onListening(); session.onParsing()
        val plan = planner.handle(parser.parse(text, st.expecting), st)
        plan.state.draft?.let { if (plan.draftChanged || session.draft.value == null) session.putDraft(it) } ?: session.onListeningAborted()
        return plan.state.copy(draft = session.draft.value ?: plan.state.draft)
    }

    @Test fun `bilingual multi-turn request through to simulated authorization`() = runTest(UnconfinedTestDispatcher()) {
        val (a, engine) = adapter(backgroundScope)
        var st = say("nataka kutuma pesa", DialogState())
        assertFalse(session.draft.value?.isComplete ?: false)
        st = say("0712345678", st)
        st = say("elfu moja mia tano", st)
        val d = session.draft.value!!
        assertTrue("draft complete after 3 turns: ${d.missing}", d.isComplete)
        assertEquals(1500L, d.amount!!.wholeShillings)
        assertEquals("+254712345678", (d.recipient as com.voxentra.core.model.ResolvedRecipient.Phone).phone.e164)

        // Nothing has touched the provider before explicit review.
        assertEquals(MockScreen.HOME, engine.state.value.screen)

        val token = session.openReview()!!
        session.onDeviceAuthenticated(token)
        val decision = session.beginHandoff(token)
        assertTrue(decision is HandoffDecision.Allowed)

        val c = InteractionController(session, 2_000)
        val consent = InteractionConsent(false)
        assertEquals(ActionOutcome.Executed, c.execute(PlannedAction.NavigateTo(d.type), a, consent))
        assertEquals(ActionOutcome.Executed, c.execute(PlannedAction.PrepareFields(d.id, d.version), a, consent))
        session.onHandoffLaunched()
        assertEquals(SessionState.HANDOFF, session.state.value)
        assertEquals("1500", engine.state.value.fields[MockField.AMOUNT])

        // Voxentra cannot go further: only user taps advance the simulator.
        assertEquals(ProviderScreen.SEND_MONEY_FORM, a.screen.value.screen)
        assertTrue(engine.userSubmitForm())
        assertTrue(engine.userProceedToAuthorization())
        assertEquals(ProviderScreen.SENSITIVE_AUTHORIZATION, a.screen.value.screen)
        session.onAwaitingProvider()

        // During authorization the controller refuses everything.
        assertTrue(c.execute(PlannedAction.LaunchProvider, a, consent) is ActionOutcome.Refused)
        assertTrue(c.execute(PlannedAction.PrepareFields(d.id, d.version), a, consent) is ActionOutcome.Refused)

        assertTrue(engine.userAuthorize())
        session.onOutcome(OutcomeSource.SIMULATION)
        assertEquals("simulation is never VERIFIED", SessionState.UNKNOWN_RESULT, session.state.value)
        assertEquals(MockOutcome.APPROVED_SIMULATED, a.simulatedOutcome)

        // Replay of the consumed token is refused.
        assertTrue(session.beginHandoff(token) is HandoffDecision.Refused)
    }

    @Test fun `correction after review invalidates the token`() = runTest(UnconfinedTestDispatcher()) {
        var st = say("send 500 to 0712345678", DialogState())
        val t = session.openReview()!!
        now += 2_000
        st = say("no, make it 700", st)
        assertEquals(700L, session.draft.value!!.amount!!.wholeShillings)
        assertEquals(SessionState.DRAFT, session.state.value)
        val r = session.beginHandoff(t)
        assertTrue("old token refused after correction: $r", r is HandoffDecision.Refused)
        // A fresh review of the corrected draft works.
        now += 2_000
        val t2 = session.openReview()!!
        session.onDeviceAuthenticated(t2)
        assertTrue(session.beginHandoff(t2) is HandoffDecision.Allowed)
    }

    @Test fun `PIN mention never reaches a draft`() = runTest(UnconfinedTestDispatcher()) {
        say("my pin is 1234 send 500 to 0712345678", DialogState())
        assertNull(session.draft.value)
    }
}
