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
 *  - `John.1.5 -> Job.24.13` and `Gen.1.2 -> Job.26.7` pin the duplicate
 *    chapter numbers to their FIRST positions (24 and 26, never 29/27);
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
    fun job_duplicate_chapters_resolve_to_the_first_position() = runBlocking {
        // Target side: John 1:5 -> Job 24:13 must land on position 24, and
        // Genesis 1:2 -> Job 26:7 on position 26 (never the duplicates at
        // positions 29 and 27).
        val fromJohn = repository.refsFrom(VerseAnchor("juanv", 1, 5))
        val job24 = fromJohn.first { it.osisTarget == "Job.24.13" }
        val job24Segment = job24.segments.single()
        assertEquals("Jobachem_Pustok", job24Segment.bookId)
        assertEquals(24, job24Segment.chapterPosition)
        assertEquals(13, job24Segment.verseStart)

        val fromGenesis2 = repository.refsFrom(VerseAnchor("Utpoti", 1, 2))
        val job26 = fromGenesis2.first { it.osisTarget == "Job.26.7" }
        val job26Segment = job26.segments.single()
        assertEquals(26, job26Segment.chapterPosition)
        assertEquals(7, job26Segment.verseStart)

        // From side: Job 24:1 (position 24) carries refs and ranks by votes.
        val fromJob24 = repository.refsFrom(VerseAnchor("Jobachem_Pustok", 24, 1))
        assertTrue("Job 24:1 must carry references", fromJob24.isNotEmpty())
        assertEquals("Acts.1.7", fromJob24.first().osisTarget)
        assertTrue(fromJob24.zipWithNext { a, b -> a.votes >= b.votes }.all { it })
    }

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
