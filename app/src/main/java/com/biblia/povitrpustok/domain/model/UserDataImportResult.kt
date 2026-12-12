package com.biblia.povitrpustok.domain.model

/**
 * Per-section outcome of merging a user-data backup (S1-13).
 *
 * The counts are deliberately split so the UI can distinguish a restore from
 * a no-op re-import: [rowsInserted] and [rowsUpdated] changed the database,
 * [skippedDuplicates] left local rows untouched, and [anchorCollisions] were
 * discarded because a local row already owned the identity slot. Collisions
 * are never silently merged — see `UserDataExporter`.
 */
data class UserDataImportResult(
    /** Rows written into empty slots (reading state included). */
    val rowsInserted: Int,
    /** Existing rows overwritten because the imported row was newer. */
    val rowsUpdated: Int,
    /**
     * Imported rows left untouched: same UUID, and the local row has an
     * equal-or-newer `updatedAt`.
     */
    val skippedDuplicates: Int,
    /**
     * Imported rows discarded because their identity slot was already owned
     * by a local row: a different UUID on the same anchor — or, for tags,
     * the same unique name. The local row wins.
     */
    val anchorCollisions: Int,
    /** Join rows the file offered, before the endpoint guard. */
    val joinsOffered: Int,
    /** Join rows actually applied (both endpoints exist locally). */
    val joinsApplied: Int,
    /** Applied join rows whose local attach was older. */
    val joinsUpdated: Int
)
