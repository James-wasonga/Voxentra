package com.voxentra.provider.mock

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** Screens of the simulated provider. Nothing here talks to a real provider or moves money. */
enum class MockScreen { HOME, SEND_MONEY, LIPA_MENU, BUY_GOODS, PAYBILL, AIRTIME, BALANCE, CONFIRM, AUTHORIZATION, RESULT }

enum class MockField { PHONE, AMOUNT, TILL, BUSINESS, ACCOUNT }

enum class MockOutcome { APPROVED_SIMULATED, DECLINED_SIMULATED }

data class MockProviderState(
    val screen: MockScreen = MockScreen.HOME,
    val formScreen: MockScreen? = null,
    val fields: Map<MockField, String> = emptyMap(),
    val outcome: MockOutcome? = null,
    val reference: String? = null,
    /** Monotonic counter so observers can detect any change (used by stale-screen checks). */
    val revision: Long = 0,
)

/**
 * Simulated provider. Two classes of operation exist:
 *  - [navigate] / [setField] / [clear]: may be driven by Voxentra (assisted navigation & field preparation).
 *  - [userSubmitForm] / [userAuthorize] / [userDecline]: ONLY wired to on-screen buttons the user taps.
 *    The adapter interface never exposes these, mirroring the rule that Voxentra never submits.
 */
class MockProviderEngine(private val referenceGenerator: () -> String = { "SIM" + (100000..999999).random() }) {
    private val _state = MutableStateFlow(MockProviderState())
    val state: StateFlow<MockProviderState> = _state.asStateFlow()

    fun navigate(screen: MockScreen): Boolean {
        if (screen !in NAVIGABLE) return false
        _state.update {
            MockProviderState(screen = screen, formScreen = screen.takeIf { s -> s in FORMS }, revision = it.revision + 1)
        }
        return true
    }

    fun setField(field: MockField, value: String): Boolean {
        val s = _state.value
        val form = s.formScreen ?: return false
        if (s.screen != form || field !in FIELDS.getValue(form)) return false
        if (value.length > 20 || value.any { !it.isLetterOrDigit() }) return false
        _state.update { it.copy(fields = it.fields + (field to value), revision = it.revision + 1) }
        return true
    }

    fun clear() = _state.update { MockProviderState(revision = it.revision + 1) }

    fun requiredFields(screen: MockScreen): Set<MockField> = FIELDS[screen].orEmpty()

    fun isFormComplete(): Boolean {
        val s = _state.value
        val form = s.formScreen ?: return false
        return FIELDS.getValue(form).all { !s.fields[it].isNullOrBlank() }
    }

    // ---- user-only operations (UI buttons) ----

    fun userSubmitForm(): Boolean {
        if (!isFormComplete() || _state.value.screen !in FORMS) return false
        _state.update { it.copy(screen = MockScreen.CONFIRM, revision = it.revision + 1) }
        return true
    }

    fun userProceedToAuthorization(): Boolean {
        if (_state.value.screen != MockScreen.CONFIRM) return false
        _state.update { it.copy(screen = MockScreen.AUTHORIZATION, revision = it.revision + 1) }
        return true
    }

    fun userAuthorize(): Boolean = finish(MockOutcome.APPROVED_SIMULATED)
    fun userDecline(): Boolean = finish(MockOutcome.DECLINED_SIMULATED)

    private fun finish(o: MockOutcome): Boolean {
        if (_state.value.screen != MockScreen.AUTHORIZATION) return false
        _state.update {
            it.copy(
                screen = MockScreen.RESULT, outcome = o,
                reference = if (o == MockOutcome.APPROVED_SIMULATED) referenceGenerator() else null,
                revision = it.revision + 1,
            )
        }
        return true
    }

    companion object {
        val FORMS = setOf(MockScreen.SEND_MONEY, MockScreen.BUY_GOODS, MockScreen.PAYBILL, MockScreen.AIRTIME)
        val NAVIGABLE = setOf(MockScreen.HOME, MockScreen.LIPA_MENU, MockScreen.BALANCE) + FORMS
        val FIELDS = mapOf(
            MockScreen.SEND_MONEY to setOf(MockField.PHONE, MockField.AMOUNT),
            MockScreen.BUY_GOODS to setOf(MockField.TILL, MockField.AMOUNT),
            MockScreen.PAYBILL to setOf(MockField.BUSINESS, MockField.ACCOUNT, MockField.AMOUNT),
            MockScreen.AIRTIME to setOf(MockField.PHONE, MockField.AMOUNT),
        )

        /** Process-wide simulator instance shared by the simulator UI and the mock adapter. */
        val shared: MockProviderEngine by lazy { MockProviderEngine() }
    }
}
