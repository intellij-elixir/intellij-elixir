package org.elixir_lang.annotator.unicode_security

import com.google.gson.JsonParser
import org.elixir_lang.junit.logs.UnexpectedLogsRule
import org.elixir_lang.language_level.ElixirLanguageLevel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Rule
import org.junit.Test
import java.nio.file.Path
import kotlin.io.path.readLines
import kotlin.io.path.readText

class IdentifierTableTest {
    @get:Rule
    val unexpectedLogs = UnexpectedLogsRule()

    /** Adding a release to `.github/ci-versions.json` without rerunning `generate.exs` must fail here. */
    @Test
    fun `every declared release has a row`() {
        val beam = JsonParser.parseString(Path.of(".github", "ci-versions.json").readText())
            .asJsonObject["beam"].asJsonObject
        val declared = buildList {
            add(beam["baseline"])
            beam["additional"]?.asJsonArray?.let(::addAll)
        }
            .map { it.asJsonObject["elixir"].asString }
            .toSet()

        assertEquals(declared, RELEASES.map(Release::elixir).toSet())
    }

    /**
     * Each release's level classes a name's characters by the table of the Unicode version it was built with, and
     * checks a name only from the first release that restricts identifiers. `1.19.0-rc.0` was still built with 16.0.
     */
    @Test
    fun `each release reads the table of the Unicode version it was built with`() {
        val releases = RELEASES + listOf(Release("1.19.0-rc.0", "16.0", true), Release("1.19.0-rc.1", "17.0", true))

        assertEquals(
            releases.joinToString("\n") { "${it.elixir}: classes ${it.table}, checks ${if (it.restricted) it.table else "nothing"}" },
            releases.joinToString("\n") { release ->
                val level = ElixirLanguageLevel.of(release.elixir)
                "${release.elixir}: classes ${IdentifierTable.classesFor(level).name}, checks ${IdentifierTable.forLanguageLevel(level)?.name ?: "nothing"}"
            },
        )
    }

    @Test
    fun `a release newer than every declared one reads the newest table`() {
        assertSame(
            IdentifierTable.forLanguageLevel(ElixirLanguageLevel.of("1.20.4")),
            IdentifierTable.forLanguageLevel(ElixirLanguageLevel.of("1.21.0")),
        )
    }

    private data class Release(val elixir: String, val unicode: String, val restricted: Boolean) {
        val table = if (restricted) unicode else "$unicode-unrestricted"
    }

    private companion object {
        /** `releases.tsv`, which `generate.exs` writes: each declared release with the table it was checked against. */
        val RELEASES: List<Release> =
            Path.of("testData", "org", "elixir_lang", "annotator", "unicode_security", "releases.tsv")
                .readLines()
                .filter { it.isNotEmpty() && !it.startsWith("#") }
                .map { line ->
                    val (elixir, unicode, restriction) = line.split('\t')

                    Release(elixir, unicode, restriction == "restricted")
                }
    }
}
