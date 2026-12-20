package com.biblia.povitrpustok.feature.about

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.biblia.povitrpustok.R

/**
 * Bundled calendar pack disclosure page (C1-11).
 *
 * The Goa and Daman calendar pack is its own shipped data source, separate
 * from both the Bible editions and the fallback Catholic Readings API. The page
 * states what it contains, its coverage, the source links and the CC0 1.0
 * dedication limited to the project's compilation, plus the honest limitation:
 * the one-person compilation is self-checked, not reviewed or approved by an
 * ecclesiastical authority. No source prose is reproduced.
 */
@Composable
fun AboutCalendarScreen(
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    AboutPageScaffold(
        title = stringResource(R.string.about_calendar_title),
        onBack = onBack,
        backTag = "about.calendar.back",
        screenTag = "about.calendar.screen",
        modifier = modifier
    ) {
        AboutLead(text = stringResource(R.string.about_calendar_lead))
        Spacer(modifier = Modifier.height(12.dp))
        AboutBody(
            text = stringResource(R.string.about_calendar_body),
            modifier = Modifier.testTag("about.calendar.body")
        )

        Spacer(modifier = Modifier.height(20.dp))
        AboutRule()
        Spacer(modifier = Modifier.height(24.dp))

        AboutSectionLabel(
            text = stringResource(R.string.about_calendar_licence_label),
            modifier = Modifier.testTag("about.calendar.licence_label")
        )
        Spacer(modifier = Modifier.height(8.dp))
        AboutBody(
            text = stringResource(R.string.about_calendar_licence),
            modifier = Modifier.testTag("about.calendar.licence")
        )
        Spacer(modifier = Modifier.height(8.dp))
        AboutNote(
            text = stringResource(R.string.about_calendar_attribution),
            modifier = Modifier.testTag("about.calendar.attribution")
        )

        Spacer(modifier = Modifier.height(28.dp))
        AboutSectionLabel(
            text = stringResource(R.string.about_calendar_links_label),
            modifier = Modifier.testTag("about.calendar.links_label")
        )
        Spacer(modifier = Modifier.height(12.dp))

        AboutRowGroup {
            AboutLinkRow(
                label = stringResource(R.string.about_calendar_source_label),
                url = CCBI_ORDO_2027_URL,
                tag = "about.calendar.source",
                meta = stringResource(R.string.about_calendar_source_meta)
            )
        }

        Spacer(modifier = Modifier.height(20.dp))
        AboutNote(
            text = stringResource(R.string.about_calendar_note),
            modifier = Modifier.testTag("about.calendar.note")
        )
    }
}

/** The public CCBI page for the 2027 Liturgical Calendar (Ordo) source. */
internal const val CCBI_ORDO_2027_URL =
    "https://www.ccbi.in/post/liturgical-calendar-ordo-for-the-year-2026-2027"
