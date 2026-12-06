package com.biblia.povitrpustok.data.app

import com.biblia.povitrpustok.domain.model.Highlight
import com.biblia.povitrpustok.domain.model.Note
import com.biblia.povitrpustok.domain.model.NoteWithTags
import com.biblia.povitrpustok.domain.model.Tag
import com.biblia.povitrpustok.domain.model.VerseAnchor
import com.biblia.povitrpustok.domain.repository.AnnotationRepository
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

/**
 * [AnnotationRepository] over the mutable [AppDatabase] (S1-11). Room
 * entities are mapped to domain models here and never exposed further;
 * database work runs off the main thread. Deletes are tombstones — the
 * rows stay so the export/merge format (S1-13) can reconcile imports.
 * Would-be join edits on a note without a persisted row are rejected —
 * the UI hides the tag row until the note is saved once (tags join
 * notes, never bare verses). Ghost ids surface as
 * IllegalArgumentException, not raw foreign-key exceptions.
 */
@Singleton
class AnnotationRepositoryImpl @Inject constructor(
    private val database: AppDatabase
) : AnnotationRepository {

    private val noteDao = database.noteDao()
    private val highlightDao = database.highlightDao()
    private val tagDao = database.tagDao()

    override fun observeNotes(): Flow<List<Note>> =
        noteDao.observeActive().map { entities -> entities.map { it.toDomain() } }

    override fun observeNotesWithTags(): Flow<List<NoteWithTags>> =
        noteDao.observeActiveWithTags().map { rows ->
            rows.map { row ->
                NoteWithTags(
                    note = row.note.toDomain(),
                    tags = row.tags.filter { it.deletedAt == null }.map { it.toDomain() }
                )
            }
        }

    override fun observeNotesForChapter(
        bookId: String,
        chapterPosition: Int
    ): Flow<List<Note>> =
        noteDao.observeForChapter(bookId, chapterPosition)
            .map { entities -> entities.map { it.toDomain() } }

    override suspend fun noteFor(anchor: VerseAnchor): Note? =
        withContext(Dispatchers.IO) {
            noteDao.getByAnchor(
                bookId = anchor.bookId,
                chapterPosition = anchor.chapterPosition,
                verseStart = anchor.verseStart,
                verseEnd = anchor.verseEnd,
                startOffset = anchor.startOffset,
                endOffset = anchor.endOffset
            )?.toDomain()
        }

    override suspend fun saveNote(
        anchor: VerseAnchor,
        chapterNumber: Int,
        body: String
    ): Note = withContext(Dispatchers.IO) {
        val trimmed = body.trim()
        require(trimmed.isNotEmpty()) { "A note body cannot be empty" }
        val now = System.currentTimeMillis()

        // Active edit: the row is visible, update it in place. A concurrent
        // tombstone between our two statements would make the re-fetch null;
        // falling through to the upsert path then resurrects with the new
        // body, which is the correct convergence.
        val active = noteDao.getByAnchor(
            bookId = anchor.bookId,
            chapterPosition = anchor.chapterPosition,
            verseStart = anchor.verseStart,
            verseEnd = anchor.verseEnd,
            startOffset = anchor.startOffset,
            endOffset = anchor.endOffset
        )
        if (active != null) {
            noteDao.updateBody(id = active.id, body = trimmed, updatedAt = now)
            val refetched = noteDao.getByAnchor(
                bookId = anchor.bookId,
                chapterPosition = anchor.chapterPosition,
                verseStart = anchor.verseStart,
                verseEnd = anchor.verseEnd,
                startOffset = anchor.startOffset,
                endOffset = anchor.endOffset
            )
            if (refetched != null) return@withContext refetched.toDomain()
        }

        // No active note: the anchor-keyed upsert resurrects a tombstoned
        // row (F1-08 blocker fix) and returns 0 only when the anchor has no
        // row at all — then a fresh note is minted.
        val resurrected = noteDao.upsertByAnchor(
            bookId = anchor.bookId,
            chapterPosition = anchor.chapterPosition,
            verseStart = anchor.verseStart,
            verseEnd = anchor.verseEnd,
            startOffset = anchor.startOffset,
            endOffset = anchor.endOffset,
            chapterNumber = chapterNumber,
            body = trimmed,
            updatedAt = now
        )
        if (resurrected > 0) {
            noteDao.getByAnchor(
                bookId = anchor.bookId,
                chapterPosition = anchor.chapterPosition,
                verseStart = anchor.verseStart,
                verseEnd = anchor.verseEnd,
                startOffset = anchor.startOffset,
                endOffset = anchor.endOffset
            )?.toDomain()
                ?: error("the upsert matched an anchor row but it is not visible afterwards")
        } else {
            val note = Note(
                id = UUID.randomUUID().toString(),
                anchor = anchor,
                chapterNumber = chapterNumber,
                body = trimmed,
                createdAt = now,
                updatedAt = now
            )
            val rowId = noteDao.insert(note.toEntity())
            if (rowId != -1L) {
                note
            } else {
                // Lost an insert race: a concurrent writer owns the anchor.
                // Converge through the same upsert path; a tombstone landed
                // between the statements is cleared by re-running it once.
                var matched = noteDao.upsertByAnchor(
                    bookId = anchor.bookId,
                    chapterPosition = anchor.chapterPosition,
                    verseStart = anchor.verseStart,
                    verseEnd = anchor.verseEnd,
                    startOffset = anchor.startOffset,
                    endOffset = anchor.endOffset,
                    chapterNumber = chapterNumber,
                    body = trimmed,
                    updatedAt = now
                )
                if (matched == 0) {
                    matched = noteDao.upsertByAnchor(
                        bookId = anchor.bookId,
                        chapterPosition = anchor.chapterPosition,
                        verseStart = anchor.verseStart,
                        verseEnd = anchor.verseEnd,
                        startOffset = anchor.startOffset,
                        endOffset = anchor.endOffset,
                        chapterNumber = chapterNumber,
                        body = trimmed,
                        updatedAt = now
                    )
                }
                val winner = noteDao.getByAnchor(
                    bookId = anchor.bookId,
                    chapterPosition = anchor.chapterPosition,
                    verseStart = anchor.verseStart,
                    verseEnd = anchor.verseEnd,
                    startOffset = anchor.startOffset,
                    endOffset = anchor.endOffset
                )
                checkNotNull(winner) {
                    "the anchor race must leave a visible note after convergence"
                }
                winner.toDomain()
            }
        }
    }

    override suspend fun deleteNote(anchor: VerseAnchor) {
        withContext(Dispatchers.IO) {
            noteDao.softDeleteByAnchor(
                bookId = anchor.bookId,
                chapterPosition = anchor.chapterPosition,
                verseStart = anchor.verseStart,
                verseEnd = anchor.verseEnd,
                startOffset = anchor.startOffset,
                endOffset = anchor.endOffset,
                timestamp = System.currentTimeMillis()
            )
        }
    }

    override fun observeHighlights(): Flow<List<Highlight>> =
        highlightDao.observeActive().map { entities -> entities.map { it.toDomain() } }

    override fun observeHighlightsForChapter(
        bookId: String,
        chapterPosition: Int
    ): Flow<List<Highlight>> =
        highlightDao.observeForChapter(bookId, chapterPosition)
            .map { entities -> entities.map { it.toDomain() } }

    override suspend fun highlightFor(anchor: VerseAnchor): Highlight? =
        withContext(Dispatchers.IO) {
            highlightDao.getByAnchor(
                bookId = anchor.bookId,
                chapterPosition = anchor.chapterPosition,
                verseStart = anchor.verseStart,
                verseEnd = anchor.verseEnd,
                startOffset = anchor.startOffset,
                endOffset = anchor.endOffset
            )?.toDomain()
        }

    override suspend fun setHighlight(
        anchor: VerseAnchor,
        chapterNumber: Int,
        color: Int
    ): Highlight = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        val updated = highlightDao.upsertByAnchor(
            bookId = anchor.bookId,
            chapterPosition = anchor.chapterPosition,
            verseStart = anchor.verseStart,
            verseEnd = anchor.verseEnd,
            startOffset = anchor.startOffset,
            endOffset = anchor.endOffset,
            color = color,
            updatedAt = now
        )
        if (updated == 0) {
            val highlight = Highlight(
                id = UUID.randomUUID().toString(),
                anchor = anchor,
                chapterNumber = chapterNumber,
                color = color,
                createdAt = now,
                updatedAt = now
            )
            val rowId = highlightDao.insert(highlight.toEntity())
            if (rowId == -1L) {
                // Lost an insert race: a concurrent writer owns the anchor.
                // Converge through the same upsert path (recolour/resurrect);
                // a tombstone landed between the statements is cleared by
                // re-running it once.
                var matched = highlightDao.upsertByAnchor(
                    bookId = anchor.bookId,
                    chapterPosition = anchor.chapterPosition,
                    verseStart = anchor.verseStart,
                    verseEnd = anchor.verseEnd,
                    startOffset = anchor.startOffset,
                    endOffset = anchor.endOffset,
                    color = color,
                    updatedAt = now
                )
                if (matched == 0) {
                    matched = highlightDao.upsertByAnchor(
                        bookId = anchor.bookId,
                        chapterPosition = anchor.chapterPosition,
                        verseStart = anchor.verseStart,
                        verseEnd = anchor.verseEnd,
                        startOffset = anchor.startOffset,
                        endOffset = anchor.endOffset,
                        color = color,
                        updatedAt = now
                    )
                }
                check(matched > 0) {
                    "the anchor race must leave a highlight row to converge onto"
                }
            }
            // Re-read so the returned id/timestamps match the persisted row
            // exactly; the upsert above left the row active.
            highlightDao.getByAnchor(
                bookId = anchor.bookId,
                chapterPosition = anchor.chapterPosition,
                verseStart = anchor.verseStart,
                verseEnd = anchor.verseEnd,
                startOffset = anchor.startOffset,
                endOffset = anchor.endOffset
            )?.toDomain()
                ?: error("the upsert matched an anchor row but it is not visible afterwards")
        } else {
            // Recolour or resurrect: re-read so the returned id/timestamps
            // match the persisted row exactly.
            highlightDao.getByAnchor(
                bookId = anchor.bookId,
                chapterPosition = anchor.chapterPosition,
                verseStart = anchor.verseStart,
                verseEnd = anchor.verseEnd,
                startOffset = anchor.startOffset,
                endOffset = anchor.endOffset
            )?.toDomain()
                ?: error("the upsert matched an anchor row but it is not visible afterwards")
        }
    }

    override suspend fun removeHighlight(anchor: VerseAnchor) {
        withContext(Dispatchers.IO) {
            highlightDao.softDeleteByAnchor(
                bookId = anchor.bookId,
                chapterPosition = anchor.chapterPosition,
                verseStart = anchor.verseStart,
                verseEnd = anchor.verseEnd,
                startOffset = anchor.startOffset,
                endOffset = anchor.endOffset,
                timestamp = System.currentTimeMillis()
            )
        }
    }

    override fun observeTags(): Flow<List<Tag>> =
        tagDao.observeActive().map { entities -> entities.map { it.toDomain() } }

    override suspend fun createTag(name: String): Tag? =
        withContext(Dispatchers.IO) {
            val trimmed = name.trim()
            require(trimmed.isNotEmpty()) { "A tag name cannot be empty" }
            val now = System.currentTimeMillis()
            val existing = tagDao.getByNameAnyState(trimmed)
            val result: Tag? = when {
                existing == null -> {
                    val tag = Tag(
                        id = UUID.randomUUID().toString(),
                        name = trimmed,
                        createdAt = now,
                        updatedAt = now
                    )
                    val rowId = tagDao.insert(tag.toEntity())
                    if (rowId == -1L) {
                        // Lost the unique-name race: report the duplicate.
                        null
                    } else {
                        tag
                    }
                }
                existing.deletedAt == null -> null
                else -> {
                    tagDao.resurrectById(id = existing.id, timestamp = now)
                    Tag(
                        id = existing.id,
                        name = existing.name,
                        createdAt = existing.createdAt,
                        updatedAt = now,
                        deletedAt = null
                    )
                }
            }
            result
        }

    override suspend fun deleteTag(id: String) {
        withContext(Dispatchers.IO) {
            tagDao.softDeleteById(id = id, timestamp = System.currentTimeMillis())
        }
    }

    override suspend fun tagsForNote(noteId: String): List<Tag> =
        withContext(Dispatchers.IO) {
            tagDao.tagsForNote(noteId).map { it.toDomain() }
        }

    override suspend fun attachTag(noteId: String, tagId: String) {
        withContext(Dispatchers.IO) {
            // The FK would reject ghost ids with a raw SQLite exception;
            // hand the caller a domain error instead. Tombstoned endpoints
            // are fine: the join graph is kept for the export/merge format.
            require(noteDao.existsById(noteId)) { "Note $noteId does not exist" }
            require(tagDao.existsById(tagId)) { "Tag $tagId does not exist" }
            tagDao.attachTag(NoteTagEntity(noteId = noteId, tagId = tagId, createdAt = System.currentTimeMillis()))
        }
    }

    override suspend fun detachTag(noteId: String, tagId: String) {
        withContext(Dispatchers.IO) {
            require(noteDao.existsById(noteId)) { "Note $noteId does not exist" }
            require(tagDao.existsById(tagId)) { "Tag $tagId does not exist" }
            tagDao.detachTag(noteId = noteId, tagId = tagId)
        }
    }

    private fun Note.toEntity(): NoteEntity =
        NoteEntity(
            id = id,
            bookId = anchor.bookId,
            chapterPosition = anchor.chapterPosition,
            verseStart = anchor.verseStart,
            verseEnd = anchor.verseEnd,
            startOffset = anchor.startOffset,
            endOffset = anchor.endOffset,
            chapterNumber = chapterNumber,
            body = body,
            createdAt = createdAt,
            updatedAt = updatedAt,
            deletedAt = deletedAt
        )

    private fun NoteEntity.toDomain(): Note =
        Note(
            id = id,
            anchor = VerseAnchor(
                bookId = bookId,
                chapterPosition = chapterPosition,
                verseStart = verseStart,
                verseEnd = verseEnd,
                startOffset = startOffset,
                endOffset = endOffset
            ),
            chapterNumber = chapterNumber,
            body = body,
            createdAt = createdAt,
            updatedAt = updatedAt,
            deletedAt = deletedAt
        )

    private fun Highlight.toEntity(): HighlightEntity =
        HighlightEntity(
            id = id,
            bookId = anchor.bookId,
            chapterPosition = anchor.chapterPosition,
            verseStart = anchor.verseStart,
            verseEnd = anchor.verseEnd,
            startOffset = anchor.startOffset,
            endOffset = anchor.endOffset,
            chapterNumber = chapterNumber,
            color = color,
            createdAt = createdAt,
            updatedAt = updatedAt,
            deletedAt = deletedAt
        )

    private fun HighlightEntity.toDomain(): Highlight =
        Highlight(
            id = id,
            anchor = VerseAnchor(
                bookId = bookId,
                chapterPosition = chapterPosition,
                verseStart = verseStart,
                verseEnd = verseEnd,
                startOffset = startOffset,
                endOffset = endOffset
            ),
            chapterNumber = chapterNumber,
            color = color,
            createdAt = createdAt,
            updatedAt = updatedAt,
            deletedAt = deletedAt
        )

    private fun Tag.toEntity(): TagEntity =
        TagEntity(
            id = id,
            name = name,
            createdAt = createdAt,
            updatedAt = updatedAt,
            deletedAt = deletedAt
        )

    private fun TagEntity.toDomain(): Tag =
        Tag(
            id = id,
            name = name,
            createdAt = createdAt,
            updatedAt = updatedAt,
            deletedAt = deletedAt
        )
}
