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
 *  - **Chapters by `position`, coverage-aware among duplicates.** The
 *    corpus's Job splits chapters across duplicate-numbered records
 *    (number 24 at positions 24 and 29 holding verses 1-17+25 and 18-24;
 *    number 26 at positions 26 and 27 holding 5-14 and 1-4), so a
 *    verse-anchored chapter lookup picks the record that actually covers
 *    the verse; verse-less lookups (range middles) take the first record
 *    carrying the number. The 72 books where `number == position` are
 *    unaffected.
 *  - **Verses by coverage**: `verse_start <= v <= COALESCE(verse_end,
 *    verse_start)`. A range target's start verse must be covered or the
 *    whole reference is skipped; a range target's end verse is clamped to
 *    the chapter's largest covered verse.
 *  - **Ranges split at chapter (and split-record) boundaries.** Within one
 *    book, every OSIS chapter number from ch1..ch2 must resolve; the
 *    resulting segments are first chapter `v1..end`, middle chapters the
 *    record's whole covered span, last chapter `min..v2`. A range inside
 *    one duplicated number fans out over the records covering its start
 *    and end verses. Cross-book ranges (18 upstream rows) yield a tail
 *    segment in the start book and a head segment in the end book.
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
        /** Every position carrying each chapter number, in source order. */
        val positionsByNumber: Map<Int, List<Int>>,
        val chapterIds: Map<Int, Long>,
        val minCoveredVerse: MutableMap<Int, Int> = ConcurrentHashMap(),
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
        return resolveRows(ix, rows, edition.id)
    }

    override suspend fun refsFromRange(
        bookId: String,
        chapterPosition: Int,
        verseStart: Int,
        verseEnd: Int,
        editionId: String,
        limit: Int
    ): List<CrossReference> {
        val edition = BibleEditions.byId(editionId) ?: return emptyList()
        val ix = index() ?: return emptyList()
        val fromOsis = ix.osisByBookId[bookId] ?: return emptyList()
        val fromOrdinal = ix.ordinalByOsis[fromOsis] ?: return emptyList()
        val fromIndex = chapterIndex(ix, bookId, edition.id)
            ?: return emptyList()
        val fromChapterNumber = fromIndex.positionToNumber[chapterPosition]
            ?: return emptyList()
        val chapterMax = maxCoveredVerse(ix, bookId, edition.id, fromIndex, chapterPosition)
        val first = verseStart.coerceIn(1, chapterMax.coerceAtLeast(1))
        val last = verseEnd.coerceIn(first, chapterMax.coerceAtLeast(1))
        val rows = ix.database.refsFromRange(
            fromOrdinal, fromChapterNumber, first, last, limit
        )
        if (rows.isEmpty()) return emptyList()
        // Kotlin-side dedup: the rows arrive votes-descending, so the first
        // row per target keeps the highest votes AND its own source label
        // (a SQL GROUP BY with MIN(source) could misattribute curated-ness).
        val deduped = LinkedHashMap<TargetKey, XrefDatabase.RefRow>(rows.size)
        for (row in rows) {
            deduped.putIfAbsent(row.targetKey(), row)
        }
        return resolveRows(
            ix,
            deduped.values.take(limit.coerceAtLeast(1)),
            edition.id
        )
    }

    /** The dedup key for section-level parallel rows: the full target address. */
    private data class TargetKey(
        val toOrdinal: Int,
        val toCh1: Int,
        val toV1: Int,
        val toOrdinal2: Int,
        val toCh2: Int,
        val toV2: Int
    )

    private fun XrefDatabase.RefRow.targetKey(): TargetKey = TargetKey(
        toOrdinal, toCh1, toV1, toOrdinal2, toCh2, toV2
    )

    /**
     * Resolves stored rows into [CrossReference]s, dropping the references
     * that this edition cannot resolve (the class skip rules).
     */
    private suspend fun resolveRows(
        ix: XrefIndex,
        rows: List<XrefDatabase.RefRow>,
        editionId: String
    ): List<CrossReference> {
        val results = ArrayList<CrossReference>(rows.size)
        for (row in rows) {
            val segments = resolveTarget(ix, row, editionId)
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
                    segments = segments,
                    chapterNumbers = segments.map { segment ->
                        chapterIndex(ix, segment.bookId, editionId)
                            ?.positionToNumber?.get(segment.chapterPosition)
                            ?: segment.chapterPosition
                    }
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
        if (!crossBook && row.toCh2 < row.toCh1) return null
        val singleVerseTarget = !crossBook &&
            row.toCh1 == row.toCh2 && row.toV1 == row.toV2

        val segments = ArrayList<VerseAnchor>(2)

        if (crossBook) {
            // Tail of the start book, then head of the end book. The range
            // semantically spans both; intermediate books are not implied.
            val startPosition = coveringPosition(ix, startBook.bookId, editionId, startIndex, row.toCh1, row.toV1)
                ?: return null
            val startMax = maxCoveredVerse(ix, startBook.bookId, editionId, startIndex, startPosition)
            // Unreachable while the corpus is consistent (coveringPosition
            // implies coverage implies max >= verse), but a skip beats an
            // invalid anchor if a future corpus breaks that assumption.
            if (startMax < row.toV1) return null
            segments.add(
                VerseAnchor(
                    bookId = startBook.bookId,
                    chapterPosition = startPosition,
                    verseStart = row.toV1,
                    verseEnd = startMax
                )
            )
            val endIndex = chapterIndex(ix, endBook.bookId, editionId) ?: return null
            val endPosition = coveringPosition(ix, endBook.bookId, editionId, endIndex, row.toCh2, row.toV2)
                ?: return null
            segments.add(headSegment(ix, endBook.bookId, editionId, endIndex, endPosition, row.toV2))
            return segments
        }

        if (singleVerseTarget) {
            val position = coveringPosition(ix, startBook.bookId, editionId, startIndex, row.toCh1, row.toV1)
                ?: return null
            segments.add(
                VerseAnchor(
                    bookId = startBook.bookId,
                    chapterPosition = position,
                    verseStart = row.toV1,
                    verseEnd = row.toV1
                )
            )
            return segments
        }

        if (row.toCh1 == row.toCh2) {
            // A range within ONE chapter number. The corpus's Job splits a
            // chapter across duplicate-numbered records, so the start and
            // end verses may live in different records; fan the range out
            // over both, bounded by the range's own verses.
            val startPosition = coveringPosition(ix, startBook.bookId, editionId, startIndex, row.toCh1, row.toV1)
                ?: return null
            val endPosition = coveringPosition(ix, startBook.bookId, editionId, startIndex, row.toCh2, row.toV2)
                ?: return null
            if (startPosition == endPosition) {
                segments.add(
                    VerseAnchor(
                        bookId = startBook.bookId,
                        chapterPosition = startPosition,
                        verseStart = row.toV1,
                        verseEnd = row.toV2.coerceAtMost(
                            maxCoveredVerse(ix, startBook.bookId, editionId, startIndex, startPosition)
                        )
                    )
                )
            } else {
                segments.add(
                    VerseAnchor(
                        bookId = startBook.bookId,
                        chapterPosition = startPosition,
                        verseStart = row.toV1,
                        verseEnd = row.toV2.coerceAtMost(
                            maxCoveredVerse(ix, startBook.bookId, editionId, startIndex, startPosition)
                        )
                    )
                )
                segments.add(headSegment(ix, startBook.bookId, editionId, startIndex, endPosition, row.toV2))
            }
            return segments
        }

        // Multi-chapter range within one book: one segment per OSIS chapter
        // number. The start chapter is anchored by its verse; middle numbers
        // (verse-less) resolve to the first record carrying the number; the
        // end chapter is anchored by its end verse.
        val startPosition = coveringPosition(ix, startBook.bookId, editionId, startIndex, row.toCh1, row.toV1)
            ?: return null
        segments.add(
            VerseAnchor(
                bookId = startBook.bookId,
                chapterPosition = startPosition,
                verseStart = row.toV1,
                verseEnd = maxCoveredVerse(ix, startBook.bookId, editionId, startIndex, startPosition)
            )
        )
        for (chapterNumber in (row.toCh1 + 1) until row.toCh2) {
            val position = startIndex.numberToPosition[chapterNumber] ?: return null
            segments.add(fullSegment(ix, startBook.bookId, editionId, startIndex, position))
        }
        val endPosition = coveringPosition(ix, startBook.bookId, editionId, startIndex, row.toCh2, row.toV2)
            ?: return null
        segments.add(headSegment(ix, startBook.bookId, editionId, startIndex, endPosition, row.toV2))
        return segments
    }

    /**
     * The chapter record covering [verse] among all records carrying
     * [chapterNumber] — the first whose coverage includes it. Null when no
     * record covers the verse (the reference is then explicitly skipped).
     */
    private suspend fun coveringPosition(
        ix: XrefIndex,
        bookId: String,
        editionId: String,
        chapterIndex: ChapterIndex,
        chapterNumber: Int,
        verse: Int
    ): Int? {
        val candidates = chapterIndex.positionsByNumber[chapterNumber] ?: return null
        for (position in candidates) {
            if (verseCovered(ix, bookId, editionId, chapterIndex, position, verse)) {
                return position
            }
        }
        return null
    }

    /** A range's head segment: from the record's lowest covered verse to [endVerse]. */
    private suspend fun headSegment(
        ix: XrefIndex,
        bookId: String,
        editionId: String,
        chapterIndex: ChapterIndex,
        position: Int,
        endVerse: Int
    ): VerseAnchor {
        val min = minCoveredVerse(ix, bookId, editionId, chapterIndex, position)
        val max = maxCoveredVerse(ix, bookId, editionId, chapterIndex, position)
        return VerseAnchor(
            bookId = bookId,
            chapterPosition = position,
            verseStart = min,
            verseEnd = endVerse.coerceAtMost(max)
        )
    }

    /** A range's full-chapter segment: the record's whole covered span. */
    private suspend fun fullSegment(
        ix: XrefIndex,
        bookId: String,
        editionId: String,
        chapterIndex: ChapterIndex,
        position: Int
    ): VerseAnchor =
        VerseAnchor(
            bookId = bookId,
            chapterPosition = position,
            verseStart = minCoveredVerse(ix, bookId, editionId, chapterIndex, position),
            verseEnd = maxCoveredVerse(ix, bookId, editionId, chapterIndex, position)
        )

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
            // First position per chapter number: the default for verse-less
            // chapter lookups (range middles). For verse-anchored lookups the
            // resolver picks among ALL positions carrying the number by
            // coverage instead, because the corpus's Job splits one chapter
            // across duplicate-numbered records.
            numberToPosition = buildMap {
                for (chapter in chapters) putIfAbsent(chapter.number, chapter.position)
            },
            positionsByNumber = buildMap {
                for (chapter in chapters) {
                    merge(chapter.number, listOf(chapter.position)) { acc, next -> acc + next }
                }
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

    private suspend fun minCoveredVerse(
        ix: XrefIndex,
        bookId: String,
        editionId: String,
        chapterIndex: ChapterIndex,
        position: Int
    ): Int {
        chapterIndex.minCoveredVerse[position]?.let { return it }
        val database = bibleProvider.openBook(bookId, editionId)
        val chapterId = chapterIndex.chapterIds.getValue(position)
        val min = database.minCoveredVerse(chapterId) ?: 0
        chapterIndex.minCoveredVerse[position] = min
        return min
    }

    private companion object {
        const val SOURCE_CURATED = "curated"
    }
}
