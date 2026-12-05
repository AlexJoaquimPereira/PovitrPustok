package com.biblia.povitrpustok.feature.reader

import com.biblia.povitrpustok.core.result.BibleBookNotFoundException
import com.biblia.povitrpustok.core.result.BibleChapterNotFoundException
import com.biblia.povitrpustok.domain.model.BibleBook
import com.biblia.povitrpustok.domain.model.BibleCatalog
import com.biblia.povitrpustok.domain.model.BibleEditions
import com.biblia.povitrpustok.domain.model.Chapter
import com.biblia.povitrpustok.domain.model.ChapterContent
import com.biblia.povitrpustok.domain.model.CrossReference
import com.biblia.povitrpustok.domain.model.CrossReferenceSource
import com.biblia.povitrpustok.domain.model.Heading
import com.biblia.povitrpustok.domain.model.IntroductionBlock
import com.biblia.povitrpustok.domain.model.Verse
import com.biblia.povitrpustok.domain.model.VerseAnchor
import com.biblia.povitrpustok.domain.repository.BibleRepository
import com.biblia.povitrpustok.testutil.FakeBookNameRepository
import com.biblia.povitrpustok.testutil.FakeCrossReferenceRepository
import com.biblia.povitrpustok.testutil.FakeReadingPreferencesRepository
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
 * Related-verses panel tests (S1-09): the ViewModel's cross-reference query,
 * edition-aware labels and the returning-entry guard that keeps a popped-back
 * reader's state instead of reloading it. Pure JVM with fakes.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ReaderRelatedVersesTest {

    private val dispatcher = StandardTestDispatcher()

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

    private class FakeRepository(
        private val chapterLists: Map<String, List<Chapter>>,
        private val contents: Map<String, Map<Int, ChapterContent>>
    ) : BibleRepository {
        var chapterLoads: Int = 0
            private set
        var failure: Exception? = null

        override suspend fun getBook(bookId: String): BibleBook =
            BibleCatalog.byId(bookId) ?: throw BibleBookNotFoundException(bookId)

        override suspend fun getBook(bookId: String, editionId: String): BibleBook =
            getBook(bookId)

        override suspend fun getChapters(bookId: String): List<Chapter> =
            chapterLists[bookId] ?: emptyList()

        override suspend fun getChapters(bookId: String, editionId: String): List<Chapter> =
            getChapters(bookId)

        override suspend fun getChapter(bookId: String, chapterPosition: Int): ChapterContent {
            chapterLoads++
            failure?.let { throw it }
            return contents[bookId]?.get(chapterPosition)
                ?: throw BibleChapterNotFoundException(bookId, chapterPosition)
        }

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

    private fun viewModel(
        repository: FakeRepository,
        crossReferences: FakeCrossReferenceRepository
    ): ReaderViewModel = ReaderViewModel(
        repository,
        FakeBookmarkRepository(),
        FakeBookNameRepository(names = mapOf("Izaias" to "Isaiah", "korintkarant1" to "1 Corinthians")),
        FakeReadingPreferencesRepository(),
        crossReferences
    )

    private fun ref(
        votes: Int,
        targetBook: String,
        targetPosition: Int,
        targetChapterNumber: Int,
        verseStart: Int,
        verseEnd: Int
    ) = CrossReference(
        votes = votes,
        source = CrossReferenceSource.OPENBIBLE,
        osisTarget = "Isa.$targetChapterNumber.$verseStart",
        segments = listOf(
            VerseAnchor(
                bookId = targetBook,
                chapterPosition = targetPosition,
                verseStart = verseStart,
                verseEnd = verseEnd
            )
        ),
        chapterNumbers = listOf(targetChapterNumber)
    )

    @Test
    fun related_verses_carry_edition_aware_labels_and_testament_flags() = runTest(dispatcher.scheduler) {
        val bookId = "jakob"
        val ch1 = chapter(bookId, 1, 1)
        val repository = FakeRepository(
            chapterLists = mapOf(bookId to listOf(ch1)),
            contents = mapOf(bookId to mapOf(1 to content(bookId, ch1)))
        )
        val crossReferences = FakeCrossReferenceRepository(
            refs = listOf(
                ref(30, "Izaias", 29, 45, 18, 20),      // OT target from an NT verse
                ref(10, "korintkarant1", 13, 2, 14, 14) // NT target, same testament
            )
        )
        val viewModel = viewModel(repository, crossReferences)
        viewModel.load(bookId, 1)
        advanceUntilIdle()

        viewModel.loadRelated(viewModel.uiState.value.verses.first())
        advanceUntilIdle()

        val related = viewModel.uiState.value.relatedVerses
        assertEquals(2, related?.size)
        assertEquals("Isaiah 45:18-20", related!![0].display)
        assertTrue(related[0].crossTestament)
        assertEquals("1 Corinthians 2:14", related[1].display)
        assertFalse(related[1].crossTestament)
        assertEquals(30, related[0].reference.votes)
    }

    @Test
    fun related_verses_query_the_loaded_edition_with_the_full_verse_range() = runTest(dispatcher.scheduler) {
        val bookId = "jakob"
        val ch1 = chapter(bookId, 1, 1)
        val repository = FakeRepository(
            chapterLists = mapOf(bookId to listOf(ch1)),
            contents = mapOf(bookId to mapOf(1 to content(bookId, ch1)))
        )
        val crossReferences = FakeCrossReferenceRepository()
        val viewModel = viewModel(repository, crossReferences)
        viewModel.load(bookId, 1, editionId = BibleEditions.WEBC_ID)
        advanceUntilIdle()

        val loaded = viewModel.uiState.value
        assertTrue(
            "expected a loaded chapter, got error=${loaded.loadError} " +
                "verses=${loaded.verses.size} chapter=${loaded.chapter}",
            loaded.verses.isNotEmpty()
        )
        // The selected verse covers 2-3 (the loaded chapter's own verse rows).
        val selected = loaded.verses[1]
        viewModel.loadRelated(selected)
        advanceUntilIdle()

        assertEquals(VerseAnchor(bookId, 1, 2, 2), crossReferences.lastAnchor)
        assertEquals(BibleEditions.WEBC_ID, crossReferences.lastEditionId)
    }

    @Test
    fun a_verse_without_references_surfaces_the_empty_panel() = runTest(dispatcher.scheduler) {
        val bookId = "jakob"
        val ch1 = chapter(bookId, 1, 1)
        val repository = FakeRepository(
            chapterLists = mapOf(bookId to listOf(ch1)),
            contents = mapOf(bookId to mapOf(1 to content(bookId, ch1)))
        )
        val viewModel = viewModel(repository, FakeCrossReferenceRepository())
        viewModel.load(bookId, 1)
        advanceUntilIdle()

        viewModel.loadRelated(viewModel.uiState.value.verses.first())
        advanceUntilIdle()

        val related = viewModel.uiState.value.relatedVerses
        assertEquals(emptyList<RelatedVerseUi>(), related)
    }

    @Test
    fun returning_to_an_identical_request_keeps_selection_without_reloading() = runTest(dispatcher.scheduler) {
        val bookId = "jakob"
        val ch1 = chapter(bookId, 1, 1)
        val repository = FakeRepository(
            chapterLists = mapOf(bookId to listOf(ch1)),
            contents = mapOf(bookId to mapOf(1 to content(bookId, ch1)))
        )
        val viewModel = viewModel(repository, FakeCrossReferenceRepository())
        viewModel.load(bookId, 1, targetVerseNumber = 2)
        advanceUntilIdle()
        viewModel.onTargetApplied()
        val selected = viewModel.uiState.value.selectedVerseId
        val loadedChapters = repository.chapterLoads

        // Popping back to this entry re-runs the load with the same args.
        viewModel.load(bookId, 1, targetVerseNumber = 2)
        runCurrent()

        val state = viewModel.uiState.value
        assertFalse("no loading flash on return", state.isLoading)
        assertEquals("selection survives the round trip", selected, state.selectedVerseId)
        assertEquals("the chapter was not reloaded", loadedChapters, repository.chapterLoads)
    }

    @Test
    fun an_errored_identical_request_still_reloads() = runTest(dispatcher.scheduler) {
        // The returning-entry guard skips only an error-free loaded state:
        // an identical request after a failure must re-run (retry).
        val bookId = "jakob"
        val ch1 = chapter(bookId, 1, 1)
        val repository = FakeRepository(
            chapterLists = mapOf(bookId to listOf(ch1)),
            contents = mapOf(bookId to mapOf(1 to content(bookId, ch1)))
        )
        val viewModel = viewModel(repository, FakeCrossReferenceRepository())
        repository.failure = RuntimeException("transient")
        viewModel.load(bookId, 1)
        advanceUntilIdle()
        assertEquals(ReaderLoadError.UNKNOWN, viewModel.uiState.value.loadError)

        repository.failure = null
        val before = repository.chapterLoads
        viewModel.load(bookId, 1)
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertNull("retry must clear the error", state.loadError)
        assertFalse(state.isLoading)
        assertTrue("an errored identical request must reload", repository.chapterLoads > before)
    }

    @Test
    fun a_different_request_still_reloads() = runTest(dispatcher.scheduler) {
        val bookId = "jakob"
        val ch1 = chapter(bookId, 1, 1)
        val ch2 = chapter(bookId, 2, 2)
        val repository = FakeRepository(
            chapterLists = mapOf(bookId to listOf(ch1, ch2)),
            contents = mapOf(
                bookId to mapOf(
                    1 to content(bookId, ch1),
                    2 to content(bookId, ch2)
                )
            )
        )
        val viewModel = viewModel(repository, FakeCrossReferenceRepository())
        viewModel.load(bookId, 1)
        advanceUntilIdle()
        val loadedChapters = repository.chapterLoads

        viewModel.load(bookId, 2)
        advanceUntilIdle()

        assertEquals(ch2, viewModel.uiState.value.chapter)
        assertTrue("a different chapter must reload", repository.chapterLoads > loadedChapters)
    }

    @Test
    fun a_new_load_resets_related_verses() = runTest(dispatcher.scheduler) {
        val bookId = "jakob"
        val ch1 = chapter(bookId, 1, 1)
        val ch2 = chapter(bookId, 2, 2)
        val repository = FakeRepository(
            chapterLists = mapOf(bookId to listOf(ch1, ch2)),
            contents = mapOf(
                bookId to mapOf(
                    1 to content(bookId, ch1),
                    2 to content(bookId, ch2)
                )
            )
        )
        val crossReferences = FakeCrossReferenceRepository(
            refs = listOf(ref(30, "Izaias", 29, 45, 18, 20))
        )
        val viewModel = viewModel(repository, crossReferences)
        viewModel.load(bookId, 1)
        advanceUntilIdle()
        viewModel.loadRelated(viewModel.uiState.value.verses.first())
        advanceUntilIdle()
        assertEquals(1, viewModel.uiState.value.relatedVerses?.size)

        viewModel.load(bookId, 2)
        advanceUntilIdle()

        assertNull("stale panel rows must not survive a chapter change", viewModel.uiState.value.relatedVerses)
    }
}
