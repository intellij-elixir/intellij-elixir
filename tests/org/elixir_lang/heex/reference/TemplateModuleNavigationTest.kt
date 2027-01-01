package org.elixir_lang.heex.reference

import org.elixir_lang.code_insight.destinationLine
import org.elixir_lang.code_insight.gotoDeclarationTargetsAtCaret
import org.elixir_lang.code_insight.location
import org.elixir_lang.junit.read

/**
 * Where Go To Declaration lands from a module name, `__MODULE__`, and a function called on either, in a `~H`, a template
 * file and a `.ex`, with a top-level `Repo` beside `MyApp.Repo`.
 */
class TemplateModuleNavigationTest : TemplateModuleTestCase() {
    fun testCurrentModuleInTemplate() {
        val child = mapOf("lib/child.ex" to defining("MyAppWeb.PageLive.Child"))

        assertDestinations(
            "in a template" to answers(Place.TEMPLATE, "", "{__MOD<caret>ULE__}") to both("page_live.ex:1"),
            "in a ~H" to answers(Place.SIGIL, "", "{__MOD<caret>ULE__}") to both("page_live.ex:1"),
            "Child in a template" to answers(Place.TEMPLATE, "", "{__MODULE__.Chi<caret>ld.all()}", child) to both("child.ex:1"),
            "Child in a ~H" to answers(Place.SIGIL, "", "{__MODULE__.Chi<caret>ld.all()}", child) to both("child.ex:1"),
            "all in a template" to answers(Place.TEMPLATE, "", "{__MODULE__.Child.al<caret>l()}", child) to both("child.ex:2"),
            "all in a ~H" to answers(Place.SIGIL, "", "{__MODULE__.Child.al<caret>l()}", child) to both("child.ex:2"),
        )
    }

    fun testFunctionThroughAlias() {
        val cases = listOf("alias MyApp.Repo", "use MyAppWeb, :live_view\nalias MyApp.Repo").flatMap { head ->
            Place.entries.map { "`$head`, a call in ${it.shown}" to answers(it, head, "{Repo.al<caret>l()}") } +
                listOf(Place.TEMPLATE, Place.SOURCE).map {
                    "`$head`, `apply` in ${it.shown}" to answers(it, head, "{apply(Repo, :al<caret>l, [])}")
                }
        }

        assertDestinations(*cases.map { it to both("repo.ex:2") }.toTypedArray())
    }

    fun testFunctionThroughAliasInTemplate() {
        val block = "<%= if true do %><% alias MyApp.Repo %>"

        assertDestinations(
            *listOf(Place.SIGIL, Place.TEMPLATE).flatMap { place ->
                listOf(
                    "<% alias MyApp.Repo %>{Repo.al<caret>l()}" to "repo.ex:2",
                    "<% alias MyApp.Repo %><p><%= if true do %><%= Repo.al<caret>l() %><% end %></p>" to "repo.ex:2",
                    "<% alias MyApp.Repo, as: R %>{R.al<caret>l()}" to "repo.ex:2",
                    "$block<%= Repo.al<caret>l() %><% end %>" to "repo.ex:2",
                    "$block<% end %>{Repo.al<caret>l()}" to "top_repo.ex:2",
                ).map { (template, destination) ->
                    "`$template` in ${place.shown}" to answers(place, "", template) to both(destination)
                }
            }.toTypedArray()
        )
    }

    fun testFunctionOfCurrentModule() {
        assertDestinations(
            *Place.entries.map {
                "in ${it.shown}" to answers(it, "def f, do: 1", "{__MODULE__.<caret>f()}") to both("page_live.ex:2")
            }.toTypedArray()
        )
    }

    fun testFunctionWithNoAlias() {
        assertDestinations("in a .ex" to answers(Place.SOURCE, "", "{Repo.al<caret>l()}") to both("top_repo.ex:2"))
    }

    fun testFunctionWithNoSdk() {
        assertDestinations(
            *listOf(Place.TEMPLATE, Place.SIGIL).map {
                "in ${it.shown}" to answers(it, "", "{MyApp.Repo.al<caret>l()}", sdk = false) to both("repo.ex:2")
            }.toTypedArray()
        )
    }

    fun testNameOnlyAUseCouldBind() {
        val web = WEB.changed(WEB_EX) { it.replace("use Phoenix.LiveView", "alias MyApp.Repo") }
        val head = "use MyAppWeb, :live_view"
        val expected = listOf("repo.ex:2", "repo.ex:2 top_repo.ex:2")

        assertDestinations(
            "in a .ex" to answers(Place.SOURCE, head, "{Repo.al<caret>l()}", web) to expected,
            "in a template" to answers(Place.TEMPLATE, head, "{Repo.al<caret>l()}", web) to expected,
        )
    }

    fun testPrivateFunctionInTemplate() {
        val other = mapOf("lib/other.ex" to "defmodule Other do\n  defp helper, do: 2\n  def run, do: helper()\nend\n")

        assertDestinations(
            *listOf(Place.TEMPLATE, Place.SIGIL).map {
                "in ${it.shown}" to answers(it, "defp helper, do: 1", "{hel<caret>per()}", other) to both("page_live.ex:2")
            }.toTypedArray()
        )
    }

    fun testAliasInAnotherFunction() {
        val head = "def run do\n  alias MyApp.Repo\n  Repo.all()\nend"

        assertDestinations(
            "the name" to answers(Place.TEMPLATE, head, "{Re<caret>po.all()}") to both("top_repo.ex:1"),
        )
    }

    /**
     * A nested module's name stands for it from its `defmodule` to the end of the module around it, and in an example of
     * the documentation above it. A template file is compiled at the end of its module.
     */
    fun testNamesakeOfANestedModule() {
        val top = mapOf("lib/card.ex" to CARD.trimIndent() + "\n")
        val names = listOf(
            "<Ca<caret>rd.show />" to 1,
            "<Card.sh<caret>ow />" to 2,
            "{Ca<caret>rd.show(1)}" to 1,
            "{Card.sh<caret>ow(1)}" to 2,
        )
        val example = "@moduledoc \"\"\"\n    iex> Ca<caret>rd.show(1)\n\"\"\""

        assertDestinations(
            *names.flatMap { (template, line) ->
                listOf(
                    "`$template` above" to answers(Place.SIGIL, "", template, top, tail = CARD) to both("card.ex:$line"),
                    "`$template` below" to answers(Place.SIGIL, CARD.trimIndent(), template, top) to both("page_live.ex:${line + 1}"),
                    "`$template` below, in another" to answers(Place.SIGIL, ROW, template, top) to both("card.ex:$line"),
                    "`$template` in a template" to answers(Place.TEMPLATE, "", template, top, tail = CARD) to both("page_live.ex:${line + 3}"),
                    "`$template` in a template, in another" to answers(Place.TEMPLATE, ROW, template, top) to both("card.ex:$line"),
                )
            }.toTypedArray(),
            "a ~H in a template, in another" to
                answers(Place.TEMPLATE, ROW, "{~H\"<Card.sh<caret>ow />{Card.show(1)}\"}", top) to both("card.ex:2"),
            "a call of a ~H in a template, in another" to
                answers(Place.TEMPLATE, ROW, "{~H\"<Card.show />{Ca<caret>rd.show(1)}\"}", top) to both("card.ex:1"),
            "an example above" to answers(Place.SOURCE, example, "1", top, sdk = true, tail = CARD) to both("page_live.ex:6"),
        )
    }

    fun testFunctionInTemplateWithNoOwner() {
        fun unowned(template: String, topLevel: Boolean = true) =
            answers(Place.TEMPLATE, "alias MyApp.Repo\nalias MyApp.Badge", template, SECOND + BADGE, topLevel)

        assertDestinations(
            "all, with a top-level Repo" to unowned("{Repo.al<caret>l()}") to listOf("top_repo.ex:2", "repo.ex:2 top_repo.ex:2"),
            "all, with none" to unowned("{Repo.al<caret>l()}", topLevel = false) to listOf("", "repo.ex:2"),
            "all of a full name" to unowned("{MyApp.Repo.al<caret>l()}") to both("repo.ex:2"),
            "a name" to unowned("{Re<caret>po.all()}") to both("top_repo.ex:1"),
            "a full name" to unowned("{MyApp.Re<caret>po.all()}") to both("repo.ex:1"),
            "a tag's function" to unowned("<Badge.sh<caret>ow />") to listOf("page_live.html.heex:1", "badge.ex:2"),
            "a full tag's function" to unowned("<MyApp.Badge.sh<caret>ow />") to both("badge.ex:2"),
        )
    }

    /**
     * Where Go To Declaration lands at the caret in [template], written at [place] in `MyAppWeb.PageLive`, whose body
     * starts with [head], with "Run the expander" off, then on.
     */
    private fun answers(
        place: Place,
        head: String,
        template: String,
        others: Map<String, String> = emptyMap(),
        topLevel: Boolean = true,
        sdk: Boolean = place != Place.SOURCE,
        tail: String = "",
    ): List<String> {
        val body = head.lines().joinToString("\n") { "  $it" }
        val source = { code: String -> "defmodule MyAppWeb.PageLive do\n$body\n  def page(assigns), do: $code\n${tail}end\n" }
        val written = when (place) {
            Place.SIGIL -> mapOf(PAGE_EX to source("~H\"$template\""))
            Place.TEMPLATE -> mapOf(PAGE_EX to source("assigns"), "lib/page_live.html.heex" to "$template\n")
            Place.SOURCE -> mapOf(PAGE_EX to source(template.removeSurrounding("{", "}")))
        }
        val files = mapOf("lib/repo.ex" to defining("MyApp.Repo")) + WEB +
            (if (topLevel) mapOf("lib/top_repo.ex" to defining("Repo")) else emptyMap()) +
            written + others.mapValues { (path, text) -> if (path == PAGE_EX) written.getValue(path) + text else text }

        return offAndOn(files, sdk) {
            val targets = myFixture.gotoDeclarationTargetsAtCaret().orEmpty()

            read { targets.map { it.destinationLine().location }.sorted().joinToString(" ") }
        }
    }

    private fun assertDestinations(vararg cases: Pair<Pair<String, List<String>>, List<String>>) {
        fun shown(name: String, answers: List<String>) = "$name: off [${answers[0]}], on [${answers[1]}]"

        assertEquals(
            cases.joinToString("\n") { (case, expected) -> shown(case.first, expected) },
            cases.joinToString("\n") { (case, _) -> shown(case.first, case.second) }
        )
    }

    private fun both(destinations: String) = listOf(destinations, destinations)

    private enum class Place(val shown: String) {
        SIGIL("a ~H"),
        TEMPLATE("a template"),
        SOURCE("a .ex"),
    }

    private companion object {
        val BADGE = mapOf("lib/badge.ex" to "defmodule MyApp.Badge do\n  def show(assigns), do: assigns\nend\n")

        /** A module `Card` nested in another. */
        const val CARD = "  defmodule Card do\n    def show(assigns), do: assigns\n  end\n"

        /** [CARD] in a module of its own there. */
        const val ROW = "defmodule Row do\n${CARD}end"

        /** A second top-level module after the LiveView, so the template's module isn't found. */
        val SECOND = mapOf(PAGE_EX to "\ndefmodule MyAppWeb.Second do\nend\n")
    }
}
