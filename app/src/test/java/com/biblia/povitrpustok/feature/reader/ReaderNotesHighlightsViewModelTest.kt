package com.biblia.povitrpustok.feature.reader

import com.biblia.povitrpustok.domain.model.BibleBook
import com.biblia.povitrpustok.domain.model.BibleCatalog
import com.biblia.povitrpustok.domain.model.Chapter
import com.biblia.povitrpustok.domain.model.ChapterContent
import com.biblia.povitrpustok.domain.model.Heading
import com.biblia.povitrpustok.domain.model.IntroductionBlock
import com.biblia.povitrpustok.domain.model.ReaderPassageSpec
import com.biblia.povitrpustok.domain.model.Verse
import com.biblia.povitrpustok.domain.repository.BibleRepository
import com.biblia.povitrpustok.testutil.FakeAnnotationRepository
import com.biblia.povitrpustok.testutil.FakeBookNameRepository
import com.biblia.povitrpustok.testutil.FakeReadingPreferencesRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Reader notes and highlights (S1-12): the ViewModel's annotation
 * observation, the note editor draft lifecycle, tag attach/detach and the
 * highlight palette writes with their destructive-event undo. Pure JVM with
 * fakes, mirroring [ReaderRelatedVersesTest]'s harness.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ReaderNotesHighlightsViewModelTest {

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

    private fun chapter(bookId: String, number: Int, position: Int) =
        Chapter(id = position.toLong(), bookId = bookId, number = number, position = position)

    private fun content(bookId: String, chapter: Chapter) = ChapterContent(
        chapter = chapter,
        headings = emptyList(),
        verses = (1..3).map { verse ->
            Verse(
                id = chapter.id * 1000 + verse, chapterId = chapter.id,
                chapterNumber = chapter.number, verseStart = verse, verseEnd = verse,
                html = "Verse $verse.", plainText = "Verse $verse."
            )
        }
    )

    private inner class FakeRepository : BibleRepository {
        override suspend fun getBook(bookId: String): BibleBook =
            BibleCatalog.byId(bookId) ?: throw AssertionError("unknown book $bookId")

        override suspend fun getBook(bookId: String, editionId: String): BibleBook = getBook(bookId)

        override suspend fun getChapters(bookId: String): List<Chapter> {
            // Five chapters are plenty: the tests load chapters 1 and 2.
            return (1..5).map { chapter(bookId, it, it) }
        }

        override suspend fun getChapters(bookId: String, editionId: String): List<Chapter> =
            getChapters(bookId)

        override suspend fun getChapter(bookId: String, chapterPosition: Int): ChapterContent =
            content(bookId, chapter(bookId, chapterPosition, chapterPosition))

        override suspend fun getChapter(
            bookId: String,
            chapterPosition: Int,
            editionId: String
        ): ChapterContent = getChapter(bookId, chapterPosition)

        override suspend fun getIntroduction(bookId: String): List<IntroductionBlock> = emptyList()

        override suspend fun getVerse(bookId: String, chapterId: Long, verseStart: Int): Verse? = null

        override suspend fun getVersesCovering(bookId: String, chapterId: Long, verse: Int): List<Verse> =
            emptyList()
    }

    private fun viewModel(): ReaderViewModel = ReaderViewModel(
        FakeRepository(),
        FakeBookmarkRepository(),
        FakeBookNameRepository(names = mapOf("jakob" to "Genesis")),
        FakeReadingPreferencesRepository(),
        annotations = annotations
    )

    private val bookId = "jakob"

    /**
     * Subscribes to the event flow BEFORE the act under test: the shared
     * flow has no replay, so a late subscriber never sees an earlier
     * emission. Run [runCurrent] once, then act, then cancel the job.
     */
    private fun TestScope.collectEvents(
        viewModel: ReaderViewModel,
        received: MutableList<ReaderEvent>
    ) = launch {
        viewModel.events.collect { received += it }
    }

    private fun TestScope.load(viewModel: ReaderViewModel) {
        viewModel.load(bookId, 1)
        advanceUntilIdle()
    }

    @Test
    fun the_note_editor_opens_with_an_empty_draft_for_a_fresh_verse() = runTest(dispatcher.scheduler) {
        val viewModel = viewModel()
        load(viewModel)
        viewModel.loadNoteDraft(verseId = 1001L)
        advanceUntilIdle()

        val draft = viewModel.uiState.value.noteDraft
        assertNotNull(draft)
        assertEquals("", draft?.body)
        assertNull(draft?.noteId)
        assertEquals(1, draft?.chapterNumber)
        assertEquals(1, draft?.anchor?.verseStart)
    }

    @Test
    fun saving_a_note_persists_it_and_the_reader_observes_the_note_id() = runTest(dispatcher.scheduler) {
        val viewModel = viewModel()
        load(viewModel)
        viewModel.loadNoteDraft(1001L)
        advanceUntilIdle()

        val received = mutableListOf<ReaderEvent>()
        val collector = collectEvents(viewModel, received)
        runCurrent()
        viewModel.saveNoteDraft(" God so loved ")
        advanceUntilIdle()
        runCurrent()
        collector.cancel()

        val saved = annotations.notes.value.values.single()
        assertEquals("God so loved", saved.body)
        assertEquals(1, saved.chapterNumber)
        // The reader observation maps the persisted note back to the row id.
        assertEquals(setOf(1001L), viewModel.uiState.value.notedVerseIds)
        // The editor is closed by the screen on save (no draft refresh), so
        // the confirmation event is the only UI signal.
        assertTrue(received.single() is ReaderEvent.NoteSaved)
    }

    @Test
    fun deleting_a_note_tombstones_it_and_undo_restores_the_body() = runTest(dispatcher.scheduler) {
        val viewModel = viewModel()
        load(viewModel)
        viewModel.loadNoteDraft(1001L)
        advanceUntilIdle()
        viewModel.saveNoteDraft("Beloved")
        // The screen closes the editor on save; reopening resolves the
        // persisted row (and its id), which is what Delete operates on.
        viewModel.loadNoteDraft(1001L)
        advanceUntilIdle()

        val received = mutableListOf<ReaderEvent>()
        val collector = collectEvents(viewModel, received)
        runCurrent()
        viewModel.deleteNoteDraft()
        advanceUntilIdle()
        runCurrent()
        collector.cancel()

        // Tombstoned: the reader stops showing the note, the row survives.
        assertTrue(viewModel.uiState.value.notedVerseIds.isEmpty())
        val tombstoned = annotations.notes.value.values.single()
        assertNotNull(tombstoned.deletedAt)
        assertNull(viewModel.uiState.value.noteDraft)

        val deleted = received.single() as ReaderEvent.NoteDeleted
        assertEquals("Beloved", deleted.body)
        assertEquals(1, deleted.anchor.verseStart)

        viewModel.undoNoteDelete(deleted)
        advanceUntilIdle()
        val restored = annotations.notes.value.values.single { it.id == tombstoned.id }
        assertNull(restored.deletedAt)
        assertEquals("Beloved", restored.body)
        assertEquals(setOf(1001L), viewModel.uiState.value.notedVerseIds)
    }

    @Test
    fun highlights_map_to_verse_rows_and_removal_is_undoable() = runTest(dispatcher.scheduler) {
        val viewModel = viewModel()
        load(viewModel)

        val received = mutableListOf<ReaderEvent>()
        val collector = collectEvents(viewModel, received)
        runCurrent()
        viewModel.setHighlightFor(1002L, color = 3)
        advanceUntilIdle()
        assertEquals(mapOf(1002L to 3), viewModel.uiState.value.highlightedVerseColors)

        // Recolouring the same verse keeps one row.
        viewModel.setHighlightFor(1002L, color = 4)
        advanceUntilIdle()
        assertEquals(mapOf(1002L to 4), viewModel.uiState.value.highlightedVerseColors)

        viewModel.removeHighlightFor(1002L)
        advanceUntilIdle()
        runCurrent()
        collector.cancel()
        assertTrue(viewModel.uiState.value.highlightedVerseColors.isEmpty())

        val removed = received.single() as ReaderEvent.HighlightRemoved
        assertEquals(4, removed.previousColor)
        assertEquals(2, removed.anchor.verseStart)

        viewModel.undoHighlightRemove(removed)
        advanceUntilIdle()
        assertEquals(mapOf(1002L to 4), viewModel.uiState.value.highlightedVerseColors)
    }

    @Test
    fun tags_attach_once_the_note_row_exists() = runTest(dispatcher.scheduler) {
        val viewModel = viewModel()
        load(viewModel)
        viewModel.loadNoteDraft(1001L)
        advanceUntilIdle()

        // No note row yet: tags cannot attach (they join notes).
        viewModel.createNoteDraftTag("Saints")
        advanceUntilIdle()
        assertTrue(viewModel.uiState.value.noteDraft?.tags.orEmpty().isEmpty())

        // In the real flow the screen closes the editor on save; reopening
        // the editor resolves the persisted row and tags become attachable.
        viewModel.saveNoteDraft("Beloved")
        viewModel.loadNoteDraft(1001L)
        advanceUntilIdle()
        viewModel.createNoteDraftTag("Saints")
        advanceUntilIdle()
        var draft = viewModel.uiState.value.noteDraft
        assertEquals(listOf("Saints"), draft?.tags?.filter { it.attached }?.map { it.name })

        viewModel.toggleNoteDraftTag(draft?.tags?.single { it.attached }?.id ?: "")
        advanceUntilIdle()
        draft = viewModel.uiState.value.noteDraft
        assertTrue(draft?.tags?.none { it.attached } == true)
    }

    @Test
    fun a_highlight_in_a_later_passage_chapter_maps_to_its_row() = runTest(dispatcher.scheduler) {
        val viewModel = viewModel()
        // Cross-chapter passage: only chapter 1's rows live in `verses`;
        // chapter 2's rows resolve through passageChapters (the same rule
        // the bookmark observation follows).
        viewModel.load(
            bookId,
            1,
            passages = listOf(
                ReaderPassageSpec(chapterPosition = 1, verseStart = 3, verseEnd = 3),
                ReaderPassageSpec(chapterPosition = 2, verseStart = 2, verseEnd = 2)
            )
        )
        advanceUntilIdle()

        // Chapter 2's verse 2 row id = 2 * 1000 + 2.
        viewModel.setHighlightFor(2002L, color = 2)
        advanceUntilIdle()
        assertEquals(mapOf(2002L to 2), viewModel.uiState.value.highlightedVerseColors)

        viewModel.loadNoteDraft(2002L)
        advanceUntilIdle()
        val draft = viewModel.uiState.value.noteDraft
        assertNotNull(draft)
        assertEquals(2, draft?.anchor?.chapterPosition)
        viewModel.saveNoteDraft("Across chapters")
        advanceUntilIdle()
        assertEquals(setOf(2002L), viewModel.uiState.value.notedVerseIds)
    }

    @Test
    fun a_new_chapter_load_clears_the_note_draft_and_the_observed_state() = runTest(dispatcher.scheduler) {
        val viewModel = viewModel()
        load(viewModel)
        viewModel.loadNoteDraft(1001L)
        advanceUntilIdle()
        viewModel.saveNoteDraft("Beloved")
        advanceUntilIdle()

        viewModel.load(bookId, 2)
        advanceUntilIdle()
        runCurrent()

        assertNull(viewModel.uiState.value.noteDraft)
        assertTrue(viewModel.uiState.value.notedVerseIds.isEmpty())
        assertTrue(viewModel.uiState.value.highlightedVerseColors.isEmpty())
    }
}
