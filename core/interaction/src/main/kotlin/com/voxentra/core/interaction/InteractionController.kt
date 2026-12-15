package com.voxentra.core.interaction

import com.voxentra.core.model.CapabilityLevel
import com.voxentra.core.model.GuidanceTopic
import com.voxentra.core.model.PaymentType
import com.voxentra.core.model.PlannedAction
import com.voxentra.core.model.Reply
import com.voxentra.core.model.SessionState
import com.voxentra.core.model.TransactionDraft
import com.voxentra.core.security.TransactionSession
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/** User consents relevant to interaction (spec §2: separate, explicit, revocable). */
data class InteractionConsent(
    /** Prominent accessibility disclosure accepted AND service enabled (needed for live assisted actions). */
    val assistedInteraction: Boolean,
)

sealed interface ActionOutcome {
    data object Executed : ActionOutcome
    /** Could not/may not act: tell the user these manual steps instead (guided handoff). */
    data class Guided(val steps: List<Reply>, val level: CapabilityLevel?) : ActionOutcome
    data class Refused(val reason: FailureReason) : ActionOutcome
    /** Interaction stopped for safety mid-way (unexpected screen, app switch, sensitive screen...). */
    data class Stopped(val reason: FailureReason) : ActionOutcome
    /** Not an interaction action; the UI layer handles it (review, help, cancel). */
    data object HandledByUi : ActionOutcome
}

/**
 * Executes only typed, allowlisted [PlannedAction]s. Before each step it checks session state,
 * draft version, capability, consent, foreground package and expected screen; after each step it
 * re-checks the screen within a timeout and stops on anything unexpected (spec §9).
 */
class InteractionController(
    private val session: TransactionSession,
    private val stepTimeoutMillis: Long = 6_000,
) {

    suspend fun execute(action: PlannedAction, adapter: ProviderAdapter, consent: InteractionConsent): ActionOutcome = when (action) {
        PlannedAction.LaunchProvider -> launch(adapter)
        is PlannedAction.NavigateTo -> navigate(action.type, adapter, consent)
        is PlannedAction.PrepareFields -> prepare(action, adapter, consent)
        is PlannedAction.ShowGuidance -> ActionOutcome.Guided(adapter.guidance(action.topic, session.draft.value), null)
        PlannedAction.OpenReview, PlannedAction.Proceed, PlannedAction.ShowHelp, PlannedAction.CancelSession -> {
            if (action == PlannedAction.CancelSession) adapter.safeStop()
            ActionOutcome.HandledByUi
        }
    }

    /**
     * Navigation/preparation are allowed before handoff and during PREPARING (the user-tapped,
     * token-verified step after review). Never after the provider has taken over (HANDOFF onwards).
     */
    private fun preHandoff(): Boolean = session.state.value.let { it.isPreHandoff || it.isTerminal || it == SessionState.PREPARING }

    private suspend fun launch(adapter: ProviderAdapter): ActionOutcome {
        if (session.state.value == SessionState.AWAITING_PROVIDER) return ActionOutcome.Refused(FailureReason.SENSITIVE_SCREEN)
        if (!adapter.capabilities().allows(CapabilityLevel.SUPPORTED_LAUNCH)) {
            return ActionOutcome.Guided(adapter.guidance(GuidanceTopic.INSTALL_PROVIDER, null), CapabilityLevel.SUPPORTED_LAUNCH)
        }
        return when (val r = adapter.launch()) {
            AdapterResult.Done -> ActionOutcome.Executed
            is AdapterResult.NotPermitted -> ActionOutcome.Guided(r.guidance, r.level)
            is AdapterResult.Failed -> ActionOutcome.Refused(r.reason)
        }
    }

    private suspend fun navigate(type: PaymentType, adapter: ProviderAdapter, consent: InteractionConsent): ActionOutcome {
        if (!preHandoff()) return ActionOutcome.Refused(FailureReason.STALE_DRAFT)
        val caps = adapter.capabilities()
        val topic = type.guidanceTopic()
        if (!caps.allows(CapabilityLevel.PERMITTED_ASSISTED_NAVIGATION)) {
            // Launch (if allowed) then guide the user to the right menu themselves.
            if (caps.allows(CapabilityLevel.SUPPORTED_LAUNCH) && adapter.screen.value.screen == ProviderScreen.NOT_VISIBLE) adapter.launch()
            return ActionOutcome.Guided(adapter.guidance(topic, session.draft.value), CapabilityLevel.PERMITTED_ASSISTED_NAVIGATION)
        }
        if (!adapter.isSimulation && !consent.assistedInteraction) return ActionOutcome.Refused(FailureReason.NO_CONSENT)

        var ctx = adapter.screen.value
        if (ctx.screen == ProviderScreen.NOT_VISIBLE) {
            if (adapter.launch() != AdapterResult.Done) return ActionOutcome.Refused(FailureReason.LAUNCH_BLOCKED)
            ctx = awaitScreen(adapter) { it.screen != ProviderScreen.NOT_VISIBLE } ?: return stop(adapter, FailureReason.TIMEOUT)
        }
        checkSafe(ctx, adapter, allowed = NAVIGABLE_FROM)?.let { return stop(adapter, it) }
        if (ctx.screen == type.formScreen()) return ActionOutcome.Executed

        return when (val r = adapter.navigate(type)) {
            AdapterResult.Done -> {
                val after = awaitScreen(adapter) { it.screen == type.formScreen() || it.screen in DANGER }
                    ?: return stop(adapter, FailureReason.TIMEOUT)
                checkSafe(after, adapter, allowed = setOf(type.formScreen()))?.let { stop(adapter, it) } ?: ActionOutcome.Executed
            }
            is AdapterResult.NotPermitted -> ActionOutcome.Guided(r.guidance, r.level)
            is AdapterResult.Failed -> stop(adapter, r.reason)
        }
    }

    private suspend fun prepare(action: PlannedAction.PrepareFields, adapter: ProviderAdapter, consent: InteractionConsent): ActionOutcome {
        val d: TransactionDraft = session.draft.value ?: return ActionOutcome.Refused(FailureReason.STALE_DRAFT)
        if (d.id != action.draftId || d.version != action.draftVersion || !d.isComplete || session.isDraftExpired()) {
            return ActionOutcome.Refused(FailureReason.STALE_DRAFT)
        }
        if (!preHandoff()) return ActionOutcome.Refused(FailureReason.STALE_DRAFT)
        if (!adapter.capabilities().allows(CapabilityLevel.PERMITTED_FIELD_PREPARATION)) {
            return ActionOutcome.Guided(adapter.guidance(d.type.guidanceTopic(), d), CapabilityLevel.PERMITTED_FIELD_PREPARATION)
        }
        if (!adapter.isSimulation && !consent.assistedInteraction) return ActionOutcome.Refused(FailureReason.NO_CONSENT)
        val before = adapter.screen.value
        checkSafe(before, adapter, allowed = setOf(d.type.formScreen()))?.let { return stop(adapter, it) }

        val r = withTimeoutOrNull(stepTimeoutMillis) { adapter.prepare(d) } ?: return stop(adapter, FailureReason.TIMEOUT)
        return when (r) {
            AdapterResult.Done -> {
                // Re-check: still on the same form, same package, nothing sensitive appeared, draft unchanged.
                val after = adapter.screen.value
                val cur = session.draft.value
                when {
                    cur?.id != d.id || cur.version != d.version -> stop(adapter, FailureReason.STALE_DRAFT)
                    else -> checkSafe(after, adapter, allowed = setOf(d.type.formScreen()))?.let { stop(adapter, it) } ?: ActionOutcome.Executed
                }
            }
            is AdapterResult.NotPermitted -> ActionOutcome.Guided(r.guidance, r.level)
            is AdapterResult.Failed -> stop(adapter, r.reason)
        }
    }

    /** Returns a failure reason if the context is not safe to act on, else null. */
    private fun checkSafe(ctx: ScreenContext, adapter: ProviderAdapter, allowed: Set<ProviderScreen>): FailureReason? = when {
        ctx.screen == ProviderScreen.SENSITIVE_AUTHORIZATION -> FailureReason.SENSITIVE_SCREEN
        ctx.screen == ProviderScreen.NOT_VISIBLE -> FailureReason.APP_SWITCHED
        ctx.foregroundPackage != null && ctx.foregroundPackage !in adapter.packageNames -> FailureReason.WRONG_PACKAGE
        !ctx.observable && !adapter.isSimulation -> FailureReason.UNEXPECTED_SCREEN
        ctx.screen !in allowed -> FailureReason.UNEXPECTED_SCREEN
        else -> null
    }

    private suspend fun awaitScreen(adapter: ProviderAdapter, predicate: (ScreenContext) -> Boolean): ScreenContext? =
        withTimeoutOrNull(stepTimeoutMillis) { adapter.screen.first(predicate) }

    private fun stop(adapter: ProviderAdapter, reason: FailureReason): ActionOutcome {
        adapter.safeStop()
        return ActionOutcome.Stopped(reason)
    }

    companion object {
        val NAVIGABLE_FROM = setOf(
            ProviderScreen.HOME, ProviderScreen.MENU, ProviderScreen.SEND_MONEY_FORM, ProviderScreen.BUY_GOODS_FORM,
            ProviderScreen.PAYBILL_FORM, ProviderScreen.AIRTIME_FORM, ProviderScreen.RESULT,
        )
        val DANGER = setOf(ProviderScreen.SENSITIVE_AUTHORIZATION, ProviderScreen.CONFIRMATION, ProviderScreen.UNKNOWN, ProviderScreen.NOT_VISIBLE)
    }
}

fun PaymentType.guidanceTopic(): GuidanceTopic = when (this) {
    PaymentType.SEND_MONEY -> GuidanceTopic.SEND_MONEY
    PaymentType.BUY_GOODS -> GuidanceTopic.BUY_GOODS
    PaymentType.PAYBILL -> GuidanceTopic.PAYBILL
    PaymentType.AIRTIME -> GuidanceTopic.AIRTIME
}
