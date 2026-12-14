package com.voxentra.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CapabilitiesTest {
    private val ev = CapabilityEvidence(EvidenceSource.PLATFORM_DOCUMENTATION, "PackageManager#getLaunchIntentForPackage", "2026-12-14")

    @Test fun `capabilities are denied by default`() {
        val caps = ProviderCapabilities.none("mpesa")
        CapabilityLevel.entries.forEach { assertFalse(caps.allows(it)) }
        assertEquals(CapabilityLevel.UNSUPPORTED, caps.highest)
    }

    @Test fun `capabilities are independent`() {
        val caps = ProviderCapabilities("mpesa", mapOf(CapabilityLevel.SUPPORTED_LAUNCH to ev))
        assertTrue(caps.allows(CapabilityLevel.SUPPORTED_LAUNCH))
        assertFalse("launch must not imply navigation", caps.allows(CapabilityLevel.PERMITTED_ASSISTED_NAVIGATION))
        assertFalse("launch must not imply field preparation", caps.allows(CapabilityLevel.PERMITTED_FIELD_PREPARATION))
        assertFalse("launch must not imply guided handoff", caps.allows(CapabilityLevel.GUIDED_HANDOFF))
    }

    @Test fun `unsupported can never be allowed`() {
        val caps = ProviderCapabilities("x", mapOf(CapabilityLevel.UNSUPPORTED to ev))
        assertFalse(caps.allows(CapabilityLevel.UNSUPPORTED))
    }
}
