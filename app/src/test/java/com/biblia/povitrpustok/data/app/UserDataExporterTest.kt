package com.biblia.povitrpustok.data.app

import androidx.test.platform.app.InstrumentationRegistry
import com.biblia.povitrpustok.domain.model.VerseAnchor
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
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
 * S1-11/S1-13 core: the export/import round trip and the merge rules.
 *
 * The export carries anchors and tombstones only — no corpus row ids — so
 * a wiped-and-restored database (and a renumbered corpus) accept it. The
 * merge is newer-wins by `updatedAt`, and the whole merge is one
 * transaction.
 */
@RunWith(RobolectricTestRunner::class)
class UserDataExporterTest {

    private lateinit var context: android.content.Context
    private lateinit var database: AppDatabase
    private lateinit var exporter: UserDataExporter
    private lateinit var repository: AnnotationRepositoryImpl

    private val bookmarkAnchor = VerseAnchor(bookId = "jakob", chapterPosition = 3, verseStart = 16)
    private val noteAnchor = VerseAnchor(bookId = "jakob", chapterPosition = 3, verseStart = 17)
    private val highlightAnchor = VerseAnchor(bookId = "jakob", chapterPosition = 4, verseStart = 1)

    @Before
    fun setUp() {
        context = InstrumentationRegistry.getInstrumentation().targetContext
        context.deleteDatabase(AppDatabase.DATABASE_NAME)
        database = AppDatabase.create(context)
        exporter = UserDataExporter(database)
        repository = AnnotationRepositoryImpl(database)
    }

    @After
    fun tearDown() {
        database.close()
        context.deleteDatabase(AppDatabase.DATABASE_NAME)
    }

    private suspend fun seedAll() {
        database.bookmarkDao().insert(
            BookmarkEntity(
                id = "bookmark-1",
                bookId = "jakob",
                chapterPosition = 3,
                verseStart = 16,
                verseEnd = 16,
                startOffset = 0,
                endOffset = 0,
                chapterNumber = 3,
                createdAt = 100,
                updatedAt = 100,
                deletedAt = null
            )
        )
        database.noteDao().insert(
            NoteEntity(
                id = "note-1",
                bookId = "jakob",
                chapterPosition = 3,
                verseStart = 17,
                verseEnd = 17,
                startOffset = 0,
                endOffset = 0,
                chapterNumber = 3,
                body = "Beloved",
                createdAt = 200,
                updatedAt = 200,
                deletedAt = null
            )
        )
        database.noteDao().insert(
            NoteEntity(
                id = "note-tombstone",
                bookId = "jakob",
                chapterPosition = 4,
                verseStart = 2,
                verseEnd = 2,
                startOffset = 0,
                endOffset = 0,
                chapterNumber = 4,
                body = "removed",
                createdAt = 210,
                updatedAt = 260,
                deletedAt = 260
            )
        )
        database.highlightDao().insert(
            HighlightEntity(
                id = "highlight-1",
                bookId = "jakob",
                chapterPosition = 4,
                verseStart = 1,
                verseEnd = 1,
                startOffset = 3,
                endOffset = 9,
                chapterNumber = 4,
                color = 2,
                createdAt = 300,
                updatedAt = 310,
                deletedAt = null
            )
        )
        database.tagDao().insert(
            TagEntity(id = "tag-1", name = "Saints", createdAt = 400, updatedAt = 400, deletedAt = null)
        )
        database.tagDao().insert(
            TagEntity(id = "tag-tombstone", name = "Old", createdAt = 410, updatedAt = 460, deletedAt = 460)
        )
        database.tagDao().attachTag(NoteTagEntity(noteId = "note-1", tagId = "tag-1", createdAt = 500))
        database.tagDao().attachTag(
            NoteTagEntity(noteId = "note-tombstone", tagId = "tag-tombstone", createdAt = 510)
        )
        database.readingStateDao().upsert(
            ReadingStateEntity(bookId = "jakob", chapterPosition = 9, updatedAt = 600)
        )
    }

    private suspend fun exportToBytes(): ByteArray {
        val output = ByteArrayOutputStream()
        exporter.export(output)
        return output.toByteArray()
    }

    private suspend fun wipeAndReopen() {
        database.close()
        context.deleteDatabase(AppDatabase.DATABASE_NAME)
        database = AppDatabase.create(context)
        exporter = UserDataExporter(database)
        repository = AnnotationRepositoryImpl(database)
    }

    @Test
    fun export_then_wipe_then_import_round_trips_every_row_and_anchor() = runTest {
        seedAll()
        val bytes = exportToBytes()
        wipeAndReopen()

        val result = exporter.import(ByteArrayInputStream(bytes))

        assertEquals(7, result.rowsInserted) // bookmark + 2 notes + highlight + 2 tags + reading state
        assertEquals(0, result.rowsUpdated)
        assertEquals(0, result.skippedDuplicates)
        assertEquals(2, result.joinsOffered)
        assertEquals(2, result.joinsApplied)

        // Bookmarks keep the exact anchor columns — no corpus row id anywhere.
        val bookmark = database.bookmarkDao().getAllForExport().single()
        assertEquals("bookmark-1", bookmark.id)
        assertEquals(3, bookmark.chapterPosition)
        assertEquals(16, bookmark.verseStart)
        assertEquals(16, bookmark.verseEnd)
        assertEquals(3, bookmark.chapterNumber)

        // Notes keep bodies, tombstones, and even non-zero offsets.
        val notes = database.noteDao().getAllForExport().sortedBy { it.createdAt }
        assertEquals(2, notes.size)
        assertEquals("Beloved", notes[0].body)
        assertNull(notes[0].deletedAt)
        assertEquals(17, notes[0].verseStart)
        assertNotNull(notes[1].deletedAt)
        assertEquals(260L, notes[1].deletedAt)

        val highlight = database.highlightDao().getAllForExport().single()
        assertEquals(2, highlight.color)
        assertEquals(3, highlight.startOffset)
        assertEquals(9, highlight.endOffset)

        val tags = database.tagDao().getAllForExport().sortedBy { it.createdAt }
        assertEquals("Saints", tags[0].name)
        assertNull(tags[0].deletedAt)
        assertEquals(460L, tags[1].deletedAt)

        assertEquals(2, database.tagDao().getAllJoinsForExport().size)
        val readingState = database.readingStateDao().get()
        assertEquals("jakob", readingState?.bookId)
        assertEquals(9, readingState?.chapterPosition)
        assertEquals(600L, readingState?.updatedAt)
    }

    @Test
    fun import_merges_by_newer_updated_at_and_lets_tombstones_win() = runTest {
        // Local rows are OLDER than the file's, so the file wins everywhere.
        seedAll()
        val localExport = exportToBytes()

        // An older snapshot of the same data living on a "second device":
        // note-1 carries an older body edit, highlight-1 an older colour,
        // tag-1 an older rename, reading state an older position. The file
        // (newer timestamps) must win all four.
        wipeAndReopen()
        database.noteDao().insert(
            NoteEntity(
                id = "note-1",
                bookId = "jakob",
                chapterPosition = 3,
                verseStart = 17,
                verseEnd = 17,
                startOffset = 0,
                endOffset = 0,
                chapterNumber = 3,
                body = "older local body",
                createdAt = 200,
                updatedAt = 150,
                deletedAt = null
            )
        )
        database.highlightDao().insert(
            HighlightEntity(
                id = "highlight-1",
                bookId = "jakob",
                chapterPosition = 4,
                verseStart = 1,
                verseEnd = 1,
                startOffset = 3,
                endOffset = 9,
                chapterNumber = 4,
                color = 1,
                createdAt = 300,
                updatedAt = 150,
                deletedAt = null
            )
        )
        database.tagDao().insert(
            TagEntity(id = "tag-1", name = "Saints", createdAt = 400, updatedAt = 150, deletedAt = null)
        )
        database.readingStateDao().upsert(
            ReadingStateEntity(bookId = "jakob", chapterPosition = 5, updatedAt = 590)
        )

        val result = exporter.import(ByteArrayInputStream(localExport))

        // note-1, highlight-1, tag-1 update locally; the reading state is
        // newer in the file (600 > 590) so it updates; note-tombstone,
        // tag-tombstone and bookmark-1 are inserted fresh (no local row).
        assertEquals(4, result.rowsUpdated)
        assertEquals(3, result.rowsInserted)
        assertEquals(0, result.skippedDuplicates)

        assertEquals("Beloved", database.noteDao().getAllForExport().single { it.id == "note-1" }.body)
        assertEquals(2, database.highlightDao().getAllForExport().single { it.id == "highlight-1" }.color)
        assertEquals("Saints", database.tagDao().getAllForExport().single { it.id == "tag-1" }.name)
        assertEquals(9, database.readingStateDao().get()?.chapterPosition)
    }

    @Test
    fun import_keeps_the_local_row_when_it_is_newer() = runTest {
        seedAll()
        val localExport = exportToBytes()
        wipeAndReopen()

        // The local note-1 was edited AFTER the export: it must survive an
        // import of the older file untouched, and the file's row counts as
        // a skipped duplicate (same UUID, equal-or-older row locally).
        database.noteDao().insert(
            NoteEntity(
                id = "note-1",
                bookId = "jakob",
                chapterPosition = 3,
                verseStart = 17,
                verseEnd = 17,
                startOffset = 0,
                endOffset = 0,
                chapterNumber = 3,
                body = "newer local body",
                createdAt = 200,
                updatedAt = 999,
                deletedAt = null
            )
        )

        val result = exporter.import(ByteArrayInputStream(localExport))

        assertEquals("newer local body", database.noteDao().getAllForExport().single { it.id == "note-1" }.body)
        assertEquals(1, result.skippedDuplicates)
        assertEquals(6, result.rowsInserted)
        assertEquals(0, result.rowsUpdated)
    }

    @Test
    fun import_leaves_rows_with_equal_updated_at_untouched() = runTest {
        // Pins the strict `<` in every importUpdate: an equal timestamp
        // means the local row is authoritative and nothing is rewritten.
        seedAll()
        val localExport = exportToBytes()
        wipeAndReopen()
        seedAll() // identical timestamps to the exported rows

        val result = exporter.import(ByteArrayInputStream(localExport))

        assertEquals(0, result.rowsInserted)
        assertEquals(0, result.rowsUpdated)
        assertEquals(7, result.skippedDuplicates) // 6 rows + the reading state, all equal
        val note = database.noteDao().getAllForExport().single { it.id == "note-1" }
        assertEquals("Beloved", note.body)
    }

    @Test
    fun an_empty_database_round_trips_to_an_empty_database() = runTest {
        val bytes = exportToBytes()
        wipeAndReopen()
        val result = exporter.import(ByteArrayInputStream(bytes))

        assertEquals(0, result.rowsInserted)
        assertEquals(0, result.rowsUpdated)
        assertEquals(0, result.skippedDuplicates)
        assertEquals(0, result.joinsOffered)
        assertEquals(0, result.joinsApplied)
        assertTrue(database.noteDao().getAllForExport().isEmpty())
        assertNull(database.readingStateDao().get())
    }

    @Test
    fun import_rejects_unknown_fields_wrong_format_and_future_versions() = runTest {
        seedAll()
        val valid = exportToBytes().decodeToString()

        val badDocuments = listOf(
            "{not json",
            valid.replace("\"format\":\"povitr-pustok-user-data\"", "\"format\":\"something-else\""),
            valid.replace("\"formatVersion\":1", "\"formatVersion\":99"),
            valid.replace("\"formatVersion\":1", "\"formatVersion\":0"),
            valid.replace("\"exportedAt\"", "\"exported_att\""),
            valid.replace("\"body\":\"Beloved\",", "\"body\":\"Beloved\",\"extra\":true,"),
            // A present field with the wrong type must fail under the same
            // UserDataImportException contract, not a raw Gson exception.
            valid.replace("\"updatedAt\":200", "\"updatedAt\":\"two hundred\""),
            valid.replace("\"formatVersion\":1", "\"formatVersion\":\"one\"")
        )
        val outcomes = badDocuments.map { document ->
            runCatching { exporter.import(ByteArrayInputStream(document.toByteArray())) }
        }
        val accepted = badDocuments.filterIndexed { index, _ -> outcomes[index].isSuccess }
        assertTrue(
            "these malformed documents were accepted: $accepted",
            accepted.isEmpty()
        )
        assertTrue(
            "every malformed document must fail closed with UserDataImportException",
            outcomes.all { (it.exceptionOrNull() as? UserDataImportException) != null }
        )
    }

    @Test
    fun import_drops_join_rows_whose_endpoints_are_missing() = runTest {
        // The file references a note that is not in it (the local database
        // is empty, so the endpoint cannot exist after the merge either).
        val document = """
            {"format":"povitr-pustok-user-data","formatVersion":1,"exportedAt":1,
             "readingState":null,"bookmarks":[],"notes":[],"highlights":[],"tags":[],
             "noteTags":[{"noteId":"ghost-note","tagId":"ghost-tag","createdAt":5}]}
        """.trimIndent().replace("\n", "")

        val result = exporter.import(ByteArrayInputStream(document.toByteArray()))

        assertEquals(1, result.joinsOffered)
        assertEquals(0, result.joinsApplied)
        assertTrue(database.tagDao().getAllJoinsForExport().isEmpty())
    }
}
