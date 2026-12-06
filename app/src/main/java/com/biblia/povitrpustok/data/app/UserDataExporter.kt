package com.biblia.povitrpustok.data.app

import androidx.room.withTransaction
import com.biblia.povitrpustok.domain.model.VerseAnchor
import com.google.gson.Gson
import com.google.gson.GsonBuilder
import com.google.gson.JsonElement
import com.google.gson.JsonNull
import com.google.gson.JsonObject
import com.google.gson.JsonParseException
import com.google.gson.JsonParser
import com.google.gson.Strictness
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import java.io.IOException
import java.io.InputStream
import java.io.InputStreamReader
import java.io.OutputStream
import java.io.OutputStreamWriter
import java.io.Reader
import java.nio.charset.StandardCharsets
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Exports and re-imports all user-owned data as a single versioned JSON
 * document (S1-11 / S1-13 core, the export-first rule from F1-08).
 *
 * Format (`format = "povitr-pustok-user-data"`), version 1: the reading
 * state, bookmarks, notes, highlights, tags and the note↔tag join. Every
 * row carries its stable identity — the [VerseAnchor] columns or the
 * app-owned UUID — never a corpus row id, so a renumbered corpus and a
 * wiped-and-restored database both keep working. Tombstones (`deletedAt`)
 * travel in the file.
 *
 * Import is a **newer-wins merge** by `updatedAt`, local-only (no sync, no
 * accounts): rows keyed by UUID are inserted when absent, and when both
 * sides exist the higher `updatedAt` wins (a tombstone therefore beats an
 * older edit). A fresh UUID whose anchor a local row already owns keeps
 * the local row and is reported as an anchor collision — never silently
 * merged. Join rows are inserted only when both endpoints exist after the
 * merge. The whole merge runs in one transaction: either the file applies
 * or the database is untouched.
 *
 * Parsing is deliberately strict and fail-closed, mirroring
 * [com.biblia.povitrpustok.core.pack.ContentPackManifestParser]: unknown
 * top-level or row fields are rejected, so a typo cannot silently drop
 * data; unknown format versions are rejected rather than guessed at.
 */
@Singleton
class UserDataExporter @Inject constructor(
    private val database: AppDatabase
) {

    private val bookmarkDao = database.bookmarkDao()
    private val readingStateDao = database.readingStateDao()
    private val noteDao = database.noteDao()
    private val highlightDao = database.highlightDao()
    private val tagDao = database.tagDao()
    private val gson = GsonBuilder().serializeNulls().create()

    /**
     * Writes every user-owned row, tombstones included, as UTF-8 JSON.
     * [output] is not closed by this call; IO errors propagate to the
     * caller (the UI decides how to present them).
     */
    suspend fun export(output: OutputStream) = withContext(Dispatchers.IO) {
        val payload = ExportPayload(
            format = FORMAT,
            formatVersion = FORMAT_VERSION,
            exportedAt = System.currentTimeMillis(),
            readingState = readingStateDao.get()?.let {
                ReadingStateRow(
                    bookId = it.bookId,
                    chapterPosition = it.chapterPosition,
                    updatedAt = it.updatedAt
                )
            },
            bookmarks = bookmarkDao.getAllForExport().map { it.toBookmarkRow() },
            notes = noteDao.getAllForExport().map { it.toNoteRow() },
            highlights = highlightDao.getAllForExport().map { it.toHighlightRow() },
            tags = tagDao.getAllForExport().map { it.toTagRow() },
            noteTags = tagDao.getAllJoinsForExport().map {
                NoteTagRow(
                    noteId = it.noteId,
                    tagId = it.tagId,
                    createdAt = it.createdAt
                )
            }
        )
        val writer = OutputStreamWriter(output, StandardCharsets.UTF_8)
        gson.toJson(payload, writer)
        writer.flush()
    }

    /**
     * Merges the document from [input] into the database (newer wins).
     * Returns per-section counts of what was inserted and what updated an
     * existing row. Rows whose UUID already exists with an equal-or-newer
     * `updatedAt` are left untouched ([ImportResult.skippedDuplicates]);
     * a fresh UUID whose anchor a local row already owns is an
     * [ImportResult.anchorCollisions] — the imported row is discarded, not
     * merged into the local one.
     */
    suspend fun import(input: InputStream): ImportResult = withContext(Dispatchers.IO) {
        val payload = readPayload(input.reader(StandardCharsets.UTF_8))
        database.withTransaction {
            merge(payload)
        }
    }

    private suspend fun merge(payload: ExportPayload): ImportResult {
        var rowsInserted = 0
        var rowsUpdated = 0
        var skippedDuplicates = 0
        var anchorCollisions = 0

        // Reading state: single row, newer wins.
        payload.readingState?.let { imported ->
            val local = readingStateDao.get()
            when {
                local == null -> {
                    readingStateDao.upsert(
                        ReadingStateEntity(
                            bookId = imported.bookId,
                            chapterPosition = imported.chapterPosition,
                            updatedAt = imported.updatedAt
                        )
                    )
                    rowsInserted++
                }
                local.updatedAt < imported.updatedAt -> {
                    readingStateDao.upsert(
                        ReadingStateEntity(
                            bookId = imported.bookId,
                            chapterPosition = imported.chapterPosition,
                            updatedAt = imported.updatedAt
                        )
                    )
                    rowsUpdated++
                }
                local.updatedAt == imported.updatedAt -> {
                    // Equal timestamps: the local row is authoritative and
                    // identical — counted as untouched, like the entity rows.
                    skippedDuplicates++
                }
                else -> skippedDuplicates++
            }
        }

        // Bookmarks: anchor identity, so validate through [VerseAnchor].
        payload.bookmarks.forEach { it.validateAnchor() }
        val bookmarkIdsBefore = bookmarkDao.getAllForExport().map { it.id }.toSet()
        bookmarkDao.insertAllForImport(payload.bookmarks.map { it.toEntity() })
        var bookmarkUpdates = 0
        payload.bookmarks.forEach { row ->
            if (bookmarkDao.importUpdate(
                    id = row.id,
                    bookId = row.bookId,
                    chapterPosition = row.chapterPosition,
                    verseStart = row.verseStart,
                    verseEnd = row.verseEnd,
                    startOffset = row.startOffset,
                    endOffset = row.endOffset,
                    chapterNumber = row.chapterNumber,
                    createdAt = row.createdAt,
                    updatedAt = row.updatedAt,
                    deletedAt = row.deletedAt
                ) == 1
            ) {
                bookmarkUpdates++
            }
        }
        val bookmarkIdsAfter = bookmarkDao.getAllForExport().map { it.id }.toSet()
        val bookmarksFresh = payload.bookmarks.count { it.id !in bookmarkIdsBefore && it.id in bookmarkIdsAfter }
        val bookmarksNeverLanded = payload.bookmarks.count { it.id !in bookmarkIdsAfter }
        rowsUpdated += bookmarkUpdates
        rowsInserted += bookmarksFresh
        // Not applied = same-UUID rows left untouched (a local row with an
        // equal-or-newer update) + anchor collisions: a fresh UUID whose
        // anchor a local row already owns. The imported body of a collision
        // is discarded — reported, never silently merged into the local row.
        skippedDuplicates += payload.bookmarks.size - bookmarksFresh - bookmarkUpdates - bookmarksNeverLanded
        anchorCollisions += bookmarksNeverLanded

        // Notes: same newer-wins merge.
        payload.notes.forEach { it.validateAnchor() }
        val noteIdsBefore = noteDao.getAllForExport().map { it.id }.toSet()
        noteDao.insertAllForImport(payload.notes.map { it.toEntity() })
        var noteUpdates = 0
        payload.notes.forEach { row ->
            if (noteDao.importUpdate(
                    id = row.id,
                    bookId = row.bookId,
                    chapterPosition = row.chapterPosition,
                    verseStart = row.verseStart,
                    verseEnd = row.verseEnd,
                    startOffset = row.startOffset,
                    endOffset = row.endOffset,
                    chapterNumber = row.chapterNumber,
                    body = row.body,
                    createdAt = row.createdAt,
                    updatedAt = row.updatedAt,
                    deletedAt = row.deletedAt
                ) == 1
            ) {
                noteUpdates++
            }
        }
        val noteIdsAfter = noteDao.getAllForExport().map { it.id }.toSet()
        val notesFresh = payload.notes.count { it.id !in noteIdsBefore && it.id in noteIdsAfter }
        val notesNeverLanded = payload.notes.count { it.id !in noteIdsAfter }
        rowsUpdated += noteUpdates
        rowsInserted += notesFresh
        skippedDuplicates += payload.notes.size - notesFresh - noteUpdates - notesNeverLanded
        anchorCollisions += notesNeverLanded

        // Highlights: same newer-wins merge.
        payload.highlights.forEach { it.validateAnchor() }
        val highlightIdsBefore = highlightDao.getAllForExport().map { it.id }.toSet()
        highlightDao.insertAllForImport(payload.highlights.map { it.toEntity() })
        var highlightUpdates = 0
        payload.highlights.forEach { row ->
            if (highlightDao.importUpdate(
                    id = row.id,
                    bookId = row.bookId,
                    chapterPosition = row.chapterPosition,
                    verseStart = row.verseStart,
                    verseEnd = row.verseEnd,
                    startOffset = row.startOffset,
                    endOffset = row.endOffset,
                    chapterNumber = row.chapterNumber,
                    color = row.color,
                    createdAt = row.createdAt,
                    updatedAt = row.updatedAt,
                    deletedAt = row.deletedAt
                ) == 1
            ) {
                highlightUpdates++
            }
        }
        val highlightIdsAfter = highlightDao.getAllForExport().map { it.id }.toSet()
        val highlightsFresh = payload.highlights.count { it.id !in highlightIdsBefore && it.id in highlightIdsAfter }
        val highlightsNeverLanded = payload.highlights.count { it.id !in highlightIdsAfter }
        rowsUpdated += highlightUpdates
        rowsInserted += highlightsFresh
        skippedDuplicates += payload.highlights.size - highlightsFresh - highlightUpdates - highlightsNeverLanded
        anchorCollisions += highlightsNeverLanded

        // Tags: same newer-wins merge.
        val tagIdsBefore = tagDao.getAllForExport().map { it.id }.toSet()
        tagDao.insertAllForImport(payload.tags.map { it.toEntity() })
        var tagUpdates = 0
        payload.tags.forEach { row ->
            if (tagDao.importUpdate(
                    id = row.id,
                    name = row.name,
                    createdAt = row.createdAt,
                    updatedAt = row.updatedAt,
                    deletedAt = row.deletedAt
                ) == 1
            ) {
                tagUpdates++
            }
        }
        val tagIdsAfter = tagDao.getAllForExport().map { it.id }.toSet()
        val tagsFresh = payload.tags.count { it.id !in tagIdsBefore && it.id in tagIdsAfter }
        val tagsNeverLanded = payload.tags.count { it.id !in tagIdsAfter }
        rowsUpdated += tagUpdates
        rowsInserted += tagsFresh
        skippedDuplicates += payload.tags.size - tagsFresh - tagUpdates - tagsNeverLanded
        anchorCollisions += tagsNeverLanded

        // Join rows: only where both endpoints exist after the merge, so the
        // foreign keys can never reject them mid-transaction.
        val joinable = payload.noteTags.filter { it.noteId in noteIdsAfter && it.tagId in tagIdsAfter }
        tagDao.insertAllJoinsForImport(joinable.map {
            NoteTagEntity(noteId = it.noteId, tagId = it.tagId, createdAt = it.createdAt)
        })
        var joinsUpdated = 0
        joinable.forEach { row ->
            if (tagDao.importUpdateJoin(
                    noteId = row.noteId,
                    tagId = row.tagId,
                    createdAt = row.createdAt
                ) == 1
            ) {
                joinsUpdated++
            }
        }

        return ImportResult(
            rowsInserted = rowsInserted,
            rowsUpdated = rowsUpdated,
            skippedDuplicates = skippedDuplicates,
            anchorCollisions = anchorCollisions,
            joinsOffered = payload.noteTags.size,
            joinsApplied = joinable.size,
            joinsUpdated = joinsUpdated
        )
    }

    private fun readPayload(reader: Reader): ExportPayload {
        val element: JsonElement = try {
            val jsonReader = JsonReader(reader).apply {
                setStrictness(Strictness.STRICT)
            }
            val parsed = JsonParser.parseReader(jsonReader)
            if (jsonReader.peek() != JsonToken.END_DOCUMENT) {
                throw UserDataImportException("unexpected content after the JSON document")
            }
            parsed
        } catch (e: JsonParseException) {
            throw UserDataImportException("not valid JSON", e)
        } catch (e: IOException) {
            throw UserDataImportException("not valid JSON", e)
        } catch (e: IllegalStateException) {
            throw UserDataImportException("not valid JSON", e)
        }
        if (!element.isJsonObject) {
            throw UserDataImportException("the document root must be a JSON object")
        }
        val root = element.asJsonObject
        val unknown = root.keySet() - FORMAT_KEYS
        if (unknown.isNotEmpty()) {
            throw UserDataImportException("the document has unexpected field(s): $unknown")
        }
        val missing = FORMAT_KEYS - root.keySet()
        if (missing.isNotEmpty()) {
            throw UserDataImportException("the document is missing field(s): $missing")
        }
        if (root["format"]?.takeIf { it.isJsonPrimitive }?.asString != FORMAT) {
            throw UserDataImportException("this file is not a $FORMAT document")
        }
        // A present-but-non-numeric formatVersion ("abc", true) must fail
        // under the UserDataImportException contract, not a raw
        // NumberFormatException from Gson's parseInt.
        val formatVersion = root["formatVersion"]
            ?.takeIf { it.isJsonPrimitive }
            ?.let { primitive -> runCatching { primitive.asInt }.getOrNull() }
        if (formatVersion == null || formatVersion > FORMAT_VERSION || formatVersion < 1) {
            throw UserDataImportException(
                when {
                    formatVersion == null -> "formatVersion is missing or not a number"
                    formatVersion > FORMAT_VERSION ->
                        "formatVersion $formatVersion is newer than this app understands (max $FORMAT_VERSION)"
                    else -> "formatVersion $formatVersion is not a positive version"
                }
            )
        }
        // readingState is either JSON null or an object with its exact keys.
        when (val state = root["readingState"]) {
            null, is JsonNull -> Unit
            !is JsonObject -> throw UserDataImportException("readingState must be an object or null")
            else -> validateKeys(
                state,
                allowed = READING_STATE_KEYS,
                required = READING_STATE_KEYS,
                where = "the readingState row"
            )
        }
        // Every collection must be an array of objects whose keys match the
        // version-1 row shape: unknown fields rejected, nullable deletedAt
        // optional, everything else required.
        validateRows(root, "bookmarks", BOOKMARK_KEYS)
        validateRows(root, "notes", NOTE_KEYS)
        validateRows(root, "highlights", HIGHLIGHT_KEYS)
        validateRows(root, "tags", TAG_KEYS)
        validateRows(root, "noteTags", NOTE_TAG_KEYS)
        return try {
            gson.fromJson(root, ExportPayload::class.java)
        } catch (e: JsonParseException) {
            // A field present with the wrong type (e.g. updatedAt as a
            // string) fails closed under the same contract.
            throw UserDataImportException("a field has an unexpected type", e)
        }
    }

    private fun validateRows(root: JsonObject, key: String, allowed: Set<String>) {
        val array = root[key]?.takeIf { it.isJsonArray }
            ?: throw UserDataImportException("$key must be a JSON array")
        array.asJsonArray.forEachIndexed { index, item ->
            if (!item.isJsonObject) {
                throw UserDataImportException("$key[$index] must be an object")
            }
            validateKeys(
                item.asJsonObject,
                allowed = allowed,
                required = allowed - "deletedAt",
                where = "$key[$index]"
            )
        }
    }

    private fun validateKeys(obj: JsonObject, allowed: Set<String>, required: Set<String>, where: String) {
        val unknown = obj.keySet() - allowed
        if (unknown.isNotEmpty()) {
            throw UserDataImportException("$where has unexpected field(s): $unknown")
        }
        val missing = required - obj.keySet()
        if (missing.isNotEmpty()) {
            throw UserDataImportException("$where is missing field(s): $missing")
        }
    }

    private fun BookmarkEntity.toBookmarkRow() = BookmarkRow(
        id = id,
        bookId = bookId,
        chapterPosition = chapterPosition,
        verseStart = verseStart,
        verseEnd = verseEnd,
        startOffset = startOffset,
        endOffset = endOffset,
        chapterNumber = chapterNumber,
        createdAt = createdAt,
        updatedAt = updatedAt,
        deletedAt = deletedAt
    )

    private fun NoteEntity.toNoteRow() = NoteRow(
        id = id,
        bookId = bookId,
        chapterPosition = chapterPosition,
        verseStart = verseStart,
        verseEnd = verseEnd,
        startOffset = startOffset,
        endOffset = endOffset,
        chapterNumber = chapterNumber,
        body = body,
        createdAt = createdAt,
        updatedAt = updatedAt,
        deletedAt = deletedAt
    )

    private fun HighlightEntity.toHighlightRow() = HighlightRow(
        id = id,
        bookId = bookId,
        chapterPosition = chapterPosition,
        verseStart = verseStart,
        verseEnd = verseEnd,
        startOffset = startOffset,
        endOffset = endOffset,
        chapterNumber = chapterNumber,
        color = color,
        createdAt = createdAt,
        updatedAt = updatedAt,
        deletedAt = deletedAt
    )

    private fun TagEntity.toTagRow() = TagRow(
        id = id,
        name = name,
        createdAt = createdAt,
        updatedAt = updatedAt,
        deletedAt = deletedAt
    )

    private fun BookmarkRow.toEntity() = BookmarkEntity(
        id = id,
        bookId = bookId,
        chapterPosition = chapterPosition,
        verseStart = verseStart,
        verseEnd = verseEnd,
        startOffset = startOffset,
        endOffset = endOffset,
        chapterNumber = chapterNumber,
        createdAt = createdAt,
        updatedAt = updatedAt,
        deletedAt = deletedAt
    )

    private fun NoteRow.toEntity() = NoteEntity(
        id = id,
        bookId = bookId,
        chapterPosition = chapterPosition,
        verseStart = verseStart,
        verseEnd = verseEnd,
        startOffset = startOffset,
        endOffset = endOffset,
        chapterNumber = chapterNumber,
        body = body,
        createdAt = createdAt,
        updatedAt = updatedAt,
        deletedAt = deletedAt
    )

    private fun HighlightRow.toEntity() = HighlightEntity(
        id = id,
        bookId = bookId,
        chapterPosition = chapterPosition,
        verseStart = verseStart,
        verseEnd = verseEnd,
        startOffset = startOffset,
        endOffset = endOffset,
        chapterNumber = chapterNumber,
        color = color,
        createdAt = createdAt,
        updatedAt = updatedAt,
        deletedAt = deletedAt
    )

    private fun TagRow.toEntity() = TagEntity(
        id = id,
        name = name,
        createdAt = createdAt,
        updatedAt = updatedAt,
        deletedAt = deletedAt
    )

    private fun RowWithAnchor.validateAnchor() {
        try {
            VerseAnchor(
                bookId = bookId,
                chapterPosition = chapterPosition,
                verseStart = verseStart,
                verseEnd = verseEnd,
                startOffset = startOffset,
                endOffset = endOffset
            )
        } catch (e: IllegalArgumentException) {
            throw UserDataImportException("row $id has an invalid anchor: ${e.message}", e)
        }
    }

    /** The anchor columns shared by bookmarks, notes and highlights. */
    private interface RowWithAnchor {
        val id: String
        val bookId: String
        val chapterPosition: Int
        val verseStart: Int
        val verseEnd: Int
        val startOffset: Int
        val endOffset: Int
    }

    private data class ReadingStateRow(
        val bookId: String,
        val chapterPosition: Int,
        val updatedAt: Long
    )

    private data class BookmarkRow(
        override val id: String,
        override val bookId: String,
        override val chapterPosition: Int,
        override val verseStart: Int,
        override val verseEnd: Int,
        override val startOffset: Int,
        override val endOffset: Int,
        val chapterNumber: Int,
        val createdAt: Long,
        val updatedAt: Long,
        val deletedAt: Long?
    ) : RowWithAnchor

    private data class NoteRow(
        override val id: String,
        override val bookId: String,
        override val chapterPosition: Int,
        override val verseStart: Int,
        override val verseEnd: Int,
        override val startOffset: Int,
        override val endOffset: Int,
        val chapterNumber: Int,
        val body: String,
        val createdAt: Long,
        val updatedAt: Long,
        val deletedAt: Long?
    ) : RowWithAnchor

    private data class HighlightRow(
        override val id: String,
        override val bookId: String,
        override val chapterPosition: Int,
        override val verseStart: Int,
        override val verseEnd: Int,
        override val startOffset: Int,
        override val endOffset: Int,
        val chapterNumber: Int,
        val color: Int,
        val createdAt: Long,
        val updatedAt: Long,
        val deletedAt: Long?
    ) : RowWithAnchor

    private data class TagRow(
        val id: String,
        val name: String,
        val createdAt: Long,
        val updatedAt: Long,
        val deletedAt: Long?
    )

    private data class NoteTagRow(
        val noteId: String,
        val tagId: String,
        val createdAt: Long
    )

    private data class ExportPayload(
        val format: String,
        val formatVersion: Int,
        val exportedAt: Long,
        val readingState: ReadingStateRow?,
        val bookmarks: List<BookmarkRow>,
        val notes: List<NoteRow>,
        val highlights: List<HighlightRow>,
        val tags: List<TagRow>,
        val noteTags: List<NoteTagRow>
    )

    /** Per-section outcome of an [import] merge. */
    data class ImportResult(
        /** Rows written into empty slots (reading state included). */
        val rowsInserted: Int,
        /** Existing rows overwritten because the imported row was newer. */
        val rowsUpdated: Int,
        /**
         * Imported rows left untouched: same UUID, and the local row has an
         * equal-or-newer `updatedAt`.
         */
        val skippedDuplicates: Int,
        /**
         * Imported rows discarded because their identity slot was already
         * owned by a local row: a different UUID on the same [VerseAnchor]
         * — or, for tags, the same unique `name`. The local row wins;
         * nothing is merged into it. Only possible when two databases
         * created the same annotation independently — surfaced here so a
         * UI can show it.
         */
        val anchorCollisions: Int,
        /** Join rows the file offered, before the foreign-key guard. */
        val joinsOffered: Int,
        /** Join rows actually applied (both endpoints exist locally). */
        val joinsApplied: Int,
        /** Applied join rows whose local attach was older. */
        val joinsUpdated: Int
    )

    companion object {
        const val FORMAT = "povitr-pustok-user-data"
        const val FORMAT_VERSION = 1

        private val FORMAT_KEYS = setOf(
            "format",
            "formatVersion",
            "exportedAt",
            "readingState",
            "bookmarks",
            "notes",
            "highlights",
            "tags",
            "noteTags"
        )

        private val READING_STATE_KEYS = setOf("bookId", "chapterPosition", "updatedAt")

        private val ANCHOR_KEYS = setOf(
            "id",
            "bookId",
            "chapterPosition",
            "verseStart",
            "verseEnd",
            "startOffset",
            "endOffset"
        )

        private val BOOKMARK_KEYS = ANCHOR_KEYS + setOf("chapterNumber", "createdAt", "updatedAt", "deletedAt")
        private val NOTE_KEYS = BOOKMARK_KEYS + "body"
        private val HIGHLIGHT_KEYS = BOOKMARK_KEYS + "color"
        private val TAG_KEYS = setOf("id", "name", "createdAt", "updatedAt", "deletedAt")
        private val NOTE_TAG_KEYS = setOf("noteId", "tagId", "createdAt")
    }
}

/**
 * The document could not be parsed, validated or applied: the database is
 * untouched (the merge runs in a transaction) and the caller can show why.
 */
class UserDataImportException(message: String, cause: Throwable? = null) : Exception(message, cause)
