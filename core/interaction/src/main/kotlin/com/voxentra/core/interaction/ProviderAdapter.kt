package com.voxentra.core.interaction

import com.voxentra.core.model.CapabilityLevel
import com.voxentra.core.model.GuidanceTopic
import com.voxentra.core.model.PaymentType
import com.voxentra.core.model.ProviderCapabilities
import com.voxentra.core.model.Reply
import com.voxentra.core.model.TransactionDraft
import kotlinx.coroutines.flow.StateFlow

/** Screens Voxentra can recognise in a provider interface (Screen Context Intelligence). */
enum class ProviderScreen {
    /** Provider is not in the foreground. */
    NOT_VISIBLE,
    HOME, MENU,
    SEND_MONEY_FORM, BUY_GOODS_FORM, PAYBILL_FORM, AIRTIME_FORM,
    /** Provider's own confirmation of details. Voxentra never presses anything here. */
    CONFIRMATION,
    /** PIN/OTP/authorization. Microphone and observation must be paused. */
    SENSITIVE_AUTHORIZATION,
    RESULT,
    /** Visible but not recognised: treated as unexpected. */
    UNKNOWN,
}

fun PaymentType.formScreen(): ProviderScreen = when (this) {
    PaymentType.SEND_MONEY -> ProviderScreen.SEND_MONEY_FORM
    PaymentType.BUY_GOODS -> ProviderScreen.BUY_GOODS_FORM
    PaymentType.PAYBILL -> ProviderScreen.PAYBILL_FORM
    PaymentType.AIRTIME -> ProviderScreen.AIRTIME_FORM
}

data class ScreenContext(
    val providerId: String,
    val screen: ProviderScreen,
    /** Package currently in the foreground if known (null when unknown, e.g. no accessibility). */
    val foregroundPackage: String?,
    /** Increments on every observed change; used to detect stale screens between check and act. */
    val revision: Long,
    /** Whether Voxentra can actually observe this provider (false => blind; guided handoff only). */
    val observable: Boolean,
)

sealed interface AdapterResult {
    data object Done : AdapterResult
    /** The capability for this step is not granted; [guidance] tells the user what to do instead. */
    data class NotPermitted(val level: CapabilityLevel, val guidance: List<Reply>) : AdapterResult
    data class Failed(val reason: FailureReason) : AdapterResult
}

enum class FailureReason { NOT_INSTALLED, LAUNCH_BLOCKED, UNEXPECTED_SCREEN, APP_SWITCHED, SENSITIVE_SCREEN, TIMEOUT, FIELD_NOT_FOUND, STALE_DRAFT, PERMISSION_LOST, NO_CONSENT, WRONG_PACKAGE }

/**
 * Universal Payment Interface Adapter contract (spec §9). Each adapter declares capabilities with
 * evidence; operations whose capability is not granted must return [AdapterResult.NotPermitted]
 * without touching the provider. Adapters expose no submit/confirm/authorize operation.
 */
interface ProviderAdapter {
    val id: String
    val isSimulation: Boolean
    /** Expected provider package(s); actions are refused if the foreground package differs. */
    val packageNames: Set<String>

    fun capabilities(): ProviderCapabilities
    val screen: StateFlow<ScreenContext>

    suspend fun launch(): AdapterResult
    suspend fun navigate(type: PaymentType): AdapterResult
    suspend fun prepare(draft: TransactionDraft): AdapterResult

    /** Manual steps for the user (spoken + shown). Never contains secrets. */
    fun guidance(topic: GuidanceTopic, draft: TransactionDraft?): List<Reply>

    /** Stop any in-flight interaction immediately (cancel, sensitive screen, app switch). */
    fun safeStop()
}
