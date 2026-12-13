package com.biblia.povitrpustok.core.database

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * S1-15: the shared Romi normalization and the closed spelling-variant list.
 */
class RomiSearchTextTest {

    @Test
    fun normalization_folds_case_and_diacritics() {
        assertEquals("sorg", RomiSearchText.normalize("Sôrg"))
        assertEquals("sorg", RomiSearchText.normalize("SÕRG"))
        assertEquals("sorg", RomiSearchText.normalize("sorg"))
        assertEquals("montanha", RomiSearchText.normalize("Montanhã"))
        assertEquals("franca", RomiSearchText.normalize("França"))
        assertEquals("tannem", RomiSearchText.normalize("Tãnnem"))
        assertEquals("ek", RomiSearchText.normalize("Êk"))
    }

    @Test
    fun normalization_folds_every_curly_apostrophe_to_ascii() {
        assertEquals("dil'lo", RomiSearchText.normalize("dil'lo"))
        assertEquals("dil'lo", RomiSearchText.normalize("dil\u2019lo"))
        assertEquals("dil'lo", RomiSearchText.normalize("dil\u2018lo"))
        assertEquals("dil'lo", RomiSearchText.normalize("dil\u201Alo"))
        assertEquals("dil'lo", RomiSearchText.normalize("dil\u02BClo"))
    }

    @Test
    fun normalization_is_idempotent() {
        val values = listOf("Sôrg", "dil’lo", "França", "Pustokachem", "Ẽk")
        for (value in values) {
            val once = RomiSearchText.normalize(value)
            assertEquals(value, once, RomiSearchText.normalize(once))
        }
    }

    @Test
    fun tokenization_splits_punctuation_and_apostrophes() {
        assertEquals(listOf("devan", "sorg"), RomiSearchText.tokenize("Devan, Sôrg!"))
        assertEquals(listOf("dil", "lo"), RomiSearchText.tokenize("dil’lo"))
        assertEquals(listOf("1", "5"), RomiSearchText.tokenize("1:5"))
        assertTrue(RomiSearchText.tokenize("... ").isEmpty())
    }

    @Test
    fun the_documented_spelling_variants_are_bidirectional() {
        assertEquals(listOf("pustok", "pustak"), RomiSearchText.variants("pustok"))
        assertEquals(listOf("pustak", "pustok"), RomiSearchText.variants("pustak"))
        assertEquals(listOf("konknni", "konkani"), RomiSearchText.variants("konknni"))
        assertEquals(listOf("konkani", "konknni"), RomiSearchText.variants("konkani"))
    }

    @Test
    fun variant_stems_keep_the_inflected_suffix() {
        assertEquals(
            listOf("pustokachem", "pustakachem"),
            RomiSearchText.variants("pustokachem")
        )
        assertEquals(
            listOf("pustokar", "pustakar"),
            RomiSearchText.variants("pustokar")
        )
    }

    @Test
    fun unrelated_words_are_not_expanded() {
        assertEquals(listOf("sorg"), RomiSearchText.variants("sorg"))
        assertEquals(listOf("pusta"), RomiSearchText.variants("pusta"))
        assertEquals(listOf("konkni"), RomiSearchText.variants("konkni"))
        assertEquals(listOf("dev"), RomiSearchText.variants("dev"))
    }

    @Test
    fun variant_lookup_is_case_free_because_the_input_is_normalized_first() {
        assertFalse(RomiSearchText.variants(RomiSearchText.normalize("Pustak")).size == 1)
    }
}
