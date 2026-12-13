package com.biblia.povitrpustok.core.database

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * S1-14: the no-FTS5 scan matcher's phrase semantics.
 *
 * The parser turns a quoted run into one FTS5 phrase. The scan fallback must
 * agree: phrase tokens are contiguous and ordered, while an unquoted
 * multi-word query stays an AND of independent terms. Normalization is the
 * same case/diacritic folding the FTS5 tokenizer applies.
 */
class ScanQueryMatcherTest {

    private fun matches(text: String, query: String) = ScanQueryMatcher.matches(text, query)

    @Test
    fun single_terms_match_ignoring_case_and_diacritics() {
        assertTrue(matches("Orombak Devan sôrg ani prithum", "orombak"))
        assertTrue(matches("Orombak Devan sôrg ani prithum", "SORG"))
    }

    @Test
    fun single_terms_keep_the_historical_substring_and_punctuation_behaviour() {
        assertTrue(matches("Devan mhollem: ‘Uzvadd zaum!’", "Uzvadd,"))
        // The one-token group is a substring test, so it also matches inside
        // a word; this is the pre-S1-14 contract and is deliberately kept.
        assertTrue(matches("prithumek", "rithume"))
    }

    @Test
    fun curly_and_ascii_apostrophes_match_the_same_text() {
        assertTrue(matches("dil’lo", "dil'lo"))
    }

    @Test
    fun a_quoted_phrase_requires_contiguous_ordered_words() {
        assertTrue(matches("Devan sôrg ani prithum rochlim", "\"Devan sôrg\""))
        assertFalse(
            "the words exist but are not adjacent, so this is not the phrase",
            matches("Devan ani sôrg rochlim", "\"Devan sôrg\"")
        )
        assertFalse(
            "order matters for a phrase",
            matches("sôrg Devan", "\"Devan sôrg\"")
        )
    }

    @Test
    fun phrase_matching_ignores_punctuation_and_case_between_words() {
        assertTrue(matches("Devan, Sôrg! ani", "\"devan sorg\""))
        assertTrue(matches("dil’lo", "\"dil lo\""))
    }

    @Test
    fun all_groups_must_match() {
        assertTrue(matches("Devan sôrg ani", "\"Devan\" \"sorg\""))
        assertFalse(matches("Devan sôrg ani", "\"Devan\" \"rochlim\""))
    }

    @Test
    fun an_unquoted_multi_word_query_is_still_an_and_of_terms() {
        // Punctuation between the words must not turn this into a phrase.
        assertTrue(matches("sôrg ani ... Devan", "Devan sorg"))
    }

    @Test
    fun blank_and_empty_queries_never_match() {
        assertFalse(matches("anything", ""))
        assertFalse(matches("anything", "   "))
        assertFalse(matches("anything", "\"\""))
        assertFalse(matches("anything", "\"   \""))
    }

    @Test
    fun fts_operator_words_are_ignored_outside_phrases() {
        assertTrue(matches("dev x", "dev OR x"))
        assertFalse(matches("dev only", "dev OR x"))
        // Quoted, the operator is content, matching the parser's contract.
        assertTrue(matches("dev and x", "dev \"and\" x"))
        assertFalse(matches("dev x", "dev \"and\" x"))
    }

    @Test
    fun a_pre_parsed_query_matches_like_the_expression() {
        val groups = ScanQueryMatcher.parse("\"Devan sôrg\"")
        assertTrue(ScanQueryMatcher.matches("Devan sôrg", groups))
        assertFalse(ScanQueryMatcher.matches("Devan ani sôrg", groups))
    }

    @Test
    fun documented_romi_variants_match_either_spelling() {
        val pustak = "(\"pustak\" OR \"pustok\")"
        assertTrue(matches("Tujea Pustokachem utor", pustak))
        assertTrue(matches("Barukachem Pustak", pustak))
        assertTrue(matches("Konknni bhaxa", "(\"konkani\" OR \"konknni\")"))
        assertFalse(matches("Dev sôrg", pustak))
    }

    @Test
    fun an_or_group_is_one_term_with_alternatives() {
        val terms = ScanQueryMatcher.parse("(\"pustak\" OR \"pustok\")")
        assertEquals("one term, not two AND terms", 1, terms.size)
        assertEquals("both spellings are alternatives", 2, terms.single().alternatives.size)
        assertTrue(ScanQueryMatcher.matches("Pustokachem", terms))
        assertFalse(ScanQueryMatcher.matches("sôrg", terms))
    }

    @Test
    fun an_or_group_combines_with_and_terms() {
        assertTrue(matches("dev pustok", "dev (\"pustak\" OR \"pustok\")"))
        assertFalse(matches("dev sôrg", "dev (\"pustak\" OR \"pustok\")"))
    }

    @Test
    fun a_variant_phrase_requires_contiguous_words_in_either_spelling() {
        val phrase = "(\"Devan pustak\" OR \"Devan pustok\")"
        assertTrue(matches("Devan Pustok rochlo", phrase))
        assertTrue(matches("Devan Pustak rochlo", phrase))
        assertFalse(matches("Devan ani Pustok rochlo", phrase))
    }
}
