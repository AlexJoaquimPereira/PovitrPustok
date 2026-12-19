/*
 * Copyright 2026 Alex Pereira
 * SPDX-License-Identifier: Apache-2.0
 */
package com.biblia.povitrpustok.data.liturgy

import com.biblia.povitrpustok.domain.model.LiturgicalDay
import com.biblia.povitrpustok.domain.model.LiturgicalReading
import com.biblia.povitrpustok.domain.model.ReadingType
import java.time.LocalDate

/**
 * Goan particular-calendar corrections for the Catholic Readings API.
 *
 * The feed follows the US calendar. On Goan solemnities and feasts it can
 * report a ferial memorial (e.g. St Francis Xavier on 3 December) and the
 * ferial readings, or omit the celebration entirely (St Joseph Vaz on
 * 16 January). These overrides correct the celebration and either supply the
 * Goan proper references or explicitly mark them unavailable instead of
 * presenting the feed's imported or ferial readings as the day's readings.
 * References only — no lectionary or missal text is reproduced.
 *
 * Applied to the network result in the repository and to cache reads in
 * [LiturgicalCacheMapper], so an already cached day is corrected without a
 * database migration and the cache can keep the raw feed.
 *
 * Within 2026–2027, fixed celebrations apply every year; the movable US
 * anomalies are year-specific. The feed currently covers only those two years,
 * and the 2026–2027 fixed feasts do not fall on a Sunday. If the feed is
 * extended, add the new year's US Thanksgiving, and re-check Sunday
 * precedence before widening the year guard. India/Goa transfer Ascension to
 * the Seventh Sunday of Easter, so the Seventh Sunday keeps the feed's
 * Ascension readings while Ascension Thursday is restored (St Matthias in
 * 2026; a normal Easter weekday in 2027).
 */
object GoaCalendarOverrides {

    fun apply(day: LiturgicalDay): LiturgicalDay {
        val override = overrideFor(day.date) ?: return day
        return day.copy(
            celebrationName = override.name ?: day.celebrationName,
            celebrationType = override.type ?: day.celebrationType,
            season = override.season ?: day.season,
            readings = override.readings ?: day.readings,
            properReadingsUnavailable = override.readingsUnavailable
        )
    }

    private data class Override(
        val name: String? = null,
        val type: String? = null,
        val season: String? = null,
        /** null keeps the feed's readings; empty suppresses them. */
        val readings: List<LiturgicalReading>? = null,
        val readingsUnavailable: Boolean = false
    )

    private fun overrideFor(date: LocalDate): Override? = when {
        // The feed publishes 2026-2027. Outside that range the table has not
        // been validated against the Goan ordo, so do not guess.
        date.year !in 2026..2027 -> null

        date.monthValue == 1 && date.dayOfMonth == 16 -> Override(
            name = "Saint Joseph Vaz, Patron of the Archdiocese",
            type = "SOLEMNITY",
            readings = readings(
                first = "Jeremiah 1:4-10",
                psalm = "Psalm 112:1-2, 3-4, 5-6",
                second = "1 Corinthians 9:19-23",
                gospel = "Luke 10:1-9"
            )
        )

        date.monthValue == 2 && date.dayOfMonth == 4 -> Override(
            name = "Saint John de Britto, Martyr",
            type = "FEAST",
            readings = readings(
                first = "1 Corinthians 9:19-27",
                // Ordo/NAB Ps 68:29-30, 33-35a, 35b-36d; the corpus uses
                // Hebrew verse numbering. Verses 28-29 have duplicate corpus
                // mappings, so start at the uniquely mapped verse 27 to keep
                // navigation resolvable.
                psalm = "Psalm 68:27-29, 32-34a, 34b-35d",
                gospel = "John 12:20-32"
            )
        )

        date.monthValue == 2 && date.dayOfMonth == 6 -> Override(
            name = "Dedication of the Cathedral",
            type = "FEAST",
            readings = readings(
                first = "Isaiah 56:1, 6-7",
                // Ordo/NAB Ps 84:3-5, 10-11 mapped to corpus numbering.
                psalm = "Psalm 84:2-4, 9-10",
                second = "Ephesians 2:19-22",
                gospel = "John 2:13-22"
            )
        )

        date.monthValue == 7 && date.dayOfMonth == 3 -> Override(
            name = "Saint Thomas, Apostle of India",
            type = "SOLEMNITY",
            readings = readings(
                first = "Acts 10:24-35",
                psalm = "Psalm 42:2-3; 43:3-4",
                second = "1 Peter 1:3-9",
                gospel = "John 20:24-29"
            )
        )

        date.monthValue == 7 && date.dayOfMonth == 27 -> Override(
            name = "Blessed Rudolph Acquaviva and Companions, Priests and Martyrs",
            type = "MEMORIAL",
            // No proper reading set found for the Goan memorial; keep the
            // explicit unavailable notice rather than weekday readings.
            readings = emptyList(),
            readingsUnavailable = true
        )

        date.monthValue == 10 && date.dayOfMonth == 1 -> Override(
            name = "Saint Therese of the Child Jesus, Virgin and Doctor, Joint Principal Patroness of the Missions",
            type = "SOLEMNITY",
            readings = readings(
                first = "Isaiah 66:10-14c",
                psalm = "Psalm 131:1-2, 3",
                second = "1 Corinthians 7:25-35",
                gospel = "Matthew 18:1-5"
            )
        )

        date.monthValue == 11 && date.dayOfMonth == 25 -> Override(
            name = "Saint Catherine of Alexandria, Virgin and Martyr",
            type = "MEMORIAL",
            // Sé Cathedral (Old Goa) bulletin set; the first permitted option
            // is encoded for each slot.
            readings = readings(
                first = "Wisdom 3:1-9",
                psalm = "Psalm 126:1-2ab, 2cd-3, 4-5, 6",
                second = "2 Corinthians 10:17-11:2",
                gospel = "Matthew 10:28-33"
            )
        )

        date.monthValue == 11 && date.dayOfMonth == 27 -> Override(
            name = "The Holy Crucifix",
            type = "MEMORIAL",
            // Sé Cathedral bulletin cross readings; the first permitted option
            // is encoded for each slot.
            readings = readings(
                first = "Numbers 21:4b-9",
                psalm = "Psalm 78:1-2, 34-35, 36-37, 38",
                gospel = "John 3:13-17"
            )
        )

        date.monthValue == 12 && date.dayOfMonth == 3 -> Override(
            name = "Saint Francis Xavier, Patron of India, Priest",
            type = "SOLEMNITY",
            readings = readings(
                first = "Jeremiah 1:4-9",
                psalm = "Psalm 71:1-2, 5-6, 8-9, 14-15ab",
                second = "2 Corinthians 4:7-15",
                gospel = "Luke 10:1-16"
            )
        )

        // The feed marks Ascension Thursday with the Ascension readings even
        // though India/Goa transfer Ascension to Sunday. Restore the proper
        // celebration of the Thursday: in 2026 it is St Matthias (Feast); in
        // 2027 it is the Thursday of the 6th week of Easter.
        date == LocalDate.of(2026, 5, 14) -> Override(
            name = "Saint Matthias, Apostle",
            type = "FEAST",
            readings = readings(
                first = "Acts 1:15-17, 20-26",
                psalm = "Psalm 113:1b-2, 3-4, 5-6, 7-8",
                gospel = "John 15:9-17"
            )
        )

        date == LocalDate.of(2027, 5, 6) -> Override(
            name = "Thursday of the 6th week of Easter",
            type = "FERIA",
            readings = readings(
                first = "Acts 18:1-8",
                psalm = "Psalm 98:1, 2-3ab, 3cd-4",
                gospel = "John 16:16-20"
            )
        )

        // The feed carries US Thanksgiving readings on the fourth Thursday of
        // November (26 November 2026). Goa keeps the weekday; suppress the
        // imported readings. In 2027 the fourth Thursday is 25 November, which
        // is St Catherine's memorial (handled above).
        date == LocalDate.of(2026, 11, 26) -> Override(
            name = "Thursday in Ordinary Time",
            type = "FERIA",
            season = "Ordinary Time",
            readings = emptyList(),
            readingsUnavailable = true
        )

        else -> null
    }

    private fun readings(
        first: String? = null,
        psalm: String? = null,
        second: String? = null,
        gospel: String? = null
    ): List<LiturgicalReading> = buildList {
        first?.let { add(LiturgicalReading(ReadingType.FIRST_READING, it)) }
        psalm?.let { add(LiturgicalReading(ReadingType.RESPONSORIAL_PSALM, it)) }
        second?.let { add(LiturgicalReading(ReadingType.SECOND_READING, it)) }
        gospel?.let { add(LiturgicalReading(ReadingType.GOSPEL, it)) }
    }
}
