package com.biblia.povitrpustok.domain.model

/**
 * A note together with its active tags (S1-12): the shape the Notes screen
 * lists, filters and searches. Tombstoned tags never appear here.
 */
data class NoteWithTags(
    val note: Note,
    val tags: List<Tag>
) {
    val id: String get() = note.id
    val anchor: VerseAnchor get() = note.anchor
    val body: String get() = note.body
}
