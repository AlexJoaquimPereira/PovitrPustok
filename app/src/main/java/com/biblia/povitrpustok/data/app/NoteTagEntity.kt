package com.biblia.povitrpustok.data.app

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * The note ↔ tag join (S1-11).
 *
 * Composite primary key, both sides `CASCADE`: deleting a note row
 * outright (or a tag, if a future policy goes hard-delete) cannot leave
 * dangling join rows. Soft deletes do NOT touch this table — a deleted
 * note keeps its join rows so the export/merge format (S1-13) can
 * reconstruct the full graph; active-note queries filter by
 * `deletedAt IS NULL` instead.
 */
@Entity(
    tableName = "note_tags",
    primaryKeys = ["noteId", "tagId"],
    foreignKeys = [
        ForeignKey(
            entity = NoteEntity::class,
            parentColumns = ["id"],
            childColumns = ["noteId"],
            onDelete = ForeignKey.CASCADE
        ),
        ForeignKey(
            entity = TagEntity::class,
            parentColumns = ["id"],
            childColumns = ["tagId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [
        Index("noteId"),
        Index("tagId")
    ]
)
data class NoteTagEntity(
    val noteId: String,
    val tagId: String,
    val createdAt: Long
)
