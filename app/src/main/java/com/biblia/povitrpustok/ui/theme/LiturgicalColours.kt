package com.biblia.povitrpustok.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import com.biblia.povitrpustok.domain.model.LiturgicalColour

/**
 * Decorative swatch colours for the Daily Reading liturgical-colour chip
 * (C1-10).
 *
 * These are content hues, not Material roles: white is a paper-white disc and
 * black a true/near-black disc, both with an outline ring; red/green/purple/
 * rose are theme-aware so the dot stays legible on both the near-white and
 * true-black surfaces. The swatch is never the only signal — the screen always
 * pairs it with the colour name as text ("Liturgical colour: Black"), which is
 * what TalkBack announces.
 */
object LiturgicalColourTokens {

    fun swatch(colour: LiturgicalColour, darkTheme: Boolean): Color =
        if (darkTheme) {
            when (colour) {
                LiturgicalColour.WHITE -> Color(0xFFF5F2FA)
                LiturgicalColour.RED -> Color(0xFFFFB4AB)
                LiturgicalColour.GREEN -> Color(0xFF8FD9A8)
                LiturgicalColour.PURPLE -> Color(0xFFCDB7FF)
                LiturgicalColour.BLACK -> Color(0xFF000000)
                LiturgicalColour.ROSE -> Color(0xFFF4A6BC)
            }
        } else {
            when (colour) {
                LiturgicalColour.WHITE -> Color(0xFFFFFFFF)
                LiturgicalColour.RED -> Color(0xFFB3261E)
                LiturgicalColour.GREEN -> Color(0xFF1B6E3A)
                LiturgicalColour.PURPLE -> Color(0xFF5B3E96)
                LiturgicalColour.BLACK -> Color(0xFF1A1B20)
                LiturgicalColour.ROSE -> Color(0xFFB34A6B)
            }
        }

    /** True when the active Material background is dark (AMOLED/theme override). */
    @Composable
    fun activeDarkTheme(): Boolean =
        MaterialTheme.colorScheme.background.luminance() < 0.5f

    @Composable
    fun activeSwatch(colour: LiturgicalColour): Color =
        swatch(colour, activeDarkTheme())
}
