package com.biblia.povitrpustok.domain.model

import java.time.LocalDate

/**
 * A liturgical day (implementation plan §5, §19): celebration metadata
 * plus an ordered list of readings. Optional fields reflect the fact that
 * not every day has the same set of readings or celebration data.
 *
 * The API provides references only — never Bible text; the local corpus
 * remains the authoritative Bible source.
 */
data class LiturgicalDay(
    val date: LocalDate,
    val season: String?,
    val celebrationName: String?,
    val celebrationType: String?,
    val celebrationDescription: String?,
    val celebrationQuote: String?,
    val readings: List<LiturgicalReading>,
    /**
     * True when the celebration is known but the feed has no proper readings
     * for it. The screen shows an explicit notice instead of ferial readings.
     */
    val properReadingsUnavailable: Boolean = false,
    /**
     * Liturgical colour from the bundled calendar pack (C1-11), or `null`
     * when the day came from the API/Room fallback.
     */
    val colour: LiturgicalColour? = null,
    /**
     * Source id declared by the bundled calendar pack (for example
     * `ccbi-ordo-2027`), or `null` for an API/Room fallback day.
     */
    val source: String? = null,
    /**
     * Whether the bundled pack marks this row as checked against its cited
     * sources, or `null` for an API/Room fallback day (no pack claim).
     */
    val verified: Boolean? = null
)
