package com.voxentra.feature.review

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.voxentra.core.model.OperatingMode
import com.voxentra.core.model.PaymentType
import com.voxentra.core.model.Reply
import com.voxentra.core.model.ResolvedRecipient
import com.voxentra.core.model.SessionState
import com.voxentra.core.model.TransactionDraft
import com.voxentra.core.security.HandoffDecision.Reason
import com.voxentra.core.security.ReviewToken
import com.voxentra.feature.assistant.AssistantCoordinator
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import javax.inject.Inject

sealed interface ReviewMessage {
    data object Expired : ReviewMessage
    data object AuthRequired : ReviewMessage
    data class Refused(val code: String) : ReviewMessage
}

data class ReviewUiState(
    val draft: TransactionDraft? = null,
    val mode: OperatingMode = OperatingMode.MOCK,
    val authRequired: Boolean = true,
    val authenticated: Boolean = false,
    val noDeviceLock: Boolean = false,
    val askDuplicate: Boolean = false,
    val busy: Boolean = false,
    val message: ReviewMessage? = null,
    val secondsLeft: Int = 0,
    val closed: Boolean = false,
)

@HiltViewModel
class ReviewViewModel @Inject constructor(private val coordinator: AssistantCoordinator) : ViewModel() {

    private val _state = MutableStateFlow(ReviewUiState())
    val state: StateFlow<ReviewUiState> = _state.asStateFlow()
    private var token: ReviewToken? = null
    private var ticker: Job? = null

    init {
        // Any change to the draft while reviewing (e.g. a new voice correction) invalidates this review.
        viewModelScope.launch {
            coordinator.session.draft.collect { d ->
                val t = token ?: return@collect
                if (d == null) { close(); return@collect }
                if (d.id != t.draftId || d.version != t.draftVersion) reissue(ReviewMessage.Expired)
            }
        }
    }

    fun open() {
        if (token != null) return
        reissue(null)
    }

    private fun reissue(msg: ReviewMessage?) {
        val t = coordinator.openReview()
        if (t == null) { close(); return }
        token = t
        _state.update {
            it.copy(
                draft = coordinator.session.draft.value,
                mode = coordinator.settings.operatingMode,
                authRequired = coordinator.session.policy.requireDeviceAuth,
                authenticated = false,
                message = msg,
                askDuplicate = false,
            )
        }
        ticker?.cancel()
        ticker = viewModelScope.launch {
            while (isActive) {
                val left = ((t.expiresAtMillis - System.currentTimeMillis()) / 1000).toInt().coerceAtLeast(0)
                _state.update { it.copy(secondsLeft = left) }
                if (left == 0) { reissue(ReviewMessage.Expired); return@launch }
                delay(1000)
            }
        }
    }

    suspend fun authenticate(auth: DeviceAuthenticator, title: String, subtitle: String) {
        val t = token ?: return
        when (auth.authenticate(title, subtitle)) {
            AuthResult.Success -> {
                val ok = coordinator.onDeviceAuthenticated(t)
                _state.update { it.copy(authenticated = ok, noDeviceLock = false, message = if (ok) null else ReviewMessage.Expired) }
                // One step: a successful unlock continues straight to M-PESA (no second tap).
                if (ok) handoff(acknowledgeDuplicate = false) else reissue(ReviewMessage.Expired)
            }
            is AuthResult.Unavailable -> _state.update { it.copy(noDeviceLock = true) }
            AuthResult.Cancelled -> Unit
            is AuthResult.Error -> _state.update { it.copy(message = ReviewMessage.Refused("auth")) }
        }
    }

    fun handoff(acknowledgeDuplicate: Boolean) {
        val t = token ?: return
        if (_state.value.busy) return
        _state.update { it.copy(busy = true, askDuplicate = false, message = null) }
        viewModelScope.launch {
            val reason = coordinator.handoff(t, acknowledgeDuplicate)
            _state.update { it.copy(busy = false) }
            when (reason) {
                null -> { token = null; close() }
                Reason.DUPLICATE_RECENT -> _state.update { it.copy(askDuplicate = true) }
                Reason.AUTH_REQUIRED -> _state.update { it.copy(message = ReviewMessage.AuthRequired) }
                Reason.TOKEN_EXPIRED, Reason.STALE_VERSION, Reason.TOKEN_MISMATCH, Reason.TOKEN_ALREADY_USED, Reason.WRONG_STATE ->
                    reissue(ReviewMessage.Expired)
                Reason.DRAFT_EXPIRED, Reason.NO_DRAFT -> close()
                Reason.DEBOUNCED, Reason.IN_PROGRESS -> Unit // double tap: ignore silently
            }
        }
    }

    fun dismissDuplicate() = _state.update { it.copy(askDuplicate = false) }

    fun readAloud() {
        val d = _state.value.draft ?: return
        coordinator.readAloud(summary(d))
    }

    fun cancel() { coordinator.cancel(); close() }

    fun dismissed() {
        ticker?.cancel()
        // Leaving review without handoff: back to the draft (state returns to DRAFT on next change).
        if (coordinator.session.state.value == SessionState.REVIEW || coordinator.session.state.value == SessionState.USER_AUTHENTICATED) {
            coordinator.reviewDismissed()
        }
    }

    private fun close() {
        ticker?.cancel()
        _state.update { it.copy(closed = true) }
    }

    companion object {
        /** Masked, spoken summary. Digits of phone numbers are never read in full. */
        fun summary(d: TransactionDraft): Reply {
            val amt = d.amount?.display() ?: ""
            return when (d.type) {
                PaymentType.SEND_MONEY -> Reply("Send $amt to ${who(d, false)}.", "Tuma $amt kwa ${who(d, true)}.")
                PaymentType.AIRTIME -> Reply("Buy airtime of $amt for ${who(d, false)}.", "Nunua airtime ya $amt kwa ${who(d, true)}.")
                PaymentType.BUY_GOODS -> Reply("Pay $amt to till ${d.till}.", "Lipa $amt kwa till ${d.till}.")
                PaymentType.PAYBILL -> Reply(
                    "Pay $amt to business number ${d.businessNumber}, account ${d.accountRef}.",
                    "Lipa $amt kwa namba ya biashara ${d.businessNumber}, akaunti ${d.accountRef}.",
                )
            }
        }

        private fun who(d: TransactionDraft, sw: Boolean): String = when (val r = d.recipient) {
            is ResolvedRecipient.Phone -> listOfNotNull(r.label, (if (sw) "namba inayoishia " else "number ending ") + r.phone.lastThree).joinToString(", ")
            ResolvedRecipient.OwnNumber -> if (sw) "namba yako" else "your own number"
            null -> ""
        }
    }
}
