package com.voxentra.core.language

/** Text normalisation shared by the parser and the wake-word matcher. */
object Normalizer {

    /** Accepted renderings of the wake name by recognisers. */
    private val NAME = "(?:voxentra|vox\\s?entra|voxentera|voxsentra|boxentra|box\\s?entra|vox\\s?centra|voxantra|vocsentra)"
    private val GREETING = "(?:hello|hallo|helo|hi|hey|mambo|habari|sasa|niaje|hujambo)"

    /** Wake phrase at the start of the utterance, e.g. "Hello Voxentra," / "Mambo Voxentra". */
    val WAKE_PREFIX = Regex("^\\s*(?:$GREETING\\s+)?$NAME\\b[\\s,.!:]*", RegexOption.IGNORE_CASE)

    /** Wake phrase anywhere (used by the wake-word matcher on partial results). */
    val WAKE_ANYWHERE = Regex("\\b$GREETING\\s+$NAME\\b|\\b$NAME\\b", RegexOption.IGNORE_CASE)

    data class Normalized(val text: String, val tokens: List<String>, val hadWakePhrase: Boolean)

    fun normalize(input: String): Normalized {
        var s = input.trim()
        val wake = WAKE_PREFIX.find(s)
        val hadWake = wake != null
        if (wake != null) s = s.substring(wake.range.last + 1)
        s = s.lowercase()
        // Provider name variants -> "mpesa"
        s = s.replace(Regex("\\b(?:m[\\s-]?pesa|em[\\s-]?pesa|mpessa|m\\.pesa)\\b"), "mpesa")
        // Currency glued to numbers: "ksh500", "kes 500", "sh.500", "500/=", "500bob"
        s = s.replace(Regex("\\b(?:ksh|kes|kshs|sh)\\.?\\s?(?=\\d)"), "shillings ")
        s = s.replace(Regex("(\\d)\\s?/=")) { "${it.groupValues[1]} shillings" }
        s = s.replace(Regex("(\\d)(bob|ksh|kes|shillings|shilingi|sh)\\b")) { "${it.groupValues[1]} ${it.groupValues[2]}" }
        // Thousands separators "1,500" / "10,000" -> "1500"; keep "+254"
        s = s.replace(Regex("(\\d{1,3})(?:,(\\d{3}))+\\b")) { it.value.replace(",", "") }
        // Hyphenated number words "twenty-five"
        s = s.replace(Regex("([a-z])-([a-z])")) { "${it.groupValues[1]} ${it.groupValues[2]}" }
        // Punctuation -> spaces (keep '+', '.', for "1.5k")
        s = s.replace(Regex("[^a-z0-9+.\\s]"), " ")
        s = s.replace(Regex("(?<!\\d)\\.|\\.(?!\\d)"), " ")
        val tokens = s.split(Regex("\\s+")).filter { it.isNotBlank() }
        return Normalized(tokens.joinToString(" "), tokens, hadWake)
    }
}
