package com.biblia.povitrpustok.ui

import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.biblia.povitrpustok.MainActivity
import org.junit.Rule
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * F-15/1.2.3: Settings is reachable from Home, the About landing page is
 * reachable from Settings and from the Reader, the controls write through
 * immediately, and the selection survives navigating away and back (the
 * repository is the single source of truth, so no restart is involved).
 *
 * Every test restores the defaults it changed so the suite leaves the app as
 * it found it.
 */
@RunWith(AndroidJUnit4::class)
class SettingsUiTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<MainActivity>()

    private fun waitForSettings() {
        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule.onAllNodesWithTag("settings.back").fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun openSettings() {
        composeRule.onNodeWithTag("home.notice").performScrollTo().performClick()
        waitForSettings()
    }

    private fun openSettingsFromHome() {
        openSettings()
        // The suite expects the shipped Konkani edition. Normalise first, in
        // case a manual session or an earlier failure left an English edition
        // selected; several later assertions read Konkani book titles. Tests
        // that check the edition survives navigation use [openSettings], which
        // deliberately leaves the choice alone.
        val konkani = composeRule.onNodeWithTag("settings.edition.KONKANI")
        if (konkani.fetchSemanticsNode().config.getOrNull(SemanticsProperties.Selected) != true) {
            konkani.performScrollTo().performClick()
            composeRule.waitUntil(timeoutMillis = 5_000) {
                composeRule.onNodeWithTag("settings.edition.KONKANI")
                    .fetchSemanticsNode()
                    .config.getOrNull(SemanticsProperties.Selected) == true
            }
        }
    }

    private fun waitForAbout() {
        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule.onAllNodesWithTag("about.screen").fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Test
    fun home_notice_opens_settings_and_about_returns_home() {
        openSettingsFromHome()

        composeRule.onNodeWithTag("settings.about").performScrollTo().assertIsDisplayed()

        composeRule.onNodeWithTag("settings.about").performClick()
        waitForAbout()

        // The version is read from PackageManager; a blank fallback would
        // still be "displayed", so assert there is real text.
        val versionNode = composeRule.onNodeWithTag("about.version").fetchSemanticsNode()
        val versionText = versionNode.config.getOrNull(SemanticsProperties.Text)
            ?.joinToString("")
            .orEmpty()
        assertTrue("version text must not be blank", versionText.isNotBlank())
        composeRule.onNodeWithTag("about.source").assertIsDisplayed()

        composeRule.onNodeWithTag("about.back").performClick()
        waitForSettings()
        composeRule.onNodeWithTag("settings.back").performClick()
        composeRule.onNodeWithTag("home.bible").assertIsDisplayed()
    }

    @Test
    fun data_section_offers_export_and_import_from_settings() {
        openSettingsFromHome()

        // S1-13: both backup actions live in Settings, below the reading
        // controls and above About. The pickers are system UI; this only
        // proves the section is wired into the real screen.
        composeRule.onNodeWithTag("settings.data.export").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("settings.data.import").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Merge a backup file saved by this app.").assertIsDisplayed()
    }

    @Test
    fun reader_overflow_opens_about() {
        composeRule.onNodeWithTag("home.bible").performClick()
        composeRule.onNodeWithText("Utpoti").performScrollTo().performClick()
        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule.onAllNodesWithTag("chapters.cell.1").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("chapters.cell.1").performClick()
        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule.onAllNodesWithTag("reader.topbar").fetchSemanticsNodes().isNotEmpty()
        }

        composeRule.onNodeWithTag("reader.menu").performClick()
        composeRule.onNodeWithTag("reader.menu.about").performClick()

        waitForAbout()
        composeRule.onNodeWithTag("about.source").assertIsDisplayed()

        // Back returns to the Reader, not to Home.
        composeRule.onNodeWithTag("about.back").performClick()
        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule.onAllNodesWithTag("reader.topbar").fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Test
    fun scripture_size_applies_without_restart_and_survives_navigation() {
        openSettingsFromHome()

        composeRule.onNodeWithTag("settings.scripture_size.EXTRA_LARGE")
            .performScrollTo()
            .performClick()
        composeRule.onNodeWithTag("settings.scripture_size.EXTRA_LARGE").assertIsSelected()
        composeRule.onNodeWithTag("settings.preview").performScrollTo().assertIsDisplayed()

        composeRule.onNodeWithTag("settings.back").performClick()
        composeRule.onNodeWithTag("home.bible").assertIsDisplayed()
        openSettingsFromHome()

        // The selection is read back from the repository, not from a screen
        // snapshot: leaving and returning must preserve it.
        composeRule.onNodeWithTag("settings.scripture_size.EXTRA_LARGE")
            .performScrollTo()
            .assertIsSelected()

        // Restore the default for the rest of the suite.
        composeRule.onNodeWithTag("settings.scripture_size.MEDIUM")
            .performScrollTo()
            .performClick()
        composeRule.onNodeWithTag("settings.scripture_size.MEDIUM").assertIsSelected()
    }

    @Test
    fun scripture_typeface_toggles_and_survives_navigation() {
        // The preview's typeface is visual — Compose semantics do not expose a
        // TextStyle — so this test pins the toggle, the 48 dp target and the
        // persisted choice. The rendered face is checked in the F2-09 record
        // (docs/typeface-1.3.1.md) and the screenshots.
        openSettingsFromHome()

        val typefaceRow = composeRule.onNodeWithTag("settings.scripture_font")
            .performScrollTo()
        // The suite expects the app defaults; normalise first in case a manual
        // session left the typeface on. The default itself is asserted in the
        // JVM preference test, so this test covers the interaction, not the
        // initial value.
        if (
            typefaceRow.fetchSemanticsNode()
                .config.getOrNull(SemanticsProperties.ToggleableState) == ToggleableState.On
        ) {
            typefaceRow.performClick()
        }

        typefaceRow.assertIsOff().assertHeightIsAtLeast(48.dp)
        typefaceRow.performClick()
        typefaceRow.assertIsOn()

        // The control sits above the preview, so the preview must already show
        // the chosen face and stay on screen rather than being pushed away.
        composeRule.onNodeWithTag("settings.preview").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("This is how Scripture will look", substring = true)
            .assertIsDisplayed()

        // Leaving and returning reads the choice back from the repository.
        composeRule.onNodeWithTag("settings.back").performClick()
        composeRule.onNodeWithTag("home.bible").assertIsDisplayed()
        openSettingsFromHome()
        composeRule.onNodeWithTag("settings.scripture_font").performScrollTo().assertIsOn()

        // Restore the default for the rest of the suite.
        composeRule.onNodeWithTag("settings.scripture_font").performClick()
        composeRule.onNodeWithTag("settings.scripture_font").assertIsOff()
    }

    @Test
    fun app_language_switch_shows_romi_and_restores_english() {
        openSettingsFromHome()

        val english = composeRule.onNodeWithTag("settings.language.ENGLISH").performScrollTo()
        // The suite expects English chrome; normalise first in case a manual
        // session or a crashed run left the app in Romi. The default itself is
        // asserted in the JVM AppLocale test, so this test covers the switch.
        if (
            english.fetchSemanticsNode()
                .config.getOrNull(SemanticsProperties.Selected) != true
        ) {
            english.performClick()
            composeRule.waitUntil(timeoutMillis = 15_000) {
                composeRule.onAllNodesWithText("READING").fetchSemanticsNodes().isNotEmpty()
            }
        }
        composeRule.onNodeWithTag("settings.language.ENGLISH")
            .performScrollTo()
            .assertIsSelected()

        // Selecting Konkani applies the locale through the AppCompat delegate,
        // which recreates the activity with the Romi resources. The section
        // label turning into VACHOP is the proof that the translation is live.
        composeRule.onNodeWithTag("settings.language.KONKANI").performScrollTo().performClick()
        composeRule.waitUntil(timeoutMillis = 15_000) {
            composeRule.onAllNodesWithText("VACHOP").fetchSemanticsNodes().isNotEmpty()
        }
        waitForSettings()
        composeRule.onNodeWithTag("settings.language.KONKANI")
            .performScrollTo()
            .assertIsSelected()

        // English restores the default chrome, and the control follows it.
        composeRule.onNodeWithTag("settings.language.ENGLISH").performScrollTo().performClick()
        composeRule.waitUntil(timeoutMillis = 15_000) {
            composeRule.onAllNodesWithText("READING").fetchSemanticsNodes().isNotEmpty()
        }
        waitForSettings()
        composeRule.onNodeWithTag("settings.language.ENGLISH")
            .performScrollTo()
            .assertIsSelected()
    }

    @Test
    fun red_letter_toggles_and_restores() {
        openSettingsFromHome()

        composeRule.onNodeWithTag("settings.red_letter").performScrollTo().assertIsOn()
        composeRule.onNodeWithTag("settings.red_letter").performClick()
        composeRule.onNodeWithTag("settings.red_letter").assertIsOff()

        composeRule.onNodeWithTag("settings.red_letter").performClick()
        composeRule.onNodeWithTag("settings.red_letter").assertIsOn()
    }

    @Test
    fun theme_choice_persists_and_restores_to_system() {
        openSettingsFromHome()

        composeRule.onNodeWithTag("settings.theme.DARK").performScrollTo().performClick()
        composeRule.onNodeWithTag("settings.theme.DARK").assertIsSelected()

        composeRule.onNodeWithTag("settings.back").performClick()
        openSettingsFromHome()
        composeRule.onNodeWithTag("settings.theme.DARK").performScrollTo().assertIsSelected()

        composeRule.onNodeWithTag("settings.theme.SYSTEM").performScrollTo().performClick()
        composeRule.onNodeWithTag("settings.theme.SYSTEM").assertIsSelected()
    }

    @Test
    fun bible_translation_writes_through_and_survives_navigation() {
        // openSettingsFromHome normalises the edition to Konkani first.
        openSettingsFromHome()

        composeRule.onNodeWithTag("settings.edition.KONKANI")
            .performScrollTo()
            .assertIsSelected()

        composeRule.onNodeWithTag("settings.edition.WEBC").performScrollTo().performClick()
        composeRule.onNodeWithTag("settings.edition.WEBC").assertIsSelected()
        composeRule.onNodeWithTag("settings.edition.KONKANI").assertIsNotSelected()

        // The selection is read back from the repository, not from a screen
        // snapshot: leaving and returning must preserve it.
        composeRule.onNodeWithTag("settings.back").performClick()
        composeRule.onNodeWithTag("home.bible").assertIsDisplayed()
        openSettings()
        composeRule.onNodeWithTag("settings.edition.WEBC")
            .performScrollTo()
            .assertIsSelected()

        composeRule.onNodeWithTag("settings.edition.DRA").performScrollTo().performClick()
        composeRule.onNodeWithTag("settings.edition.DRA").assertIsSelected()
        composeRule.onNodeWithTag("settings.edition.WEBC").assertIsNotSelected()

        // Restore the shipped edition for the rest of the suite.
        composeRule.onNodeWithTag("settings.edition.KONKANI").performScrollTo().performClick()
        composeRule.onNodeWithTag("settings.edition.KONKANI").assertIsSelected()
    }

    @Test
    fun bible_translation_rows_announce_full_edition_names() {
        openSettingsFromHome()

        // The visible label *is* the full name, so TalkBack never has to read
        // an abbreviation the reader cannot expand.
        listOf(
            "settings.edition.KONKANI" to "Konkani (Romi)",
            "settings.edition.WEBC" to "World English Bible (Catholic)",
            "settings.edition.DRA" to "Douay-Rheims 1899"
        ).forEach { (tag, name) ->
            composeRule.onNodeWithTag(tag)
                .performScrollTo()
                .assertIsDisplayed()
                .assertTextContains(name)
                .assertHeightIsAtLeast(48.dp)
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton))
        }

        composeRule.onNodeWithTag("settings.edition.KONKANI")
            .performScrollTo()
            .assertIsSelected()
    }
}
