package com.biblia.povitrpustok.data.xrefs

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.biblia.povitrpustok.core.database.AssetBibleDatabaseProvider
import com.biblia.povitrpustok.core.database.AssetXrefDatabaseProvider
import com.biblia.povitrpustok.domain.model.BibleEditions
import com.biblia.povitrpustok.domain.model.CrossReferenceSource
import com.biblia.povitrpustok.domain.model.VerseAnchor
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * On-device cross-reference resolution against the real corpus and the real
 * generated asset (S1-08 acceptance fixtures).
 *
 * Reference facts were verified against the actual asset and corpus:
 *  - `John.1.5 -> Job.24.13` and `Gen.1.2 -> Job.26.7` pin verse-anchored
 *    resolution in the non-split part of the duplicate Job chapters;
 *  - `Job.6.17 -> Job.24.19` (position 29) and `1Sam.28.20 -> Job.26.2`
 *    (position 27) pin coverage-aware resolution across the corpus's
 *    chapter splits (24:1-17+25 vs 24:18-24; 26:5-14 vs 26:1-4);
 *  - `Job.24.1 -> Acts.1.7` (votes 11) pins the from-side hub;
 *  - `Matt.5.7 -> Eph.4.32-Eph.5.1` pins a within-book cross-chapter range;
 *  - `Isa.44.28 -> 2Chr.36.22-Ezra.1.3` pins a cross-book range;
 *  - the curated `Tob.12.15` rows pin deuterocanon resolution.
 */
@RunWith(AndroidJUnit4::class)
class CrossReferenceInstrumentedTest {

    private lateinit var bibleProvider: AssetBibleDatabaseProvider
    private lateinit var xrefProvider: AssetXrefDatabaseProvider
    private lateinit var repository: CrossReferenceRepositoryImpl

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        bibleProvider = AssetBibleDatabaseProvider(context)
        xrefProvider = AssetXrefDatabaseProvider(context)
        repository = CrossReferenceRepositoryImpl(xrefProvider, bibleProvider)
    }

    @After
    fun tearDown() {
        bibleProvider.close()
        xrefProvider.close()
    }

    @Test
    fun job_duplicate_chapters_resolve_by_coverage() = runBlocking {
        // The corpus splits Job 24 across duplicate-numbered records
        // (position 24 holds verses 1-17+25, position 29 holds 18-24) and
        // Job 26 the same way (position 26 holds 5-14, position 27 holds
        // 1-4). Verse-anchored targets pick the record that covers them.
        val fromJohn = repository.refsFrom(VerseAnchor("juanv", 1, 5))
        // John 1:5 -> Job 24:13-17 is a range inside the non-split part of
        // number 24: both end verses are covered by position 24.
        val job24 = requireRef(fromJohn, "Job.24.13-Job.24.17")
        val job24Segment = job24.segments.single()
        assertEquals("Jobachem_Pustok", job24Segment.bookId)
        assertEquals(24, job24Segment.chapterPosition)
        assertEquals(13, job24Segment.verseStart)
        assertEquals(17, job24Segment.verseEnd)

        // Job 24:19 lives in the split record at position 29.
        val fromJob6 = repository.refsFrom(VerseAnchor("Jobachem_Pustok", 6, 17))
        val job24b = requireRef(fromJob6, "Job.24.19")
        assertEquals(29, job24b.segments.single().chapterPosition)

        val fromGenesis2 = repository.refsFrom(VerseAnchor("Utpoti", 1, 2))
        val job26 = requireRef(fromGenesis2, "Job.26.7")
        val job26Segment = job26.segments.single()
        assertEquals(26, job26Segment.chapterPosition)
        assertEquals(7, job26Segment.verseStart)

        // Job 26:2 lives in the split record at position 27.
        val from1Sam = repository.refsFrom(VerseAnchor("Samuelachem_Poilem_Pustok", 28, 20))
        val job26b = requireRef(from1Sam, "Job.26.2")
        assertEquals(27, job26b.segments.single().chapterPosition)

        // From side: Job 24:1 (position 24) carries refs and ranks by votes.
        val fromJob24 = repository.refsFrom(VerseAnchor("Jobachem_Pustok", 24, 1))
        assertTrue("Job 24:1 must carry references", fromJob24.isNotEmpty())
        assertEquals("Acts.1.7", fromJob24.first().osisTarget)
        assertTrue(fromJob24.zipWithNext { a, b -> a.votes >= b.votes }.all { it })
    }

    /** Lookup with a diagnostic message: which OSIS target is missing and from how many refs. */
    private fun requireRef(refs: List<com.biblia.povitrpustok.domain.model.CrossReference>, osis: String) =
        refs.firstOrNull { it.osisTarget == osis }
            ?: error(
                "$osis missing among ${refs.size} refs " +
                    "(first: ${refs.take(3).map { it.osisTarget }})"
            )

    @Test
    fun genesis_1_1_hub_is_ranked_with_exact_range_targets() = runBlocking {
        val refs = repository.refsFrom(VerseAnchor("Utpoti", 1, 1))
        assertTrue("Genesis 1:1 is a dense hub", refs.size > 10)
        assertTrue(refs.zipWithNext { a, b -> a.votes >= b.votes }.all { it })

        val col = refs.first { it.osisTarget == "Col.1.16-Col.1.17" }
        val colSegment = col.segments.single()
        assertEquals("koloskarank", colSegment.bookId)
        assertEquals(1, colSegment.chapterPosition)
        assertEquals(16, colSegment.verseStart)
        assertEquals(17, colSegment.verseEnd)
    }

    @Test
    fun within_book_cross_chapter_ranges_split_into_two_segments() = runBlocking {
        val refs = repository.refsFrom(VerseAnchor("matev", 5, 7))
        val eph = refs.first { it.osisTarget == "Eph.4.32-Eph.5.1" }
        assertEquals(2, eph.segments.size)
        assertEquals("efezkarank", eph.segments[0].bookId)
        assertEquals(4, eph.segments[0].chapterPosition)
        assertEquals(32, eph.segments[0].verseStart)
        assertEquals(5, eph.segments[1].chapterPosition)
        assertEquals(1, eph.segments[1].verseStart)
        assertEquals(1, eph.segments[1].verseEnd)
    }

    @Test
    fun cross_book_ranges_span_two_books() = runBlocking {
        val refs = repository.refsFrom(VerseAnchor("Izaias", 44, 28))
        val target = refs.first { it.osisTarget == "2Chr.36.22-Ezra.1.3" }
        assertEquals(2, target.segments.size)
        assertEquals("Itihasachem_Dusrem_Pustok", target.segments[0].bookId)
        assertEquals(36, target.segments[0].chapterPosition)
        assertEquals("Ezrachem_Pustok", target.segments[1].bookId)
        assertEquals(1, target.segments[1].chapterPosition)
        assertEquals(1, target.segments[1].verseStart)
        assertEquals(3, target.segments[1].verseEnd)
    }

    @Test
    fun curated_deuterocanon_rows_resolve() = runBlocking {
        val refs = repository.refsFrom(VerseAnchor("Tobit", 12, 15))
        val curated = refs.filter { it.source == CrossReferenceSource.CURATED }
        assertEquals(
            setOf("Rev.8.3", "Luke.1.19", "Heb.1.14"),
            curated.map { it.osisTarget }.toSet()
        )
        assertTrue(curated.all { it.votes == 100 })
        val revelation = curated.first { it.osisTarget == "Rev.8.3" }
        val segment = revelation.segments.single()
        assertEquals("juanvak_prokasovnni", segment.bookId)
        assertEquals(8, segment.chapterPosition)
        assertEquals(3, segment.verseStart)
        assertEquals(3, segment.verseEnd)
    }

    @Test
    fun every_edition_resolves_the_shared_canon() = runBlocking {
        for (editionId in BibleEditions.all) {
            val refs = repository.refsFrom(VerseAnchor("Utpoti", 1, 1), editionId)
            assertTrue("edition $editionId must resolve Genesis 1:1 refs", refs.isNotEmpty())
        }
    }
}
