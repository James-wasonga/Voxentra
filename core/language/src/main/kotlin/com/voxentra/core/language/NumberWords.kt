package com.voxentra.core.language

/**
 * Deterministic spoken-number grammar for English, Kiswahili and mixed input.
 *
 * English: "five hundred", "one thousand five hundred and fifty", "a hundred", "2 thousand", "2k".
 * Kiswahili (prefix scales): "mia tano" = 500, "elfu moja mia tano" = 1500, "mia mbili na hamsini" = 250,
 *   "elfu kumi na tano" = 15000, "laki mbili" = 200000, "mia" = 100, "elfu" = 1000.
 *
 * Anything that does not fit the grammar ends the number; the caller then sees two separate
 * numbers and treats the amount as ambiguous rather than guessing (spec §8).
 */
object NumberWords {

    val EN_UNITS = mapOf(
        "zero" to 0, "oh" to 0, "one" to 1, "two" to 2, "three" to 3, "four" to 4, "five" to 5, "six" to 6,
        "seven" to 7, "eight" to 8, "nine" to 9, "ten" to 10, "eleven" to 11, "twelve" to 12,
        "thirteen" to 13, "fourteen" to 14, "fifteen" to 15, "sixteen" to 16, "seventeen" to 17,
        "eighteen" to 18, "nineteen" to 19,
    )
    val EN_TENS = mapOf(
        "twenty" to 20, "thirty" to 30, "forty" to 40, "fourty" to 40, "fifty" to 50, "sixty" to 60,
        "seventy" to 70, "eighty" to 80, "ninety" to 90,
    )
    val EN_SCALES = mapOf("hundred" to 100L, "thousand" to 1_000L, "million" to 1_000_000L)

    val SW_UNITS = mapOf(
        "sifuri" to 0, "moja" to 1, "mbili" to 2, "tatu" to 3, "nne" to 4, "tano" to 5, "sita" to 6,
        "saba" to 7, "nane" to 8, "tisa" to 9,
    )
    val SW_TENS = mapOf(
        "kumi" to 10, "ishirini" to 20, "thelathini" to 30, "arobaini" to 40, "hamsini" to 50,
        "sitini" to 60, "sabini" to 70, "themanini" to 80, "tisini" to 90,
    )
    val SW_SCALES = mapOf("mia" to 100L, "elfu" to 1_000L, "laki" to 100_000L, "milioni" to 1_000_000L)

    /** Single spoken digits used for phone/till/account numbers ("zero seven one ..."). */
    val DIGIT_WORDS: Map<String, Char> = buildMap {
        listOf("zero", "oh", "o", "sifuri").forEach { put(it, '0') }
        put("one", '1'); put("moja", '1')
        put("two", '2'); put("mbili", '2')
        put("three", '3'); put("tatu", '3')
        put("four", '4'); put("nne", '4')
        put("five", '5'); put("tano", '5')
        put("six", '6'); put("sita", '6')
        put("seven", '7'); put("saba", '7')
        put("eight", '8'); put("nane", '8')
        put("nine", '9'); put("tisa", '9')
    }

    fun isNumberWord(t: String): Boolean =
        t in EN_UNITS || t in EN_TENS || t in EN_SCALES || t in SW_UNITS || t in SW_TENS || t in SW_SCALES ||
            isDigits(t) || K_SUFFIX.matches(t)

    fun isDigits(t: String) = t.isNotEmpty() && t.all { it.isDigit() }

    private val K_SUFFIX = Regex("^(\\d+(?:\\.\\d+)?)k$")

    data class Parsed(val value: Long, val consumed: Int)

    /** Parse the longest number expression starting at [start]. Returns null if none starts there. */
    fun parse(tokens: List<String>, start: Int): Parsed? {
        if (start >= tokens.size) return null
        val t = tokens[start]
        if (t in SW_SCALES || t in SW_TENS || (t in SW_UNITS && t != "sifuri")) return parseSwahili(tokens, start)
        return parseEnglish(tokens, start)
    }

    // ---------------- English (also handles bare digits and "2k") ----------------

    private fun parseEnglish(tokens: List<String>, start: Int): Parsed? {
        var i = start
        var total = 0L
        var current = 0L
        var consumedAny = false
        var lastKind = Kind.NONE

        fun peek(k: Int = 0) = tokens.getOrNull(i + k)

        while (i < tokens.size) {
            val t = tokens[i]
            val kMatch = K_SUFFIX.matchEntire(t)
            when {
                kMatch != null && !consumedAny -> {
                    val v = kMatch.groupValues[1].toBigDecimal().multiply(1000.toBigDecimal())
                    if (v.stripTrailingZeros().scale() > 0) return null
                    return Parsed(v.toLong(), 1)
                }
                isDigits(t) -> {
                    if (lastKind != Kind.NONE && lastKind != Kind.SCALE) break
                    if (t.length > 9) return null
                    current += t.toLong()
                    lastKind = Kind.DIGITS
                }
                t in EN_UNITS -> {
                    if (t == "oh") break
                    if (lastKind == Kind.UNIT || lastKind == Kind.TEEN || lastKind == Kind.DIGITS) break
                    val v = EN_UNITS.getValue(t)
                    if (lastKind == Kind.TENS && v >= 10) break
                    current += v
                    lastKind = if (v >= 10) Kind.TEEN else Kind.UNIT
                }
                t in EN_TENS -> {
                    if (lastKind == Kind.UNIT || lastKind == Kind.TEEN || lastKind == Kind.TENS || lastKind == Kind.DIGITS) break
                    current += EN_TENS.getValue(t)
                    lastKind = Kind.TENS
                }
                t in EN_SCALES -> {
                    val scale = EN_SCALES.getValue(t)
                    if (scale == 100L) {
                        if (current % 100 != 0L && current > 0 && current >= 100) break
                        current = (if (current == 0L) 1L else current) * 100
                    } else {
                        total += (if (current == 0L) 1L else current) * scale
                        current = 0
                    }
                    lastKind = Kind.SCALE
                }
                t == "a" && !consumedAny && peek(1) in setOf("hundred", "thousand", "million") -> {
                    current = 1; i++
                    val scale = EN_SCALES.getValue(tokens[i])
                    if (scale == 100L) current = 100 else { total += scale; current = 0 }
                    lastKind = Kind.SCALE
                }
                t == "and" && consumedAny && lastKind == Kind.SCALE &&
                    (peek(1)?.let { it in EN_UNITS || it in EN_TENS || isDigits(it) } == true) -> {
                    // "one hundred and fifty"
                }
                else -> break
            }
            consumedAny = true
            i++
        }
        if (!consumedAny) return null
        return Parsed(total + current, i - start)
    }

    private enum class Kind { NONE, UNIT, TEEN, TENS, SCALE, DIGITS }

    // ---------------- Kiswahili ----------------

    private fun parseSwahili(tokens: List<String>, start: Int): Parsed? {
        var i = start
        var total = 0L
        var lastScale = Long.MAX_VALUE
        var any = false
        while (i < tokens.size) {
            val t = tokens[i]
            if (t == "na" && any) {
                // connector: only valid if followed by a number word
                val next = tokens.getOrNull(i + 1)
                if (next != null && (next in SW_UNITS || next in SW_TENS || next in SW_SCALES || isDigits(next))) { i++; continue }
                break
            }
            val scale = SW_SCALES[t]
            if (scale != null) {
                if (scale >= lastScale) break
                i++
                // multiplier: "mia tano" (1-9), "elfu kumi na tano" (<1000, may include mia), "laki mbili"
                val mult = parseSwSmall(tokens, i, maxExclusive = if (scale == 100L) 10 else 1000)
                val m = mult?.value ?: 1L
                if (mult != null) i += mult.consumed
                total += m * scale
                lastScale = scale
                any = true
                continue
            }
            val small = parseSwSmall(tokens, i, maxExclusive = 100)
            if (small != null && lastScale > 1) {
                total += small.value
                i += small.consumed
                lastScale = 1
                any = true
                continue
            }
            break
        }
        return if (any) Parsed(total, i - start) else null
    }

    /** Numbers below [maxExclusive] in Kiswahili (tens [na units], units, or "mia X ..." when allowed), or digits. */
    private fun parseSwSmall(tokens: List<String>, start: Int, maxExclusive: Int): Parsed? {
        val t = tokens.getOrNull(start) ?: return null
        if (isDigits(t)) {
            val v = t.toLongOrNull() ?: return null
            return if (v in 1 until maxExclusive) Parsed(v, 1) else null
        }
        // English words after a Kiswahili scale are accepted in mixed speech: "mia five"
        EN_UNITS[t]?.let { v -> if (v in 1 until maxExclusive.coerceAtMost(20)) return Parsed(v.toLong(), 1) }
        if (maxExclusive > 100 && t == "mia") {
            // e.g. "elfu mia mbili" = 200,000
            var i = start + 1
            val mult = parseSwSmall(tokens, i, 10)
            var v = (mult?.value ?: 1L) * 100
            if (mult != null) i += mult.consumed
            val rest = if (tokens.getOrNull(i) == "na") parseSwSmall(tokens, i + 1, 100)?.let { Parsed(it.value, it.consumed + 1) }
            else parseSwSmall(tokens, i, 100)
            if (rest != null) { v += rest.value; i += rest.consumed }
            return Parsed(v, i - start)
        }
        val tens = SW_TENS[t]
        if (tens != null) {
            if (tens >= maxExclusive) return null
            if (tokens.getOrNull(start + 1) == "na") {
                val u = tokens.getOrNull(start + 2)?.let { SW_UNITS[it] }
                if (u != null && u in 1..9) return Parsed((tens + u).toLong(), 3)
            }
            return Parsed(tens.toLong(), 1)
        }
        val u = SW_UNITS[t]
        if (u != null && u in 1..9 && u < maxExclusive) return Parsed(u.toLong(), 1)
        return null
    }
}
