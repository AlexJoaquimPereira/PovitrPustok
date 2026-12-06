package com.biblia.povitrpustok.data.app

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

/**
 * Verse-highlight queries (S1-11).
 *
 * One highlight per anchor (unique index): changing the colour updates
 * the row. The upsert path handles creation, recolouring and resurrecting
 * a tombstoned highlight with one conditional UPDATE + INSERT fallback,
 * which also keeps `updatedAt` semantics simple: any visible change
 * bumps the timestamp the export/merge format (S1-13) compares.
 */
@Dao
interface HighlightDao {

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(entity: HighlightEntity): Long

    @Query(
        "SELECT * FROM highlights WHERE deletedAt IS NULL " +
            "ORDER BY updatedAt DESC, id DESC"
    )
    fun observeActive(): Flow<List<HighlightEntity>>

    @Query(
        "SELECT * FROM highlights WHERE deletedAt IS NULL " +
            "AND bookId = :bookId AND chapterPosition = :chapterPosition " +
            "ORDER BY verseStart, verseEnd, id"
    )
    fun observeForChapter(bookId: String, chapterPosition: Int): Flow<List<HighlightEntity>>

    @Query(
        "SELECT * FROM highlights WHERE deletedAt IS NULL AND " +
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
    ): HighlightEntity?

    @Query(
        "UPDATE highlights SET color = :color, updatedAt = :updatedAt, deletedAt = NULL " +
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
        color: Int,
        updatedAt: Long
    ): Int

    @Query(
        "UPDATE highlights SET deletedAt = :timestamp, updatedAt = :timestamp " +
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
    @Query("SELECT * FROM highlights ORDER BY createdAt ASC, id ASC")
    suspend fun getAllForExport(): List<HighlightEntity>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertAllForImport(entities: List<HighlightEntity>)

    /** Import merge step: a newer export row wins over an older local row. */
    @Query(
        "UPDATE highlights SET " +
            "bookId = :bookId, chapterPosition = :chapterPosition, " +
            "verseStart = :verseStart, verseEnd = :verseEnd, " +
            "startOffset = :startOffset, endOffset = :endOffset, " +
            "chapterNumber = :chapterNumber, color = :color, " +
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
        color: Int,
        createdAt: Long,
        updatedAt: Long,
        deletedAt: Long?
    ): Int
}
