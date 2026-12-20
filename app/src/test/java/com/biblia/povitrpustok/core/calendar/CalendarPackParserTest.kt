package com.biblia.povitrpustok.core.calendar

import com.biblia.povitrpustok.core.result.ContentPackValidationException
import com.biblia.povitrpustok.domain.model.LiturgicalColour
import com.biblia.povitrpustok.domain.model.LiturgicalRank
import com.biblia.povitrpustok.domain.model.ReadingType
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.io.File
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * Strict validation of the bundled calendar payload grammar (C1-08).
 *
 * The fixtures pin fail-closed behaviour for unknown fields, wrong types,
 * enum values, date coverage, reading references and the explicit Easter
 * Vigil reading types. The last test parses the real bundled 2027 payload.
 */
class CalendarPackParserTest {

    private val parser = CalendarPackParser()

    @Test
    fun parses_a_valid_pack_with_typed_days_and_readings() {
        val pack = parser.parse("test-pack", validPack().toString())

        assertEquals("test-pack", pack.packId)
        assertEquals("goa-daman", pack.calendarId)
        assertEquals("Test calendar", pack.title)
        assertEquals("en-IN", pack.locale)
        assertEquals(2027, pack.year)
        assertEquals(LocalDate.of(2027, 1, 1), pack.coversFrom)
        assertEquals(LocalDate.of(2027, 1, 2), pack.coversTo)
        assertEquals(2, pack.days.size)

        val first = pack.days[0]
        assertEquals(LocalDate.of(2027, 1, 1), first.date)
        assertEquals("Christmas", first.season)
        assertEquals(LiturgicalColour.WHITE, first.colour)
        assertEquals(LiturgicalRank.SOLEMNITY, first.rank)
        assertEquals("Mary, the Holy Mother of God", first.celebration)
        assertFalse(first.readingsUnavailable)
        assertTrue(first.verified)
        assertEquals("test-source", first.source)
        assertEquals(
            listOf(
                ReadingType.FIRST_READING,
                ReadingType.RESPONSORIAL_PSALM,
                ReadingType.SECOND_READING,
                ReadingType.GOSPEL
            ),
            first.readingsRefs.map { it.type }
        )
        assertEquals("Numbers 6:22-27", first.readingsRefs.first().reference)

        val second = pack.days[1]
        assertEquals("MEMORIAL", second.rank.name)
        assertEquals(3, second.readingsRefs.size)
        assertEquals("John 1:19-28", second.readingsRefs.last().reference)
    }

    @Test
    fun parses_black_and_rose_liturgical_colours() {
        val root = validPack().also {
            it.day(0).addProperty("colour", "BLACK")
            it.day(1).addProperty("colour", "ROSE")
        }

        val pack = parser.parse("test-pack", root.toString())

        assertEquals(LiturgicalColour.BLACK, pack.days[0].colour)
        assertEquals(LiturgicalColour.ROSE, pack.days[1].colour)
    }

    @Test
    fun parses_every_easter_vigil_numbered_reading_type_explicitly() {
        val root = validPack()
        val readings = JsonArray()
        val expectedTypes = buildList {
            for (n in 1..8) {
                add(ReadingType.valueOf("READING_$n"))
                add(ReadingType.valueOf("PSALM_$n"))
            }
            add(ReadingType.GOSPEL)
        }
        for (n in 1..8) {
            readings.add(reading("READING_$n", "Genesis $n:1"))
            readings.add(reading("PSALM_$n", "Psalm $n:1"))
        }
        readings.add(reading("GOSPEL", "Mark 16:1-7"))
        root.day(0).add("readings", readings)

        val day = parser.parse("test-pack", root.toString()).days[0]

        assertEquals(expectedTypes, day.readingsRefs.map { it.type })
        assertFalse(day.readingsRefs.any { it.type == ReadingType.OTHER })
        assertEquals(17, day.readingsRefs.size)
    }

    @Test
    fun bundled_2027_pack_parses_through_the_strict_parser() {
        val json = bundledCalendarJson()
        val pack = parser.parse("goa-calendar-2027", json)

        assertEquals("goa-daman", pack.calendarId)
        assertEquals("en-IN", pack.locale)
        assertEquals(2027, pack.year)
        assertEquals(LocalDate.of(2026, 11, 29), pack.coversFrom)
        assertEquals(LocalDate.of(2027, 12, 31), pack.coversTo)
        assertEquals(398, pack.days.size)
        assertEquals(LocalDate.of(2026, 11, 29), pack.days.first().date)
        assertEquals(LocalDate.of(2027, 12, 31), pack.days.last().date)

        val vigil = pack.days.first { it.date == LocalDate.of(2027, 3, 27) }
        assertFalse(vigil.readingsUnavailable)
        assertEquals(17, vigil.readingsRefs.size)
        assertEquals(
            listOf(
                ReadingType.READING_1,
                ReadingType.PSALM_1,
                ReadingType.READING_2,
                ReadingType.PSALM_2,
                ReadingType.READING_3,
                ReadingType.PSALM_3,
                ReadingType.READING_4,
                ReadingType.PSALM_4,
                ReadingType.READING_5,
                ReadingType.PSALM_5,
                ReadingType.READING_6,
                ReadingType.PSALM_6,
                ReadingType.READING_7,
                ReadingType.PSALM_7,
                ReadingType.READING_8,
                ReadingType.PSALM_8,
                ReadingType.GOSPEL
            ),
            vigil.readingsRefs.map { it.type }
        )
        assertEquals("Genesis 1:1-2:2", vigil.readingsRefs.first().reference)
        assertEquals("Mark 16:1-7", vigil.readingsRefs.last().reference)

        val unavailable = pack.days.first { it.date == LocalDate.of(2027, 7, 27) }
        assertTrue(unavailable.readingsUnavailable)
        assertTrue(unavailable.readingsRefs.isEmpty())
        assertEquals(LiturgicalRank.MEMORIAL, unavailable.rank)
        assertEquals(LiturgicalColour.RED, unavailable.colour)

        val therese = pack.days.first { it.date == LocalDate.of(2027, 10, 1) }
        assertEquals(LiturgicalRank.SOLEMNITY, therese.rank)
        assertEquals(LiturgicalColour.WHITE, therese.colour)
        assertEquals("goa-overlay", therese.source)
        assertTrue(therese.verified)
    }

    @Test
    fun readings_unavailable_must_match_an_empty_readings_list() {
        val unavailableWithReadings = validPack().also { root ->
            root.day(0).addProperty("readingsUnavailable", true)
        }
        expectInvalid(
            unavailableWithReadings.toString(),
            "marks readingsUnavailable but still has readings"
        )

        val availableWithoutReadings = validPack().also { root ->
            root.day(0).add("readings", JsonArray())
        }
        expectInvalid(
            availableWithoutReadings.toString(),
            "has no readings and is not marked readingsUnavailable"
        )

        val unavailable = validPack().also { root ->
            root.day(0).add("readings", JsonArray())
            root.day(0).addProperty("readingsUnavailable", true)
        }
        val parsed = parser.parse("test-pack", unavailable.toString()).days[0]
        assertTrue(parsed.readingsUnavailable)
        assertTrue(parsed.readingsRefs.isEmpty())
    }

    @Test
    fun rejects_unknown_fields_at_every_level() {
        expectInvalid(
            validPack().also { it.addProperty("expiry", "2027-12-31") }.toString(),
            "unknown field(s): expiry"
        )
        expectInvalid(
            validPack().also { it.getAsJsonObject("covers").addProperty("days", 2) }.toString(),
            "unknown field(s): days"
        )
        expectInvalid(
            validPack().also { it.getAsJsonArray("sources")[0].asJsonObject.addProperty("licence", "CC0") }.toString(),
            "unknown field(s): licence"
        )
        expectInvalid(
            validPack().also { it.day(0).addProperty("colourName", "white") }.toString(),
            "unknown field(s): colourName"
        )
        expectInvalid(
            validPack().also { it.day(0).getAsJsonArray("readings")[0].asJsonObject.addProperty("displayLabel", "First") }.toString(),
            "unknown field(s): displayLabel"
        )
    }

    @Test
    fun rejects_unsupported_values_and_wrong_types() {
        expectInvalid(
            validPack().also { it.addProperty("schemaVersion", 2) }.toString(),
            "unsupported schemaVersion 2"
        )
        expectInvalid(
            validPack().also { it.addProperty("calendarId", "Goa Daman") }.toString(),
            "calendarId must be lowercase words separated by hyphens"
        )
        expectInvalid(
            validPack().also { it.addProperty("locale", "not a locale") }.toString(),
            "is not a BCP-47 tag"
        )
        expectInvalid(
            validPack().also { it.addProperty("year", "2027") }.toString(),
            "'year' must be an integer"
        )
        expectInvalid(
            validPack().also { it.addProperty("year", 2027.5) }.toString(),
            "'year' must be an integer"
        )
        expectInvalid(
            validPack().also { it.addProperty("title", "  ") }.toString(),
            "'title' must not be blank"
        )
        expectInvalid(
            validPack().also { it.day(0).addProperty("colour", "BROWN") }.toString(),
            "'days[0].colour' has unsupported value 'BROWN'"
        )
        expectInvalid(
            validPack().also { it.day(0).addProperty("rank", "WEEKDAY") }.toString(),
            "'days[0].rank' has unsupported value 'WEEKDAY'"
        )
        expectInvalid(
            validPack().also { it.day(0).addProperty("season", "Pentecost") }.toString(),
            "'days[0].season' has unsupported value 'Pentecost'"
        )
        expectInvalid(
            validPack().also { it.day(0).addProperty("verified", "true") }.toString(),
            "'days[0].verified' must be a boolean"
        )
        expectInvalid(
            validPack().also { it.day(0).addProperty("readingsUnavailable", "no") }.toString(),
            "'days[0].readingsUnavailable' must be a boolean"
        )
        expectInvalid(
            validPack().also { it.day(0).add("readings", JsonObject()) }.toString(),
            "'days[0].readings' must be an array"
        )
    }

    @Test
    fun rejects_reading_sets_outside_the_standard_or_full_vigil_shapes() {
        fun rootWithReadings(vararg pairs: Pair<String, String>): JsonObject =
            validPack().also { it.day(0).add("readings", readings(*pairs)) }

        expectInvalid(
            rootWithReadings("GOSPEL" to "Luke 2:16-21").toString(),
            "must be FIRST_READING, RESPONSORIAL_PSALM"
        )
        expectInvalid(
            rootWithReadings(
                "FIRST_READING" to "Numbers 6:22-27",
                "RESPONSORIAL_PSALM" to "Psalm 67:2-3, 5"
            ).toString(),
            "must be FIRST_READING, RESPONSORIAL_PSALM"
        )
        expectInvalid(
            rootWithReadings(
                "FIRST_READING" to "Numbers 6:22-27",
                "GOSPEL" to "Luke 2:16-21"
            ).toString(),
            "must be FIRST_READING, RESPONSORIAL_PSALM"
        )
        expectInvalid(
            rootWithReadings(
                "FIRST_READING" to "Numbers 6:22-27",
                "FIRST_READING" to "Numbers 6:22-27",
                "RESPONSORIAL_PSALM" to "Psalm 67:2-3, 5",
                "GOSPEL" to "Luke 2:16-21"
            ).toString(),
            "must be FIRST_READING, RESPONSORIAL_PSALM"
        )
        expectInvalid(
            rootWithReadings(
                "FIRST_READING" to "Numbers 6:22-27",
                "GOSPEL" to "Luke 2:16-21",
                "RESPONSORIAL_PSALM" to "Psalm 67:2-3, 5"
            ).toString(),
            "must be FIRST_READING, RESPONSORIAL_PSALM"
        )
        expectInvalid(
            rootWithReadings(
                "READING_1" to "Genesis 1:1",
                "PSALM_1" to "Psalm 1:1",
                "GOSPEL" to "Mark 16:1-7"
            ).toString(),
            "must be FIRST_READING, RESPONSORIAL_PSALM"
        )
        expectInvalid(
            rootWithReadings(
                "FIRST_READING" to "Numbers 6:22-27",
                "RESPONSORIAL_PSALM" to "Psalm 67:2-3, 5",
                "READING_1" to "Genesis 1:1",
                "GOSPEL" to "Luke 2:16-21"
            ).toString(),
            "must be FIRST_READING, RESPONSORIAL_PSALM"
        )
    }

    @Test
    fun psalter_plural_uses_the_same_chapter_bound() {
        val valid = validPack().also {
            it.day(0).readings()[1].asJsonObject.addProperty("reference", "Psalms 150:1, 2")
        }
        val parsed = parser.parse("test-pack", valid.toString())
        assertEquals("Psalms 150:1, 2", parsed.days[0].readingsRefs[1].reference)

        val invalid = validPack().also {
            it.day(0).readings()[1].asJsonObject.addProperty("reference", "Psalms 151:1")
        }
        expectInvalid(
            invalid.toString(),
            "has a Psalm chapter outside 1..150"
        )
    }

    @Test
    fun rejects_other_and_unknown_reading_types() {
        expectInvalid(
            validPack().also { it.day(0).readings()[0].asJsonObject.addProperty("type", "OTHER") }.toString(),
            "'days[0].readings[0].type' has unsupported value 'OTHER'"
        )
        expectInvalid(
            validPack().also { it.day(0).readings()[0].asJsonObject.addProperty("type", "PSALM_9") }.toString(),
            "'days[0].readings[0].type' has unsupported value 'PSALM_9'"
        )
        expectInvalid(
            validPack().also { it.day(0).readings()[0].asJsonObject.addProperty("type", "reading_1") }.toString(),
            "'days[0].readings[0].type' has unsupported value 'reading_1'"
        )
    }

    @Test
    fun rejects_broken_date_coverage() {
        expectInvalid(
            validPack().also { it.getAsJsonArray("days").remove(1) }.toString(),
            "'days' has 1 entries; covers requires 2"
        )
        expectInvalid(
            validPack().also { root ->
                val days = root.getAsJsonArray("days")
                val first = days[0]
                days.set(0, days[1])
                days.set(1, first)
            }.toString(),
            "'days[0].date' 2027-01-02 breaks contiguous coverage (expected 2027-01-01)"
        )
        expectInvalid(
            validPack().also { it.getAsJsonArray("days")[1].asJsonObject.addProperty("date", "2027-01-03") }.toString(),
            "'days[1].date' 2027-01-03 breaks contiguous coverage (expected 2027-01-02)"
        )
        expectInvalid(
            validPack().also { it.getAsJsonObject("covers").addProperty("to", "2027-01-03") }.toString(),
            "'days' has 2 entries; covers requires 3"
        )
        expectInvalid(
            validPack().also { it.getAsJsonObject("covers").addProperty("to", "2028-01-02") }.toString(),
            "covers.to must fall in the pack year 2027"
        )
        expectInvalid(
            validPack().also { it.getAsJsonObject("covers").addProperty("to", "2026-12-31") }.toString(),
            "covers.to must not be before covers.from"
        )
    }

    @Test
    fun rejects_invalid_references_and_undeclared_sources() {
        expectInvalid(
            validPack().also { it.day(0).readings()[0].asJsonObject.addProperty("reference", "NotABook 1:1") }.toString(),
            "uses unknown book 'NotABook'"
        )
        expectInvalid(
            validPack().also { it.day(0).readings()[0].asJsonObject.addProperty("reference", "Psalm 151:1") }.toString(),
            "has a Psalm chapter outside 1..150"
        )
        expectInvalid(
            validPack().also { it.day(0).readings()[0].asJsonObject.addProperty("reference", "not a reference") }.toString(),
            "does not parse"
        )
        expectInvalid(
            validPack().also { it.day(0).readings()[0].asJsonObject.addProperty("reference", "3:16") }.toString(),
            "must name a book"
        )
        expectInvalid(
            validPack().also { it.day(0).addProperty("source", "other-source") }.toString(),
            "'days[0].source' 'other-source' is not declared in 'sources'"
        )
        expectInvalid(
            validPack().also { root ->
                val sources = root.getAsJsonArray("sources")
                sources.add(sources[0].deepCopy())
            }.toString(),
            "duplicate source id 'test-source'"
        )
        expectInvalid(
            validPack().also { it.getAsJsonArray("sources").remove(0) }.toString(),
            "'sources' must not be empty"
        )
        expectInvalid(
            validPack().also { it.getAsJsonArray("sources")[0].asJsonObject.addProperty("sha256", "ABC") }.toString(),
            "must be a lowercase 64-character SHA-256 digest"
        )
    }

    @Test
    fun rejects_malformed_json_and_wrong_root_shape() {
        expectInvalid("not json", "not valid JSON")
        expectInvalid("[]", "root must be a JSON object")
        expectInvalid(validPack().toString() + " {}", "not valid JSON")
    }

    private fun expectInvalid(
        json: String,
        messagePart: String
    ): ContentPackValidationException {
        try {
            parser.parse("test-pack", json)
        } catch (e: ContentPackValidationException) {
            assertTrue(
                "message was: ${e.message}",
                e.message.orEmpty().contains(messagePart)
            )
            return e
        }
        fail("expected ContentPackValidationException containing '$messagePart'")
        throw AssertionError("unreachable")
    }

    private fun validPack(): JsonObject = JsonParser.parseString(
        """
        {
          "schemaVersion": 1,
          "calendarId": "goa-daman",
          "title": "Test calendar",
          "locale": "en-IN",
          "year": 2027,
          "covers": {"from": "2027-01-01", "to": "2027-01-02"},
          "sources": [{"id": "test-source", "title": "Test source"}],
          "days": [
            {
              "date": "2027-01-01",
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
              "date": "2027-01-02",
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
    ).asJsonObject

    private fun reading(type: String, reference: String): JsonObject =
        JsonObject().apply {
            addProperty("type", type)
            addProperty("reference", reference)
        }

    private fun readings(vararg pairs: Pair<String, String>): JsonArray =
        JsonArray().apply {
            pairs.forEach { (type, reference) -> add(reading(type, reference)) }
        }

    private fun JsonObject.day(index: Int): JsonObject =
        getAsJsonArray("days")[index].asJsonObject

    private fun JsonObject.readings(): JsonArray =
        getAsJsonArray("readings")

    private fun bundledCalendarJson(): String {
        val path = "app/src/main/assets/packs/goa-calendar-2027/calendar.json"
        val root = generateSequence(File(System.getProperty("user.dir")!!)) { it.parentFile }
            .firstOrNull { File(it, path).isFile }
            ?: error("cannot locate $path")
        return File(root, path).readText(Charsets.UTF_8)
    }
}
