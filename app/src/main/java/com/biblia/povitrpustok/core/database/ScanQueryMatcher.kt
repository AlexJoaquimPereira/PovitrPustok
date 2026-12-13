package com.biblia.povitrpustok.core.database

/**
 * Matches one verse's plain text against the FTS expression produced by
 * `BibleSearchQueryParser` (S1-14 phrases; S1-15 Romi variants), for SQLite
 * builds without FTS5.
 *
 * The expression is parsed into [QueryTerm]s. Each term is one user term and
 * holds its alternatives:
 *  - a plain term has one alternative holding its normalized tokens;
 *  - an OR group emitted for a documented Romi variant (`("pustak" OR
 *    "pustok")`) has one alternative per spelling.
 *
 * Every term must match the verse; inside a term any alternative may match.
 * A one-token alternative keeps the historical substring test — that is what
 * makes `dil'lo` (with either apostrophe) and edge punctuation work against
 * the corpus. A multi-token alternative is a phrase: its tokens must occur
 * **contiguously and in order**, mirroring FTS5's phrase semantics;
 * punctuation between the tokens is ignored, exactly like unicode61. This
 * means `"Devan sôrg"` matches “Devan, sôrg” but not “Devan ani sôrg”.
 *
 * Normalization is defined once in [RomiSearchText]: case- and
 * diacritic-insensitive, curly apostrophes folded to ASCII, plus the
 * documented Romi spelling variants (S1-15). A bare `or`/`and`/`not` outside
 * quotes is ignored, matching the parser. This object is pure (no SQLite) so
 * the semantics are unit-tested directly.
 */
internal object ScanQueryMatcher {

    /** Whether [text] satisfies every term of [query]. Pure text matching. */
    fun matches(text: String, query: String): Boolean = matches(text, parse(query))

    /**
     * [matches] with the expression already parsed: the scan visits one verse
     * per row, so the query must not be re-tokenized for every row.
     */
    fun matches(text: String, terms: List<QueryTerm>): Boolean {
        if (terms.isEmpty()) return false

        val normalized = RomiSearchText.normalize(text)
        // The common case is one-word terms; keep the historical, faster
        // substring path and only tokenize when a phrase actually needs it.
        if (terms.all { term -> term.alternatives.all { it.size == 1 } }) {
            return terms.all { term ->
                term.alternatives.any { alternative -> normalized.contains(alternative.single()) }
            }
        }

        val tokens = RomiSearchText.tokenize(text)
        return terms.all { term ->
            term.alternatives.any { alternative ->
                if (alternative.size == 1) {
                    normalized.contains(alternative.single())
                } else {
                    tokens.containsSequence(alternative)
                }
            }
        }
    }

    /** The terms of an FTS expression; empty when there is nothing to match. */
    internal fun parse(query: String): List<QueryTerm> {
        val terms = mutableListOf<QueryTerm>()
        val lexemes = lex(query)
        var index = 0
        while (index < lexemes.size) {
            when (val lexeme = lexemes[index]) {
                is QueryLexeme.Phrase -> {
                    phraseAlternative(lexeme.text)?.let { terms += QueryTerm(listOf(it)) }
                    index++
                }
                is QueryLexeme.Word -> {
                    bareAlternative(lexeme.text)?.let { terms += QueryTerm(listOf(it)) }
                    index++
                }
                QueryLexeme.GroupStart -> {
                    val alternatives = mutableListOf<List<String>>()
                    index++
                    while (index < lexemes.size && lexemes[index] != QueryLexeme.GroupEnd) {
                        when (val inner = lexemes[index]) {
                            is QueryLexeme.Phrase ->
                                phraseAlternative(inner.text)?.let { alternatives += it }
                            is QueryLexeme.Word ->
                                bareAlternative(inner.text)?.let { alternatives += it }
                            else -> Unit // the emitted grammar has no nested groups
                        }
                        index++
                    }
                    if (index < lexemes.size) index++ // closing ')'
                    if (alternatives.isNotEmpty()) terms += QueryTerm(alternatives)
                }
                QueryLexeme.GroupEnd -> index++ // stray ')'
            }
        }
        return terms
    }

    private fun phraseAlternative(text: String): List<String>? =
        RomiSearchText.tokenize(text).takeIf { it.isNotEmpty() }

    private fun bareAlternative(text: String): List<String>? {
        val trimmed = text.trim { char -> !char.isLetterOrDigit() }
        if (trimmed.isEmpty()) return null
        val normalized = RomiSearchText.normalize(trimmed)
        if (normalized.isEmpty() || normalized in FTS_OPERATORS) return null
        return listOf(normalized)
    }

    private fun lex(query: String): List<QueryLexeme> =
        LEXEME.findAll(query).map { match ->
            when {
                match.value.startsWith("\"") -> QueryLexeme.Phrase(match.groupValues[1])
                match.groupValues[2] == "(" -> QueryLexeme.GroupStart
                match.groupValues[2] == ")" -> QueryLexeme.GroupEnd
                else -> QueryLexeme.Word(match.groupValues[3])
            }
        }.toList()

    private fun List<String>.containsSequence(sequence: List<String>): Boolean {
        if (sequence.size > size) return false
        for (start in 0..size - sequence.size) {
            if (subList(start, start + sequence.size) == sequence) return true
        }
        return false
    }

    private sealed interface QueryLexeme {
        data class Phrase(val text: String) : QueryLexeme
        data class Word(val text: String) : QueryLexeme
        data object GroupStart : QueryLexeme
        data object GroupEnd : QueryLexeme
    }

    private val LEXEME = Regex("\"([^\"]*)\"|([()])|([^\\s()\"]+)")
    private val FTS_OPERATORS = setOf("or", "and", "not")
}

/**
 * One user term: every alternative is a normalized token sequence (a phrase).
 * A plain term has one alternative; a variant-expanded FTS OR group has one
 * per spelling.
 */
internal class QueryTerm(val alternatives: List<List<String>>) {
    init {
        require(alternatives.isNotEmpty()) { "a search term needs at least one alternative" }
    }
}
