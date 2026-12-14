package com.voxentra.core.language

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneParserTest {
    private fun ok(s: String) = (PhoneParser.normalize(s) as PhoneParse.Valid).phone.e164

    @Test fun `accepts kenyan formats`() {
        assertEquals("+254712345678", ok("0712345678"))
        assertEquals("+254712345678", ok("+254712345678"))
        assertEquals("+254712345678", ok("254712345678"))
        assertEquals("+254110000000", ok("0110000000"))
        assertEquals("+254712345678", ok("0712 345 678"))
        assertEquals("+254712345678", ok("0712-345-678"))
    }

    @Test fun `rejects instead of guessing`() {
        listOf("712345678", "071234567", "07123456789", "0812345678", "+0712345678", "25471234567", "+1 202 555 0100", "abc")
            .forEach { assertTrue(it, PhoneParser.normalize(it) is PhoneParse.Invalid) }
    }

    @Test fun `configurable rules`() {
        val rules = PhoneRules(mobileLeadingDigits = setOf('7'))
        assertTrue(PhoneParser.normalize("0110000000", rules) is PhoneParse.Invalid)
    }

    @Test fun `masking hides middle digits`() {
        val p = (PhoneParser.normalize("0712345678") as PhoneParse.Valid).phone
        assertEquals("07•• ••• 678", p.masked())
        assertTrue(!p.toString().contains("12345"))
    }
}
