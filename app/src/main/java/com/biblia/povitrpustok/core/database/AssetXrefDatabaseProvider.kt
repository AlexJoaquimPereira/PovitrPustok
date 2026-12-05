package com.biblia.povitrpustok.core.database

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteException
import com.biblia.povitrpustok.core.result.BibleDatabaseNotFoundException
import com.biblia.povitrpustok.core.result.CorruptBibleDatabaseException
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Asset-backed [XrefDatabaseProvider] (S1-08).
 *
 * Same strategy as [AssetBibleDatabaseProvider], for the single
 * cross-reference asset: copy `assets/xrefs/xrefs.sqlite` to
 * `filesDir/xrefs/xrefs.sqlite` on first use, trust an existing copy only
 * when its version marker matches, `PRAGMA quick_check` passes and the
 * required tables are present, and publish crash-safely (fsync + atomic
 * rename of the database before the marker).
 */
@Singleton
class AssetXrefDatabaseProvider @Inject constructor(
    @ApplicationContext private val context: Context,
    private val assetSource: BibleAssetSource
) : XrefDatabaseProvider {

    /**
     * Convenience constructor for non-DI callers/tests. Production uses the
     * injectable constructor with a platform [BibleAssetSource].
     */
    constructor(context: Context) : this(
        context,
        BibleAssetSource { assetPath -> context.assets.open(assetPath) }
    )

    private val mutex = Mutex()
    private var cached: XrefDatabase? = null
    private var closed = false

    override suspend fun open(): XrefDatabase =
        withContext(Dispatchers.IO) {
            mutex.withLock {
                check(!closed) { "XrefDatabaseProvider is closed." }
                cached?.let { return@withLock it }
                val database = prepare()
                cached = database
                database
            }
        }

    override fun close() {
        // Synchronized with open and terminal, mirroring the bible provider.
        runBlocking {
            mutex.withLock {
                if (closed) return@withLock
                closed = true
                cached?.close()
                cached = null
            }
        }
    }

    private fun prepare(): XrefDatabase {
        val directory = File(context.filesDir, XREFS_DIRECTORY).apply { mkdirs() }
        val databaseFile = File(directory, DATABASE_NAME)
        val markerFile = File(directory, MARKER_NAME)
        val tempFile = File(directory, TEMP_NAME)
        val markerTempFile = File(directory, MARKER_TEMP_NAME)

        if (markerMatches(markerFile) && isValidDatabase(databaseFile)) {
            openReadOnly(databaseFile)?.let { return it }
            // Validated but unopenable: fall through to one recovery attempt.
        }

        // Missing, stale, corrupt, or unopenable: replace it exactly once.
        discard(databaseFile, markerFile, tempFile, markerTempFile)
        publishFromAsset(databaseFile, markerFile, tempFile, markerTempFile)

        return openReadOnly(databaseFile) ?: run {
            discard(databaseFile, markerFile, tempFile, markerTempFile)
            throw CorruptBibleDatabaseException(ASSET_NAME, null)
        }
    }

    /** Copies the packaged asset to a validated, fsynced temp file and publishes it. */
    private fun publishFromAsset(
        databaseFile: File,
        markerFile: File,
        tempFile: File,
        markerTempFile: File
    ) {
        try {
            val input = try {
                assetSource.open(ASSET_NAME)
            } catch (e: IOException) {
                throw BibleDatabaseNotFoundException(ASSET_NAME, e)
            }
            input.use { source ->
                FileOutputStream(tempFile).use { output ->
                    source.copyTo(output)
                    output.flush()
                    // Make the bytes durable before they can become canonical.
                    output.fd.sync()
                }
            }

            if (!isValidDatabase(tempFile)) {
                throw CorruptBibleDatabaseException(ASSET_NAME, null)
            }

            moveAtomically(tempFile, databaseFile)
            writeMarkerAtomically(markerFile, markerTempFile)
        } catch (e: IOException) {
            throw BibleDatabaseNotFoundException(ASSET_NAME, e)
        } finally {
            tempFile.delete()
            markerTempFile.delete()
        }
    }

    /**
     * True only when the internal copy is structurally sound: readable with
     * the expected schema and passing SQLite's quick integrity check.
     */
    private fun isValidDatabase(file: File): Boolean {
        if (!file.isFile || file.length() == 0L) return false
        return try {
            SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READONLY).use { database ->
                if (!quickCheckPasses(database)) return false
                requiredTablesPresent(database)
            }
        } catch (e: RuntimeException) {
            // SQLiteException (corrupt/not a database) and any other runtime
            // failure while inspecting the file mean it cannot be trusted.
            false
        }
    }

    private fun quickCheckPasses(database: SQLiteDatabase): Boolean =
        database.rawQuery("PRAGMA quick_check", null).use { cursor ->
            cursor.moveToFirst() && cursor.getString(0).equals("ok", ignoreCase = true)
        }

    private fun requiredTablesPresent(database: SQLiteDatabase): Boolean =
        database.rawQuery(
            "SELECT name FROM sqlite_master WHERE type = 'table' AND name IN (?, ?, ?)",
            REQUIRED_TABLES.toTypedArray()
        ).use { cursor ->
            val found = buildSet {
                while (cursor.moveToNext()) add(cursor.getString(0))
            }
            found.containsAll(REQUIRED_TABLES)
        }
    // Index presence is not checked here (unlike the bible provider's fuller
    // schema check): the xref asset is a generated artifact whose indexes are
    // asserted by tools/xrefs/validate_xrefs.py; a damaged index degrades to
    // a table scan, not to wrong data.

    private fun openReadOnly(databaseFile: File): XrefDatabase? =
        try {
            XrefDatabase(
                SQLiteDatabase.openDatabase(databaseFile.path, null, SQLiteDatabase.OPEN_READONLY)
            )
        } catch (e: SQLiteException) {
            null
        }

    private fun markerMatches(markerFile: File): Boolean =
        markerFile.isFile &&
            runCatching { markerFile.readText() }.getOrNull() == appVersionCode().toString()

    private fun writeMarkerAtomically(markerFile: File, markerTempFile: File) {
        FileOutputStream(markerTempFile).use { output ->
            output.write(appVersionCode().toString().toByteArray(Charsets.UTF_8))
            output.flush()
            output.fd.sync()
        }
        moveAtomically(markerTempFile, markerFile)
    }

    private fun moveAtomically(source: File, target: File) {
        try {
            Files.move(
                source.toPath(),
                target.toPath(),
                StandardCopyOption.ATOMIC_MOVE,
                StandardCopyOption.REPLACE_EXISTING
            )
        } catch (e: AtomicMoveNotSupportedException) {
            Files.move(source.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    }

    private fun discard(
        databaseFile: File,
        markerFile: File,
        tempFile: File,
        markerTempFile: File
    ) {
        databaseFile.delete()
        markerFile.delete()
        tempFile.delete()
        markerTempFile.delete()
    }

    @Suppress("DEPRECATION")
    private fun appVersionCode(): Int = try {
        context.packageManager.getPackageInfo(context.packageName, 0).versionCode
    } catch (e: Exception) {
        0
    }

    private companion object {
        const val ASSET_NAME = "xrefs/xrefs.sqlite"
        const val XREFS_DIRECTORY = "xrefs"
        const val DATABASE_NAME = "xrefs.sqlite"
        const val MARKER_NAME = "xrefs.version"
        const val TEMP_NAME = "xrefs.sqlite.tmp"
        const val MARKER_TEMP_NAME = "xrefs.version.tmp"

        /** Every generated xref asset must expose the full read schema. */
        val REQUIRED_TABLES = listOf("xref_books", "xref_refs", "xref_meta")
    }
}
