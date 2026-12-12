package com.biblia.povitrpustok.feature.settings

import com.biblia.povitrpustok.domain.model.UserDataImportResult

/**
 * The Settings DATA section as one state machine (S1-13).
 *
 * Pickers are owned by the screen (they are system UI), but every state that
 * must survive a configuration change — work in flight, the pending import
 * confirmation, the merge summary — lives here. Only one transfer can run at
 * a time: the section's rows are disabled unless the state is [Idle].
 */
sealed interface DataTransferUiState {

    /** Nothing in flight; both rows are enabled. */
    data object Idle : DataTransferUiState

    /** The export file was chosen and is being written. */
    data object Exporting : DataTransferUiState

    /** A backup file was chosen; the merge confirmation is showing. */
    data object AwaitingImportConfirmation : DataTransferUiState

    /** The confirmed backup is being merged. */
    data object Importing : DataTransferUiState

    /** The merge finished; the summary dialog is showing. */
    data class Imported(val result: UserDataImportResult) : DataTransferUiState

    /**
     * The backup could not be read and the database is untouched. [detail]
     * carries the parser's human-readable reason when there is one; storage
     * errors have none and use the generic copy.
     */
    data class ImportFailed(val detail: String?) : DataTransferUiState
}

/** One-shot results the screen announces in a snackbar. */
enum class DataTransferEvent {
    EXPORT_SAVED,
    EXPORT_FAILED
}
