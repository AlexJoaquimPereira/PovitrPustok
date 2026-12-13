package com.biblia.povitrpustok.feature.search

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * JVM tests for [BibleSearchQueryParser] (implementation plan §24).
 */
class BibleSearchQueryParserTest {

    private val parser = BibleSearchQueryParser()

    @Test
    fun blank_and_whitespace_queries_yield_no_search() {
        assertNull(parser.parse(""))
        assertNull(parser.parse("   "))
        assertNull(parser.parse("\t\n  "))
        assertNull(parser.parse("   \"\"   "))
    }

    @Test
    fun surrounding_whitespace_is_trimmed() {
        assertEquals("\"dev\"", parser.parse("  dev  "))
    }

    @Test
    fun repeated_whitespace_collapses_to_single_spaces() {
        assertEquals("\"dev\" \"sorvespor\"", parser.parse("dev \t  sorvespor"))
    }

    @Test
    fun multi_term_queries_become_and_phrases() {
        assertEquals("\"tujea\" \"peleacho\"", parser.parse("tujea peleacho"))
    }

    @Test
    fun ordinary_word_stays_an_ordinary_word() {
        assertEquals("\"subhagi\"", parser.parse("subhagi"))
    }

    @Test
    fun apostrophe_terms_are_kept_inside_phrase_quotes() {
        // verified against the corpus: MATCH '"dil''lo"' matches dil'lo
        assertEquals("\"dil'lo\"", parser.parse("dil'lo"))
    }

    @Test
    fun fts_special_characters_lose_their_meaning_and_cannot_crash() {
        // stray quotes are removed; the rest is wrapped in phrase quotes
        assertEquals("\"hello\"", parser.parse("hel\"lo"))
        assertEquals("\"hello\"", parser.parse("\"hello"))
        // * : ( ) ^ - lose FTS meaning inside phrase quotes
        assertEquals("\"hello*\"", parser.parse("hello*"))
        assertEquals("\"James\" \"1:5\"", parser.parse("James 1:5"))
        assertEquals("\"(test)\"", parser.parse("(test)"))
        assertEquals("\"-x\"", parser.parse("-x"))
        assertEquals("\"a^b\"", parser.parse("a^b"))
    }

    @Test
    fun a_quoted_run_is_one_phrase_not_separate_terms() {
        assertEquals("\"the Lord is my shepherd\"", parser.parse("\"the Lord is my shepherd\""))
    }

    @Test
    fun phrases_and_bare_words_combine_as_an_and_query() {
        assertEquals(
            "\"shepherd\" \"green pastures\" \"still\"",
            parser.parse("shepherd \"green pastures\" still")
        )
    }

    @Test
    fun repeated_whitespace_inside_a_phrase_collapses() {
        assertEquals("\"green pastures\"", parser.parse("\"green \t  pastures\""))
    }

    @Test
    fun an_unclosed_quote_searches_the_remaining_phrase() {
        assertEquals("\"the Lord\"", parser.parse("\"the Lord"))
        assertEquals("\"green pastures\" \"still\"", parser.parse("\"green pastures\" \"still"))
    }

    @Test
    fun empty_quotes_are_ignored() {
        assertNull(parser.parse("\"\""))
        assertNull(parser.parse("  \"   \"  "))
        assertEquals("\"dev\"", parser.parse("\"\" dev \"\""))
    }

    @Test
    fun bare_boolean_words_are_dropped_while_quoted_ones_are_content() {
        // The parser and the scan matcher must agree: a bare FTS boolean word
        // is not a search term, but an explicitly quoted one is.
        assertEquals("\"dev\" \"sorg\"", parser.parse("dev and sorg"))
        assertEquals("\"dev\" \"sorg\"", parser.parse("dev OR sorg"))
        assertEquals("\"and\"", parser.parse("\"and\""))
        assertEquals("\"bread\" \"and\" \"wine\"", parser.parse("bread \"and\" wine"))
        assertNull(parser.parse("and"))
    }

    @Test
    fun two_adjacent_phrases_stay_separate_units() {
        assertEquals("\"green pastures\" \"still waters\"", parser.parse("\"green pastures\"\"still waters\""))
    }

    @Test
    fun reference_like_input_stays_an_ordinary_query() {
        val expression = parser.parse("James 1:5")
        assertFalse("no reference parsing in this phase", expression!!.startsWith("("))
        assertTrue(expression.contains("\"james\"", ignoreCase = true) || expression.contains("\"James\""))
    }

    @Test
    fun documented_romi_spelling_variants_expand_to_or_groups() {
        assertEquals("(\"pustak\" OR \"pustok\")", parser.parse("Pustak"))
        assertEquals("(\"pustok\" OR \"pustak\")", parser.parse("Pustok"))
        assertEquals("(\"konkani\" OR \"konknni\")", parser.parse("Konkani"))
        // An inflected form keeps its suffix.
        assertEquals("(\"pustakachem\" OR \"pustokachem\")", parser.parse("Pustakachem"))
        // A word outside the documented list is untouched.
        assertEquals("\"Sorg\"", parser.parse("Sorg"))
    }

    @Test
    fun variant_phrases_expand_as_a_cross_product() {
        assertEquals(
            "(\"Devan pustak\" OR \"Devan pustok\")",
            parser.parse("\"Devan Pustak\"")
        )
        assertEquals(
            "(\"pustak Devan\" OR \"pustok Devan\")",
            parser.parse("\"Pustak Devan\"")
        )
    }

    @Test
    fun variant_expansion_keeps_the_and_structure() {
        assertEquals("\"dev\" (\"pustak\" OR \"pustok\")", parser.parse("dev Pustak"))
    }

    @Test
    fun a_pathological_phrase_is_left_unexpanded_at_the_combination_cap() {
        // Four variant words would be 2^4 combinations; the parser keeps the
        // user's phrase instead of emitting an unbounded expression.
        val phrase = "\"Pustak Pustok Pustak Pustok\""
        assertEquals(phrase, parser.parse(phrase))
    }
}
