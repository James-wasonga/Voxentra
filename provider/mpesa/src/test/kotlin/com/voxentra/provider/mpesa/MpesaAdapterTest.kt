package com.voxentra.provider.mpesa

import com.voxentra.core.interaction.AdapterResult
import com.voxentra.core.interaction.ExternalWindowSignal
import com.voxentra.core.interaction.ProviderScreen
import com.voxentra.core.model.CapabilityLevel
import com.voxentra.core.model.GuidanceTopic
import com.voxentra.core.model.Money
import com.voxentra.core.model.PaymentType
import com.voxentra.core.model.PhoneNumber
import com.voxentra.core.model.ResolvedRecipient
import com.voxentra.core.model.TransactionDraft
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MpesaAdapterTest {
    private class Ops(var installed: Set<String> = emptySet(), var launcher: Boolean = true) : PackageOps {
        val launched = mutableListOf<String>()
        override fun isInstalled(pkg: String) = pkg in installed
        override fun hasLauncher(pkg: String) = launcher && pkg in installed
        override fun launch(pkg: String, freshTask: Boolean): AdapterResult { launched += pkg; return AdapterResult.Done }
        var trustValue: PackageTrust? = PackageTrust("com.android.vending", false, "aa11")
        override fun trust(pkg: String) = trustValue
    }

    private val draft = TransactionDraft(
        "d", 1, PaymentType.SEND_MONEY, "mpesa-app", ResolvedRecipient.Phone(PhoneNumber("+254712345678"), "Brian", true),
        Money.shillings(500), createdAtMillis = 0, expiresAtMillis = 1,
    )

    @Test fun `not installed means guided handoff only`() = runTest(UnconfinedTestDispatcher()) {
        val a = MpesaAdapter(MpesaInterface.APP, Ops(), MutableStateFlow(ExternalWindowSignal(null, false, 0)), backgroundScope)
        val c = a.capabilities()
        assertTrue(c.allows(CapabilityLevel.GUIDED_HANDOFF))
        assertFalse(c.allows(CapabilityLevel.SUPPORTED_LAUNCH))
        assertTrue(a.launch() is AdapterResult.Failed)
    }

    @Test fun `installed with launcher grants launch but never navigation or field preparation`() = runTest(UnconfinedTestDispatcher()) {
        val ops = Ops(setOf("com.safaricom.mpesa.lifestyle"))
        val a = MpesaAdapter(MpesaInterface.APP, ops, MutableStateFlow(ExternalWindowSignal(null, false, 0)), backgroundScope)
        val c = a.capabilities()
        assertTrue(c.allows(CapabilityLevel.SUPPORTED_LAUNCH))
        assertFalse(c.allows(CapabilityLevel.PERMITTED_ASSISTED_NAVIGATION))
        assertFalse(c.allows(CapabilityLevel.PERMITTED_FIELD_PREPARATION))
        assertEquals(AdapterResult.Done, a.launch())
        assertEquals(listOf("com.safaricom.mpesa.lifestyle"), ops.launched)
        assertTrue(a.navigate(PaymentType.SEND_MONEY) is AdapterResult.NotPermitted)
        assertTrue(a.prepare(draft) is AdapterResult.NotPermitted)
    }

    @Test fun `installed without launcher intent cannot launch`() = runTest(UnconfinedTestDispatcher()) {
        val a = MpesaAdapter(MpesaInterface.SIM_TOOLKIT, Ops(setOf("com.android.stk"), launcher = false), MutableStateFlow(ExternalWindowSignal(null, false, 0)), backgroundScope)
        assertFalse(a.capabilities().allows(CapabilityLevel.SUPPORTED_LAUNCH))
        assertTrue(a.launch() is AdapterResult.NotPermitted)
    }

    @Test fun `screen context marks sensitive and spoof packages`() = runTest(UnconfinedTestDispatcher()) {
        val sig = MutableStateFlow(ExternalWindowSignal(null, false, 0))
        val a = MpesaAdapter(MpesaInterface.APP, Ops(setOf("com.safaricom.mpesa.lifestyle")), sig, backgroundScope)
        assertEquals(ProviderScreen.NOT_VISIBLE, a.screen.value.screen)
        sig.value = ExternalWindowSignal("com.safaricom.mpesa.lifestyle", true, 5)
        assertEquals(ProviderScreen.SENSITIVE_AUTHORIZATION, a.screen.value.screen)
        sig.value = ExternalWindowSignal("com.fake.mpesa", false, 6)
        assertEquals(ProviderScreen.NOT_VISIBLE, a.screen.value.screen)
        assertFalse(a.screen.value.observable)
    }

    @Test fun `spoofed or debuggable packages cannot be launched`() = runTest(UnconfinedTestDispatcher()) {
        val sig = MutableStateFlow(ExternalWindowSignal(null, false, 0))
        val ops = Ops(setOf("com.safaricom.mpesa.lifestyle"))
        ops.trustValue = PackageTrust("com.example.sideloader", false, "bb22")
        val a = MpesaAdapter(MpesaInterface.APP, ops, sig, backgroundScope)
        assertFalse("unknown installer", a.capabilities().allows(CapabilityLevel.SUPPORTED_LAUNCH))
        assertTrue(a.launch() is AdapterResult.Failed)
        ops.trustValue = PackageTrust("com.android.vending", true, "aa11")
        assertFalse("debuggable", a.capabilities().allows(CapabilityLevel.SUPPORTED_LAUNCH))
        ops.trustValue = PackageTrust("com.android.vending", false, "cc33")
        val pinned = MpesaAdapter(MpesaInterface.APP, ops, sig, backgroundScope, pinnedSha256 = { "aa11" })
        assertFalse("pin mismatch beats store installer", pinned.capabilities().allows(CapabilityLevel.SUPPORTED_LAUNCH))
        ops.trustValue = PackageTrust("com.example.sideloader", false, "AA11")
        assertTrue("pin match", pinned.capabilities().allows(CapabilityLevel.SUPPORTED_LAUNCH))
        assertTrue(ops.launched.isEmpty())
    }

    @Test fun `guidance uses masked numbers and tells the user to enter the PIN in M-PESA only`() {
        val steps = MpesaGuidance.steps(MpesaInterface.APP, GuidanceTopic.SEND_MONEY, draft)
        val all = steps.joinToString(" ") { it.en + " " + it.sw }
        assertFalse(all.contains("712345678"))
        assertTrue(all.contains("ending 678"))
        assertTrue(steps.last().en.contains("enter your PIN in M-PESA yourself"))
    }
}
