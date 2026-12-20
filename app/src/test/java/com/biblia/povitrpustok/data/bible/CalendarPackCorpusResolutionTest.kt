package com.biblia.povitrpustok.data.bible

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.biblia.povitrpustok.core.database.AssetBibleDatabaseProvider
import com.biblia.povitrpustok.domain.model.ScriptureResolution
import com.biblia.povitrpustok.domain.repository.BibleRepository
import com.biblia.povitrpustok.domain.repository.ScriptureReferenceResolver
import com.biblia.povitrpustok.testutil.CorpusAvailabilityRule
import com.google.gson.JsonParser
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * 1.5 self-validation: every reading reference in the bundled 2027 calendar
 * pack must resolve against the real corpus through the same resolver the
 * Daily Reading screen uses.
 *
 * Skips cleanly under `-PskipCorpusTests` (no private corpus assets).
 */
@RunWith(RobolectricTestRunner::class)
class CalendarPackCorpusResolutionTest {

    @get:Rule
    val corpusAvailabilityRule = CorpusAvailabilityRule()

    private lateinit var provider: AssetBibleDatabaseProvider
    private lateinit var repository: BibleRepository
    private lateinit var resolver: ScriptureReferenceResolver

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        provider = AssetBibleDatabaseProvider(context)
        repository = BibleRepositoryImpl(provider)
        resolver = ScriptureReferenceResolverImpl(repository)
    }

    @After
    fun tearDown() {
        provider.close()
    }

    @Test
    fun every_bundled_pack_reading_reference_resolves_against_the_corpus() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val pack = context.assets.open("packs/goa-calendar-2027/calendar.json")
            .bufferedReader(Charsets.UTF_8)
            .use { JsonParser.parseReader(it).asJsonObject }

        val packDays = pack["days"].asJsonArray
        assertEquals("the 2027 pack covers 398 days", 398, packDays.size())
        var total = 0
        val failures = mutableListOf<String>()
        packDays.forEach { element ->
            val day = element.asJsonObject
            day["readings"].asJsonArray.forEach { readingElement ->
                val reading = readingElement.asJsonObject
                val reference = reading["reference"].asString
                total++
                val resolution = resolver.resolve(reference)
                if (resolution !is ScriptureResolution.Resolved) {
                    failures += "${day["date"].asString} | ${day["celebration"].asString} | " +
                        "${reading["type"].asString} | $reference | ${resolution.describe()}"
                }
            }
        }

        println("PACK RESOLUTION SWEEP: total=$total failures=${failures.size}")
        failures.forEach(::println)
        assertEquals("the 2027 pack carries all 1,287 reading references", 1287, total)
        assertTrue(
            "expected all $total pack references to resolve; failures=${failures.size}\n" +
                failures.take(20).joinToString("\n"),
            failures.isEmpty()
        )
    }

    private fun ScriptureResolution.describe(): String = when (this) {
        is ScriptureResolution.Resolved -> "Resolved"
        is ScriptureResolution.NotFound -> "NotFound(${reason})"
        is ScriptureResolution.Invalid -> "Invalid(${reason})"
        is ScriptureResolution.Ambiguous ->
            "Ambiguous(${bookId ?: "?"} ${chapterNumber ?: "?"}: ${candidates.size} chapters)"
        is ScriptureResolution.AmbiguousVerse ->
            "AmbiguousVerse($bookId $chapterNumber:${verseNumber}: ${candidates.size} verses)"
    }
}
