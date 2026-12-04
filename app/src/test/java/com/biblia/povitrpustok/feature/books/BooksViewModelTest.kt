package com.biblia.povitrpustok.feature.books

import com.biblia.povitrpustok.core.result.BibleDatabaseAccessException
import com.biblia.povitrpustok.domain.model.BibleCatalog
import com.biblia.povitrpustok.domain.model.BibleEditions
import com.biblia.povitrpustok.domain.model.ReadingPreferences
import com.biblia.povitrpustok.feature.reader.FakeBookmarkRepository
import com.biblia.povitrpustok.testutil.FakeReadingPreferencesRepository
import com.biblia.povitrpustok.domain.repository.BookTitleRepository
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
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
 * F-03: the Books screen must never hang on a full-screen spinner. Title
 * failures degrade to catalog names plus a retryable banner, cancellation is
 * never swallowed, and duplicate scans are avoided.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class BooksViewModelTest {

    private val dispatcher = StandardTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private class FakeBookTitleRepository(
        var names: Map<String, String> = emptyMap(),
        var failure: Exception? = null,
        var gate: CompletableDeferred<Unit>? = null
    ) : BookTitleRepository {
        var callCount = 0

        override suspend fun getDisplayName(bookId: String): String? = names[bookId]

        override suspend fun loadAllDisplayNames(): Map<String, String> {
            callCount++
            gate?.await()
            failure?.let { throw it }
            return names
        }
    }

    @Test
    fun the_last_read_book_is_exposed_and_stale_ids_are_ignored() =
        runTest(dispatcher.scheduler) {
            val bookmarks = FakeBookmarkRepository()
            val viewModel = BooksViewModel(
                FakeBookTitleRepository(),
                bookmarks,
                FakeReadingPreferencesRepository()
            )
            advanceUntilIdle()
            assertNull(viewModel.uiState.value.lastReadBookId)

            bookmarks.updateReadingState("jakob", chapterPosition = 1)
            advanceUntilIdle()
            assertEquals("jakob", viewModel.uiState.value.lastReadBookId)

            // A book outside the catalog cannot be marked (or navigated to).
            bookmarks.updateReadingState("not-a-book", chapterPosition = 1)
            advanceUntilIdle()
            assertNull(viewModel.uiState.value.lastReadBookId)
        }

    @Test
    fun successful_load_publishes_names_without_error() = runTest(dispatcher.scheduler) {
        val repository = FakeBookTitleRepository(names = mapOf("jakob" to "JAKOBACHEM POTR"))
        val viewModel = BooksViewModel(repository, FakeBookmarkRepository(), FakeReadingPreferencesRepository())

        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertFalse(state.isLoading)
        assertFalse(state.titlesFailed)
        assertEquals("JAKOBACHEM POTR", state.displayNames["jakob"])
        assertEquals(1, repository.callCount)
    }

    @Test
    fun failed_load_keeps_catalog_visible_and_flags_error() = runTest(dispatcher.scheduler) {
        val repository = FakeBookTitleRepository(
            failure = BibleDatabaseAccessException("corpus unavailable")
        )
        val viewModel = BooksViewModel(repository, FakeBookmarkRepository(), FakeReadingPreferencesRepository())

        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertFalse("a failed scan must never leave a spinner", state.isLoading)
        assertTrue(state.titlesFailed)
        assertTrue("catalog names remain the fallback", state.displayNames.isEmpty())
    }

    @Test
    fun retry_does_not_scan_the_konkani_corpus_while_english() = runTest(dispatcher.scheduler) {
        val repository = FakeBookTitleRepository()
        val preferences = FakeReadingPreferencesRepository(
            ReadingPreferences(readingEditionId = BibleEditions.WEBC_ID)
        )
        val viewModel = BooksViewModel(repository, FakeBookmarkRepository(), preferences)
        advanceUntilIdle()
        assertEquals("an English edition never scans", 0, repository.callCount)

        viewModel.retry()
        advanceUntilIdle()

        assertEquals(
            "a stray retry must not put Konkani names in an English state",
            0,
            repository.callCount
        )
        assertFalse(viewModel.uiState.value.isLoading)
    }

    @Test
    fun retry_after_failure_recovers_and_clears_the_banner() = runTest(dispatcher.scheduler) {
        val repository = FakeBookTitleRepository(
            failure = BibleDatabaseAccessException("corpus unavailable")
        )
        val viewModel = BooksViewModel(repository, FakeBookmarkRepository(), FakeReadingPreferencesRepository())
        advanceUntilIdle()
        assertTrue(viewModel.uiState.value.titlesFailed)

        repository.failure = null
        repository.names = mapOf("Esther" to "ESTHER")
        viewModel.retry()
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertFalse(state.isLoading)
        assertFalse(state.titlesFailed)
        assertEquals("ESTHER", state.displayNames["Esther"])
        assertEquals(2, repository.callCount)
    }

    @Test
    fun retry_while_a_scan_is_in_flight_does_not_start_another_scan() = runTest(dispatcher.scheduler) {
        val gate = CompletableDeferred<Unit>()
        val repository = FakeBookTitleRepository(gate = gate)
        val viewModel = BooksViewModel(repository, FakeBookmarkRepository(), FakeReadingPreferencesRepository())
        runCurrent() // the initial scan starts and suspends on the gate

        viewModel.retry()
        viewModel.retry()
        runCurrent()
        assertEquals("duplicate in-flight scans are not allowed", 1, repository.callCount)

        gate.complete(Unit)
        advanceUntilIdle()

        assertEquals(1, repository.callCount)
        assertFalse(viewModel.uiState.value.isLoading)
    }

    @Test
    fun an_english_edition_skips_the_konkani_title_scan() = runTest(dispatcher.scheduler) {
        val repository = FakeBookTitleRepository(names = mapOf("jakob" to "JAKOBACHEM POTR"))
        val preferences = FakeReadingPreferencesRepository(
            ReadingPreferences(readingEditionId = BibleEditions.WEBC_ID)
        )
        val viewModel = BooksViewModel(repository, FakeBookmarkRepository(), preferences)

        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertEquals(BibleEditions.WEBC_ID, state.editionId)
        assertFalse(state.isLoading)
        assertFalse(state.titlesFailed)
        assertTrue("English names come from the catalog", state.displayNames.isEmpty())
        assertEquals("the Konkani corpus is never scanned", 0, repository.callCount)
        assertEquals("James", BibleCatalog.displayNameFor("jakob", state.editionId))
    }

    @Test
    fun switching_back_to_konkani_restores_the_title_scan() = runTest(dispatcher.scheduler) {
        val repository = FakeBookTitleRepository(names = mapOf("jakob" to "JAKOBACHEM POTR"))
        val preferences = FakeReadingPreferencesRepository(
            ReadingPreferences(readingEditionId = BibleEditions.WEBC_ID)
        )
        val viewModel = BooksViewModel(repository, FakeBookmarkRepository(), preferences)
        advanceUntilIdle()
        assertEquals(0, repository.callCount)

        preferences.setReadingEdition(BibleEditions.KONKANI_ID)
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertEquals(BibleEditions.KONKANI_ID, state.editionId)
        assertEquals("JAKOBACHEM POTR", state.displayNames["jakob"])
        assertEquals(1, repository.callCount)
    }
}
