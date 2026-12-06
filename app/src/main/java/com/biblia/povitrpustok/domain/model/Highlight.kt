package com.biblia.povitrpustok.domain.model

/**
 * A verse highlight (S1-11).
 *
 * Same identity rules as [Note]: app-owned UUID [id] plus the stable
 * [VerseAnchor]. One highlight exists per anchor — recolouring updates the
 * row, removing tombstones it rather than deleting it, so the export/merge
 * format (S1-13) can reconcile later imports.
 *
 * [color] is a stable palette index owned by the UI layer (S1-12 maps it to
 * Material colours); the persisted value must survive theme changes and stay
 * meaningful in the export JSON.
 */
data class Highlight(
    val id: String,
    val anchor: VerseAnchor,
    val chapterNumber: Int,
    val color: Int,
    val createdAt: Long,
    val updatedAt: Long = createdAt,
    val deletedAt: Long? = null
) {
    val bookId: String get() = anchor.bookId
    val chapterPosition: Int get() = anchor.chapterPosition
    val verseStart: Int get() = anchor.verseStart
    val verseEnd: Int get() = anchor.verseEnd
}
