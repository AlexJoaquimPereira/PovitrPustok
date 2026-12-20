package com.biblia.povitrpustok.data.liturgy

import com.biblia.povitrpustok.core.result.ContentPackExpiredException
import com.biblia.povitrpustok.core.result.ContentPackException
import com.biblia.povitrpustok.data.app.AppDatabase
import com.biblia.povitrpustok.domain.model.LiturgicalColour
import com.biblia.povitrpustok.domain.model.LiturgicalDayInfo
import com.biblia.povitrpustok.domain.model.LiturgicalDayResult
import com.biblia.povitrpustok.domain.model.LiturgicalErrorKind
import com.biblia.povitrpustok.domain.model.LiturgicalRank
import com.biblia.povitrpustok.domain.model.LiturgicalReading
import com.biblia.povitrpustok.domain.model.ReadingType
import com.biblia.povitrpustok.domain.repository.LiturgicalCalendar
import com.google.gson.JsonSyntaxException
import java.io.IOException
import java.time.LocalDate
import java.util.Locale
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import okhttp3.ResponseBody
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import retrofit2.HttpException
import retrofit2.Response
import androidx.room.Room
import android.content.Context
import androidx.test.core.app.ApplicationProvider

/**
 * Repository composition and controlled error mapping (Phase 10 §19, §24)
 * with a fake API client — no network.
 */
@RunWith(RobolectricTestRunner::class)
class LiturgicalRepositoryImplTest {

    private val date = LocalDate.of(2026, 8, 15)

    private lateinit var database: AppDatabase

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        database = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
    }

    @After
    fun tearDown() {
        database.close()
    }

    private fun newRepository(
        api: CatholicReadingsApi,
        calendar: LiturgicalCalendar = FakeCalendar()
    ): LiturgicalRepositoryImpl =
        LiturgicalRepositoryImpl(api, database, calendar)

    private class FakeCalendar(
        val days: MutableMap<LocalDate, LiturgicalDayInfo> = mutableMapOf(),
        var failure: ContentPackException? = null
    ) : LiturgicalCalendar {
        var dayCalls = 0

        override fun day(date: LocalDate): LiturgicalDayInfo? {
            dayCalls++
            failure?.let { throw it }
            return days[date]
        }

        override fun range(from: LocalDate, to: LocalDate): List<LiturgicalDayInfo> =
            if (from > to) emptyList() else days.values.filter { it.date in from..to }
    }

    private class FakeApi(
        var readings: ReadingsDto? = ReadingsDto(season = "Ordinary Time"),
        var calendar: CalendarDto? = CalendarDto(season = "Ordinary Time"),
        var readingsFailure: Exception? = null,
        var calendarFailure: Exception? = null
    ) : CatholicReadingsApi {
        var readingsCalls = 0
        var calendarCalls = 0
        var lastYear: Int? = null
        var lastMonthDay: String? = null

        override suspend fun getReadings(year: Int, monthDay: String): ReadingsDto? {
            readingsCalls++
            lastYear = year
            lastMonthDay = monthDay
            readingsFailure?.let { throw it }
            return readings
        }

        override suspend fun getCalendar(year: Int, monthDay: String): CalendarDto? {
            calendarCalls++
            lastYear = year
            lastMonthDay = monthDay
            calendarFailure?.let { throw it }
            return calendar
        }
    }

    @Test
    fun successful_combined_response_maps_to_a_day() = runBlocking {
        val api = FakeApi(
            readings = ReadingsDto(
                season = "Ordinary Time",
                readings = ReadingsFieldsDto(
                    firstReading = "1 Corinthians 15:20-27",
                    psalm = "Psalm 45:10, 11, 12, 16",
                    gospel = "Luke 1:39-56"
                )
            ),
            calendar = CalendarDto(
                season = "Ordinary Time",
                celebration = CelebrationDto(name = "Assumption", type = "SOLEMNITY")
            )
        )
        val repository = newRepository(api)

        val result = repository.getLiturgicalDay(date)

        assertTrue(result is LiturgicalDayResult.Success)
        val day = (result as LiturgicalDayResult.Success).day
        assertEquals(date, day.date)
        assertEquals("Assumption", day.celebrationName)
        assertEquals(3, day.readings.size)
        assertEquals(1, api.readingsCalls)
        assertEquals(1, api.calendarCalls)
    }

    @Test
    fun api_date_path_uses_ascii_digits_in_a_non_latin_locale() = runBlocking {
        val previous = Locale.getDefault()
        try {
            Locale.setDefault(Locale.forLanguageTag("ar-EG"))
            val api = FakeApi()
            val repository = newRepository(api)

            repository.getLiturgicalDay(LocalDate.of(2026, 1, 5))

            assertEquals(2026, api.lastYear)
            assertEquals("01-05", api.lastMonthDay)
        } finally {
            Locale.setDefault(previous)
        }
    }

    @Test
    fun null_readings_body_is_a_controlled_malformed_response() = runBlocking {
        val result = newRepository(FakeApi(readings = null)).getLiturgicalDay(date)
        assertTrue(result is LiturgicalDayResult.Error)
        assertEquals(
            LiturgicalErrorKind.MALFORMED_RESPONSE,
            (result as LiturgicalDayResult.Error).kind
        )
    }

    @Test
    fun null_calendar_body_is_a_controlled_malformed_response() = runBlocking {
        val result = newRepository(FakeApi(calendar = null)).getLiturgicalDay(date)
        assertTrue(result is LiturgicalDayResult.Error)
        assertEquals(
            LiturgicalErrorKind.MALFORMED_RESPONSE,
            (result as LiturgicalDayResult.Error).kind
        )
    }

    @Test
    fun goan_override_corrects_the_network_day_and_the_cached_copy() = runBlocking {
        val api = FakeApi(
            readings = ReadingsDto(
                season = "Advent",
                readings = ReadingsFieldsDto(
                    firstReading = "Isaiah 26:1-6",
                    gospel = "Matthew 7:21, 24-27"
                )
            ),
            calendar = CalendarDto(
                season = "Advent",
                celebration = CelebrationDto(
                    name = "Saint Francis Xavier, Priest",
                    type = "MEMORIAL"
                )
            )
        )
        val repository = newRepository(api)
        val date = LocalDate.of(2026, 12, 3)

        val first = repository.getLiturgicalDay(date)
        assertTrue(first is LiturgicalDayResult.Success)
        val networkDay = (first as LiturgicalDayResult.Success).day
        assertEquals("Saint Francis Xavier, Patron of India, Priest", networkDay.celebrationName)
        assertEquals("SOLEMNITY", networkDay.celebrationType)
        assertFalse(networkDay.properReadingsUnavailable)
        assertEquals(4, networkDay.readings.size)
        assertEquals("Jeremiah 1:4-9", networkDay.readings.first().reference)

        // The cache stores the raw feed, but every read re-applies the
        // current Goan override (so an old cached row is corrected too).
        val second = repository.getLiturgicalDay(date)
        assertTrue(second is LiturgicalDayResult.Success)
        val cachedDay = (second as LiturgicalDayResult.Success).day
        assertEquals("SOLEMNITY", cachedDay.celebrationType)
        assertFalse(cachedDay.properReadingsUnavailable)
        assertEquals(networkDay.readings, cachedDay.readings)
        assertEquals(1, api.readingsCalls)
    }

    @Test
    fun goan_override_survives_a_day_with_no_raw_celebration_or_readings() = runBlocking {
        val api = FakeApi(
            readings = ReadingsDto(season = "Ordinary Time"),
            calendar = CalendarDto(season = "Ordinary Time")
        )
        val repository = newRepository(api)

        val result = repository.getLiturgicalDay(LocalDate.of(2026, 1, 16))

        assertTrue(result is LiturgicalDayResult.Success)
        val day = (result as LiturgicalDayResult.Success).day
        assertEquals("Saint Joseph Vaz, Patron of the Archdiocese", day.celebrationName)
        assertEquals("SOLEMNITY", day.celebrationType)
        assertFalse(day.properReadingsUnavailable)
        assertEquals(4, day.readings.size)
        assertEquals("Luke 10:1-9", day.readings.last().reference)
    }

    @Test
    fun cached_saint_thomas_uses_the_encoded_proper_readings() = runBlocking {
        val api = FakeApi(
            readings = ReadingsDto(
                season = "Ordinary Time",
                readings = ReadingsFieldsDto(
                    firstReading = "Ephesians 2:19-22",
                    gospel = "John 20:24-29"
                )
            ),
            calendar = CalendarDto(
                season = "Ordinary Time",
                celebration = CelebrationDto(name = "Saint Thomas the Apostle", type = "FEAST")
            )
        )
        val repository = newRepository(api)
        val date = LocalDate.of(2026, 7, 3)

        val first = repository.getLiturgicalDay(date) as LiturgicalDayResult.Success
        assertEquals("SOLEMNITY", first.day.celebrationType)
        assertEquals(4, first.day.readings.size)
        assertEquals("Acts 10:24-35", first.day.readings.first().reference)
        assertFalse(first.day.properReadingsUnavailable)

        val second = repository.getLiturgicalDay(date) as LiturgicalDayResult.Success
        assertEquals("SOLEMNITY", second.day.celebrationType)
        assertEquals(4, second.day.readings.size)
        assertEquals(first.day.readings, second.day.readings)
        assertFalse(second.day.properReadingsUnavailable)
        assertEquals(1, api.readingsCalls)
    }

    @Test
    fun forced_refresh_failure_keeps_the_goan_override() = runBlocking {
        val api = FakeApi(
            readings = ReadingsDto(season = "Advent", readings = ReadingsFieldsDto(gospel = "Matthew 7:21, 24-27")),
            calendar = CalendarDto(
                season = "Advent",
                celebration = CelebrationDto(name = "Saint Francis Xavier, Priest", type = "MEMORIAL")
            )
        )
        val repository = newRepository(api)
        val date = LocalDate.of(2026, 12, 3)
        repository.getLiturgicalDay(date)

        api.readingsFailure = IOException("offline")
        val result = repository.getLiturgicalDay(date, forceRefresh = true) as LiturgicalDayResult.Success

        assertTrue(result.refreshFailed)
        assertEquals("SOLEMNITY", result.day.celebrationType)
        assertFalse(result.day.properReadingsUnavailable)
        assertEquals(4, result.day.readings.size)
    }

    @Test
    fun concurrent_loads_for_the_same_date_fetch_once() = runBlocking {
        val gate = CompletableDeferred<Unit>()
        val api = object : CatholicReadingsApi {
            var readingsCalls = 0

            override suspend fun getReadings(year: Int, monthDay: String): ReadingsDto? {
                readingsCalls++
                gate.await()
                return ReadingsDto(
                    season = "Ordinary Time",
                    readings = ReadingsFieldsDto(gospel = "John 3:16")
                )
            }

            override suspend fun getCalendar(year: Int, monthDay: String): CalendarDto? =
                CalendarDto(season = "Ordinary Time")
        }
        val repository = newRepository(api)

        val loads = (1..5).map {
            async(Dispatchers.IO) { repository.getLiturgicalDay(date) }
        }
        delay(50) // let the first load start and suspend on the gate
        gate.complete(Unit)
        val results = loads.awaitAll()

        assertEquals("five concurrent loads must share one network fetch", 1, api.readingsCalls)
        assertTrue("every concurrent load must receive the day", results.all { it is LiturgicalDayResult.Success })
    }

    @Test
    fun calendar_failure_is_a_controlled_error() = runBlocking {
        val api = FakeApi(
            readings = ReadingsDto(readings = ReadingsFieldsDto(gospel = "John 3:16")),
            calendarFailure = IOException("calendar down")
        )
        val repository = newRepository(api)

        val result = repository.getLiturgicalDay(date)

        assertTrue(result is LiturgicalDayResult.Error)
        assertEquals(LiturgicalErrorKind.NETWORK, (result as LiturgicalDayResult.Error).kind)
    }

    @Test
    fun readings_failure_is_a_controlled_error() = runBlocking {
        val api = FakeApi(
            readingsFailure = IOException("readings down"),
            calendar = CalendarDto(celebration = CelebrationDto(name = "Assumption"))
        )
        val repository = newRepository(api)

        val result = repository.getLiturgicalDay(date)

        assertTrue(result is LiturgicalDayResult.Error)
        assertEquals(LiturgicalErrorKind.NETWORK, (result as LiturgicalDayResult.Error).kind)
    }

    @Test
    fun http_failure_is_a_controlled_http_error() = runBlocking {
        val http = HttpException(Response.error<Any>(503, "down".toResponseBody(null)))
        val api = FakeApi(readingsFailure = http)
        val repository = newRepository(api)

        val result = repository.getLiturgicalDay(date)

        assertTrue(result is LiturgicalDayResult.Error)
        assertEquals(LiturgicalErrorKind.HTTP, (result as LiturgicalDayResult.Error).kind)
    }

    @Test
    fun malformed_response_is_a_controlled_error() = runBlocking {
        val api = FakeApi(calendarFailure = JsonSyntaxException("bad json"))
        val repository = newRepository(api)

        val result = repository.getLiturgicalDay(date)

        assertTrue(result is LiturgicalDayResult.Error)
        assertEquals(LiturgicalErrorKind.MALFORMED_RESPONSE, (result as LiturgicalDayResult.Error).kind)
    }

    /** A day with a Gospel, so the repository returns Success rather than NO_DATA. */
    private fun successfulApi(): FakeApi = FakeApi(
        readings = ReadingsDto(
            season = "Ordinary Time",
            readings = ReadingsFieldsDto(gospel = "Luke 1:39-56")
        ),
        calendar = CalendarDto(season = "Ordinary Time")
    )

    @Test
    fun a_cache_hit_reports_when_it_was_saved() = runBlocking {
        val api = successfulApi()
        val repository = newRepository(api)

        val fresh = repository.getLiturgicalDay(date)
        assertTrue(fresh is LiturgicalDayResult.Success)
        assertNull("a network payload is not saved data", (fresh as LiturgicalDayResult.Success).cachedAt)

        val cached = repository.getLiturgicalDay(date)
        assertTrue(cached is LiturgicalDayResult.Success)
        assertNotNull("a cache hit must carry its saved timestamp", (cached as LiturgicalDayResult.Success).cachedAt)
        assertEquals(
            "a normal cache hit is not a failed update (P1-2)",
            false,
            cached.refreshFailed
        )
        assertEquals("the cache must serve the day without another call", 1, api.readingsCalls)
    }

    @Test
    fun a_forced_refresh_bypasses_the_cache() = runBlocking {
        val api = successfulApi()
        val repository = newRepository(api)

        repository.getLiturgicalDay(date)
        val refreshed = repository.getLiturgicalDay(date, forceRefresh = true)

        assertTrue(refreshed is LiturgicalDayResult.Success)
        assertNull("a forced refresh returned network data", (refreshed as LiturgicalDayResult.Success).cachedAt)
        assertEquals("the forced path must hit the network again", 2, api.readingsCalls)
    }

    @Test
    fun a_failed_forced_refresh_falls_back_to_the_original_cache() = runBlocking {
        val api = successfulApi()
        val repository = newRepository(api)
        // The first call is network-fresh (no timestamp); the second reads it
        // back from the cache, which is what the forced refresh can fall back to.
        repository.getLiturgicalDay(date)
        val cached = (repository.getLiturgicalDay(date) as LiturgicalDayResult.Success).cachedAt
        assertNotNull(cached)

        api.readingsFailure = IOException("offline")
        val fallback = repository.getLiturgicalDay(date, forceRefresh = true)

        assertTrue("offline must keep the promise", fallback is LiturgicalDayResult.Success)
        fallback as LiturgicalDayResult.Success
        assertEquals(
            "the fallback keeps the original saved timestamp",
            cached,
            fallback.cachedAt
        )
        assertTrue(
            "a forced refresh that fell back to the cache must report the failure (P1-2)",
            fallback.refreshFailed
        )
    }

    @Test
    fun a_non_forced_load_serves_the_cache_without_reporting_a_failed_update() =
        runBlocking {
            val api = successfulApi()
            val repository = newRepository(api)
            repository.getLiturgicalDay(date)

            api.readingsFailure = IOException("offline")
            api.calendarFailure = IOException("offline")
            val fallback = repository.getLiturgicalDay(date)

            assertTrue(fallback is LiturgicalDayResult.Success)
            assertEquals(
                "an automatic (non-forced) load is not a user-visible failed update",
                false,
                (fallback as LiturgicalDayResult.Success).refreshFailed
            )
            assertEquals("a non-forced cache hit makes no network call", 1, api.readingsCalls)
        }

    @Test
    fun empty_day_without_readings_or_celebration_is_no_data() = runBlocking {
        val api = FakeApi(readings = ReadingsDto(), calendar = CalendarDto())
        val repository = newRepository(api)

        val result = repository.getLiturgicalDay(date)

        assertTrue(result is LiturgicalDayResult.Error)
        assertEquals(LiturgicalErrorKind.NO_DATA, (result as LiturgicalDayResult.Error).kind)
    }

    @Test
    fun pack_day_is_returned_first_with_provenance_and_no_network_or_cache_write() =
        runBlocking {
            val packDate = LocalDate.of(2027, 10, 1)
            val packReadings = listOf(
                LiturgicalReading(ReadingType.FIRST_READING, "Isaiah 66:10-14c"),
                LiturgicalReading(ReadingType.RESPONSORIAL_PSALM, "Psalm 131:1-2, 3"),
                LiturgicalReading(ReadingType.SECOND_READING, "1 Corinthians 7:25-35"),
                LiturgicalReading(ReadingType.GOSPEL, "Matthew 18:1-5")
            )
            val calendar = FakeCalendar(
                mutableMapOf(
                    packDate to LiturgicalDayInfo(
                        date = packDate,
                        season = "Ordinary Time",
                        colour = LiturgicalColour.WHITE,
                        rank = LiturgicalRank.SOLEMNITY,
                        celebration = "Saint Therese of the Child Jesus",
                        readingsRefs = packReadings,
                        source = "goa-overlay",
                        verified = true
                    )
                )
            )
            val api = FakeApi(readingsFailure = IOException("the API must not be called"))
            val repository = newRepository(api, calendar)

            val result = repository.getLiturgicalDay(packDate)

            assertTrue(result is LiturgicalDayResult.Success)
            result as LiturgicalDayResult.Success
            assertEquals(packDate, result.day.date)
            assertEquals("Ordinary Time", result.day.season)
            assertEquals("Saint Therese of the Child Jesus", result.day.celebrationName)
            assertEquals("SOLEMNITY", result.day.celebrationType)
            assertEquals(packReadings, result.day.readings)
            assertFalse(result.day.properReadingsUnavailable)
            assertEquals(LiturgicalColour.WHITE, result.day.colour)
            assertEquals("goa-overlay", result.day.source)
            assertEquals(true, result.day.verified)
            assertNull("a pack day is not saved-feed data", result.cachedAt)
            assertFalse(result.refreshFailed)
            assertEquals("no API readings request on a pack day", 0, api.readingsCalls)
            assertEquals("no API calendar request on a pack day", 0, api.calendarCalls)
            assertNull(
                "pack rows must never be written to the fallback Room cache",
                database.liturgicalDayCacheDao().getByDateWithReadings(packDate.toString())
            )
        }

    @Test
    fun pack_day_with_unavailable_readings_is_a_pack_success_not_an_api_fallback() =
        runBlocking {
            val packDate = LocalDate.of(2027, 7, 27)
            val calendar = FakeCalendar(
                mutableMapOf(
                    packDate to LiturgicalDayInfo(
                        date = packDate,
                        season = "Ordinary Time",
                        colour = LiturgicalColour.RED,
                        rank = LiturgicalRank.MEMORIAL,
                        celebration = "Blessed Rudolph Acquaviva and Companions",
                        readingsRefs = emptyList(),
                        readingsUnavailable = true,
                        source = "goa-overlay",
                        verified = true
                    )
                )
            )
            val api = FakeApi(readingsFailure = IOException("the API must not be called"))
            val repository = newRepository(api, calendar)

            val result = repository.getLiturgicalDay(packDate) as LiturgicalDayResult.Success

            assertTrue(result.day.properReadingsUnavailable)
            assertTrue(result.day.readings.isEmpty())
            assertEquals("goa-overlay", result.day.source)
            assertEquals(0, api.readingsCalls)
            assertNull(database.liturgicalDayCacheDao().getByDateWithReadings(packDate.toString()))
        }

    @Test
    fun forced_refresh_still_uses_the_pack_and_never_calls_the_api() = runBlocking {
        val packDate = LocalDate.of(2027, 12, 3)
        val calendar = FakeCalendar(
            mutableMapOf(
                packDate to LiturgicalDayInfo(
                    date = packDate,
                    season = "Advent",
                    colour = LiturgicalColour.WHITE,
                    rank = LiturgicalRank.SOLEMNITY,
                    celebration = "Saint Francis Xavier, Patron of India, Priest",
                    readingsRefs = listOf(
                        LiturgicalReading(ReadingType.GOSPEL, "Luke 10:1-16")
                    ),
                    source = "goa-overlay",
                    verified = true
                )
            )
        )
        val api = FakeApi(readingsFailure = IOException("the API must not be called"))
        val repository = newRepository(api, calendar)

        val result = repository.getLiturgicalDay(packDate, forceRefresh = true)

        assertTrue(result is LiturgicalDayResult.Success)
        result as LiturgicalDayResult.Success
        assertFalse("the pack is the ordo, not saved feed data", result.refreshFailed)
        assertEquals("goa-overlay", result.day.source)
        assertEquals(0, api.readingsCalls)
        assertEquals(0, api.calendarCalls)
        assertNull(database.liturgicalDayCacheDao().getByDateWithReadings(packDate.toString()))
    }

    @Test
    fun pack_miss_falls_back_to_the_api_and_cache_without_pack_provenance() = runBlocking {
        val api = successfulApi()
        val repository = newRepository(api, FakeCalendar())

        val result = repository.getLiturgicalDay(date)

        assertTrue(result is LiturgicalDayResult.Success)
        result as LiturgicalDayResult.Success
        assertEquals("the fallback API supplies the readings", 1, api.readingsCalls)
        assertNull("API fallback days carry no pack colour", result.day.colour)
        assertNull("API fallback days carry no pack source", result.day.source)
        assertNull("API fallback days carry no pack verified flag", result.day.verified)
        assertNotNull(
            "the fallback API row is still cached",
            database.liturgicalDayCacheDao().getByDateWithReadings(date.toString())
        )
    }

    @Test
    fun typed_pack_failure_falls_back_and_is_not_reloaded_on_every_navigation() =
        runBlocking {
            val calendar = FakeCalendar(
                failure = ContentPackExpiredException(
                    "goa-calendar-2027",
                    LocalDate.of(2027, 12, 31),
                    LocalDate.of(2028, 1, 1)
                )
            )
            val api = successfulApi()
            val repository = newRepository(api, calendar)

            val first = repository.getLiturgicalDay(date)
            assertTrue(first is LiturgicalDayResult.Success)
            assertNull((first as LiturgicalDayResult.Success).day.source)
            assertEquals(1, calendar.dayCalls)
            assertEquals(1, api.readingsCalls)

            // Moving to another day must go straight to the fallback, not
            // re-read and re-parse the broken pack again.
            val second = repository.getLiturgicalDay(date.plusDays(1))
            assertTrue(second is LiturgicalDayResult.Success)
            assertEquals("the failed pack is latched after the first failure", 1, calendar.dayCalls)
            assertEquals(2, api.readingsCalls)

            // The fallback Room cache still works normally after the latch.
            val cachedAgain = repository.getLiturgicalDay(date.plusDays(1))
            assertNotNull((cachedAgain as LiturgicalDayResult.Success).cachedAt)
            assertEquals(1, calendar.dayCalls)
            assertEquals(2, api.readingsCalls)
        }

    @Test
    fun pack_failure_with_api_down_and_no_cache_is_a_controlled_network_error() =
        runBlocking {
            val calendar = FakeCalendar(
                failure = ContentPackExpiredException(
                    "goa-calendar-2027",
                    LocalDate.of(2027, 12, 31),
                    LocalDate.of(2028, 1, 1)
                )
            )
            val api = FakeApi(readingsFailure = IOException("offline"))
            val repository = newRepository(api, calendar)

            val result = repository.getLiturgicalDay(date)

            assertTrue(result is LiturgicalDayResult.Error)
            assertEquals(LiturgicalErrorKind.NETWORK, (result as LiturgicalDayResult.Error).kind)
            assertEquals(1, calendar.dayCalls)
            assertEquals(1, api.readingsCalls)
        }

    @Test
    fun pack_row_wins_over_an_existing_fallback_cache_row_without_overwriting_it() =
        runBlocking {
            val calendar = FakeCalendar()
            val api = successfulApi()
            val repository = newRepository(api, calendar)

            // First load is a pack miss, so the API result is cached.
            repository.getLiturgicalDay(date)
            assertEquals(1, api.readingsCalls)
            val cachedBefore = database.liturgicalDayCacheDao().getByDateWithReadings(date.toString())
            assertNotNull(cachedBefore)

            // The pack now supplies the date: it must win without touching the
            // network or replacing the fallback cache row.
            calendar.days[date] = LiturgicalDayInfo(
                date = date,
                season = "Ordinary Time",
                colour = LiturgicalColour.WHITE,
                rank = LiturgicalRank.SOLEMNITY,
                celebration = "The Assumption",
                readingsRefs = listOf(
                    LiturgicalReading(ReadingType.GOSPEL, "Luke 1:39-56")
                ),
                source = "goa-overlay",
                verified = true
            )
            val packed = repository.getLiturgicalDay(date) as LiturgicalDayResult.Success

            assertEquals("goa-overlay", packed.day.source)
            assertEquals(LiturgicalColour.WHITE, packed.day.colour)
            assertEquals(true, packed.day.verified)
            assertNull("pack rows are not reported as saved feed data", packed.cachedAt)
            assertEquals("the pack day made no API call", 1, api.readingsCalls)
            val cachedAfter = database.liturgicalDayCacheDao().getByDateWithReadings(date.toString())
            assertEquals(cachedBefore, cachedAfter)
        }
}
