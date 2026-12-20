package com.biblia.povitrpustok.feature.about

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.biblia.povitrpustok.R
import com.google.gson.JsonParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * C1-11: the calendar-pack disclosure must match the bundled manifest and the
 * fallback API page must describe pack-first behaviour truthfully.
 */
@RunWith(RobolectricTestRunner::class)
class CalendarPackDisclosureTest {

    private val context: Context
        get() = ApplicationProvider.getApplicationContext()

    private fun manifest() = assetJson("packs/goa-calendar-2027/manifest.json")

    private fun calendarPayload() = assetJson("packs/goa-calendar-2027/calendar.json")

    private fun assetJson(path: String) = context.assets.open(path)
        .bufferedReader(Charsets.UTF_8)
        .use { JsonParser.parseReader(it).asJsonObject }

    @Test
    fun calendar_page_attribution_matches_the_bundled_manifest() {
        val pack = manifest()
        assertEquals(
            pack["attribution"].asString,
            context.getString(R.string.about_calendar_attribution)
        )
    }

    @Test
    fun calendar_page_licence_is_cc0_for_the_compilation_only() {
        val licence = context.getString(R.string.about_calendar_licence)
        assertTrue(licence.contains("CC0 1.0"))
        assertTrue(licence.contains("compilation"))
        assertTrue(licence.contains("not to the underlying source editions"))
        assertTrue(
            "the manifest keeps the SPDX form of the same licence",
            manifest()["licence"].asString.startsWith("CC0")
        )
        assertTrue(
            "the page must not claim ecclesiastical review",
            context.getString(R.string.about_calendar_note)
                .contains("not produced, reviewed or approved")
        )
    }

    @Test
    fun calendar_page_source_link_matches_the_manifest_source_url() {
        val source = calendarPayload()["sources"].asJsonArray
            .map { it.asJsonObject }
            .first { it["id"].asString == "ccbi-ordo-2027" }
        assertEquals(source["url"].asString, CCBI_ORDO_2027_URL)
    }

    @Test
    fun api_page_says_the_pack_is_primary_and_pack_days_make_no_request() {
        val lead = context.getString(R.string.about_api_lead)
        val body = context.getString(R.string.about_api_body)
        assertTrue(lead.contains("bundled Goan calendar pack first"))
        assertTrue(lead.contains("fall back"))
        assertTrue(body.contains("On a bundled calendar day the app makes no request"))
        assertTrue(body.contains("When a fallback day needs the network, it sends only the date"))
        assertTrue(
            "the API page must not keep the stale API-only lead",
            !lead.contains("Daily Reading uses the Catholic Readings API, maintained by cpbjr.")
        )
    }

    @Test
    fun calendar_page_coverage_and_body_match_the_2027_pack_dates() {
        val body = context.getString(R.string.about_calendar_body)
        assertTrue(body.contains("29 November 2026"))
        assertTrue(body.contains("31 December 2027"))
        assertTrue(body.contains("No Lectionary, Missal, Ordo or bulletin prose is reproduced"))
    }
}
