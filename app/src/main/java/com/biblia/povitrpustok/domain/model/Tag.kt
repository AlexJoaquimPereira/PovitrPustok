package com.biblia.povitrpustok.domain.model

/**
 * A user-managed tag (S1-11).
 *
 * Tags are labels the user creates once and attaches to notes through
 * [com.biblia.povitrpustok.domain.repository.AnnotationRepository]. Names are
 * unique case-insensitively. [deletedAt] is the tombstone the export/merge
 * format (S1-13) reads: deleting a tag keeps the row.
 */
data class Tag(
    val id: String,
    val name: String,
    val createdAt: Long,
    val updatedAt: Long = createdAt,
    val deletedAt: Long? = null
)
