package com.biblia.povitrpustok.data.liturgy

import com.biblia.povitrpustok.domain.model.LiturgicalDay
import com.biblia.povitrpustok.domain.model.LiturgicalReading
import com.biblia.povitrpustok.domain.model.ReadingType
import com.biblia.povitrpustok.domain.reference.ScriptureReferenceParser
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The Goan particular-calendar corrections. The feed is US-calendar; these
 * tests pin the dates where it mislabels or omits a Goan celebration, uses US
 * readings, or needs the Goan proper reading references.
 */
class GoaCalendarOverridesTest {

    private fun day(
        date: LocalDate,
        name: String? = "Feria",
        type: String? = "FERIA",
        readings: List<LiturgicalReading> = listOf(
            LiturgicalReading(ReadingType.GOSPEL, "Matthew 7:21, 24-27")
        )
    ) = LiturgicalDay(
        date = date,
        season = "Ordinary Time",
        celebrationName = name,
        celebrationType = type,
        celebrationDescription = null,
        celebrationQuote = null,
        readings = readings
    )

    private fun readings(vararg pairs: Pair<ReadingType, String>): List<LiturgicalReading> =
        pairs.map { (type, reference) -> LiturgicalReading(type, reference) }

    @Test
    fun saint_francis_xavier_is_a_solemnity_with_his_proper_readings() {
        val result = GoaCalendarOverrides.apply(
            day(LocalDate.of(2026, 12, 3), "Saint Francis Xavier, Priest", "MEMORIAL")
        )

        assertEquals("Saint Francis Xavier, Patron of India, Priest", result.celebrationName)
        assertEquals("SOLEMNITY", result.celebrationType)
        assertEquals(
            readings(
                ReadingType.FIRST_READING to "Jeremiah 1:4-9",
                ReadingType.RESPONSORIAL_PSALM to "Psalm 71:1-2, 5-6, 8-9, 14-15ab",
                ReadingType.SECOND_READING to "2 Corinthians 4:7-15",
                ReadingType.GOSPEL to "Luke 10:1-16"
            ),
            result.readings
        )
        assertFalse(result.properReadingsUnavailable)
    }

    @Test
    fun the_goan_solemnities_have_their_proper_readings() {
        val josephVaz = GoaCalendarOverrides.apply(day(LocalDate.of(2027, 1, 16)))
        assertEquals("Saint Joseph Vaz, Patron of the Archdiocese", josephVaz.celebrationName)
        assertEquals("SOLEMNITY", josephVaz.celebrationType)
        assertEquals(
            readings(
                ReadingType.FIRST_READING to "Jeremiah 1:4-10",
                ReadingType.RESPONSORIAL_PSALM to "Psalm 112:1-2, 3-4, 5-6",
                ReadingType.SECOND_READING to "1 Corinthians 9:19-23",
                ReadingType.GOSPEL to "Luke 10:1-9"
            ),
            josephVaz.readings
        )
        assertFalse(josephVaz.properReadingsUnavailable)

        val therese = GoaCalendarOverrides.apply(day(LocalDate.of(2027, 10, 1), "Saint Therese of Lisieux", "FEAST"))
        assertEquals(
            "Saint Therese of the Child Jesus, Virgin and Doctor, Joint Principal Patroness of the Missions",
            therese.celebrationName
        )
        assertEquals("SOLEMNITY", therese.celebrationType)
        assertEquals(
            readings(
                ReadingType.FIRST_READING to "Isaiah 66:10-14c",
                ReadingType.RESPONSORIAL_PSALM to "Psalm 131:1-2, 3",
                ReadingType.SECOND_READING to "1 Corinthians 7:25-35",
                ReadingType.GOSPEL to "Matthew 18:1-5"
            ),
            therese.readings
        )
        assertFalse(therese.properReadingsUnavailable)
    }

    @Test
    fun the_goan_feasts_and_memorials_have_their_proper_readings() {
        val deBritto = GoaCalendarOverrides.apply(day(LocalDate.of(2026, 2, 4)))
        assertEquals("Saint John de Britto, Martyr", deBritto.celebrationName)
        assertEquals("FEAST", deBritto.celebrationType)
        assertEquals(
            readings(
                ReadingType.FIRST_READING to "1 Corinthians 9:19-27",
                ReadingType.RESPONSORIAL_PSALM to "Psalm 68:27-29, 32-34a, 34b-35d",
                ReadingType.GOSPEL to "John 12:20-32"
            ),
            deBritto.readings
        )
        assertFalse(deBritto.properReadingsUnavailable)

        val cathedral = GoaCalendarOverrides.apply(day(LocalDate.of(2026, 2, 6)))
        assertEquals("Dedication of the Cathedral", cathedral.celebrationName)
        assertEquals("FEAST", cathedral.celebrationType)
        assertEquals(
            readings(
                ReadingType.FIRST_READING to "Isaiah 56:1, 6-7",
                ReadingType.RESPONSORIAL_PSALM to "Psalm 84:2-4, 9-10",
                ReadingType.SECOND_READING to "Ephesians 2:19-22",
                ReadingType.GOSPEL to "John 2:13-22"
            ),
            cathedral.readings
        )
        assertFalse(cathedral.properReadingsUnavailable)

        val catherine = GoaCalendarOverrides.apply(
            day(LocalDate.of(2026, 11, 25), "Saint Catherine of Alexandria", "MEMORIAL")
        )
        assertEquals("Saint Catherine of Alexandria, Virgin and Martyr", catherine.celebrationName)
        assertEquals("MEMORIAL", catherine.celebrationType)
        assertEquals(
            readings(
                ReadingType.FIRST_READING to "Wisdom 3:1-9",
                ReadingType.RESPONSORIAL_PSALM to "Psalm 126:1-2ab, 2cd-3, 4-5, 6",
                ReadingType.SECOND_READING to "2 Corinthians 10:17-11:2",
                ReadingType.GOSPEL to "Matthew 10:28-33"
            ),
            catherine.readings
        )
        assertFalse(catherine.properReadingsUnavailable)

        val crucifix = GoaCalendarOverrides.apply(day(LocalDate.of(2026, 11, 27)))
        assertEquals("The Holy Crucifix", crucifix.celebrationName)
        assertEquals("MEMORIAL", crucifix.celebrationType)
        assertEquals(
            readings(
                ReadingType.FIRST_READING to "Numbers 21:4b-9",
                ReadingType.RESPONSORIAL_PSALM to "Psalm 78:1-2, 34-35, 36-37, 38",
                ReadingType.GOSPEL to "John 3:13-17"
            ),
            crucifix.readings
        )
        assertFalse(crucifix.properReadingsUnavailable)
    }

    @Test
    fun saint_catherine_takes_precedence_over_us_thanksgiving_in_2027() {
        val result = GoaCalendarOverrides.apply(
            day(LocalDate.of(2027, 11, 25), "Thanksgiving Day", "MEMORIAL")
        )

        assertEquals("Saint Catherine of Alexandria, Virgin and Martyr", result.celebrationName)
        assertEquals("MEMORIAL", result.celebrationType)
        assertEquals(4, result.readings.size)
        assertFalse(result.properReadingsUnavailable)
    }

    @Test
    fun blessed_rudolph_acquaviva_is_a_memorial_with_unavailable_proper_readings() {
        val result = GoaCalendarOverrides.apply(
            day(LocalDate.of(2027, 7, 27), "Feria", "FERIA")
        )

        assertEquals(
            "Blessed Rudolph Acquaviva and Companions, Priests and Martyrs",
            result.celebrationName
        )
        assertEquals("MEMORIAL", result.celebrationType)
        assertTrue(result.readings.isEmpty())
        assertTrue(result.properReadingsUnavailable)
    }

    @Test
    fun saint_francis_xavier_is_corrected_in_2027_too() {
        val result = GoaCalendarOverrides.apply(day(LocalDate.of(2027, 12, 3)))

        assertEquals("Saint Francis Xavier, Patron of India, Priest", result.celebrationName)
        assertEquals("SOLEMNITY", result.celebrationType)
        assertEquals(4, result.readings.size)
        assertFalse(result.properReadingsUnavailable)
    }

    @Test
    fun thanksgiving_day_is_not_imported_as_a_goan_celebration() {
        val result = GoaCalendarOverrides.apply(
            day(LocalDate.of(2026, 11, 26), "Thanksgiving Day", "MEMORIAL")
        )

        assertEquals("Thursday in Ordinary Time", result.celebrationName)
        assertEquals("FERIA", result.celebrationType)
        assertTrue(result.readings.isEmpty())
        assertTrue(result.properReadingsUnavailable)
    }

    @Test
    fun saint_thomas_is_a_solemnity_with_his_proper_readings() {
        val result = GoaCalendarOverrides.apply(
            day(LocalDate.of(2026, 7, 3), "Saint Thomas the Apostle", "FEAST")
        )

        assertEquals("Saint Thomas, Apostle of India", result.celebrationName)
        assertEquals("SOLEMNITY", result.celebrationType)
        assertEquals(
            readings(
                ReadingType.FIRST_READING to "Acts 10:24-35",
                ReadingType.RESPONSORIAL_PSALM to "Psalm 42:2-3; 43:3-4",
                ReadingType.SECOND_READING to "1 Peter 1:3-9",
                ReadingType.GOSPEL to "John 20:24-29"
            ),
            result.readings
        )
        assertFalse(result.properReadingsUnavailable)
    }

    @Test
    fun ascension_sunday_readings_are_kept_in_india_and_goa() {
        val ascensionReadings = listOf(
            LiturgicalReading(ReadingType.FIRST_READING, "Acts 1:1-11"),
            LiturgicalReading(ReadingType.SECOND_READING, "Ephesians 1:17-23"),
            LiturgicalReading(ReadingType.GOSPEL, "Matthew 28:16-20")
        )
        val result = GoaCalendarOverrides.apply(
            day(LocalDate.of(2026, 5, 17), "7th Sunday of Easter", "SUNDAY", ascensionReadings)
        )

        assertEquals("7th Sunday of Easter", result.celebrationName)
        assertEquals("SUNDAY", result.celebrationType)
        assertEquals(ascensionReadings, result.readings)
        assertFalse(result.properReadingsUnavailable)
    }

    @Test
    fun ascension_sunday_readings_are_kept_in_2027() {
        val ascensionReadings = listOf(
            LiturgicalReading(ReadingType.FIRST_READING, "Acts 1:1-11"),
            LiturgicalReading(ReadingType.SECOND_READING, "Ephesians 1:17-23"),
            LiturgicalReading(ReadingType.GOSPEL, "Mark 16:15-20")
        )
        val result = GoaCalendarOverrides.apply(
            day(LocalDate.of(2027, 5, 9), "7th Sunday of Easter", "SUNDAY", ascensionReadings)
        )

        assertEquals("7th Sunday of Easter", result.celebrationName)
        assertEquals("SUNDAY", result.celebrationType)
        assertEquals(ascensionReadings, result.readings)
        assertFalse(result.properReadingsUnavailable)
    }

    @Test
    fun ascension_thursday_2026_is_restored_to_saint_matthias() {
        val result = GoaCalendarOverrides.apply(
            day(LocalDate.of(2026, 5, 14), "Ascension of the Lord", "SOLEMNITY")
        )

        assertEquals("Saint Matthias, Apostle", result.celebrationName)
        assertEquals("FEAST", result.celebrationType)
        assertEquals(
            listOf(
                LiturgicalReading(ReadingType.FIRST_READING, "Acts 1:15-17, 20-26"),
                LiturgicalReading(ReadingType.RESPONSORIAL_PSALM, "Psalm 113:1b-2, 3-4, 5-6, 7-8"),
                LiturgicalReading(ReadingType.GOSPEL, "John 15:9-17")
            ),
            result.readings
        )
        assertFalse(result.properReadingsUnavailable)
    }

    @Test
    fun ascension_thursday_2027_is_a_normal_easter_weekday() {
        val result = GoaCalendarOverrides.apply(
            day(LocalDate.of(2027, 5, 6), "Ascension of the Lord", "SOLEMNITY")
        )

        assertEquals("Thursday of the 6th week of Easter", result.celebrationName)
        assertEquals("FERIA", result.celebrationType)
        assertEquals(
            listOf(
                LiturgicalReading(ReadingType.FIRST_READING, "Acts 18:1-8"),
                LiturgicalReading(ReadingType.RESPONSORIAL_PSALM, "Psalm 98:1, 2-3ab, 3cd-4"),
                LiturgicalReading(ReadingType.GOSPEL, "John 16:16-20")
            ),
            result.readings
        )
        assertFalse(result.properReadingsUnavailable)
    }

    @Test
    fun us_thanksgiving_readings_are_suppressed_in_goa() {
        val result = GoaCalendarOverrides.apply(
            day(LocalDate.of(2026, 11, 26), "Thursday of the 34th week of Ordinary Time", "FERIA")
        )

        assertEquals("Thursday in Ordinary Time", result.celebrationName)
        assertEquals("FERIA", result.celebrationType)
        assertTrue(result.readings.isEmpty())
        assertTrue(result.properReadingsUnavailable)
    }

    @Test
    fun years_outside_the_feed_range_are_not_guessed() {
        val original = day(LocalDate.of(2028, 12, 3), "Saint Francis Xavier, Priest", "MEMORIAL")
        val result = GoaCalendarOverrides.apply(original)

        assertEquals(original, result)
    }

    @Test
    fun every_override_reading_reference_is_parseable() {
        val goanDates = listOf(
            LocalDate.of(2026, 1, 16),
            LocalDate.of(2026, 2, 4),
            LocalDate.of(2026, 2, 6),
            LocalDate.of(2026, 7, 3),
            LocalDate.of(2026, 10, 1),
            LocalDate.of(2026, 11, 25),
            LocalDate.of(2026, 11, 27),
            LocalDate.of(2026, 12, 3),
            LocalDate.of(2026, 5, 14),
            LocalDate.of(2027, 5, 6)
        )
        goanDates.forEach { date ->
            GoaCalendarOverrides.apply(day(date)).readings.forEach { reading ->
                assertTrue(
                    "$date '${reading.reference}' must parse",
                    ScriptureReferenceParser.parse(reading.reference) is ScriptureReferenceParser.Result.Valid
                )
            }
        }
    }

    @Test
    fun normal_days_are_unchanged() {
        val original = day(LocalDate.of(2026, 12, 4), "Friday of the 1st week of Advent", "FERIA")
        val result = GoaCalendarOverrides.apply(original)

        assertEquals(original, result)
    }
}
