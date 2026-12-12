package com.biblia.povitrpustok.feature.search

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.biblia.povitrpustok.R
import com.biblia.povitrpustok.domain.model.BibleCatalog
import com.biblia.povitrpustok.domain.model.SearchResult
import com.biblia.povitrpustok.domain.model.Testament
import com.biblia.povitrpustok.ui.components.EmptyState
import com.biblia.povitrpustok.ui.components.ErrorState
import com.biblia.povitrpustok.ui.theme.OverlineTextStyle

/**
 * Minimal search screen (implementation plan §25–§26).
 *
 * The UI never executes SQL, never touches SQLite, and never parses HTML:
 * it drives [SearchViewModel] and renders plain-text snippets. Result taps
 * navigate to the reader with stable identifiers (bookId + chapterPosition)
 * and the search's raw edition argument, so the result opens in the edition
 * it came from.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SearchScreen(
    onOpenResult: (SearchResult, String) -> Unit,
    onBack: () -> Unit,
    viewModel: SearchViewModel = hiltViewModel()
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val recentQueries by viewModel.recentQueries.collectAsStateWithLifecycle()
    val focusManager = LocalFocusManager.current

    Scaffold(
        topBar = {
            Column {
                TopAppBar(
                    title = { Text(stringResource(R.string.search_title)) },
                    navigationIcon = {
                        IconButton(onClick = onBack) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = stringResource(R.string.back)
                            )
                        }
                    }
                )
                // F-17: hairline separation between the bar and the search field.
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            }
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                // F2-07: the scaffold's bottom padding already contains the
                // navigation-bar inset, and the IME inset is measured from the
                // bottom of the screen (so it contains that same inset). Consume
                // what was just padded, otherwise the keyboard leaves an extra
                // nav-bar-high strip of dead space above it.
                .consumeWindowInsets(innerPadding)
                .imePadding()
        ) {
            OutlinedTextField(
                value = state.query,
                onValueChange = viewModel::onQueryChange,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp)
                    .testTag("search.field"),
                label = { Text(stringResource(R.string.search_field_label)) },
                placeholder = { Text(stringResource(R.string.search_hint)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(
                    imeAction = ImeAction.Search,
                    capitalization = KeyboardCapitalization.None,
                    autoCorrectEnabled = false
                ),
                keyboardActions = KeyboardActions(
                    onSearch = {
                        viewModel.onSearchSubmitted()
                        focusManager.clearFocus()
                    }
                ),
                trailingIcon = {
                    if (state.query.isNotEmpty()) {
                        IconButton(onClick = { viewModel.onQueryChange("") }) {
                            Icon(
                                imageVector = Icons.Filled.Close,
                                contentDescription = stringResource(R.string.search_clear)
                            )
                        }
                    } else {
                        Icon(imageVector = Icons.Filled.Search, contentDescription = null)
                    }
                }
            )

            SearchFilterRow(
                selectedTestament = state.selectedTestament,
                selectedBookId = state.selectedBookId,
                editionId = state.editionId,
                bookNames = state.bookNames,
                onTestamentSelect = viewModel::onTestamentFilterChange,
                onBookSelect = viewModel::onBookFilterChange,
                modifier = Modifier.padding(horizontal = 16.dp)
            )

            if (state.isSearching) {
                LinearProgressIndicator(
                    modifier = Modifier.fillMaxWidth().testTag("search.progress")
                )
            }
            (state.issue as? SearchIssue.Partial)?.let { partial ->
                Text(
                    text = pluralStringResource(
                        R.plurals.search_partial_results,
                        partial.failedBooks,
                        partial.failedBooks
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.tertiary,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
                )
            }
            if (!state.isSearching && state.issue !is SearchIssue.Failed &&
                state.query.isNotBlank() && state.results.isNotEmpty()
            ) {
                Text(
                    text = if (state.results.size >= SEARCH_RESULT_LIMIT) {
                        stringResource(R.string.search_result_count_capped, state.results.size)
                    } else {
                        pluralStringResource(
                            R.plurals.search_result_count,
                            state.results.size,
                            state.results.size
                        )
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .padding(horizontal = 16.dp, vertical = 4.dp)
                        .testTag("search.count")
                )
            }
            // P2-4: a failed run keeps the last good rows (SearchViewModel);
            // surface the failure inline instead of replacing them.
            if (state.issue is SearchIssue.Failed && state.results.isNotEmpty()) {
                SearchErrorBanner(onRetry = viewModel::retry)
            }

            when {
                state.issue is SearchIssue.Failed && state.results.isEmpty() -> ErrorState(
                    message = stringResource(R.string.search_error_failed),
                    onRetry = viewModel::retry,
                    testTag = "search.error"
                )

                state.query.isBlank() && recentQueries.isNotEmpty() -> SearchHistory(
                    queries = recentQueries,
                    onSelect = {
                        viewModel.onHistorySelected(it)
                        focusManager.clearFocus()
                    },
                    onClear = viewModel::clearHistory,
                    modifier = Modifier.weight(1f)
                )

                state.query.isBlank() -> EmptyState(
                    title = stringResource(R.string.search_empty),
                    modifier = Modifier.weight(1f),
                    testTag = "search.empty"
                )

                state.results.isEmpty() && !state.isSearching -> EmptyState(
                    title = stringResource(R.string.search_no_results),
                    modifier = Modifier.weight(1f),
                    testTag = "search.no_results"
                )

                else -> LazyColumn(
                    modifier = Modifier.weight(1f).fillMaxWidth().testTag("search.results"),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp)
                ) {
                    itemsIndexed(
                        items = state.results,
                        key = { _, result -> "${result.bookId}-${result.chapterId}-${result.verseId}" }
                    ) { index, result ->
                        // F-28: the hairline sits between rows only, outside the
                        // clickable row, so it is never part of the merged node.
                        Column {
                                SearchResultItem(
                                result = result,
                                query = state.query,
                                onClick = {
                                    viewModel.onResultOpened()
                                    onOpenResult(result, state.editionArg)
                                },
                                bookName = state.bookNames[result.bookId],
                                editionId = state.editionId
                            )
                            if (index < state.results.lastIndex) {
                                HorizontalDivider(
                                    color = MaterialTheme.colorScheme.outlineVariant
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * P2-4: inline failure banner shown above the retained results of the last
 * successful run, so a failed refresh never hides readable rows.
 */
@Composable
private fun SearchErrorBanner(
    onRetry: () -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp)
            .testTag("search.error"),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = stringResource(R.string.search_error_failed),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error,
            modifier = Modifier.weight(1f)
        )
        TextButton(
            onClick = onRetry,
            modifier = Modifier.testTag("search.error.retry")
        ) {
            Text(stringResource(R.string.reader_retry))
        }
    }
}

/**
 * S1-14: testament scope and the book filter, both restored from saved state.
 * The book menu lists only the selected testament's books, so the two
 * controls can never contradict each other on screen.
 */
@Composable
private fun SearchFilterRow(
    selectedTestament: Testament?,
    selectedBookId: String?,
    editionId: String,
    bookNames: Map<String, String>,
    onTestamentSelect: (Testament?) -> Unit,
    onBookSelect: (String?) -> Unit,
    modifier: Modifier = Modifier
) {
    Column(modifier = modifier.fillMaxWidth()) {
        FilterDropdown(
            label = stringResource(R.string.search_testament_label),
            value = when (selectedTestament) {
                Testament.OLD_TESTAMENT -> stringResource(R.string.search_testament_old)
                Testament.NEW_TESTAMENT -> stringResource(R.string.search_testament_new)
                null -> stringResource(R.string.search_testament_all)
            },
            tag = "search.testament",
            options = listOf(
                FilterOption(
                    label = stringResource(R.string.search_testament_all),
                    tag = "search.testament.all",
                    onClick = { onTestamentSelect(null) }
                ),
                FilterOption(
                    label = stringResource(R.string.search_testament_old),
                    tag = "search.testament.old",
                    onClick = { onTestamentSelect(Testament.OLD_TESTAMENT) }
                ),
                FilterOption(
                    label = stringResource(R.string.search_testament_new),
                    tag = "search.testament.new",
                    onClick = { onTestamentSelect(Testament.NEW_TESTAMENT) }
                )
            )
        )
        FilterDropdown(
            label = stringResource(R.string.search_in_label),
            value = selectedBookId?.let { id ->
                bookNames[id] ?: BibleCatalog.displayNameFor(id, editionId)
            } ?: stringResource(R.string.search_all_bible),
            tag = "search.book",
            options = buildList {
                add(
                    FilterOption(
                        label = stringResource(R.string.search_all_bible),
                        tag = "search.book.all",
                        onClick = { onBookSelect(null) }
                    )
                )
                BibleCatalog.forEdition(editionId)
                    .filter { selectedTestament == null || it.testament == selectedTestament }
                    .forEach { book ->
                        add(
                            FilterOption(
                                label = bookNames[book.id]
                                    ?: BibleCatalog.displayNameFor(book.id, editionId),
                                tag = "search.book.${book.id}",
                                onClick = { onBookSelect(book.id) }
                            )
                        )
                    }
            }
        )
    }
}

/** One dropdown: a short label, the current value, and the menu. */
@Composable
private fun FilterDropdown(
    label: String,
    value: String,
    tag: String,
    options: List<FilterOption>
) {
    var expanded by remember { mutableStateOf(false) }
    Row(
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            // The button's spoken label carries the field name; the visible
            // label is for sighted users only, so it is not read twice.
            modifier = Modifier.clearAndSetSemantics {}
        )
        Spacer(modifier = Modifier.width(8.dp))
        Box {
            TextButton(
                onClick = { expanded = true },
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .semantics { contentDescription = "$label: $value" }
                    .testTag(tag)
            ) {
                Text(
                    text = value,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Start
                )
            }
            DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                options.forEach { option ->
                    DropdownMenuItem(
                        text = { Text(option.label) },
                        onClick = {
                            expanded = false
                            option.onClick()
                        },
                        modifier = Modifier.testTag(option.tag)
                    )
                }
            }
        }
    }
}

private class FilterOption(
    val label: String,
    val tag: String,
    val onClick: () -> Unit
)

/**
 * Recent searches shown on a blank query (S1-14). Rows are 48 dp merged
 * targets with `Role.Button`; clearing all is one action, because the list is
 * a convenience and does not need a confirmation.
 */
@Composable
private fun SearchHistory(
    queries: List<String>,
    onSelect: (String) -> Unit,
    onClear: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(modifier = modifier.fillMaxSize().testTag("search.history")) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = stringResource(R.string.search_history_title),
                style = OverlineTextStyle,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f).semantics { heading() }
            )
            TextButton(
                onClick = onClear,
                modifier = Modifier.heightIn(min = 48.dp).testTag("search.history.clear")
            ) {
                Text(stringResource(R.string.search_history_clear))
            }
        }
        LazyColumn(modifier = Modifier.fillMaxWidth().weight(1f)) {
            items(queries, key = { it }) { query ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .clickable(role = Role.Button) { onSelect(query) }
                        .testTag("search.history.item")
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Filled.Search,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(12.dp))
                    Text(
                        text = query,
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}
