package com.biblia.povitrpustok.feature.notes

import com.biblia.povitrpustok.domain.model.VerseAnchor
import com.biblia.povitrpustok.testutil.FakeAnnotationRepository
import com.biblia.povitrpustok.testutil.FakeBookNameRepository
import com.biblia.povitrpustok.testutil.FakeReadingPreferencesRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Notes-screen ViewModel (S1-12): observation, tag filter, query, and the
 * delete/restore pair. Pure JVM with fakes.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class NotesViewModelTest {

    private val dispatcher = StandardTestDispatcher()
    private val annotations = FakeAnnotationRepository()

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private val anchor1 = VerseAnchor(bookId = "jakob", chapterPosition = 1, verseStart = 1)
    private val anchor2 = VerseAnchor(bookId = "jakob", chapterPosition = 2, verseStart = 2)

    private fun viewModel(): NotesViewModel = NotesViewModel(
        annotations,
        FakeBookNameRepository(names = mapOf("jakob" to "Genesis")),
        FakeReadingPreferencesRepository()
    )

    @Test
    fun notes_load_with_display_names_and_active_tags() = runTest(dispatcher.scheduler) {
        annotations.saveNote(anchor1, 1, "Beloved")
        val saints = annotations.createTag("Saints")!!
        annotations.attachTag(annotations.notes.value.values.first().id, saints.id)
        annotations.saveNote(anchor2, 2, "Second note")

        val viewModel = viewModel()
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertEquals(2, state.notes.size)
        assertEquals("Genesis", state.bookNames["jakob"])
        // The tag list drives the filter chips.
        assertEquals(listOf("Saints"), state.tags.map { it.name })
        assertEquals(1, state.notes.first { it.body == "Beloved" }.tags.size)
    }

    @Test
    fun the_tag_filter_narrows_the_list() = runTest(dispatcher.scheduler) {
        annotations.saveNote(anchor1, 1, "Beloved")
        annotations.saveNote(anchor2, 2, "Untagged")
        val saints = annotations.createTag("Saints")!!
        annotations.attachTag(
            annotations.notes.value.values.first { it.body == "Beloved" }.id,
            saints.id
        )

        val viewModel = viewModel()
        advanceUntilIdle()
        viewModel.selectTag(saints.id)
        advanceUntilIdle()

        val filtered = viewModel.uiState.value.visibleNotes
        assertEquals(listOf("Beloved"), filtered.map { it.body })

        viewModel.selectTag(null)
        advanceUntilIdle()
        assertEquals(2, viewModel.uiState.value.visibleNotes.size)
    }

    @Test
    fun the_query_matches_the_body_case_insensitively() = runTest(dispatcher.scheduler) {
        annotations.saveNote(anchor1, 1, "For God so loved")
        annotations.saveNote(anchor2, 2, "A different note")

        val viewModel = viewModel()
        advanceUntilIdle()
        viewModel.setQuery("LOVED")
        advanceUntilIdle()

        assertEquals(
            listOf("For God so loved"),
            viewModel.uiState.value.visibleNotes.map { it.body }
        )
    }

    @Test
    fun delete_tombstones_and_restore_re_saves_the_body() = runTest(dispatcher.scheduler) {
        annotations.saveNote(anchor1, 1, "Beloved")
        val viewModel = viewModel()
        advanceUntilIdle()
        val note = viewModel.uiState.value.notes.single()

        viewModel.deleteNote(note)
        advanceUntilIdle()
        assertTrue(viewModel.uiState.value.notes.isEmpty())
        val tombstoned = annotations.notes.value.values.single()
        assertTrue(tombstoned.deletedAt != null)

        viewModel.restoreNote(note)
        advanceUntilIdle()
        val restored = annotations.notes.value.values.single { it.id == tombstoned.id }
        assertEquals("Beloved", restored.body)
        assertTrue(restored.deletedAt == null)
    }
}
