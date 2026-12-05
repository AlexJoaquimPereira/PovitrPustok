package com.biblia.povitrpustok.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.longClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.biblia.povitrpustok.MainActivity
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * End-to-end related-verses flow on a real device (S1-09 acceptance):
 * long-press a verse, open the panel from the action sheet, jump to a
 * cross-reference target, and come back to a retained reader.
 *
 * Genesis 1:1 is the densest stable hub in the shipped dataset (its top
 * target by votes is John 1:1-3), so the assertions pin real data without
 * depending on unstable corpus row ids.
 */
@RunWith(AndroidJUnit4::class)
class ReaderRelatedVersesUiTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<MainActivity>()

    @Test
    fun related_panel_jumps_to_a_target_and_back_retains_the_reader() {
        composeRule.onNodeWithTag("home.bible").performClick()
        composeRule.onNodeWithText("Utpoti").performScrollTo().performClick()
        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule.onAllNodesWithTag("chapters.cell.1").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("chapters.cell.1").performClick()
        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule.onAllNodesWithTag("reader.verse.1").fetchSemanticsNodes().isNotEmpty()
        }

        // Long-press the first verse -> action sheet -> Related verses.
        composeRule.onNodeWithTag("reader.verse.1").performTouchInput { longClick() }
        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule.onAllNodesWithTag("reader.action_sheet").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("reader.action_related").performClick()
        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule.onAllNodesWithTag("reader.related").fetchSemanticsNodes().isNotEmpty()
        }
        // Genesis 1:1's top target by votes is John 1:1-3. Rows are ranked by
        // votes; the display label is the corpus's own book title (the long
        // "Juanvachem Pormannem … Xubhvortoman" for John).
        composeRule.waitUntil(timeoutMillis = 15_000) {
            composeRule.onAllNodesWithTag("reader.related.row").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.waitUntil(timeoutMillis = 15_000) {
            composeRule.onAllNodesWithText("1:1-3", substring = true).fetchSemanticsNodes().isNotEmpty()
        }

        // The cross-testament emphasis filter keeps the cross-references
        // (Genesis 1:1 targets the NT heavily: John 1:1-3 alone tops the list).
        composeRule.onNodeWithTag("reader.related.filter_cross").performClick()
        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule.onAllNodesWithTag("reader.related.row").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("reader.related.filter_all").performClick()
        // Pin the datum, not the ranking: click the John 1:1-3 row by its
        // verse-range text so a dataset re-rank cannot flip the assertion.
        composeRule.onNodeWithText("1:1-3", substring = true).performClick()

        // The jump opened John chapter 1 in the edition the panel was opened
        // from; the Konkani corpus title starts with "Juanv".
        composeRule.waitUntil(timeoutMillis = 15_000) {
            composeRule.onAllNodesWithText("Juanv", substring = true).fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("reader.topbar").assertIsDisplayed()

        // Back returns to the retained Genesis reader without reloading it.
        composeRule.onNodeWithTag("reader.back").performClick()
        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule.onAllNodesWithText("Utpoti").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("reader.verse.1").assertIsDisplayed()
    }

    @Test
    fun section_head_opens_parallel_passages_and_back_retains_the_reader() {
        // Genesis 1 has exactly one section head (beforeVerse 1), so the
        // whole chapter is one section: its parallel passages are dense.
        composeRule.onNodeWithTag("home.bible").performClick()
        composeRule.onNodeWithText("Utpoti").performScrollTo().performClick()
        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule.onAllNodesWithTag("chapters.cell.1").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("chapters.cell.1").performClick()
        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule.onAllNodesWithTag("reader.verse.1").fetchSemanticsNodes().isNotEmpty()
        }

        composeRule.onNodeWithTag("reader.section.parallel").performClick()
        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule.onAllNodesWithTag("reader.related").fetchSemanticsNodes().isNotEmpty()
        }
        // The shared sheet component must have opened in its PARALLEL role
        // (title differs from the verse panel's). Both the chip behind the
        // scrim and the sheet title carry the text, so assert existence.
        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule.onAllNodesWithText("Parallel passages").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.waitUntil(timeoutMillis = 15_000) {
            composeRule.onAllNodesWithTag("reader.related.row").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.waitUntil(timeoutMillis = 15_000) {
            composeRule.onAllNodesWithText("1:1-3", substring = true).fetchSemanticsNodes().isNotEmpty()
        }

        // Jump through the same route as the verse panel; back returns to the
        // retained reader with the section head still in place.
        composeRule.onNodeWithText("1:1-3", substring = true).performClick()
        composeRule.waitUntil(timeoutMillis = 15_000) {
            composeRule.onAllNodesWithText("Juanv", substring = true).fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("reader.back").performClick()
        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule.onAllNodesWithText("Utpoti").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("reader.section.parallel").performScrollTo()
        composeRule.onNodeWithTag("reader.section.parallel").assertIsDisplayed()
    }
}
