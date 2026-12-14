package com.voxentra.core.language

import com.voxentra.core.model.PhoneNumber

/** Configurable Kenyan mobile numbering rules (spec §8). */
data class PhoneRules(
    /** National significant number first digits accepted for mobile (07xx, 01xx). */
    val mobileLeadingDigits: Set<Char> = setOf('7', '1'),
    val nsnLength: Int = 9,
    val countryCode: String = "254",
)

sealed interface PhoneParse {
    data class Valid(val phone: PhoneNumber) : PhoneParse
    /** Looked like a phone number but failed validation; never auto-corrected. */
    data class Invalid(val digits: String) : PhoneParse
}

object PhoneParser {

    /**
     * Normalise a digit string (spaces/dashes already removed, optional leading '+').
     * Accepts 07XXXXXXXX, 01XXXXXXXX, +2547XXXXXXXX, 2547XXXXXXXX. Anything else is invalid —
     * in particular a 9-digit number without the leading 0 is rejected rather than guessed.
     */
    fun normalize(raw: String, rules: PhoneRules = PhoneRules()): PhoneParse {
        val s = raw.trim().replace(" ", "").replace("-", "")
        val plus = s.startsWith("+")
        val d = s.removePrefix("+")
        if (d.isEmpty() || !d.all { it.isDigit() }) return PhoneParse.Invalid(d)
        val nsn = when {
            d.startsWith(rules.countryCode) && d.length == rules.countryCode.length + rules.nsnLength -> d.drop(rules.countryCode.length)
            !plus && d.startsWith("0") && d.length == rules.nsnLength + 1 -> d.drop(1)
            else -> return PhoneParse.Invalid(d)
        }
        if (nsn.first() !in rules.mobileLeadingDigits) return PhoneParse.Invalid(d)
        return PhoneParse.Valid(PhoneNumber("+${rules.countryCode}$nsn"))
    }

    /** Does this digit string look like an attempted phone number (so it must not become an amount)? */
    fun looksLikePhone(digits: String): Boolean {
        val d = digits.removePrefix("+")
        return ((d.startsWith("07") || d.startsWith("01")) && d.length >= 6) || (d.startsWith("0") && d.length >= 9) || (d.startsWith("254") && d.length >= 11) ||
            (d.length >= 9 && d.first() in setOf('7', '1'))
    }
}
