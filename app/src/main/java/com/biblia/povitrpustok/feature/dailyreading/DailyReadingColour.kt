package com.biblia.povitrpustok.feature.dailyreading

import androidx.annotation.StringRes
import com.biblia.povitrpustok.R
import com.biblia.povitrpustok.domain.model.LiturgicalColour

/**
 * Human-readable label for each liturgical colour (C1-10). The chip always
 * shows this text beside its swatch, so colour is never the sole signal; ROSE
 * marks Gaudete (Third Sunday of Advent) and Laetare (Fourth Sunday of Lent)
 * Sundays, and BLACK marks Good Friday and All Souls' Day by the owner's
 * pre-Vatican II choice.
 */
@StringRes
fun LiturgicalColour.labelRes(): Int = when (this) {
    LiturgicalColour.WHITE -> R.string.daily_colour_white
    LiturgicalColour.RED -> R.string.daily_colour_red
    LiturgicalColour.GREEN -> R.string.daily_colour_green
    LiturgicalColour.PURPLE -> R.string.daily_colour_purple
    LiturgicalColour.BLACK -> R.string.daily_colour_black
    LiturgicalColour.ROSE -> R.string.daily_colour_rose
}
