package com.biblia.povitrpustok.data.calendar

import com.biblia.povitrpustok.core.pack.ContentPackLoader
import com.biblia.povitrpustok.core.pack.ContentPackManifestParser
import com.biblia.povitrpustok.core.pack.ContentPackSource
import com.biblia.povitrpustok.core.result.ContentPackChecksumException
import com.biblia.povitrpustok.core.result.ContentPackExpiredException
import com.biblia.povitrpustok.core.result.ContentPackValidationException
import com.biblia.povitrpustok.domain.model.LiturgicalColour
import com.biblia.povitrpustok.domain.model.LiturgicalRank
import com.biblia.povitrpustok.domain.model.ReadingType
import java.io.File
import java.io.InputStream
import java.security.MessageDigest
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * C1-08 runtime calendar store: loads the bundled Goan pack through the
 * content-pack source, lazily parses it, and answers day/range queries.
 *
 * Invalid, expired, tampered, mismatched or overlapping packs fail closed
 * on the first query (never at construction, so app startup is safe).
 */
class ContentPackCalendarStoreTest {

    private val today = LocalDate.of(2027, 1, 15)

    @Test
    fun bundled_pack_answers_day_and_range_queries() {
        val store = ContentPackCalendarStore(
            ContentPackLoader(
                DirectoryPackSource(repoPackRoot()),
                ContentPackManifestParser { today }
            )
        )

        val advent = store.day(LocalDate.of(2026, 11, 29))
        assertNotNull(advent)
        advent!!
        assertEquals("Advent", advent.season)
        assertEquals(LiturgicalColour.PURPLE, advent.colour)
        assertEquals(LiturgicalRank.SUNDAY, advent.rank)
        assertEquals("First Sunday of Advent", advent.celebration)
        assertEquals("ccbi-ordo-2027", advent.source)
        assertTrue(advent.verified)
        assertFalse(advent.readingsUnavailable)
        assertEquals(4, advent.readingsRefs.size)

        val ascension = store.day(LocalDate.of(2027, 5, 9))!!
        assertEquals("The Ascension of the Lord", ascension.celebration)
        assertEquals(LiturgicalRank.SOLEMNITY, ascension.rank)
        assertEquals(LiturgicalColour.WHITE, ascension.colour)
        assertEquals(
            listOf(
                "Acts 1:1-11",
                "Psalm 47:2-3, 6-7, 8-9",
                "Ephesians 4:1-13",
                "Mark 16:15-20"
            ),
            ascension.readingsRefs.map { it.reference }
        )

        val unavailable = store.day(LocalDate.of(2027, 7, 27))!!
        assertTrue(unavailable.readingsUnavailable)
        assertTrue(unavailable.readingsRefs.isEmpty())
        assertEquals(LiturgicalRank.MEMORIAL, unavailable.rank)

        val vigil = store.day(LocalDate.of(2027, 3, 27))!!
        assertEquals(17, vigil.readingsRefs.size)
        assertEquals(ReadingType.READING_1, vigil.readingsRefs.first().type)
        assertEquals(ReadingType.PSALM_8, vigil.readingsRefs[vigil.readingsRefs.size - 2].type)
        assertEquals(ReadingType.GOSPEL, vigil.readingsRefs.last().type)
        assertEquals("Mark 16:1-7", vigil.readingsRefs.last().reference)

        val therese = store.day(LocalDate.of(2027, 10, 1))!!
        assertEquals(LiturgicalRank.SOLEMNITY, therese.rank)
        assertEquals(LiturgicalColour.WHITE, therese.colour)
        assertEquals("goa-overlay", therese.source)
        assertEquals(4, therese.readingsRefs.size)

        assertEquals(
            LiturgicalColour.BLACK,
            store.day(LocalDate.of(2027, 3, 26))!!.colour
        )
        assertEquals(
            LiturgicalColour.BLACK,
            store.day(LocalDate.of(2027, 11, 2))!!.colour
        )
        assertEquals(
            LiturgicalColour.ROSE,
            store.day(LocalDate.of(2026, 12, 13))!!.colour
        )
        assertEquals(
            LiturgicalColour.ROSE,
            store.day(LocalDate.of(2027, 3, 7))!!.colour
        )
        assertEquals(
            LiturgicalColour.ROSE,
            store.day(LocalDate.of(2027, 12, 12))!!.colour
        )

        assertNull(store.day(LocalDate.of(2026, 11, 28)))
        assertNull(store.day(LocalDate.of(2028, 1, 1)))

        val full = store.range(LocalDate.of(2026, 1, 1), LocalDate.of(2028, 12, 31))
        assertEquals(398, full.size)
        assertEquals(LocalDate.of(2026, 11, 29), full.first().date)
        assertEquals(LocalDate.of(2027, 12, 31), full.last().date)
        assertTrue(full.zipWithNext().all { (a, b) -> a.date.plusDays(1) == b.date })

        val clipped = store.range(LocalDate.of(2027, 12, 30), LocalDate.of(2028, 1, 2))
        assertEquals(
            listOf(LocalDate.of(2027, 12, 30), LocalDate.of(2027, 12, 31)),
            clipped.map { it.date }
        )
        val middle = store.range(LocalDate.of(2027, 1, 1), LocalDate.of(2027, 1, 3))
        assertEquals(
            listOf(
                LocalDate.of(2027, 1, 1),
                LocalDate.of(2027, 1, 2),
                LocalDate.of(2027, 1, 3)
            ),
            middle.map { it.date }
        )
        assertTrue(store.range(LocalDate.of(2028, 1, 1), LocalDate.of(2028, 1, 5)).isEmpty())
        assertTrue(store.range(LocalDate.of(2027, 1, 2), LocalDate.of(2027, 1, 1)).isEmpty())
    }

    @Test
    fun empty_source_yields_no_days() {
        val store = ContentPackCalendarStore(loader(MapSource()))

        assertNull(store.day(LocalDate.of(2027, 1, 1)))
        assertTrue(store.range(LocalDate.of(2027, 1, 1), LocalDate.of(2027, 12, 31)).isEmpty())
    }

    @Test
    fun non_calendar_packs_are_ignored() {
        val source = MapSource()
        source.addCalendar("test-calendar", validCalendarJson())
        source.addJson("notes-pack")

        val store = ContentPackCalendarStore(loader(source))

        assertEquals(LocalDate.of(2027, 1, 1), store.day(LocalDate.of(2027, 1, 1))?.date)
        assertEquals(
            2,
            store.range(LocalDate.of(2027, 1, 1), LocalDate.of(2027, 1, 2)).size
        )
    }

    @Test
    fun disjoint_calendar_packs_merge_in_date_order() {
        val source = MapSource()
        source.addCalendar("calendar-a", validCalendarJson(start = LocalDate.of(2027, 1, 1)))
        source.addCalendar("calendar-b", validCalendarJson(start = LocalDate.of(2027, 1, 3)))

        val store = ContentPackCalendarStore(loader(source))

        assertEquals(
            listOf(
                LocalDate.of(2027, 1, 1),
                LocalDate.of(2027, 1, 2),
                LocalDate.of(2027, 1, 3),
                LocalDate.of(2027, 1, 4)
            ),
            store.range(LocalDate.of(2027, 1, 1), LocalDate.of(2027, 1, 4)).map { it.date }
        )
        assertNull(store.day(LocalDate.of(2027, 1, 5)))
    }

    @Test
    fun inverted_range_is_empty_without_loading_a_broken_pack() {
        val source = MapSource()
        source.addCalendar("bad-calendar", "{}")

        val store = ContentPackCalendarStore(loader(source))

        assertTrue(store.range(LocalDate.of(2027, 1, 2), LocalDate.of(2027, 1, 1)).isEmpty())
        expectThrows<ContentPackValidationException>("missing 'schemaVersion'") {
            store.day(LocalDate.of(2027, 1, 1))
        }
    }

    @Test
    fun invalid_payload_fails_lazily_on_first_query() {
        val source = MapSource()
        source.addCalendar("bad-calendar", "{}")

        // Construction must be safe for Hilt/startup; the first query fails.
        val store = ContentPackCalendarStore(loader(source))

        expectThrows<ContentPackValidationException>("missing 'schemaVersion'") {
            store.day(LocalDate.of(2027, 1, 1))
        }
    }

    @Test
    fun checksum_mismatch_is_rejected() {
        val source = MapSource()
        source.addCalendar("test-calendar", validCalendarJson())
        source.files.getValue("test-calendar")["calendar.json"] = "{}".toByteArray()

        val store = ContentPackCalendarStore(loader(source))

        expectThrows<ContentPackChecksumException>("checksum mismatch") {
            store.day(LocalDate.of(2027, 1, 1))
        }
    }

    @Test
    fun expired_manifest_is_rejected() {
        val source = MapSource()
        source.addCalendar("test-calendar", validCalendarJson(), expiry = "2027-01-14")

        val store = ContentPackCalendarStore(loader(source))

        expectThrows<ContentPackExpiredException>("expired on 2027-01-14") {
            store.day(LocalDate.of(2027, 1, 1))
        }
    }

    @Test
    fun payload_locale_must_match_the_manifest_locale() {
        val source = MapSource()
        source.addCalendar(
            "test-calendar",
            validCalendarJson(locale = "en-GB"),
            locale = "en-IN"
        )

        val store = ContentPackCalendarStore(loader(source))

        expectThrows<ContentPackValidationException>("does not match manifest locale 'en-IN'") {
            store.day(LocalDate.of(2027, 1, 1))
        }
    }

    @Test
    fun coverage_may_not_extend_past_manifest_expiry() {
        val source = MapSource()
        source.addCalendar("test-calendar", validCalendarJson(), expiry = "2027-01-01")

        val store = ContentPackCalendarStore(
            loader(source, today = LocalDate.of(2027, 1, 1))
        )

        expectThrows<ContentPackValidationException>("after manifest expiry 2027-01-01") {
            store.day(LocalDate.of(2027, 1, 1))
        }
    }

    @Test
    fun calendar_pack_must_declare_calendar_json() {
        val source = MapSource()
        source.addCalendar(
            "test-calendar",
            validCalendarJson(),
            payloadName = "data.json"
        )

        val store = ContentPackCalendarStore(loader(source))

        expectThrows<ContentPackValidationException>("must declare 'calendar.json'") {
            store.day(LocalDate.of(2027, 1, 1))
        }
    }

    @Test
    fun overlapping_bundled_calendar_packs_are_rejected() {
        val source = MapSource()
        source.addCalendar("calendar-a", validCalendarJson())
        source.addCalendar("calendar-b", validCalendarJson())

        val store = ContentPackCalendarStore(loader(source))

        expectThrows<ContentPackValidationException>("overlaps another bundled calendar pack") {
            store.day(LocalDate.of(2027, 1, 1))
        }
    }

    private fun loader(
        source: ContentPackSource,
        today: LocalDate = this.today
    ): ContentPackLoader =
        ContentPackLoader(source, ContentPackManifestParser { today })

    private fun validCalendarJson(
        locale: String = "en-IN",
        start: LocalDate = LocalDate.of(2027, 1, 1)
    ): String {
        val next = start.plusDays(1)
        return """
        {
          "schemaVersion": 1,
          "calendarId": "goa-daman",
          "title": "Test calendar",
          "locale": "$locale",
          "year": 2027,
          "covers": {"from": "$start", "to": "$next"},
          "sources": [{"id": "test-source", "title": "Test source"}],
          "days": [
            {
              "date": "$start",
              "season": "Christmas",
              "colour": "WHITE",
              "rank": "SOLEMNITY",
              "celebration": "Mary, the Holy Mother of God",
              "readings": [
                {"type": "FIRST_READING", "reference": "Numbers 6:22-27"},
                {"type": "RESPONSORIAL_PSALM", "reference": "Psalm 67:2-3, 5, 6, 8"},
                {"type": "SECOND_READING", "reference": "Galatians 4:4-7"},
                {"type": "GOSPEL", "reference": "Luke 2:16-21"}
              ],
              "source": "test-source",
              "verified": true
            },
            {
              "date": "$next",
              "season": "Christmas",
              "colour": "WHITE",
              "rank": "MEMORIAL",
              "celebration": "Saints Basil the Great and Gregory Nazianzen",
              "readings": [
                {"type": "FIRST_READING", "reference": "1 John 2:22-28"},
                {"type": "RESPONSORIAL_PSALM", "reference": "Psalm 98:1, 2-3ab, 3cd-4"},
                {"type": "GOSPEL", "reference": "John 1:19-28"}
              ],
              "source": "test-source",
              "verified": true
            }
          ]
        }
        """.trimIndent()
    }

    private fun repoPackRoot(): File =
        generateSequence(File(System.getProperty("user.dir")!!)) { it.parentFile }
            .firstOrNull { File(it, "app/src/main/assets/packs").isDirectory }
            ?.resolve("app/src/main/assets/packs")
            ?: error("cannot locate app/src/main/assets/packs")

    private class MapSource : ContentPackSource {
        val files = mutableMapOf<String, MutableMap<String, ByteArray>>()

        fun addCalendar(
            id: String,
            payload: String,
            payloadName: String = "calendar.json",
            locale: String = "en-IN",
            expiry: String = "2027-12-31"
        ) {
            val payloadBytes = payload.toByteArray(Charsets.UTF_8)
            val checksum = sha256(payloadBytes)
            val manifest = """
                {
                  "id": "$id",
                  "type": "calendar",
                  "version": "2027.1",
                  "locale": "$locale",
                  "licence": "CC0-1.0",
                  "attribution": "Test calendar",
                  "territory": ["IN"],
                  "expiry": "$expiry",
                  "checksum": {"$payloadName": "$checksum"},
                  "files": ["$payloadName"]
                }
            """.trimIndent()
            files[id] = mutableMapOf(
                ContentPackLoader.MANIFEST_FILE to manifest.toByteArray(Charsets.UTF_8),
                payloadName to payloadBytes
            )
        }

        fun addJson(
            id: String,
            payloadName: String = "data.json",
            payload: String = """{"value":1}"""
        ) {
            val payloadBytes = payload.toByteArray(Charsets.UTF_8)
            val manifest = """
                {
                  "id": "$id",
                  "type": "json",
                  "version": "1.0",
                  "locale": "en-IN",
                  "licence": "CC0-1.0",
                  "attribution": "Test data",
                  "checksum": {"$payloadName": "${sha256(payloadBytes)}"},
                  "files": ["$payloadName"]
                }
            """.trimIndent()
            files[id] = mutableMapOf(
                ContentPackLoader.MANIFEST_FILE to manifest.toByteArray(Charsets.UTF_8),
                payloadName to payloadBytes
            )
        }

        override fun listPackIds(): List<String> = files.keys.toList()

        override fun open(packId: String, path: String): InputStream? =
            files[packId]?.get(path)?.inputStream()
    }

    private class DirectoryPackSource(private val root: File) : ContentPackSource {
        override fun listPackIds(): List<String> =
            root.listFiles()
                ?.filter { it.isDirectory }
                ?.map { it.name }
                .orEmpty()

        override fun open(packId: String, path: String): InputStream? {
            val packDir = File(root, packId)
            val file = File(packDir, path)
            val canonicalPack = packDir.canonicalFile
            if (!file.canonicalPath.startsWith(canonicalPack.path + File.separator)) return null
            return if (file.isFile) file.inputStream() else null
        }
    }

    private inline fun <reified T : Throwable> expectThrows(
        messagePart: String,
        block: () -> Unit
    ): T {
        try {
            block()
        } catch (e: Throwable) {
            if (e is T) {
                assertTrue(
                    "message was: ${e.message}",
                    e.message.orEmpty().contains(messagePart)
                )
                return e
            }
            throw e
        }
        fail("expected ${T::class.simpleName}")
        throw AssertionError("unreachable")
    }

    private companion object {
        fun sha256(bytes: ByteArray): String =
            MessageDigest.getInstance("SHA-256")
                .digest(bytes)
                .joinToString("") { "%02x".format(it) }
    }
}
