package com.voxentra.core.model

/** Kenyan shillings held as integer minor units (cents) — never floating point. */
@JvmInline
value class Money(val minorUnits: Long) {
    init { require(minorUnits >= 0) { "Money cannot be negative" } }

    val wholeShillings: Long get() = minorUnits / 100

    fun display(): String {
        val whole = "%,d".format(wholeShillings)
        val cents = minorUnits % 100
        return if (cents == 0L) "KES $whole" else "KES $whole.%02d".format(cents)
    }

    companion object {
        fun shillings(n: Long) = Money(Math.multiplyExact(n, 100L))
    }
}

/** A validated Kenyan mobile number in E.164 form, e.g. +254712345678. */
@JvmInline
value class PhoneNumber(val e164: String) {
    init { require(E164_KE.matches(e164)) { "Not a valid Kenyan mobile number" } }

    /** 0712345678 */
    val local: String get() = "0" + e164.removePrefix("+254")

    /** Masked for display and speech: "07•• ••• 678". Full number is never logged. */
    fun masked(): String = local.take(2) + "•• ••• " + local.takeLast(3)

    val lastThree: String get() = e164.takeLast(3)

    override fun toString(): String = "PhoneNumber(${masked()})"

    companion object {
        val E164_KE = Regex("^\\+254[17]\\d{8}$")
    }
}

enum class PaymentType { SEND_MONEY, BUY_GOODS, PAYBILL, AIRTIME }

enum class IntentType {
    OPEN_PROVIDER, SEND_MONEY, BUY_GOODS, PAYBILL, AIRTIME, BALANCE, HISTORY,
    CORRECT, CANCEL, HELP, CONFIRM_REVIEW,

    /** Utterance rejected/declined in a clarification ("no", "hapana"). */
    DENY,

    /** No intent keyword; may still carry slots that answer a pending question. */
    UNKNOWN,
}

enum class Lang { EN, SW, MIXED }

/** User-selected recognition/response language. */
enum class LanguagePreference { ENGLISH, KISWAHILI, AUTO }

/** Which recipient the user referred to. */
sealed interface RecipientRef {
    data class Name(val spoken: String) : RecipientRef
    data class Number(val phone: PhoneNumber) : RecipientRef
    data object Self : RecipientRef
}

data class Slots(
    val recipient: RecipientRef? = null,
    val amount: Money? = null,
    val till: String? = null,
    val businessNumber: String? = null,
    val accountRef: String? = null,
    val providerMentioned: Boolean = false,
    /** Index chosen in a disambiguation list ("the second one"), 1-based. */
    val choiceIndex: Int? = null,
) {
    val isEmpty: Boolean
        get() = recipient == null && amount == null && till == null && businessNumber == null &&
            accountRef == null && choiceIndex == null
}

enum class ParseIssue {
    AMBIGUOUS_AMOUNT,
    INVALID_PHONE,
    INVALID_TILL,
    INVALID_BUSINESS_NUMBER,
    AMOUNT_OUT_OF_RANGE,
    PAYMENT_TYPE_UNCLEAR,
    EMPTY,

    /** Utterance mentioned a PIN/OTP/password: discarded entirely, nothing extracted. */
    SECRET_MENTIONED,
}

data class ParsedCommand(
    val intent: IntentType,
    val slots: Slots,
    val lang: Lang,
    val issues: Set<ParseIssue> = emptySet(),
    /** Normalised text used for parsing (lower-cased, wake phrase removed). Never persisted. */
    val normalized: String = "",
)

/** Speech recogniser output (spec §7). */
data class Transcript(
    val text: String,
    val localeTag: String,
    val confidence: Float? = null,
    val alternatives: List<String> = emptyList(),
)
