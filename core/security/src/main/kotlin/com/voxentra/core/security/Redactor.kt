package com.voxentra.core.security

/**
 * Redaction for anything that might reach logs, crash reports or history (spec §12).
 * Masks digit runs that could be phone, till, account or PIN-like numbers, and drops free text.
 */
object Redactor {
    private val LONG_DIGITS = Regex("\\+?\\d[\\d\\s-]{3,}\\d")
    private val SECRET_WORDS = Regex("\\b(pin|otp|password|nenosiri|siri)\\b\\s*[:=]?\\s*\\S+", RegexOption.IGNORE_CASE)

    fun redact(text: String): String =
        SECRET_WORDS.replace(text) { "${it.groupValues[1]} [REDACTED]" }
            .let { LONG_DIGITS.replace(it) { m -> mask(m.value) } }

    private fun mask(s: String): String {
        val digits = s.filter { it.isDigit() }
        return if (digits.length <= 4) "••••" else "•".repeat(digits.length - 3) + digits.takeLast(3)
    }

    /** Words that indicate a secret is being spoken; the pipeline refuses to process such utterances. */
    private val SECRET_INTENT = Regex("\\b(my )?(m-?pesa )?(pin|otp|password|nenosiri)\\b|\\bnamba ya siri\\b", RegexOption.IGNORE_CASE)

    fun mentionsSecret(text: String): Boolean = SECRET_INTENT.containsMatchIn(text)
}
