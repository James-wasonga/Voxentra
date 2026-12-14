package com.voxentra.core.voice

import com.voxentra.core.language.CommandParser
import com.voxentra.core.language.Expectation
import com.voxentra.core.model.IntentType
import com.voxentra.core.model.ParsedCommand
import com.voxentra.core.model.Transcript

/**
 * Chooses among recogniser alternatives deterministically: prefers a hypothesis that yields a known
 * intent and slots with no validation issues. Never merges slots across hypotheses.
 */
object AlternativeSelector {
    fun select(t: Transcript, parser: CommandParser, expecting: Expectation): Pair<String, ParsedCommand> {
        val candidates = (listOf(t.text) + t.alternatives).distinct().take(5)
        val parsed = candidates.map { it to parser.parse(it, expecting) }
        return parsed.withIndex().maxBy { (i, c) -> score(c.second) * 10 - i }.value
    }

    private fun score(p: ParsedCommand): Int {
        var s = 0
        if (p.intent != IntentType.UNKNOWN) s += 4
        if (!p.slots.isEmpty) s += 2
        if (p.issues.isEmpty()) s += 3
        return s
    }
}
