package com.biblia.povitrpustok.feature.reader

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.biblia.povitrpustok.R

/**
 * Related-verses panel (S1-09): the cross-references outgoing from the
 * selected verse, ranked by votes, with the jump handled by the caller.
 * The SAME component also serves the section-level parallel-passages panel
 * (S1-10) through the parametrized title/loading/empty strings — the two
 * are mutually exclusive in the reader (one modal sheet at a time), which
 * is why both share the `reader.related.*` test tags.
 *
 * Rows carry edition-aware labels built by the ViewModel ("Isaiah 45:18-20");
 * a cross-testament emphasis filter (the NT<->OT emphasis the roadmap asks
 * for) narrows the list without touching the underlying ranking. An absent
 * asset reads exactly like a verse without references — the empty state
 * never implies an error.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RelatedVersesSheet(
    title: String,
    loadingText: String,
    emptyText: String,
    related: List<RelatedVerseUi>?,
    onDismiss: () -> Unit,
    onJump: (RelatedVerseUi) -> Unit,
    modifier: Modifier = Modifier
) {
    var crossTestamentOnly by rememberSaveable { mutableStateOf(false) }
    // skipPartiallyExpanded like the chapter picker: the rows must compose
    // immediately, not below a peeked sheet fold.
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        modifier = modifier.testTag("reader.related")
    ) {
        Column(modifier = Modifier.fillMaxWidth().padding(bottom = 24.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp)
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilterChip(
                    selected = !crossTestamentOnly,
                    onClick = { crossTestamentOnly = false },
                    label = { Text(stringResource(R.string.reader_related_filter_all)) },
                    modifier = Modifier.testTag("reader.related.filter_all")
                )
                FilterChip(
                    selected = crossTestamentOnly,
                    onClick = { crossTestamentOnly = true },
                    label = { Text(stringResource(R.string.reader_related_filter_cross)) },
                    modifier = Modifier.testTag("reader.related.filter_cross")
                )
            }

            when {
                related == null -> {
                    Text(
                        text = loadingText,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 24.dp, vertical = 20.dp)
                            .testTag("reader.related.loading")
                    )
                }

                related.isEmpty() -> {
                    Text(
                        text = emptyText,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 24.dp, vertical = 20.dp)
                            .testTag("reader.related.empty")
                    )
                }

                else -> {
                    val rows = if (crossTestamentOnly) {
                        related.filter { it.crossTestament }
                    } else {
                        related
                    }
                    if (rows.isEmpty()) {
                        Text(
                            text = stringResource(R.string.reader_related_filter_empty),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 24.dp, vertical = 20.dp)
                                .testTag("reader.related.filter_empty")
                        )
                    } else {
                        LazyColumn(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(max = 420.dp)
                        ) {
                            items(rows) { item ->
                                val voteDescription = stringResource(
                                    R.string.reader_related_votes,
                                    item.reference.votes
                                )
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 48.dp)
                                        .clickable { onJump(item) }
                                        .testTag("reader.related.row"),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    Text(
                                        text = item.display,
                                        style = MaterialTheme.typography.bodyLarge,
                                        modifier = Modifier
                                            .padding(start = 24.dp, top = 12.dp, bottom = 12.dp)
                                            .weight(1f)
                                    )
                                    Text(
                                        text = item.reference.votes.toString(),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier
                                            .padding(end = 24.dp)
                                            .semantics { contentDescription = voteDescription }
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
