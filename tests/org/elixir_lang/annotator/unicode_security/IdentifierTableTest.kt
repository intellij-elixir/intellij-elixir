package org.elixir_lang.annotator.unicode_security

import com.google.gson.JsonParser
import org.elixir_lang.junit.logs.UnexpectedLogsRule
import org.elixir_lang.language_level.ElixirLanguageLevel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Rule
import org.junit.Test
import java.nio.file.Path
import kotlin.io.path.listDirectoryEntries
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
                val table = IdentifierTable.classesFor(level)
                "${release.elixir}: classes ${table.name}, checks ${if (table.restricted) table.name else "nothing"}"
            },
        )
    }

    @Test
    fun `a release newer than every declared one reads the newest table`() {
        assertSame(
            IdentifierTable.classesFor(ElixirLanguageLevel.of("1.20.4")),
            IdentifierTable.classesFor(ElixirLanguageLevel.of("1.21.0")),
        )
    }

    /** The lexer reads the union, so it lexes every name some release accepts. */
    @Test
    fun `the union gives each code point every class any table gives it`() {
        val tables = TABLES.filter { it != "union" }
        val expected = IntArray(Character.MAX_CODE_POINT + 1)

        for (table in tables) {
            for ((first, last, classes) in rows(table)) {
                for (codePoint in first..last) expected[codePoint] = expected[codePoint] or classes
            }
        }

        val union = IdentifierTable.union
        val differing = (0..Character.MAX_CODE_POINT).filter { union.classesOf(it) != expected[it] }

        assertEquals(8, tables.size)
        assertEquals("code points whose union class differs", emptyList<String>(), differing.take(20).map { "U+%04X".format(it) })
        assertEquals(139_837, expected.count { it != 0 })
        assertEquals(2_190, rows("union").size)
        assertEquals(
            listOf(0x1885, 0x1886, 0x1CF2, 0x1CF3),
            (0..Character.MAX_CODE_POINT).filter { union.classesOf(it) == IdentifierTable.START or IdentifierTable.CONTINUE }
        )
    }

    /**
     * Which code points start only an atom asks about any release, so it reads the union's uppercase class. The JDK's
     * own Unicode version may be newer than every release's and name uppercase letters no release accepts.
     */
    @Test
    fun `among the code points any release accepts the union's uppercase class is the JDK's uppercase and titlecase letters`() {
        val accepted = (128..Character.MAX_CODE_POINT).filter { IdentifierTable.union.classesOf(it) != 0 }
        val jdk = accepted.filter {
            Character.getType(it).let { type -> type == Character.UPPERCASE_LETTER.toInt() || type == Character.TITLECASE_LETTER.toInt() }
        }

        assertEquals(jdk, accepted.filter { IdentifierTable.union.classesOf(it) and IdentifierTable.UPPER != 0 })
    }

    private data class Release(val elixir: String, val unicode: String, val restricted: Boolean) {
        val table = if (restricted) unicode else "$unicode-unrestricted"
    }

    private companion object {
        val DIRECTORY: Path = Path.of("resources", "org", "elixir_lang", "annotator", "unicode_security")

        /** Each `identifiers-<name>.tsv`'s name. */
        val TABLES: List<String> = DIRECTORY.listDirectoryEntries("identifiers-*.tsv")
            .map { it.fileName.toString().removePrefix("identifiers-").removeSuffix(".tsv") }
            .sorted()

        /** A table's rows as their first and last code points and class mask. */
        fun rows(table: String): List<Triple<Int, Int, Int>> =
            DIRECTORY.resolve("identifiers-$table.tsv")
                .readLines()
                .filter { it.isNotEmpty() && !it.startsWith("#") && !it.startsWith("scripts") }
                .map { line ->
                    val (first, last, classes) = line.split('\t')
                    val mask = classes.fold(0) { mask, letter ->
                        mask or when (letter) {
                            'u' -> IdentifierTable.UPPER
                            's' -> IdentifierTable.START
                            else -> IdentifierTable.CONTINUE
                        }
                    }

                    Triple(first.toInt(16), last.toInt(16), mask)
                }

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
