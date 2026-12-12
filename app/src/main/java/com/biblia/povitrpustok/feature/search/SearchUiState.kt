package com.biblia.povitrpustok.feature.search

import com.biblia.povitrpustok.domain.model.BibleEditions
import com.biblia.povitrpustok.domain.model.SearchResult
import com.biblia.povitrpustok.domain.model.Testament

/** The result cap the repository and the count line share (S1-14 keeps 50). */
const val SEARCH_RESULT_LIMIT = 50

/**
 * Search failure presentation, mapped to resources by the screen.
 *
 * [Failed] blocks the list (no book could be searched); [Partial] is a
 * non-blocking notice over healthy rows (SEARCH-02).
 */
sealed interface SearchIssue {
    data object Failed : SearchIssue
    data class Partial(val failedBooks: Int) : SearchIssue
}

/**
 * Immutable search state (implementation plan §23) exposed via StateFlow.
 */
data class SearchUiState(
    val query: String = "",
    val results: List<SearchResult> = emptyList(),
    val isSearching: Boolean = false,
    val issue: SearchIssue? = null,
    val selectedBookId: String? = null,
    /** The testament scope; null searches all books. */
    val selectedTestament: Testament? = null,
    val resultCount: Int? = null,
    /**
     * Resolved display names for the result book ids (F-12), keyed by book
     * id. Kept in state so rows never resolve/block on a name themselves.
     */
    val bookNames: Map<String, String> = emptyMap(),
    /** The edition the searches run in; decides book names and the filter canon. */
    val editionId: String = BibleEditions.KONKANI_ID,
    /**
     * The raw `editionId` route argument: blank when the search follows the
     * reading preference, the id when it was explicit. Result taps forward
     * it to the reader, so an implicit search stays implicit end to end.
     */
    val editionArg: String = ""
)
