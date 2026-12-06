package com.biblia.povitrpustok.feature.reader

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.biblia.povitrpustok.R
import com.biblia.povitrpustok.ui.theme.LocalScripturePalette
import com.biblia.povitrpustok.ui.theme.ScripturePalette

/**
 * The highlight palette sheet (S1-12): four swatches matching
 * [ScripturePalette.highlight]'s stable indexes plus a remove entry when the
 * verse already carries a highlight. Every swatch is a 48 dp target with a
 * localized content description, so TalkBack announces a colour, not a swatch.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun HighlightSheet(
    selectedIndex: Int?,
    onDismiss: () -> Unit,
    onSelect: (Int) -> Unit,
    onRemove: () -> Unit
) {
    val palette = LocalScripturePalette.current
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("reader.highlight_sheet")
    ) {
        Column(modifier = Modifier.fillMaxWidth().padding(bottom = 24.dp)) {
            Text(
                text = stringResource(R.string.reader_highlight_title),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp)
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                ScripturePalette.HIGHLIGHT_INDEXES.forEach { index ->
                    val color = palette.highlight(index) ?: return@forEach
                    val label = highlightLabel(index)
                    val selected = selectedIndex == index
                    Box(
                        modifier = Modifier
                            .size(48.dp)
                            .background(color, CircleShape)
                            .then(
                                if (selected) {
                                    Modifier.border(
                                        width = 3.dp,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        shape = CircleShape
                                    )
                                } else {
                                    Modifier
                                }
                            )
                            // No clearAndSetSemantics here: it wipes the
                            // whole node's config (tags included, in either
                            // modifier order); the Box has nothing to clear.
                            .semantics {
                                contentDescription = label
                                role = Role.Button
                            }
                            .testTag("reader.highlight.$index")
                            .clickable(onClick = { onSelect(index) })
                    )
                }
            }
            if (selectedIndex != null) {
                TextButton(
                    onClick = onRemove,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .padding(horizontal = 24.dp, vertical = 4.dp)
                        .testTag("reader.highlight_remove"),
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp)
                ) {
                    Text(
                        text = stringResource(R.string.reader_remove_highlight),
                        style = MaterialTheme.typography.bodyLarge,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        }
    }
}

/** Localized name for a persisted highlight index (TalkBack + a11y). */
@Composable
internal fun highlightLabel(index: Int): String = stringResource(
    when (index) {
        1 -> R.string.reader_highlight_purple
        2 -> R.string.reader_highlight_pink
        3 -> R.string.reader_highlight_green
        else -> R.string.reader_highlight_orange
    }
)

/**
 * The note editor sheet (S1-12): a multi-line body editor for the draft's
 * verse, save/delete, and the tag row. Tags join the persisted note row, so
 * they are disabled until the note is saved once. [draft] comes from
 * [ReaderUiState.noteDraft]; the text field state is keyed by the verse so
 * reopening for another verse starts from that verse's body.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun NoteEditorSheet(
    draft: NoteDraftUi,
    onDismiss: () -> Unit,
    onSave: (String) -> Unit,
    onDelete: () -> Unit,
    onToggleTag: (String) -> Unit,
    onCreateTag: (String) -> Unit
) {
    var body by rememberSaveable(draft.verseId) { mutableStateOf(draft.body) }
    var newTag by rememberSaveable(draft.verseId) { mutableStateOf("") }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("reader.note_sheet")
    ) {
        Column(modifier = Modifier.fillMaxWidth().padding(bottom = 24.dp)) {
            Text(
                text = stringResource(
                    if (draft.hasNote) R.string.reader_edit_note else R.string.reader_add_note
                ),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp)
            )
            OutlinedTextField(
                value = body,
                onValueChange = { body = it },
                placeholder = { Text(stringResource(R.string.reader_note_hint)) },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp)
                    .heightIn(min = 120.dp)
                    .testTag("reader.note_field"),
                textStyle = MaterialTheme.typography.bodyLarge
            )
            TextButton(
                onClick = { onSave(body.trim()) },
                enabled = body.isNotBlank(),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .padding(horizontal = 24.dp, vertical = 4.dp)
                    .testTag("reader.note_save"),
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp)
            ) {
                Text(
                    text = stringResource(R.string.reader_note_save),
                    style = MaterialTheme.typography.bodyLarge,
                    modifier = Modifier.fillMaxWidth()
                )
            }
            if (draft.hasNote) {
                TextButton(
                    onClick = onDelete,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .padding(horizontal = 24.dp, vertical = 4.dp)
                        .testTag("reader.note_delete"),
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp)
                ) {
                    Text(
                        text = stringResource(R.string.reader_note_delete),
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                Text(
                    text = stringResource(R.string.reader_note_tags),
                    style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp)
                )
                // User-created tags are unbounded: wrap instead of clip.
                FlowRow(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 24.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    draft.tags.forEach { tag ->
                        FilterChip(
                            selected = tag.attached,
                            onClick = { onToggleTag(tag.id) },
                            label = { Text(tag.name) },
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("reader.note_tag.${tag.name}")
                        )
                    }
                }
                if (draft.tags.isEmpty()) {
                    Text(
                        text = stringResource(R.string.reader_note_tags_empty),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 24.dp)
                    )
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 24.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedTextField(
                        value = newTag,
                        onValueChange = { newTag = it },
                        placeholder = { Text(stringResource(R.string.reader_note_new_tag_hint)) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(
                            onDone = {
                                if (newTag.isNotBlank()) {
                                    onCreateTag(newTag)
                                    newTag = ""
                                }
                            }
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("reader.note_new_tag_field")
                    )
                    TextButton(
                        onClick = {
                            if (newTag.isNotBlank()) {
                                onCreateTag(newTag)
                                newTag = ""
                            }
                        },
                        enabled = newTag.isNotBlank(),
                        modifier = Modifier
                            .padding(start = 8.dp)
                            .heightIn(min = 48.dp)
                            .testTag("reader.note_add_tag")
                    ) {
                        Text(stringResource(R.string.reader_note_add_tag))
                    }
                }
            }
        }
    }
}
