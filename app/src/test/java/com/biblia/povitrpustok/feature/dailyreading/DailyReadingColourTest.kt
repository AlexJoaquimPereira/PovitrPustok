package com.biblia.povitrpustok.feature.dailyreading

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.biblia.povitrpustok.R
import com.biblia.povitrpustok.domain.model.LiturgicalColour
import com.biblia.povitrpustok.ui.theme.LiturgicalColourTokens
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * C1-10: every liturgical colour, including ROSE for future packs, has a
 * visible text label beside its swatch; the chip is never colour alone.
 */
@RunWith(RobolectricTestRunner::class)
class DailyReadingColourTest {

    @Test
    fun every_liturgical_colour_has_a_distinct_text_label_including_rose() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val labels = LiturgicalColour.entries.associateWith { context.getString(it.labelRes()) }

        assertEquals(LiturgicalColour.entries.size, labels.values.toSet().size)
        assertEquals("White", labels.getValue(LiturgicalColour.WHITE))
        assertEquals("Red", labels.getValue(LiturgicalColour.RED))
        assertEquals("Green", labels.getValue(LiturgicalColour.GREEN))
        assertEquals("Purple", labels.getValue(LiturgicalColour.PURPLE))
        assertEquals("Black", labels.getValue(LiturgicalColour.BLACK))
        assertEquals("Rose", labels.getValue(LiturgicalColour.ROSE))
    }

    @Test
    fun the_chip_copy_pairs_the_colour_name_with_its_meaning() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        LiturgicalColour.entries.forEach { colour ->
            val label = context.getString(colour.labelRes())
            val chip = context.getString(R.string.daily_colour_chip, label)
            assertTrue("chip must name the colour as text", chip.contains(label))
            assertTrue("chip must say it is the liturgical colour", chip.contains("Liturgical colour"))
        }
        assertTrue(context.getString(R.string.daily_colour_chip, "Rose").contains("Rose"))
    }

    @Test
    fun each_colour_has_a_distinct_swatch_in_both_themes() {
        listOf(false, true).forEach { dark ->
            val swatches = LiturgicalColour.entries.associateWith {
                LiturgicalColourTokens.swatch(it, dark)
            }
            assertEquals(
                "swatches must stay distinct in ${if (dark) "dark" else "light"} theme",
                LiturgicalColour.entries.size,
                swatches.values.toSet().size
            )
            assertTrue(
                "the rose swatch must not collapse into red or white",
                swatches.getValue(LiturgicalColour.ROSE) != swatches.getValue(LiturgicalColour.RED) &&
                    swatches.getValue(LiturgicalColour.ROSE) != swatches.getValue(LiturgicalColour.WHITE)
            )
        }
        assertNotEquals(
            LiturgicalColourTokens.swatch(LiturgicalColour.WHITE, darkTheme = false),
            LiturgicalColourTokens.swatch(LiturgicalColour.PURPLE, darkTheme = false)
        )
    }
}
