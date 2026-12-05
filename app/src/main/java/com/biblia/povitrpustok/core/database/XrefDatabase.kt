package com.biblia.povitrpustok.core.database

import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteException
import com.biblia.povitrpustok.core.result.BibleDatabaseAccessException

/**
 * Read-only handle to the bundled cross-reference asset (S1-08).
 *
 * Owns the canonical SQL for the `xrefs.sqlite` schema (S1-07):
 * `xref_books` maps OSIS abbreviations to corpus `books.id` with canonical
 * ordinals, `xref_refs` holds one row per directional reference with every
 * target normalized to a (book, ch1, v1, book2, ch2, v2) range, and
 * `xref_meta` carries licence/attribution/source facts. The database is
 * never written and never mutated.
 */
class XrefDatabase internal constructor(
    internal val sqliteDatabase: SQLiteDatabase
) : AutoCloseable {

    /** One `xref_books` row. */
    data class BookRow(
        val osis: String,
        val bookId: String,
        val ordinal: Int,
        val testament: String
    )

    /** One `xref_refs` row; [toOrdinal2] differs only for cross-book ranges. */
    data class RefRow(
        val votes: Int,
        val toOrdinal: Int,
        val toCh1: Int,
        val toV1: Int,
        val toOrdinal2: Int,
        val toCh2: Int,
        val toV2: Int,
        val source: String
    )

    /**
     * The book table, in canonical ordinal order. Empty when the asset is
     * structurally damaged — callers treat that as a missing feature, not
     * as a silent data lie.
     */
    fun books(): List<BookRow> =
        query(
            "SELECT osis, book_id, ordinal, testament FROM xref_books ORDER BY ordinal",
            emptyArray()
        ) { cursor ->
            buildList {
                while (cursor.moveToNext()) {
                    add(
                        BookRow(
                            osis = cursor.getString(0),
                            bookId = cursor.getString(1),
                            ordinal = cursor.getInt(2),
                            testament = cursor.getString(3)
                        )
                    )
                }
            }
        }

    /**
     * References outgoing from one verse address, ranked by votes
     * descending with deterministic tie-breaking. The from-side index
     * (`idx_xref_refs_from`) covers this query exactly.
     */
    fun refsFrom(fromOrdinal: Int, fromChapter: Int, fromVerse: Int): List<RefRow> =
        query(
            """
            SELECT votes, to_ordinal, to_ch1, to_v1, to_ordinal2, to_ch2, to_v2, source
            FROM xref_refs
            WHERE from_ordinal = ? AND from_chapter = ? AND from_verse = ?
            ORDER BY votes DESC, to_ordinal, to_ch1, to_v1, to_ordinal2, to_ch2, to_v2, source
            """.trimIndent(),
            arrayOf(fromOrdinal.toString(), fromChapter.toString(), fromVerse.toString())
        ) { cursor ->
            buildList {
                while (cursor.moveToNext()) {
                    add(
                        RefRow(
                            votes = cursor.getInt(0),
                            toOrdinal = cursor.getInt(1),
                            toCh1 = cursor.getInt(2),
                            toV1 = cursor.getInt(3),
                            toOrdinal2 = cursor.getInt(4),
                            toCh2 = cursor.getInt(5),
                            toV2 = cursor.getInt(6),
                            source = cursor.getString(7)
                        )
                    )
                }
            }
        }

    /**
     * All references outgoing from a VERSE RANGE within one chapter, ranked
     * votes-descending (S1-10). Deduplication happens in the repository, so
     * each row keeps its OWN source label; the from-side index serves the
     * equality-equality-BETWEEN predicate as an index range scan. Used for
     * section-level parallel passages.
     */
    fun refsFromRange(
        fromOrdinal: Int,
        fromChapter: Int,
        verseStart: Int,
        verseEnd: Int,
        limit: Int
    ): List<RefRow> =
        query(
            """
            SELECT votes, to_ordinal, to_ch1, to_v1, to_ordinal2, to_ch2, to_v2, source
            FROM xref_refs
            WHERE from_ordinal = ? AND from_chapter = ? AND from_verse BETWEEN ? AND ?
            ORDER BY votes DESC, to_ordinal, to_ch1, to_v1, to_ordinal2, to_ch2, to_v2, source
            LIMIT ?
            """.trimIndent(),
            arrayOf(
                fromOrdinal.toString(),
                fromChapter.toString(),
                verseStart.toString(),
                verseEnd.toString(),
                limit.toString()
            )
        ) { cursor ->
            buildList {
                while (cursor.moveToNext()) {
                    add(
                        RefRow(
                            votes = cursor.getInt(0),
                            toOrdinal = cursor.getInt(1),
                            toCh1 = cursor.getInt(2),
                            toV1 = cursor.getInt(3),
                            toOrdinal2 = cursor.getInt(4),
                            toCh2 = cursor.getInt(5),
                            toV2 = cursor.getInt(6),
                            source = cursor.getString(7)
                        )
                    )
                }
            }
        }

    /** One `xref_meta` value, or null when absent. */
    fun metaValue(key: String): String? =
        query(
            "SELECT value FROM xref_meta WHERE key = ?",
            arrayOf(key)
        ) { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0) else null
        }

    override fun close() {
        try {
            sqliteDatabase.close()
        } catch (e: SQLiteException) {
            throw BibleDatabaseAccessException("xrefs", e)
        } catch (e: IllegalStateException) {
            // Double-close and similar lifecycle edges, matching query().
            throw BibleDatabaseAccessException("xrefs", e)
        }
    }

    private fun <T> query(
        sql: String,
        args: Array<String>,
        map: (Cursor) -> T
    ): T =
        try {
            sqliteDatabase.rawQuery(sql, args).use { cursor -> map(cursor) }
        } catch (e: SQLiteException) {
            throw BibleDatabaseAccessException("xrefs", e)
        } catch (e: IllegalStateException) {
            throw BibleDatabaseAccessException("xrefs", e)
        }
}
