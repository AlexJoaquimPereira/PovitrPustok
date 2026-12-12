package com.biblia.povitrpustok.feature.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.biblia.povitrpustok.core.locale.AppLocale
import com.biblia.povitrpustok.data.app.UserDataImportException
import com.biblia.povitrpustok.domain.model.AppTheme
import com.biblia.povitrpustok.domain.model.LineSpacing
import com.biblia.povitrpustok.domain.model.ReadingPreferences
import com.biblia.povitrpustok.domain.model.ScriptureFont
import com.biblia.povitrpustok.domain.model.ScriptureSize
import com.biblia.povitrpustok.domain.repository.ReadingPreferencesRepository
import com.biblia.povitrpustok.domain.repository.UserDataTransfer
import dagger.hilt.android.lifecycle.HiltViewModel
import java.io.InputStream
import java.io.OutputStream
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch

/**
 * Settings state (F-15): the persisted preference set plus its writers, and
 * the DATA section's export/import flow (S1-13).
 *
 * Every setter writes through immediately, so a control change applies to
 * the next composition without a restart or a Save button.
 *
 * F2-14: [appLocale] is the app's own language choice. It is not part of the
 * reading preferences — it is owned by the AppCompat delegate and persisted by
 * the manifest's locale holder — so it is exposed here only so the control can
 * show the current selection and update it on tap.
 *
 * S1-13: the screen opens the file through the Storage Access Framework and
 * hands the stream over ([exportTo], [importFrom]); the streams are consumed
 * and closed here, so a configuration change cannot leave a half-read file
 * behind. Import is a merge, never a replace: the user confirms first, and a
 * failed parse leaves the database untouched. Results are exposed as
 * [DataTransferUiState]; the export outcome is a one-shot
 * [DataTransferEvent] snackbar.
 */
@HiltViewModel
class SettingsViewModel @Inject constructor(
    private val repository: ReadingPreferencesRepository,
    private val userDataTransfer: UserDataTransfer
) : ViewModel() {

    val preferences: StateFlow<ReadingPreferences> = repository.preferences

    private val _appLocale = MutableStateFlow(AppLocale.currentTag())

    /** `en` or `kok-Latn`; English when no app-specific locale is set. */
    val appLocale: StateFlow<String> = _appLocale.asStateFlow()

    private val _dataTransferState = MutableStateFlow<DataTransferUiState>(DataTransferUiState.Idle)

    /** The DATA section's current step; survives configuration changes. */
    val dataTransferState: StateFlow<DataTransferUiState> = _dataTransferState.asStateFlow()

    // A channel, not a StateFlow: an export that finishes while the screen is
    // briefly absent (rotation) must still be announced when the screen
    // returns. Buffered so the worker never waits on the UI.
    private val dataTransferEvents = Channel<DataTransferEvent>(Channel.BUFFERED)

    /** One-shot announcements for the DATA section's snackbar. */
    val events: Flow<DataTransferEvent> = dataTransferEvents.receiveAsFlow()

    fun setScriptureSize(size: ScriptureSize) = repository.setScriptureSize(size)

    fun setLineSpacing(spacing: LineSpacing) = repository.setLineSpacing(spacing)

    fun setRedLetter(enabled: Boolean) = repository.setRedLetter(enabled)

    fun setTheme(theme: AppTheme) = repository.setTheme(theme)

    fun setScriptureFont(font: ScriptureFont) = repository.setScriptureFont(font)

    /**
     * Selects the reading edition. The reader, Books, Home and Search resolve
     * it from the same flow, so no other screen needs to be told.
     */
    fun setReadingEdition(editionId: String) = repository.setReadingEdition(editionId)

    fun setAppLocale(tag: String) {
        AppLocale.setTag(tag)
        // Re-read rather than echo the request: the delegate normalises the tag
        // and is the single source of truth for what was actually applied.
        _appLocale.value = AppLocale.currentTag()
    }

    // -----------------------------------------------------------------------
    // DATA (S1-13)
    // -----------------------------------------------------------------------

    /**
     * Writes the backup into the user-chosen file; the stream is closed here.
     *
     * A call rejected by the one-transfer-at-a-time guard still owns the
     * stream the caller opened, so it closes it rather than leaking the
     * descriptor.
     */
    fun exportTo(output: OutputStream) {
        if (_dataTransferState.value != DataTransferUiState.Idle) {
            runCatching { output.close() }
            return
        }
        _dataTransferState.value = DataTransferUiState.Exporting
        viewModelScope.launch {
            val event = try {
                output.use { userDataTransfer.export(it) }
                DataTransferEvent.EXPORT_SAVED
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // The UI copy is generic; a storage failure must not crash the
                // settings screen or leave it stuck in Exporting.
                DataTransferEvent.EXPORT_FAILED
            }
            _dataTransferState.value = DataTransferUiState.Idle
            dataTransferEvents.trySend(event)
        }
    }

    /** The file picker returned null or the stream could not be opened. */
    fun onExportOpenFailed() {
        dataTransferEvents.trySend(DataTransferEvent.EXPORT_FAILED)
    }

    /** A backup file was chosen; show the merge confirmation. */
    fun requestImport() {
        if (_dataTransferState.value != DataTransferUiState.Idle) return
        _dataTransferState.value = DataTransferUiState.AwaitingImportConfirmation
    }

    /** The confirmation was dismissed without merging. */
    fun cancelImport() {
        if (_dataTransferState.value == DataTransferUiState.AwaitingImportConfirmation) {
            _dataTransferState.value = DataTransferUiState.Idle
        }
    }

    /**
     * Merges the confirmed file; the stream is closed here. A call without a
     * confirmation (or a second tap while merging) closes its stream too.
     */
    fun importFrom(input: InputStream) {
        if (_dataTransferState.value != DataTransferUiState.AwaitingImportConfirmation) {
            runCatching { input.close() }
            return
        }
        _dataTransferState.value = DataTransferUiState.Importing
        viewModelScope.launch {
            val next = try {
                DataTransferUiState.Imported(input.use { userDataTransfer.import(it) })
            } catch (e: CancellationException) {
                throw e
            } catch (e: UserDataImportException) {
                // The exporter's messages are written for people ("formatVersion
                // 2 is newer than this app understands"); show them verbatim.
                DataTransferUiState.ImportFailed(e.message)
            } catch (e: Exception) {
                DataTransferUiState.ImportFailed(detail = null)
            }
            _dataTransferState.value = next
        }
    }

    /** The confirmation's stream could not be opened. */
    fun onImportOpenFailed() {
        if (_dataTransferState.value == DataTransferUiState.AwaitingImportConfirmation) {
            _dataTransferState.value = DataTransferUiState.ImportFailed(detail = null)
        }
    }

    fun dismissImportResult() {
        if (_dataTransferState.value is DataTransferUiState.Imported) {
            _dataTransferState.value = DataTransferUiState.Idle
        }
    }

    fun dismissImportFailure() {
        if (_dataTransferState.value is DataTransferUiState.ImportFailed) {
            _dataTransferState.value = DataTransferUiState.Idle
        }
    }
}
