package com.biblia.povitrpustok.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.biblia.povitrpustok.domain.model.UserDataImportResult
import com.biblia.povitrpustok.feature.settings.DataSection
import com.biblia.povitrpustok.feature.settings.DataTransferUiState
import com.biblia.povitrpustok.ui.theme.BibleTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * S1-13: the Settings DATA section as a standalone composable — rows, busy
 * state, the merge confirmation, the summary and the failure copy.
 *
 * The section is stateless by design (the [SettingsViewModel] owns the state
 * machine), so these tests drive every state directly instead of trying to
 * automate the system file picker. The ViewModel's stream-level behaviour is
 * covered by `SettingsDataTransferTest`.
 */
@RunWith(AndroidJUnit4::class)
class DataTransferSectionUiTest {

    @get:Rule
    val composeRule = createComposeRule()

    private var exportClicks = 0
    private var importClicks = 0
    private var confirmClicks = 0
    private var cancelClicks = 0
    private var resultDismissals = 0
    private var failureDismissals = 0

    private fun setSection(state: DataTransferUiState) {
        composeRule.setContent {
            BibleTheme {
                DataSection(
                    state = state,
                    onExportClick = { exportClicks++ },
                    onImportClick = { importClicks++ },
                    onConfirmImport = { confirmClicks++ },
                    onCancelImport = { cancelClicks++ },
                    onDismissResult = { resultDismissals++ },
                    onDismissFailure = { failureDismissals++ }
                )
            }
        }
    }

    private fun result(
        inserted: Int = 4,
        updated: Int = 2,
        skipped: Int = 7,
        collisions: Int = 0,
        joinsOffered: Int = 0,
        joinsApplied: Int = 0
    ) = UserDataImportResult(
        rowsInserted = inserted,
        rowsUpdated = updated,
        skippedDuplicates = skipped,
        anchorCollisions = collisions,
        joinsOffered = joinsOffered,
        joinsApplied = joinsApplied,
        joinsUpdated = 0
    )

    @Test
    fun idle_rows_are_enabled_and_open_the_pickers() {
        setSection(DataTransferUiState.Idle)

        composeRule.onNodeWithTag("settings.data.export").assertIsEnabled().performClick()
        composeRule.onNodeWithTag("settings.data.import").assertIsEnabled().performClick()

        assertEquals(1, exportClicks)
        assertEquals(1, importClicks)
    }

    @Test
    fun exporting_disables_both_rows_and_says_what_is_happening() {
        setSection(DataTransferUiState.Exporting)

        composeRule.onNodeWithTag("settings.data.export").assertIsNotEnabled()
        composeRule.onNodeWithTag("settings.data.import").assertIsNotEnabled()
        composeRule.onNodeWithTag("settings.data.progress").assertIsDisplayed()
        composeRule.onNodeWithText("Saving backup…", substring = true).assertIsDisplayed()
    }

    @Test
    fun merging_says_merging() {
        setSection(DataTransferUiState.Importing)

        composeRule.onNodeWithTag("settings.data.export").assertIsNotEnabled()
        composeRule.onNodeWithText("Merging backup…", substring = true).assertIsDisplayed()
    }

    @Test
    fun confirmation_explains_the_merge_and_calls_back() {
        setSection(DataTransferUiState.AwaitingImportConfirmation)

        composeRule.onNodeWithText("Merge this backup?").assertIsDisplayed()
        composeRule.onNodeWithText("items not in the backup are left alone", substring = true)
            .assertIsDisplayed()

        composeRule.onNodeWithTag("settings.data.import_cancel").performClick()
        assertEquals(1, cancelClicks)

        composeRule.onNodeWithTag("settings.data.import_confirm").performClick()
        assertEquals(1, confirmClicks)
    }

    @Test
    fun result_reports_counts_and_surfaces_data_integrity_lines() {
        setSection(
            DataTransferUiState.Imported(
                result(collisions = 2, joinsOffered = 3, joinsApplied = 1)
            )
        )

        composeRule.onNodeWithText("Added: 4").assertIsDisplayed()
        composeRule.onNodeWithText("Updated: 2").assertIsDisplayed()
        composeRule.onNodeWithText("Already up to date: 7").assertIsDisplayed()
        composeRule.onNodeWithText("The reading position counts as one entry.").assertIsDisplayed()
        composeRule.onNodeWithText("Conflicting entries skipped: 2").assertIsDisplayed()
        composeRule.onNodeWithText("Tag links skipped: 2").assertIsDisplayed()

        composeRule.onNodeWithTag("settings.data.import_done_close").performClick()
        assertEquals(1, resultDismissals)
    }

    @Test
    fun a_clean_result_hides_the_conflict_and_join_lines() {
        setSection(DataTransferUiState.Imported(result()))

        composeRule.onNodeWithText("Conflicting", substring = true).assertDoesNotExist()
        composeRule.onNodeWithText("Tag links", substring = true).assertDoesNotExist()
    }

    @Test
    fun failure_shows_the_parser_reason_verbatim() {
        setSection(
            DataTransferUiState.ImportFailed(
                detail = "formatVersion 2 is newer than this app understands (max 1)"
            )
        )

        composeRule.onNodeWithText("Import failed").assertIsDisplayed()
        composeRule.onNodeWithText("formatVersion 2 is newer", substring = true)
            .assertIsDisplayed()

        composeRule.onNodeWithTag("settings.data.import_failed_close").performClick()
        assertEquals(1, failureDismissals)
    }

    @Test
    fun a_generic_failure_has_no_detail_line() {
        setSection(DataTransferUiState.ImportFailed(detail = null))

        composeRule.onNodeWithText("The backup could not be read", substring = true)
            .assertIsDisplayed()
        composeRule.onNodeWithText("formatVersion", substring = true).assertDoesNotExist()
    }
}
