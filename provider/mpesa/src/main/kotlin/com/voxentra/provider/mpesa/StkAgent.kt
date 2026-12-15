package com.voxentra.provider.mpesa

import com.voxentra.core.interaction.automation.SnapshotResult
import com.voxentra.core.interaction.automation.UiDriver
import com.voxentra.core.interaction.automation.UiElement
import com.voxentra.core.interaction.automation.UiSnapshot
import com.voxentra.core.model.PaymentType
import com.voxentra.core.model.ResolvedRecipient
import com.voxentra.core.model.TransactionDraft
import kotlinx.coroutines.delay

/**
 * Voxentra's SIM Toolkit agent: walks the Safaricom M-PESA STK menus by their visible labels and
 * fills the non-secret fields of a reviewed draft, then STOPS at the PIN prompt.
 *
 * Hard limits (owner-authorised design, docs/SECURITY.md §Assisted STK):
 *  - only menu rows on an allowlist of navigation labels are ever clicked;
 *  - only phone / till / business / account / amount prompts are filled, each at most once, with
 *    values from the reviewed draft, and only after the value reads back exactly;
 *  - the OK of an input screen is pressed only for a field Voxentra itself just filled;
 *  - a password field, a prompt mentioning PIN, any dialog, any unknown prompt, a re-prompt, a
 *    different app or a changed draft stops the agent immediately — the user finishes by hand;
 *  - nothing is ever typed into a PIN prompt and no final confirmation is ever pressed.
 *
 * Labels were captured from a Safaricom SIM on a JamboPhone JP1 (Android 13) on 2026-12-15.
 * Kiswahili labels are best-effort and unverified.
 */
object StkLabels {
    val SIM_CHOOSER = listOf("safaricom")
    val MPESA = listOf("m-pesa", "mpesa")
    val SEND_MONEY = listOf("send money", "tuma pesa")
    val ENTER_PHONE = listOf("enter phone no", "enter phone number", "weka namba ya simu", "ingiza namba ya simu")
    val BUY_AIRTIME = listOf("buy airtime", "nunua airtime", "nunua muda wa maongezi")
    val MY_PHONE = listOf("my phone", "simu yangu")
    val OTHER_PHONE = listOf("other phone", "simu nyingine")
    val LIPA = listOf("lipa na m-pesa", "lipa na mpesa")
    val PAY_BILL = listOf("pay bill", "paybill")
    val BUY_GOODS = listOf("buy goods and services", "buy goods")
    val ENTER_BUSINESS = listOf("enter business no", "enter business number", "weka namba ya biashara")

    fun norm(s: String) = s.lowercase().replace(Regex("[^a-z0-9 ]"), " ").replace(Regex("\\s+"), " ").trim()
}

/** What Voxentra may put into STK prompts, from the reviewed draft only. */
data class StkGoal(
    val type: PaymentType,
    val phoneLocal: String?,
    val ownNumber: Boolean,
    val till: String?,
    val business: String?,
    val account: String?,
    val amountWhole: Long,
) {
    companion object {
        fun from(d: TransactionDraft): StkGoal? {
            val amt = d.amount ?: return null
            if (amt.minorUnits % 100 != 0L) return null // M-PESA takes whole shillings only
            val r = d.recipient
            return StkGoal(
                type = d.type,
                phoneLocal = (r as? ResolvedRecipient.Phone)?.phone?.local,
                ownNumber = r == ResolvedRecipient.OwnNumber,
                till = d.till, business = d.businessNumber, account = d.accountRef,
                amountWhole = amt.wholeShillings,
            )
        }
    }
}

enum class StkField { PHONE, TILL, BUSINESS, ACCOUNT, AMOUNT }

sealed interface StkScreen {
    data class Menu(val items: List<UiElement>) : StkScreen
    data class Input(val prompt: String, val field: UiElement, val ok: UiElement?) : StkScreen
    data object Sensitive : StkScreen
    data class Other(val text: String) : StkScreen
}

sealed interface StkStep {
    data class Click(val element: UiElement, val label: String) : StkStep
    data class Fill(val field: StkField, val element: UiElement, val value: String, val ok: UiElement) : StkStep
    data object ReachedPin : StkStep
    data class Stop(val why: StkStopReason) : StkStep
}

enum class StkStopReason { UNEXPECTED_SCREEN, NO_MATCHING_OPTION, AMBIGUOUS_SIM, REPROMPT, WRONG_FIELD, LOOP, TIMEOUT, APP_SWITCHED, SERVICE_OFF, DRAFT_CHANGED, ACTION_FAILED, UNSUPPORTED_AMOUNT }

object StkScreenClassifier {
    private val BUTTON_IDS = setOf("button_ok", "button_cancel", "more")

    fun classify(s: UiSnapshot): StkScreen {
        if (s.hasPasswordField) return StkScreen.Sensitive
        val fields = s.elements.filter { it.editable }
        if (fields.isNotEmpty()) {
            if (fields.size != 1) return StkScreen.Other("multiple fields")
            val prompt = s.elements.firstOrNull { it.viewId?.endsWith(":id/prompt") == true }?.text
                ?: s.elements.filter { !it.editable && !it.clickable && it.text.isNotBlank() && !isCounter(it) }.joinToString(" ") { it.text }
            val ok = s.elements.firstOrNull { it.viewId?.endsWith(":id/button_ok") == true }
                ?: s.elements.firstOrNull { it.clickable && StkLabels.norm(it.text) in setOf("ok", "sawa", "send", "tuma") }
            if (StkLabels.norm(prompt).contains("pin")) return StkScreen.Sensitive
            return StkScreen.Input(prompt, fields.single(), ok)
        }
        val rows = s.elements.filter { it.inList && it.text.isNotBlank() && !it.editable }
        if (rows.isNotEmpty()) return StkScreen.Menu(rows)
        val text = s.elements.filter { it.text.isNotBlank() && it.viewId?.substringAfterLast('/') !in BUTTON_IDS }.joinToString(" ") { it.text }
        if (StkLabels.norm(text).contains("pin")) return StkScreen.Sensitive
        return StkScreen.Other(text)
    }

    private fun isCounter(e: UiElement) = e.viewId?.endsWith("textinput_counter") == true || Regex("^\\d+/\\d+$").matches(e.text)
}

/** Pure decision function: given the current STK screen, what is the single next step? */
class StkPlanner(private val goal: StkGoal) {
    private val filled = mutableSetOf<StkField>()
    private val seenMenus = mutableMapOf<String, Int>()
    var steps = 0
        private set

    fun next(screen: StkScreen): StkStep {
        if (++steps > 14) return StkStep.Stop(StkStopReason.LOOP)
        return when (screen) {
            StkScreen.Sensitive -> StkStep.ReachedPin
            is StkScreen.Other -> StkStep.Stop(StkStopReason.UNEXPECTED_SCREEN)
            is StkScreen.Menu -> menu(screen)
            is StkScreen.Input -> input(screen)
        }
    }

    private fun menu(m: StkScreen.Menu): StkStep {
        val key = m.items.joinToString("|") { it.text }
        val visits = (seenMenus[key] ?: 0) + 1
        seenMenus[key] = visits
        if (visits > 2) return StkStep.Stop(StkStopReason.LOOP)

        val targets = when (goal.type) {
            PaymentType.SEND_MONEY -> listOf(StkLabels.SEND_MONEY, StkLabels.ENTER_PHONE)
            PaymentType.AIRTIME -> listOf(StkLabels.BUY_AIRTIME, if (goal.ownNumber) StkLabels.MY_PHONE else StkLabels.OTHER_PHONE, StkLabels.ENTER_PHONE)
            PaymentType.BUY_GOODS -> listOf(StkLabels.LIPA, StkLabels.BUY_GOODS)
            PaymentType.PAYBILL -> listOf(StkLabels.LIPA, StkLabels.PAY_BILL, StkLabels.ENTER_BUSINESS)
        }
        // Most specific first (deepest step), so a menu showing several of our labels advances furthest.
        for (labels in targets.reversed()) find(m.items, labels)?.let { return StkStep.Click(it, it.text) }
        find(m.items, StkLabels.MPESA, exact = true)?.let { return StkStep.Click(it, it.text) }
        val sims = m.items.filter { e -> StkLabels.SIM_CHOOSER.any { StkLabels.norm(e.text).startsWith(it) } }
        if (sims.size == 1) return StkStep.Click(sims.single(), sims.single().text)
        if (sims.size > 1) return StkStep.Stop(StkStopReason.AMBIGUOUS_SIM)
        return StkStep.Stop(StkStopReason.NO_MATCHING_OPTION)
    }

    private fun find(items: List<UiElement>, labels: List<String>, exact: Boolean = false): UiElement? {
        val wanted = labels.map(StkLabels::norm)
        return items.firstOrNull { e -> StkLabels.norm(e.text) in wanted }
            ?: if (exact) null else items.firstOrNull { e -> wanted.any { w -> StkLabels.norm(e.text).startsWith(w) } }
    }

    private fun input(i: StkScreen.Input): StkStep {
        val p = StkLabels.norm(i.prompt)
        val field = when {
            "pin" in p.split(' ') || p.contains("password") -> return StkStep.ReachedPin
            p.contains("phone") || p.contains("simu") -> StkField.PHONE
            p.contains("till") -> StkField.TILL
            p.contains("business") || p.contains("biashara") -> StkField.BUSINESS
            p.contains("account") || p.contains("akaunti") -> StkField.ACCOUNT
            p.contains("amount") || p.contains("kiasi") -> StkField.AMOUNT
            else -> return StkStep.Stop(StkStopReason.UNEXPECTED_SCREEN)
        }
        if (field in filled) return StkStep.Stop(StkStopReason.REPROMPT) // STK asked again: probably rejected
        val value = when (field) {
            StkField.PHONE -> goal.phoneLocal.takeIf { goal.type == PaymentType.SEND_MONEY || (goal.type == PaymentType.AIRTIME && !goal.ownNumber) }
            StkField.TILL -> goal.till.takeIf { goal.type == PaymentType.BUY_GOODS }
            StkField.BUSINESS -> goal.business.takeIf { goal.type == PaymentType.PAYBILL }
            StkField.ACCOUNT -> goal.account.takeIf { goal.type == PaymentType.PAYBILL }
            StkField.AMOUNT -> goal.amountWhole.toString()
        } ?: return StkStep.Stop(StkStopReason.WRONG_FIELD)
        val ok = i.ok ?: return StkStep.Stop(StkStopReason.UNEXPECTED_SCREEN)
        filled += field
        return StkStep.Fill(field, i.field, value, ok)
    }
}

sealed interface StkRunResult {
    /** The STK is now asking for the PIN: the user takes over. Fields filled are listed. */
    data class ReachedPin(val filled: List<StkField>) : StkRunResult
    data class Stopped(val why: StkStopReason, val filled: List<StkField>) : StkRunResult
}

/**
 * Runs [StkPlanner] against the live STK through [UiDriver]. Waits for each new screen (SIM menus
 * can take several seconds), re-checks [stillValid] before every action and never acts twice on the
 * same screen.
 */
class StkAutomation(
    private val driver: UiDriver,
    private val packages: Set<String>,
    private val screenTimeoutMillis: Long = 12_000,
    private val pollMillis: Long = 150,
    private val settleMillis: Long = 350,
) {
    suspend fun run(goal: StkGoal, stillValid: () -> Boolean, onStep: (StkStep) -> Unit = {}): StkRunResult {
        val planner = StkPlanner(goal)
        val filled = mutableListOf<StkField>()
        var lastSig: String? = null
        while (true) {
            val snap = when (val r = awaitNewScreen(lastSig)) {
                is Awaited.Screen -> r.snapshot
                Awaited.GateClosed -> return StkRunResult.ReachedPin(filled) // a secret field closed observation
                Awaited.ServiceOff -> return StkRunResult.Stopped(StkStopReason.SERVICE_OFF, filled)
                Awaited.OtherApp -> return StkRunResult.Stopped(StkStopReason.APP_SWITCHED, filled)
                Awaited.Timeout -> return StkRunResult.Stopped(StkStopReason.TIMEOUT, filled)
            }
            val step = planner.next(StkScreenClassifier.classify(snap))
            onStep(step)
            if (!stillValid()) return StkRunResult.Stopped(StkStopReason.DRAFT_CHANGED, filled)
            when (step) {
                StkStep.ReachedPin -> return StkRunResult.ReachedPin(filled)
                is StkStep.Stop -> return StkRunResult.Stopped(step.why, filled)
                is StkStep.Click -> if (!driver.click(snap, step.element)) return StkRunResult.Stopped(StkStopReason.ACTION_FAILED, filled)
                is StkStep.Fill -> {
                    if (!driver.setText(snap, step.element, step.value)) return StkRunResult.Stopped(StkStopReason.ACTION_FAILED, filled)
                    if (!stillValid()) return StkRunResult.Stopped(StkStopReason.DRAFT_CHANGED, filled)
                    if (!driver.click(snap, step.ok)) return StkRunResult.Stopped(StkStopReason.ACTION_FAILED, filled)
                    filled += step.field
                }
            }
            lastSig = snap.signature
            delay(settleMillis)
        }
    }

    private sealed interface Awaited {
        data class Screen(val snapshot: UiSnapshot) : Awaited
        data object GateClosed : Awaited
        data object ServiceOff : Awaited
        data object OtherApp : Awaited
        data object Timeout : Awaited
    }

    private suspend fun awaitNewScreen(lastSig: String?): Awaited {
        var waited = 0L
        var stable: UiSnapshot? = null
        while (waited <= screenTimeoutMillis) {
            when (val r = driver.snapshot(packages)) {
                SnapshotResult.ServiceOff -> return Awaited.ServiceOff
                SnapshotResult.GateClosed -> return Awaited.GateClosed
                is SnapshotResult.OtherPackage -> {
                    // Launch transition / the launcher briefly in front: tolerate for the first seconds only.
                    if (lastSig != null && waited > 4_000) return Awaited.OtherApp
                }
                is SnapshotResult.Ok -> {
                    val s = r.snapshot
                    if (s.hasPasswordField) return Awaited.GateClosed
                    if (s.signature != lastSig && s.elements.isNotEmpty()) {
                        // Require the same new screen twice in a row so we never act on a half-drawn window.
                        if (stable?.signature == s.signature) return Awaited.Screen(s)
                        stable = s
                    }
                }
            }
            delay(pollMillis)
            waited += pollMillis
        }
        return Awaited.Timeout
    }
}
