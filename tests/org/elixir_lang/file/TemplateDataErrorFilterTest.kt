package org.elixir_lang.file

import com.intellij.lang.annotation.HighlightSeverity
import org.elixir_lang.PlatformTestCase

/** An error the CSS around a template value raises is no error of the template's. */
class TemplateDataErrorFilterTest : PlatformTestCase() {
    fun testBesideAValue() {
        val heex = listOf("<p style={@y}>x</p>")
        val both = listOf("<style>.a { width: <%= @w %>%; }</style>", "<style>:root { <%= @a %> }</style>")
        val eex = listOf("<p style=\"<%= @y %>\">x</p>", "<p style=\"width: <%= @w %>%\">x</p>")

        assertNoErrors(rows("html.heex", heex + both) + rows("html.eex", both + eex))
    }

    fun testAComponentsStyle() = assertNoErrors(
        rows(
            "html.heex",
            listOf(
                "<.b style=\"danger\">x</.b>",
                "<Foo.b style=\"danger\">x</Foo.b>",
                "<.table><:col style=\"danger\">x</:col></.table>"
            )
        )
    )

    fun testAMistakeStaysAnError() {
        val sources = listOf(
            "<style>.a { width }</style>",
            "<p style=\"color\">x</p>",
            "<style>.a { width } .b { height: <%= @h %>px; }</style>"
        )
        val failures = (rows("html.heex", sources) + rows("html.eex", sources)).mapIndexedNotNull { index, row ->
            "$row shows no error".takeIf { errorOffsets(index, row).isEmpty() }
        }

        assertEmpty(failures.joinToString("\n"), failures)
    }

    fun testTheFirstOfTwoMistakes() {
        val source = "<style>.a { width } .b { color }</style>"
        val first = source.indexOf("width")..source.indexOf('}')
        val failures = listOf("html.heex", "html.eex").mapIndexedNotNull { index, extension ->
            val offsets = errorOffsets(index, extension to source)

            "$extension: errors at $offsets, none in $first".takeIf { offsets.none { it in first } }
        }

        assertEmpty(failures.joinToString("\n"), failures)
    }

    private fun rows(extension: String, sources: List<String>) = sources.map { extension to it }

    private fun assertNoErrors(rows: List<Pair<String, String>>) {
        val failures = rows.mapIndexedNotNull { index, row ->
            myFixture.configureByText("n$index.${row.first}", row.second)
            val errors = myFixture.doHighlighting(HighlightSeverity.ERROR).map { it.description }

            "$row shows $errors".takeIf { errors.isNotEmpty() }
        }

        assertEmpty(failures.joinToString("\n"), failures)
    }

    private fun errorOffsets(index: Int, row: Pair<String, String>): List<Int> {
        myFixture.configureByText("e$index.${row.first}", row.second)

        return myFixture.doHighlighting(HighlightSeverity.ERROR).map { it.startOffset }
    }
}
