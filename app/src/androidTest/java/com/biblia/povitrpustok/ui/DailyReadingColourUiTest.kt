package com.biblia.povitrpustok.ui

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.lifecycle.SavedStateHandle
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.biblia.povitrpustok.domain.model.LiturgicalColour
import com.biblia.povitrpustok.domain.model.LiturgicalDay
import com.biblia.povitrpustok.domain.model.LiturgicalDayResult
import com.biblia.povitrpustok.domain.model.ScriptureResolution
import com.biblia.povitrpustok.domain.repository.LiturgicalRepository
import com.biblia.povitrpustok.domain.repository.ScriptureReferenceResolver
import com.biblia.povitrpustok.feature.dailyreading.DailyReadingScreen
import com.biblia.povitrpustok.feature.dailyreading.DailyReadingViewModel
import com.biblia.povitrpustok.ui.theme.BibleTheme
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * C1-10: fixed ROSE and BLACK days rendered directly through Daily Reading
 * prove the colour chip is present as a text-paired header label (TalkBack
 * reads the name, not a colour value).
 */
@RunWith(AndroidJUnit4::class)
class DailyReadingColourUiTest {

    @get:Rule
    val composeRule = createComposeRule()

    private class FakeRepository(private val day: LiturgicalDay) : LiturgicalRepository {
        override suspend fun getLiturgicalDay(
            date: LocalDate,
            forceRefresh: Boolean
        ): LiturgicalDayResult = LiturgicalDayResult.Success(day)
    }

    private class FakeResolver : ScriptureReferenceResolver {
        override suspend fun resolve(
            reference: String,
            contextBookId: String?
        ): ScriptureResolution = ScriptureResolution.Invalid("unused in this test")
    }

    @Test
    fun rose_chip_shows_visible_text_and_semantics_in_the_day_header() {
        assertChip(
            date = LocalDate.of(2027, 12, 19),
            season = "Advent",
            celebration = "Fourth Sunday of Advent",
            rank = "SUNDAY",
            colour = LiturgicalColour.ROSE,
            expected = "Liturgical colour: Rose"
        )
    }

    @Test
    fun good_friday_black_chip_shows_visible_text_and_semantics() {
        assertChip(
            date = LocalDate.of(2027, 3, 26),
            season = "Holy Week",
            celebration = "Good Friday of the Passion of the Lord",
            rank = "TRIDUUM",
            colour = LiturgicalColour.BLACK,
            expected = "Liturgical colour: Black"
        )
    }

    private fun assertChip(
        date: LocalDate,
        season: String,
        celebration: String,
        rank: String,
        colour: LiturgicalColour,
        expected: String
    ) {
        val day = LiturgicalDay(
            date = date,
            season = season,
            celebrationName = celebration,
            celebrationType = rank,
            celebrationDescription = null,
            celebrationQuote = null,
            readings = emptyList(),
            colour = colour,
            source = "ccbi-ordo-2027",
            verified = true
        )
        val viewModel = DailyReadingViewModel(
            repository = FakeRepository(day),
            referenceResolver = FakeResolver(),
            savedStateHandle = SavedStateHandle(),
            dateProvider = { date }
        )

        composeRule.setContent {
            BibleTheme {
                DailyReadingScreen(
                    onOpenReading = {},
                    onBack = {},
                    viewModel = viewModel
                )
            }
        }
        composeRule.runOnUiThread { viewModel.load() }
        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule.onAllNodesWithTag("daily.colour").fetchSemanticsNodes().isNotEmpty()
        }

        val node = composeRule.onNodeWithTag("daily.colour")
            .assertIsDisplayed()
            .assertTextContains(expected, substring = true)
        val semantics = node.fetchSemanticsNode().config
        val spoken = semantics[SemanticsProperties.Text].joinToString("")
        assertEquals("TalkBack must hear the colour as text", expected, spoken)
    }
}
