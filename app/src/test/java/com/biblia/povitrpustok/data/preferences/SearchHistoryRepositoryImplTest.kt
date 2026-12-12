package com.biblia.povitrpustok.data.preferences

import android.content.Context
import android.content.SharedPreferences
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * S1-14: the SharedPreferences-backed search history.
 *
 * These exercise the persistence contract directly (no Room, no network):
 * newest-first order, ten-entry cap, case-insensitive de-duplication,
 * whitespace normalization, survival across repository instances (the
 * process-death acceptance), and a fail-open read of a damaged value.
 */
@RunWith(RobolectricTestRunner::class)
class SearchHistoryRepositoryImplTest {

    private lateinit var context: Context
    private lateinit var prefs: SharedPreferences

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        prefs = context.getSharedPreferences(
            SearchHistoryRepositoryImpl.FILE_NAME,
            Context.MODE_PRIVATE
        )
        prefs.edit().clear().commit()
    }

    @After
    fun tearDown() {
        prefs.edit().clear().commit()
    }

    private fun repository() = SearchHistoryRepositoryImpl(context)

    @Test
    fun records_most_recent_first_and_dedupes_ignoring_case() {
        val repository = repository()
        repository.record("  subhagi  ")
        repository.record("Dev")
        repository.record("SUBHAGI")

        assertEquals(listOf("SUBHAGI", "Dev"), repository.queries.value)
    }

    @Test
    fun caps_at_ten_and_drops_the_oldest() {
        val repository = repository()
        (1..12).forEach { repository.record("query $it") }

        assertEquals(10, repository.queries.value.size)
        assertEquals("query 12", repository.queries.value.first())
        assertEquals("query 3", repository.queries.value.last())
    }

    @Test
    fun history_survives_a_new_repository_instance() {
        val first = repository()
        first.record("sorvespor")
        first.record("  subhagi ")

        // A new instance is the process-death path: it reads only the prefs.
        assertEquals(listOf("subhagi", "sorvespor"), repository().queries.value)
    }

    @Test
    fun blank_queries_are_ignored() {
        val repository = repository()
        repository.record("")
        repository.record("   \t ")

        assertTrue(repository.queries.value.isEmpty())
    }

    @Test
    fun clear_removes_the_persisted_history() {
        val repository = repository()
        repository.record("dev")
        repository.clear()

        assertTrue(repository.queries.value.isEmpty())
        assertTrue(repository().queries.value.isEmpty())
    }

    @Test
    fun malformed_stored_json_reads_as_empty() {
        prefs.edit()
            .putString(SearchHistoryRepositoryImpl.KEY_QUERIES, "{not-json")
            .commit()

        assertTrue(repository().queries.value.isEmpty())
    }

    @Test
    fun stored_blanks_and_case_duplicates_are_sanitised_on_read() {
        prefs.edit()
            .putString(
                SearchHistoryRepositoryImpl.KEY_QUERIES,
                """["  dev  ","DEV","","subhagi"]"""
            )
            .commit()

        assertEquals(listOf("dev", "subhagi"), repository().queries.value)
    }
}
