package com.biblia.povitrpustok.data.app

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * A persisted user tag (S1-11).
 *
 * Tags are labels the user manages once and attaches to notes through
 * [NoteTagEntity]. The name is unique case-insensitively for sequential
 * creates (the repository looks the name up with `COLLATE NOCASE` first;
 * the binary unique index is the backstop — truly concurrent
 * case-variant inserts and the UUID-keyed import can still land both).
 * [createdAt]/[updatedAt]/[deletedAt] follow the tombstone conventions the
 * export/merge format reads (S1-13). Renaming updates [updatedAt]; deleting
 * is soft so a later import cannot resurrect the tag.
 */
@Entity(
    tableName = "tags",
    indices = [
        Index(
            name = "index_tags_name",
            value = ["name"],
            unique = true
        )
    ]
)
data class TagEntity(
    @PrimaryKey
    val id: String,
    val name: String,
    val createdAt: Long,
    val updatedAt: Long,
    val deletedAt: Long? = null
)
