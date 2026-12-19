package com.biblia.povitrpustok.data.calendar

import com.biblia.povitrpustok.core.calendar.CalendarPackParser
import com.biblia.povitrpustok.core.pack.ContentPackLoader
import com.biblia.povitrpustok.core.result.ContentPackValidationException
import com.biblia.povitrpustok.domain.model.ContentPackType
import com.biblia.povitrpustok.domain.model.LiturgicalDayInfo
import com.biblia.povitrpustok.domain.repository.LiturgicalCalendar
import java.io.IOException
import java.time.LocalDate

/**
 * [LiturgicalCalendar] backed by the bundled calendar content pack(s)
 * (C1-08).
 *
 * Packs are discovered through [ContentPackLoader] and loaded lazily on the
 * first query, so constructing the store (for example through Hilt) never
 * reads APK assets or throws for an expiring pack. Queries are synchronous
 * (they can read and parse APK assets), so callers must dispatch off the
 * main thread. A failed load is not cached: the next query retries it.
 * The pack manifest and payload are fail-closed: a missing `calendar.json`,
 * checksum mismatch, expired manifest, invalid payload, unreadable payload,
 * locale mismatch, coverage past the manifest expiry, or overlapping dates
 * across packs throws a typed
 * [com.biblia.povitrpustok.core.result.ContentPackException].
 *
 * The store is read-only and in-memory after the first load; it is never a
 * cache of the network feed.
 */
class ContentPackCalendarStore(
    private val loader: ContentPackLoader,
    private val parser: CalendarPackParser = CalendarPackParser()
) : LiturgicalCalendar {

    private val loaded: LoadedCalendars by lazy { load() }

    override fun day(date: LocalDate): LiturgicalDayInfo? = loaded.byDate[date]

    override fun range(from: LocalDate, to: LocalDate): List<LiturgicalDayInfo> {
        if (from > to) return emptyList()
        return loaded.ordered.filter { it.date >= from && it.date <= to }
    }

    private fun load(): LoadedCalendars {
        val byDate = sortedMapOf<LocalDate, LiturgicalDayInfo>()
        loader.loadAll()
            .filter { it.type == ContentPackType.CALENDAR }
            .forEach { pack ->
                if (pack.file(PAYLOAD_FILE) == null) {
                    throw ContentPackValidationException(
                        pack.id,
                        "calendar pack must declare '$PAYLOAD_FILE'"
                    )
                }
                val json = try {
                    loader.open(pack, PAYLOAD_FILE)
                        .bufferedReader(Charsets.UTF_8)
                        .use { it.readText() }
                } catch (e: IOException) {
                    throw ContentPackValidationException(
                        pack.id,
                        "calendar payload '$PAYLOAD_FILE' could not be read"
                    )
                }
                val parsed = parser.parse(pack.id, json)
                if (parsed.locale != pack.locale) {
                    throw ContentPackValidationException(
                        pack.id,
                        "calendar locale '${parsed.locale}' does not match manifest locale '${pack.locale}'"
                    )
                }
                val expiry = pack.expiry
                if (expiry != null && parsed.coversTo > expiry) {
                    throw ContentPackValidationException(
                        pack.id,
                        "calendar coverage ends ${parsed.coversTo}, after manifest expiry $expiry"
                    )
                }
                parsed.days.forEach { day ->
                    val existing = byDate.put(day.date, day)
                    if (existing != null) {
                        throw ContentPackValidationException(
                            pack.id,
                            "calendar date ${day.date} overlaps another bundled calendar pack"
                        )
                    }
                }
            }
        return LoadedCalendars(byDate, byDate.values.toList())
    }

    private data class LoadedCalendars(
        val byDate: Map<LocalDate, LiturgicalDayInfo>,
        val ordered: List<LiturgicalDayInfo>
    )

    companion object {
        const val PAYLOAD_FILE = "calendar.json"
    }
}
