package com.biblia.povitrpustok.ui

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.longClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.biblia.povitrpustok.MainActivity
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * End-to-end verse notes and highlights (S1-12 acceptance): create/edit/
 * delete a note through the action sheet and editor, undo the destructive
 * delete, and set/remove a highlight through the palette sheet. Genesis 1:1
 * (row 1) is the stable hub every reader UI test uses.
 */
@RunWith(AndroidJUnit4::class)
class ReaderNotesHighlightsUiTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<MainActivity>()

    private fun openGenesis1() {
        composeRule.onNodeWithTag("home.bible").performClick()
        composeRule.onNodeWithText("Utpoti").performScrollTo().performClick()
        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule.onAllNodesWithTag("chapters.cell.1").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("chapters.cell.1").performClick()
        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule.onAllNodesWithTag("reader.verse.1").fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun openActionSheet() {
        composeRule.onNodeWithTag("reader.verse.1").performTouchInput { longClick() }
        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule.onAllNodesWithTag("reader.action_sheet").fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun openNoteEditor() {
        openActionSheet()
        composeRule.onNodeWithTag("reader.action_note").performClick()
        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule.onAllNodesWithTag("reader.note_sheet").fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun verseStateDescription(): String? {
        val node = composeRule.onNodeWithTag("reader.verse.1").fetchSemanticsNode()
        // StateDescription values are AnnotatedString lists; toString keeps
        // the text, which is all the assertions need.
        return node.config[SemanticsProperties.StateDescription]?.toString()
    }

    /**
     * Waits until the snackbar is actually on screen: the closing bottom
     * sheet's dialog window can outlive its semantics for a moment, which
     * makes a snackbar behind it exist-but-not-displayed.
     */
    private fun awaitSnackbar(text: String) {
        composeRule.waitUntil(timeoutMillis = 10_000) {
            try {
                composeRule.onNodeWithText(text, substring = true).assertIsDisplayed()
                true
            } catch (error: AssertionError) {
                false
            }
        }
    }

    @Test
    fun note_create_edit_and_delete_with_undo_round_trip() {
        openGenesis1()
        openNoteEditor()

        // Create: type, save; the editor closes and the verse speaks its note.
        composeRule.onNodeWithTag("reader.note_field")
            .performTextInput("Beloved from the start")
        composeRule.onNodeWithTag("reader.note_save").performClick()
        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule.onAllNodesWithTag("reader.note_sheet").fetchSemanticsNodes().isEmpty()
        }
        awaitSnackbar("note saved")
        composeRule.waitUntil(timeoutMillis = 10_000) {
            verseStateDescription()?.contains("note") == true
        }

        // Reopen: the action sheet now offers Edit note, the field carries
        // the persisted body.
        openNoteEditor()
        composeRule.onNodeWithTag("reader.note_field")
            .performTextClearance()
        composeRule.onNodeWithTag("reader.note_field")
            .performTextInput("Edited body")
        composeRule.onNodeWithTag("reader.note_save").performClick()
        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule.onAllNodesWithTag("reader.note_sheet").fetchSemanticsNodes().isEmpty()
        }

        // Delete is destructive: the snackbar's Undo restores the body.
        openNoteEditor()
        composeRule.onNodeWithTag("reader.note_delete").performClick()
        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule.onAllNodesWithTag("reader.note_sheet").fetchSemanticsNodes().isEmpty()
        }
        awaitSnackbar("note deleted")
        composeRule.onNodeWithText("Undo").performClick()
        composeRule.waitUntil(timeoutMillis = 10_000) {
            verseStateDescription()?.contains("note") == true
        }
        openNoteEditor()
        composeRule.onNodeWithText("Edited body").assertIsDisplayed()
    }

    @Test
    fun highlight_set_recolour_remove_and_undo() {
        openGenesis1()
        openActionSheet()
        composeRule.onNodeWithTag("reader.action_highlight").performClick()
        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule.onAllNodesWithTag("reader.highlight_sheet").fetchSemanticsNodes().isNotEmpty()
        }

        // Create with the first palette colour; the verse speaks Highlighted.
        composeRule.onNodeWithTag("reader.highlight.1").performClick()
        composeRule.waitUntil(timeoutMillis = 10_000) {
            verseStateDescription()?.contains("Highlighted") == true
        }

        // Recolour through the same sheet (the action label flips).
        openActionSheet()
        composeRule.onNodeWithText("Change highlight").assertIsDisplayed()
        composeRule.onNodeWithTag("reader.action_highlight").performClick()
        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule.onAllNodesWithTag("reader.highlight.3").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("reader.highlight.3").performClick()
        composeRule.waitUntil(timeoutMillis = 10_000) {
            verseStateDescription()?.contains("Highlighted") == true
        }

        // Remove is destructive; the snackbar's Undo restores the colour.
        openActionSheet()
        composeRule.onNodeWithTag("reader.action_highlight").performClick()
        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule.onAllNodesWithTag("reader.highlight_remove").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("reader.highlight_remove").performClick()
        composeRule.waitUntil(timeoutMillis = 10_000) {
            verseStateDescription()?.contains("Highlighted") != true
        }
        awaitSnackbar("highlight removed")
        composeRule.onNodeWithText("Undo").performClick()
        composeRule.waitUntil(timeoutMillis = 10_000) {
            verseStateDescription()?.contains("Highlighted") == true
        }
    }

    @Test
    fun a_tag_created_in_the_editor_attaches_to_the_note() {
        openGenesis1()
        openNoteEditor()
        composeRule.onNodeWithTag("reader.note_field").performTextInput("Beloved")
        composeRule.onNodeWithTag("reader.note_save").performClick()
        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule.onAllNodesWithTag("reader.note_sheet").fetchSemanticsNodes().isEmpty()
        }

        // Reopen: tags are attachable on the persisted row.
        openNoteEditor()
        composeRule.onNodeWithTag("reader.note_new_tag_field").performTextInput("Saints")
        composeRule.onNodeWithTag("reader.note_add_tag").performClick()
        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule.onAllNodesWithText("Saints").fetchSemanticsNodes().isNotEmpty()
        }
        // The created tag is attached immediately (selected chip).
        composeRule.onNodeWithText("Saints").assertIsDisplayed()
    }
}
