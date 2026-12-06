package com.biblia.povitrpustok.data.app

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * A persisted verse note (S1-11).
 *
 * [id] is an app-owned UUID; the stable content identity is the anchor
 * columns (book id + chapter position + source verse range + offsets),
 * enforced by a unique index — one note per anchor, edited in place.
 * No corpus row ids are stored: they change when the prepared assets are
 * regenerated.
 *
 * [chapterNumber] is a display copy captured at creation time; [updatedAt]
 * and [deletedAt] are the tombstones the export/merge format reads
 * (S1-13): a deleted note keeps its row so a later import cannot
 * resurrect it. [startOffset]/[endOffset] stay 0 for verse-level notes
 * and are reserved for future rendered-text annotations.
 */
@Entity(
    tableName = "notes",
    indices = [
        Index(
            name = "index_notes_anchor",
            value = [
                "bookId",
                "chapterPosition",
                "verseStart",
                "verseEnd",
                "startOffset",
                "endOffset"
            ],
            unique = true
        )
    ]
)
data class NoteEntity(
    @PrimaryKey
    val id: String,
    val bookId: String,
    val chapterPosition: Int,
    val verseStart: Int,
    val verseEnd: Int,
    val startOffset: Int,
    val endOffset: Int,
    val chapterNumber: Int,
    val body: String,
    val createdAt: Long,
    val updatedAt: Long,
    val deletedAt: Long? = null
)
