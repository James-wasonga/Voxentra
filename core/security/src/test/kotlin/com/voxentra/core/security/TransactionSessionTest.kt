package com.voxentra.core.security

import com.voxentra.core.model.Money
import com.voxentra.core.model.OutcomeSource
import com.voxentra.core.model.PaymentType
import com.voxentra.core.model.PhoneNumber
import com.voxentra.core.model.ResolvedRecipient
import com.voxentra.core.model.SessionState
import com.voxentra.core.model.TransactionDraft
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class TransactionSessionTest {
    private var now = 1_000_000L
    private lateinit var s: TransactionSession

    @Before fun setUp() {
        s = TransactionSession(clock = { now })
    }

    private fun draft(amount: Long = 500, id: String = "d1") = TransactionDraft(
        id = id, version = 0, type = PaymentType.SEND_MONEY, providerId = "mock",
        recipient = ResolvedRecipient.Phone(PhoneNumber("+254712345678"), "Brian", true),
        amount = Money.shillings(amount), createdAtMillis = now, expiresAtMillis = now + 300_000,
    )

    private fun reviewed(amount: Long = 500): ReviewToken {
        s.putDraft(draft(amount))
        return s.openReview()!!
    }

    @Test fun `happy path reaches unknown result without authoritative signal`() {
        val t = reviewed()
        assertEquals(SessionState.REVIEW, s.state.value)
        assertTrue(s.beginHandoff(t) is HandoffDecision.Allowed)
        s.onHandoffLaunched(); s.onAwaitingProvider()
        assertEquals(SessionState.AWAITING_PROVIDER, s.state.value)
        s.onOutcome(OutcomeSource.SIMULATION)
        assertEquals("simulation is never a verified result", SessionState.UNKNOWN_RESULT, s.state.value)
    }

    @Test fun `only provider authoritative outcome is verified`() {
        val t = reviewed()
        s.beginHandoff(t); s.onHandoffLaunched()
        s.onOutcome(OutcomeSource.PROVIDER_AUTHORITATIVE)
        assertEquals(SessionState.VERIFIED_RESULT, s.state.value)
    }

    @Test fun `incomplete draft cannot be reviewed`() {
        s.putDraft(draft().copy(amount = null))
        assertEquals(SessionState.CLARIFYING, s.state.value)
        assertNull(s.openReview())
    }

    @Test fun `correction bumps version and invalidates the review token`() {
        val t = reviewed(500)
        val d2 = s.putDraft(draft(300))
        assertEquals(2, d2.version)
        assertNull(s.currentToken())
        val r = s.beginHandoff(t)
        assertTrue(r is HandoffDecision.Refused)
    }

    @Test fun `identical re-put keeps the review`() {
        val t = reviewed(500)
        s.putDraft(draft(500))
        assertEquals(SessionState.REVIEW, s.state.value)
        assertTrue(s.beginHandoff(t) is HandoffDecision.Allowed)
    }

    @Test fun `token replay is refused`() {
        val t = reviewed()
        assertTrue(s.beginHandoff(t) is HandoffDecision.Allowed)
        s.onHandoffLaunched(); s.onOutcome(OutcomeSource.NONE)
        now += 5_000
        s.putDraft(draft(500, id = "d2")); s.openReview()
        val r = s.beginHandoff(t) as HandoffDecision.Refused
        assertEquals(HandoffDecision.Reason.TOKEN_ALREADY_USED, r.reason)
    }

    @Test fun `double tap is debounced and in-progress handoff blocks a second`() {
        val t = reviewed()
        assertTrue(s.beginHandoff(t) is HandoffDecision.Allowed)
        val r = s.beginHandoff(t) as HandoffDecision.Refused
        assertEquals(HandoffDecision.Reason.DEBOUNCED, r.reason)
        now += 2_000
        assertEquals(HandoffDecision.Reason.IN_PROGRESS, (s.beginHandoff(t) as HandoffDecision.Refused).reason)
    }

    @Test fun `duplicate content within window needs acknowledgement`() {
        val t1 = reviewed()
        s.beginHandoff(t1); s.onHandoffLaunched(); s.onOutcome(OutcomeSource.USER_REPORTED)
        now += 60_000
        s.putDraft(draft(500, id = "d9"))
        val t2 = s.openReview()!!
        assertEquals(HandoffDecision.Reason.DUPLICATE_RECENT, (s.beginHandoff(t2) as HandoffDecision.Refused).reason)
        now += 2_000
        assertTrue(s.beginHandoff(t2, acknowledgeDuplicate = true) is HandoffDecision.Allowed)
    }

    @Test fun `expired token and expired draft are refused`() {
        val t = reviewed()
        now += 3 * 60_000
        assertEquals(HandoffDecision.Reason.TOKEN_EXPIRED, (s.beginHandoff(t) as HandoffDecision.Refused).reason)
        now += 3 * 60_000
        assertTrue(s.isDraftExpired())
        assertNull(s.openReview())
    }

    @Test fun `device authentication required when policy says so and is bound to version`() {
        s.policy = SessionPolicy(requireDeviceAuth = true)
        val t = reviewed()
        assertEquals(HandoffDecision.Reason.AUTH_REQUIRED, (s.beginHandoff(t) as HandoffDecision.Refused).reason)
        now += 2_000
        assertTrue(s.onDeviceAuthenticated(t))
        assertEquals(SessionState.USER_AUTHENTICATED, s.state.value)
        assertTrue(s.beginHandoff(t) is HandoffDecision.Allowed)
    }

    @Test fun `authentication with a stale token fails`() {
        val t = reviewed(500)
        s.putDraft(draft(700))
        assertFalse(s.onDeviceAuthenticated(t))
    }

    @Test fun `cancel before handoff discards draft`() {
        reviewed()
        assertTrue(s.cancel())
        assertEquals(SessionState.CANCELLED, s.state.value)
        assertNull(s.draft.value)
    }

    @Test fun `cancel after handoff does not claim provider cancellation`() {
        val t = reviewed()
        s.beginHandoff(t); s.onHandoffLaunched(); s.onAwaitingProvider()
        assertFalse(s.cancel())
    }

    @Test fun `draft cannot be edited after handoff`() {
        val t = reviewed()
        s.beginHandoff(t)
        val failed = runCatching { s.putDraft(draft(900)) }.isFailure
        assertTrue(failed)
    }

    @Test fun `cancelled and error reachable from every pre-handoff state`() {
        for (st in SessionState.entries.filter { it.isPreHandoff }) {
            val x = TransactionSession(clock = { now })
            x.putDraft(draft()); if (st == SessionState.REVIEW) x.openReview()
            x.cancel(); assertEquals(SessionState.CANCELLED, x.state.value)
            x.putDraft(draft()); x.error(); assertEquals(SessionState.ERROR, x.state.value)
        }
    }

    @Test fun `listening during review returns to review on abort`() {
        val t = reviewed()
        s.onListening(); assertEquals(SessionState.LISTENING, s.state.value)
        s.onListeningAborted(); assertEquals(SessionState.REVIEW, s.state.value)
        assertNotNull(s.currentToken()); assertEquals(t, s.currentToken())
    }

    @Test fun `failed handoff releases mutex and allows a fresh review`() {
        val t = reviewed()
        s.beginHandoff(t); s.onHandoffFailed()
        assertEquals(SessionState.ERROR, s.state.value)
        now += 2_000
        s.putDraft(draft(500)) // same content, state recovers
        val t2 = s.openReview()!!
        assertTrue(s.beginHandoff(t2) is HandoffDecision.Allowed)
    }
}
