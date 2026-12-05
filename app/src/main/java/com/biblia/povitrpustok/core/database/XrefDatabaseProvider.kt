package com.biblia.povitrpustok.core.database

/**
 * Read-only access to the bundled cross-reference asset (S1-08).
 *
 * The asset is a generated, gitignored SQLite file (`assets/xrefs/xrefs.sqlite`,
 * built by `tools/xrefs/`). It is prepared lazily exactly like the Bible
 * book databases and cached for the process lifetime.
 */
interface XrefDatabaseProvider {

    /**
     * Opens (preparing on first use) the cross-reference database and
     * returns a read-only handle. Repeated calls return the same handle.
     *
     * @throws com.biblia.povitrpustok.core.result.BibleDatabaseNotFoundException
     *   when this build carries no xref asset (generated tooling output).
     * @throws com.biblia.povitrpustok.core.result.CorruptBibleDatabaseException
     *   when the asset exists but cannot be opened as a valid database.
     */
    suspend fun open(): XrefDatabase

    /** Test/lifecycle operation; production keeps the cached handle. */
    fun close()
}
