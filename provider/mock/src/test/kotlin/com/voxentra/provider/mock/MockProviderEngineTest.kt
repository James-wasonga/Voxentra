package com.voxentra.provider.mock

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MockProviderEngineTest {
    private fun engine() = MockProviderEngine { "SIM000001" }

    @Test fun `navigation and field preparation work on forms`() {
        val e = engine()
        assertTrue(e.navigate(MockScreen.SEND_MONEY))
        assertTrue(e.setField(MockField.PHONE, "0712345678"))
        assertTrue(e.setField(MockField.AMOUNT, "500"))
        assertTrue(e.isFormComplete())
    }

    @Test fun `fields cannot be set on the wrong screen`() {
        val e = engine()
        assertFalse(e.setField(MockField.AMOUNT, "1"))
        e.navigate(MockScreen.BUY_GOODS)
        assertFalse(e.setField(MockField.PHONE, "0712345678"))
    }

    @Test fun `cannot navigate directly to confirm, authorization or result`() {
        val e = engine()
        assertFalse(e.navigate(MockScreen.CONFIRM))
        assertFalse(e.navigate(MockScreen.AUTHORIZATION))
        assertFalse(e.navigate(MockScreen.RESULT))
    }

    @Test fun `authorization requires each user step in order`() {
        val e = engine()
        e.navigate(MockScreen.AIRTIME)
        assertFalse(e.userAuthorize())
        assertFalse("incomplete form cannot be submitted", e.userSubmitForm())
        e.setField(MockField.PHONE, "0712345678"); e.setField(MockField.AMOUNT, "100")
        assertTrue(e.userSubmitForm())
        assertFalse(e.userAuthorize())
        assertTrue(e.userProceedToAuthorization())
        assertTrue(e.userAuthorize())
        assertEquals(MockOutcome.APPROVED_SIMULATED, e.state.value.outcome)
        assertEquals("SIM000001", e.state.value.reference)
        assertFalse("double authorization is rejected", e.userAuthorize())
    }

    @Test fun `decline yields no reference`() {
        val e = engine()
        e.navigate(MockScreen.BUY_GOODS); e.setField(MockField.TILL, "123456"); e.setField(MockField.AMOUNT, "200")
        e.userSubmitForm(); e.userProceedToAuthorization(); e.userDecline()
        assertNull(e.state.value.reference)
    }

    @Test fun `field values with symbols are rejected`() {
        val e = engine()
        e.navigate(MockScreen.PAYBILL)
        assertFalse(e.setField(MockField.ACCOUNT, "A;DROP"))
        assertTrue(e.setField(MockField.ACCOUNT, "TEST01"))
    }

    @Test fun `navigation clears previously prepared fields`() {
        val e = engine()
        e.navigate(MockScreen.SEND_MONEY); e.setField(MockField.AMOUNT, "500")
        e.navigate(MockScreen.AIRTIME)
        assertTrue(e.state.value.fields.isEmpty())
    }
}
