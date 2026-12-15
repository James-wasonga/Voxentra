package com.voxentra.core.language

import com.voxentra.core.model.IntentType
import com.voxentra.core.model.Lang
import com.voxentra.core.model.Money
import com.voxentra.core.model.ParseIssue
import com.voxentra.core.model.ParsedCommand
import com.voxentra.core.model.RecipientRef
import com.voxentra.core.model.Slots

/** What the dialogue is currently waiting for; lets bare answers ("Brian", "mia tano") be interpreted. */
enum class Expectation { NONE, RECIPIENT, AMOUNT, TILL, BUSINESS_NUMBER, ACCOUNT, CHOICE, CONFIRMATION, PAYMENT_TYPE }

data class ParserConfig(
    val phoneRules: PhoneRules = PhoneRules(),
    val minAmountShillings: Long = 1,
    /** Upper bound used for sanity checking only; the provider enforces real limits. */
    val maxAmountShillings: Long = 250_000,
    val tillLength: IntRange = 5..8,
    val businessNumberLength: IntRange = 5..7,
)

/**
 * Deterministic bilingual command parser (spec §8). No model output, screen text or contact name
 * can change what this returns into an executable action: it only produces typed intents + slots,
 * which the dialogue and session layers validate again.
 */
class CommandParser(private val config: ParserConfig = ParserConfig()) {

    private companion object {
        const val USED = "\u0000"
        val SECRET = Regex("\\b(pin|otp|password|passcode|nenosiri)\\b|\\bya siri\\b|\\bnamba ya siri\\b")

        val CANCEL = setOf("cancel", "stop", "abort", "acha", "achana", "sitisha", "ghairi", "wacha", "basi", "forget")
        val CANCEL_PHRASES = listOf("never mind", "forget it", "achana nayo", "usitume", "don t send", "dont send", "do not send")
        val CORRECT = setOf("meant", "mean", "nilimaanisha", "namaanisha", "actually", "badilisha", "badili", "change", "instead", "rather", "sorry", "samahani")
        val CORRECT_PHRASES = listOf("make it", "fanya iwe", "iwe", "not that", "si hiyo")
        val DENY = setOf("no", "hapana", "la", "nope", "sio", "si")
        val CONFIRM = setOf("yes", "yeah", "yep", "ndiyo", "ndio", "sawa", "confirm", "thibitisha", "correct", "okay", "ok", "proceed", "endelea", "sure", "right", "kweli")
        val CONFIRM_PHRASES = listOf("that s right", "thats right", "that is right", "go ahead", "ni sawa", "iko sawa", "uko sahihi", "sahihi")
        val SEND = setOf("send", "tuma", "transfer", "mtumie", "tumia", "nitumie", "kutuma", "sent", "utume", "utumie", "tumie", "nitume", "tumeni")
        val GIVE = setOf("mpe", "mpatie", "give", "pay")
        val LIPA = setOf("lipa", "pay", "kulipa", "lipia")
        val TILL = setOf("till", "tilli")
        val PAYBILL_WORDS = setOf("paybill", "biashara")
        val BUY_GOODS_PHRASES = listOf("buy goods", "nunua bidhaa", "lipa na mpesa", "goods and services")
        val AIRTIME = setOf("airtime", "credit", "vocha", "voucher", "bundles")
        val AIRTIME_PHRASES = listOf("salio la simu", "ongeza salio", "niongezee salio", "top up", "recharge")
        val BALANCE = setOf("balance", "salio", "bal")
        val HISTORY = setOf("statement", "history", "transactions", "historia", "miamala", "taarifa", "ministatement")
        val HELP = setOf("help", "saidia", "msaada", "nisaidie")
        val HELP_PHRASES = listOf("what can you do", "unaweza kufanya nini", "how do i", "nifanye nini")
        val OPEN = setOf("open", "fungua", "launch", "start", "anzisha", "zindua", "show", "nionyeshe")
        val GOTO = listOf("go to", "nenda", "enda", "take me to", "nipeleke")
        val SELF_PHRASES = listOf("my number", "my own number", "my phone", "my line", "namba yangu", "nambari yangu", "simu yangu", "for me", "for myself", "myself", "kwangu", "yangu mwenyewe", "line yangu")
        val NAME_INTRO = setOf("to", "kwa", "for", "kwenda", "mtumie", "mpe", "mpatie", "nitumie", "meant", "mean", "nilimaanisha", "namaanisha")
        val NAME_STOP = setOf(
            "via", "kupitia", "through", "using", "on", "with", "now", "please", "tafadhali", "sasa", "mpesa", "shillings",
            "shilingi", "bob", "ksh", "kes", "till", "paybill", "account", "akaunti", "airtime", "amount", "kiasi", "and", "na",
            "pesa", "money", "the", "a", "number", "namba", "nambari", "ya", "wa", "today", "leo", "haraka", "quickly", "send", "tuma",
            "sim", "toolkit", "app", "phone", "simu", "of", "pia", "also", "business", "instead", "badala", "yake", "it", "her", "him",
            "them", "yeye", "tena", "again", "only", "tu",
        )
        val CURRENCY = setOf("shillings", "shilling", "shilingi", "bob", "ksh", "kes", "kshs", "sh", "pesa")
        val FILLERS = setOf("um", "uh", "eh", "ah", "please", "tafadhali", "ok", "okay", "so", "basi")
        val SW_MARKERS = setOf(
            "tuma", "kwa", "lipa", "nunua", "ya", "na", "hapana", "ndiyo", "ndio", "acha", "fungua", "salio", "mia", "elfu",
            "laki", "nilimaanisha", "namba", "yangu", "kupitia", "mpe", "mtumie", "sawa", "akaunti", "tafadhali", "wa", "pili",
            "kwanza", "nenda", "pesa", "shilingi", "moja", "mbili", "tatu", "tano", "kumi", "ishirini", "hamsini", "bili",
        )
        val EN_MARKERS = setOf(
            "send", "to", "pay", "buy", "the", "number", "my", "cancel", "yes", "no", "open", "go", "money", "shillings", "bob",
            "hundred", "thousand", "five", "two", "one", "three", "account", "for", "meant", "balance", "please", "first", "second",
        )
        val ORDINALS = mapOf(
            "first" to 1, "1st" to 1, "kwanza" to 1, "second" to 2, "2nd" to 2, "pili" to 2, "third" to 3, "3rd" to 3,
            "tatu" to 3, "fourth" to 4, "4th" to 4, "nne" to 4, "last" to -1, "mwisho" to -1,
        )
        val ACCOUNT_KEYS = setOf("account", "akaunti", "acc", "acct", "ref", "reference")
        val SCALE_WORDS = setOf("hundred", "thousand", "million", "mia", "elfu", "laki", "milioni")
        val NUMBER_KEY_SUFFIX = setOf("number", "no", "namba", "nambari", "num", "#")
    }

    fun parse(text: String, expecting: Expectation = Expectation.NONE): ParsedCommand {
        val norm = Normalizer.normalize(text)
        val tokens = norm.tokens.filter { it !in FILLERS || it == "ok" || it == "okay" }.toMutableList()
        val lang = detectLang(tokens)
        if (tokens.isEmpty()) return ParsedCommand(IntentType.UNKNOWN, Slots(), lang, setOf(ParseIssue.EMPTY), norm.text)
        if (SECRET.containsMatchIn(norm.text)) {
            // Never extract anything from an utterance that mentions a secret (spec §2).
            return ParsedCommand(IntentType.UNKNOWN, Slots(), lang, setOf(ParseIssue.SECRET_MENTIONED), "")
        }

        // Bare answer to a specific question ("123456" after "What is the till number?").
        val keyFor = when (expecting) {
            Expectation.TILL -> "till"
            Expectation.BUSINESS_NUMBER -> "paybill"
            Expectation.ACCOUNT -> "account"
            else -> null
        }
        if (keyFor != null && tokens.none { it in TILL || it in PAYBILL_WORDS || it in ACCOUNT_KEYS || it == "bill" }) tokens.add(0, keyFor)

        val joined = " " + tokens.joinToString(" ") + " "
        val issues = mutableSetOf<ParseIssue>()
        val work = tokens.toMutableList()

        // 1. Structured identifiers first so their digits never become amounts.
        val till = extractKeyed(work, joined, TILL, config.tillLength, ParseIssue.INVALID_TILL, issues)
        val business = extractBusiness(work, issues)
        val account = extractAccount(work)
        val phone = extractPhone(work, issues)

        // 2. Choice for disambiguation ("the second one", "wa pili").
        val choice = if (expecting == Expectation.CHOICE) extractChoice(work) else null

        // 3. Amount(s) from remaining tokens.
        val amounts = extractAmounts(work)
        var amount: Money? = null
        when {
            amounts.size > 1 -> issues += ParseIssue.AMBIGUOUS_AMOUNT
            amounts.size == 1 -> {
                val v = amounts.single()
                if (v < config.minAmountShillings || v > config.maxAmountShillings) issues += ParseIssue.AMOUNT_OUT_OF_RANGE
                else amount = Money.shillings(v)
            }
        }

        // 4. Recipient.
        val self = SELF_PHRASES.any { joined.contains(" $it ") }
        var recipient: RecipientRef? = when {
            phone != null -> RecipientRef.Number(phone)
            self -> RecipientRef.Self
            else -> extractName(work)
        }

        // 5. Intent.
        val tillMentioned = tokens.any { it in TILL }
        var intent = detectIntent(tokens, joined, till != null || tillMentioned, business != null || account != null || ParseIssue.INVALID_BUSINESS_NUMBER in issues)
        if (intent == IntentType.UNKNOWN && LIPA.any { it in tokens } && !tillMentioned && business == null) {
            // "lipa 500" with no till/paybill: payment type must be clarified, never guessed.
            if (amount != null || recipient != null) issues += ParseIssue.PAYMENT_TYPE_UNCLEAR
        }

        // Bare name answer when we asked "who?" (sequential journey).
        if (recipient == null && intent == IntentType.UNKNOWN && expecting == Expectation.RECIPIENT && amount == null) {
            val words = work.filter { it != USED && it !in NAME_STOP && it !in NAME_INTRO && it.all(Char::isLetter) }
            if (words.size in 1..3) recipient = RecipientRef.Name(words.joinToString(" ") { it.cap() })
        }
        // Bare yes/no in a confirmation.
        if (intent == IntentType.UNKNOWN && expecting == Expectation.CHOICE && choice == null && recipient == null) {
            val words = work.filter { it != USED && it.all(Char::isLetter) && it !in NAME_STOP && it !in DENY && it !in CONFIRM }
            if (words.size in 1..3) recipient = RecipientRef.Name(words.joinToString(" ") { it.cap() })
        }
        if (intent == IntentType.DENY && (amount != null || recipient != null || till != null || business != null || account != null)) {
            intent = IntentType.CORRECT
        }

        val slots = Slots(
            recipient = recipient, amount = amount, till = till, businessNumber = business, accountRef = account,
            providerMentioned = "mpesa" in tokens, choiceIndex = choice,
        )
        return ParsedCommand(intent, slots, lang, issues, norm.text)
    }

    // ------------------------------------------------------------------ intent

    private fun detectIntent(t: List<String>, j: String, hasTill: Boolean, hasPaybill: Boolean): IntentType {
        fun has(set: Set<String>) = t.any { it in set }
        fun phrase(list: List<String>) = list.any { j.contains(" $it ") }

        if (has(CANCEL) || phrase(CANCEL_PHRASES)) {
            // "acha" / "stop" with payment content after a correction word is still a cancel; cancel wins.
            return IntentType.CANCEL
        }
        val correctionCue = has(CORRECT) || phrase(CORRECT_PHRASES)
        val startsWithDeny = t.firstOrNull() in DENY
        if (correctionCue) return IntentType.CORRECT
        if (phrase(HELP_PHRASES) || has(HELP)) return IntentType.HELP

        val airtime = has(AIRTIME) || phrase(AIRTIME_PHRASES)
        val buyGoods = hasTill || phrase(BUY_GOODS_PHRASES) && !hasPaybill
        val paybill = hasPaybill || has(PAYBILL_WORDS) || j.contains(" pay bill ") || j.contains(" lipa bili ") || j.contains(" business number ")
        val send = has(SEND) || j.contains(" send money ") || j.contains(" tuma pesa ")

        val payment = when {
            airtime -> IntentType.AIRTIME
            paybill -> IntentType.PAYBILL
            buyGoods -> IntentType.BUY_GOODS
            send -> IntentType.SEND_MONEY
            has(GIVE) && !has(LIPA) -> IntentType.SEND_MONEY
            else -> null
        }
        if (payment != null) return if (startsWithDeny) IntentType.CORRECT else payment

        if (has(BALANCE)) return IntentType.BALANCE
        if (has(HISTORY) || j.contains(" mini statement ")) return IntentType.HISTORY
        if ((has(OPEN) || phrase(GOTO)) && ("mpesa" in t || j.contains(" sim toolkit ") || "toolkit" in t || "stk" in t)) return IntentType.OPEN_PROVIDER
        if (startsWithDeny) return IntentType.DENY
        if (has(CONFIRM) || phrase(CONFIRM_PHRASES)) return IntentType.CONFIRM_REVIEW
        return IntentType.UNKNOWN
    }

    private fun detectLang(tokens: List<String>): Lang {
        val sw = tokens.count { it in SW_MARKERS }
        val en = tokens.count { it in EN_MARKERS }
        return when {
            sw > 0 && en > 0 -> Lang.MIXED
            sw > 0 -> Lang.SW
            else -> Lang.EN
        }
    }

    // ------------------------------------------------------------------ identifiers

    /** Reads a digit string at [i]: a digit token, a run of spoken digits, or a spoken number. */
    private fun readDigits(w: MutableList<String>, i: Int, maxLen: Int = 13): Pair<String, Int>? {
        if (i >= w.size || w[i] == USED) return null
        // Concatenate consecutive digit tokens ("123 456").
        if (NumberWords.isDigits(w[i])) {
            var j = i
            val sb = StringBuilder()
            while (j < w.size && NumberWords.isDigits(w[j]) && (sb.isEmpty() || sb.length + w[j].length <= maxLen)) { sb.append(w[j]); j++ }
            return sb.toString() to (j - i)
        }
        val spoken = readSpokenDigits(w, i)
        if (spoken != null && spoken.first.length >= 3) return spoken
        val n = NumberWords.parse(w, i) ?: return null
        return n.value.toString() to n.consumed
    }

    /** "zero seven double one ..." / "sifuri saba moja ..." → digit string. */
    private fun readSpokenDigits(w: List<String>, i: Int): Pair<String, Int>? {
        var j = i
        val sb = StringBuilder()
        while (j < w.size) {
            val t = w[j]
            val rep = when (t) { "double" -> 2; "triple" -> 3; else -> 0 }
            if (rep > 0) {
                val d = w.getOrNull(j + 1)?.let { NumberWords.DIGIT_WORDS[it] } ?: break
                repeat(rep) { sb.append(d) }; j += 2; continue
            }
            val d = NumberWords.DIGIT_WORDS[t]
            if (d != null) {
                if (w.getOrNull(j + 1) in SCALE_WORDS) break // "... six two hundred": "two hundred" is an amount
                sb.append(d); j++; continue
            }
            if (NumberWords.isDigits(t) && t.length <= 4 && sb.isNotEmpty()) { sb.append(t); j++; continue }
            break
        }
        return if (sb.isEmpty()) null else sb.toString() to (j - i)
    }

    private fun markUsed(w: MutableList<String>, from: Int, count: Int) {
        for (k in from until (from + count).coerceAtMost(w.size)) w[k] = USED
    }

    private fun extractKeyed(
        w: MutableList<String>, j: String, keys: Set<String>, len: IntRange, invalid: ParseIssue, issues: MutableSet<ParseIssue>,
    ): String? {
        val k = w.indexOfFirst { it in keys }
        if (k < 0) return null
        var i = k + 1
        while (i < w.size && (w[i] in NUMBER_KEY_SUFFIX || w[i] == "ya" || w[i] == "is" || w[i] == "ni")) i++
        val (digits, used) = readDigits(w, i, len.last) ?: return null
        markUsed(w, k, i - k + used)
        if (digits.length !in len) { issues += invalid; return null }
        return digits
    }

    private fun extractBusiness(w: MutableList<String>, issues: MutableSet<ParseIssue>): String? {
        // "paybill 123456", "pay bill number 123456", "business number 123456", "lipa bili 123456"
        var k = w.indexOfFirst { it == "paybill" || it == "biashara" }
        var keyLen = 1
        if (k < 0) {
            for (i in 0 until w.size - 1) {
                if ((w[i] == "pay" || w[i] == "lipa") && (w[i + 1] == "bill" || w[i + 1] == "bili")) { k = i; keyLen = 2; break }
                if (w[i] == "business" && w[i + 1] in NUMBER_KEY_SUFFIX) { k = i; keyLen = 1; break }
            }
        }
        if (k < 0) return null
        var i = k + keyLen
        while (i < w.size && (w[i] in NUMBER_KEY_SUFFIX || w[i] == "ya" || w[i] == "is" || w[i] == "ni" || w[i] == "business")) i++
        val (digits, used) = readDigits(w, i, config.businessNumberLength.last) ?: return null
        markUsed(w, i, used)
        if (digits.length !in config.businessNumberLength) { issues += ParseIssue.INVALID_BUSINESS_NUMBER; return null }
        return digits
    }

    private fun extractAccount(w: MutableList<String>): String? {
        val k = w.indexOfFirst { it in ACCOUNT_KEYS }
        if (k < 0) return null
        var i = k + 1
        while (i < w.size && (w[i] in NUMBER_KEY_SUFFIX || w[i] == "ya" || w[i] == "is" || w[i] == "ni")) i++
        if (i >= w.size || w[i] == USED) return null
        val t = w[i]
        val value: String
        val used: Int
        if (t.any(Char::isLetter) && t.any(Char::isDigit) || (t.all(Char::isLetter) && t !in NumberWords.DIGIT_WORDS && !NumberWords.isNumberWord(t))) {
            value = t; used = 1
        } else {
            val r = readDigits(w, i, 20) ?: return null
            value = r.first; used = r.second
        }
        if (value.length !in 1..20 || !value.all(Char::isLetterOrDigit)) return null
        markUsed(w, k, i - k + used)
        return value.uppercase()
    }

    private fun extractPhone(w: MutableList<String>, issues: MutableSet<ParseIssue>): com.voxentra.core.model.PhoneNumber? {
        var i = 0
        while (i < w.size) {
            val t = w[i]
            if (t == USED) { i++; continue }
            val startsLikePhone = t.startsWith("0") || t.startsWith("+") || t.startsWith("254") ||
                (NumberWords.isDigits(t) && t.length >= 9)
            if ((NumberWords.isDigits(t.removePrefix("+")) && startsLikePhone)) {
                // merge following digit groups until a valid length is reached
                var j = i
                val sb = StringBuilder()
                var best: Pair<com.voxentra.core.model.PhoneNumber, Int>? = null
                while (j < w.size && NumberWords.isDigits(w[j].removePrefix("+")) && sb.length < 13) {
                    sb.append(w[j]); j++
                    val p = PhoneParser.normalize(sb.toString(), config.phoneRules)
                    if (p is PhoneParse.Valid) best = p.phone to (j - i)
                }
                if (best != null) { markUsed(w, i, best.second); return best.first }
                if (PhoneParser.looksLikePhone(sb.toString())) {
                    issues += ParseIssue.INVALID_PHONE; markUsed(w, i, j - i); return null
                }
            }
            if (t in setOf("zero", "oh", "o", "sifuri") || (t == "plus" && w.getOrNull(i + 1) in setOf("two", "mbili"))) {
                val start = if (t == "plus") i + 1 else i
                val r = readSpokenDigits(w, start)
                if (r != null && r.first.length >= 9) {
                    val raw = if (t == "plus") "+" + r.first else r.first
                    val p = PhoneParser.normalize(raw, config.phoneRules)
                    markUsed(w, i, start - i + r.second)
                    if (p is PhoneParse.Valid) return p.phone
                    issues += ParseIssue.INVALID_PHONE
                    return null
                }
            }
            i++
        }
        return null
    }

    private fun extractChoice(w: MutableList<String>): Int? {
        for (i in w.indices) {
            val o = ORDINALS[w[i]]
            if (o != null && (w[i] != "tatu" && w[i] != "nne" || w.getOrNull(i - 1) in setOf("wa", "ya", "the"))) {
                markUsed(w, i, if (w.getOrNull(i + 1) == "one") 2 else 1); return o
            }
            if ((w[i] == "number" || w[i] == "namba" || w[i] == "option") && w.getOrNull(i + 1) != null) {
                val n = NumberWords.parse(w, i + 1)
                if (n != null && n.value in 1..9) { markUsed(w, i, 1 + n.consumed); return n.value.toInt() }
            }
        }
        // bare small number: "two" / "2" as the whole answer
        val rest = w.filter { it != USED && it !in setOf("the", "one", "wa", "ya") || it == "one" }
        if (rest.size == 1) NumberWords.parse(rest, 0)?.takeIf { it.value in 1..9 }?.let { return it.value.toInt() }
        return null
    }

    private fun extractAmounts(w: MutableList<String>): List<Long> {
        val out = mutableListOf<Long>()
        var i = 0
        while (i < w.size) {
            if (w[i] == USED) { i++; continue }
            // "one" in "the first one"/"that one" is not an amount
            if (w[i] == "one" && (w.getOrNull(i - 1) in setOf("that", "this", "the", "first", "second", "other") || w.getOrNull(i + 1) == "please" && i == w.lastIndex - 1)) { i++; continue }
            if (w[i] == "a" && w.getOrNull(i + 1) !in setOf("hundred", "thousand", "million")) { i++; continue }
            val n = NumberWords.parse(w, i)
            if (n != null) {
                // Swahili unit words that are also common words are only amounts near money context
                val tok = w[i]
                val ambiguousWord = n.consumed == 1 && tok in setOf("moja", "tatu", "sita", "nane", "tano", "saba", "mbili", "nne", "tisa", "kumi")
                if (!ambiguousWord || hasMoneyContext(w, i, n.consumed)) out += n.value
                markUsed(w, i, n.consumed)
                i += n.consumed
                continue
            }
            i++
        }
        return out.distinct()
    }

    private fun hasMoneyContext(w: List<String>, i: Int, len: Int): Boolean {
        val window = (maxOf(0, i - 2) until minOf(w.size, i + len + 2)).map { w[it] }
        return window.any { it in CURRENCY || it in SEND || it in LIPA || it in AIRTIME || it == "ya" || it == "kwa" || it == "iwe" || it == "nilimaanisha" }
    }

    private fun extractName(w: MutableList<String>): RecipientRef.Name? {
        for (i in w.indices) {
            if (w[i] !in NAME_INTRO) continue
            var j = i + 1
            // skip "my friend" style words but keep them out of the name
            while (j < w.size && w[j] in setOf("my", "rafiki", "yangu")) j++
            val parts = mutableListOf<String>()
            while (j < w.size && parts.size < 4) {
                val t = w[j]
                if (t == USED || t in NAME_STOP || t in NAME_INTRO || NumberWords.isNumberWord(t) || t in CURRENCY || !t.all(Char::isLetter)) break
                parts += t; j++
            }
            if (parts.isNotEmpty() && parts.none { it in setOf("me", "myself", "mimi") }) {
                markUsed(w, i, j - i)
                return RecipientRef.Name(parts.joinToString(" ") { it.cap() })
            }
        }
        return null
    }

    private fun String.cap() = replaceFirstChar { it.uppercase() }
}
