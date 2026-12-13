package com.biblia.povitrpustok.feature.search

import com.biblia.povitrpustok.core.database.ScanQueryMatcher
import com.biblia.povitrpustok.data.bible.SnippetBuilder
import com.google.gson.JsonParser
import java.nio.charset.StandardCharsets
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * S1-15: the golden query fixture is the single source of truth for the
 * documented Romi normalization. Every case flows through the real parser and
 * then the no-FTS5 scan matcher (the fallback path); matching cases must also
 * be locatable by the snippet builder, so a result never loses its window.
 */
class RomiGoldenQueryFixtureTest {

    private val parser = BibleSearchQueryParser()

    @Test
    fun golden_cases_flow_through_the_parser_and_scan_fallback() {
        val cases = loadCases()
        assertTrue("the fixture must stay populated", cases.size >= 20)
        for (case in cases) {
            val expression = parser.parse(case.query)
            if (case.matches) {
                assertNotNull("'${case.query}' must produce an expression (${case.note})", expression)
                assertTrue(
                    "query '${case.query}' must match '${case.text}' (${case.note})",
                    ScanQueryMatcher.matches(case.text, expression!!)
                )
            } else if (expression != null) {
                assertFalse(
                    "query '${case.query}' must not match '${case.text}' (${case.note})",
                    ScanQueryMatcher.matches(case.text, expression)
                )
            }
        }
    }

    @Test
    fun every_matching_golden_case_locates_a_snippet_window() {
        for (case in loadCases().filter { it.matches }) {
            val expression = parser.parse(case.query) ?: continue
            val terms = SnippetBuilder.termsFrom(expression)
            assertNotNull(
                "snippet locator must find a term of '${case.query}' in '${case.text}'",
                SnippetBuilder.findFirstMatch(case.text, terms)
            )
            assertTrue(SnippetBuilder.build(case.text, expression).isNotBlank())
        }
    }

    private fun loadCases(): List<GoldenCase> {
        val stream = javaClass.getResourceAsStream(FIXTURE)
            ?: error("missing test resource $FIXTURE")
        val root = stream.bufferedReader(StandardCharsets.UTF_8).use {
            JsonParser.parseReader(it).asJsonObject
        }
        return root.getAsJsonArray("cases").map { element ->
            val obj = element.asJsonObject
            GoldenCase(
                text = obj.get("text").asString,
                query = obj.get("query").asString,
                matches = obj.get("matches").asBoolean,
                note = obj.get("note")?.asString.orEmpty()
            )
        }
    }

    private data class GoldenCase(
        val text: String,
        val query: String,
        val matches: Boolean,
        val note: String
    )

    private companion object {
        const val FIXTURE = "/search/romi-golden-queries.json"
    }
}
