package com.voxentra.core.storage

import com.voxentra.core.model.PaymentType
import com.voxentra.core.model.ResolvedRecipient
import com.voxentra.core.model.TransactionDraft
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import javax.inject.Inject
import javax.inject.Singleton

enum class HistoryOutcome { HANDOFF_STARTED, CANCELLED, UNKNOWN_RESULT, SIMULATED_APPROVED, SIMULATED_DECLINED, ERROR }

/** Masked description of a draft target, safe for history and display. */
fun TransactionDraft.maskedTarget(): String = when (type) {
    PaymentType.SEND_MONEY, PaymentType.AIRTIME -> when (val r = recipient) {
        is ResolvedRecipient.Phone -> listOfNotNull(r.label, r.phone.masked()).joinToString(" · ")
        ResolvedRecipient.OwnNumber -> "own number"
        null -> "—"
    }
    PaymentType.BUY_GOODS -> "Till ••" + till.orEmpty().takeLast(3)
    PaymentType.PAYBILL -> "PayBill ••" + businessNumber.orEmpty().takeLast(3)
}

@Singleton
class HistoryRepository @Inject constructor(
    private val dao: HistoryDao,
    private val settings: SettingsRepository,
) {
    fun observe(): Flow<List<HistoryEntity>> = dao.observe()

    /** Records only when the user has opted in to history. */
    suspend fun record(draft: TransactionDraft, mode: String, outcome: HistoryOutcome, now: Long = System.currentTimeMillis()) {
        if (!settings.settings.first().historyEnabled) return
        dao.insert(
            HistoryEntity(
                timestampMillis = now, paymentType = draft.type.name, providerId = draft.providerId, mode = mode,
                maskedRecipient = draft.maskedTarget(), amountMinor = draft.amount?.minorUnits, outcome = outcome.name,
            ),
        )
        dao.deleteOlderThan(now - RETENTION_MILLIS)
    }

    suspend fun clear() = dao.clear()

    companion object { const val RETENTION_MILLIS = 90L * 24 * 60 * 60 * 1000 }
}

data class SavedTemplate(val id: Long, val name: String, val type: PaymentType, val masked: String)

/** Decrypted template target used to pre-fill a draft (never displayed in full by default). */
data class TemplateTarget(val type: PaymentType, val target: String, val account: String?)

@Singleton
class TemplateRepository @Inject constructor(
    private val dao: TemplateDao,
    private val cipher: FieldCipher,
) {
    fun observe(): Flow<List<TemplateEntity>> = dao.observe()

    suspend fun save(name: String, type: PaymentType, target: String, account: String?, masked: String): Long =
        dao.upsert(
            TemplateEntity(
                name = name.trim().take(40), paymentType = type.name, encryptedTarget = cipher.encrypt(target),
                encryptedAccount = account?.let(cipher::encrypt), maskedTarget = masked, createdAtMillis = System.currentTimeMillis(),
            ),
        )

    suspend fun load(id: Long): TemplateTarget? {
        val e = dao.get(id) ?: return null
        val target = cipher.decrypt(e.encryptedTarget) ?: return null
        return TemplateTarget(PaymentType.valueOf(e.paymentType), target, e.encryptedAccount?.let(cipher::decrypt))
    }

    suspend fun delete(id: Long) = dao.delete(id)

    suspend fun clear() {
        dao.clear()
        cipher.destroyKey()
    }
}

/** Erase everything Voxentra stores locally (Settings → Erase local data). */
@Singleton
class LocalDataEraser @Inject constructor(
    private val db: VoxentraDatabase,
    private val settings: SettingsRepository,
    private val cipher: FieldCipher,
) {
    suspend fun eraseAll() {
        db.history().clear()
        db.templates().clear()
        db.capabilities().clear()
        cipher.destroyKey()
        settings.clear()
    }
}
