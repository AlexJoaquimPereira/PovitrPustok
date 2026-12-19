package com.biblia.povitrpustok.domain.model

/**
 * Reading category (implementation plan §5). Not every day has all four.
 *
 * [READING_1]…[READING_8] and [PSALM_1]…[PSALM_8] are the Easter Vigil's
 * numbered slots carried by the bundled calendar pack; [OTHER] is the
 * API/legacy fallback and is never a valid calendar-pack type.
 */
enum class ReadingType {
    FIRST_READING,
    RESPONSORIAL_PSALM,
    SECOND_READING,
    GOSPEL,
    READING_1,
    READING_2,
    READING_3,
    READING_4,
    READING_5,
    READING_6,
    READING_7,
    READING_8,
    PSALM_1,
    PSALM_2,
    PSALM_3,
    PSALM_4,
    PSALM_5,
    PSALM_6,
    PSALM_7,
    PSALM_8,
    OTHER
}

/**
 * One liturgical reading (implementation plan §5).
 *
 * [reference] is the raw Scripture reference string from the external API
 * (e.g. "James 1:5-8", "Psalm 112:1-2, 5-6, 7-8, 9"). The application's
 * local Bible databases remain the authoritative Bible text source; the
 * reference is converted through ScriptureReferenceResolver only for
 * navigation. [displayLabel] is an optional presentation title.
 */
data class LiturgicalReading(
    val type: ReadingType,
    val reference: String,
    val displayLabel: String? = null
)
