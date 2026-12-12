package com.biblia.povitrpustok.domain.repository

import com.biblia.povitrpustok.domain.model.UserDataImportResult
import java.io.InputStream
import java.io.OutputStream

/**
 * The user-data backup boundary (S1-13): a versioned JSON document written to
 * a caller-owned stream and merged back from one.
 *
 * The streams are the seam that keeps the UI free of storage details: the
 * screen opens the file the user picked through the Storage Access Framework
 * and hands the stream over; the data layer owns the format. Implementations
 * read or write but **never close** the stream — the caller owns it and always
 * closes it — and both calls may throw. Import failures surface as
 * [com.biblia.povitrpustok.data.app.UserDataImportException] when the document
 * is invalid and the database is untouched.
 */
interface UserDataTransfer {

    /** Writes every user-owned row, tombstones included, as UTF-8 JSON. */
    suspend fun export(output: OutputStream)

    /** Merges the document from [input] into the database (newer wins). */
    suspend fun import(input: InputStream): UserDataImportResult
}
