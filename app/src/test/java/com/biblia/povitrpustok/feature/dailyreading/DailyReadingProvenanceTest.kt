package com.biblia.povitrpustok.feature.dailyreading

import com.biblia.povitrpustok.domain.model.LiturgicalDay
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** C1-11: only bundled-pack rows surface a source/verified claim. */
class DailyReadingProvenanceTest {

    private fun day(source: String? = null, verified: Boolean? = null) = LiturgicalDay(
        date = LocalDate.of(2027, 10, 1),
        season = "Ordinary Time",
        celebrationName = "Saint Therese of the Child Jesus",
        celebrationType = "SOLEMNITY",
        celebrationDescription = null,
        celebrationQuote = null,
        readings = emptyList(),
        source = source,
        verified = verified
    )

    @Test
    fun api_fallback_days_have_no_pack_provenance() {
        assertNull(DailyReadingProvenance.of(day()))
        assertNull(DailyReadingProvenance.of(day(source = "   ")))
    }

    @Test
    fun known_pack_sources_use_readable_labels() {
        assertEquals("CCBI Ordo 2027", DailyReadingProvenance.sourceLabel("ccbi-ordo-2027"))
        assertEquals(
            "Goa and Daman particular calendar",
            DailyReadingProvenance.sourceLabel("goa-overlay")
        )
    }

    @Test
    fun unknown_future_source_ids_are_shown_verbatim() {
        assertEquals("future-source", DailyReadingProvenance.sourceLabel("future-source"))
    }

    @Test
    fun verified_flag_maps_to_checked_and_unchecked_states() {
        assertEquals(
            DailyProvenance("Goa and Daman particular calendar", DailyProvenanceStatus.CHECKED),
            DailyReadingProvenance.of(day(source = "goa-overlay", verified = true))
        )
        assertEquals(
            DailyProvenance("Goa and Daman particular calendar", DailyProvenanceStatus.NOT_CHECKED),
            DailyReadingProvenance.of(day(source = "goa-overlay", verified = false))
        )
        assertEquals(
            DailyProvenance("Goa and Daman particular calendar", DailyProvenanceStatus.UNSPECIFIED),
            DailyReadingProvenance.of(day(source = "goa-overlay", verified = null))
        )
    }
}
