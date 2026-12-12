package com.biblia.povitrpustok.feature.search

import java.util.Locale
import javax.inject.Inject

/**
 * Prepares raw user input for FTS5 MATCH (implementation plan §24; S1-14
 * phrase support).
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
 *     search paths therefore treat the words identically.
 *
 * This makes malformed FTS syntax from user input impossible: stray quotes,
 * `*`, `:`, parentheses, `^` and `-` lose their special meaning inside phrase
 * quotes and cannot crash the application. Quotes only start a phrase at a
 * token boundary; a quote inside a word is simply dropped. `James 1:5` is
 * deliberately treated as an ordinary multi-term query (no reference parsing
 * in this phase).
 *
 * No custom Unicode normalization: the corpus FTS5 build uses unicode61 with
 * remove_diacritics, so accented and unaccented terms already match
 * interchangeably (verified against the real databases). S1-15 widens this
 * for Romi variants on both the FTS5 and scan paths.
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
        return terms.joinToString(separator = " ") { "\"${it.text}\"" }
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
        val OPERATORS = setOf("or", "and", "not")
    }
}
