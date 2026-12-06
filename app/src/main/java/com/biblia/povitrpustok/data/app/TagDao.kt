package com.biblia.povitrpustok.data.app

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

/**
 * Tag queries plus the note ↔ tag join (S1-11).
 *
 * Case-insensitive duplicate handling lives in the repository (a
 * `COLLATE NOCASE` lookup before insert); the unique index is the binary
 * backstop. Tag edits and deletes are soft (tombstones for S1-13), and
 * import uses conditional updates — no REPLACE anywhere, so the join
 * rows are never cascade-deleted behind the exporter's back.
 */
@Dao
interface TagDao {

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(entity: TagEntity): Long

    @Query(
        "SELECT * FROM tags WHERE deletedAt IS NULL " +
            "ORDER BY name COLLATE NOCASE ASC, id ASC"
    )
    fun observeActive(): Flow<List<TagEntity>>

    @Query(
        "SELECT * FROM tags WHERE name = :name COLLATE NOCASE LIMIT 1"
    )
    suspend fun getByNameAnyState(name: String): TagEntity?

    @Query(
        "SELECT EXISTS(SELECT 1 FROM tags WHERE id = :id)"
    )
    suspend fun existsById(id: String): Boolean

    @Query("UPDATE tags SET deletedAt = :timestamp, updatedAt = :timestamp WHERE id = :id AND deletedAt IS NULL")
    suspend fun softDeleteById(id: String, timestamp: Long): Int

    @Query(
        "UPDATE tags SET deletedAt = NULL, updatedAt = :timestamp WHERE id = :id AND deletedAt IS NOT NULL"
    )
    suspend fun resurrectById(id: String, timestamp: Long): Int

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun attachTag(join: NoteTagEntity): Long

    @Query(
        "DELETE FROM note_tags WHERE noteId = :noteId AND tagId = :tagId"
    )
    suspend fun detachTag(noteId: String, tagId: String): Int

    @Query(
        "SELECT tags.* FROM tags INNER JOIN note_tags ON note_tags.tagId = tags.id " +
            "WHERE note_tags.noteId = :noteId AND tags.deletedAt IS NULL " +
            "ORDER BY tags.name COLLATE NOCASE ASC, tags.id ASC"
    )
    suspend fun tagsForNote(noteId: String): List<TagEntity>

    /** Export reads every row, tombstones included (S1-13 merge input). */
    @Query("SELECT * FROM tags ORDER BY createdAt ASC, id ASC")
    suspend fun getAllForExport(): List<TagEntity>

    /** Export reads the full join graph (S1-13). */
    @Query("SELECT * FROM note_tags ORDER BY createdAt ASC, noteId ASC, tagId ASC")
    suspend fun getAllJoinsForExport(): List<NoteTagEntity>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertAllForImport(entities: List<TagEntity>)

    /** Import merge step: a newer export row wins over an older local row. */
    @Query(
        "UPDATE tags SET name = :name, createdAt = :createdAt, " +
            "updatedAt = :updatedAt, deletedAt = :deletedAt " +
            "WHERE id = :id AND updatedAt < :updatedAt"
    )
    suspend fun importUpdate(
        id: String,
        name: String,
        createdAt: Long,
        updatedAt: Long,
        deletedAt: Long?
    ): Int

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertAllJoinsForImport(joins: List<NoteTagEntity>)

    /** Import merge step for joins: a newer attach wins over an older one. */
    @Query(
        "UPDATE note_tags SET createdAt = :createdAt " +
            "WHERE noteId = :noteId AND tagId = :tagId AND createdAt < :createdAt"
    )
    suspend fun importUpdateJoin(noteId: String, tagId: String, createdAt: Long): Int
}
