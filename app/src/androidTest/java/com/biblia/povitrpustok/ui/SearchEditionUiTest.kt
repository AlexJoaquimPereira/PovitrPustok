package com.biblia.povitrpustok.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.biblia.povitrpustok.MainActivity
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * End-to-end search/reader edition contract on a real device.
 *
 * The emulator has no FTS5, so this exercises the scan-fallback path. It
 * pins the 1.4 search behavior: with WEBC selected in Settings, a search
 * returns WEBC results with English names, and tapping a result opens the
 * reader in the edition the result came from (the WEBC text, not Konkani).
 */
@RunWith(AndroidJUnit4::class)
class SearchEditionUiTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<MainActivity>()

    @Test
    fun webc_search_result_opens_the_reader_in_the_searched_edition() {
        // Select WEBC in Settings (mirrors SettingsUiTest's navigation).
        composeRule.onNodeWithTag("home.notice").performScrollTo().performClick()
        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule.onAllNodesWithTag("settings.back").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("settings.edition.WEBC")
            .performScrollTo()
            .performClick()
        composeRule.onNodeWithTag("settings.back").performClick()

        // Search the selected edition.
        composeRule.onNodeWithTag("home.search")
            .performScrollTo()
            .performClick()
        composeRule.onNodeWithTag("search.field").performTextInput("beginning")
        // Corpus-wide scan fallback (73 books, no FTS5 on the emulator).
        composeRule.waitUntil(timeoutMillis = 60_000) {
            composeRule.onAllNodesWithTag("search.count").fetchSemanticsNodes().isNotEmpty()
        }

        // Genesis 1:1 is a rank-1 hit and Genesis is canonically first, so
        // its row must exist; tap it through to the reader.
        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule.onAllNodesWithText("Genesis").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("Genesis").performClick()

        // The reader must show the WEBC text, not the Konkani verse.
        composeRule.waitUntil(timeoutMillis = 30_000) {
            composeRule.onAllNodesWithText(
                "In the beginning, God created the heavens and the earth."
            ).fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText(
            "In the beginning, God created the heavens and the earth."
        ).assertIsDisplayed()

        // Restore the shipped edition for the rest of the suite.
        composeRule.onNodeWithContentDescription("Back").performClick()
        composeRule.onNodeWithContentDescription("Back").performClick()
        composeRule.onNodeWithTag("home.notice").performScrollTo().performClick()
        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule.onAllNodesWithTag("settings.back").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("settings.edition.KONKANI")
            .performScrollTo()
            .performClick()
    }
}
