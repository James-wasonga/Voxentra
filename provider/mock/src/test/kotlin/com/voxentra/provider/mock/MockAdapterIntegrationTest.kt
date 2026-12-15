package com.voxentra.provider.mock

import com.voxentra.core.interaction.ActionOutcome
import com.voxentra.core.interaction.InteractionConsent
import com.voxentra.core.interaction.InteractionController
import com.voxentra.core.interaction.ProviderScreen
import com.voxentra.core.model.Money
import com.voxentra.core.model.PaymentType
import com.voxentra.core.model.PhoneNumber
import com.voxentra.core.model.PlannedAction
import com.voxentra.core.model.ResolvedRecipient
import com.voxentra.core.model.TransactionDraft
import com.voxentra.core.security.TransactionSession
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/** Mock navigation end-to-end at JVM level: controller -> mock adapter -> simulator engine. */
class MockAdapterIntegrationTest {

    private fun setup(scope: kotlinx.coroutines.CoroutineScope): Triple<MockProviderAdapter, MockProviderEngine, MutableStateFlow<String?>> {
        val engine = MockProviderEngine { "SIM1" }
        val top = MutableStateFlow<String?>("MainActivity")
        val adapter = MockProviderAdapter("com.voxentra.app", scope, engine, top) { top.value = MockProviderAdapter.ACTIVITY_NAME; true }
        return Triple(adapter, engine, top)
    }

    private fun session(type: PaymentType, build: TransactionDraft.() -> TransactionDraft): Pair<TransactionSession, TransactionDraft> {
        val s = TransactionSession(clock = { 0 })
        val d = s.putDraft(TransactionDraft("d", 1, type, "mock", createdAtMillis = 0, expiresAtMillis = 60_000).build())
        return s to d
    }

    @Test fun `voice-driven send money fills the simulator but never submits`() = runTest(UnconfinedTestDispatcher()) {
        val (a, engine, _) = setup(backgroundScope)
        val (s, d) = session(PaymentType.SEND_MONEY) {
            copy(recipient = ResolvedRecipient.Phone(PhoneNumber("+254712345678"), "Brian", true), amount = Money.shillings(500))
        }
        val c = InteractionController(s, stepTimeoutMillis = 2_000)
        val consent = InteractionConsent(false) // simulation needs no accessibility consent
        assertEquals(ActionOutcome.Executed, c.execute(PlannedAction.NavigateTo(PaymentType.SEND_MONEY), a, consent))
        assertEquals(ActionOutcome.Executed, c.execute(PlannedAction.PrepareFields(d.id, d.version), a, consent))
        val st = engine.state.value
        assertEquals(MockScreen.SEND_MONEY, st.screen)
        assertEquals("0712345678", st.fields[MockField.PHONE])
        assertEquals("500", st.fields[MockField.AMOUNT])
        assertFalse("adapter never advances past the form", st.screen == MockScreen.CONFIRM)
    }

    @Test fun `paybill and airtime own number are prepared`() = runTest(UnconfinedTestDispatcher()) {
        val (a, engine, _) = setup(backgroundScope)
        val (s, d) = session(PaymentType.PAYBILL) { copy(businessNumber = "888880", accountRef = "TEST01", amount = Money.shillings(1000)) }
        val c = InteractionController(s, 2_000)
        c.execute(PlannedAction.NavigateTo(PaymentType.PAYBILL), a, InteractionConsent(false))
        assertEquals(ActionOutcome.Executed, c.execute(PlannedAction.PrepareFields(d.id, d.version), a, InteractionConsent(false)))
        assertEquals("TEST01", engine.state.value.fields[MockField.ACCOUNT])

        val (s2, d2) = session(PaymentType.AIRTIME) { copy(recipient = ResolvedRecipient.OwnNumber, amount = Money.shillings(100)) }
        val c2 = InteractionController(s2, 2_000)
        c2.execute(PlannedAction.NavigateTo(PaymentType.AIRTIME), a, InteractionConsent(false))
        c2.execute(PlannedAction.PrepareFields(d2.id, d2.version), a, InteractionConsent(false))
        assertEquals(MockProviderAdapter.OWN_NUMBER, engine.state.value.fields[MockField.PHONE])
    }

    @Test fun `switching away from the simulator stops preparation`() = runTest(UnconfinedTestDispatcher()) {
        val (a, _, top) = setup(backgroundScope)
        val (s, d) = session(PaymentType.BUY_GOODS) { copy(till = "123456", amount = Money.shillings(200)) }
        val c = InteractionController(s, 2_000)
        c.execute(PlannedAction.NavigateTo(PaymentType.BUY_GOODS), a, InteractionConsent(false))
        top.value = null // user switched to another app
        val r = c.execute(PlannedAction.PrepareFields(d.id, d.version), a, InteractionConsent(false))
        assertEquals(ActionOutcome.Stopped(com.voxentra.core.interaction.FailureReason.APP_SWITCHED), r)
    }

    @Test fun `authorization screen maps to sensitive`() {
        assertEquals(ProviderScreen.SENSITIVE_AUTHORIZATION, MockProviderAdapter.map(MockScreen.AUTHORIZATION))
        assertEquals(ProviderScreen.CONFIRMATION, MockProviderAdapter.map(MockScreen.CONFIRM))
    }
}
