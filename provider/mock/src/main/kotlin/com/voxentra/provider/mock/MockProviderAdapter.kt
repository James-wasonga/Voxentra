package com.voxentra.provider.mock

import android.content.Context
import com.voxentra.core.interaction.AdapterResult
import com.voxentra.core.interaction.FailureReason
import com.voxentra.core.interaction.ForegroundTracker
import com.voxentra.core.interaction.ProviderAdapter
import com.voxentra.core.interaction.ProviderScreen
import com.voxentra.core.interaction.ScreenContext
import com.voxentra.core.model.CapabilityEvidence
import com.voxentra.core.model.CapabilityLevel
import com.voxentra.core.model.EvidenceSource
import com.voxentra.core.model.GuidanceTopic
import com.voxentra.core.model.PaymentType
import com.voxentra.core.model.ProviderCapabilities
import com.voxentra.core.model.Reply
import com.voxentra.core.model.ResolvedRecipient
import com.voxentra.core.model.TransactionDraft
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn

/**
 * Adapter for the in-app simulator. Grants every capability with SIMULATION evidence so the full
 * voice-driven experience can be demonstrated without real money. Submit/authorize are not exposed.
 */
class MockProviderAdapter(
    private val appPackage: String,
    scope: CoroutineScope,
    private val engine: MockProviderEngine = MockProviderEngine.shared,
    private val visibleActivity: StateFlow<String?> = ForegroundTracker.topActivity,
    private val launcher: () -> Boolean,
) : ProviderAdapter {

    override val id = ID
    override val isSimulation = true
    override val packageNames = setOf(appPackage)

    private val ev = CapabilityEvidence(EvidenceSource.SIMULATION, "Voxentra simulator (provider:mock), fully controlled by Voxentra", "2026-12-15")
    private val caps = ProviderCapabilities(
        id, CapabilityLevel.entries.filter { it != CapabilityLevel.UNSUPPORTED }.associateWith { ev },
    )

    override fun capabilities() = caps

    override val screen: StateFlow<ScreenContext> = combine(engine.state, visibleActivity) { st, top ->
        val visible = top == ACTIVITY_NAME
        ScreenContext(
            providerId = id,
            screen = if (!visible) ProviderScreen.NOT_VISIBLE else map(st.screen),
            foregroundPackage = if (visible) appPackage else null,
            revision = st.revision,
            observable = true,
        )
    }.stateIn(scope, SharingStarted.Eagerly, ScreenContext(id, ProviderScreen.NOT_VISIBLE, null, 0, true))

    override suspend fun launch(): AdapterResult =
        if (launcher()) AdapterResult.Done else AdapterResult.Failed(FailureReason.LAUNCH_BLOCKED)

    override suspend fun navigate(type: PaymentType): AdapterResult =
        if (engine.navigate(type.mockScreen())) AdapterResult.Done else AdapterResult.Failed(FailureReason.UNEXPECTED_SCREEN)

    override suspend fun prepare(draft: TransactionDraft): AdapterResult {
        val values = buildMap {
            draft.amount?.let { put(MockField.AMOUNT, it.wholeShillings.toString()) }
            when (val r = draft.recipient) {
                is ResolvedRecipient.Phone -> put(MockField.PHONE, r.phone.local)
                ResolvedRecipient.OwnNumber -> put(MockField.PHONE, OWN_NUMBER)
                null -> Unit
            }
            draft.till?.let { put(MockField.TILL, it) }
            draft.businessNumber?.let { put(MockField.BUSINESS, it) }
            draft.accountRef?.let { put(MockField.ACCOUNT, it) }
        }
        for ((f, v) in values) {
            if (f !in engine.requiredFields(draft.type.mockScreen())) continue
            if (!engine.setField(f, v)) return AdapterResult.Failed(FailureReason.FIELD_NOT_FOUND)
        }
        return AdapterResult.Done
    }

    override fun guidance(topic: GuidanceTopic, draft: TransactionDraft?): List<Reply> = listOf(
        Reply(
            "In the simulator, check the details, tap Continue, then Proceed to authorization. No real money moves.",
            "Kwenye kiigaji, kagua maelezo, bonyeza Endelea, kisha Endelea kwenye idhini. Hakuna pesa halisi inayotumwa.",
        ),
    )

    override fun safeStop() = Unit // in-process simulator has no in-flight interaction to abort

    /** Start every simulated handoff from a clean simulator (no leftover fields or results). */
    fun resetSimulator() = engine.clear()

    /** Simulated result for the session. Always labelled simulated; never a provider-verified result. */
    val simulatedOutcome get() = engine.state.value.outcome

    companion object {
        fun create(context: Context, scope: CoroutineScope) = MockProviderAdapter(context.packageName, scope) {
            ForegroundTracker.appVisible &&
                runCatching { context.startActivity(MockProviderActivity.intent(context)); true }.getOrDefault(false)
        }

        /** Simple name of the simulator activity as reported by ForegroundTracker. */
        val ACTIVITY_NAME: String = MockProviderActivity::class.java.simpleName

        const val ID = "mock"
        const val OWN_NUMBER = "MYNUMBER"

        fun map(s: MockScreen): ProviderScreen = when (s) {
            MockScreen.HOME -> ProviderScreen.HOME
            MockScreen.LIPA_MENU, MockScreen.BALANCE -> ProviderScreen.MENU
            MockScreen.SEND_MONEY -> ProviderScreen.SEND_MONEY_FORM
            MockScreen.BUY_GOODS -> ProviderScreen.BUY_GOODS_FORM
            MockScreen.PAYBILL -> ProviderScreen.PAYBILL_FORM
            MockScreen.AIRTIME -> ProviderScreen.AIRTIME_FORM
            MockScreen.CONFIRM -> ProviderScreen.CONFIRMATION
            MockScreen.AUTHORIZATION -> ProviderScreen.SENSITIVE_AUTHORIZATION
            MockScreen.RESULT -> ProviderScreen.RESULT
        }
    }
}

fun PaymentType.mockScreen(): MockScreen = when (this) {
    PaymentType.SEND_MONEY -> MockScreen.SEND_MONEY
    PaymentType.BUY_GOODS -> MockScreen.BUY_GOODS
    PaymentType.PAYBILL -> MockScreen.PAYBILL
    PaymentType.AIRTIME -> MockScreen.AIRTIME
}
