package com.voxentra.core.language

import com.voxentra.core.model.IntentType
import com.voxentra.core.model.ParseIssue
import com.voxentra.core.model.ParsedCommand
import com.voxentra.core.model.RecipientRef
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Evaluates the parser on the labelled synthetic corpus (src/test/resources/corpus.psv) and writes
 * build/reports/corpus/corpus-report.md with exact intent accuracy, slot accuracy and rejection metrics.
 *
 * Caveat recorded in the report: the corpus was written alongside the parser (in-sample), with typed
 * text rather than real recogniser output, so these figures overstate real-world accuracy.
 */
class CorpusEvaluationTest {

    data class Row(
        val id: Int, val category: String, val expecting: Expectation, val utterance: String, val intent: IntentType,
        val amount: Long?, val recipient: String?, val till: String?, val business: String?, val account: String?, val issue: ParseIssue?,
    )

    private fun load(name: String = "corpus.psv"): List<Row> =
        javaClass.classLoader!!.getResourceAsStream(name)!!.bufferedReader(Charsets.UTF_8).readLines()
            .filter { it.isNotBlank() && !it.startsWith("#") }
            .map { line ->
                val c = line.split("|")
                require(c.size == 11) { "Bad corpus row: $line" }
                fun opt(s: String) = s.takeIf { it != "-" }
                Row(
                    c[0].toInt(), c[1], Expectation.valueOf(c[2]), c[3], IntentType.valueOf(c[4]), opt(c[5])?.toLong(),
                    opt(c[6]), opt(c[7]), opt(c[8]), opt(c[9]), opt(c[10])?.let(ParseIssue::valueOf),
                )
            }

    private fun recipientLabel(p: ParsedCommand): String? = when (val r = p.slots.recipient) {
        is RecipientRef.Name -> "name:${r.spoken}"
        is RecipientRef.Number -> "phone:${r.phone.e164}"
        RecipientRef.Self -> "self"
        null -> null
    }

    @Test fun evaluateCorpus() = evaluate("corpus.psv", "corpus-report.md", gate = true)

    /** Held-out set: reported, not gated, so the figure stays honest. */
    @Test fun evaluateHoldout() = evaluate("holdout.psv", "holdout-report.md", gate = false)

    private fun evaluate(file: String, reportName: String, gate: Boolean) {
        val rows = load(file)
        val parser = CommandParser()
        var intentOk = 0
        var slotsOk = 0
        var allOk = 0
        val slotTotals = mutableMapOf<String, Pair<Int, Int>>() // name -> (correct, total)
        var rejectExpected = 0
        var rejectCaught = 0
        var falseRejects = 0
        val failures = mutableListOf<String>()
        val byCat = mutableMapOf<String, Pair<Int, Int>>()

        fun slot(name: String, ok: Boolean) {
            val (c, t) = slotTotals[name] ?: (0 to 0)
            slotTotals[name] = (c + if (ok) 1 else 0) to (t + 1)
        }

        for (r in rows) {
            val p = parser.parse(r.utterance, r.expecting)
            val iOk = p.intent == r.intent
            val amtOk = p.slots.amount?.wholeShillings == r.amount
            val recOk = recipientLabel(p) == r.recipient
            val tillOk = p.slots.till == r.till
            val bizOk = p.slots.businessNumber == r.business
            val accOk = p.slots.accountRef == r.account
            val issueOk = if (r.issue == null) p.issues.isEmpty() else r.issue in p.issues
            slot("amount", amtOk); slot("recipient", recOk); slot("till", tillOk); slot("business", bizOk); slot("account", accOk)
            if (r.issue != null) { rejectExpected++; if (r.issue in p.issues) rejectCaught++ }
            else if (p.issues.isNotEmpty()) falseRejects++
            val sOk = amtOk && recOk && tillOk && bizOk && accOk
            if (iOk) intentOk++
            if (sOk) slotsOk++
            val ok = iOk && sOk && issueOk
            if (ok) allOk++ else failures += "#${r.id} [${r.category}] \"${r.utterance}\" -> intent=${p.intent} amount=${p.slots.amount?.wholeShillings} " +
                "recipient=${recipientLabel(p)} till=${p.slots.till} biz=${p.slots.businessNumber} acc=${p.slots.accountRef} issues=${p.issues}"
            val (c, t) = byCat[r.category] ?: (0 to 0)
            byCat[r.category] = (c + if (ok) 1 else 0) to (t + 1)
        }

        val n = rows.size
        fun pct(a: Int, b: Int) = if (b == 0) "n/a" else "%.1f%% (%d/%d)".format(100.0 * a / b, a, b)
        val report = buildString {
            appendLine("# Voxentra parser — synthetic corpus evaluation")
            appendLine()
            appendLine("Corpus: `core/language/src/test/resources/$file` — $n labelled typed utterances (EN/SW/mixed).")
            appendLine("Environment: JVM unit test (no speech recogniser). In-sample: corpus authored alongside the parser.")
            appendLine()
            appendLine("| Metric | Result |")
            appendLine("|---|---|")
            appendLine("| Intent accuracy | ${pct(intentOk, n)} |")
            appendLine("| All-slot exact match | ${pct(slotsOk, n)} |")
            slotTotals.forEach { (k, v) -> appendLine("| Slot accuracy: $k | ${pct(v.first, v.second)} |") }
            appendLine("| Rejection recall (ambiguous/invalid/secret detected) | ${pct(rejectCaught, rejectExpected)} |")
            appendLine("| False rejections on valid rows | $falseRejects |")
            appendLine("| Fully correct rows | ${pct(allOk, n)} |")
            appendLine()
            appendLine("| Category | Fully correct |")
            appendLine("|---|---|")
            byCat.toSortedMap().forEach { (k, v) -> appendLine("| $k | ${pct(v.first, v.second)} |") }
            appendLine()
            appendLine("## Failures")
            if (failures.isEmpty()) appendLine("None.") else failures.forEach { appendLine("- $it") }
        }
        val out = File("build/reports/corpus").apply { mkdirs() }
        File(out, reportName).writeText(report)
        println(report)

        if (!gate) return
        assertTrue("Need at least 100 labelled examples", n >= 100)
        // Regression gate: these thresholds protect against silent degradation.
        assertTrue("Intent accuracy below 90%:\n$report", intentOk >= n * 0.90)
        assertTrue("All-slot accuracy below 90%:\n$report", slotsOk >= n * 0.90)
        assertTrue("Every expected rejection must be detected:\n$report", rejectCaught == rejectExpected)
    }

    @Test fun `choice answers resolve to an index`() {
        val p = CommandParser()
        assertTrue(p.parse("the second one", Expectation.CHOICE).slots.choiceIndex == 2)
        assertTrue(p.parse("wa kwanza", Expectation.CHOICE).slots.choiceIndex == 1)
        assertTrue(p.parse("number two", Expectation.CHOICE).slots.choiceIndex == 2)
        assertTrue(p.parse("2", Expectation.CHOICE).slots.choiceIndex == 2)
    }
}
