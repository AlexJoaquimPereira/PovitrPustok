package com.biblia.povitrpustok.data.bible

import com.biblia.povitrpustok.core.database.BibleDatabaseProvider
import com.biblia.povitrpustok.core.database.BibleVerseHit
import com.biblia.povitrpustok.core.result.BibleDataException
import com.biblia.povitrpustok.core.result.BibleEditionNotFoundException
import com.biblia.povitrpustok.domain.model.BibleBook
import com.biblia.povitrpustok.domain.model.BibleCanonicalOrder
import com.biblia.povitrpustok.domain.model.BibleCatalog
import com.biblia.povitrpustok.domain.model.BibleEditions
import com.biblia.povitrpustok.domain.model.SearchFailure
import com.biblia.povitrpustok.domain.model.SearchOutcome
import com.biblia.povitrpustok.domain.model.SearchResult
import com.biblia.povitrpustok.domain.repository.BibleSearchRepository
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/**
 * Multi-database [BibleSearchRepository] (implementation plan §15, §23).
 *
 * Strategy: the corpus is one SQLite database per book, so a corpus-wide
 * search runs one FTS5 MATCH query per book through the existing lazy
 * [BibleDatabaseProvider] (handles are cached; nothing is opened at
 * startup, and verses are never loaded into Kotlin for string matching).
 *
 * Ranking contract (SEARCH-01):
 *  - within a book, hits are ordered by FTS5 relevance (`rank`/BM25), then
 *    deterministically by chapter position, verse start, verse id;
 *  - per-book scores are not comparable across independent indexes, so the
 *    books are merged by *rank position*: all rank-1 hits first, then all
 *    rank-2 hits, and so on, with books in canonical order;
 *  - the global limit is applied after that merge, so the alphabetically
 *    first book can no longer monopolize the result set;
 *  - snippets are built only for the returned rows.
 *
 * Failure isolation (SEARCH-02): a [BibleDataException] from one book's
 * index is recorded in [SearchOutcome.failures] and the remaining books are
 * still searched. Cancellation is rethrown and checked before each book
 * (DB-05).
 */
@Singleton
class BibleSearchRepositoryImpl @Inject constructor(
    private val provider: BibleDatabaseProvider
) : BibleSearchRepository {

    @Deprecated(
        "Pass the edition explicitly; this searches the default (Konkani) edition.",
        ReplaceWith(
            "searchWithDiagnostics(query, bookIds, limit, editionId = BibleEditions.KONKANI_ID)",
            "com.biblia.povitrpustok.domain.model.BibleEditions"
        )
    )
    override suspend fun search(
        query: String,
        bookIds: List<String>?,
        limit: Int
    ): List<SearchResult> = search(query, bookIds, limit, BibleEditions.KONKANI_ID)

    override suspend fun search(
        query: String,
        bookIds: List<String>?,
        limit: Int,
        editionId: String
    ): List<SearchResult> = searchWithDiagnostics(query, bookIds, limit, editionId).results

    @Deprecated(
        "Pass the edition explicitly; this searches the default (Konkani) edition.",
        ReplaceWith(
            "searchWithDiagnostics(query, bookIds, limit, editionId = BibleEditions.KONKANI_ID)",
            "com.biblia.povitrpustok.domain.model.BibleEditions"
        )
    )
    override suspend fun searchWithDiagnostics(
        query: String,
        bookIds: List<String>?,
        limit: Int
    ): SearchOutcome = searchWithDiagnostics(query, bookIds, limit, BibleEditions.KONKANI_ID)

    override suspend fun searchWithDiagnostics(
        query: String,
        bookIds: List<String>?,
        limit: Int,
        editionId: String
    ): SearchOutcome = withContext(Dispatchers.IO) {
        if (BibleEditions.byId(editionId) == null) {
            throw BibleEditionNotFoundException(editionId)
        }
        val trimmed = query.trim()
        if (trimmed.isEmpty() || limit <= 0) {
            return@withContext SearchOutcome(emptyList())
        }

        val editionBooks = BibleCatalog.forEdition(editionId)
        val requested = if (bookIds == null) {
            editionBooks
        } else {
            val wanted = bookIds.toSet()
            editionBooks.filter { it.id in wanted }
        }
        // Canonical book order is the deterministic tie-breaker for equal ranks.
        val books = requested.sortedBy { BibleCanonicalOrder.position(it.id) ?: Int.MAX_VALUE }

        val (perBook, failures) = searchBooks(books) { book ->
            provider.openBook(book.id, editionId).searchVerses(trimmed, limit)
        }

        SearchOutcome(
            results = mergeByRank(perBook, limit).map { (book, hit) ->
                SearchResult(
                    bookId = book.id,
                    chapterId = hit.chapterId,
                    chapterNumber = hit.chapterNumber,
                    chapterPosition = hit.chapterPosition,
                    verseId = hit.verseId,
                    verseStart = hit.verseStart,
                    verseEnd = hit.verseEnd,
                    snippet = SnippetBuilder.build(hit.plainText, trimmed)
                )
            },
            failures = failures
        )
    }

    /**
     * Searches each book with a cancellation checkpoint before every
     * iteration (DB-05) and isolates per-book data failures (SEARCH-02).
     * Extracted so both contracts are testable without an FTS-capable
     * SQLite build. Cancellation is never swallowed.
     */
    internal suspend fun searchBooks(
        books: List<BibleBook>,
        searchBook: suspend (BibleBook) -> List<BibleVerseHit>
    ): Pair<List<Pair<BibleBook, List<BibleVerseHit>>>, List<SearchFailure>> {
        val hits = mutableListOf<Pair<BibleBook, List<BibleVerseHit>>>()
        val failures = mutableListOf<SearchFailure>()
        for (book in books) {
            currentCoroutineContext().ensureActive()
            try {
                hits += book to searchBook(book)
            } catch (e: CancellationException) {
                throw e
            } catch (e: BibleDataException) {
                failures += SearchFailure(book.id, e.message ?: "search failed")
            }
        }
        return hits to failures
    }
}

/**
 * Merges per-book hits (each already relevance-ordered) by rank position
 * (SEARCH-01). [perBook] must be in canonical book order; the merged list is
 * bounded by [limit]. Pure and FTS-independent so it is unit-testable.
 */
internal fun mergeByRank(
    perBook: List<Pair<BibleBook, List<BibleVerseHit>>>,
    limit: Int
): List<Pair<BibleBook, BibleVerseHit>> {
    if (limit <= 0) return emptyList()
    val merged = ArrayList<Pair<BibleBook, BibleVerseHit>>(limit)
    val maxRank = perBook.maxOfOrNull { it.second.size } ?: 0
    for (rank in 0 until maxRank) {
        for ((book, hits) in perBook) {
            val hit = hits.getOrNull(rank) ?: continue
            merged += book to hit
            if (merged.size == limit) return merged
        }
    }
    return merged
}
