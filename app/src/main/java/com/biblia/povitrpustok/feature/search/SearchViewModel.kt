package com.biblia.povitrpustok.feature.search

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.biblia.povitrpustok.core.result.BibleDataException
import com.biblia.povitrpustok.domain.model.BibleCatalog
import com.biblia.povitrpustok.domain.model.BibleEditions
import com.biblia.povitrpustok.domain.model.Testament
import com.biblia.povitrpustok.domain.repository.BibleSearchRepository
import com.biblia.povitrpustok.domain.repository.BookNameRepository
import com.biblia.povitrpustok.domain.repository.ReadingPreferencesRepository
import com.biblia.povitrpustok.domain.repository.SearchHistoryRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Search state holder (implementation plan §23).
 *
 * Pipeline: query change -> debounce -> parse/normalize -> search
 * repository -> results. [collectLatest] cancels any in-flight search when
 * a newer query arrives, so rapid typing never launches uncancelled
 * database searches; no GlobalScope is used. Query input is a
 * latest-wins [StateFlow] (never drops the newest keystroke).
 *
 * An empty/whitespace query is parsed to `null` and never reaches the
 * database (it must never become `MATCH *`). All BibleDataExceptions
 * surface as a controlled error state.
 *
 * Edition seam: a blank `editionId` route argument follows the reading
 * preference, so the screen searches the edition the reader opens (an
 * explicit argument still wins, and a preference change re-runs an
 * implicit search). Book filters and result names follow the same edition.
 *
 * S1-14 adds the testament filter (restored from saved state, resolved to the
 * edition's book ids) and the recent-query history. History is recorded only
 * on explicit intent — submitting the field or opening a result — so typing
 * does not fill it with prefixes. [SearchHistoryRepository.NONE] is the
 * default, keeping every pre-S1-14 construction site unchanged.
 */
@HiltViewModel
class SearchViewModel @Inject constructor(
    private val searchRepository: BibleSearchRepository,
    private val queryParser: BibleSearchQueryParser,
    private val savedStateHandle: SavedStateHandle,
    private val bookNames: BookNameRepository,
    private val readingPreferences: ReadingPreferencesRepository,
    private val searchHistory: SearchHistoryRepository = SearchHistoryRepository.NONE
) : ViewModel() {

    /** The explicit route argument, or null when the search follows the preference. */
    private val explicitEditionId = savedStateHandle.get<String>(KEY_EDITION_ID)
        ?.takeIf { it.isNotBlank() }

    /** The edition the searches run in; explicit wins, otherwise the preference. */
    private val editionFlow: Flow<String> =
        explicitEditionId?.let { flowOf(it) }
            ?: readingPreferences.preferences
                .map { it.readingEditionId }

    /** Most recent searches, newest first; the screen shows them on a blank query. */
    val recentQueries: StateFlow<List<String>> = searchHistory.queries

    /** The restored testament filter, tolerant of an unknown stored name. */
    private val initialTestament: Testament? =
        savedStateHandle.get<String>(KEY_TESTAMENT)?.let { name ->
            Testament.entries.firstOrNull { it.name == name }
        }

    // DIST-01: the query, testament and book filter survive process
    // recreation; the debounced pipeline re-runs the search against the
    // restored values.
    private val _uiState = MutableStateFlow(
        SearchUiState(
            query = savedStateHandle[KEY_QUERY] ?: "",
            selectedBookId = savedStateHandle[KEY_BOOK_FILTER],
            selectedTestament = initialTestament,
            editionId = initialEdition(),
            editionArg = explicitEditionId.orEmpty()
        )
    )
    val uiState: StateFlow<SearchUiState> = _uiState.asStateFlow()

    private val queryInput = MutableStateFlow(savedStateHandle.get<String>(KEY_QUERY) ?: "")
    private val bookFilter = MutableStateFlow(savedStateHandle.get<String>(KEY_BOOK_FILTER))
    private val testamentFilter = MutableStateFlow(initialTestament)

    init {
        viewModelScope.launch {
            combine(
                queryInput.debounce(DEBOUNCE_MILLIS),
                bookFilter,
                testamentFilter,
                editionFlow.distinctUntilChanged()
            ) { query, bookId, testament, editionId ->
                SearchRequest(query, bookId, testament, editionId)
            }
                .distinctUntilChanged()
                .collectLatest { request -> runSearch(request) }
        }
    }

    fun onQueryChange(rawQuery: String) {
        savedStateHandle[KEY_QUERY] = rawQuery
        _uiState.update { it.copy(query = rawQuery) }
        queryInput.value = rawQuery
    }

    fun onBookFilterChange(bookId: String?) {
        savedStateHandle[KEY_BOOK_FILTER] = bookId
        _uiState.update { it.copy(selectedBookId = bookId) }
        bookFilter.value = bookId
    }

    /**
     * Scopes the search to a testament, or to all of them.
     *
     * The selected book belongs to a testament; choosing the other one clears
     * it rather than leaving a filter that contradicts the scope on screen.
     */
    fun onTestamentFilterChange(testament: Testament?) {
        if (_uiState.value.selectedTestament == testament) return
        savedStateHandle[KEY_TESTAMENT] = testament?.name

        val bookId = _uiState.value.selectedBookId
        // Resolve against the searched edition. The three shipped canons are
        // identical today, but the filter must not assume that forever.
        val book = bookId?.let { BibleCatalog.byId(it, _uiState.value.editionId) }
        val clearIncompatibleBook = bookId != null &&
            testament != null &&
            book?.testament != testament
        if (clearIncompatibleBook) {
            savedStateHandle[KEY_BOOK_FILTER] = null
            bookFilter.value = null
        }

        _uiState.update {
            it.copy(
                selectedTestament = testament,
                selectedBookId = if (clearIncompatibleBook) null else it.selectedBookId
            )
        }
        testamentFilter.value = testament
    }

    /**
     * Records the query when the user commits the search field (IME Search).
     * Typing alone does not fill the history with prefixes.
     */
    fun onSearchSubmitted() {
        val query = _uiState.value.query
        if (query.isNotBlank()) searchHistory.record(query)
    }

    /** Replays a recent query: it becomes the current query and the newest entry. */
    fun onHistorySelected(query: String) {
        searchHistory.record(query)
        onQueryChange(query)
    }

    /** A result was opened, which is a stronger intent than a paused keystroke. */
    fun onResultOpened() {
        val query = _uiState.value.query
        if (query.isNotBlank()) searchHistory.record(query)
    }

    fun clearHistory() = searchHistory.clear()

    /**
     * Re-runs the current query after a controlled error (Day 4 retry).
     * Retry is only reachable when the pipeline is idle (the error surface
     * hides while searching), so its launch cannot race the collector's
     * next run; `collectLatest` still cancels everything the moment a newer
     * query or edition arrives.
     */
    fun retry() {
        viewModelScope.launch {
            val state = _uiState.value
            runSearch(
                SearchRequest(
                    query = state.query,
                    bookId = state.selectedBookId,
                    testament = state.selectedTestament,
                    editionId = state.editionId
                )
            )
        }
    }

    private suspend fun runSearch(request: SearchRequest) {
        val expression = queryParser.parse(request.query)
        _uiState.update {
            it.copy(isSearching = true, issue = null, editionId = request.editionId)
        }
        if (expression == null) {
            _uiState.update {
                it.copy(
                    results = emptyList(),
                    bookNames = emptyMap(),
                    isSearching = false,
                    resultCount = null,
                    issue = null
                )
            }
            return
        }
        try {
            val outcome = searchRepository.searchWithDiagnostics(
                query = expression,
                bookIds = resolveBookIds(request),
                limit = SEARCH_RESULT_LIMIT,
                editionId = request.editionId
            )
            val partial = outcome.results.isNotEmpty() && outcome.failures.isNotEmpty()
            // Emit results first: the rows fall back to catalog names, so the
            // list never waits for corpus name lookups (F-12, S5).
            _uiState.update {
                it.copy(
                    results = outcome.results,
                    bookNames = emptyMap(),
                    isSearching = false,
                    resultCount = outcome.results.size,
                    issue = when {
                        outcome.results.isEmpty() && outcome.failures.isNotEmpty() ->
                            SearchIssue.Failed
                        partial -> SearchIssue.Partial(outcome.failures.size)
                        else -> null
                    }
                )
            }
            if (outcome.results.isNotEmpty()) {
                // Refinement is best-effort: a name failure must not escape
                // and a superseded run must not publish a stale map.
                try {
                    val names = bookNames.displayNames(
                        outcome.results.map { it.bookId }.distinct(),
                        request.editionId
                    )
                    _uiState.update { state ->
                        if (state.results == outcome.results) {
                            state.copy(bookNames = names)
                        } else {
                            state
                        }
                    }
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // Catalog fallbacks already render; nothing else to do.
                }
            }
        } catch (e: BibleDataException) {
            _uiState.update {
                it.copy(
                    // Keep the last good rows in state; the error surface
                    // is a presentation layer over them (S4).
                    results = it.results,
                    isSearching = false,
                    issue = SearchIssue.Failed,
                    resultCount = null
                )
            }
        }
    }

    /**
     * The repository's book filter: one book wins; otherwise the testament's
     * canonical ids for the searched edition; otherwise all books.
     */
    private fun resolveBookIds(request: SearchRequest): List<String>? =
        request.bookId?.let { listOf(it) }
            ?: request.testament?.let { testament ->
                BibleCatalog.forEdition(request.editionId)
                    .filter { it.testament == testament }
                    .map { it.id }
            }

    private data class SearchRequest(
        val query: String,
        val bookId: String?,
        val testament: Testament?,
        val editionId: String
    )

    private companion object {
        const val DEBOUNCE_MILLIS = 300L
        const val KEY_QUERY = "search_query"
        const val KEY_BOOK_FILTER = "search_book_filter"
        const val KEY_TESTAMENT = "search_testament"
        const val KEY_EDITION_ID = "editionId"
    }

    /**
     * The edition the first state shows before the pipeline emits. Read
     * synchronously: a slow preference source could briefly seed the
     * default (Konkani) before the pipeline corrects it — one harmless
     * extra parse for a blank query.
     */
    private fun initialEdition(): String =
        explicitEditionId
            ?: readingPreferences.preferences.value.readingEditionId
}