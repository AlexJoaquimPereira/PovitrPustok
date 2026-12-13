package com.biblia.povitrpustok.core.database

import java.text.Normalizer
import java.util.Locale

/**
 * S1-15: one Romi search-text definition shared by every search path.
 *
 * The corpus FTS5 indexes use unicode61 with `remove_diacritics`, so the
 * accent pairs named by S1-15 (`ã`/`a`, `ñ`/`n`, `ç`/`c`, plus the corpus's
 * `ô`/`o` and `ê`/`e`) already match there. This object states the same rule
 * explicitly for the no-FTS5 scan fallback and the snippet locator, and adds
 * the curated spelling variants that diacritic folding cannot express
 * (`Konknni`/`Konkani`, `Pustok`/`Pustak`).
 *
 * Normalization is case- and diacritic-insensitive (NFD, every combining
 * mark removed) and folds curly apostrophes to ASCII. Variant expansion is
 * deliberately closed: only the stems below are equivalent, and a stem is
 * replaced at the start of a token so inflected forms keep their suffix.
 * There is no edit distance and no general vowel folding, so unrelated
 * words never collide.
 *
 * The FTS index and tokenizer are untouched: query-side expansion lives in
 * `BibleSearchQueryParser`, and FTS5 keeps its normal phrase/AND/OR
 * semantics.
 */
internal object RomiSearchText {

    /** Case- and diacritic-insensitive form, with curly apostrophes folded. */
    fun normalize(value: String): String =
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
    fun tokenize(value: String): List<String> =
        value.split(NON_ALPHANUMERIC)
            .map(::normalize)
            .filter { it.isNotEmpty() }

    /**
     * [normalizedToken] followed by the documented Romi spelling variants.
     * The original is always first, so callers can preserve its spelling;
     * a variant stem is replaced at the start only, keeping any suffix
     * (`Pustokachem` also expands to `Pustakachem`).
     */
    fun variants(normalizedToken: String): List<String> {
        val variants = mutableListOf(normalizedToken)
        for ((first, second) in VARIANT_STEMS) {
            if (normalizedToken.startsWith(first)) {
                variants += second + normalizedToken.removePrefix(first)
            }
            if (normalizedToken.startsWith(second)) {
                variants += first + normalizedToken.removePrefix(second)
            }
        }
        return variants.distinct()
    }

    private val NON_ALPHANUMERIC = Regex("[^\\p{L}\\p{N}]+")
    private val COMBINING_MARKS = Regex("\\p{M}+")

    /**
     * Documented Romi spelling variants, in normalized form. Keep this list
     * closed and evidence-based: every new pair changes search results, so it
     * needs the same fixture-backed test coverage as the core pairs.
     */
    private val VARIANT_STEMS = listOf(
        "pustok" to "pustak",
        "konknni" to "konkani",
    )
}
