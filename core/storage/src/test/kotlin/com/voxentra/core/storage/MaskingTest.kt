package com.voxentra.core.storage

import com.voxentra.core.model.Money
import com.voxentra.core.model.PaymentType
import com.voxentra.core.model.PhoneNumber
import com.voxentra.core.model.ResolvedRecipient
import com.voxentra.core.model.TransactionDraft
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class MaskingTest {
    private fun d(type: PaymentType) = TransactionDraft(
        "x", 1, type, "mock", ResolvedRecipient.Phone(PhoneNumber("+254712345678"), "Brian", true),
        Money.shillings(5), till = "123456", businessNumber = "888880", accountRef = "TEST01", createdAtMillis = 0, expiresAtMillis = 1,
    )

    @Test fun `history never contains full identifiers`() {
        val send = d(PaymentType.SEND_MONEY).maskedTarget()
        assertEquals("Brian · 07•• ••• 678", send)
        assertFalse(send.contains("712345"))
        assertEquals("Till ••456", d(PaymentType.BUY_GOODS).maskedTarget())
        assertEquals("PayBill ••880", d(PaymentType.PAYBILL).maskedTarget())
    }
}
