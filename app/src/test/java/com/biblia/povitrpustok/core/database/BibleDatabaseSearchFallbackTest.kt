package com.biblia.povitrpustok.core.database

import androidx.test.core.app.ApplicationProvider
import com.biblia.povitrpustok.feature.search.BibleSearchQueryParser
import com.biblia.povitrpustok.testutil.CorpusAvailabilityRule
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Search must remain functional on SQLite builds without FTS5. Robolectric's
 * desktop SQLite is one such build, so these tests exercise the scan fallback
 * directly (the FTS5 path is covered by the instrumented suite).
 */
@RunWith(RobolectricTestRunner::class)
class BibleDatabaseSearchFallbackTest {

    @get:Rule
    val corpusAvailabilityRule = CorpusAvailabilityRule()

    @Test
    fun scan_fallback_matches_accented_source_text_and_honours_the_limit() = runBlocking {
        val provider = AssetBibleDatabaseProvider(ApplicationProvider.getApplicationContext())
        try {
            val database = provider.openBook("jakob")

            val hits = database.searchVerses("subhagi", limit = 10)
            assertTrue("the fallback must match the source text ignoring accents", hits.isNotEmpty())

            val capped = database.searchVerses("subhagi", limit = 1)
            assertEquals("the per-book limit must be respected", 1, capped.size)
            assertTrue(
                "edge punctuation must be ignored like the FTS tokenizer",
                database.searchVerses("subhagi,", limit = 10).isNotEmpty()
            )
            assertTrue(
                "curly and ASCII apostrophes must match the same source text",
                database.searchVerses("dil'lo", limit = 10).isNotEmpty()
            )
            assertTrue("invalid queries must not fabricate hits", database.searchVerses("zzzznotthere", 10).isEmpty())
        } finally {
            provider.close()
        }
    }

    @Test
    fun scan_fallback_requires_phrase_words_to_be_contiguous() = runBlocking {
        val provider = AssetBibleDatabaseProvider(ApplicationProvider.getApplicationContext())
        try {
            val database = provider.openBook("Utpoti")

            // Genesis 1:1: "Orombak Devan sôrg ani prithum’ rochlim."
            val phrase = database.searchVerses("\"Devan sôrg\"", limit = 10)
            assertTrue(
                "the contiguous Genesis 1:1 phrase must match",
                phrase.any { it.chapterNumber == 1 && it.verseStart == 1 }
            )

            // Both words are in the verse, but in a different order/position.
            val separated = database.searchVerses("\"Orombak ani\"", limit = 10)
            assertFalse(
                "words that are not adjacent must not satisfy the phrase",
                separated.any { it.chapterNumber == 1 && it.verseStart == 1 }
            )
        } finally {
            provider.close()
        }
    }

    @Test
    fun scan_fallback_matches_romi_spelling_variants_through_the_parser() = runBlocking {
        val provider = AssetBibleDatabaseProvider(ApplicationProvider.getApplicationContext())
        val parser = BibleSearchQueryParser()
        try {
            val database = provider.openBook("hebrevank")

            // S1-15: the corpus spells the word Pustok; Pustak is the
            // documented variant and must still find the verse.
            val expression = parser.parse("Pustak")
            assertTrue("the variant query must parse", expression != null)
            val hits = database.searchVerses(expression!!, limit = 10)
            assertTrue(
                "Pustak must match the corpus's Pustok",
                hits.any { it.chapterNumber == 3 && it.plainText.contains("Pustok") }
            )

            // Diacritics: the corpus has sôrg; an unaccented query matches.
            val diacritic = parser.parse("sorg")
            assertTrue("the diacritic query must parse", diacritic != null)
            assertTrue(
                "sorg must match the corpus's sôrg",
                database.searchVerses(diacritic!!, limit = 10).isNotEmpty()
            )
        } finally {
            provider.close()
        }
    }
}
