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
 * Cross-references: disclosure page.
 *
 * The bundled cross-reference dataset is its own disclosure (own source,
 * licence and attribution), like the English editions. The page states the
 * two facts a reader needs: where the links come from and what happens when
 * an edition's numbering differs from the dataset's KJV versification — the
 * same best-effort rule the Douay-Rheims page documents for its psalm
 * numbering. It also carries the project-curated CC0 deuterocanon
 * annotations as a separate attribution.
 */
@Composable
fun AboutXrefsScreen(
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    AboutPageScaffold(
        title = stringResource(R.string.about_xrefs_title),
        onBack = onBack,
        backTag = "about.xrefs.back",
        screenTag = "about.xrefs.screen",
        modifier = modifier
    ) {
        AboutLead(text = stringResource(R.string.about_xrefs_lead))
        Spacer(modifier = Modifier.height(12.dp))
        AboutBody(
            text = stringResource(R.string.about_xrefs_body),
            modifier = Modifier.testTag("about.xrefs.body")
        )

        Spacer(modifier = Modifier.height(20.dp))
        AboutRule()
        Spacer(modifier = Modifier.height(24.dp))

        AboutSectionLabel(
            text = stringResource(R.string.about_xrefs_licence_label),
            modifier = Modifier.testTag("about.xrefs.licence_label")
        )
        Spacer(modifier = Modifier.height(8.dp))
        AboutBody(
            text = stringResource(R.string.about_xrefs_licence),
            modifier = Modifier.testTag("about.xrefs.licence")
        )
        Spacer(modifier = Modifier.height(8.dp))
        AboutNote(
            text = stringResource(R.string.about_xrefs_attribution),
            modifier = Modifier.testTag("about.xrefs.attribution")
        )
        Spacer(modifier = Modifier.height(12.dp))
        AboutBody(
            text = stringResource(R.string.about_xrefs_curated_licence),
            modifier = Modifier.testTag("about.xrefs.curated_licence")
        )
        Spacer(modifier = Modifier.height(8.dp))
        AboutNote(
            text = stringResource(R.string.about_xrefs_curated_attribution),
            modifier = Modifier.testTag("about.xrefs.curated_attribution")
        )

        Spacer(modifier = Modifier.height(28.dp))
        AboutSectionLabel(
            text = stringResource(R.string.about_xrefs_links_label),
            modifier = Modifier.testTag("about.xrefs.links_label")
        )
        Spacer(modifier = Modifier.height(12.dp))

        AboutRowGroup {
            AboutLinkRow(
                label = stringResource(R.string.about_xrefs_source_label),
                url = XREFS_SOURCE,
                tag = "about.xrefs.source"
            )
            AboutRowDivider()
            AboutLinkRow(
                label = stringResource(R.string.about_xrefs_data_label),
                url = XREFS_DATA,
                tag = "about.xrefs.data",
                meta = stringResource(R.string.about_xrefs_data_meta)
            )
        }

        Spacer(modifier = Modifier.height(20.dp))
        AboutNote(
            text = stringResource(R.string.about_xrefs_note),
            modifier = Modifier.testTag("about.xrefs.note")
        )
    }
}

/** The OpenBible.info project page behind the dataset. */
private const val XREFS_SOURCE = "https://www.openbible.info/labs/cross-references/"

/** The exact archive the pipeline pins by SHA-256. */
private const val XREFS_DATA = "https://a.openbible.info/data/cross-references.zip"
