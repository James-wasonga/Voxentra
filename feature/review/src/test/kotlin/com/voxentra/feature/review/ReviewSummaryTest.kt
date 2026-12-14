package com.voxentra.feature.review

import com.voxentra.core.model.Money
import com.voxentra.core.model.PaymentType
import com.voxentra.core.model.PhoneNumber
import com.voxentra.core.model.ResolvedRecipient
import com.voxentra.core.model.TransactionDraft
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReviewSummaryTest {
    @Test fun `spoken summary never reads a full phone number`() {
        val d = TransactionDraft("d", 1, PaymentType.SEND_MONEY, "mock",
            recipient = ResolvedRecipient.Phone(PhoneNumber("+254712345678"), "Brian", true),
            amount = Money.shillings(500), createdAtMillis = 0, expiresAtMillis = 1)
        val r = ReviewViewModel.summary(d)
        for (t in listOf(r.en, r.sw)) {
            assertFalse(t, t.contains("712345678") || t.contains("0712"))
            assertTrue(t, t.contains("678"))
            assertTrue(t, t.contains("KES 500"))
        }
    }
}
