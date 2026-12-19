package com.biblia.povitrpustok.core.calendar

import com.biblia.povitrpustok.core.result.ContentPackValidationException
import com.biblia.povitrpustok.domain.model.BibleCatalog
import com.biblia.povitrpustok.domain.model.LiturgicalColour
import com.biblia.povitrpustok.domain.model.LiturgicalDayInfo
import com.biblia.povitrpustok.domain.model.LiturgicalRank
import com.biblia.povitrpustok.domain.model.LiturgicalReading
import com.biblia.povitrpustok.domain.model.ReadingType
import com.biblia.povitrpustok.domain.reference.ScriptureReferenceParser
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParseException
import com.google.gson.JsonParser
import com.google.gson.Strictness
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import java.io.IOException
import java.io.StringReader
import java.time.LocalDate
import java.time.format.DateTimeParseException
import java.time.temporal.ChronoUnit

/**
 * Parses and strictly validates a calendar pack's `calendar.json` payload
 * (C1-08).
 *
 * Validation is fail-closed, mirroring [com.biblia.povitrpustok.core.pack.ContentPackManifestParser]:
 *  - strict JSON with no unknown fields at any level and no wrong primitive types;
 *  - schema version 1, matching BCP-47 locale, unique declared source ids;
 *  - days contiguous, ordered and exactly covering `covers.from`..`covers.to`;
 *  - season, colour, rank and reading type values are validated;
 *  - every reading type is mapped explicitly, including the Easter Vigil
 *    `READING_1`…`READING_8` and `PSALM_1`…`PSALM_8` slots (never `OTHER`);
 *  - every reference parses in the app's reference grammar, names a catalog
 *    book (or `Psalm`), and uses a Psalm chapter in 1..150;
 *  - `readingsUnavailable: true` requires an empty readings list, while an
 *    available day requires the standard 3- or 4-reading set (first, psalm,
 *    optional second, Gospel) or the full 17-slot Easter Vigil sequence.
 */
class CalendarPackParser {

    fun parse(packId: String, json: String): CalendarPack {
        val root = parseJson(packId, json)
        rejectUnknownFields(packId, root, ROOT_FIELDS, "root")

        val schemaVersion = requiredInt(packId, root, "schemaVersion", "root")
        if (schemaVersion != SCHEMA_VERSION) {
            fail(packId, "unsupported schemaVersion $schemaVersion (expected $SCHEMA_VERSION)")
        }
        val calendarId = requiredString(packId, root, "calendarId", "root", MAX_ID_LENGTH)
        if (!ID_PATTERN.matches(calendarId)) {
            fail(packId, "calendarId must be lowercase words separated by hyphens")
        }
        val title = requiredString(packId, root, "title", "root", MAX_TITLE_LENGTH)
        val locale = requiredString(packId, root, "locale", "root", MAX_LOCALE_LENGTH)
        if (!LOCALE_PATTERN.matches(locale)) {
            fail(packId, "locale '$locale' is not a BCP-47 tag")
        }
        val year = requiredInt(packId, root, "year", "root")
        if (year !in MIN_YEAR..MAX_YEAR) {
            fail(packId, "year $year is out of range")
        }

        val covers = requiredObject(packId, root, "covers", "root")
        rejectUnknownFields(packId, covers, COVERS_FIELDS, "covers")
        val coversFrom = requiredDate(packId, covers, "from", "covers")
        val coversTo = requiredDate(packId, covers, "to", "covers")
        if (coversTo.isBefore(coversFrom)) {
            fail(packId, "covers.to must not be before covers.from")
        }
        if (coversTo.year != year) {
            fail(packId, "covers.to must fall in the pack year $year")
        }
        val dayCount = ChronoUnit.DAYS.between(coversFrom, coversTo) + 1
        if (dayCount !in 1..MAX_DAYS) {
            fail(packId, "covers spans $dayCount days (maximum $MAX_DAYS)")
        }

        val sourceIds = parseSources(packId, root)
        val days = parseDays(packId, root, coversFrom, dayCount.toInt(), sourceIds)

        return CalendarPack(
            packId = packId,
            calendarId = calendarId,
            title = title,
            locale = locale,
            year = year,
            coversFrom = coversFrom,
            coversTo = coversTo,
            days = days
        )
    }

    private fun parseSources(packId: String, root: JsonObject): Set<String> {
        val element = root.get("sources") ?: fail(packId, "missing 'sources'")
        if (!element.isJsonArray) fail(packId, "'sources' must be an array")
        val sources = element.asJsonArray
        if (sources.isEmpty) fail(packId, "'sources' must not be empty")

        val ids = mutableSetOf<String>()
        sources.forEachIndexed { index, item ->
            val location = "sources[$index]"
            if (!item.isJsonObject) fail(packId, "'$location' must be an object")
            val source = item.asJsonObject
            rejectUnknownFields(packId, source, SOURCE_FIELDS, location)

            val id = requiredString(packId, source, "id", location, MAX_ID_LENGTH)
            if (!ID_PATTERN.matches(id)) {
                fail(packId, "'$location.id' must be lowercase words separated by hyphens")
            }
            if (!ids.add(id)) fail(packId, "duplicate source id '$id'")

            requiredString(packId, source, "title", location, MAX_TITLE_LENGTH)
            optionalString(packId, source, "publisher", location, MAX_TITLE_LENGTH)
            optionalString(packId, source, "url", location, MAX_URL_LENGTH)
            optionalString(packId, source, "note", location, MAX_NOTE_LENGTH)
            optionalString(packId, source, "sha256", location, 64)?.let { sha256 ->
                if (!SHA256_PATTERN.matches(sha256)) {
                    fail(
                        packId,
                        "'$location.sha256' must be a lowercase 64-character SHA-256 digest"
                    )
                }
            }
        }
        return ids
    }

    private fun parseDays(
        packId: String,
        root: JsonObject,
        coversFrom: LocalDate,
        expectedCount: Int,
        sourceIds: Set<String>
    ): List<LiturgicalDayInfo> {
        val element = root.get("days") ?: fail(packId, "missing 'days'")
        if (!element.isJsonArray) fail(packId, "'days' must be an array")
        val array = element.asJsonArray
        if (array.size() != expectedCount) {
            fail(packId, "'days' has ${array.size()} entries; covers requires $expectedCount")
        }

        return array.mapIndexed { index, item ->
            val location = "days[$index]"
            if (!item.isJsonObject) fail(packId, "'$location' must be an object")
            val day = item.asJsonObject
            rejectUnknownFields(packId, day, DAY_FIELDS, location)

            val date = requiredDate(packId, day, "date", location)
            val expectedDate = coversFrom.plusDays(index.toLong())
            if (date != expectedDate) {
                fail(
                    packId,
                    "'$location.date' $date breaks contiguous coverage (expected $expectedDate)"
                )
            }

            val season = requiredString(packId, day, "season", location, MAX_SEASON_LENGTH)
            if (season !in SEASONS) {
                fail(packId, "'$location.season' has unsupported value '$season'")
            }

            val colourCode = requiredString(packId, day, "colour", location, 16)
            val colour = LiturgicalColour.fromCode(colourCode)
                ?: fail(packId, "'$location.colour' has unsupported value '$colourCode'")

            val rankCode = requiredString(packId, day, "rank", location, 32)
            val rank = LiturgicalRank.fromCode(rankCode)
                ?: fail(packId, "'$location.rank' has unsupported value '$rankCode'")

            val celebration = requiredString(
                packId,
                day,
                "celebration",
                location,
                MAX_CELEBRATION_LENGTH
            )
            val source = requiredString(packId, day, "source", location, MAX_ID_LENGTH)
            if (source !in sourceIds) {
                fail(packId, "'$location.source' '$source' is not declared in 'sources'")
            }
            val verified = requiredBoolean(packId, day, "verified", location)
            val unavailable =
                optionalBoolean(packId, day, "readingsUnavailable", location) ?: false
            val readings = parseReadings(packId, day, location)

            if (unavailable && readings.isNotEmpty()) {
                fail(packId, "'$location' marks readingsUnavailable but still has readings")
            }
            if (!unavailable && readings.isEmpty()) {
                fail(packId, "'$location' has no readings and is not marked readingsUnavailable")
            }
            if (!unavailable) {
                validateReadingSet(packId, location, readings)
            }

            LiturgicalDayInfo(
                date = date,
                season = season,
                colour = colour,
                rank = rank,
                celebration = celebration,
                readingsRefs = readings,
                readingsUnavailable = unavailable,
                source = source,
                verified = verified
            )
        }
    }

    private fun parseReadings(
        packId: String,
        day: JsonObject,
        location: String
    ): List<LiturgicalReading> {
        val element = day.get("readings") ?: fail(packId, "'$location' missing 'readings'")
        if (!element.isJsonArray) fail(packId, "'$location.readings' must be an array")
        return element.asJsonArray.mapIndexed { index, item ->
            val readingLocation = "$location.readings[$index]"
            if (!item.isJsonObject) fail(packId, "'$readingLocation' must be an object")
            val reading = item.asJsonObject
            rejectUnknownFields(packId, reading, READING_FIELDS, readingLocation)

            val typeName = requiredString(packId, reading, "type", readingLocation, 32)
            val type = PACK_READING_TYPES[typeName]
                ?: fail(
                    packId,
                    "'$readingLocation.type' has unsupported value '$typeName'"
                )
            val reference = requiredString(
                packId,
                reading,
                "reference",
                readingLocation,
                MAX_REFERENCE_LENGTH
            )
            validateReference(packId, readingLocation, reference)
            LiturgicalReading(type = type, reference = reference)
        }
    }

    private fun validateReadingSet(
        packId: String,
        location: String,
        readings: List<LiturgicalReading>
    ) {
        val types = readings.map { it.type }
        if (types != STANDARD_THREE_READINGS &&
            types != STANDARD_FOUR_READINGS &&
            types != VIGIL_READINGS
        ) {
            fail(
                packId,
                "'$location.readings' must be FIRST_READING, RESPONSORIAL_PSALM, " +
                    "[SECOND_READING,] GOSPEL or the full 17-slot Easter Vigil set"
            )
        }
    }

    private fun validateReference(packId: String, location: String, reference: String) {
        val parsed = when (val result = ScriptureReferenceParser.parse(reference)) {
            is ScriptureReferenceParser.Result.Valid -> result.reference
            is ScriptureReferenceParser.Result.Invalid ->
                fail(packId, "'$location.reference' does not parse: $reference")
        }
        val book = parsed.book
            ?: fail(packId, "'$location.reference' must name a book: $reference")
        if (book !in VALID_BOOKS) {
            fail(packId, "'$location.reference' uses unknown book '$book': $reference")
        }
        if (book == "Psalm" || book == "Psalms") {
            parsed.allSegments.forEach { segment ->
                if (segment.chapter !in 1..150) {
                    fail(
                        packId,
                        "'$location.reference' has a Psalm chapter outside 1..150: $reference"
                    )
                }
            }
        }
    }

    private fun parseJson(packId: String, json: String): JsonObject {
        val element: JsonElement? = try {
            val reader = JsonReader(StringReader(json)).apply {
                setStrictness(Strictness.STRICT)
            }
            val parsed = JsonParser.parseReader(reader)
            if (reader.peek() != JsonToken.END_DOCUMENT) {
                fail(packId, "calendar payload has content after the JSON object")
            }
            parsed
        } catch (e: JsonParseException) {
            fail(packId, "calendar payload is not valid JSON")
        } catch (e: IOException) {
            fail(packId, "calendar payload is not valid JSON")
        } catch (e: IllegalStateException) {
            fail(packId, "calendar payload is not valid JSON")
        }
        if (element == null || !element.isJsonObject) {
            fail(packId, "calendar payload root must be a JSON object")
        }
        return element.asJsonObject
    }

    private fun rejectUnknownFields(
        packId: String,
        obj: JsonObject,
        allowed: Set<String>,
        location: String
    ) {
        val unknown = obj.keySet() - allowed
        if (unknown.isNotEmpty()) {
            fail(
                packId,
                "'$location' has unknown field(s): ${unknown.sorted().joinToString()}"
            )
        }
    }

    private fun requiredObject(
        packId: String,
        parent: JsonObject,
        field: String,
        location: String
    ): JsonObject {
        val path = fieldPath(location, field)
        val element = parent.get(field) ?: fail(packId, "missing '$path'")
        if (!element.isJsonObject) fail(packId, "'$path' must be an object")
        return element.asJsonObject
    }

    private fun requiredString(
        packId: String,
        parent: JsonObject,
        field: String,
        location: String,
        maxLength: Int
    ): String {
        val path = fieldPath(location, field)
        val element = parent.get(field) ?: fail(packId, "missing '$path'")
        if (!element.isJsonPrimitive || !element.asJsonPrimitive.isString) {
            fail(packId, "'$path' must be a string")
        }
        val value = element.asString
        if (value.isBlank()) fail(packId, "'$path' must not be blank")
        if (value.length > maxLength) {
            fail(packId, "'$path' must be at most $maxLength characters")
        }
        return value
    }

    private fun optionalString(
        packId: String,
        parent: JsonObject,
        field: String,
        location: String,
        maxLength: Int
    ): String? {
        if (!parent.has(field)) return null
        return requiredString(packId, parent, field, location, maxLength)
    }

    private fun requiredInt(
        packId: String,
        parent: JsonObject,
        field: String,
        location: String
    ): Int {
        val path = fieldPath(location, field)
        val element = parent.get(field) ?: fail(packId, "missing '$path'")
        if (!element.isJsonPrimitive || !element.asJsonPrimitive.isNumber) {
            fail(packId, "'$path' must be an integer")
        }
        val raw = element.asString
        if (!INTEGER_PATTERN.matches(raw)) fail(packId, "'$path' must be an integer")
        return raw.toIntOrNull() ?: fail(packId, "'$path' is out of range")
    }

    private fun requiredBoolean(
        packId: String,
        parent: JsonObject,
        field: String,
        location: String
    ): Boolean {
        val path = fieldPath(location, field)
        val element = parent.get(field) ?: fail(packId, "missing '$path'")
        if (!element.isJsonPrimitive || !element.asJsonPrimitive.isBoolean) {
            fail(packId, "'$path' must be a boolean")
        }
        return element.asBoolean
    }

    private fun optionalBoolean(
        packId: String,
        parent: JsonObject,
        field: String,
        location: String
    ): Boolean? {
        if (!parent.has(field)) return null
        return requiredBoolean(packId, parent, field, location)
    }

    private fun requiredDate(
        packId: String,
        parent: JsonObject,
        field: String,
        location: String
    ): LocalDate {
        val path = fieldPath(location, field)
        val raw = requiredString(packId, parent, field, location, 32)
        return try {
            LocalDate.parse(raw)
        } catch (e: DateTimeParseException) {
            fail(packId, "'$path' must be an ISO-8601 date (yyyy-MM-dd)")
        }
    }

    private fun fieldPath(location: String, field: String): String =
        if (location == "root") field else "$location.$field"

    private fun fail(packId: String, reason: String): Nothing =
        throw ContentPackValidationException(packId, reason)

    private companion object {
        const val SCHEMA_VERSION = 1
        const val MIN_YEAR = 1
        const val MAX_YEAR = 9999
        const val MAX_DAYS = 1_500L
        const val MAX_ID_LENGTH = 64
        const val MAX_TITLE_LENGTH = 200
        const val MAX_LOCALE_LENGTH = 64
        const val MAX_SEASON_LENGTH = 32
        const val MAX_CELEBRATION_LENGTH = 300
        const val MAX_REFERENCE_LENGTH = 500
        const val MAX_URL_LENGTH = 500
        const val MAX_NOTE_LENGTH = 1_000

        val ROOT_FIELDS = setOf(
            "schemaVersion",
            "calendarId",
            "title",
            "locale",
            "year",
            "covers",
            "sources",
            "days"
        )
        val COVERS_FIELDS = setOf("from", "to")
        val SOURCE_FIELDS = setOf("id", "title", "publisher", "url", "sha256", "note")
        val DAY_FIELDS = setOf(
            "date",
            "season",
            "colour",
            "rank",
            "celebration",
            "readings",
            "readingsUnavailable",
            "source",
            "verified"
        )
        val READING_FIELDS = setOf("type", "reference")

        val SEASONS = setOf(
            "Advent",
            "Christmas",
            "Ordinary Time",
            "Lent",
            "Holy Week",
            "Eastertide"
        )

        /**
         * Every type a pack may carry. The Easter Vigil slots are listed
         * individually so they can never fall through to [ReadingType.OTHER].
         */
        val PACK_READING_TYPES: Map<String, ReadingType> = mapOf(
            "FIRST_READING" to ReadingType.FIRST_READING,
            "RESPONSORIAL_PSALM" to ReadingType.RESPONSORIAL_PSALM,
            "SECOND_READING" to ReadingType.SECOND_READING,
            "GOSPEL" to ReadingType.GOSPEL,
            "READING_1" to ReadingType.READING_1,
            "READING_2" to ReadingType.READING_2,
            "READING_3" to ReadingType.READING_3,
            "READING_4" to ReadingType.READING_4,
            "READING_5" to ReadingType.READING_5,
            "READING_6" to ReadingType.READING_6,
            "READING_7" to ReadingType.READING_7,
            "READING_8" to ReadingType.READING_8,
            "PSALM_1" to ReadingType.PSALM_1,
            "PSALM_2" to ReadingType.PSALM_2,
            "PSALM_3" to ReadingType.PSALM_3,
            "PSALM_4" to ReadingType.PSALM_4,
            "PSALM_5" to ReadingType.PSALM_5,
            "PSALM_6" to ReadingType.PSALM_6,
            "PSALM_7" to ReadingType.PSALM_7,
            "PSALM_8" to ReadingType.PSALM_8
        )

        val VALID_BOOKS: Set<String> =
            BibleCatalog.books.map { it.englishName }.toSet() + "Psalm"

        val STANDARD_THREE_READINGS: List<ReadingType> = listOf(
            ReadingType.FIRST_READING,
            ReadingType.RESPONSORIAL_PSALM,
            ReadingType.GOSPEL
        )
        val STANDARD_FOUR_READINGS: List<ReadingType> = listOf(
            ReadingType.FIRST_READING,
            ReadingType.RESPONSORIAL_PSALM,
            ReadingType.SECOND_READING,
            ReadingType.GOSPEL
        )
        val VIGIL_READINGS: List<ReadingType> = listOf(
            ReadingType.READING_1,
            ReadingType.PSALM_1,
            ReadingType.READING_2,
            ReadingType.PSALM_2,
            ReadingType.READING_3,
            ReadingType.PSALM_3,
            ReadingType.READING_4,
            ReadingType.PSALM_4,
            ReadingType.READING_5,
            ReadingType.PSALM_5,
            ReadingType.READING_6,
            ReadingType.PSALM_6,
            ReadingType.READING_7,
            ReadingType.PSALM_7,
            ReadingType.READING_8,
            ReadingType.PSALM_8,
            ReadingType.GOSPEL
        )

        val ID_PATTERN = Regex("[a-z0-9]+(?:-[a-z0-9]+)*")
        val LOCALE_PATTERN = Regex("[A-Za-z]{2,3}(?:-[A-Za-z0-9]{2,8})*")
        val SHA256_PATTERN = Regex("[0-9a-f]{64}")
        val INTEGER_PATTERN = Regex("-?[0-9]+")
    }
}
