package com.biblia.povitrpustok.data.liturgy

import com.biblia.povitrpustok.domain.model.LiturgicalDay
import com.biblia.povitrpustok.domain.model.LiturgicalDayInfo

/**
 * Maps a bundled calendar-pack row ([LiturgicalDayInfo]) to the Daily Reading
 * domain model (C1-11).
 *
 * The pack is the ordo, so its provenance travels with the row: [LiturgicalDay.colour],
 * [LiturgicalDay.source] and [LiturgicalDay.verified] are populated here and stay
 * `null` on API/Room fallback days. The pack's `rank` becomes `celebrationType`
 * (the existing UI reads that field), and the pack carries no celebration
 * description or quote. Reading references are kept verbatim; the local corpus
 * remains the only Bible-text source.
 */
object CalendarPackMapper {

    fun toLiturgicalDay(info: LiturgicalDayInfo): LiturgicalDay =
        LiturgicalDay(
            date = info.date,
            season = info.season,
            celebrationName = info.celebration,
            celebrationType = info.rank.name,
            celebrationDescription = null,
            celebrationQuote = null,
            readings = info.readingsRefs,
            properReadingsUnavailable = info.readingsUnavailable,
            colour = info.colour,
            source = info.source,
            verified = info.verified
        )
}
