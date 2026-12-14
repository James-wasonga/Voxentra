package com.voxentra.core.security

import com.voxentra.core.model.OutcomeSource
import com.voxentra.core.model.SessionState
import com.voxentra.core.model.SessionState.AWAITING_PROVIDER
import com.voxentra.core.model.SessionState.CANCELLED
import com.voxentra.core.model.SessionState.CLARIFYING
import com.voxentra.core.model.SessionState.DRAFT
import com.voxentra.core.model.SessionState.ERROR
import com.voxentra.core.model.SessionState.HANDOFF
import com.voxentra.core.model.SessionState.IDLE
import com.voxentra.core.model.SessionState.LISTENING
import com.voxentra.core.model.SessionState.PARSING
import com.voxentra.core.model.SessionState.PREPARING
import com.voxentra.core.model.SessionState.REVIEW
import com.voxentra.core.model.SessionState.UNKNOWN_RESULT
import com.voxentra.core.model.SessionState.USER_AUTHENTICATED
import com.voxentra.core.model.SessionState.VERIFIED_RESULT
import com.voxentra.core.model.TransactionDraft
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.security.SecureRandom

/** Monotonic-ish clock abstraction so expiry and debounce are testable. */
fun interface Clock { fun now(): Long }

/**
 * One-time token binding an explicit on-screen review to an exact draft version.
 * Consumed by the first successful handoff; any later use is a replay and is refused.
 */
data class ReviewToken(
    val draftId: String,
    val draftVersion: Int,
    val fingerprint: String,
    val nonce: String,
    val issuedAtMillis: Long,
    val expiresAtMillis: Long,
)

sealed interface HandoffDecision {
    data class Allowed(val draft: TransactionDraft) : HandoffDecision
    data class Refused(val reason: Reason) : HandoffDecision

    enum class Reason {
        NO_DRAFT, WRONG_STATE, TOKEN_MISMATCH, STALE_VERSION, TOKEN_EXPIRED, TOKEN_ALREADY_USED,
        DRAFT_EXPIRED, DEBOUNCED, DUPLICATE_RECENT, AUTH_REQUIRED, IN_PROGRESS,
    }
}

data class SessionPolicy(
    /** Draft lifetime from creation. */
    val draftTtlMillis: Long = 5 * 60_000L,
    /** Review token lifetime. */
    val reviewTtlMillis: Long = 2 * 60_000L,
    /** Minimum interval between two handoff attempts (double-tap / repeated voice command). */
    val debounceMillis: Long = 1_500L,
    /** Same content handed off within this window needs explicit "send again" acknowledgement. */
    val duplicateWindowMillis: Long = 10 * 60_000L,
    /** If true, device authentication is required between review and handoff. */
    val requireDeviceAuth: Boolean = false,
)

/**
 * Transaction session state machine (spec §10).
 *
 * IDLE → LISTENING → PARSING → CLARIFYING|DRAFT → REVIEW → USER_AUTHENTICATED(optional)
 *   → PREPARING/HANDOFF → AWAITING_PROVIDER → UNKNOWN_RESULT|VERIFIED_RESULT.
 * CANCELLED/ERROR reachable from every pre-handoff state. Thread-safe via a single monitor.
 */
class TransactionSession(
    private val clock: Clock = Clock { System.currentTimeMillis() },
    var policy: SessionPolicy = SessionPolicy(),
    private val random: SecureRandom = SecureRandom(),
) {
    private val lock = Any()
    private val _state = MutableStateFlow(IDLE)
    val state: StateFlow<SessionState> = _state.asStateFlow()

    private val _draft = MutableStateFlow<TransactionDraft?>(null)
    val draft: StateFlow<TransactionDraft?> = _draft.asStateFlow()

    private var token: ReviewToken? = null
    private val consumedNonces = LinkedHashSet<String>()
    private var authenticatedForVersion: Pair<String, Int>? = null
    private var lastHandoffAttemptAt = Long.MIN_VALUE / 2
    private val recentHandoffs = ArrayDeque<Pair<String, Long>>()
    private var handoffInProgress = false

    var lastOutcomeSource: OutcomeSource = OutcomeSource.NONE
        private set

    // ------------------------------------------------------------------ voice states

    fun onListening() = synchronized(lock) {
        if (_state.value.isPreHandoff || _state.value.isTerminal) {
            if (_state.value.isTerminal) reset()
            if (_state.value in setOf(IDLE, CLARIFYING, DRAFT, REVIEW, USER_AUTHENTICATED)) _state.value = LISTENING
        }
    }

    fun onParsing() = synchronized(lock) { if (_state.value == LISTENING) _state.value = PARSING }

    /** Recogniser ended without input: return to where we were. */
    fun onListeningAborted() = synchronized(lock) {
        if (_state.value == LISTENING || _state.value == PARSING) {
            _state.value = when {
                _draft.value == null -> IDLE
                token != null -> resumeReviewState()
                _draft.value?.isComplete == true -> DRAFT
                else -> CLARIFYING
            }
        }
    }

    fun onClarifying() = synchronized(lock) { if (_state.value.isPreHandoff) _state.value = CLARIFYING }

    // ------------------------------------------------------------------ drafts

    fun newDraftId(): String = ByteArray(9).also(random::nextBytes).joinToString("") { "%02x".format(it) }

    /**
     * Install or replace the draft. Any change of content increments the version and
     * invalidates review and authentication (spec §10 "Any edit invalidates confirmation").
     */
    fun putDraft(next: TransactionDraft): TransactionDraft = synchronized(lock) {
        check(_state.value.isPreHandoff || _state.value.isTerminal) { "Cannot edit draft after handoff" }
        if (_state.value.isTerminal) reset()
        val cur = _draft.value
        val stored = when {
            cur == null || cur.id != next.id -> next.copy(version = 1)
            cur.fingerprint() == next.fingerprint() -> cur
            else -> next.copy(version = cur.version + 1, createdAtMillis = cur.createdAtMillis, expiresAtMillis = cur.expiresAtMillis)
        }
        val changed = cur == null || stored.version != cur.version || stored.id != cur.id
        if (changed) invalidateReview()
        _draft.value = stored
        _state.value = when {
            !changed && token != null -> resumeReviewState()
            stored.isComplete -> DRAFT
            else -> CLARIFYING
        }
        stored
    }

    fun isDraftExpired(): Boolean = _draft.value?.let { clock.now() >= it.expiresAtMillis } ?: false

    // ------------------------------------------------------------------ review / auth

    /** User opened the explicit review screen. Returns a one-time token bound to this draft version. */
    fun openReview(): ReviewToken? = synchronized(lock) {
        val d = _draft.value ?: return null
        if (!d.isComplete || isDraftExpired() || !_state.value.isPreHandoff) return null
        val t = ReviewToken(
            d.id, d.version, d.fingerprint(),
            nonce = ByteArray(16).also(random::nextBytes).joinToString("") { "%02x".format(it) },
            issuedAtMillis = clock.now(),
            expiresAtMillis = minOf(clock.now() + policy.reviewTtlMillis, d.expiresAtMillis),
        )
        token = t
        authenticatedForVersion = null
        _state.value = REVIEW
        t
    }

    fun currentToken(): ReviewToken? = synchronized(lock) { token }

    /** Device authentication succeeded for exactly this token. */
    fun onDeviceAuthenticated(t: ReviewToken): Boolean = synchronized(lock) {
        if (!tokenMatches(t) || _state.value != REVIEW) return false
        authenticatedForVersion = t.draftId to t.draftVersion
        _state.value = USER_AUTHENTICATED
        true
    }

    // ------------------------------------------------------------------ handoff

    /**
     * Gate for the single, user-tapped handoff action. Enforces: matching unexpired one-time token,
     * current draft version, debounce, mutex, duplicate detection and optional device auth.
     * On success the token is consumed and state moves to PREPARING.
     */
    fun beginHandoff(t: ReviewToken, acknowledgeDuplicate: Boolean = false): HandoffDecision = synchronized(lock) {
        val now = clock.now()
        val d = _draft.value ?: return HandoffDecision.Refused(HandoffDecision.Reason.NO_DRAFT)
        if (now - lastHandoffAttemptAt < policy.debounceMillis) return HandoffDecision.Refused(HandoffDecision.Reason.DEBOUNCED)
        lastHandoffAttemptAt = now
        if (handoffInProgress) return HandoffDecision.Refused(HandoffDecision.Reason.IN_PROGRESS)
        if (t.nonce in consumedNonces) return HandoffDecision.Refused(HandoffDecision.Reason.TOKEN_ALREADY_USED)
        if (_state.value != REVIEW && _state.value != USER_AUTHENTICATED) return HandoffDecision.Refused(HandoffDecision.Reason.WRONG_STATE)
        val cur = token ?: return HandoffDecision.Refused(HandoffDecision.Reason.TOKEN_MISMATCH)
        if (cur.nonce != t.nonce || t.draftId != d.id) return HandoffDecision.Refused(HandoffDecision.Reason.TOKEN_MISMATCH)
        if (t.draftVersion != d.version || t.fingerprint != d.fingerprint()) return HandoffDecision.Refused(HandoffDecision.Reason.STALE_VERSION)
        if (now >= d.expiresAtMillis) return HandoffDecision.Refused(HandoffDecision.Reason.DRAFT_EXPIRED)
        if (now >= t.expiresAtMillis) return HandoffDecision.Refused(HandoffDecision.Reason.TOKEN_EXPIRED)
        if (policy.requireDeviceAuth && authenticatedForVersion != (d.id to d.version)) {
            return HandoffDecision.Refused(HandoffDecision.Reason.AUTH_REQUIRED)
        }
        pruneRecent(now)
        val fp = d.fingerprint()
        if (!acknowledgeDuplicate && recentHandoffs.any { it.first == fp }) {
            return HandoffDecision.Refused(HandoffDecision.Reason.DUPLICATE_RECENT)
        }
        consumedNonces += t.nonce
        if (consumedNonces.size > 64) consumedNonces.remove(consumedNonces.first())
        token = null
        handoffInProgress = true
        recentHandoffs.addLast(fp to now)
        _state.value = PREPARING
        HandoffDecision.Allowed(d)
    }

    private fun pruneRecent(now: Long) {
        while (recentHandoffs.isNotEmpty() && now - recentHandoffs.first().second > policy.duplicateWindowMillis) recentHandoffs.removeFirst()
    }

    fun onHandoffLaunched() = synchronized(lock) { if (_state.value == PREPARING) _state.value = HANDOFF }

    /** The provider now owns the flow (PIN entry etc.). Voxentra must stop listening/observing. */
    fun onAwaitingProvider() = synchronized(lock) {
        if (_state.value == HANDOFF || _state.value == PREPARING) _state.value = AWAITING_PROVIDER
    }

    /**
     * Record the outcome. Only an authoritative provider signal yields VERIFIED_RESULT; anything else
     * (including the simulator and the user's own report) yields UNKNOWN_RESULT and the user is told
     * to check M-PESA. Never retried automatically.
     */
    fun onOutcome(source: OutcomeSource) = synchronized(lock) {
        if (_state.value !in setOf(PREPARING, HANDOFF, AWAITING_PROVIDER)) return@synchronized
        lastOutcomeSource = source
        _state.value = if (source == OutcomeSource.PROVIDER_AUTHORITATIVE) VERIFIED_RESULT else UNKNOWN_RESULT
        handoffInProgress = false
    }

    /** Handoff could not start (e.g. app not installed, unexpected screen). Draft is kept, review must be redone. */
    fun onHandoffFailed() = synchronized(lock) {
        if (_state.value == PREPARING || _state.value == HANDOFF) {
            handoffInProgress = false
            recentHandoffs.removeLastOrNull()
            _state.value = ERROR
        }
    }

    // ------------------------------------------------------------------ cancel / reset

    /**
     * Cancel. Before handoff it discards the draft. After handoff it only ends Voxentra's session —
     * it never implies the provider transaction was cancelled. Returns true if a pre-handoff draft was cancelled.
     */
    fun cancel(): Boolean = synchronized(lock) {
        val pre = _state.value.isPreHandoff
        invalidateReview()
        _draft.value = null
        handoffInProgress = false
        _state.value = CANCELLED
        pre
    }

    fun error() = synchronized(lock) {
        invalidateReview()
        handoffInProgress = false
        _state.value = ERROR
    }

    fun reset() = synchronized(lock) {
        invalidateReview()
        _draft.value = null
        handoffInProgress = false
        _state.value = IDLE
    }

    private fun resumeReviewState(): SessionState {
        val d = _draft.value
        return if (d != null && authenticatedForVersion == (d.id to d.version)) USER_AUTHENTICATED else REVIEW
    }

    private fun invalidateReview() {
        token = null
        authenticatedForVersion = null
    }

    private fun tokenMatches(t: ReviewToken): Boolean {
        val cur = token ?: return false
        val d = _draft.value ?: return false
        return cur.nonce == t.nonce && t.draftId == d.id && t.draftVersion == d.version &&
            t.fingerprint == d.fingerprint() && clock.now() < t.expiresAtMillis
    }
}
