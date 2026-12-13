package com.biblia.povitrpustok.data.bible

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.biblia.povitrpustok.core.database.AssetBibleDatabaseProvider
import com.biblia.povitrpustok.core.result.BibleDataException
import com.biblia.povitrpustok.core.result.BibleDatabaseAccessException
import com.biblia.povitrpustok.core.result.CorruptBibleDatabaseException
import com.biblia.povitrpustok.domain.model.BibleEditions
import com.biblia.povitrpustok.domain.repository.BibleSearchRepository
import com.biblia.povitrpustok.feature.search.BibleSearchQueryParser
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * On-device search tests against the real corpus (Phase 5 §21).
 *
 * Search uses FTS5 when the device's SQLite build provides it, and the
 * normalization-aware scan fallback otherwise (SEARCH-04; observed on an API 31
 * MIUI build without FTS5). Terms were verified against the real databases:
 *  - "subhagi" / "sõsnnikaiechi" in James
 *  - "sorvespor" across 55 books, "dev" across 66 books
 *  - "mhonn" in both Job chapter records with number 26 (positions 26, 27)
 *  - "gorbhest" in the Genesis 16:11-12 range verse
 *
 * The Konkani cases below deliberately exercise the deprecated edition-less
 * overloads: they are the legacy default-edition contract and must keep
 * working.
 */
@Suppress("DEPRECATION")
@RunWith(AndroidJUnit4::class)
class BibleSearchRepositoryInstrumentedTest {

    private lateinit var provider: AssetBibleDatabaseProvider
    private lateinit var repository: BibleSearchRepository

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        provider = AssetBibleDatabaseProvider(context)
        repository = BibleSearchRepositoryImpl(provider)
    }

    @After
    fun tearDown() {
        provider.close()
    }

    @Test
    fun basic_search_returns_results_for_a_known_word() = runBlocking {
        val results = repository.search("\"subhagi\"")
        assertTrue(results.isNotEmpty())
        assertTrue("expected a James hit", results.any { it.bookId == "jakob" })
        results.forEach { assertTrue(it.snippet.isNotBlank()) }
    }

    @Test
    fun punctuation_and_apostrophe_queries_match() = runBlocking {
        // Runs on both FTS5 and scan-fallback devices; pins token-edge
        // punctuation and curly/ASCII apostrophe equivalence.
        val punctuation = repository.search("\"subhagi,\"", bookIds = listOf("jakob"), limit = 10)
        assertTrue("trailing punctuation must not defeat search", punctuation.isNotEmpty())

        val apostrophe = repository.search("\"dil'lo\"", bookIds = listOf("jakob"), limit = 10)
        assertTrue("ASCII apostrophe must match the corpus curly form", apostrophe.isNotEmpty())
    }

    @Test
    fun no_results_returns_empty_list() = runBlocking {
        assertTrue(repository.search("\"zzzqqqxxx\"").isEmpty())
    }

    /** The English editions are searchable through their own subtrees. */
    @Test
    fun english_editions_search_their_own_texts() = runBlocking {
        for (editionId in listOf(BibleEditions.WEBC_ID, BibleEditions.DRA_ID)) {
            val outcome = repository.searchWithDiagnostics(
                "beginning",
                bookIds = listOf("Utpoti"),
                limit = 5,
                editionId = editionId
            )
            assertTrue("$editionId search must not fail", outcome.failures.isEmpty())
            assertTrue("$editionId must find Genesis 1:1 text", outcome.results.isNotEmpty())
            assertEquals("Utpoti", outcome.results.first().bookId)
            assertTrue(outcome.results.first().snippet.isNotBlank())
        }
    }

    /**
     * A corpus-wide English search stays bounded: the 73-book scan fallback
     * (the emulator has no FTS5) must finish well inside the first-search
     * budget and return at most the default limit of rows.
     */
    @Test
    fun english_edition_whole_corpus_search_stays_bounded() = runBlocking {
        val start = System.nanoTime()
        val results = repository.search(
            "beginning",
            limit = 50,
            editionId = BibleEditions.WEBC_ID
        )
        val ms = (System.nanoTime() - start) / 1_000_000
        assertTrue("WEBC corpus-wide search took ${ms}ms", ms < 30_000)
        assertTrue("results must respect the limit", results.size <= 50)
        assertTrue("corpus-wide search must return hits", results.isNotEmpty())
    }

    @Test
    fun a_quoted_phrase_matches_only_the_contiguous_words() = runBlocking {
        // S1-14: the parser turns a quoted run into one FTS5 phrase; both the
        // FTS5 path and the scan fallback must require adjacency.
        val phrase = repository.searchWithDiagnostics(
            "\"In the beginning\"",
            bookIds = listOf("Utpoti"),
            limit = 10,
            editionId = BibleEditions.WEBC_ID
        )
        assertTrue("phrase search must not fail", phrase.failures.isEmpty())
        assertTrue(
            "WEBC Genesis 1:1 contains the phrase",
            phrase.results.any { it.chapterNumber == 1 && it.verseStart == 1 }
        )
    }

    /**
     * S1-14 performance acceptance: a filtered, quoted-phrase search over a
     * whole book stays interactive on the scan fallback. Five runs; the 95th
     * percentile (the slowest of five) must stay under the 5 s guard. The
     * first run includes the book handle opening.
     */
    @Test
    fun filtered_phrase_search_p95_stays_interactive() = runBlocking {
        val samples = (1..5).map {
            val start = System.nanoTime()
            val outcome = repository.searchWithDiagnostics(
                "\"the Lord\"",
                bookIds = listOf("Stotranchem_Pustok"),
                limit = 50,
                editionId = BibleEditions.WEBC_ID
            )
            assertTrue("Psalms phrase search must not fail", outcome.failures.isEmpty())
            assertTrue("the WEBC Psalms must contain the phrase", outcome.results.isNotEmpty())
            assertTrue("the cap must hold", outcome.results.size <= 50)
            (System.nanoTime() - start) / 1_000_000
        }
        val p95 = samples.sorted()[4]
        println("filtered_phrase_search_p95=${p95}ms samples=$samples")
        assertTrue("filtered phrase search p95 ${p95}ms (samples $samples)", p95 < 5_000)
    }

    /**
     * S1-15: the parser's query-side expansion runs on whichever path the
     * device provides (FTS5 or the scan fallback). `Pustak` is not the
     * corpus spelling (`Pustok`) and `sorg` omits the corpus's circumflex.
     */
    @Test
    fun romi_spelling_and_diacritic_variants_match() = runBlocking {
        val parser = BibleSearchQueryParser()
        val pustak = repository.search(
            parser.parse("Pustak")!!,
            bookIds = listOf("hebrevank"),
            limit = 10
        )
        assertTrue("Pustak must find the corpus's Pustok", pustak.isNotEmpty())
        assertTrue(
            "the snippet must locate the corpus spelling",
            pustak.any { it.snippet.contains("Pustok") }
        )

        val sorg = repository.search(
            parser.parse("sorg")!!,
            bookIds = listOf("hebrevank"),
            limit = 10
        )
        assertTrue("sorg must find the corpus's sôrg", sorg.isNotEmpty())
    }

    @Test
    fun empty_query_returns_empty_list() = runBlocking {
        assertTrue(repository.search("").isEmpty())
        assertTrue(repository.search("   ").isEmpty())
    }

    @Test
    fun snippets_contain_no_html() = runBlocking {
        val results = repository.search("\"sorvespor\"", limit = 100)
        assertTrue(results.isNotEmpty())
        results.forEach { result ->
            assertFalse("snippet must not contain HTML: ${result.snippet}", result.snippet.contains("<"))
        }
    }

    @Test
    fun common_term_returns_results_from_many_books_at_the_default_limit() = runBlocking {
        // SEARCH-01: the default UI limit (50) must not be monopolized by the
        // alphabetically first book.
        val results = repository.search("\"sorvespor\"")
        assertEquals(50, results.size)
        val books = results.map { it.bookId }.toSet()
        assertTrue("expected hits from many books, got ${books.size}", books.size >= 10)
        assertTrue("results must not all come from one book", books.size > 1)
    }

    @Test
    fun book_filter_restricts_results_to_the_requested_book() = runBlocking {
        val results = repository.search("\"dev\"", bookIds = listOf("jakob"), limit = 100)
        assertTrue(results.isNotEmpty())
        assertTrue("all results must belong to jakob", results.all { it.bookId == "jakob" })
    }

    @Test
    fun job_duplicate_chapters_keep_distinct_records() = runBlocking {
        val results = repository.search("\"mhonn\"", bookIds = listOf("Jobachem_Pustok"), limit = 200)

        val duplicate26 = results.filter { it.chapterNumber == 26 }
        assertTrue(
            "expected hits in both Job duplicate-26 chapters, got ${duplicate26.map { it.chapterPosition }}",
            duplicate26.map { it.chapterPosition }.toSet().containsAll(setOf(26, 27))
        )
        // both records carry number 26 but are distinct chapters
        assertEquals(
            "the two 26 records must not collapse",
            2,
            duplicate26.map { it.chapterId }.toSet().size
        )
    }

    @Test
    fun verse_range_preserves_start_and_end() = runBlocking {
        // "gorbhest" yields 15 Utpoti hits including exactly one ranged record:
        // Genesis 16:11-12. This is independent of ranking/order.
        val results = repository.search("\"gorbhest\"", bookIds = listOf("Utpoti"), limit = 100)
        assertTrue(results.isNotEmpty())
        val ranged = results.filter { it.verseStart != it.verseEnd }
        assertEquals("expected exactly one ranged hit", 1, ranged.size)
        assertEquals(16, ranged.single().chapterNumber)
        assertEquals(11, ranged.single().verseStart)
        assertEquals(12, ranged.single().verseEnd)
    }

    @Test
    fun plain_hits_coalesce_null_verse_end_to_verse_start() = runBlocking {
        val results = repository.search("\"subhagi\"", bookIds = listOf("jakob"), limit = 50)
        assertTrue(results.isNotEmpty())
        // DB-02: a NULL verse_end must never surface as 0 or a broken range.
        assertTrue(
            "every hit must satisfy 1 <= verseStart <= verseEnd, got " +
                results.map { "${it.chapterNumber}:${it.verseStart}-${it.verseEnd}" },
            results.all { it.verseStart >= 1 && it.verseEnd >= it.verseStart }
        )
        assertTrue("plain hits must coalesce to verseEnd == verseStart", results.any { it.verseEnd == it.verseStart })

        // Prove the NULL branch was actually exercised (not vacuous): at least
        // one returned hit has a stored verse_end that is NULL in the corpus.
        val context = ApplicationProvider.getApplicationContext<Context>()
        val file = File(context.filesDir, "bible/jakob.sqlite")
        val ids = results.map { it.verseId }.joinToString(",")
        val raw = SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READONLY)
        val nullEnded = raw.use { database ->
            database.rawQuery(
                "SELECT count(*) FROM verses WHERE id IN ($ids) AND verse_end IS NULL",
                null
            ).use { cursor ->
                cursor.moveToFirst()
                cursor.getInt(0)
            }
        }
        assertTrue("expected at least one hit with a stored NULL verse_end", nullEnded > 0)
    }

    @Test
    fun accented_and_unaccented_terms_both_match() = runBlocking {
        val accented = repository.search("\"sõsnnikaiechi\"", bookIds = listOf("jakob"), limit = 10)
        val unaccented = repository.search("\"sosnnikaiechi\"", bookIds = listOf("jakob"), limit = 10)
        assertTrue("accented query must match", accented.isNotEmpty())
        assertTrue("unaccented query must match (remove_diacritics)", unaccented.isNotEmpty())
    }

    @Test
    fun malformed_fts_expression_is_controlled_or_empty() = runBlocking {
        try {
            val results = repository.search("\"", bookIds = listOf("jakob"), limit = 10)
            // Tolerated by some SQLite builds: it must not crash and must not
            // fabricate hits from a malformed expression.
            assertTrue("malformed expression must not return hits", results.isEmpty())
        } catch (e: BibleDataException) {
            assertTrue(
                "must be a controlled data exception, got $e",
                e is BibleDatabaseAccessException || e is CorruptBibleDatabaseException
            )
        }
    }

    @Test
    fun results_are_ordered_deterministically() = runBlocking {
        // SEARCH-01: the same query must produce the same ordered ids on every
        // run (rank interleaving is deterministic; canonical ties).
        val first = repository.search("\"dev\"", bookIds = listOf("jakob"), limit = 200)
        val second = repository.search("\"dev\"", bookIds = listOf("jakob"), limit = 200)
        assertTrue(first.isNotEmpty())
        assertEquals(
            "repeated searches must return the same order",
            first.map { it.verseId },
            second.map { it.verseId }
        )
    }
}
