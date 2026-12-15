package com.voxentra.core.language

import com.voxentra.core.model.ContactDirectory
import com.voxentra.core.model.ContactMatch
import com.voxentra.core.model.DraftField
import com.voxentra.core.model.GuidanceTopic
import com.voxentra.core.model.IntentType
import com.voxentra.core.model.Lang
import com.voxentra.core.model.ParseIssue
import com.voxentra.core.model.ParsedCommand
import com.voxentra.core.model.PaymentType
import com.voxentra.core.model.PlannedAction
import com.voxentra.core.model.RecipientRef
import com.voxentra.core.model.Reply
import com.voxentra.core.model.ResolvedRecipient
import com.voxentra.core.model.Slots
import com.voxentra.core.model.TransactionDraft

/** Dialogue state carried between turns (owned by the assistant orchestrator). */
data class DialogState(
    val draft: TransactionDraft? = null,
    val expecting: Expectation = Expectation.NONE,
    val pendingChoices: List<ContactMatch> = emptyList(),
    /** Slots heard before the payment type was known ("lipa mia tano" → till or paybill?). */
    val pendingSlots: Slots? = null,
    val lang: Lang = Lang.EN,
)

data class Plan(
    val reply: Reply,
    val actions: List<PlannedAction>,
    val state: DialogState,
    /** True when the draft content changed this turn (session must re-version and re-review). */
    val draftChanged: Boolean = false,
    val cancelled: Boolean = false,
)

/** Creates draft identities and expiry; injected so tests are deterministic. */
fun interface DraftFactory {
    fun create(type: PaymentType, providerId: String): TransactionDraft
}

/**
 * Conversational action planning engine. Pure decision logic: no I/O except the injected contact
 * directory. Produces only typed [PlannedAction]s from the allowlist; it has no way to request
 * payment submission.
 */
class ConversationPlanner(
    private val contacts: ContactDirectory,
    private val draftFactory: DraftFactory,
    private val providerId: () -> String,
    private val isSimulation: () -> Boolean,
) {

    suspend fun handle(cmd: ParsedCommand, state: DialogState): Plan {
        val lang = if (cmd.lang == Lang.MIXED) state.lang else cmd.lang
        val st = state.copy(lang = lang)

        if (ParseIssue.SECRET_MENTIONED in cmd.issues) return Plan(Phrases.secret, emptyList(), st)
        if (ParseIssue.EMPTY in cmd.issues) return Plan(Phrases.notUnderstood, emptyList(), st)

        // Waiting for "yes" after the read-back: "yes send it", "go ahead", "open M-PESA" with no new
        // details all mean the same as "yes".
        val d0 = st.draft
        if (st.expecting == Expectation.CONFIRMATION && d0 != null && d0.isComplete && cmd.slots.isEmpty &&
            (cmd.intent == IntentType.OPEN_PROVIDER || cmd.intent.paymentType() == d0.type)
        ) return confirm(st)

        return when (cmd.intent) {
            IntentType.CANCEL -> Plan(Phrases.cancelled, listOf(PlannedAction.CancelSession), DialogState(lang = lang), cancelled = true)
            IntentType.HELP -> Plan(Phrases.help, listOf(PlannedAction.ShowHelp), st)
            IntentType.OPEN_PROVIDER -> Plan(
                if (isSimulation()) Phrases.openingSimulator else Phrases.openingProvider,
                listOf(PlannedAction.LaunchProvider), st,
            )
            IntentType.BALANCE -> Plan(Phrases.balance, listOf(PlannedAction.LaunchProvider, PlannedAction.ShowGuidance(GuidanceTopic.BALANCE)), st)
            IntentType.HISTORY -> Plan(Phrases.history, listOf(PlannedAction.LaunchProvider, PlannedAction.ShowGuidance(GuidanceTopic.HISTORY)), st)
            IntentType.SEND_MONEY -> payment(PaymentType.SEND_MONEY, cmd, st)
            IntentType.BUY_GOODS -> payment(PaymentType.BUY_GOODS, cmd, st)
            IntentType.PAYBILL -> payment(PaymentType.PAYBILL, cmd, st)
            IntentType.AIRTIME -> payment(PaymentType.AIRTIME, cmd, st)
            IntentType.CORRECT -> correct(cmd, st)
            IntentType.CONFIRM_REVIEW -> confirm(st)
            IntentType.DENY -> Plan(Phrases.whatToChange, emptyList(), st.copy(expecting = Expectation.NONE, pendingChoices = emptyList()))
            IntentType.UNKNOWN -> answer(cmd, st)
        }
    }

    // ------------------------------------------------------------------ payments

    private suspend fun payment(type: PaymentType, cmd: ParsedCommand, st: DialogState): Plan {
        val existing = st.draft
        val sameType = existing != null && existing.type == type
        var draft = if (sameType) existing!! else draftFactory.create(type, providerId())
        val prefix = if (existing != null && !sameType) Phrases.newTransaction else null
        // carry over slots heard before the payment type was known
        val slots = st.pendingSlots?.let { merge(it, cmd.slots) } ?: cmd.slots
        return applySlots(draft, slots, cmd.issues, st.copy(pendingSlots = null), prefix, isCorrection = false)
            .let { if (sameType || existing == null) it else it.copy(draftChanged = true) }
    }

    private suspend fun correct(cmd: ParsedCommand, st: DialogState): Plan {
        val d = st.draft ?: return if (!cmd.slots.isEmpty) answer(cmd, st) else Plan(Phrases.nothingToCorrect, emptyList(), st)
        if (cmd.slots.isEmpty && cmd.issues.isEmpty()) return Plan(Phrases.whatToChange, emptyList(), st)
        return applySlots(d, cmd.slots, cmd.issues, st.copy(pendingChoices = emptyList()), null, isCorrection = true)
    }

    private fun confirm(st: DialogState): Plan {
        val d = st.draft ?: return Plan(Phrases.notUnderstood, emptyList(), st)
        val missing = d.missing.firstOrNull()
        if (missing != null) return Plan(Phrases.ask(missing, d.type), emptyList(), st.copy(expecting = expectationFor(missing)))
        return Plan(Phrases.proceeding, listOf(PlannedAction.Proceed), st.copy(expecting = Expectation.NONE))
    }

    /** UNKNOWN intent: interpret as the answer to whatever we asked. */
    private suspend fun answer(cmd: ParsedCommand, st: DialogState): Plan {
        if (st.expecting == Expectation.CHOICE && st.pendingChoices.isNotEmpty()) return choose(cmd, st)
        if (ParseIssue.PAYMENT_TYPE_UNCLEAR in cmd.issues) {
            return Plan(Phrases.paymentTypeUnclear, emptyList(), st.copy(expecting = Expectation.PAYMENT_TYPE, pendingSlots = cmd.slots))
        }
        val d = st.draft
        if (d == null) {
            if (cmd.slots.isEmpty) return Plan(issueReply(cmd.issues) ?: Phrases.notUnderstood, emptyList(), st)
            return Plan(Phrases.whatNext, emptyList(), st.copy(pendingSlots = merge(st.pendingSlots ?: Slots(), cmd.slots)))
        }
        if (cmd.slots.isEmpty) {
            val r = issueReply(cmd.issues)
            if (r != null) return Plan(r, emptyList(), st)
            val missing = d.missing.firstOrNull()
            return if (missing != null) Plan(Phrases.notUnderstood, emptyList(), st) else Plan(Phrases.reviewOnScreen, emptyList(), st.copy(expecting = Expectation.CONFIRMATION))
        }
        return applySlots(d, cmd.slots, cmd.issues, st, null, isCorrection = false)
    }

    private fun choose(cmd: ParsedCommand, st: DialogState): Plan {
        val d = st.draft ?: return Plan(Phrases.notUnderstood, emptyList(), st.copy(expecting = Expectation.NONE))
        val idx = cmd.slots.choiceIndex
        val pick: ContactMatch? = when {
            idx == -1 -> st.pendingChoices.last()
            idx != null -> st.pendingChoices.getOrNull(idx - 1)
            cmd.slots.recipient is RecipientRef.Name -> {
                val spoken = (cmd.slots.recipient as RecipientRef.Name).spoken.lowercase()
                st.pendingChoices.filter { it.displayName.lowercase().contains(spoken) }.singleOrNull()
            }
            else -> null
        }
        if (pick == null) {
            val r = Phrases.choose("", st.pendingChoices)
            return Plan(r, emptyList(), st)
        }
        val updated = d.copy(recipient = ResolvedRecipient.Phone(pick.phone, pick.displayName, fromContacts = true))
        return next(updated, st.copy(pendingChoices = emptyList()), changed = true, prefix = null, isCorrection = false)
    }

    // ------------------------------------------------------------------ slot application

    private suspend fun applySlots(
        draft0: TransactionDraft, slots: Slots, issues: Set<ParseIssue>, st: DialogState, prefix: Reply?, isCorrection: Boolean,
    ): Plan {
        var d = draft0
        slots.amount?.let { d = d.copy(amount = it) }
        if (d.type == PaymentType.BUY_GOODS) slots.till?.let { d = d.copy(till = it) }
        if (d.type == PaymentType.PAYBILL) {
            slots.businessNumber?.let { d = d.copy(businessNumber = it) }
            slots.accountRef?.let { d = d.copy(accountRef = it) }
        }
        var choices: List<ContactMatch> = emptyList()
        var recipientReply: Reply? = null
        when (val r = slots.recipient) {
            is RecipientRef.Number -> if (d.type == PaymentType.SEND_MONEY || d.type == PaymentType.AIRTIME) {
                d = d.copy(recipient = ResolvedRecipient.Phone(r.phone, null, fromContacts = false))
            }
            RecipientRef.Self -> when (d.type) {
                PaymentType.AIRTIME -> d = d.copy(recipient = ResolvedRecipient.OwnNumber)
                PaymentType.SEND_MONEY -> recipientReply = Phrases.selfNotForSend
                else -> Unit
            }
            is RecipientRef.Name -> if (d.type == PaymentType.SEND_MONEY || d.type == PaymentType.AIRTIME) {
                if (!contacts.isEnabled) {
                    recipientReply = Phrases.contactsOff
                    d = d.copy(recipient = null)
                } else {
                    val found = contacts.find(r.spoken).distinctBy { it.phone }
                    when (found.size) {
                        0 -> { recipientReply = Phrases.contactNotFound(r.spoken); d = d.copy(recipient = null) }
                        1 -> d = d.copy(recipient = ResolvedRecipient.Phone(found[0].phone, found[0].displayName, fromContacts = true))
                        else -> { choices = found.take(5); recipientReply = Phrases.choose(r.spoken, choices); d = d.copy(recipient = null) }
                    }
                }
            }
            null -> Unit
        }
        val changed = d.fingerprint() != draft0.fingerprint() || st.draft?.id != d.id
        val issueR = issueReply(issues)
        // Validation problems take priority: ask again for that field, keep the rest.
        if (issueR != null) {
            return Plan(issueR, emptyList(), st.copy(draft = d, expecting = expectationForIssue(issues, d)), draftChanged = changed)
        }
        if (choices.isNotEmpty()) {
            return Plan(recipientReply!!, emptyList(), st.copy(draft = d, expecting = Expectation.CHOICE, pendingChoices = choices), draftChanged = changed)
        }
        if (recipientReply != null) {
            return Plan(recipientReply, emptyList(), st.copy(draft = d, expecting = Expectation.RECIPIENT), draftChanged = changed)
        }
        return next(d, st, changed, prefix, isCorrection)
    }

    /** Ask for the next missing field, or (when complete) navigate, prepare and open review. */
    private fun next(d: TransactionDraft, st: DialogState, changed: Boolean, prefix: Reply?, isCorrection: Boolean): Plan {
        val missing = d.missing.firstOrNull()
        val actions = mutableListOf<PlannedAction>()
        if (st.draft == null || st.draft.type != d.type) actions += PlannedAction.NavigateTo(d.type)
        val reply: Reply
        val expecting: Expectation
        if (missing != null) {
            reply = Phrases.ask(missing, d.type)
            expecting = expectationFor(missing)
        } else {
            actions += PlannedAction.PrepareFields(d.id, d.version)
            reply = if (isCorrection) Phrases.updated(d) else Phrases.readBack(d)
            expecting = Expectation.CONFIRMATION
        }
        val full = prefix?.let { Reply("${it.en} ${reply.en}", "${it.sw} ${reply.sw}") } ?: reply
        return Plan(full, actions, st.copy(draft = d, expecting = expecting, pendingChoices = emptyList()), draftChanged = changed)
    }

    private fun issueReply(issues: Set<ParseIssue>): Reply? = when {
        ParseIssue.AMBIGUOUS_AMOUNT in issues -> Phrases.ambiguousAmount
        ParseIssue.INVALID_PHONE in issues -> Phrases.invalidPhone
        ParseIssue.AMOUNT_OUT_OF_RANGE in issues -> Phrases.amountRange
        ParseIssue.INVALID_TILL in issues -> Phrases.invalidTill
        ParseIssue.INVALID_BUSINESS_NUMBER in issues -> Phrases.invalidBusiness
        ParseIssue.PAYMENT_TYPE_UNCLEAR in issues -> Phrases.paymentTypeUnclear
        else -> null
    }

    private fun expectationForIssue(issues: Set<ParseIssue>, d: TransactionDraft): Expectation = when {
        ParseIssue.AMBIGUOUS_AMOUNT in issues || ParseIssue.AMOUNT_OUT_OF_RANGE in issues -> Expectation.AMOUNT
        ParseIssue.INVALID_PHONE in issues -> Expectation.RECIPIENT
        ParseIssue.INVALID_TILL in issues -> Expectation.TILL
        ParseIssue.INVALID_BUSINESS_NUMBER in issues -> Expectation.BUSINESS_NUMBER
        else -> d.missing.firstOrNull()?.let(::expectationFor) ?: Expectation.NONE
    }

    private fun expectationFor(f: DraftField) = when (f) {
        DraftField.RECIPIENT -> Expectation.RECIPIENT
        DraftField.AMOUNT -> Expectation.AMOUNT
        DraftField.TILL -> Expectation.TILL
        DraftField.BUSINESS_NUMBER -> Expectation.BUSINESS_NUMBER
        DraftField.ACCOUNT -> Expectation.ACCOUNT
    }

    private fun merge(a: Slots, b: Slots) = Slots(
        recipient = b.recipient ?: a.recipient, amount = b.amount ?: a.amount, till = b.till ?: a.till,
        businessNumber = b.businessNumber ?: a.businessNumber, accountRef = b.accountRef ?: a.accountRef,
        providerMentioned = a.providerMentioned || b.providerMentioned, choiceIndex = b.choiceIndex,
    )
}

private fun IntentType.paymentType(): PaymentType? = when (this) {
    IntentType.SEND_MONEY -> PaymentType.SEND_MONEY
    IntentType.BUY_GOODS -> PaymentType.BUY_GOODS
    IntentType.PAYBILL -> PaymentType.PAYBILL
    IntentType.AIRTIME -> PaymentType.AIRTIME
    else -> null
}
