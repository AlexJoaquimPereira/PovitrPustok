package com.biblia.povitrpustok.core.database

import java.text.Normalizer
import java.util.Locale

/**
 * Matches one verse's plain text against the FTS expression produced by
 * `BibleSearchQueryParser` (S1-14), for SQLite builds without FTS5.
 *
 * The expression is parsed into groups:
 *  - each double-quoted run is one group holding its normalized tokens;
 *  - each bare word outside quotes is a one-token group (edge punctuation is
 *    trimmed and a bare FTS operator `or`/`and`/`not` is ignored).
 *
 * The parser drops bare operators from user input as well, so the two search
 * paths agree; a quoted `"and"` is content in both. Booleans are a raw-
 * expression tolerance of the matcher, not a user-facing search feature.
 *
 * Every group must occur in the verse. A one-token group keeps the historical
 * substring test — that is what makes `dil'lo` (with either apostrophe) and
 * edge punctuation work against the corpus. A multi-token group is a phrase:
 * its tokens must occur **contiguously and in order**, mirroring FTS5's
 * phrase semantics; punctuation between the tokens is ignored, exactly like
 * unicode61. This means `"Devan sôrg"` matches “Devan, sôrg” but not
 * “Devan ani sôrg”.
 *
 * Normalization is case- and diacritic-insensitive, with curly apostrophes
 * folded to ASCII — the same contract as the FTS5 `remove_diacritics`
 * tokenizer. This object is pure (no SQLite) so the semantics are unit-tested
 * directly; S1-15 widens the normalization for Romi spelling variants.
 */
internal object ScanQueryMatcher {

    /** Whether [text] satisfies every group of [query]. Pure text matching. */
    fun matches(text: String, query: String): Boolean = matches(text, parse(query))

    /**
     * [matches] with the expression already parsed: the scan visits one verse
     * per row, so the query must not be re-tokenized for every row.
     */
    fun matches(text: String, groups: List<List<String>>): Boolean {
        if (groups.isEmpty()) return false

        val normalized = normalize(text)
        // The common case is one-word groups; keep the historical, faster
        // substring path and only tokenize when a phrase actually needs it.
        if (groups.all { it.size == 1 }) {
            return groups.all { group -> normalized.contains(group.single()) }
        }

        val tokens = tokenize(text)
        return groups.all { group ->
            if (group.size == 1) {
                normalized.contains(group.single())
            } else {
                tokens.containsSequence(group)
            }
        }
    }

    /** The groups of an FTS expression; empty when there is nothing to match. */
    internal fun parse(query: String): List<List<String>> {
        val groups = mutableListOf<List<String>>()
        var cursor = 0
        for (match in QUOTED.findAll(query)) {
            addBareWords(query.substring(cursor, match.range.first), groups)
            val tokens = tokenize(match.groupValues[1])
            if (tokens.isNotEmpty()) groups += tokens
            cursor = match.range.last + 1
        }
        addBareWords(query.substring(cursor), groups)
        return groups
    }

    /** Case- and diacritic-insensitive form, with curly apostrophes folded. */
    internal fun normalize(value: String): String =
        Normalizer.normalize(
            value
                .replace('\u2018', '\'')
                .replace('\u2019', '\'')
                .replace('\u201A', '\'')
                .replace('\u02BC', '\''),
            Normalizer.Form.NFD
        )
            .replace(COMBINING_MARKS, "")
            .lowercase(Locale.ROOT)

    /** Word tokens in source order; punctuation and apostrophes separate. */
    internal fun tokenize(value: String): List<String> =
        value.split(NON_ALPHANUMERIC)
            .map(::normalize)
            .filter { it.isNotEmpty() }

    private fun addBareWords(text: String, groups: MutableList<List<String>>) {
        text.split(WHITESPACE).forEach { word ->
            val trimmed = word.trim { char -> !char.isLetterOrDigit() }
            val normalized = normalize(trimmed)
            if (normalized.isNotEmpty() && normalized !in FTS_OPERATORS) {
                groups += listOf(normalized)
            }
        }
    }

    private fun List<String>.containsSequence(sequence: List<String>): Boolean {
        if (sequence.size > size) return false
        for (start in 0..size - sequence.size) {
            if (subList(start, start + sequence.size) == sequence) return true
        }
        return false
    }

    private val WHITESPACE = Regex("\\s+")
    private val NON_ALPHANUMERIC = Regex("[^\\p{L}\\p{N}]+")
    private val COMBINING_MARKS = Regex("\\p{M}+")
    private val QUOTED = Regex("\"([^\"]*)\"")
    private val FTS_OPERATORS = setOf("or", "and", "not")
}
