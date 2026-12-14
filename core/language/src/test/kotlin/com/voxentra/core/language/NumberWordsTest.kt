package com.voxentra.core.language

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NumberWordsTest {
    private fun v(s: String): Long? {
        val t = Normalizer.normalize(s).tokens
        val p = NumberWords.parse(t, 0) ?: return null
        return if (p.consumed == t.size) p.value else -p.value // negative => did not consume all
    }

    @Test fun english() {
        assertEquals(500L, v("five hundred"))
        assertEquals(1550L, v("one thousand five hundred and fifty"))
        assertEquals(100L, v("a hundred"))
        assertEquals(1500L, v("fifteen hundred"))
        assertEquals(25_000L, v("twenty five thousand"))
        assertEquals(2_000L, v("2 thousand"))
        assertEquals(2_000L, v("2k"))
        assertEquals(1_500L, v("1.5k"))
        assertEquals(1_500L, v("1,500"))
        assertEquals(200_000L, v("two hundred thousand"))
        assertEquals(1_000_000L, v("one million"))
        assertEquals(45L, v("forty-five"))
    }

    @Test fun kiswahili() {
        assertEquals(500L, v("mia tano"))
        assertEquals(100L, v("mia"))
        assertEquals(100L, v("mia moja"))
        assertEquals(250L, v("mia mbili na hamsini"))
        assertEquals(250L, v("mia mbili hamsini"))
        assertEquals(1_500L, v("elfu moja mia tano"))
        assertEquals(1_000L, v("elfu"))
        assertEquals(15_000L, v("elfu kumi na tano"))
        assertEquals(25_300L, v("elfu ishirini na tano mia tatu"))
        assertEquals(200_000L, v("elfu mia mbili"))
        assertEquals(200_000L, v("laki mbili"))
        assertEquals(250_000L, v("laki mbili elfu hamsini"))
        assertEquals(15L, v("kumi na tano"))
        assertEquals(99L, v("tisini na tisa"))
        assertEquals(5L, v("tano"))
    }

    @Test fun mixed() {
        assertEquals(500L, v("mia 5"))
        assertEquals(2_000L, v("elfu 2"))
        assertEquals(500L, v("mia five"))
    }

    @Test fun `ill formed sequences stop early instead of guessing`() {
        assertEquals(-2L, v("two fifty"))
        assertEquals(-500L, v("500 50"))
        assertNull(v("brian"))
    }
}
