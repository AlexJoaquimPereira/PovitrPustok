package com.biblia.povitrpustok.data.xrefs

import com.biblia.povitrpustok.core.database.BibleDatabase
import com.biblia.povitrpustok.core.database.BibleDatabaseProvider
import com.biblia.povitrpustok.core.database.XrefDatabase
import com.biblia.povitrpustok.core.database.XrefDatabaseProvider
import com.biblia.povitrpustok.core.result.BibleDatabaseNotFoundException
import com.biblia.povitrpustok.domain.model.BibleEditions
import com.biblia.povitrpustok.domain.model.Chapter
import com.biblia.povitrpustok.domain.model.CrossReference
import com.biblia.povitrpustok.domain.model.CrossReferenceSource
import com.biblia.povitrpustok.domain.model.VerseAnchor
import com.biblia.povitrpustok.domain.repository.CrossReferenceRepository
import javax.inject.Inject
import javax.inject.Singleton
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Resolves the bundled cross-reference dataset against the corpus (S1-08).
 *
 * The dataset is stored in the OSIS/KJV versification. Resolution rules
 * (each pinned by fixtures in CrossReferenceResolverTest and verified
 * against the real corpus on device):
 *
 *  - **Chapters by `position`, first match on `number`.** Source chapter
 *    numbers repeat only in Job (number 24 at positions 24 and 29, number
 *    26 at positions 26 and 27); OSIS chapter *N* maps to the first
 *    chapter record whose `number == N`, which is also correct for the
 *    72 books where `number == position` everywhere. The remaining
 *    duplicate records are never targeted by OSIS addresses.
 *  - **Verses by coverage**: `verse_start <= v <= COALESCE(verse_end,
 *    verse_start)`. A range target's start verse must be covered or the
 *    whole reference is skipped; a range target's end verse is clamped to
 *    the chapter's largest covered verse.
 *  - **Ranges split at chapter boundaries.** Within one book, every OSIS
 *    chapter number from ch1..ch2 must resolve; the resulting segments are
 *    first chapter `v1..end`, middle chapters `1..end`, last chapter
 *    `1..v2`. Cross-book ranges (18 upstream rows) yield a tail segment in
 *    the start book and a head segment in the end book.
 *  - **Every reference resolves or is explicitly skipped**: an unknown
 *    OSIS book, a missing chapter number (versification differences such
 *    as the WEBC Greek Esther/Daniel chapters), or an uncovered start
 *    verse drops the reference from the results rather than resolving to
 *    a wrong address.
 *  - **Ranking is upstream votes descending** (curated rows carry a fixed
 *    relevance weight above the OpenBible median).
 */
@Singleton
class CrossReferenceRepositoryImpl @Inject constructor(
    private val xrefProvider: XrefDatabaseProvider,
    private val bibleProvider: BibleDatabaseProvider
) : CrossReferenceRepository {

    private val mutex = Mutex()
    private var index: XrefIndex? = null

    /**
     * Per-edition, per-book chapter lookup tables. Bounded by nature: at
     * most 73 books x 3 editions, each with at most 150 chapters.
     */
    private class ChapterIndex(
        val positionToNumber: Map<Int, Int>,
        val numberToPosition: Map<Int, Int>,
        val chapterIds: Map<Int, Long>,
        val maxCoveredVerse: MutableMap<Int, Int> = ConcurrentHashMap()
    )

    private class XrefIndex(
        val database: XrefDatabase,
        val bookByOrdinal: Map<Int, XrefDatabase.BookRow>,
        val osisByBookId: Map<String, String>,
        val ordinalByOsis: Map<String, Int>,
        val chapters: MutableMap<String, ChapterIndex> = ConcurrentHashMap()
    )

    override suspend fun refsFrom(
        anchor: VerseAnchor,
        editionId: String
    ): List<CrossReference> {
        val edition = BibleEditions.byId(editionId) ?: return emptyList()
        val ix = index() ?: return emptyList()
        val fromOsis = ix.osisByBookId[anchor.bookId] ?: return emptyList()
        val fromOrdinal = ix.ordinalByOsis[fromOsis] ?: return emptyList()
        val fromIndex = chapterIndex(ix, anchor.bookId, edition.id)
            ?: return emptyList()
        val fromChapterNumber = fromIndex.positionToNumber[anchor.chapterPosition]
            ?: return emptyList()

        val rows = ix.database.refsFrom(fromOrdinal, fromChapterNumber, anchor.verseStart)
        if (rows.isEmpty()) return emptyList()

        val results = ArrayList<CrossReference>(rows.size)
        for (row in rows) {
            val segments = resolveTarget(ix, row, edition.id)
                ?: continue // explicitly skipped; see the class rules
            val targetOsis = ix.bookByOrdinal.getValue(row.toOrdinal).osis
            val targetOsis2 = ix.bookByOrdinal.getValue(row.toOrdinal2).osis
            val osisTarget = buildString {
                append(targetOsis).append('.').append(row.toCh1).append('.').append(row.toV1)
                val multiVerse = row.toCh1 != row.toCh2 || row.toV1 != row.toV2
                if (multiVerse) {
                    // Upstream notation always repeats the end book, even
                    // for within-book ranges (Col.1.16-Col.1.17).
                    append('-').append(targetOsis2).append('.')
                    append(row.toCh2).append('.').append(row.toV2)
                }
            }
            results.add(
                CrossReference(
                    votes = row.votes,
                    source = if (row.source == SOURCE_CURATED) {
                        CrossReferenceSource.CURATED
                    } else {
                        CrossReferenceSource.OPENBIBLE
                    },
                    osisTarget = osisTarget,
                    segments = segments
                )
            )
        }
        return results
    }

    /**
     * Resolves one stored reference into ordered [VerseAnchor] segments, or
     * null when the reference is explicitly skipped in this edition.
     */
    private suspend fun resolveTarget(
        ix: XrefIndex,
        row: XrefDatabase.RefRow,
        editionId: String
    ): List<VerseAnchor>? {
        val startBook = ix.bookByOrdinal[row.toOrdinal] ?: return null
        val endBook = ix.bookByOrdinal[row.toOrdinal2] ?: return null
        val crossBook = row.toOrdinal2 != row.toOrdinal

        val startIndex = chapterIndex(ix, startBook.bookId, editionId) ?: return null
        val startPosition = startIndex.numberToPosition[row.toCh1] ?: return null
        if (!verseCovered(ix, startBook.bookId, editionId, startIndex, startPosition, row.toV1)) {
            return null
        }

        val segments = ArrayList<VerseAnchor>(2)

        if (crossBook) {
            // Tail of the start book, then head of the end book. The range
            // semantically spans both; intermediate books are not implied.
            val startMax = maxCoveredVerse(ix, startBook.bookId, editionId, startIndex, startPosition)
            segments.add(
                VerseAnchor(
                    bookId = startBook.bookId,
                    chapterPosition = startPosition,
                    verseStart = row.toV1,
                    verseEnd = startMax
                )
            )
            val endIndex = chapterIndex(ix, endBook.bookId, editionId) ?: return null
            val endPosition = endIndex.numberToPosition[row.toCh2] ?: return null
            val endMax = maxCoveredVerse(ix, endBook.bookId, editionId, endIndex, endPosition)
            val endVerse = row.toV2.coerceAtMost(endMax)
            if (endVerse < 1) return null
            segments.add(
                VerseAnchor(
                    bookId = endBook.bookId,
                    chapterPosition = endPosition,
                    verseStart = 1,
                    verseEnd = endVerse
                )
            )
            return segments
        }

        // Within-book range: one segment per resolved OSIS chapter number.
        if (row.toCh2 < row.toCh1) return null
        val singleVerseTarget = row.toCh1 == row.toCh2 && row.toV1 == row.toV2
        for (chapterNumber in row.toCh1..row.toCh2) {
            val position = startIndex.numberToPosition[chapterNumber] ?: return null
            val max = maxCoveredVerse(ix, startBook.bookId, editionId, startIndex, position)
            val verseStart: Int
            val verseEnd: Int
            if (chapterNumber == row.toCh1) {
                verseStart = row.toV1
                verseEnd = if (singleVerseTarget) row.toV1 else max
            } else if (chapterNumber == row.toCh2 && row.toCh2 != row.toCh1) {
                verseStart = 1
                verseEnd = row.toV2.coerceAtMost(max)
            } else {
                verseStart = 1
                verseEnd = max
            }
            if (verseEnd < verseStart) return null
            segments.add(
                VerseAnchor(
                    bookId = startBook.bookId,
                    chapterPosition = position,
                    verseStart = verseStart,
                    verseEnd = verseEnd
                )
            )
        }
        return segments
    }

    /** Loads the xref asset once; a missing asset means the feature is absent. */
    private suspend fun index(): XrefIndex? {
        index?.let { return it }
        mutex.withLock {
            index?.let { return it }
            val database = try {
                xrefProvider.open()
            } catch (e: BibleDatabaseNotFoundException) {
                return null
            }
            val books = database.books()
            if (books.isEmpty()) return null
            val loaded = XrefIndex(
                database = database,
                bookByOrdinal = books.associateBy { it.ordinal },
                osisByBookId = books.associate { it.bookId to it.osis },
                ordinalByOsis = books.associate { it.osis to it.ordinal }
            )
            index = loaded
            return loaded
        }
    }

    /** Chapter lookup tables for one (edition, book), built on first use. */
    private suspend fun chapterIndex(
        ix: XrefIndex,
        bookId: String,
        editionId: String
    ): ChapterIndex? {
        val cacheKey = "$editionId/$bookId"
        ix.chapters[cacheKey]?.let { return it }
        val database = bibleProvider.openBook(bookId, editionId)
        val chapters = database.getChapters(bookId)
        if (chapters.isEmpty()) return null
        val built = ChapterIndex(
            positionToNumber = chapters.associate { it.position to it.number },
            // FIRST position per chapter number: source numbers repeat only
            // in Job, and OSIS chapter N targets the record carrying N first
            // (Job 24 -> position 24, not the duplicate at 29).
            numberToPosition = buildMap {
                for (chapter in chapters) putIfAbsent(chapter.number, chapter.position)
            },
            chapterIds = chapters.associate { it.position to it.id }
        )
        ix.chapters[cacheKey] = built
        return built
    }

    private suspend fun verseCovered(
        ix: XrefIndex,
        bookId: String,
        editionId: String,
        chapterIndex: ChapterIndex,
        position: Int,
        verse: Int
    ): Boolean {
        val database = bibleProvider.openBook(bookId, editionId)
        val chapterId = chapterIndex.chapterIds.getValue(position)
        return database.verseCovered(chapterId, verse)
    }

    private suspend fun maxCoveredVerse(
        ix: XrefIndex,
        bookId: String,
        editionId: String,
        chapterIndex: ChapterIndex,
        position: Int
    ): Int {
        chapterIndex.maxCoveredVerse[position]?.let { return it }
        val database = bibleProvider.openBook(bookId, editionId)
        val chapterId = chapterIndex.chapterIds.getValue(position)
        val max = database.maxCoveredVerse(chapterId) ?: return 0
        chapterIndex.maxCoveredVerse[position] = max
        return max
    }

    private companion object {
        const val SOURCE_CURATED = "curated"
    }
}
