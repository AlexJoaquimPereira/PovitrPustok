package com.biblia.povitrpustok.core.calendar

import com.biblia.povitrpustok.domain.model.LiturgicalDayInfo
import java.time.LocalDate

/**
 * Parsed and validated payload of one bundled calendar content pack (C1-08).
 *
 * [days] is contiguous, ordered and exactly covers [coversFrom]..[coversTo].
 */
data class CalendarPack(
    val packId: String,
    val calendarId: String,
    val title: String,
    val locale: String,
    val year: Int,
    val coversFrom: LocalDate,
    val coversTo: LocalDate,
    val days: List<LiturgicalDayInfo>
)
