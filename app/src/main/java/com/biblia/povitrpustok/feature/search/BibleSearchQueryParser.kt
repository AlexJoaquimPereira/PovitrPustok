package com.biblia.povitrpustok.feature.search

import com.biblia.povitrpustok.core.database.RomiSearchText
import java.util.Locale
import javax.inject.Inject

/**
 * Prepares raw user input for FTS5 MATCH (implementation plan §24; S1-14
 * phrase support; S1-15 Romi variant tolerance).
 *
 * Exact transformation:
 *  1. trim surrounding whitespace and collapse runs of whitespace;
 *  2. blank input yields `null` — the caller must not run a database
 *     search (empty queries must never become `MATCH *`);
 *  3. a double-quoted run becomes ONE FTS5 phrase, so `"green pastures"` is
 *     the two-word phrase, not two independent terms;
 *  4. an unclosed quote runs to the end of the input (the user's remaining
 *     words are the phrase);
 *  5. every term is wrapped as a double-quoted FTS5 phrase and terms are
 *     joined by a space, which FTS5 interprets as AND;
 *  6. embedded double quotes inside a bare word are removed, preserving the
 *     pre-S1-14 behaviour for `hel"lo`;
 *  7. a bare `and`/`or`/`not` is dropped (FTS boolean words are not a user
 *     feature here), while a quoted `"and"` stays a literal phrase — both
 *     search paths therefore treat the words identically;
 *  8. a documented Romi spelling variant expands to an OR group of phrases,
 *     e.g. `Pustak` becomes `("pustak" OR "pustok")`; inside a quoted phrase
 *     the expansion is a cross-product of the words' alternatives, capped so
 *     a pathological input cannot produce a huge expression.
 *
 * Diacritics and curly apostrophes need no expansion here: the corpus FTS5
 * tokenizer folds them, and the scan fallback uses [RomiSearchText]. The
 * index and tokenizer are untouched — expansion is query-side, so FTS5
 * keeps its normal phrase/AND/OR semantics.
 *
 * This makes malformed FTS syntax from user input impossible: stray quotes,
 * `*`, `:`, parentheses, `^` and `-` lose their special meaning inside phrase
 * quotes and cannot crash the application. Quotes only start a phrase at a
 * token boundary; a quote inside a word is simply dropped. `James 1:5` is
 * deliberately treated as an ordinary multi-term query (no reference parsing
 * in this phase).
 */
class BibleSearchQueryParser @Inject constructor() {

    /**
     * @return a safe FTS5 expression, or null for a blank/unsafe query.
     */
    fun parse(rawQuery: String): String? {
        val terms = tokenize(rawQuery.trim())
            .filter { term ->
                // A bare boolean word carries no FTS meaning for the user;
                // quoting it is the explicit way to search the word itself.
                term.quoted || term.text.lowercase(Locale.ROOT) !in OPERATORS
            }
        if (terms.isEmpty()) return null
        return terms.joinToString(separator = " ") { expressionFor(it) }
    }

    private fun expressionFor(term: Term): String =
        if (term.quoted) quotedExpression(term.text) else bareExpression(term.text)

    /** A bare word is one phrase; a variant becomes a one-token OR group. */
    private fun bareExpression(text: String): String {
        val trimmed = text.trim { char -> !char.isLetterOrDigit() }
        val normalized = RomiSearchText.normalize(trimmed)
        if (normalized.isEmpty()) return "\"$text\""
        val variants = RomiSearchText.variants(normalized)
        if (variants.size == 1) return "\"$text\""
        return alternativesExpression(variants)
    }

    /**
     * A quoted phrase keeps its phrase semantics; when any word has a
     * documented variant, the phrase expands to the cross-product of its
     * words' alternatives (bounded by [MAX_VARIANT_COMBINATIONS]).
     */
    private fun quotedExpression(text: String): String {
        val words = WORD.findAll(text).map { it.value }.toList()
        if (words.isEmpty()) return "\"$text\""
        val combinations = combinations(words.map(::formsFor))
        if (combinations.size == 1) return "\"$text\""
        return alternativesExpression(combinations.map { it.joinToString(" ") })
    }

    /**
     * The spellings of one phrase word: the user's spelling when it has no
     * documented variant, otherwise the normalized variant forms.
     */
    private fun formsFor(word: String): List<String> {
        val normalized = RomiSearchText.normalize(word)
        if (normalized.isEmpty()) return listOf(word)
        val variants = RomiSearchText.variants(normalized)
        return if (variants.size == 1) listOf(word) else variants
    }

    private fun alternativesExpression(alternatives: List<String>): String =
        alternatives.joinToString(separator = " OR ", prefix = "(", postfix = ")") {
            "\"$it\""
        }

    /**
     * Cartesian product of the words' forms. Above the cap the phrase is left
     * unexpanded instead of emitting an unbounded expression; a single
     * combination is emitted as the original phrase text by the caller.
     */
    private fun combinations(formsPerWord: List<List<String>>): List<List<String>> {
        var total = 1L
        for (forms in formsPerWord) {
            total *= forms.size
            if (total > MAX_VARIANT_COMBINATIONS) {
                return listOf(formsPerWord.map { it.first() })
            }
        }
        var result = listOf(emptyList<String>())
        for (forms in formsPerWord) {
            result = result.flatMap { prefix -> forms.map { prefix + it } }
        }
        return result
    }

    /**
     * Scans the input into phrase units. A unit is the content of a quoted
     * run (spaces preserved) or a bare word with any quotes stripped.
     */
    private fun tokenize(input: String): List<Term> {
        val terms = mutableListOf<Term>()
        var index = 0
        while (index < input.length) {
            while (index < input.length && input[index].isWhitespace()) index++
            if (index >= input.length) break

            if (input[index] == '"') {
                index++ // opening quote
                val start = index
                while (index < input.length && input[index] != '"') index++
                val phrase = collapseWhitespace(input.substring(start, index))
                if (index < input.length) index++ // closing quote, when present
                if (phrase.isNotEmpty()) terms += Term(phrase, quoted = true)
            } else {
                val start = index
                while (index < input.length && !input[index].isWhitespace()) index++
                val word = input.substring(start, index).replace("\"", "").trim()
                if (word.isNotEmpty()) terms += Term(word, quoted = false)
            }
        }
        return terms
    }

    private class Term(val text: String, val quoted: Boolean)

    private fun collapseWhitespace(value: String): String =
        WHITESPACE_REGEX.replace(value.trim(), " ").trim()

    private companion object {
        val WHITESPACE_REGEX = Regex("\\s+")
        val WORD = Regex("[\\p{L}\\p{N}]+")
        val OPERATORS = setOf("or", "and", "not")

        /** Phrase combinations above this are left unexpanded. */
        const val MAX_VARIANT_COMBINATIONS = 8
    }
}
