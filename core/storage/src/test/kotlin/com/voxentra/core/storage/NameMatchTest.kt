package com.voxentra.core.storage

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NameMatchTest {
    @Test fun `whole word beats prefix and exact beats all`() {
        assertEquals(100, NameMatch.score("Brian Otieno", "Brian Otieno"))
        assertTrue(NameMatch.score("Brian", "Brian Otieno") > NameMatch.score("Bri", "Brian Otieno"))
        assertTrue(NameMatch.score("Brian", "Brian Kamau") == NameMatch.score("Brian", "Brian Otieno"))
    }

    @Test fun `no fuzzy guessing`() {
        assertEquals(0, NameMatch.score("Brain", "Brian Otieno"))
        assertEquals(0, NameMatch.score("Br", "Brian"))
    }
}
