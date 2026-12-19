package com.biblia.povitrpustok.domain.repository

import com.biblia.povitrpustok.domain.model.LiturgicalDayInfo
import java.time.LocalDate

/**
 * Bundled, read-only Goan liturgical calendar (C1-08).
 *
 * The calendar comes from an APK content pack, never the network. It is not
 * a cache of the Catholic Readings API: the pack is the ordo, and a caller
 * may fall back to another source only when the calendar has no row for a
 * date.
 *
 * Queries are synchronous and may read APK assets and parse the pack on the
 * first call (and again after a failed load, because failures are not
 * cached); call them off the main thread and handle typed
 * [com.biblia.povitrpustok.core.result.ContentPackException] failures when
 * a bundled pack is absent, expired or invalid.
 */
interface LiturgicalCalendar {

    /** The calendar day for [date], or null when [date] is outside coverage. */
    fun day(date: LocalDate): LiturgicalDayInfo?

    /**
     * The covered days in the inclusive range [from]..[to], ordered by date
     * and clipped to the bundled coverage. An inverted range is empty.
     */
    fun range(from: LocalDate, to: LocalDate): List<LiturgicalDayInfo>
}
