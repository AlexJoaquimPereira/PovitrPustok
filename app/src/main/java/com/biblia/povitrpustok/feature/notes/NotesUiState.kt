package com.biblia.povitrpustok.feature.notes

import com.biblia.povitrpustok.domain.model.NoteWithTags
import com.biblia.povitrpustok.domain.model.Tag

/**
 * Immutable Notes-screen state (S1-12): every active note with its active
 * tags, the filter chip set, and the search query. Mirror of
 * [com.biblia.povitrpustok.feature.bookmarks.BookmarksUiState].
 */
data class NotesUiState(
    val notes: List<NoteWithTags> = emptyList(),
    /** Active tags, for the filter chips. */
    val tags: List<Tag> = emptyList(),
    /** Selected filter tag id; null shows every note. */
    val selectedTagId: String? = null,
    /** Search query, matched against body (and tag names) case-insensitively. */
    val query: String = "",
    val bookNames: Map<String, String> = emptyMap(),
    val editionId: String = "",
    val isLoading: Boolean = true
) {
    /** Notes after the tag filter and the query. */
    val visibleNotes: List<NoteWithTags>
        get() {
            val byTag = selectedTagId?.let { selected ->
                notes.filter { note -> note.tags.any { it.id == selected } }
            } ?: notes
            if (query.isBlank()) return byTag
            val needle = query.trim()
            return byTag.filter { note ->
                note.body.contains(needle, ignoreCase = true) ||
                    note.tags.any { it.name.contains(needle, ignoreCase = true) }
            }
        }
}
