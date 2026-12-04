package com.biblia.povitrpustok.domain.repository

import com.biblia.povitrpustok.domain.model.BibleEditions
import com.biblia.povitrpustok.domain.model.SearchOutcome
import com.biblia.povitrpustok.domain.model.SearchResult

/**
 * Full-text search over the imported per-book FTS5 indexes
 * (implementation plan §15).
 *
 * [query] is expected to be a safe FTS5 expression prepared by
 * BibleSearchQueryParser; the implementation guards blank input and never
 * concatenates raw user input into MATCH expressions itself.
 *
 * Results follow the SEARCH-01 contract: within each book hits are ordered
 * by FTS5 relevance (`rank`/BM25); books are then merged by rank position in
 * canonical book order, and the global [search] limit is applied after the
 * merge. Ties use chapter.position, verseStart, verseId.
 */
interface BibleSearchRepository {

    /**
     * Searches the whole default (Konkani) corpus, or only [bookIds] when
     * provided. New callers should use the edition-aware overload.
     *
     * @param query the prepared FTS5 expression; blank input returns no results
     * @param bookIds optional filter by BibleBook.id; null searches all books
     * @param limit maximum number of results returned
     */
    @Deprecated(
        "Pass the edition explicitly; this searches the default (Konkani) edition.",
        ReplaceWith(
            "search(query, bookIds, limit, editionId = BibleEditions.KONKANI_ID)",
            "com.biblia.povitrpustok.domain.model.BibleEditions"
        )
    )
    suspend fun search(
        query: String,
        bookIds: List<String>? = null,
        limit: Int = 50
    ): List<SearchResult>

    /** Edition-aware [search]; every shipped edition is searchable. */
    suspend fun search(
        query: String,
        bookIds: List<String>? = null,
        limit: Int = 50,
        editionId: String
    ): List<SearchResult>

    /**
     * SEARCH-02: like [search], but a failure in one book's index does not
     * erase results from the rest of the corpus. [SearchOutcome.failures]
     * retains the skipped books (and a reason) for diagnostics.
     *
     * Implementations must isolate per-book data failures; cancellation
     * must always propagate.
     */
    @Deprecated(
        "Pass the edition explicitly; this searches the default (Konkani) edition.",
        ReplaceWith(
            "searchWithDiagnostics(query, bookIds, limit, editionId = BibleEditions.KONKANI_ID)",
            "com.biblia.povitrpustok.domain.model.BibleEditions"
        )
    )
    suspend fun searchWithDiagnostics(
        query: String,
        bookIds: List<String>? = null,
        limit: Int = 50
    ): SearchOutcome

    /** Edition-aware [searchWithDiagnostics]; every shipped edition is searchable. */
    suspend fun searchWithDiagnostics(
        query: String,
        bookIds: List<String>? = null,
        limit: Int = 50,
        editionId: String
    ): SearchOutcome
}
