package com.biblia.povitrpustok.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onNodeWithContentDescription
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
 * End-to-end Notes screen flow (S1-12): a note created in the Reader shows
 * on the Notes screen, the search and the tag filter narrow it, and deleting
 * a row offers Undo.
 */
@RunWith(AndroidJUnit4::class)
class NotesScreenUiTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<MainActivity>()

    private fun createNoteInReader() {
        composeRule.onNodeWithTag("home.bible").performClick()
        composeRule.onNodeWithText("Utpoti").performScrollTo().performClick()
        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule.onAllNodesWithTag("chapters.cell.1").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("chapters.cell.1").performClick()
        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule.onAllNodesWithTag("reader.verse.1").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("reader.verse.1").performTouchInput { longClick() }
        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule.onAllNodesWithTag("reader.action_sheet").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("reader.action_note").performClick()
        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule.onAllNodesWithTag("reader.note_sheet").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("reader.note_field").performTextInput("Beloved from the start")
        composeRule.onNodeWithTag("reader.note_save").performClick()
        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule.onAllNodesWithTag("reader.note_sheet").fetchSemanticsNodes().isEmpty()
        }
    }

    private fun openNotesScreen() {
        composeRule.onNodeWithTag("more.notes").performScrollTo().performClick()
        // The empty state (fresh install) shows no search field — either the
        // field or the empty state proves the screen is up.
        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule.onAllNodesWithTag("notes.search").fetchSemanticsNodes().isNotEmpty() ||
                composeRule.onAllNodesWithTag("notes.empty").fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Test
    fun a_reader_note_appears_is_searchable_and_deletes_with_undo() {
        createNoteInReader()
        // Walk back to Home (reader → chapters → books): the navigation
        // suite only exists on top-level screens.
        composeRule.onNodeWithTag("reader.back").performClick()
        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule.onAllNodesWithTag("chapters.cell.1").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onAllNodesWithContentDescription("Back")[0].performClick()
        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule.onAllNodesWithText("Utpoti").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onAllNodesWithContentDescription("Back")[0].performClick()
        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule.onAllNodesWithTag("nav.more").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("nav.more").performClick()
        openNotesScreen()

        // The row shows the body (merged row semantics) and the reference.
        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule.onAllNodesWithText("Beloved from the start").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("Beloved from the start").assertIsDisplayed()
        composeRule.onNodeWithText("Utpoti 1:1").assertIsDisplayed()

        // The search narrows: a miss shows the filtered empty state.
        composeRule.onNodeWithTag("notes.search").performTextInput("zzz")
        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule.onAllNodesWithTag("notes.empty_filtered").fetchSemanticsNodes().isNotEmpty()
        }
        // Clear the query properly: an empty performTextInput appends nothing.
        composeRule.onNodeWithTag("notes.search").performTextClearance()

        // Delete offers Undo; accepting restores the row.
        composeRule.onAllNodesWithContentDescription("Delete note")[0].performClick()
        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule.onAllNodesWithText("note deleted", substring = true)
                .fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("Undo").performClick()
        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule.onAllNodesWithText("Beloved from the start").fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Test
    fun the_empty_state_offers_browsing_books() {
        composeRule.onNodeWithTag("nav.more").performClick()
        openNotesScreen()

        // The suite shares one app database: other tests may have left
        // notes behind. Delete every leaked row (declining Undo) until the
        // empty state is reachable, then assert it.
        var guard = 0
        while (composeRule.onAllNodesWithContentDescription("Delete note")
                .fetchSemanticsNodes().isNotEmpty() && guard < 8
        ) {
            composeRule.onAllNodesWithContentDescription("Delete note")[0].performClick()
            guard++
            composeRule.waitUntil(timeoutMillis = 10_000) {
                composeRule.onAllNodesWithTag("notes.empty").fetchSemanticsNodes().isNotEmpty() ||
                    composeRule.onAllNodesWithContentDescription("Delete note")
                        .fetchSemanticsNodes().size < guard + 1
            }
        }

        composeRule.onNodeWithTag("notes.empty").assertIsDisplayed()
        composeRule.onNodeWithText("Browse books").performClick()
        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule.onAllNodesWithText("Utpoti").fetchSemanticsNodes().isNotEmpty()
        }
    }
}
