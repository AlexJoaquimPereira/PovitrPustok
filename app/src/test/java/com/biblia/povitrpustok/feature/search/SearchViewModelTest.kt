package com.biblia.povitrpustok.feature.search

import com.biblia.povitrpustok.testutil.FakeBookNameRepository
import com.biblia.povitrpustok.testutil.FakeReadingPreferencesRepository
import com.biblia.povitrpustok.testutil.FakeSearchHistoryRepository

import androidx.lifecycle.SavedStateHandle
import com.biblia.povitrpustok.core.result.BibleDatabaseAccessException
import com.biblia.povitrpustok.domain.model.BibleCatalog
import com.biblia.povitrpustok.domain.model.BibleEditions
import com.biblia.povitrpustok.domain.model.SearchFailure
import com.biblia.povitrpustok.domain.model.SearchOutcome
import com.biblia.povitrpustok.domain.model.SearchResult
import com.biblia.povitrpustok.domain.model.Testament
import com.biblia.povitrpustok.domain.repository.BibleSearchRepository
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * SearchViewModel pipeline tests (Phase 5 §21): debounce, cancellation,
 * empty-query, success, error, book filter — pure JVM with a fake
 * repository, deterministic via the test dispatcher.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SearchViewModelTest {

    private val dispatcher = StandardTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private class FakeSearchRepository : BibleSearchRepository {
        var callCount = 0
        var lastQuery: String? = null
        var lastBookIds: List<String>? = null
        var lastEditionId: String? = null
        var gate: CompletableDeferred<Unit>? = null
        var results: List<SearchResult> = emptyList()
        var failures: List<SearchFailure> = emptyList()
        var failure: Exception? = null

        @Suppress("OVERRIDE_DEPRECATION")
        override suspend fun search(
            query: String,
            bookIds: List<String>?,
            limit: Int
        ): List<SearchResult> = searchWithDiagnostics(query, bookIds, limit).results

        override suspend fun search(
            query: String,
            bookIds: List<String>?,
            limit: Int,
            editionId: String
        ): List<SearchResult> = searchWithDiagnostics(query, bookIds, limit, editionId).results

        @Suppress("OVERRIDE_DEPRECATION")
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
        ): SearchOutcome {
            callCount++
            lastQuery = query
            lastBookIds = bookIds
            lastEditionId = editionId
            gate?.await()
            failure?.let { throw it }
            return SearchOutcome(results = results, failures = failures)
        }
    }

    private fun result(bookId: String = "jakob", position: Int = 1) = SearchResult(
        bookId = bookId,
        chapterId = position.toLong(),
        chapterNumber = 1,
        chapterPosition = position,
        verseId = position * 10L,
        verseStart = 1,
        verseEnd = 1,
        snippet = "snippet"
    )

    @Test
    fun query_is_parsed_and_debounced_before_search() = runTest(dispatcher.scheduler) {
        val repository = FakeSearchRepository().apply {
            results = listOf(result())
        }
        val viewModel = SearchViewModel(repository, BibleSearchQueryParser(), SavedStateHandle(), FakeBookNameRepository(), FakeReadingPreferencesRepository())
        runCurrent() // start the debounce collector before emitting

        // rapid keystrokes: only the last query is searched, after debounce
        viewModel.onQueryChange("s")
        viewModel.onQueryChange("su")
        viewModel.onQueryChange("sub")
        viewModel.onQueryChange("subhagi")
        assertEquals("no search before the debounce window", 0, repository.callCount)

        advanceTimeBy(300)
        runCurrent()

        assertEquals(1, repository.callCount)
        assertEquals("\"subhagi\"", repository.lastQuery)
        assertNull(repository.lastBookIds)

        val state = viewModel.uiState.value
        assertFalse(state.isSearching)
        assertEquals(1, state.resultCount)
        assertNull(state.issue)
    }

    @Test
    fun empty_query_never_touches_the_repository() = runTest(dispatcher.scheduler) {
        val repository = FakeSearchRepository()
        val viewModel = SearchViewModel(repository, BibleSearchQueryParser(), SavedStateHandle(), FakeBookNameRepository(), FakeReadingPreferencesRepository())
        runCurrent()

        viewModel.onQueryChange("   ")
        advanceTimeBy(300)
        advanceUntilIdle()

        assertEquals("empty query must not search any database", 0, repository.callCount)
        assertTrue(viewModel.uiState.value.results.isEmpty())
        assertFalse(viewModel.uiState.value.isSearching)
    }

    @Test
    fun no_results_yields_empty_state() = runTest(dispatcher.scheduler) {
        val repository = FakeSearchRepository()
        val viewModel = SearchViewModel(repository, BibleSearchQueryParser(), SavedStateHandle(), FakeBookNameRepository(), FakeReadingPreferencesRepository())
        runCurrent()

        viewModel.onQueryChange("zzzqqqxxx")
        advanceTimeBy(300)
        advanceUntilIdle()

        assertTrue(repository.callCount >= 1)
        assertTrue(viewModel.uiState.value.results.isEmpty())
        assertEquals(0, viewModel.uiState.value.resultCount)
        assertNull(viewModel.uiState.value.issue)
    }

    @Test
    fun repository_failure_surfaces_as_controlled_error() = runTest(dispatcher.scheduler) {
        val repository = FakeSearchRepository().apply {
            failure = BibleDatabaseAccessException("boom")
        }
        val viewModel = SearchViewModel(repository, BibleSearchQueryParser(), SavedStateHandle(), FakeBookNameRepository(), FakeReadingPreferencesRepository())
        runCurrent()

        viewModel.onQueryChange("dev")
        advanceTimeBy(300)
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertFalse(state.isSearching)
        assertEquals("expected a controlled error state", SearchIssue.Failed, state.issue)
        assertTrue(state.results.isEmpty())
    }

    @Test
    fun total_failure_keeps_the_last_good_results_alongside_the_error() = runTest(dispatcher.scheduler) {
        val repository = FakeSearchRepository().apply {
            results = listOf(result(bookId = "jakob", position = 3))
        }
        val viewModel = SearchViewModel(
            repository,
            BibleSearchQueryParser(),
            SavedStateHandle(),
            FakeBookNameRepository(),
            FakeReadingPreferencesRepository()
        )
        runCurrent()

        viewModel.onQueryChange("dev")
        advanceTimeBy(300)
        advanceUntilIdle()
        assertEquals(1, viewModel.uiState.value.results.size)

        // The next run fails outright: the UI keeps the readable rows and
        // shows the failure inline instead of a full-screen error (P2-4).
        repository.failure = BibleDatabaseAccessException("boom")
        viewModel.onQueryChange("deva")
        advanceTimeBy(300)
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertEquals(
            "a failed run must not discard the last good rows",
            1,
            state.results.size
        )
        assertEquals(3, state.results.first().chapterPosition)
        assertEquals(SearchIssue.Failed, state.issue)
        assertFalse(state.isSearching)
    }

    @Test
    fun book_filter_restricts_the_search() = runTest(dispatcher.scheduler) {
        val repository = FakeSearchRepository().apply {
            results = listOf(result())
        }
        val viewModel = SearchViewModel(repository, BibleSearchQueryParser(), SavedStateHandle(), FakeBookNameRepository(), FakeReadingPreferencesRepository())
        runCurrent()

        viewModel.onQueryChange("dev")
        advanceTimeBy(300)
        advanceUntilIdle()
        assertEquals(null, repository.lastBookIds)

        viewModel.onBookFilterChange("jakob")
        advanceTimeBy(300)
        advanceUntilIdle()

        assertEquals(listOf("jakob"), repository.lastBookIds)
        assertEquals("jakob", viewModel.uiState.value.selectedBookId)
    }

    @Test
    fun partial_book_failures_surface_a_warning_with_healthy_results() = runTest(dispatcher.scheduler) {
        val repository = FakeSearchRepository().apply {
            results = listOf(result())
            failures = listOf(SearchFailure("Amos", "bad index"))
        }
        val viewModel = SearchViewModel(repository, BibleSearchQueryParser(), SavedStateHandle(), FakeBookNameRepository(), FakeReadingPreferencesRepository())
        runCurrent()

        viewModel.onQueryChange("dev")
        advanceTimeBy(300)
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertEquals(1, state.results.size)
        assertEquals("partial failures must not block the results", SearchIssue.Partial(1), state.issue)
    }

    @Test
    fun partial_failure_reports_the_failed_book_count() = runTest(dispatcher.scheduler) {
        val repository = FakeSearchRepository().apply {
            results = listOf(result())
            failures = listOf(SearchFailure("Amos", "bad index"), SearchFailure("Esther", "bad index"))
        }
        val viewModel = SearchViewModel(repository, BibleSearchQueryParser(), SavedStateHandle(), FakeBookNameRepository(), FakeReadingPreferencesRepository())
        runCurrent()

        viewModel.onQueryChange("dev")
        advanceTimeBy(300)
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertEquals(1, state.results.size)
        assertEquals(SearchIssue.Partial(2), state.issue)
    }

    @Test
    fun all_books_failing_yields_a_controlled_error() = runTest(dispatcher.scheduler) {
        val repository = FakeSearchRepository().apply {
            failures = listOf(SearchFailure("Amos", "bad index"), SearchFailure("Esther", "bad index"))
        }
        val viewModel = SearchViewModel(repository, BibleSearchQueryParser(), SavedStateHandle(), FakeBookNameRepository(), FakeReadingPreferencesRepository())
        runCurrent()

        viewModel.onQueryChange("dev")
        advanceTimeBy(300)
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertTrue(state.results.isEmpty())
        assertEquals(
            "expected a controlled error when every book fails",
            SearchIssue.Failed,
            state.issue
        )
    }

    @Test
    fun newer_query_cancels_the_inflight_search() = runTest(dispatcher.scheduler) {
        val gate = CompletableDeferred<Unit>()
        val repository = FakeSearchRepository().apply {
            this.gate = gate
            results = listOf(result(bookId = "jakob", position = 2))
        }
        val viewModel = SearchViewModel(repository, BibleSearchQueryParser(), SavedStateHandle(), FakeBookNameRepository(), FakeReadingPreferencesRepository())
        runCurrent()

        viewModel.onQueryChange("first")
        advanceTimeBy(300)
        runCurrent() // search "first" starts and suspends on the gate

        viewModel.onQueryChange("second")
        advanceTimeBy(300)
        runCurrent() // collectLatest cancels "first", starts "second" (suspended too)

        gate.complete(Unit)
        advanceUntilIdle()

        // only the last query's search completes and publishes results
        assertEquals("\"second\"", repository.lastQuery)
        assertEquals(2, viewModel.uiState.value.results.first().chapterPosition)
        assertFalse(viewModel.uiState.value.isSearching)
    }

    @Test
    fun query_and_filter_restore_from_saved_state_and_updates_are_persisted() = runTest(dispatcher.scheduler) {
        val handle = SavedStateHandle(
            mapOf("search_query" to "subhagi", "search_book_filter" to "jakob")
        )
        val repository = FakeSearchRepository()
        val viewModel = SearchViewModel(repository, BibleSearchQueryParser(), handle, FakeBookNameRepository(), FakeReadingPreferencesRepository())
        runCurrent()

        assertEquals("subhagi", viewModel.uiState.value.query)
        assertEquals("jakob", viewModel.uiState.value.selectedBookId)

        advanceTimeBy(300)
        advanceUntilIdle()
        assertEquals(
            "the restored query must re-run with the restored book filter",
            listOf("jakob"),
            repository.lastBookIds
        )

        viewModel.onQueryChange("dev")
        viewModel.onBookFilterChange(null)
        assertEquals("dev", handle.get<String>("search_query"))
        assertEquals(null, handle.get<String>("search_book_filter"))
    }

    @Test
    fun book_names_cover_result_ids_with_a_catalog_fallback() = runTest(dispatcher.scheduler) {
        val repository = FakeSearchRepository().apply {
            results = listOf(result(bookId = "jakob"))
        }
        val viewModel = SearchViewModel(
            repository,
            BibleSearchQueryParser(),
            SavedStateHandle(),
            FakeBookNameRepository(),
            FakeReadingPreferencesRepository()
        )
        runCurrent()

        viewModel.onQueryChange("subhagi")
        advanceTimeBy(300)
        advanceUntilIdle()

        assertEquals("Jakobachem", viewModel.uiState.value.bookNames["jakob"])
    }

    @Test
    fun blank_edition_argument_follows_the_preference_and_reloads_on_change() =
        runTest(dispatcher.scheduler) {
            val repository = FakeSearchRepository().apply { results = listOf(result()) }
            val preferences = FakeReadingPreferencesRepository(
                com.biblia.povitrpustok.domain.model.ReadingPreferences(
                    readingEditionId = BibleEditions.WEBC_ID
                )
            )
            val viewModel = SearchViewModel(
                repository,
                BibleSearchQueryParser(),
                SavedStateHandle(),
                FakeBookNameRepository(),
                preferences
            )
            runCurrent()

            viewModel.onQueryChange("subhagi")
            advanceTimeBy(300)
            advanceUntilIdle()

            assertEquals("the blank argument searches the selected edition", "webc", repository.lastEditionId)
            assertEquals("James", viewModel.uiState.value.bookNames["jakob"])

            preferences.setReadingEdition(BibleEditions.DRA_ID)
            advanceUntilIdle()

            assertEquals(
                "a preference change re-runs an implicit search",
                "dra",
                repository.lastEditionId
            )
        }

    @Test
    fun explicit_edition_argument_wins_and_ignores_the_preference() =
        runTest(dispatcher.scheduler) {
            val repository = FakeSearchRepository().apply { results = listOf(result()) }
            val handle = SavedStateHandle(mapOf("editionId" to BibleEditions.DRA_ID))
            val preferences = FakeReadingPreferencesRepository(
                com.biblia.povitrpustok.domain.model.ReadingPreferences(
                    readingEditionId = BibleEditions.WEBC_ID
                )
            )
            val viewModel = SearchViewModel(
                repository,
                BibleSearchQueryParser(),
                handle,
                FakeBookNameRepository(),
                preferences
            )
            runCurrent()

            viewModel.onQueryChange("subhagi")
            advanceTimeBy(300)
            advanceUntilIdle()

            assertEquals("dra", repository.lastEditionId)
            assertEquals("James", viewModel.uiState.value.bookNames["jakob"])

            val callsAfterLoad = repository.callCount
            preferences.setReadingEdition(BibleEditions.KONKANI_ID)
            advanceUntilIdle()

            assertEquals(
                "an explicit argument must not reload on a preference change",
                callsAfterLoad,
                repository.callCount
            )
        }

    @Test
    fun a_restored_testament_filter_narrows_the_search_to_that_testament() =
        runTest(dispatcher.scheduler) {
            val repository = FakeSearchRepository().apply { results = listOf(result()) }
            val handle = SavedStateHandle(
                mapOf("search_testament" to Testament.NEW_TESTAMENT.name)
            )
            val viewModel = SearchViewModel(
                repository,
                BibleSearchQueryParser(),
                handle,
                FakeBookNameRepository(),
                FakeReadingPreferencesRepository()
            )
            runCurrent()

            viewModel.onQueryChange("dev")
            advanceTimeBy(300)
            advanceUntilIdle()

            val newTestamentIds = BibleCatalog.forEdition(BibleEditions.KONKANI_ID)
                .filter { it.testament == Testament.NEW_TESTAMENT }
                .map { it.id }
            assertEquals(Testament.NEW_TESTAMENT, viewModel.uiState.value.selectedTestament)
            assertEquals(newTestamentIds, repository.lastBookIds)
        }

    @Test
    fun changing_the_testament_clears_a_book_from_the_other_testament() =
        runTest(dispatcher.scheduler) {
            val repository = FakeSearchRepository().apply { results = listOf(result()) }
            val handle = SavedStateHandle()
            val viewModel = SearchViewModel(
                repository,
                BibleSearchQueryParser(),
                handle,
                FakeBookNameRepository(),
                FakeReadingPreferencesRepository()
            )
            runCurrent()

            viewModel.onQueryChange("dev")
            advanceTimeBy(300)
            advanceUntilIdle()

            viewModel.onBookFilterChange("Utpoti") // Old Testament
            advanceUntilIdle()
            assertEquals(listOf("Utpoti"), repository.lastBookIds)

            viewModel.onTestamentFilterChange(Testament.NEW_TESTAMENT)
            advanceUntilIdle()

            assertNull("a book outside the scope must not stay selected", viewModel.uiState.value.selectedBookId)
            assertNull(handle.get<String>("search_book_filter"))
            assertEquals(Testament.NEW_TESTAMENT, viewModel.uiState.value.selectedTestament)
            val newTestamentIds = BibleCatalog.forEdition(BibleEditions.KONKANI_ID)
                .filter { it.testament == Testament.NEW_TESTAMENT }
                .map { it.id }
            assertEquals(newTestamentIds, repository.lastBookIds)
        }

    @Test
    fun changing_the_testament_keeps_a_book_inside_it() = runTest(dispatcher.scheduler) {
        val repository = FakeSearchRepository().apply { results = listOf(result()) }
        val viewModel = SearchViewModel(
            repository,
            BibleSearchQueryParser(),
            SavedStateHandle(),
            FakeBookNameRepository(),
            FakeReadingPreferencesRepository()
        )
        runCurrent()

        viewModel.onQueryChange("dev")
        advanceTimeBy(300)
        advanceUntilIdle()
        viewModel.onBookFilterChange("jakob") // New Testament
        advanceUntilIdle()

        viewModel.onTestamentFilterChange(Testament.NEW_TESTAMENT)
        advanceUntilIdle()

        assertEquals("jakob", viewModel.uiState.value.selectedBookId)
        assertEquals(listOf("jakob"), repository.lastBookIds)
    }

    @Test
    fun history_records_on_submit_and_result_open_only() = runTest(dispatcher.scheduler) {
        val history = FakeSearchHistoryRepository()
        val viewModel = SearchViewModel(
            FakeSearchRepository(),
            BibleSearchQueryParser(),
            SavedStateHandle(),
            FakeBookNameRepository(),
            FakeReadingPreferencesRepository(),
            history
        )
        runCurrent()

        viewModel.onQueryChange("dev")
        advanceTimeBy(300)
        advanceUntilIdle()
        assertTrue("typing alone must not fill the history", history.recorded.isEmpty())

        viewModel.onSearchSubmitted()
        assertEquals(listOf("dev"), history.queries.value)

        viewModel.onResultOpened()
        assertEquals("opening a result must not duplicate the entry", listOf("dev"), history.queries.value)
        assertEquals(2, history.recorded.size)
    }

    @Test
    fun selecting_history_sets_the_query_and_moves_it_to_the_front() =
        runTest(dispatcher.scheduler) {
            val repository = FakeSearchRepository().apply { results = listOf(result()) }
            val history = FakeSearchHistoryRepository(listOf("recent", "dev"))
            val viewModel = SearchViewModel(
                repository,
                BibleSearchQueryParser(),
                SavedStateHandle(),
                FakeBookNameRepository(),
                FakeReadingPreferencesRepository(),
                history
            )
            runCurrent()

            viewModel.onHistorySelected("dev")
            advanceTimeBy(300)
            advanceUntilIdle()

            assertEquals("dev", viewModel.uiState.value.query)
            assertEquals("dev", history.queries.value.first())
            assertEquals("\"dev\"", repository.lastQuery)
        }

    @Test
    fun clearing_history_empties_the_flow() = runTest(dispatcher.scheduler) {
        val history = FakeSearchHistoryRepository(listOf("dev", "subhagi"))
        val viewModel = SearchViewModel(
            FakeSearchRepository(),
            BibleSearchQueryParser(),
            SavedStateHandle(),
            FakeBookNameRepository(),
            FakeReadingPreferencesRepository(),
            history
        )

        viewModel.clearHistory()

        assertTrue(history.queries.value.isEmpty())
    }

    @Test
    fun a_blank_submit_is_not_recorded() = runTest(dispatcher.scheduler) {
        val history = FakeSearchHistoryRepository()
        val viewModel = SearchViewModel(
            FakeSearchRepository(),
            BibleSearchQueryParser(),
            SavedStateHandle(),
            FakeBookNameRepository(),
            FakeReadingPreferencesRepository(),
            history
        )

        viewModel.onSearchSubmitted()

        assertTrue(history.recorded.isEmpty())
    }
}
