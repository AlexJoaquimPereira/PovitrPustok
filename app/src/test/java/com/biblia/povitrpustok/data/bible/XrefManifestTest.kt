package com.biblia.povitrpustok.data.bible

import android.database.sqlite.SQLiteDatabase
import com.biblia.povitrpustok.domain.model.BibleCatalog
import com.google.gson.FieldNamingPolicy
import com.google.gson.Gson
import com.google.gson.annotations.SerializedName
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Contract for the committed cross-reference artifacts (S1-07).
 *
 * Two files carry the pipeline's metadata without any bulk reference data:
 * `tools/xrefs/xrefs-manifest.json` (hashes/counts/licence/attribution for
 * the gitignored asset) and `tools/xrefs/osis_book_map.json` (the checked-in
 * OSIS -> books.id map). This test validates them against each other and
 * against [BibleCatalog]; the generated asset itself is checked only when
 * the pipeline has been run locally (assumeTrue, like EditionManifestTest).
 */
@RunWith(RobolectricTestRunner::class)
class XrefManifestTest {

    // -- committed manifest --------------------------------------------------

    @Test
    fun manifest_metadata_is_complete_and_current() {
        val manifest = readManifest()
        assertEquals(1, manifest.format)
        assertTrue(manifest.sourceUrl.startsWith("https://a.openbible.info/"))
        assertTrue(manifest.sourceSha256.length == 64)
        assertTrue("source date must be ISO", Regex("\\d{4}-\\d{2}-\\d{2}").matches(manifest.sourceDate))
        assertEquals("CC-BY-4.0", manifest.licence)
        assertTrue("OpenBible.info attribution required", manifest.attribution.contains("OpenBible.info"))
        assertTrue(manifest.attribution.contains("CC BY 4.0"))
        assertEquals("CC0-1.0", manifest.curatedLicence)
        assertTrue(manifest.curatedAttribution.contains("CC0"))
        assertEquals(73, manifest.bookCount)
        assertTrue("openbible rows", manifest.openbibleRows > 300_000)
        assertTrue("curated rows", manifest.curatedRows > 0)
        assertTrue("filtered negative rows", manifest.filteredNegativeRows > 0)
        assertEquals(manifest.openbibleRows + manifest.curatedRows, manifest.totalRows)
        assertTrue(manifest.schemaFingerprint.length == 64)
        assertTrue(manifest.aggregateSha256.length == 64)
        assertTrue(manifest.sha256.length == 64)
        assertTrue(manifest.bytes > 0)
    }

    @Test
    fun osis_map_covers_the_whole_canon_exactly() {
        val map = readMap()
        assertEquals(1, map.format)
        assertEquals(73, map.books.size)
        assertEquals((1..73).toList(), map.books.map { it.ordinal })
        assertEquals(73, map.books.map { it.bookId }.toSet().size)
        assertEquals(73, map.books.map { it.osis }.toSet().size)
        val catalogIds = BibleCatalog.books.map { it.id }.toSet()
        assertEquals(catalogIds, map.books.map { it.bookId }.toSet())
        // Exactly the 7 deuterocanonical books have no OpenBible coverage.
        val deuterocanonOsises = setOf("Tob", "Jdt", "Wis", "Sir", "Bar", "1Macc", "2Macc")
        val openbibleBooks = map.books.filter { it.osis !in deuterocanonOsises }
        assertEquals(66, openbibleBooks.size)
        assertEquals(
            catalogIds - setOf(
                "Tobit", "Judit", "Zannvaiechem_Pustok", "Sirakachem_Pustok",
                "Barukachem_Pustak", "Makabeusachem_Poilem_Pustok",
                "Makabeusachem_Dusrem_Pustok"
            ),
            openbibleBooks.map { it.bookId }.toSet()
        )
        for (book in map.books) {
            assertTrue("testament must be old/new", book.testament in setOf("old", "new"))
        }
    }

    // -- generated asset (present only where the pipeline ran) ---------------

    @Test
    fun asset_agrees_with_the_manifest_when_present() {
        val manifest = readManifest()
        val asset = assetFile()
        assumeTrue(asset.isFile)
        assertEquals(manifest.bytes, asset.length())
        SQLiteDatabase.openDatabase(asset.path, null, SQLiteDatabase.OPEN_READONLY).use { db ->
            val counts = db.rawQuery(
                "SELECT " +
                    "(SELECT COUNT(*) FROM xref_refs), " +
                    "(SELECT COUNT(*) FROM xref_refs WHERE source = 'openbible'), " +
                    "(SELECT COUNT(*) FROM xref_refs WHERE source = 'curated'), " +
                    "(SELECT COUNT(*) FROM xref_books), " +
                    "(SELECT COUNT(*) FROM xref_refs WHERE votes < 0)",
                null
            ).use { cursor ->
                cursor.moveToFirst()
                listOf(
                    cursor.getLong(0), cursor.getLong(1), cursor.getLong(2),
                    cursor.getLong(3), cursor.getLong(4)
                )
            }
            assertEquals(listOf<Long>(
                manifest.totalRows.toLong(),
                manifest.openbibleRows.toLong(),
                manifest.curatedRows.toLong(),
                manifest.bookCount.toLong(),
                0L
            ), counts)
            val meta = db.rawQuery(
                "SELECT key, value FROM xref_meta WHERE key IN " +
                    "('source_date', 'licence', 'attribution')", null
            ).use { cursor ->
                buildMap {
                    while (cursor.moveToNext()) put(cursor.getString(0), cursor.getString(1))
                }
            }
            assertEquals(manifest.sourceDate, meta["source_date"])
            assertEquals(manifest.licence, meta["licence"])
            assertEquals(manifest.attribution, meta["attribution"])
        }
    }

    @Test
    fun asset_spot_references_match_the_upstream_sample_when_present() {
        val asset = assetFile()
        assumeTrue(asset.isFile)
        SQLiteDatabase.openDatabase(asset.path, null, SQLiteDatabase.OPEN_READONLY).use { db ->
            val genOrdinal = ordinalOf(db, "Gen")
            val isaOrdinal = ordinalOf(db, "Isa")
            val votes = db.rawQuery(
                "SELECT votes FROM xref_refs WHERE from_ordinal = ? AND from_chapter = 1 " +
                    "AND from_verse = 1 AND to_ordinal = ? AND to_ch1 = 45 AND to_v1 = 18",
                arrayOf(genOrdinal.toString(), isaOrdinal.toString())
            ).use { cursor -> if (cursor.moveToFirst()) cursor.getInt(0) else -1 }
            assertEquals("Gen.1.1 -> Isa.45.18", 254, votes)

            val colOrdinal = ordinalOf(db, "Col")
            val rangeRows = db.rawQuery(
                "SELECT COUNT(*) FROM xref_refs WHERE from_ordinal = ? AND to_ordinal = ? " +
                    "AND to_ch1 = 1 AND to_v1 = 16 AND to_ch2 = 1 AND to_v2 = 17",
                arrayOf(genOrdinal.toString(), colOrdinal.toString())
            ).use { cursor ->
                cursor.moveToFirst(); cursor.getInt(0)
            }
            assertTrue("Gen.1.1 -> Col.1.16-Col.1.17 must exist", rangeRows == 1)
        }
    }

    private fun ordinalOf(db: SQLiteDatabase, osis: String): Int =
        db.rawQuery("SELECT ordinal FROM xref_books WHERE osis = ?", arrayOf(osis)).use { cursor ->
            cursor.moveToFirst(); cursor.getInt(0)
        }

    // -- helpers -------------------------------------------------------------

    private data class Manifest(
        val format: Int,
        @SerializedName("source_url") val sourceUrl: String,
        @SerializedName("source_sha256") val sourceSha256: String,
        @SerializedName("source_date") val sourceDate: String,
        val licence: String,
        val attribution: String,
        @SerializedName("curated_licence") val curatedLicence: String,
        @SerializedName("curated_attribution") val curatedAttribution: String,
        @SerializedName("book_count") val bookCount: Int,
        @SerializedName("openbible_rows") val openbibleRows: Int,
        @SerializedName("curated_rows") val curatedRows: Int,
        @SerializedName("filtered_negative_rows") val filteredNegativeRows: Int,
        @SerializedName("total_rows") val totalRows: Int,
        @SerializedName("schema_fingerprint") val schemaFingerprint: String,
        @SerializedName("aggregate_sha256") val aggregateSha256: String,
        val bytes: Long,
        val sha256: String
    )

    private data class BookMap(
        val format: Int,
        val books: List<BookEntry>
    )

    private data class BookEntry(
        val osis: String,
        @SerializedName("book_id") val bookId: String,
        val ordinal: Int,
        val testament: String
    )

    private fun readManifest(): Manifest =
        Gson().fromJson(
            toolsFile("xrefs-manifest.json").readText(),
            Manifest::class.java
        )

    private fun readMap(): BookMap =
        Gson().fromJson(
            toolsFile("osis_book_map.json").readText(),
            BookMap::class.java
        )

    /** Walks up from the working directory to the repository root (rights-register style). */
    private fun repoRoot(): File {
        var dir = File(System.getProperty("user.dir")!!)
        while (dir != null && !File(dir, "settings.gradle.kts").isFile) {
            dir = dir.parentFile
        }
        return dir ?: error("repository root not found")
    }

    private fun toolsFile(name: String): File =
        File(repoRoot(), "tools/xrefs/$name").also { file ->
            assertTrue(file.isFile)
        }

    private fun assetFile(): File =
        File(repoRoot(), "app/src/main/assets/xrefs/xrefs.sqlite")
}
