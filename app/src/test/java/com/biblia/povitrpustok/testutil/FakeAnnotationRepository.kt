package com.biblia.povitrpustok.testutil

import com.biblia.povitrpustok.domain.model.Highlight
import com.biblia.povitrpustok.domain.model.Note
import com.biblia.povitrpustok.domain.model.NoteWithTags
import com.biblia.povitrpustok.domain.model.Tag
import com.biblia.povitrpustok.domain.model.VerseAnchor
import com.biblia.povitrpustok.domain.repository.AnnotationRepository
import java.util.UUID
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map

/**
 * In-memory [AnnotationRepository] for ViewModel tests (S1-12): the same
 * soft-delete and one-per-anchor semantics as
 * [com.biblia.povitrpustok.data.app.AnnotationRepositoryImpl], without Room.
 */
class FakeAnnotationRepository : AnnotationRepository {

    /** All notes ever saved, tombstones included (id → note). */
    val notes = MutableStateFlow<Map<String, Note>>(emptyMap())

    /** All highlights ever saved, tombstones included (anchor → highlight). */
    val highlights = MutableStateFlow<Map<VerseAnchor, Highlight>>(emptyMap())

    /** All tags, tombstones included (id → tag). */
    val tags = MutableStateFlow<Map<String, Tag>>(emptyMap())

    /** The note ↔ tag join graph (noteId → set of tagIds). */
    val joins = MutableStateFlow<Map<String, Set<String>>>(emptyMap())

    private var clock = 1L

    override fun observeNotes(): Flow<List<Note>> =
        notes.map { map -> map.values.filter { it.deletedAt == null } }

    override fun observeNotesForChapter(bookId: String, chapterPosition: Int): Flow<List<Note>> =
        notes.map { map ->
            map.values.filter {
                it.deletedAt == null &&
                    it.bookId == bookId &&
                    it.chapterPosition == chapterPosition
            }
        }

    override fun observeNotesWithTags(): Flow<List<NoteWithTags>> =
        notes.map { map ->
            map.values.filter { it.deletedAt == null }.map { note ->
                NoteWithTags(
                    note = note,
                    tags = joins.value[note.id].orEmpty()
                        .mapNotNull { id -> tags.value[id] }
                        .filter { it.deletedAt == null }
                )
            }
        }

    override suspend fun noteFor(anchor: VerseAnchor): Note? =
        notes.value.values.firstOrNull {
            it.deletedAt == null && it.anchor == anchor
        }

    override suspend fun saveNote(anchor: VerseAnchor, chapterNumber: Int, body: String): Note {
        clock += 1
        val now = clock
        val existing = notes.value.values.firstOrNull { it.anchor == anchor && it.deletedAt == null }
        val tombstoned = notes.value.values.firstOrNull { it.anchor == anchor && it.deletedAt != null }
        val note = when {
            existing != null -> existing.copy(body = body, updatedAt = now)
            tombstoned != null -> tombstoned.copy(body = body, updatedAt = now, deletedAt = null)
            else -> Note(
                id = UUID.randomUUID().toString(),
                anchor = anchor,
                chapterNumber = chapterNumber,
                body = body,
                createdAt = now,
                updatedAt = now
            )
        }
        notes.value = notes.value + (note.id to note)
        return note
    }

    override suspend fun deleteNote(anchor: VerseAnchor) {
        clock += 1
        val now = clock
        notes.value = notes.value.mapValues { (_, note) ->
            if (note.anchor == anchor && note.deletedAt == null) {
                note.copy(deletedAt = now, updatedAt = now)
            } else {
                note
            }
        }
    }

    override fun observeHighlights(): Flow<List<Highlight>> =
        highlights.map { map -> map.values.filter { it.deletedAt == null } }

    override fun observeHighlightsForChapter(bookId: String, chapterPosition: Int): Flow<List<Highlight>> =
        highlights.map { map ->
            map.values.filter {
                it.deletedAt == null &&
                    it.bookId == bookId &&
                    it.chapterPosition == chapterPosition
            }
        }

    override suspend fun highlightFor(anchor: VerseAnchor): Highlight? =
        highlights.value[anchor]?.takeIf { it.deletedAt == null }

    override suspend fun setHighlight(anchor: VerseAnchor, chapterNumber: Int, color: Int): Highlight {
        clock += 1
        val now = clock
        val existing = highlights.value[anchor]
        val highlight = if (existing != null) {
            existing.copy(color = color, updatedAt = now, deletedAt = null)
        } else {
            Highlight(
                id = UUID.randomUUID().toString(),
                anchor = anchor,
                chapterNumber = chapterNumber,
                color = color,
                createdAt = now,
                updatedAt = now
            )
        }
        highlights.value = highlights.value + (anchor to highlight)
        return highlight
    }

    override suspend fun removeHighlight(anchor: VerseAnchor) {
        clock += 1
        val now = clock
        highlights.value[anchor]?.let { highlight ->
            if (highlight.deletedAt == null) {
                highlights.value = highlights.value +
                    (anchor to highlight.copy(deletedAt = now, updatedAt = now))
            }
        }
    }

    override fun observeTags(): Flow<List<Tag>> =
        tags.map { map -> map.values.filter { it.deletedAt == null }.sortedBy { it.name.lowercase() } }

    override suspend fun createTag(name: String): Tag? {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) throw IllegalArgumentException("A tag name cannot be empty")
        val existing = tags.value.values.firstOrNull {
            it.name.equals(trimmed, ignoreCase = true)
        }
        return when {
            existing == null -> {
                clock += 1
                val tag = Tag(
                    id = UUID.randomUUID().toString(),
                    name = trimmed,
                    createdAt = clock,
                    updatedAt = clock
                )
                tags.value = tags.value + (tag.id to tag)
                tag
            }
            existing.deletedAt != null -> {
                clock += 1
                val resurrected = existing.copy(updatedAt = clock, deletedAt = null)
                tags.value = tags.value + (resurrected.id to resurrected)
                resurrected
            }
            else -> null
        }
    }

    override suspend fun deleteTag(id: String) {
        clock += 1
        val now = clock
        tags.value[id]?.let { tag ->
            if (tag.deletedAt == null) {
                tags.value = tags.value + (id to tag.copy(deletedAt = now, updatedAt = now))
            }
        }
    }

    override suspend fun tagsForNote(noteId: String): List<Tag> =
        joins.value[noteId].orEmpty()
            .mapNotNull { id -> tags.value[id] }
            .filter { it.deletedAt == null }
            .sortedBy { it.name.lowercase() }

    override suspend fun attachTag(noteId: String, tagId: String) {
        joins.value = joins.value + (noteId to (joins.value[noteId].orEmpty() + tagId))
    }

    override suspend fun detachTag(noteId: String, tagId: String) {
        joins.value = joins.value + (noteId to (joins.value[noteId].orEmpty() - tagId))
    }
}
