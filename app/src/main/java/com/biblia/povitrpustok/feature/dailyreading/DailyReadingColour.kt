package com.biblia.povitrpustok.feature.dailyreading

import androidx.annotation.StringRes
import com.biblia.povitrpustok.R
import com.biblia.povitrpustok.domain.model.LiturgicalColour

/**
 * Human-readable label for each liturgical colour (C1-10). The chip always
 * shows this text beside its swatch, so colour is never the sole signal; ROSE
 * is included for future years even though the 2027 pack has none.
 */
@StringRes
fun LiturgicalColour.labelRes(): Int = when (this) {
    LiturgicalColour.WHITE -> R.string.daily_colour_white
    LiturgicalColour.RED -> R.string.daily_colour_red
    LiturgicalColour.GREEN -> R.string.daily_colour_green
    LiturgicalColour.PURPLE -> R.string.daily_colour_purple
    LiturgicalColour.ROSE -> R.string.daily_colour_rose
}
