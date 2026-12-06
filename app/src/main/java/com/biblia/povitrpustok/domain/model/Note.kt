package com.biblia.povitrpustok.domain.model

/**
 * A verse note (S1-11).
 *
 * [id] is a UUID owned by the app database; the stable content identity is
 * [anchor] (book id + chapter position + source verse range + offsets).
 * Corpus row ids are deliberately absent — they change when the assets are
 * regenerated, so they can never be user-data identity. One note exists per
 * anchor; editing updates the same row.
 *
 * [chapterNumber] is a display copy only. [deletedAt] is the tombstone the
 * export/merge format (S1-13) reads: deleting a note keeps the row.
 */
data class Note(
    val id: String,
    val anchor: VerseAnchor,
    val chapterNumber: Int,
    val body: String,
    val createdAt: Long,
    val updatedAt: Long = createdAt,
    val deletedAt: Long? = null
) {
    val bookId: String get() = anchor.bookId
    val chapterPosition: Int get() = anchor.chapterPosition
    val verseStart: Int get() = anchor.verseStart
    val verseEnd: Int get() = anchor.verseEnd

    /**
     * Reader navigation destination (mirrors [Bookmark.toReaderDestination]):
     * open the full chapter at the noted verse.
     */
    fun toReaderDestination(): ReaderDestination =
        ReaderDestination(
            bookId = anchor.bookId,
            chapterPosition = anchor.chapterPosition,
            targetVerseNumber = anchor.verseStart
        )
}
