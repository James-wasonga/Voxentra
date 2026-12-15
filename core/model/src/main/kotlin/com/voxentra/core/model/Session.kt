package com.voxentra.core.model

/** Session states (spec §10). CANCELLED and ERROR are reachable from every pre-handoff state. */
enum class SessionState {
    IDLE, LISTENING, PARSING, CLARIFYING, DRAFT, REVIEW, USER_AUTHENTICATED,
    PREPARING, HANDOFF, AWAITING_PROVIDER, UNKNOWN_RESULT, VERIFIED_RESULT, CANCELLED, ERROR;

    val isPreHandoff: Boolean
        get() = this in setOf(IDLE, LISTENING, PARSING, CLARIFYING, DRAFT, REVIEW, USER_AUTHENTICATED)

    val isTerminal: Boolean get() = this in setOf(UNKNOWN_RESULT, VERIFIED_RESULT, CANCELLED, ERROR)
}

/** A recipient that has been resolved to something concrete. */
sealed interface ResolvedRecipient {
    /** [label] is a local contact label or null; it is NOT a provider-verified name. */
    data class Phone(val phone: PhoneNumber, val label: String?, val fromContacts: Boolean) : ResolvedRecipient
    /** "My number" — the provider uses the account holder's own line. */
    data object OwnNumber : ResolvedRecipient
}

/**
 * Immutable transaction draft. Every edit yields a new [version]; a review or authentication
 * bound to an older version is void (spec §10).
 */
data class TransactionDraft(
    val id: String,
    val version: Int,
    val type: PaymentType,
    val providerId: String,
    val recipient: ResolvedRecipient? = null,
    val amount: Money? = null,
    val till: String? = null,
    val businessNumber: String? = null,
    val accountRef: String? = null,
    val createdAtMillis: Long,
    val expiresAtMillis: Long,
) {
    /** Fields still needed before review, in the order they should be asked for. */
    val missing: List<DraftField>
        get() = buildList {
            when (type) {
                PaymentType.SEND_MONEY -> if (recipient == null) add(DraftField.RECIPIENT)
                PaymentType.AIRTIME -> if (recipient == null) add(DraftField.RECIPIENT)
                PaymentType.BUY_GOODS -> if (till == null) add(DraftField.TILL)
                PaymentType.PAYBILL -> {
                    if (businessNumber == null) add(DraftField.BUSINESS_NUMBER)
                    if (accountRef == null) add(DraftField.ACCOUNT)
                }
            }
            if (amount == null) add(DraftField.AMOUNT)
        }

    val isComplete: Boolean get() = missing.isEmpty()

    /** Canonical content fingerprint used for duplicate detection and token binding. */
    fun fingerprint(): String = listOf(
        type.name, providerId,
        when (val r = recipient) { is ResolvedRecipient.Phone -> r.phone.e164; ResolvedRecipient.OwnNumber -> "SELF"; null -> "" },
        amount?.minorUnits?.toString().orEmpty(), till.orEmpty(), businessNumber.orEmpty(), accountRef.orEmpty(),
    ).joinToString("|")
}

enum class DraftField { RECIPIENT, AMOUNT, TILL, BUSINESS_NUMBER, ACCOUNT }

/** Outcome sources. Only [PROVIDER_AUTHORITATIVE] may produce a verified result. */
enum class OutcomeSource { PROVIDER_AUTHORITATIVE, SIMULATION, USER_REPORTED, NONE }

enum class ThemeMode { SYSTEM, LIGHT, DARK }

/** Which operating mode the assistant is in. Mock and live are never mixed in one session. */
enum class OperatingMode { MOCK, LIVE_HANDOFF }

/** Which M-PESA interface live mode uses. AUTO = SIM Toolkit when Voxentra can fill it in, else the app. */
enum class LiveInterface { AUTO, SIM_TOOLKIT, MPESA_APP }

/** User settings (DataStore-backed). Defaults are privacy-preserving. */
data class AppSettings(
    val language: LanguagePreference = LanguagePreference.AUTO,
    val operatingMode: OperatingMode = OperatingMode.MOCK,
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    /** "Hello Voxentra" while the app is open (and for [wakeSessionMinutes] after leaving it). Needs mic permission. */
    val wakeWordEnabled: Boolean = true,
    /** 0 = strict (exact phrase), 1 = normal, 2 = lenient (more recogniser variants). */
    val wakeSensitivity: Int = 1,
    val wakeSessionMinutes: Int = 5,
    val speechRate: Float = 1.0f,
    val spokenFeedback: Boolean = true,
    val historyEnabled: Boolean = false,
    /**
     * Extra phone-lock check before opening M-PESA. Off by default: the M-PESA PIN, entered by the
     * user inside M-PESA, is the real authorisation, and a second unlock only slows payments down.
     */
    val requireDeviceAuth: Boolean = false,
    val liveInterface: LiveInterface = LiveInterface.AUTO,
    val contactsEnabled: Boolean = false,
    val onboardingDone: Boolean = false,
    val accessibilityDisclosureAccepted: Boolean = false,
)
