package com.biblia.povitrpustok.data.app

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * A persisted verse highlight (S1-11).
 *
 * Same identity rules as [NoteEntity]: app-owned UUID [id], stable anchor
 * columns with a unique index (one highlight per anchor — changing the
 * colour updates the row), display-copy [chapterNumber], and
 * [updatedAt]/[deletedAt] tombstones for the export/merge format (S1-13).
 *
 * [color] is a stable palette index owned by the UI layer, not an ARGB
 * value: the persisted data must survive theme changes and be meaningful
 * in the export JSON without hard-coding Material colours into it.
 */
@Entity(
    tableName = "highlights",
    indices = [
        Index(
            name = "index_highlights_anchor",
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
data class HighlightEntity(
    @PrimaryKey
    val id: String,
    val bookId: String,
    val chapterPosition: Int,
    val verseStart: Int,
    val verseEnd: Int,
    val startOffset: Int,
    val endOffset: Int,
    val chapterNumber: Int,
    val color: Int,
    val createdAt: Long,
    val updatedAt: Long,
    val deletedAt: Long? = null
)
