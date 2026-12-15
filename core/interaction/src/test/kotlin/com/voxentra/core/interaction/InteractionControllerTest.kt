package com.voxentra.core.interaction

import com.voxentra.core.model.CapabilityEvidence
import com.voxentra.core.model.CapabilityLevel
import com.voxentra.core.model.EvidenceSource
import com.voxentra.core.model.GuidanceTopic
import com.voxentra.core.model.Money
import com.voxentra.core.model.PaymentType
import com.voxentra.core.model.PhoneNumber
import com.voxentra.core.model.PlannedAction
import com.voxentra.core.model.ProviderCapabilities
import com.voxentra.core.model.Reply
import com.voxentra.core.model.ResolvedRecipient
import com.voxentra.core.model.TransactionDraft
import com.voxentra.core.security.TransactionSession
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class InteractionControllerTest {

    private val ev = CapabilityEvidence(EvidenceSource.SIMULATION, "test", "2026-12-15")

    private inner class FakeAdapter(
        levels: Set<CapabilityLevel>,
        override val isSimulation: Boolean = true,
        start: ProviderScreen = ProviderScreen.HOME,
    ) : ProviderAdapter {
        override val id = "fake"
        override val packageNames = setOf("com.fake")
        private val caps = ProviderCapabilities(id, levels.associateWith { ev })
        val ctx = MutableStateFlow(ScreenContext(id, start, "com.fake", 0, observable = true))
        override val screen: StateFlow<ScreenContext> = ctx
        var navigatedTo: ProviderScreen? = null
        var screenAfterNavigate: ProviderScreen? = null
        var prepared: TransactionDraft? = null
        var stopped = 0
        var screenDuringPrepare: ProviderScreen? = null

        override fun capabilities() = caps
        override suspend fun launch(): AdapterResult { set(ProviderScreen.HOME); return AdapterResult.Done }
        override suspend fun navigate(type: PaymentType): AdapterResult {
            navigatedTo = type.formScreen(); set(screenAfterNavigate ?: type.formScreen()); return AdapterResult.Done
        }
        override suspend fun prepare(draft: TransactionDraft): AdapterResult {
            prepared = draft; screenDuringPrepare?.let(::set); return AdapterResult.Done
        }
        override fun guidance(topic: GuidanceTopic, draft: TransactionDraft?) = listOf(Reply("step $topic", "hatua $topic"))
        override fun safeStop() { stopped++ }
        fun set(s: ProviderScreen, pkg: String? = "com.fake") { ctx.value = ctx.value.copy(screen = s, foregroundPackage = pkg, revision = ctx.value.revision + 1) }
    }

    private val all = CapabilityLevel.entries.filter { it != CapabilityLevel.UNSUPPORTED }.toSet()

    private fun sessionWithDraft(): Pair<TransactionSession, TransactionDraft> {
        val s = TransactionSession(clock = { 1000 })
        val d = s.putDraft(
            TransactionDraft(
                "d1", 1, PaymentType.SEND_MONEY, "fake", ResolvedRecipient.Phone(PhoneNumber("+254712345678"), null, false),
                Money.shillings(500), createdAtMillis = 0, expiresAtMillis = 100_000,
            ),
        )
        return s to d
    }

    private val consent = InteractionConsent(assistedInteraction = true)

    @Test fun `full capability mock navigates and prepares`() = runTest {
        val (s, d) = sessionWithDraft()
        val a = FakeAdapter(all)
        val c = InteractionController(s)
        assertEquals(ActionOutcome.Executed, c.execute(PlannedAction.NavigateTo(PaymentType.SEND_MONEY), a, consent))
        assertEquals(ActionOutcome.Executed, c.execute(PlannedAction.PrepareFields(d.id, d.version), a, consent))
        assertEquals(d, a.prepared)
    }

    @Test fun `launch-only provider gets guided handoff for navigation and preparation`() = runTest {
        val (s, d) = sessionWithDraft()
        val a = FakeAdapter(setOf(CapabilityLevel.SUPPORTED_LAUNCH, CapabilityLevel.GUIDED_HANDOFF), isSimulation = false)
        val c = InteractionController(s)
        val nav = c.execute(PlannedAction.NavigateTo(PaymentType.SEND_MONEY), a, consent)
        assertTrue(nav is ActionOutcome.Guided)
        assertEquals(null, a.navigatedTo)
        val prep = c.execute(PlannedAction.PrepareFields(d.id, d.version), a, consent)
        assertTrue(prep is ActionOutcome.Guided)
        assertEquals(null, a.prepared)
    }

    @Test fun `no capability means not even launch`() = runTest {
        val (s, _) = sessionWithDraft()
        val a = FakeAdapter(emptySet(), isSimulation = false)
        assertTrue(InteractionController(s).execute(PlannedAction.LaunchProvider, a, consent) is ActionOutcome.Guided)
    }

    @Test fun `live adapter without consent is refused even when capable`() = runTest {
        val (s, _) = sessionWithDraft()
        val a = FakeAdapter(all, isSimulation = false)
        val r = InteractionController(s).execute(PlannedAction.NavigateTo(PaymentType.SEND_MONEY), a, InteractionConsent(false))
        assertEquals(ActionOutcome.Refused(FailureReason.NO_CONSENT), r)
    }

    @Test fun `stale draft version is refused`() = runTest {
        val (s, d) = sessionWithDraft()
        s.putDraft(d.copy(amount = Money.shillings(900)))
        val a = FakeAdapter(all, start = ProviderScreen.SEND_MONEY_FORM)
        val r = InteractionController(s).execute(PlannedAction.PrepareFields(d.id, d.version), a, consent)
        assertEquals(ActionOutcome.Refused(FailureReason.STALE_DRAFT), r)
        assertEquals(null, a.prepared)
    }

    @Test fun `unexpected screen after navigation stops`() = runTest {
        val (s, _) = sessionWithDraft()
        val a = FakeAdapter(all).apply { screenAfterNavigate = ProviderScreen.UNKNOWN }
        val r = InteractionController(s).execute(PlannedAction.NavigateTo(PaymentType.SEND_MONEY), a, consent)
        assertEquals(ActionOutcome.Stopped(FailureReason.UNEXPECTED_SCREEN), r)
        assertEquals(1, a.stopped)
    }

    @Test fun `sensitive screen stops preparation`() = runTest {
        val (s, d) = sessionWithDraft()
        val a = FakeAdapter(all, start = ProviderScreen.SEND_MONEY_FORM).apply { screenDuringPrepare = ProviderScreen.SENSITIVE_AUTHORIZATION }
        val r = InteractionController(s).execute(PlannedAction.PrepareFields(d.id, d.version), a, consent)
        assertEquals(ActionOutcome.Stopped(FailureReason.SENSITIVE_SCREEN), r)
    }

    @Test fun `preparing on the wrong screen is refused before acting`() = runTest {
        val (s, d) = sessionWithDraft()
        val a = FakeAdapter(all, start = ProviderScreen.CONFIRMATION)
        val r = InteractionController(s).execute(PlannedAction.PrepareFields(d.id, d.version), a, consent)
        assertEquals(ActionOutcome.Stopped(FailureReason.UNEXPECTED_SCREEN), r)
        assertEquals(null, a.prepared)
    }

    @Test fun `app switch to another package stops`() = runTest {
        val (s, d) = sessionWithDraft()
        val a = FakeAdapter(all, start = ProviderScreen.SEND_MONEY_FORM)
        a.set(ProviderScreen.SEND_MONEY_FORM, pkg = "com.evil.spoof")
        val r = InteractionController(s).execute(PlannedAction.PrepareFields(d.id, d.version), a, consent)
        assertEquals(ActionOutcome.Stopped(FailureReason.WRONG_PACKAGE), r)
    }

    @Test fun `provider not visible is reported as app switch during preparation`() = runTest {
        val (s, d) = sessionWithDraft()
        val a = FakeAdapter(all, start = ProviderScreen.NOT_VISIBLE)
        val r = InteractionController(s).execute(PlannedAction.PrepareFields(d.id, d.version), a, consent)
        assertEquals(ActionOutcome.Stopped(FailureReason.APP_SWITCHED), r)
    }

    @Test fun `navigation launches a hidden provider first`() = runTest {
        val (s, _) = sessionWithDraft()
        val a = FakeAdapter(all, start = ProviderScreen.NOT_VISIBLE)
        val r = InteractionController(s).execute(PlannedAction.NavigateTo(PaymentType.AIRTIME), a, consent)
        assertEquals(ActionOutcome.Executed, r)
        assertEquals(ProviderScreen.AIRTIME_FORM, a.ctx.value.screen)
    }

    @Test fun `preparation is allowed in PREPARING after a verified review`() = runTest {
        val (s, d) = sessionWithDraft()
        s.beginHandoff(s.openReview()!!)
        val a = FakeAdapter(all, start = ProviderScreen.SEND_MONEY_FORM)
        assertEquals(ActionOutcome.Executed, InteractionController(s).execute(PlannedAction.PrepareFields(d.id, d.version), a, consent))
    }

    @Test fun `nothing can be prepared after handoff`() = runTest {
        val (s, d) = sessionWithDraft()
        val t = s.openReview()!!
        s.beginHandoff(t)
        s.onHandoffLaunched()
        val a = FakeAdapter(all, start = ProviderScreen.SEND_MONEY_FORM)
        val r = InteractionController(s).execute(PlannedAction.PrepareFields(d.id, d.version), a, consent)
        assertEquals(ActionOutcome.Refused(FailureReason.STALE_DRAFT), r)
    }

    @Test fun `cancel stops the adapter`() = runTest {
        val (s, _) = sessionWithDraft()
        val a = FakeAdapter(all)
        InteractionController(s).execute(PlannedAction.CancelSession, a, consent)
        assertEquals(1, a.stopped)
    }
}
