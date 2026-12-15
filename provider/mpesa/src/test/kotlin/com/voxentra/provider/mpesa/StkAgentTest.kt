package com.voxentra.provider.mpesa

import com.voxentra.core.interaction.automation.SnapshotResult
import com.voxentra.core.interaction.automation.UiDriver
import com.voxentra.core.interaction.automation.UiElement
import com.voxentra.core.interaction.automation.UiSnapshot
import com.voxentra.core.model.PaymentType
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The screens below mirror uiautomator captures of com.android.stk on a JamboPhone JP1 (Android 13)
 * with an Airtel SIM in slot 1 and a Safaricom SIM in slot 2 (2026-12-15). The amount, account and
 * PIN prompts were not captured (the walk stopped before any entry); their wording is assumed and
 * the agent stops on anything it does not recognise.
 */
class StkAgentTest {

    // ---------------------------------------------------------------- screen builders

    private fun menu(title: String, vararg items: String) = buildList {
        add(el(title, id = "com.android.stk:id/title_text"))
        add(el("", cls = "android.widget.ImageButton", clickable = true))
        items.forEach { add(el(it, id = "com.android.stk:id/text", inList = true)) }
    }

    private fun input(prompt: String, password: Boolean = false, max: Int = 13) = listOf(
        el("", cls = "android.widget.ImageButton", id = "com.android.stk:id/more", clickable = true),
        el(prompt, id = "com.android.stk:id/prompt"),
        el("", cls = "android.widget.EditText", id = "com.android.stk:id/in_text", editable = true, clickable = true, password = password),
        el("0/$max", id = "com.android.stk:id/textinput_counter"),
        el("CANCEL", cls = "android.widget.Button", id = "com.android.stk:id/button_cancel", clickable = true),
        el("OK", cls = "android.widget.Button", id = "com.android.stk:id/button_ok", clickable = true),
    )

    private fun el(text: String, cls: String = "android.widget.TextView", id: String? = null, editable: Boolean = false, clickable: Boolean = false, password: Boolean = false, inList: Boolean = false) =
        UiElement(0, text, id, cls, editable, password, clickable, inList)

    private val SIMS = menu("SIM Toolkit", "Airtel 1", "Safaricom 2")
    private val MPESA = menu("SIM Toolkit", "Send Money", "Withdraw Cash", "Buy Airtime", "Loans and Savings", "Lipa na M-PESA", "My Account")
    private val SEND_SUB = menu("SIM Toolkit", "Search SIM Contacts", "Enter phone no.")
    private val LIPA = menu("Lipa na M-PESA", "Pay Bill", "Buy Goods and Services", "Pochi La Biashara")
    private val PAYBILL_SUB = menu("SIM Toolkit", "Search SIM Contacts", "Enter business no.")
    private val AIRTIME = menu("Buy Airtime", "My Phone", "Other Phone")
    private val PIN = input("Enter PIN", password = true, max = 4)

    /** A tiny STK: clicks on labels and OK on prompts move between screens. */
    private class FakeStk(start: List<UiElement>, val clicks: Map<String, List<UiElement>>, val afterOk: Map<String, List<UiElement>>) : UiDriver {
        var screen: List<UiElement> = start
        var pkg = "com.android.stk"
        val clicked = mutableListOf<String>()
        val typed = mutableListOf<Pair<String, String>>()
        private var t = 0L
        override val connected = true

        override fun snapshot(allowedPackages: Set<String>): SnapshotResult {
            if (pkg !in allowedPackages) return SnapshotResult.OtherPackage(pkg)
            return SnapshotResult.Ok(UiSnapshot(pkg, screen.mapIndexed { i, e -> e.copy(ref = i) }, ++t))
        }

        override fun click(snapshot: UiSnapshot, element: UiElement): Boolean {
            assertFalse("never clicks a password field", element.password)
            clicked += element.text
            if (element.text == "OK") {
                val prompt = snapshot.elements.first { it.viewId?.endsWith("prompt") == true }.text
                screen = afterOk[prompt] ?: return false
            } else {
                screen = clicks[element.text] ?: return false
            }
            return true
        }

        override fun setText(snapshot: UiSnapshot, element: UiElement, value: String): Boolean {
            assertFalse("never types into a password field", element.password)
            typed += snapshot.elements.first { it.viewId?.endsWith("prompt") == true }.text to value
            return true
        }
    }

    private val pkgs = setOf("com.android.stk")
    private fun agent(d: FakeStk) = StkAutomation(d, pkgs, screenTimeoutMillis = 2_000, pollMillis = 10, settleMillis = 0)

    private fun goal(type: PaymentType, phone: String? = null, own: Boolean = false, till: String? = null, biz: String? = null, acc: String? = null, amount: Long = 1500) =
        StkGoal(type, phone, own, till, biz, acc, amount)

    // ---------------------------------------------------------------- flows

    @Test fun `send money walks SIM chooser and menus, fills phone and amount, stops at PIN`() = runTest {
        val stk = FakeStk(
            SIMS,
            clicks = mapOf("Safaricom 2" to MPESA, "Send Money" to SEND_SUB, "Enter phone no." to input("Enter phone no.")),
            afterOk = mapOf("Enter phone no." to input("Enter Amount"), "Enter Amount" to PIN),
        )
        val r = agent(stk).run(goal(PaymentType.SEND_MONEY, phone = "0712345678"), { true })
        assertTrue(r is StkRunResult.ReachedPin)
        assertEquals(listOf("Safaricom 2", "Send Money", "Enter phone no.", "OK", "OK"), stk.clicked)
        assertEquals(listOf("Enter phone no." to "0712345678", "Enter Amount" to "1500"), stk.typed)
    }

    @Test fun `pay bill fills business, account and amount`() = runTest {
        val stk = FakeStk(
            MPESA,
            clicks = mapOf("Lipa na M-PESA" to LIPA, "Pay Bill" to PAYBILL_SUB, "Enter business no." to input("Enter business no.", max = 20)),
            afterOk = mapOf("Enter business no." to input("Enter Account no."), "Enter Account no." to input("Enter Amount"), "Enter Amount" to PIN),
        )
        val r = agent(stk).run(goal(PaymentType.PAYBILL, biz = "888880", acc = "12345"), { true })
        assertTrue(r is StkRunResult.ReachedPin)
        assertEquals(listOf("888880", "12345", "1500"), stk.typed.map { it.second })
    }

    @Test fun `buy goods goes through Lipa na M-PESA to the till prompt`() = runTest {
        val stk = FakeStk(
            MPESA,
            clicks = mapOf("Lipa na M-PESA" to LIPA, "Buy Goods and Services" to input("Enter till no", max = 10)),
            afterOk = mapOf("Enter till no" to input("Enter Amount"), "Enter Amount" to PIN),
        )
        val r = agent(stk).run(goal(PaymentType.BUY_GOODS, till = "123456", amount = 200), { true })
        assertTrue(r is StkRunResult.ReachedPin)
        assertEquals(listOf("Enter till no" to "123456", "Enter Amount" to "200"), stk.typed)
    }

    @Test fun `airtime for my own number picks My Phone and fills only the amount`() = runTest {
        val stk = FakeStk(
            MPESA,
            clicks = mapOf("Buy Airtime" to AIRTIME, "My Phone" to input("Enter Amount")),
            afterOk = mapOf("Enter Amount" to PIN),
        )
        val r = agent(stk).run(goal(PaymentType.AIRTIME, own = true, amount = 50), { true })
        assertTrue(r is StkRunResult.ReachedPin)
        assertEquals(listOf("Buy Airtime", "My Phone", "OK"), stk.clicked)
        assertEquals(listOf("Enter Amount" to "50"), stk.typed)
    }

    // ---------------------------------------------------------------- safety stops

    @Test fun `a re-prompt for the same field stops instead of retrying`() = runTest {
        val stk = FakeStk(
            SEND_SUB,
            clicks = mapOf("Enter phone no." to input("Enter phone no.")),
            afterOk = mapOf("Enter phone no." to input("Enter phone no. ")), // asked again
        )
        val r = agent(stk).run(goal(PaymentType.SEND_MONEY, phone = "0712345678"), { true })
        assertEquals(StkStopReason.REPROMPT, (r as StkRunResult.Stopped).why)
        assertEquals(1, stk.typed.size)
    }

    @Test fun `an unknown dialog stops and nothing is pressed on it`() = runTest {
        val dialog = listOf(el("Wrong number format"), el("OK", cls = "android.widget.Button", id = "com.android.stk:id/button_ok", clickable = true))
        val stk = FakeStk(SEND_SUB, clicks = mapOf("Enter phone no." to input("Enter phone no.")), afterOk = mapOf("Enter phone no." to dialog))
        val r = agent(stk).run(goal(PaymentType.SEND_MONEY, phone = "0712345678"), { true })
        assertEquals(StkStopReason.UNEXPECTED_SCREEN, (r as StkRunResult.Stopped).why)
        assertEquals(listOf("Enter phone no.", "OK"), stk.clicked) // the dialog's OK was never pressed
    }

    @Test fun `two Safaricom lines are not guessed`() = runTest {
        val stk = FakeStk(menu("SIM Toolkit", "Safaricom 1", "Safaricom 2"), emptyMap(), emptyMap())
        val r = agent(stk).run(goal(PaymentType.SEND_MONEY, phone = "0712345678"), { true })
        assertEquals(StkStopReason.AMBIGUOUS_SIM, (r as StkRunResult.Stopped).why)
        assertTrue(stk.clicked.isEmpty())
    }

    @Test fun `a changed draft stops before the next action`() = runTest {
        var valid = true
        val stk = FakeStk(
            SIMS,
            clicks = mapOf("Safaricom 2" to MPESA.also { }, "Send Money" to SEND_SUB),
            afterOk = emptyMap(),
        )
        val r = agent(stk).run(goal(PaymentType.SEND_MONEY, phone = "0712345678"), { valid }) { step ->
            if (step is StkStep.Click && step.label == "Send Money") valid = false
        }
        assertEquals(StkStopReason.DRAFT_CHANGED, (r as StkRunResult.Stopped).why)
        assertEquals(listOf("Safaricom 2"), stk.clicked)
    }

    @Test fun `another app in front stops the agent`() = runTest {
        val stk = FakeStk(SIMS, clicks = mapOf("Safaricom 2" to MPESA), afterOk = emptyMap())
        val a = StkAutomation(object : UiDriver by stk {
            override fun click(snapshot: UiSnapshot, element: UiElement): Boolean = stk.click(snapshot, element).also { stk.pkg = "com.example.other" }
        }, pkgs, screenTimeoutMillis = 6_000, pollMillis = 10, settleMillis = 0)
        val r = a.run(goal(PaymentType.SEND_MONEY, phone = "0712345678"), { true })
        assertEquals(StkStopReason.APP_SWITCHED, (r as StkRunResult.Stopped).why)
    }

    @Test fun `a prompt mentioning PIN is sensitive even without the password flag`() {
        val s = UiSnapshot("com.android.stk", input("Enter M-PESA PIN").mapIndexed { i, e -> e.copy(ref = i) }, 1)
        assertEquals(StkScreen.Sensitive, StkScreenClassifier.classify(s))
    }

    @Test fun `a till prompt during send money is refused as the wrong field`() {
        val p = StkPlanner(goal(PaymentType.SEND_MONEY, phone = "0712345678"))
        val s = UiSnapshot("com.android.stk", input("Enter till no").mapIndexed { i, e -> e.copy(ref = i) }, 1)
        assertEquals(StkStep.Stop(StkStopReason.WRONG_FIELD), p.next(StkScreenClassifier.classify(s)))
    }

    @Test fun `cents are not supported by STK`() {
        val d = com.voxentra.core.model.TransactionDraft(
            id = "x", version = 1, type = PaymentType.SEND_MONEY, providerId = "mpesa-stk",
            amount = com.voxentra.core.model.Money(150_050), createdAtMillis = 0, expiresAtMillis = 1,
        )
        assertEquals(null, StkGoal.from(d))
    }
}
