package com.biblia.povitrpustok.core.calendar

import com.biblia.povitrpustok.domain.model.BibleCatalog
import com.biblia.povitrpustok.domain.reference.ScriptureReferenceParser
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.io.File
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Self-check for the bundled 2027 Goa & Daman calendar pack (`goa-calendar-2027`).
 *
 * Pins the encoding invariants that the research notes require before 1.5 can
 * ship: every day from Advent 2026 through December 2027 is present, every
 * reading reference parses in the app's reference grammar, the Goan proper
 * days carry their ranks/colours/readings, and Ascension keeps its Sunday
 * readings without importing US Thanksgiving.
 */
class CalendarPackAssetTest {

    private val packId = "goa-calendar-2027"

    @Test
    fun the_pack_covers_every_day_from_advent_2026_through_december_2027() {
        val pack = loadPack()
        assertEquals(1, pack["schemaVersion"].asInt)
        assertEquals("goa-daman", pack["calendarId"].asString)
        assertEquals("en-IN", pack["locale"].asString)
        assertEquals(2027, pack["year"].asInt)
        assertEquals("2026-11-29", pack["covers"].asJsonObject["from"].asString)
        assertEquals("2027-12-31", pack["covers"].asJsonObject["to"].asString)

        val days = pack["days"].asJsonArray
        assertEquals(398, days.size())
        val expectedDates = generateSequence(LocalDate.of(2026, 11, 29)) { it.plusDays(1) }
            .takeWhile { it <= LocalDate.of(2027, 12, 31) }
            .map { it.toString() }
            .toList()
        assertEquals(expectedDates, days.map { it.asJsonObject["date"].asString })

        val validBookNames = BibleCatalog.books.map { it.englishName }.toSet() + "Psalm"
        days.forEach { element ->
            val day = element.asJsonObject
            val date = day["date"].asString
            assertTrue("$date has no celebration", day["celebration"].asString.isNotBlank())
            assertTrue("$date has no season", day["season"].asString.isNotBlank())
            assertTrue("$date has no colour", day["colour"].asString.isNotBlank())
            assertTrue("$date has no rank", day["rank"].asString.isNotBlank())
            assertTrue("$date has no source", day["source"].asString.isNotBlank())
            assertTrue("$date must be verified", day["verified"].asBoolean)
            val readings = day["readings"].asJsonArray
            val unavailable = day.has("readingsUnavailable") && day["readingsUnavailable"].asBoolean
            if (unavailable) {
                assertEquals("$date unavailable must have no readings", 0, readings.size())
            } else {
                assertTrue("$date must have readings", readings.size() >= 2)
            }
            readings.forEach { readingElement ->
                val reading = readingElement.asJsonObject
                assertTrue(reading["type"].asString.isNotBlank())
                val reference = reading["reference"].asString
                assertTrue("$date reference is blank", reference.isNotBlank())
                assertTrue(
                    "$date reference lacks a chapter:verse locator: $reference",
                    reference.contains(':')
                )
                val parsed = ScriptureReferenceParser.parse(reference)
                assertTrue(
                    "$date reference does not parse: $reference",
                    parsed is ScriptureReferenceParser.Result.Valid
                )
                val parsedReference = (parsed as ScriptureReferenceParser.Result.Valid).reference
                val book = parsedReference.book
                assertTrue(
                    "$date unknown book '$book' in $reference",
                    book != null && book in validBookNames
                )
                if (book == "Psalm") {
                    parsedReference.allSegments.forEach { segment ->
                        assertTrue(
                            "$date Psalm chapter out of range: $reference",
                            segment.chapter in 1..150
                        )
                    }
                }
            }
        }
    }

    @Test
    fun the_goan_proper_days_carry_their_ranks_and_readings() {
        val days = daysByDate(loadPack())
        val expected = mapOf(
            "2026-12-03" to Triple("Saint Francis Xavier, Patron of India, Priest", "SOLEMNITY", 4),
            "2027-01-16" to Triple("Saint Joseph Vaz, Patron of the Archdiocese", "SOLEMNITY", 4),
            "2027-02-04" to Triple("Saint John de Britto, Martyr", "FEAST", 3),
            "2027-02-06" to Triple("Dedication of the Cathedral", "FEAST", 4),
            "2027-07-03" to Triple("Saint Thomas, Apostle of India", "SOLEMNITY", 4),
            "2027-10-01" to Triple(
                "Saint Therese of the Child Jesus, Virgin and Doctor, Joint Principal Patroness of the Missions",
                "SOLEMNITY",
                4
            ),
            "2027-11-25" to Triple("Saint Catherine of Alexandria, Virgin and Martyr", "MEMORIAL", 4),
            "2027-11-27" to Triple("The Holy Crucifix", "MEMORIAL", 3),
            "2027-12-03" to Triple("Saint Francis Xavier, Patron of India, Priest", "SOLEMNITY", 4)
        )
        expected.forEach { (date, value) ->
            val day = days.getValue(date)
            assertEquals("$date celebration", value.first, day["celebration"].asString)
            assertEquals("$date rank", value.second, day["rank"].asString)
            assertEquals("$date readings", value.third, day["readings"].asJsonArray.size())
            assertEquals("$date source", "goa-overlay", day["source"].asString)
        }

        val xavier = days.getValue("2027-12-03")
        assertTrue(
            xavier["readings"].asJsonArray.any {
                it.asJsonObject["reference"].asString == "2 Corinthians 4:7-15"
            }
        )
        val therese = days.getValue("2027-10-01")
        assertTrue(
            therese["readings"].asJsonArray.any {
                it.asJsonObject["reference"].asString == "1 Corinthians 7:25-35"
            }
        )
        val josephVaz = days.getValue("2027-01-16")
        assertTrue(
            josephVaz["readings"].asJsonArray.any {
                it.asJsonObject["reference"].asString == "1 Corinthians 9:19-23"
            }
        )
    }

    @Test
    fun blessed_rudolph_acquaviva_is_a_memorial_with_explicitly_unavailable_readings() {
        val day = daysByDate(loadPack()).getValue("2027-07-27")
        assertEquals(
            "Blessed Rudolph Acquaviva and Companions, Priests and Martyrs",
            day["celebration"].asString
        )
        assertEquals("MEMORIAL", day["rank"].asString)
        assertEquals("RED", day["colour"].asString)
        assertEquals("goa-overlay", day["source"].asString)
        assertEquals(0, day["readings"].asJsonArray.size())
        assertTrue(day["readingsUnavailable"].asBoolean)
    }

    @Test
    fun ascension_is_kept_on_sunday_with_its_readings() {
        val days = daysByDate(loadPack())
        val ascension = days.getValue("2027-05-09")
        assertEquals("The Ascension of the Lord", ascension["celebration"].asString)
        assertEquals("SOLEMNITY", ascension["rank"].asString)
        val refs = ascension["readings"].asJsonArray.map { it.asJsonObject["reference"].asString }
        assertEquals(
            listOf(
                "Acts 1:1-11",
                "Psalm 47:2-3, 6-7, 8-9",
                "Ephesians 4:1-13",
                "Mark 16:15-20"
            ),
            refs
        )
        assertEquals("WHITE", ascension["colour"].asString)
        assertFalse(ascension.has("readingsUnavailable"))

        // The Thursday before is an ordinary Easter weekday, not a duplicate Ascension.
        val thursday = days.getValue("2027-05-06")
        assertEquals("Thursday of the 6th week of Easter", thursday["celebration"].asString)
        assertEquals("FERIA", thursday["rank"].asString)
    }

    @Test
    fun extracted_ordo_typos_are_corrected_in_the_pack() {
        val days = daysByDate(loadPack())
        assertEquals(
            "Psalm 119:165, 168, 171, 172, 174, 175",
            days.getValue("2027-05-19")["readings"].asJsonArray[1].asJsonObject["reference"].asString
        )
        assertEquals(
            "Philippians 1:4-6, 8-11",
            days.getValue("2027-12-05")["readings"].asJsonArray[2].asJsonObject["reference"].asString
        )
        assertEquals(
            "Matthew 8:28-34",
            days.getValue("2027-06-30")["readings"].asJsonArray[2].asJsonObject["reference"].asString
        )
        assertEquals(
            "Genesis 41:55-57; 42:5-7a, 17-24a",
            days.getValue("2027-07-07")["readings"].asJsonArray[0].asJsonObject["reference"].asString
        )
    }

    @Test
    fun us_thanksgiving_is_not_encoded_as_a_goan_celebration() {
        val days = daysByDate(loadPack())
        days.values.forEach { day ->
            assertFalse(
                "US Thanksgiving must not leak: ${day["date"].asString}",
                day["celebration"].asString.contains("Thanksgiving")
            )
        }
        assertEquals(
            "Saint Catherine of Alexandria, Virgin and Martyr",
            days.getValue("2027-11-25")["celebration"].asString
        )
    }

    @Test
    fun seasons_follow_the_india_goa_transfer_rules() {
        val days = daysByDate(loadPack())
        val expected = mapOf(
            "2026-11-29" to "Advent",
            "2026-12-25" to "Christmas",
            "2027-01-10" to "Christmas",
            "2027-01-11" to "Ordinary Time",
            "2027-02-09" to "Ordinary Time",
            "2027-02-10" to "Lent",
            "2027-03-20" to "Lent",
            "2027-03-21" to "Holy Week",
            "2027-03-24" to "Holy Week",
            "2027-03-25" to "Holy Week",
            "2027-03-27" to "Holy Week",
            "2027-03-28" to "Eastertide",
            "2027-05-16" to "Eastertide",
            "2027-05-17" to "Ordinary Time",
            "2027-11-27" to "Ordinary Time",
            "2027-11-28" to "Advent",
            "2027-12-24" to "Advent",
            "2027-12-25" to "Christmas"
        )
        expected.forEach { (date, season) ->
            assertEquals(date, season, days.getValue(date)["season"].asString)
        }
    }

    private fun daysByDate(pack: JsonObject): Map<String, JsonObject> =
        pack["days"].asJsonArray.associate { element ->
            val day = element.asJsonObject
            day["date"].asString to day
        }

    private fun loadPack(): JsonObject {
        val path = "app/src/main/assets/packs/$packId/calendar.json"
        val root = generateSequence(File(System.getProperty("user.dir")!!)) { it.parentFile }
            .firstOrNull { File(it, path).isFile }
            ?: error("cannot locate $path")
        return JsonParser.parseReader(File(root, path).reader(Charsets.UTF_8)).asJsonObject
    }
}
