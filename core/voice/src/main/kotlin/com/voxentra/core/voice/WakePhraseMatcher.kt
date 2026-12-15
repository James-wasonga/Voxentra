package com.voxentra.core.voice

import com.voxentra.core.language.Normalizer

/**
 * Detects "Hello/Hi/Mambo Voxentra" in recogniser text. Sensitivity:
 *  0 strict  – greeting + exact name required at the start
 *  1 normal  – greeting + any accepted name variant, anywhere
 *  2 lenient – bare name variant anywhere
 * Returns the command text that followed the wake phrase (may be empty).
 */
object WakePhraseMatcher {
    private val STRICT = Regex("^\\s*(hello|hi|hey|mambo|habari)\\s+voxentra\\b[\\s,.!]*", RegexOption.IGNORE_CASE)
    private val GREETED = Regex(
        "\\b(hello|hallo|helo|hi|hey|ok|okay|mambo|habari|sasa|niaje)\\s+(voxentra|vox\\s?entra|voxentera|voxsentra|boxentra|box\\s?entra|vox\\s?centra|box\\s?centra|vox\\s?center|box\\s?center|voxantra|vaxentra|voxenta|vox\\s?enter|box\\s?enter|fox\\s?entra|vox\\s?sentra)\\b[\\s,.!]*",
        RegexOption.IGNORE_CASE,
    )

    data class Match(val trailingCommand: String)

    fun match(text: String, sensitivity: Int): Match? {
        val m = when (sensitivity) {
            0 -> STRICT.find(text)
            1 -> GREETED.find(text)
            else -> GREETED.find(text) ?: Normalizer.WAKE_ANYWHERE.find(text)
        } ?: return null
        return Match(text.substring(m.range.last + 1).trim())
    }
}
