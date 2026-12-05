package com.biblia.povitrpustok.data.xrefs

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.test.core.app.ApplicationProvider
import com.biblia.povitrpustok.core.database.BibleDatabase
import com.biblia.povitrpustok.core.database.BibleDatabaseProvider
import com.biblia.povitrpustok.core.database.XrefDatabase
import com.biblia.povitrpustok.core.result.BibleBookNotFoundException
import com.biblia.povitrpustok.domain.model.BibleEditions
import com.biblia.povitrpustok.domain.model.CrossReferenceSource
import com.biblia.povitrpustok.domain.model.VerseAnchor
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Resolution-rule fixtures for the cross-reference resolver (S1-08), built
 * on hand-made databases so no corpus is required (the pattern of
 * RenumberedCorpusAnchorTest).
 *
 * Pinned rules:
 *  - votes rank results descending;
 *  - single-verse targets resolve to the exact verse (never the chapter max);
 *  - within-book multi-chapter ranges split into one segment per chapter,
 *    with the start verse on the first chapter and a clamped `1..v2` on the
 *    last;
 *  - cross-book ranges yield a tail segment in the start book and a head
 *    segment in the end book;
 *  - duplicate source chapter numbers (the Job quirk) resolve to the FIRST
 *    chapter record carrying the number; the second record is never the
 *    OSIS target and shares the first record's from-address;
 *  - a verse not covered by any source record, a chapter number absent
 *    from the edition, or an unknown book ordinal skips the reference;
 *  - curated rows surface as [CrossReferenceSource.CURATED].
 */
@RunWith(RobolectricTestRunner::class)
class CrossReferenceResolverTest {

    private lateinit var root: File
    private lateinit var provider: FixtureBibleProvider
    private lateinit var repository: CrossReferenceRepositoryImpl

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        root = File(context.cacheDir, "xref-fixture-${System.nanoTime()}").apply { mkdirs() }
        val alpha = buildBook(
            File(root, "Alpha.sqlite"),
            bookId = "Alpha",
            chapters = listOf(
                FixtureChapter(
                    position = 1,
                    number = 1,
                    verses = listOf(1, 2, 3, 4, 5, 6, 7, 8, 9, 10).map { verse ->
                        if (verse == 7) Triple(7, 8, "combined") else Triple(verse, null, "v$verse")
                    }
                ),
                FixtureChapter(2, 2, (1..10).map { Triple(it, null, "v$it") }),
                FixtureChapter(3, 3, (1..10).map { Triple(it, null, "v$it") })
            )
        )
        val betica = buildBook(
            File(root, "Betica.sqlite"),
            bookId = "Betica",
            chapters = listOf(
                FixtureChapter(1, 1, (1..5).map { Triple(it, null, "v$it") }),
                FixtureChapter(2, 2, (1..5).map { Triple(it, null, "v$it") })
            )
        )
        // Mirrors the corpus's Job quirk for real: number 2 repeats at
        // positions 2 and 3 as a SPLIT (pos 2 covers verses 2-3, pos 3
        // covers verse 1), like Job 24 (1-17+25 vs 18-24) and Job 26
        // (5-14 vs 1-4) in the actual corpus.
        val joba = buildBook(
            File(root, "Joba.sqlite"),
            bookId = "Joba",
            chapters = listOf(
                FixtureChapter(1, 1, (1..4).map { Triple(it, null, "v$it") }),
                FixtureChapter(2, 2, listOf(Triple(2, null, "v2"), Triple(3, null, "v3"))),
                FixtureChapter(3, 2, listOf(Triple(1, null, "v1"))),
                FixtureChapter(4, 3, (1..6).map { Triple(it, null, "v$it") }),
                FixtureChapter(5, 4, (1..4).map { Triple(it, null, "v$it") })
            )
        )
        val xrefFile = buildXrefAsset(File(root, "xrefs.sqlite"))
        provider = FixtureBibleProvider(
            mapOf(
                "Alpha" to alpha,
                "Betica" to betica,
                "Joba" to joba
            )
        )
        val xrefDatabase = XrefDatabase(
            SQLiteDatabase.openDatabase(xrefFile.path, null, SQLiteDatabase.OPEN_READONLY)
        )
        repository = CrossReferenceRepositoryImpl(
            FixtureXrefProvider(xrefDatabase),
            provider
        )
    }

    @After
    fun tearDown() {
        provider.close()
        root.deleteRecursively()
    }

    @Test
    fun results_rank_by_votes_descending() = runBlocking {
        val refs = repository.refsFrom(VerseAnchor("Alpha", 1, 1))
        assertEquals(listOf(50, 30, 10), refs.map { it.votes })
        // The skipped rows (votes 5/4/3: uncovered verse, missing chapter,
        // unknown book) never appear.
        assertEquals(3, refs.size)
    }

    @Test
    fun single_verse_targets_resolve_to_the_exact_verse() = runBlocking {
        val refs = repository.refsFrom(VerseAnchor("Alpha", 1, 1))
        val top = refs.first { it.votes == 50 }
        assertEquals("Col.1.3", top.osisTarget)
        assertEquals(listOf(VerseAnchor("Betica", 1, 3, 3)), top.segments)
    }

    @Test
    fun within_book_ranges_split_per_chapter() = runBlocking {
        val refs = repository.refsFrom(VerseAnchor("Alpha", 1, 1))
        val range = refs.first { it.votes == 30 }
        assertEquals("Col.1.5-Col.2.2", range.osisTarget)
        assertEquals(
            listOf(
                VerseAnchor("Betica", 1, 5, 5),
                VerseAnchor("Betica", 2, 1, 2)
            ),
            range.segments
        )
    }

    @Test
    fun cross_book_ranges_span_two_books() = runBlocking {
        val refs = repository.refsFrom(VerseAnchor("Alpha", 1, 1))
        val cross = refs.first { it.votes == 10 }
        assertEquals("Gen.2.9-Col.1.1", cross.osisTarget)
        assertEquals(
            listOf(
                // Tail of the start book: 9..10 clamped by the chapter max.
                VerseAnchor("Alpha", 2, 9, 10),
                // Head of the end book: 1..1.
                VerseAnchor("Betica", 1, 1, 1)
            ),
            cross.segments
        )
    }

    @Test
    fun a_combined_source_verse_covers_its_range() = runBlocking {
        // Alpha chapter 1 holds a combined 7-8 record; verse 8 is covered.
        val refs = repository.refsFrom(VerseAnchor("Alpha", 2, 7))
        val hit = refs.single()
        assertEquals("Gen.1.8", hit.osisTarget)
        assertEquals(listOf(VerseAnchor("Alpha", 1, 8, 8)), hit.segments)
    }

    @Test
    fun an_uncovered_target_verse_skips_the_reference() = runBlocking {
        // Verse 11 does not exist in Alpha chapter 1 (max 10).
        assertTrue(repository.refsFrom(VerseAnchor("Alpha", 2, 8)).isEmpty())
    }

    @Test
    fun duplicate_chapter_numbers_resolve_by_coverage() = runBlocking {
        // OSIS Jb.3 maps to the record with number 3 that covers verse 1:
        // position 4, never position 3 (which carries a duplicate number 2).
        val refs = repository.refsFrom(VerseAnchor("Joba", 2, 1))
        val target = refs.single()
        assertEquals("Jb.3.1", target.osisTarget)
        assertEquals(listOf(VerseAnchor("Joba", 4, 1, 1)), target.segments)

        // A range into the duplicated number resolves its END verse by
        // coverage: Jb.2.2 lives at position 2, and the segment is bounded
        // by the record's own covered span (2..2), not by verse 1.
        val fromCh3 = repository.refsFrom(VerseAnchor("Joba", 4, 1))
        val range = fromCh3.single()
        assertEquals("Jb.1.1-Jb.2.2", range.osisTarget)
        assertEquals(
            listOf(
                VerseAnchor("Joba", 1, 1, 4),
                VerseAnchor("Joba", 2, 2, 2)
            ),
            range.segments
        )
    }

    @Test
    fun a_range_inside_one_duplicated_number_fans_out_over_the_split() = runBlocking {
        // Jb.2.1-Jb.2.3: verse 1 lives in the duplicate at position 3,
        // verses 2-3 at position 2. Two segments, each bounded by the
        // record's own covered span.
        val refs = repository.refsFrom(VerseAnchor("Alpha", 2, 1))
        val split = refs.first { it.osisTarget == "Jb.2.1-Jb.2.3" }
        assertEquals(
            listOf(
                VerseAnchor("Joba", 3, 1, 1),
                VerseAnchor("Joba", 2, 2, 3)
            ),
            split.segments
        )
    }

    @Test
    fun the_second_duplicate_record_shares_the_first_records_address() = runBlocking {
        // Position 3 carries a duplicate number 2: its from-address is the
        // same OSIS chapter as position 2, so both reader locations surface
        // the same reference list. The dataset never addresses the
        // duplicate record itself.
        val fromFirst = repository.refsFrom(VerseAnchor("Joba", 2, 1))
        val fromDuplicate = repository.refsFrom(VerseAnchor("Joba", 3, 1))
        assertTrue(fromFirst.isNotEmpty())
        assertEquals(fromFirst, fromDuplicate)
    }

    @Test
    fun curated_rows_surface_as_curated() = runBlocking {
        val refs = repository.refsFrom(VerseAnchor("Joba", 1, 1))
        val curated = refs.single()
        assertEquals(CrossReferenceSource.CURATED, curated.source)
        assertEquals(100, curated.votes)
        assertEquals("Col.2.1", curated.osisTarget)
        assertEquals(listOf(VerseAnchor("Betica", 2, 1, 1)), curated.segments)
    }

    @Test
    fun range_query_deduplicates_by_target_and_ranks() = runBlocking {
        // S1-10: refs from verses 2..5 of Alpha chapter 1. Only verses 3 and
        // 5 carry rows here, both to Col.1.3 with votes 40 and 5 -> the
        // dedup keeps one row at 40; the verse-6 row is outside the span.
        val refs = repository.refsFromRange("Alpha", 1, 2, 5)
        assertEquals(listOf("Col.1.3"), refs.map { it.osisTarget })
        assertEquals(listOf(40), refs.map { it.votes })
    }

    @Test
    fun range_query_clamps_to_the_chapter() = runBlocking {
        // 99..500 is beyond every fixture verse; only the clamp to the
        // chapter's last covered verse (10) can see the verse-10 row — an
        // unclamped BETWEEN would return nothing.
        val refs = repository.refsFromRange("Alpha", 1, 99, 500)
        assertEquals(listOf("Col.1.4"), refs.map { it.osisTarget })
        assertEquals(listOf(3), refs.map { it.votes })
    }

    @Test
    fun unknown_edition_returns_no_results() = runBlocking {
        assertTrue(repository.refsFrom(VerseAnchor("Alpha", 1, 1), "not-an-edition").isEmpty())
    }

    @Test
    fun an_address_without_references_returns_empty() = runBlocking {
        assertTrue(repository.refsFrom(VerseAnchor("Alpha", 3, 10)).isEmpty())
    }

    @Test
    fun a_book_outside_the_map_returns_empty() = runBlocking {
        assertTrue(repository.refsFrom(VerseAnchor("Unknown", 1, 1)).isEmpty())
    }

    // -- fixtures ------------------------------------------------------------

    private data class FixtureChapter(
        val position: Int,
        val number: Int,
        val verses: List<Triple<Int, Int?, String>>
    )

    /** books/chapters/verses only: the resolver never touches other tables. */
    private fun buildBook(file: File, bookId: String, chapters: List<FixtureChapter>): BibleDatabase {
        SQLiteDatabase.openOrCreateDatabase(file.path, null).use { db ->
            db.execSQL(
                "CREATE TABLE books (id TEXT PRIMARY KEY, name TEXT NOT NULL, " +
                    "english_name TEXT, testament TEXT, position INTEGER, filename TEXT)"
            )
            db.execSQL(
                "CREATE TABLE chapters (id INTEGER PRIMARY KEY AUTOINCREMENT, " +
                    "book_id TEXT NOT NULL, number INTEGER NOT NULL, position INTEGER NOT NULL, " +
                    "UNIQUE(book_id, position))"
            )
            db.execSQL(
                "CREATE TABLE verses (id INTEGER PRIMARY KEY AUTOINCREMENT, " +
                    "chapter_id INTEGER NOT NULL, book_id TEXT NOT NULL, " +
                    "chapter_number INTEGER NOT NULL, verse_start INTEGER NOT NULL, " +
                    "verse_end INTEGER, position INTEGER NOT NULL, text TEXT NOT NULL, " +
                    "text_plain TEXT)"
            )
            db.execSQL(
                "INSERT INTO books (id, name, position, filename) VALUES (?, ?, ?, ?)",
                arrayOf(bookId, bookId, chapters.size, file.name)
            )
            for (chapter in chapters) {
                db.execSQL(
                    "INSERT INTO chapters (book_id, number, position) VALUES (?, ?, ?)",
                    arrayOf(bookId, chapter.number, chapter.position)
                )
                db.rawQuery("SELECT last_insert_rowid()", null).use { cursor ->
                    cursor.moveToFirst()
                    val chapterId = cursor.getLong(0)
                    chapter.verses.forEachIndexed { index, (start, end, text) ->
                        db.execSQL(
                            "INSERT INTO verses (chapter_id, book_id, chapter_number, " +
                                "verse_start, verse_end, position, text, text_plain) " +
                                "VALUES (?, ?, ?, ?, ?, ?, ?, ?)",
                            arrayOf(
                                chapterId, bookId, chapter.number,
                                start, end, index + 1, text, text
                            )
                        )
                    }
                }
            }
        }
        return BibleDatabase(
            SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READONLY)
        )
    }

    /**
     * The xref asset under test: the same schema the importer generates
     * (tools/xrefs/xref_common.py), with hand-picked reference rows.
     */
    private fun buildXrefAsset(file: File): File {
        SQLiteDatabase.openOrCreateDatabase(file.path, null).use { db ->
            db.execSQL(
                "CREATE TABLE xref_books (osis TEXT PRIMARY KEY, book_id TEXT NOT NULL UNIQUE, " +
                    "ordinal INTEGER NOT NULL UNIQUE, testament TEXT NOT NULL)"
            )
            db.execSQL(
                "CREATE TABLE xref_refs (from_ordinal INTEGER NOT NULL, " +
                    "from_chapter INTEGER NOT NULL, from_verse INTEGER NOT NULL, " +
                    "votes INTEGER NOT NULL, to_ordinal INTEGER NOT NULL, " +
                    "to_ch1 INTEGER NOT NULL, to_v1 INTEGER NOT NULL, " +
                    "to_ordinal2 INTEGER NOT NULL, to_ch2 INTEGER NOT NULL, " +
                    "to_v2 INTEGER NOT NULL, source TEXT NOT NULL)"
            )
            db.execSQL("CREATE INDEX idx_xref_refs_from ON xref_refs(from_ordinal, from_chapter, from_verse, votes DESC)")
            db.execSQL(
                "CREATE TABLE xref_meta (key TEXT PRIMARY KEY, value TEXT NOT NULL)"
            )
            db.execSQL(
                "INSERT INTO xref_books (osis, book_id, ordinal, testament) VALUES " +
                    "('Gen', 'Alpha', 1, 'old'), ('Col', 'Betica', 2, 'old'), ('Jb', 'Joba', 3, 'old')"
            )
            // from_ordinal, from_chapter, from_verse, votes, to_ordinal, ch1, v1, ordinal2, ch2, v2, source
            val rows = listOf(
                arrayOf(1, 1, 1, 50, 2, 1, 3, 2, 1, 3, "openbible"),   // single verse
                arrayOf(1, 1, 1, 30, 2, 1, 5, 2, 2, 2, "openbible"),   // within-book range
                arrayOf(1, 1, 1, 10, 1, 2, 9, 2, 1, 1, "openbible"),   // cross-book range
                arrayOf(1, 1, 1, 5, 2, 1, 99, 2, 1, 99, "openbible"),  // uncovered verse -> skip
                arrayOf(1, 1, 1, 4, 2, 9, 1, 2, 9, 1, "openbible"),    // missing chapter -> skip
                arrayOf(1, 1, 1, 3, 99, 1, 1, 99, 1, 1, "openbible"),  // unknown book -> skip
                arrayOf(1, 2, 7, 7, 1, 1, 8, 1, 1, 8, "openbible"),    // combined verse target
                arrayOf(1, 2, 8, 6, 1, 1, 11, 1, 1, 11, "openbible"),  // beyond max -> skip
                arrayOf(3, 2, 1, 9, 3, 3, 1, 3, 3, 1, "openbible"),    // duplicate-number target
                arrayOf(3, 3, 1, 8, 3, 1, 1, 3, 2, 2, "openbible"),    // range across duplicates
                arrayOf(1, 2, 1, 12, 3, 2, 1, 3, 2, 3, "openbible"),   // range inside one duplicated number
                arrayOf(1, 1, 3, 40, 2, 1, 3, 2, 1, 3, "openbible"),   // S1-10: section-range rows
                arrayOf(1, 1, 5, 5, 2, 1, 3, 2, 1, 3, "openbible"),    // same target, lower votes -> dedup
                arrayOf(1, 1, 6, 2, 1, 3, 1, 1, 3, 1, "openbible"),    // outside the queried span
                arrayOf(1, 1, 10, 3, 2, 1, 4, 2, 1, 4, "openbible"),   // chapter-max verse: clamp probe
                arrayOf(3, 1, 1, 100, 2, 2, 1, 2, 2, 1, "curated")     // curated row
            )
            for (row in rows) {
                db.execSQL(
                    "INSERT INTO xref_refs (from_ordinal, from_chapter, from_verse, votes, " +
                        "to_ordinal, to_ch1, to_v1, to_ordinal2, to_ch2, to_v2, source) " +
                        "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                    row
                )
            }
        }
        return file
    }

    private class FixtureBibleProvider(
        private val books: Map<String, BibleDatabase>
    ) : BibleDatabaseProvider {
        override suspend fun openBook(bookId: String): BibleDatabase =
            openBook(bookId, BibleEditions.KONKANI_ID)

        override suspend fun openBook(bookId: String, editionId: String): BibleDatabase =
            books[bookId] ?: throw BibleBookNotFoundException(bookId)

        override fun close() {
            books.values.forEach { it.close() }
        }
    }

    private class FixtureXrefProvider(
        private val database: XrefDatabase
    ) : com.biblia.povitrpustok.core.database.XrefDatabaseProvider {
        override suspend fun open(): XrefDatabase = database

        override fun close() {
            database.close()
        }
    }
}
