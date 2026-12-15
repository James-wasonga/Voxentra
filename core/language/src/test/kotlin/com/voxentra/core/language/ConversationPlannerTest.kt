package com.voxentra.core.language

import com.voxentra.core.model.ContactDirectory
import com.voxentra.core.model.ContactMatch
import com.voxentra.core.model.Money
import com.voxentra.core.model.PaymentType
import com.voxentra.core.model.PhoneNumber
import com.voxentra.core.model.PlannedAction
import com.voxentra.core.model.ResolvedRecipient
import com.voxentra.core.model.TransactionDraft
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ConversationPlannerTest {

    private class FakeContacts(override val isEnabled: Boolean = true) : ContactDirectory {
        val book = listOf(
            ContactMatch("Brian Otieno", PhoneNumber("+254712345678")),
            ContactMatch("Brian Kamau", PhoneNumber("+254722000321")),
            ContactMatch("Jane Wanjiku", PhoneNumber("+254733000111")),
        )
        override suspend fun find(spokenName: String) =
            book.filter { c -> c.displayName.lowercase().split(" ").any { it == spokenName.lowercase() } || c.displayName.equals(spokenName, true) }
    }

    private var n = 0
    private fun planner(contacts: ContactDirectory = FakeContacts()) = ConversationPlanner(
        contacts,
        DraftFactory { t, p -> TransactionDraft("d${++n}", 1, t, p, createdAtMillis = 0, expiresAtMillis = 300_000) },
        providerId = { "mock" }, isSimulation = { true },
    )

    private val parser = CommandParser()

    private class Convo(val p: ConversationPlanner, val parser: CommandParser) {
        var state = DialogState()
        lateinit var last: Plan
        fun say(text: String): Plan = runBlocking {
            last = p.handle(parser.parse(text, state.expecting), state)
            state = last.state
            last
        }
    }

    private fun convo(c: ContactDirectory = FakeContacts()) = Convo(planner(c), parser)

    @Test fun `sequential journey open, go to send money, recipient, amount`() {
        val c = convo()
        assertEquals(listOf(PlannedAction.LaunchProvider), c.say("Hello Voxentra, open M-PESA").actions)
        val p2 = c.say("go to send money")
        assertTrue(p2.actions.contains(PlannedAction.NavigateTo(PaymentType.SEND_MONEY)))
        assertEquals(Expectation.RECIPIENT, c.state.expecting)
        c.say("send to Jane")
        assertEquals(Expectation.AMOUNT, c.state.expecting)
        val p4 = c.say("five hundred shillings")
        assertEquals(Expectation.CONFIRMATION, c.state.expecting)
        assertTrue(p4.actions.none { it == PlannedAction.Proceed })
        val d = c.state.draft!!
        assertEquals(Money.shillings(500), d.amount)
        assertEquals("+254733000111", (d.recipient as ResolvedRecipient.Phone).phone.e164)
        assertTrue(p4.reply.en.contains("ending 111"))
        assertFalse("full number never spoken", p4.reply.en.contains("733000111"))
    }

    @Test fun `single utterance in kiswahili with duplicate contacts asks to choose`() {
        val c = convo()
        val p = c.say("Mambo Voxentra, tuma mia tano kwa Brian kupitia M-PESA")
        assertEquals(Expectation.CHOICE, c.state.expecting)
        assertEquals(2, c.state.pendingChoices.size)
        assertTrue(p.reply.sw.contains("wa kwanza"))
        val p2 = c.say("wa pili")
        assertEquals(Expectation.CONFIRMATION, c.state.expecting)
        assertTrue(p2.reply.sw.contains("Sema ndiyo"))
        assertEquals("Brian Kamau", (c.state.draft!!.recipient as ResolvedRecipient.Phone).label)
    }

    @Test fun `choice by surname works`() {
        val c = convo()
        c.say("send 200 to Brian")
        c.say("Otieno")
        assertEquals("Brian Otieno", (c.state.draft!!.recipient as ResolvedRecipient.Phone).label)
    }

    @Test fun `correction updates amount and changes draft`() {
        val c = convo()
        c.say("send 500 to 0712345678")
        val before = c.state.draft!!.fingerprint()
        val p = c.say("Hapana, nilimaanisha mia tatu")
        assertTrue(p.draftChanged)
        assertEquals(Money.shillings(300), c.state.draft!!.amount)
        assertTrue(before != c.state.draft!!.fingerprint())
        assertTrue(p.reply.sw.startsWith("Nimebadilisha"))
    }

    @Test fun `ambiguous amount asks again and does not guess`() {
        val c = convo()
        val p = c.say("send five hundred or six hundred to 0712345678")
        assertNull(c.state.draft!!.amount)
        assertEquals(Expectation.AMOUNT, c.state.expecting)
        assertTrue(p.actions.none { it is PlannedAction.Proceed })
        c.say("six hundred")
        assertEquals(Money.shillings(600), c.state.draft!!.amount)
    }

    @Test fun `invalid phone is never auto-corrected`() {
        val c = convo()
        c.say("send 200 to 071234567")
        assertNull(c.state.draft!!.recipient)
        assertEquals(Expectation.RECIPIENT, c.state.expecting)
    }

    @Test fun `contacts disabled asks for number`() {
        val c = convo(FakeContacts(isEnabled = false))
        val p = c.say("send 200 to Brian")
        assertTrue(p.reply.en.contains("Contact lookup is off"))
        c.say("0712 345 678")
        assertTrue(c.state.draft!!.isComplete)
    }

    @Test fun `unknown contact asks for number`() {
        val c = convo()
        val p = c.say("send 200 to Zawadi")
        assertTrue(p.reply.en.contains("couldn't find Zawadi"))
    }

    @Test fun `till payment and bare till answer`() {
        val c = convo()
        c.say("Lipa mia mbili kwa till number 123456")
        assertEquals("123456", c.state.draft!!.till)
        assertTrue(c.state.draft!!.isComplete)
        val c2 = convo()
        c2.say("buy goods")
        assertEquals(Expectation.TILL, c2.state.expecting)
        c2.say("654321")
        assertEquals("654321", c2.state.draft!!.till)
        assertEquals(Expectation.AMOUNT, c2.state.expecting)
    }

    @Test fun `paybill sequential asks business then account then amount`() {
        val c = convo()
        c.say("pay bill")
        assertEquals(Expectation.BUSINESS_NUMBER, c.state.expecting)
        c.say("888880")
        assertEquals(Expectation.ACCOUNT, c.state.expecting)
        c.say("TEST01")
        assertEquals("TEST01", c.state.draft!!.accountRef)
        c.say("elfu moja")
        assertTrue(c.state.draft!!.isComplete)
    }

    @Test fun `lipa without type asks till or paybill and keeps amount`() {
        val c = convo()
        val p = c.say("lipa mia tano")
        assertEquals(Expectation.PAYMENT_TYPE, c.state.expecting)
        assertTrue(p.reply.en.contains("till"))
        c.say("till 123456")
        assertEquals(PaymentType.BUY_GOODS, c.state.draft!!.type)
        assertEquals(Money.shillings(500), c.state.draft!!.amount)
    }

    @Test fun `airtime for own number`() {
        val c = convo()
        c.say("Nunua airtime ya mia moja kwa namba yangu")
        assertEquals(ResolvedRecipient.OwnNumber, c.state.draft!!.recipient)
        assertTrue(c.state.draft!!.isComplete)
    }

    @Test fun `send money to self is refused`() {
        val c = convo()
        val p = c.say("send 100 to my number")
        assertTrue(p.reply.en.contains("own number"))
        assertNull(c.state.draft!!.recipient)
    }

    @Test fun `cancel clears everything`() {
        val c = convo()
        c.say("send 500 to Jane")
        val p = c.say("Acha")
        assertTrue(p.cancelled)
        assertEquals(listOf(PlannedAction.CancelSession), p.actions)
        assertNull(c.state.draft)
    }

    @Test fun `secret mention is discarded without touching draft`() {
        val c = convo()
        c.say("send 500 to Jane")
        val d = c.state.draft
        val p = c.say("my pin is 1234")
        assertEquals(d, c.state.draft)
        assertTrue(p.reply.en.contains("never say your PIN"))
        assertFalse(p.reply.en.contains("1234"))
    }

    @Test fun `yes after the read-back proceeds, and only that`() {
        val c = convo()
        c.say("send 500 to Jane")
        assertEquals(Expectation.CONFIRMATION, c.state.expecting)
        val p = c.say("yes")
        assertEquals(listOf(PlannedAction.Proceed), p.actions)
        assertEquals(Expectation.NONE, c.state.expecting)
    }

    @Test fun `yes send it and ndiyo also proceed without changing the draft`() {
        for (answer in listOf("yes send it", "ndiyo", "go ahead and open M-PESA", "sawa tuma")) {
            val c = convo()
            c.say("send 500 to 0712345678")
            val before = c.state.draft!!.fingerprint()
            val p = c.say(answer)
            assertEquals(answer, listOf(PlannedAction.Proceed), p.actions)
            assertEquals(before, c.state.draft!!.fingerprint())
        }
    }

    @Test fun `yes before the draft is complete asks for the missing detail instead`() {
        val c = convo()
        c.say("send money to 0712345678")
        val p = c.say("yes")
        assertTrue(p.actions.none { it == PlannedAction.Proceed })
        assertEquals(Expectation.AMOUNT, c.state.expecting)
    }

    @Test fun `no after the read-back asks what to change`() {
        val c = convo()
        c.say("send 500 to 0712345678")
        val p = c.say("no")
        assertTrue(p.actions.none { it == PlannedAction.Proceed })
        assertEquals(Expectation.NONE, c.state.expecting)
    }

    @Test fun `switching payment type starts a new draft`() {
        val c = convo()
        c.say("send 500 to Jane")
        val id1 = c.state.draft!!.id
        val p = c.say("buy airtime of 50 for my number")
        assertTrue(c.state.draft!!.id != id1)
        assertTrue(p.reply.en.startsWith("Okay, starting a new request"))
    }

    @Test fun `balance never invents a figure`() {
        val c = convo()
        val p = c.say("angalia salio")
        assertTrue(p.actions.contains(PlannedAction.LaunchProvider))
        assertFalse(Regex("KES|\\d").containsMatchIn(p.reply.sw))
    }

    @Test fun `planner has no submit action in its vocabulary`() {
        val names = PlannedAction::class.java.declaredClasses.map { it.simpleName.lowercase() }
        assertTrue(names.none { it.contains("submit") || it.contains("confirm") || it.contains("authori") || it.contains("pin") })
    }
}
