package com.biblia.povitrpustok.feature.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.biblia.povitrpustok.R
import com.biblia.povitrpustok.domain.model.UserDataImportResult
import com.biblia.povitrpustok.feature.about.AboutEntryRow
import com.biblia.povitrpustok.feature.about.AboutRowDivider
import com.biblia.povitrpustok.feature.about.AboutRowGroup

/**
 * Settings → DATA (S1-13): export the user's own data to a file, or merge a
 * backup back in.
 *
 * The section is deliberately two rows and a caption, in the same editorial
 * furniture as the About rows: this is a quiet maintenance action, not a
 * headline feature. While a transfer runs, both rows are disabled and a polite
 * live region says what is happening — a second tap can never start a second
 * write.
 *
 * The confirmation is part of the import contract, not decoration: import is a
 * newer-wins merge that can replace local entries, so the user sees what it
 * does before the file is read. The result dialog reports what changed; the
 * collision line appears only when the file and this device had independently
 * created something on the same anchor.
 *
 * The file pickers live in [SettingsScreen]; this component is stateless so it
 * can be laid out and driven directly in tests.
 */
@Composable
fun DataSection(
    state: DataTransferUiState,
    onExportClick: () -> Unit,
    onImportClick: () -> Unit,
    onConfirmImport: () -> Unit,
    onCancelImport: () -> Unit,
    onDismissResult: () -> Unit,
    onDismissFailure: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colorScheme = MaterialTheme.colorScheme
    val enabled = state == DataTransferUiState.Idle
    val busy = state == DataTransferUiState.Exporting || state == DataTransferUiState.Importing

    Column(modifier = modifier.fillMaxWidth()) {
        SectionLabel(text = stringResource(R.string.settings_section_data))
        Spacer(modifier = Modifier.height(20.dp))

        AboutRowGroup {
            AboutEntryRow(
                title = stringResource(R.string.settings_data_export_title),
                subtitle = stringResource(R.string.settings_data_export_subtitle),
                onClick = onExportClick,
                tag = "settings.data.export",
                enabled = enabled
            )
            AboutRowDivider()
            AboutEntryRow(
                title = stringResource(R.string.settings_data_import_title),
                subtitle = stringResource(R.string.settings_data_import_subtitle),
                onClick = onImportClick,
                tag = "settings.data.import",
                enabled = enabled
            )
        }

        Spacer(modifier = Modifier.height(10.dp))
        Text(
            text = stringResource(R.string.settings_data_caption),
            style = MaterialTheme.typography.bodySmall,
            color = colorScheme.onSurfaceVariant
        )

        if (busy) {
            Spacer(modifier = Modifier.height(12.dp))
            Row(
                modifier = Modifier
                    .testTag("settings.data.progress")
                    .semantics { liveRegion = LiveRegionMode.Polite },
                verticalAlignment = Alignment.CenterVertically
            ) {
                // The caption carries the meaning; the spinner is decoration.
                CircularProgressIndicator(
                    modifier = Modifier
                        .size(16.dp)
                        .clearAndSetSemantics {},
                    strokeWidth = 2.dp
                )
                Spacer(modifier = Modifier.width(10.dp))
                Text(
                    text = stringResource(
                        if (state == DataTransferUiState.Exporting) {
                            R.string.settings_data_exporting
                        } else {
                            R.string.settings_data_importing
                        }
                    ),
                    style = MaterialTheme.typography.labelMedium,
                    color = colorScheme.onSurfaceVariant
                )
            }
        }
    }

    when (state) {
        DataTransferUiState.AwaitingImportConfirmation -> ImportConfirmationDialog(
            onConfirm = onConfirmImport,
            onCancel = onCancelImport
        )

        is DataTransferUiState.Imported -> ImportResultDialog(
            result = state.result,
            onDismiss = onDismissResult
        )

        is DataTransferUiState.ImportFailed -> ImportFailureDialog(
            detail = state.detail,
            onDismiss = onDismissFailure
        )

        DataTransferUiState.Idle,
        DataTransferUiState.Exporting,
        DataTransferUiState.Importing -> Unit
    }
}

@Composable
private fun ImportConfirmationDialog(
    onConfirm: () -> Unit,
    onCancel: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onCancel,
        modifier = Modifier.testTag("settings.data.import_dialog"),
        title = { Text(stringResource(R.string.settings_data_import_confirm_title)) },
        text = { Text(stringResource(R.string.settings_data_import_confirm_body)) },
        confirmButton = {
            TextButton(
                onClick = onConfirm,
                modifier = Modifier.testTag("settings.data.import_confirm")
            ) {
                Text(stringResource(R.string.settings_data_import_confirm_action))
            }
        },
        dismissButton = {
            TextButton(
                onClick = onCancel,
                modifier = Modifier.testTag("settings.data.import_cancel")
            ) {
                Text(stringResource(R.string.settings_data_cancel))
            }
        }
    )
}

@Composable
private fun ImportResultDialog(
    result: UserDataImportResult,
    onDismiss: () -> Unit
) {
    val colorScheme = MaterialTheme.colorScheme

    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("settings.data.import_done"),
        title = { Text(stringResource(R.string.settings_data_import_done_title)) },
        text = {
            Column {
                Text(stringResource(R.string.settings_data_import_done_added, result.rowsInserted))
                Spacer(modifier = Modifier.height(4.dp))
                Text(stringResource(R.string.settings_data_import_done_updated, result.rowsUpdated))
                Spacer(modifier = Modifier.height(4.dp))
                Text(stringResource(R.string.settings_data_import_done_unchanged, result.skippedDuplicates))
                Spacer(modifier = Modifier.height(12.dp))
                // The counters count rows, and the reading position is one of
                // them; say so rather than silently inflating "Added".
                Text(
                    text = stringResource(R.string.settings_data_import_done_position_note),
                    style = MaterialTheme.typography.bodySmall,
                    color = colorScheme.onSurfaceVariant
                )
                if (result.anchorCollisions > 0) {
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = stringResource(
                            R.string.settings_data_import_done_collisions,
                            result.anchorCollisions
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = colorScheme.onSurfaceVariant
                    )
                }
                if (result.joinsOffered > result.joinsApplied) {
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = stringResource(
                            R.string.settings_data_import_done_joins_skipped,
                            result.joinsOffered - result.joinsApplied
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = colorScheme.onSurfaceVariant
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.testTag("settings.data.import_done_close")
            ) {
                Text(stringResource(R.string.settings_data_import_done_close))
            }
        }
    )
}

@Composable
private fun ImportFailureDialog(
    detail: String?,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("settings.data.import_failed"),
        title = { Text(stringResource(R.string.settings_data_import_failed_title)) },
        text = {
            Column {
                Text(stringResource(R.string.settings_data_import_failed_body))
                if (detail != null) {
                    Spacer(modifier = Modifier.height(12.dp))
                    Text(
                        // The exporter's messages are written for people; the
                        // reason is what makes "not a backup" actionable.
                        text = detail,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.testTag("settings.data.import_failed_close")
            ) {
                Text(stringResource(R.string.settings_data_import_failed_close))
            }
        }
    )
}
