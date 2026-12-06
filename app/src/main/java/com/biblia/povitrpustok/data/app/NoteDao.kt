package com.biblia.povitrpustok.data.app

import androidx.room.Dao
import androidx.room.Embedded
import androidx.room.Insert
import androidx.room.Junction
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Relation
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

/**
 * Active note with its joined tags (S1-12 list/filter projection). The
 * junction may attach tombstoned tags — the repository filters them so the
 * domain shape stays active-only.
 */
data class NoteWithTags(
    @Embedded val note: NoteEntity,
    @Relation(
        parentColumn = "id",
        entityColumn = "id",
        associateBy = Junction(
            value = NoteTagEntity::class,
            parentColumn = "noteId",
            entityColumn = "tagId"
        )
    )
    val tags: List<TagEntity>
)

/**
 * Verse-note queries (S1-11).
 *
 * Edits go through explicit [Query] UPDATEs, never `@Insert(REPLACE)`:
 * REPLACE deletes and re-inserts the row, and the `note_tags` foreign key
 * would cascade-delete the note's tag joins on every edit. Active-note
 * queries filter `deletedAt IS NULL`; the export/merge path (S1-13) reads
 * the full table including tombstones.
 */
@Dao
interface NoteDao {

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(entity: NoteEntity): Long

    @Query(
        "SELECT * FROM notes WHERE deletedAt IS NULL " +
            "ORDER BY updatedAt DESC, id DESC"
    )
    fun observeActive(): Flow<List<NoteEntity>>

    @Query(
        "SELECT * FROM notes WHERE deletedAt IS NULL " +
            "AND bookId = :bookId AND chapterPosition = :chapterPosition " +
            "ORDER BY verseStart, verseEnd, id"
    )
    fun observeForChapter(bookId: String, chapterPosition: Int): Flow<List<NoteEntity>>

    @Query(
        "SELECT * FROM notes WHERE deletedAt IS NULL AND " +
            "bookId = :bookId AND chapterPosition = :chapterPosition AND " +
            "verseStart = :verseStart AND verseEnd = :verseEnd AND " +
            "startOffset = :startOffset AND endOffset = :endOffset LIMIT 1"
    )
    suspend fun getByAnchor(
        bookId: String,
        chapterPosition: Int,
        verseStart: Int,
        verseEnd: Int,
        startOffset: Int,
        endOffset: Int
    ): NoteEntity?

    @Query(
        "SELECT EXISTS(SELECT 1 FROM notes WHERE id = :id)"
    )
    suspend fun existsById(id: String): Boolean

    @Query("UPDATE notes SET body = :body, updatedAt = :updatedAt WHERE id = :id")
    suspend fun updateBody(id: String, body: String, updatedAt: Long): Int

    /**
     * Anchor-keyed save: creates nothing, but writes body/chapterNumber and
     * clears the tombstone on whichever row owns the anchor — active edit,
     * or resurrect of a deleted note (F1-08 blocker fix: saving after
     * deleting must not NPE on the still-occupied unique anchor index).
     * Mirrors [HighlightDao.upsertByAnchor]. Returns the matched row count.
     */
    @Query(
        "UPDATE notes SET body = :body, chapterNumber = :chapterNumber, " +
            "updatedAt = :updatedAt, deletedAt = NULL " +
            "WHERE bookId = :bookId AND chapterPosition = :chapterPosition AND " +
            "verseStart = :verseStart AND verseEnd = :verseEnd AND " +
            "startOffset = :startOffset AND endOffset = :endOffset"
    )
    suspend fun upsertByAnchor(
        bookId: String,
        chapterPosition: Int,
        verseStart: Int,
        verseEnd: Int,
        startOffset: Int,
        endOffset: Int,
        chapterNumber: Int,
        body: String,
        updatedAt: Long
    ): Int

    @Query(
        "UPDATE notes SET deletedAt = :timestamp, updatedAt = :timestamp " +
            "WHERE deletedAt IS NULL AND " +
            "bookId = :bookId AND chapterPosition = :chapterPosition AND " +
            "verseStart = :verseStart AND verseEnd = :verseEnd AND " +
            "startOffset = :startOffset AND endOffset = :endOffset"
    )
    suspend fun softDeleteByAnchor(
        bookId: String,
        chapterPosition: Int,
        verseStart: Int,
        verseEnd: Int,
        startOffset: Int,
        endOffset: Int,
        timestamp: Long
    ): Int

    /** Export reads every row, tombstones included (S1-13 merge input). */
    @Query("SELECT * FROM notes ORDER BY createdAt ASC, id ASC")
    suspend fun getAllForExport(): List<NoteEntity>

    /**
     * Active notes with their tags in one query (S1-12 list/filter; no N+1).
     * The junction may attach tombstoned tags — the repository filters them
     * so the domain shape stays active-only.
     */
    @Transaction
    @Query(
        "SELECT * FROM notes WHERE deletedAt IS NULL " +
            "ORDER BY updatedAt DESC, id DESC"
    )
    fun observeActiveWithTags(): Flow<List<NoteWithTags>>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertAllForImport(entities: List<NoteEntity>)

    /**
     * Import merge step: a newer export row wins over an older local row.
     * Conditional UPDATE, so no REPLACE (and therefore no join cascade).
     */
    @Query(
        "UPDATE notes SET " +
            "bookId = :bookId, chapterPosition = :chapterPosition, " +
            "verseStart = :verseStart, verseEnd = :verseEnd, " +
            "startOffset = :startOffset, endOffset = :endOffset, " +
            "chapterNumber = :chapterNumber, body = :body, " +
            "createdAt = :createdAt, updatedAt = :updatedAt, deletedAt = :deletedAt " +
            "WHERE id = :id AND updatedAt < :updatedAt"
    )
    suspend fun importUpdate(
        id: String,
        bookId: String,
        chapterPosition: Int,
        verseStart: Int,
        verseEnd: Int,
        startOffset: Int,
        endOffset: Int,
        chapterNumber: Int,
        body: String,
        createdAt: Long,
        updatedAt: Long,
        deletedAt: Long?
    ): Int
}
