package com.biblia.povitrpustok.domain.model

import java.time.LocalDate

/** Liturgical colour code carried by the bundled calendar pack. */
enum class LiturgicalColour {
    WHITE,
    RED,
    GREEN,
    PURPLE,
    BLACK,
    ROSE;

    companion object {
        fun fromCode(code: String): LiturgicalColour? =
            entries.firstOrNull { it.name == code }
    }
}

/** Liturgical rank carried by the bundled calendar pack. */
enum class LiturgicalRank {
    SUNDAY,
    SOLEMNITY,
    FEAST,
    MEMORIAL,
    FERIA,
    TRIDUUM,
    COMMEMORATION;

    companion object {
        fun fromCode(code: String): LiturgicalRank? =
            entries.firstOrNull { it.name == code }
    }
}

/**
 * One day of the bundled Goan liturgical calendar (C1-08).
 *
 * Unlike [LiturgicalDay], this model is the factual ordo row from the
 * content pack: season, colour, rank, celebration name, reading references,
 * provenance and verification. The Bible text stays in the local corpus;
 * [readingsRefs] carries references only. [readingsUnavailable] is true when
 * the celebration is known but its proper readings are deliberately not
 * supplied (the readings list is then empty).
 */
data class LiturgicalDayInfo(
    val date: LocalDate,
    val season: String,
    val colour: LiturgicalColour,
    val rank: LiturgicalRank,
    val celebration: String,
    val readingsRefs: List<LiturgicalReading>,
    val readingsUnavailable: Boolean = false,
    val source: String,
    val verified: Boolean
)
