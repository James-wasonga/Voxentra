package com.voxentra.core.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class WakePhraseMatcherTest {
    @Test fun `strict requires greeting plus exact name at start`() {
        assertEquals("open M-PESA", WakePhraseMatcher.match("Hello Voxentra, open M-PESA", 0)?.trailingCommand)
        assertNull(WakePhraseMatcher.match("Hello box entra open", 0))
        assertNull(WakePhraseMatcher.match("voxentra open", 0))
    }

    @Test fun `normal accepts recogniser variants anywhere`() {
        assertEquals("tuma mia tano kwa Brian", WakePhraseMatcher.match("ok mambo vox entra tuma mia tano kwa Brian", 1)?.trailingCommand)
        assertNotNull(WakePhraseMatcher.match("Hi Boxentra", 1))
        assertNull(WakePhraseMatcher.match("voxentra", 1))
    }

    @Test fun `lenient accepts bare name`() {
        assertNotNull(WakePhraseMatcher.match("voxentra", 2))
        assertNull(WakePhraseMatcher.match("send five hundred to brian", 2))
    }
}
