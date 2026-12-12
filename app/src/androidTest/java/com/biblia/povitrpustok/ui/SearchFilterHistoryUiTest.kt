package com.biblia.povitrpustok.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.biblia.povitrpustok.MainActivity
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * S1-14 on-device search contract: the testament filter narrows the book menu,
 * and an explicitly submitted query becomes replayed history.
 *
 * The tests use ids/tags rather than localized name text, so the current
 * reading edition does not matter. History lives in app-private preferences,
 * so each test starts by clearing whatever a previous test (or run) left.
 */
@RunWith(AndroidJUnit4::class)
class SearchFilterHistoryUiTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<MainActivity>()

    private fun openSearch() {
        composeRule.onNodeWithTag("home.search").performScrollTo().performClick()
        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule.onAllNodesWithTag("search.field").fetchSemanticsNodes().isNotEmpty()
        }

        // The suite shares one preferences file: clear a leaked history so a
        // blank-query screen is deterministic.
        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule.onAllNodesWithTag("search.history.clear").fetchSemanticsNodes().isNotEmpty() ||
                composeRule.onAllNodesWithTag("search.empty").fetchSemanticsNodes().isNotEmpty()
        }
        val clear = composeRule.onAllNodesWithTag("search.history.clear")
        if (clear.fetchSemanticsNodes().isNotEmpty()) {
            clear[0].performClick()
            composeRule.waitUntil(timeoutMillis = 10_000) {
                composeRule.onAllNodesWithTag("search.empty").fetchSemanticsNodes().isNotEmpty()
            }
        }
    }

    private fun back() {
        composeRule.onNodeWithContentDescription("Back").performClick()
    }

    @Test
    fun the_testament_filter_narrows_the_book_menu() {
        openSearch()

        composeRule.onNodeWithTag("search.testament").performClick()
        composeRule.onNodeWithTag("search.testament.new").performClick()

        composeRule.onNodeWithTag("search.book").performClick()
        composeRule.onNodeWithTag("search.book.jakob").assertExists() // James, NT
        composeRule.onNodeWithTag("search.book.Utpoti").assertDoesNotExist() // Genesis, OT
        composeRule.onNodeWithTag("search.book.all").performClick() // dismiss

        composeRule.onNodeWithTag("search.testament").performClick()
        composeRule.onNodeWithTag("search.testament.old").performClick()

        composeRule.onNodeWithTag("search.book").performClick()
        composeRule.onNodeWithTag("search.book.Utpoti").assertExists()
        composeRule.onNodeWithTag("search.book.jakob").assertDoesNotExist()
        composeRule.onNodeWithTag("search.book.all").performClick()

        // Leave the suite with no filter selected.
        composeRule.onNodeWithTag("search.testament").performClick()
        composeRule.onNodeWithTag("search.testament.all").performClick()
        back()
    }

    @Test
    fun a_submitted_query_is_replayed_from_history_and_can_be_cleared() {
        openSearch()

        composeRule.onNodeWithTag("search.field").performTextInput("subhagi")
        composeRule.onNodeWithTag("search.field").performImeAction()
        composeRule.waitUntil(timeoutMillis = 60_000) {
            composeRule.onAllNodesWithTag("search.count").fetchSemanticsNodes().isNotEmpty()
        }

        // Empty the field: the recent query is now offered.
        composeRule.onNodeWithContentDescription("Clear").performClick()
        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule.onAllNodesWithTag("search.history.item").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("subhagi").assertIsDisplayed()

        // Replaying it restores the query.
        composeRule.onNodeWithText("subhagi").performClick()
        composeRule.onNodeWithTag("search.field").assertTextContains("subhagi")

        // Clearing all history returns the first-run empty state.
        composeRule.onNodeWithContentDescription("Clear").performClick()
        composeRule.onNodeWithTag("search.history.clear").performClick()
        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule.onAllNodesWithTag("search.empty").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("search.empty").assertIsDisplayed()
        back()
    }
}
