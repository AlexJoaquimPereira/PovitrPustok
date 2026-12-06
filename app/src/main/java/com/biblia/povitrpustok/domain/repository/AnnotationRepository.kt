package com.biblia.povitrpustok.domain.repository

import com.biblia.povitrpustok.domain.model.Highlight
import com.biblia.povitrpustok.domain.model.Note
import com.biblia.povitrpustok.domain.model.NoteWithTags
import com.biblia.povitrpustok.domain.model.Tag
import com.biblia.povitrpustok.domain.model.VerseAnchor
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow

/**
 * User annotations repository (S1-11): verse notes, highlights and tags.
 *
 * Every row's stable identity is the [VerseAnchor] (or an app-owned UUID for
 * tags), never a corpus row id. Deletes are soft: rows are tombstoned so the
 * export/merge format (S1-13) can reconcile later imports, and queries return
 * only active rows.
 */
interface AnnotationRepository {

    fun observeNotes(): Flow<List<Note>>

    /** Notes within one chapter position — the chapter-scoped Reader query. */
    fun observeNotesForChapter(bookId: String, chapterPosition: Int): Flow<List<Note>>

    /**
     * Active notes with their active tags (S1-12): the Notes screen lists,
     * filters and searches this shape with one query, no N+1.
     */
    fun observeNotesWithTags(): Flow<List<NoteWithTags>>

    /** The active note at the exact anchor, or null. */
    suspend fun noteFor(anchor: VerseAnchor): Note?

    /**
     * Creates or updates the note at the exact anchor (one note per anchor).
     * Returns the saved note with its fresh timestamps.
     */
    suspend fun saveNote(anchor: VerseAnchor, chapterNumber: Int, body: String): Note

    /** Tombstones the note at the exact anchor; join rows are kept. */
    suspend fun deleteNote(anchor: VerseAnchor)

    fun observeHighlights(): Flow<List<Highlight>>

    /** Highlights within one chapter position — the chapter-scoped Reader query. */
    fun observeHighlightsForChapter(bookId: String, chapterPosition: Int): Flow<List<Highlight>>

    /** The active highlight at the exact anchor, or null. */
    suspend fun highlightFor(anchor: VerseAnchor): Highlight?

    /**
     * Sets (or recolours) the highlight at the exact anchor — one highlight
     * per anchor. Re-highlighting a tombstoned anchor resurrects it.
     */
    suspend fun setHighlight(anchor: VerseAnchor, chapterNumber: Int, color: Int): Highlight

    /** Tombstones the highlight at the exact anchor. */
    suspend fun removeHighlight(anchor: VerseAnchor)

    fun observeTags(): Flow<List<Tag>>

    /**
     * Creates a tag, or resurrects a tombstoned one with the same name
     * (case-insensitive). Returns null when an active tag already has that
     * name — duplicates are not created.
     */
    suspend fun createTag(name: String): Tag?

    suspend fun deleteTag(id: String)

    suspend fun tagsForNote(noteId: String): List<Tag>

    suspend fun attachTag(noteId: String, tagId: String)

    suspend fun detachTag(noteId: String, tagId: String)

    companion object {
        /**
         * A repository backed by nothing: notes/highlights/tags resolve to
         * empty and writes are no-ops. ViewModels take it as a constructor
         * default so callers without the feature (or test fakes) need no
         * extra wiring; production binds the real implementation in the DI
         * module.
         */
        val NONE: AnnotationRepository = object : AnnotationRepository {
            override fun observeNotes(): Flow<List<Note>> = emptyFlow()
            override fun observeNotesForChapter(bookId: String, chapterPosition: Int): Flow<List<Note>> =
                emptyFlow()

            override fun observeNotesWithTags(): Flow<List<NoteWithTags>> = emptyFlow()

            override suspend fun noteFor(anchor: VerseAnchor): Note? = null
            override suspend fun saveNote(
                anchor: VerseAnchor,
                chapterNumber: Int,
                body: String
            ): Note = throw UnsupportedOperationException("no annotation store is bound")

            override suspend fun deleteNote(anchor: VerseAnchor) = Unit
            override fun observeHighlights(): Flow<List<Highlight>> = emptyFlow()
            override fun observeHighlightsForChapter(
                bookId: String,
                chapterPosition: Int
            ): Flow<List<Highlight>> = emptyFlow()

            override suspend fun highlightFor(anchor: VerseAnchor): Highlight? = null
            override suspend fun setHighlight(
                anchor: VerseAnchor,
                chapterNumber: Int,
                color: Int
            ): Highlight = throw UnsupportedOperationException("no annotation store is bound")

            override suspend fun removeHighlight(anchor: VerseAnchor) = Unit
            override fun observeTags(): Flow<List<Tag>> = emptyFlow()
            override suspend fun createTag(name: String): Tag? = null
            override suspend fun deleteTag(id: String) = Unit
            override suspend fun tagsForNote(noteId: String): List<Tag> = emptyList()
            override suspend fun attachTag(noteId: String, tagId: String) = Unit
            override suspend fun detachTag(noteId: String, tagId: String) = Unit
        }
    }
}
