package com.voxentra.core.model

/** A local contact match. [displayName] is the user's own label — never a provider-verified name. */
data class ContactMatch(val displayName: String, val phone: PhoneNumber)

/** Opt-in, local-only contact lookup (spec §8). */
interface ContactDirectory {
    /** Whether the user enabled contact lookup AND the OS permission is granted. */
    val isEnabled: Boolean
    suspend fun find(spokenName: String): List<ContactMatch>
}

object NoContacts : ContactDirectory {
    override val isEnabled = false
    override suspend fun find(spokenName: String) = emptyList<ContactMatch>()
}

/** Kinds of manual guidance Voxentra can speak/show when it cannot (or may not) act. */
enum class GuidanceTopic { BALANCE, HISTORY, SEND_MONEY, BUY_GOODS, PAYBILL, AIRTIME, ENABLE_ACCESSIBILITY, INSTALL_PROVIDER }

/**
 * Typed, allowlisted actions the planner may request (spec §9). The interaction controller checks
 * capability, consent, foreground package, session state and timeout before executing any of them.
 * There is deliberately NO action for submitting, confirming or authorising a payment.
 */
sealed interface PlannedAction {
    data object LaunchProvider : PlannedAction
    data class NavigateTo(val type: PaymentType) : PlannedAction
    data class PrepareFields(val draftId: String, val draftVersion: Int) : PlannedAction
    data object OpenReview : PlannedAction
    /**
     * The user said "yes" to the read-back of a complete draft: go to the provider now (through
     * the review screen only when device authentication is required). The user still authorises
     * the payment with their PIN inside M-PESA; Voxentra never confirms it.
     */
    data object Proceed : PlannedAction
    data class ShowGuidance(val topic: GuidanceTopic) : PlannedAction
    data object CancelSession : PlannedAction
    data object ShowHelp : PlannedAction
}

/** A bilingual utterance. The UI/TTS picks the language; both are built from masked values only. */
data class Reply(val en: String, val sw: String) {
    fun forLang(lang: Lang): String = if (lang == Lang.SW) sw else en
}
