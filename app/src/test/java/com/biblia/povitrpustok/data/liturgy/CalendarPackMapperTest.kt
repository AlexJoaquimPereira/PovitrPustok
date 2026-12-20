package com.biblia.povitrpustok.data.liturgy

import com.biblia.povitrpustok.domain.model.LiturgicalColour
import com.biblia.povitrpustok.domain.model.LiturgicalDayInfo
import com.biblia.povitrpustok.domain.model.LiturgicalRank
import com.biblia.povitrpustok.domain.model.LiturgicalReading
import com.biblia.povitrpustok.domain.model.ReadingType
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** C1-11: pack rows map to the Daily Reading domain model with provenance. */
class CalendarPackMapperTest {

    @Test
    fun maps_pack_fields_and_provenance() {
        val readings = listOf(
            LiturgicalReading(ReadingType.FIRST_READING, "Acts 1:1-11"),
            LiturgicalReading(ReadingType.RESPONSORIAL_PSALM, "Psalm 47:2-3, 6-7, 8-9"),
            LiturgicalReading(ReadingType.SECOND_READING, "Ephesians 4:1-13"),
            LiturgicalReading(ReadingType.GOSPEL, "Mark 16:15-20")
        )
        val info = LiturgicalDayInfo(
            date = LocalDate.of(2027, 5, 9),
            season = "Eastertide",
            colour = LiturgicalColour.WHITE,
            rank = LiturgicalRank.SOLEMNITY,
            celebration = "The Ascension of the Lord",
            readingsRefs = readings,
            source = "ccbi-ordo-2027",
            verified = true
        )

        val day = CalendarPackMapper.toLiturgicalDay(info)

        assertEquals(info.date, day.date)
        assertEquals("Eastertide", day.season)
        assertEquals("The Ascension of the Lord", day.celebrationName)
        assertEquals("SOLEMNITY", day.celebrationType)
        assertNull(day.celebrationDescription)
        assertNull(day.celebrationQuote)
        assertEquals(readings, day.readings)
        assertFalse(day.properReadingsUnavailable)
        assertEquals(LiturgicalColour.WHITE, day.colour)
        assertEquals("ccbi-ordo-2027", day.source)
        assertEquals(true, day.verified)
    }

    @Test
    fun maps_a_readings_unavailable_row_without_inventing_readings() {
        val info = LiturgicalDayInfo(
            date = LocalDate.of(2027, 7, 27),
            season = "Ordinary Time",
            colour = LiturgicalColour.RED,
            rank = LiturgicalRank.MEMORIAL,
            celebration = "Blessed Rudolph Acquaviva and Companions",
            readingsRefs = emptyList(),
            readingsUnavailable = true,
            source = "goa-overlay",
            verified = true
        )

        val day = CalendarPackMapper.toLiturgicalDay(info)

        assertTrue(day.properReadingsUnavailable)
        assertTrue(day.readings.isEmpty())
        assertEquals("MEMORIAL", day.celebrationType)
        assertEquals(LiturgicalColour.RED, day.colour)
        assertEquals("goa-overlay", day.source)
        assertEquals(true, day.verified)
    }
}
