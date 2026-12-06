package com.biblia.povitrpustok.data.app

import androidx.test.platform.app.InstrumentationRegistry
import com.biblia.povitrpustok.domain.model.VerseAnchor
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * S1-11: verse notes, highlights and tags over the real (Robolectric)
 * database — the same wiring the app uses. The anchors are stable
 * identities; the corpus is never touched here.
 */
@RunWith(RobolectricTestRunner::class)
class AnnotationRepositoryImplTest {

    private val anchor = VerseAnchor(bookId = "jakob", chapterPosition = 3, verseStart = 16)
    private val otherAnchor = VerseAnchor(bookId = "jakob", chapterPosition = 3, verseStart = 17)

    private lateinit var database: AppDatabase
    private lateinit var repository: AnnotationRepositoryImpl

    @Before
    fun setUp() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        context.deleteDatabase(AppDatabase.DATABASE_NAME)
        database = AppDatabase.create(context)
        repository = AnnotationRepositoryImpl(database)
    }

    @After
    fun tearDown() {
        database.close()
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        context.deleteDatabase(AppDatabase.DATABASE_NAME)
    }

    @Test
    fun a_note_is_created_edited_in_place_and_tombstoned() = runTest {
        val saved = repository.saveNote(anchor, chapterNumber = 3, body = "God so loved")
        assertEquals(anchor, saved.anchor)
        assertTrue("the note id is an app-owned UUID", saved.id.isNotBlank())

        // Saving again edits the SAME row (one note per anchor).
        val edited = repository.saveNote(anchor, chapterNumber = 3, body = "For God so loved")
        assertEquals("editing must not duplicate the note", saved.id, edited.id)
        assertEquals("For God so loved", edited.body)
        assertEquals(1, repository.observeNotesForChapter("jakob", 3).first().size)

        val read = repository.noteFor(anchor)
        assertNotNull(read)
        assertEquals("For God so loved", read?.body)

        // Deleting tombstones: invisible to queries, row kept for export.
        repository.deleteNote(anchor)
        assertNull(repository.noteFor(anchor))
        assertTrue(repository.observeNotesForChapter("jakob", 3).first().isEmpty())
        assertEquals(1, database.noteDao().getAllForExport().size)
        assertNotNull(database.noteDao().getAllForExport().single().deletedAt)
    }

    @Test
    fun saving_a_note_again_after_deleting_resurrects_the_row() = runTest {
        // F1-08 blocker regression: delete then re-save on the same anchor
        // — the tombstoned row still occupies the unique anchor index, so
        // the save must resurrect it instead of NPE-ing on the race path.
        val original = repository.saveNote(anchor, 3, "first words")
        repository.deleteNote(anchor)
        assertNull(repository.noteFor(anchor))

        val saved = repository.saveNote(anchor, 3, "second words")
        assertEquals("resurrection keeps the row identity", original.id, saved.id)
        assertNull(saved.deletedAt)
        assertEquals("second words", saved.body)
        assertNotNull(repository.noteFor(anchor))
        assertEquals(1, repository.observeNotesForChapter("jakob", 3).first().size)
    }

    @Test
    fun an_empty_note_body_is_rejected() = runTest {
        val failures = listOf("", "   ").mapNotNull { body ->
            runCatching { repository.saveNote(anchor, 3, body) }.exceptionOrNull()
        }
        assertTrue(
            "blank bodies must be rejected at the repository boundary",
            failures.size == 2 && failures.all { it is IllegalArgumentException }
        )
    }

    @Test
    fun a_highlight_is_recoloured_in_place_and_tombstoned() = runTest {
        val created = repository.setHighlight(anchor, chapterNumber = 3, color = 1)
        assertEquals(1, created.color)

        // Recolouring updates the SAME row (one highlight per anchor).
        val recoloured = repository.setHighlight(anchor, chapterNumber = 3, color = 2)
        assertEquals("recolouring must not duplicate the highlight", created.id, recoloured.id)
        assertEquals(2, recoloured.color)
        assertEquals(2, repository.highlightFor(anchor)?.color)

        repository.removeHighlight(anchor)
        assertNull(repository.highlightFor(anchor))

        // Re-highlighting resurrects the tombstoned row instead of
        // minting a second identity for the same anchor.
        val again = repository.setHighlight(anchor, chapterNumber = 3, color = 2)
        assertEquals("resurrection keeps the row identity", created.id, again.id)
        assertNull(again.deletedAt)
    }

    @Test
    fun tags_are_case_insensitive_deduplicated_and_soft_deleted() = runTest {
        val created = repository.createTag("Saints")
        assertNotNull(created)
        assertNull(
            "an active duplicate name is rejected case-insensitively",
            repository.createTag("SAINTS")
        )
        assertEquals(listOf("Saints"), repository.observeTags().first().map { it.name })

        repository.deleteTag(created?.id ?: "")
        assertTrue(repository.observeTags().first().isEmpty())

        // Recreating the name resurrects the tombstoned row: same id.
        val resurrected = repository.createTag("saints")
        assertNotNull(resurrected)
        assertEquals(created?.id, resurrected?.id)
        assertEquals(1, repository.observeTags().first().size)
    }

    @Test
    fun a_blank_tag_name_is_rejected() = runTest {
        val failures = listOf("", "  ").mapNotNull { name ->
            runCatching { repository.createTag(name) }.exceptionOrNull()
        }
        assertTrue(
            "blank names must be rejected at the repository boundary",
            failures.size == 2 && failures.all { it is IllegalArgumentException }
        )
    }

    @Test
    fun tags_for_a_note_exclude_tombstoned_tags() = runTest {
        val note = repository.saveNote(anchor, 3, "Tagged")
        val saints = repository.createTag("Saints")!!
        val old = repository.createTag("Old")!!
        repository.attachTag(note.id, saints.id)
        repository.attachTag(note.id, old.id)

        repository.deleteTag(old.id)
        assertEquals(
            "a tombstoned tag disappears from the note's tag list",
            listOf("Saints"),
            repository.tagsForNote(note.id).map { it.name }
        )
        // The join row survives for the export graph.
        assertEquals(2, database.tagDao().getAllJoinsForExport().size)
    }

    @Test
    fun attaching_or_detaching_a_ghost_id_is_a_domain_error() = runTest {
        val note = repository.saveNote(anchor, 3, "Tagged")
        val failures = listOf(
            runCatching { repository.attachTag("ghost-note", "ghost-tag") },
            runCatching { repository.detachTag("ghost-note", "ghost-tag") },
            runCatching { repository.attachTag(note.id, "ghost-tag") }
        ).mapNotNull { it.exceptionOrNull() }
        assertTrue(
            "ghost ids must be rejected as domain errors, not raw FK exceptions",
            failures.size == 3 && failures.all { it is IllegalArgumentException }
        )
    }

    @Test
    fun tags_join_to_notes_and_survive_a_note_tombstone() = runTest {
        val note = repository.saveNote(anchor, 3, "Beloved")
        val otherNote = repository.saveNote(otherAnchor, 3, "Loved")
        val saints = repository.createTag("Saints")!!
        val apostles = repository.createTag("Apostles")!!

        repository.attachTag(noteId = note.id, tagId = saints.id)
        repository.attachTag(noteId = note.id, tagId = apostles.id)
        assertEquals(
            listOf("Apostles", "Saints"),
            repository.tagsForNote(note.id).map { it.name }
        )
        assertEquals(emptyList<String>(), repository.tagsForNote(otherNote.id).map { it.name })

        repository.detachTag(noteId = note.id, tagId = apostles.id)
        assertEquals(listOf("Saints"), repository.tagsForNote(note.id).map { it.name })

        // A tombstoned note keeps its join rows (the export/merge format
        // reads the full graph); only ACTIVE-note queries hide them.
        repository.deleteNote(anchor)
        assertEquals(listOf("Loved"), repository.observeNotes().first().map { it.body })
        assertEquals(listOf("Saints"), repository.tagsForNote(note.id).map { it.name })
        assertEquals(1, database.tagDao().getAllJoinsForExport().size)
    }
}
