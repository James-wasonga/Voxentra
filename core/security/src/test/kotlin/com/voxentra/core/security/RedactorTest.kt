package com.voxentra.core.security

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RedactorTest {
    @Test fun `phone numbers are masked`() {
        assertEquals("send to •••••••678", Redactor.redact("send to 0712345678"))
        assertEquals("to •••••••••678", Redactor.redact("to +254712345678"))
    }

    @Test fun `secrets after keywords are removed`() {
        assertEquals("my pin [REDACTED]", Redactor.redact("my pin 1234"))
        assertEquals("OTP [REDACTED]", Redactor.redact("OTP: 998877"))
    }

    @Test fun `secret mentions are detected in both languages`() {
        assertTrue(Redactor.mentionsSecret("my M-PESA PIN is"))
        assertTrue(Redactor.mentionsSecret("namba ya siri ni"))
        assertTrue(Redactor.mentionsSecret("weka pin yangu"))
        assertFalse(Redactor.mentionsSecret("send five hundred to Brian"))
        assertFalse(Redactor.mentionsSecret("spinach"))
    }
}
