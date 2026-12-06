package com.biblia.povitrpustok.feature.notes

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.biblia.povitrpustok.R
import com.biblia.povitrpustok.domain.model.NoteWithTags
import com.biblia.povitrpustok.domain.model.ReaderDestination
import kotlinx.coroutines.launch

/**
 * The Notes screen (S1-12): every verse note with its tags, a tag filter and
 * a body/tag search, in the Bookmarks screen's shape. A note opens the
 * Reader at its verse; deleting offers Undo because it tombstones real user
 * writing.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NotesScreen(
    onOpenNote: (ReaderDestination) -> Unit,
    onBack: () -> Unit,
    onOpenBooks: () -> Unit,
    viewModel: NotesViewModel = hiltViewModel()
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            Column {
                TopAppBar(
                    title = {
                        Text(
                            text = stringResource(R.string.notes_title),
                            style = MaterialTheme.typography.titleLarge,
                            modifier = Modifier.semantics { heading() }
                        )
                    },
                    navigationIcon = {
                        IconButton(
                            onClick = onBack,
                            modifier = Modifier.testTag("notes.back")
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = stringResource(R.string.back)
                            )
                        }
                    }
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            }
        }
    ) { padding ->
        when {
            state.isLoading -> NotesLoadingState(
                modifier = Modifier.padding(padding)
            )

            state.notes.isEmpty() -> NotesEmptyState(
                modifier = Modifier.padding(padding),
                onOpenBooks = onOpenBooks
            )

            else -> NotesList(
                state = state,
                onOpenNote = onOpenNote,
                onDelete = { note ->
                    viewModel.deleteNote(note)
                    // Destructive: the tombstone is real user writing, so the
                    // snackbar carries Undo, restoring the exact body.
                    scope.launch {
                        val undone = snackbarHostState.showSnackbar(
                            message = context.getString(
                                R.string.notes_deleted,
                                state.bookNames[note.note.bookId] ?: note.note.bookId,
                                note.note.chapterNumber,
                                note.note.verseStart
                            ),
                            actionLabel = context.getString(R.string.notes_undo),
                            duration = androidx.compose.material3.SnackbarDuration.Long
                        )
                        if (undone == SnackbarResult.ActionPerformed) {
                            viewModel.restoreNote(note)
                        }
                    }
                },
                onSelectTag = viewModel::selectTag,
                onQuery = viewModel::setQuery,
                modifier = Modifier.padding(padding)
            )
        }
    }
}

@Composable
private fun NotesLoadingState(modifier: Modifier = Modifier) {
    Column(
        modifier = modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = stringResource(R.string.notes_title),
            style = MaterialTheme.typography.titleLarge,
            modifier = Modifier.testTag("notes.loading")
        )
    }
}

@Composable
private fun NotesEmptyState(
    onOpenBooks: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = stringResource(R.string.notes_empty),
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.testTag("notes.empty")
        )
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = stringResource(R.string.notes_empty_body),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(modifier = Modifier.height(16.dp))
        Button(onClick = onOpenBooks) {
            Text(stringResource(R.string.notes_browse_books))
        }
    }
}

@Composable
private fun NotesList(
    state: NotesUiState,
    onOpenNote: (ReaderDestination) -> Unit,
    onDelete: (NoteWithTags) -> Unit,
    onSelectTag: (String?) -> Unit,
    onQuery: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    Column(modifier = modifier.fillMaxSize()) {
        OutlinedTextField(
            value = state.query,
            onValueChange = onQuery,
            singleLine = true,
            placeholder = { Text(stringResource(R.string.notes_search_hint)) },
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp)
                .testTag("notes.search")
        )
        LazyRow(
            contentPadding = PaddingValues(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.testTag("notes.filter")
        ) {
            item {
                FilterChip(
                    selected = state.selectedTagId == null,
                    onClick = { onSelectTag(null) },
                    label = { Text(stringResource(R.string.notes_filter_all)) },
                    modifier = Modifier.heightIn(min = 48.dp).testTag("notes.filter.all")
                )
            }
            items(state.tags, key = { it.id }) { tag ->
                FilterChip(
                    selected = state.selectedTagId == tag.id,
                    onClick = { onSelectTag(tag.id) },
                    label = { Text(tag.name) },
                    modifier = Modifier.heightIn(min = 48.dp).testTag("notes.filter.${tag.name}")
                )
            }
        }
        val visible = state.visibleNotes
        if (visible.isEmpty()) {
            Column(
                modifier = Modifier.fillMaxSize().padding(24.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = stringResource(R.string.notes_empty_filtered),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.testTag("notes.empty_filtered")
                )
            }
            return@Column
        }
        LazyColumn(
            contentPadding = PaddingValues(vertical = 8.dp),
            modifier = Modifier.fillMaxSize()
        ) {
            items(visible, key = { it.id }) { note ->
                NoteRow(
                    note = note,
                    bookName = state.bookNames[note.note.bookId] ?: note.note.bookId,
                    onOpen = { onOpenNote(note.note.toReaderDestination()) },
                    onDelete = { onDelete(note) }
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            }
        }
    }
}

@Composable
private fun NoteRow(
    note: NoteWithTags,
    bookName: String,
    onOpen: () -> Unit,
    onDelete: () -> Unit
) {
    val reference = if (note.note.verseStart == note.note.verseEnd) {
        stringResource(R.string.bookmark_reference, note.note.chapterNumber, note.note.verseStart)
    } else {
        stringResource(
            R.string.bookmark_reference_range,
            note.note.chapterNumber,
            note.note.verseStart,
            note.note.verseEnd
        )
    }
    val deleteLabel = stringResource(R.string.notes_remove)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clickable(onClick = onOpen, role = Role.Button)
            .semantics(mergeDescendants = true) {}
            .testTag("notes.row.${note.id}")
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(horizontal = 16.dp, vertical = 12.dp)
        ) {
            Text(
                text = "$bookName $reference",
                style = MaterialTheme.typography.titleSmall
            )
            if (note.tags.isNotEmpty()) {
                Text(
                    text = note.tags.joinToString(" · ") { it.name },
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary
                )
            }
            Text(
                text = note.body,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
        IconButton(
            onClick = onDelete,
            modifier = Modifier.testTag("notes.remove.${note.id}")
        ) {
            Icon(
                imageVector = Icons.Filled.Delete,
                contentDescription = deleteLabel
            )
        }
    }
}
