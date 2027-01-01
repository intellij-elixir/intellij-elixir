package org.elixir_lang.heex.completion

import com.intellij.codeInsight.lookup.LookupManager
import com.intellij.psi.impl.source.tree.injected.InjectedLanguageEditorUtil
import com.intellij.testFramework.IndexingTestUtil
import org.elixir_lang.beam.BeamLibraryFixture
import org.elixir_lang.code_insight.completion.chooseItem
import org.elixir_lang.heex.HeexShopTestCase

/**
 * After `<.` and `<Layouts.` completion offers the components the template could call there, and nothing else, in a `~H`
 * and in a template file.
 */
class HeexComponentCompletionTest : HeexShopTestCase() {
    fun testNamesWithTheExpanderOff() = assertOffered(false)

    fun testNamesWithTheExpanderOn() = assertOffered(true)

    private fun assertOffered(on: Boolean) {
        val offered = answers(on, *NAMES) { names() } ?: return
        // The function a `~H` is in is one the template can call; with the setting on, once a letter of it is typed.
        val own = if (on) ": $LOCAL" else " ~H: ${(LOCAL.split(" ") + "page").sorted().joinToString(" ")}\n%s file: $LOCAL"

        assertEquals(
            (listOf("local", "before a space", "in a component").map { it + own.replace("%s", it) } + listOf(
                "of an alias: ${if (on) "app flash_group root theme_toggle" else "app flash_group theme_toggle"}",
                "of a full name: bare card passed told",
                "an end tag: .button",
                "of an alias the template writes: ${if (on) "none" else "bare card passed told"}",
            )).joinToString("\n"),
            offered,
        )
    }

    /** A function a macro makes from a template is found with the setting on alone. */
    fun testNamesMadeFromTemplates() {
        for (on in listOf(false, true)) {
            val offered = answers(on, Row("local", "<.<caret>", EMBEDS)) {
                shown().filter { it == "form_part" || it == "panel" }.sorted().joinToString(" ").ifEmpty { "none" }
            } ?: return

            assertEquals("expander on: $on", if (on) "local: form_part panel" else "local: none", offered)
        }
    }

    /** Of a library that is there only as `.beam`s its components are offered, and nothing else of it. */
    fun testNamesOfACompiledModule() {
        shop(false) ?: return
        val compiled = demoRoot().findFileByRelativePath("_build/dev/lib/phoenix_live_view/ebin")!!
        BeamLibraryFixture.removeLibrary(project, module, "dep-phoenix_live_view")
        BeamLibraryFixture.addLibrary(project, module, "dep-phoenix_live_view", listOf(compiled))
        IndexingTestUtil.waitUntilIndexesAreReady(project)

        for (on in listOf(false, true)) {
            val offered = answers(on, Row("of a library", "<Phoenix.Component.<caret>")) {
                shown().filter { it in setOf("assign", "form", "link", "live_component", "to_form") }.sorted().joinToString(" ").ifEmpty { "none" }
            } ?: return

            assertEquals("expander on: $on", "of a library: form link live_component", offered)
        }
    }

    /** After a stop nothing is offered until a letter is typed: the name index answers then, with components only. */
    fun testNamesAfterAStop() {
        val offered = answers(
            true,
            Row("no letter", "<.<caret>", STOP + OWN),
            Row("own", "<.ow<caret>", STOP + OWN),
            Row("a library's", "<.lin<caret>", STOP + OWN),
            Row("another module's", "<.tol<caret>", STOP + OWN),
            Row("another module's beside the module's of two arguments", "<.tol<caret>", "  def told(a, b), do: {a, b}\n$STOP"),
            Row("another module's beside an import of two arguments", "<.hel<caret>", "  import Shop.Cards, only: [helper: 2]\n$STOP"),
        ) { names() } ?: return

        assertEquals(
            "no letter: none\nown: own\na library's: link\nanother module's: told\n" +
                "another module's beside the module's of two arguments: told\nanother module's beside an import of two arguments: helper",
            offered,
        )
    }

    /** A name is offered where one of its functions is a component, by any of its clauses. */
    fun testNamesOfSeveralFunctionsAndClauses() {
        shop(false) ?: return
        demoFile("lib/shop/shapes.ex", "defmodule Shop.Shapes do\n${SHAPES}end\n")

        for (on in listOf(false, true)) {
            val offered = answers(
                on,
                Row("local", "<.<caret>", SHAPES),
                Row("of a module", "<Shop.Shapes.<caret>"),
                Row("of a module from Elixir", "<Elixir.Shop.Shapes.<caret>"),
            ) { shown().filter { it in SHAPE_NAMES }.sorted().joinToString(" ") }

            assertEquals(
                "expander on: $on",
                "local: later status\nof a module: later status\nof a module from Elixir: later status",
                offered,
            )
        }
    }

    /** `EEx.function_from_string` and `function_from_file` name the parameters of the function they make; `embed_template`'s is `assigns`. */
    fun testNamesOfFunctionsMadeOfText() {
        shop(false) ?: return
        demoFile("lib/from.html.eex", "<p></p>")
        for (on in listOf(false, true)) {
            val offered = answers(on, Row("local", "<.<caret>", FROM)) {
                shown().filter { it.startsWith("from_") }.sorted().joinToString(" ").ifEmpty { "none" }
            } ?: return

            assertEquals("expander on: $on", "local: from_file from_made_template from_text", offered)
        }
    }

    /** After `<` HTML's tags are offered, and each component once. */
    fun testAfterALessThan() {
        for (on in listOf(false, true)) {
            val offered = answers(on, Row("tag", "hey <<caret>")) {
                val names = shown()
                val components = names.filter { it.startsWith(".") && it != ".page" }.sorted().joinToString(" ") { it.drop(1) }

                "${"div" in names}, $components"
            } ?: return

            assertEquals("expander on: $on", "tag: true, $LOCAL", offered)
        }
    }

    /** Each name offered, inserted. */
    fun testInsertedNames() {
        for (on in listOf(false, true)) {
            shop(on) ?: return
            for ((shape, all) in listOf("<.<caret>" to LOCAL, "<Layouts.<caret>" to "app flash_group theme_toggle", "<Shop.Cards.<caret>" to "bare card passed told")) {
                for (host in Host.entries) {
                    opened(Row("", shape), host)
                    val written = shape.removeSuffix("<caret>")
                    val inserted = all.split(" ").map { name ->
                        myFixture.chooseItem(null, name)
                        line().also { replaceTyped(it, written) }
                    }

                    assertEquals("expander on: $on, $host", all.split(" ").map { "$written$it<caret>" }, inserted)
                }
            }
        }
    }

    /** The rest of a tag stays as it is when its name is completed. */
    fun testANameBeforeAttributes() {
        for (on in listOf(false, true)) {
            val inserted = answers(on, Row("tag", "<.butt<caret> variant=\"x\" />")) {
                myFixture.chooseItem(null, "button")
                line()
            } ?: return

            assertEquals("expander on: $on", "tag: <.button<caret> variant=\"x\" />", inserted)
        }
    }

    private fun names(): String = shown().sorted().joinToString(" ").ifEmpty { "none" }

    /** The line the caret is on, with it. */
    private fun line(): String {
        val editor = InjectedLanguageEditorUtil.getTopLevelEditor(myFixture.editor)
        val offset = editor.caretModel.offset

        return editor.document.text.let { it.substring(0, offset) + "<caret>" + it.substring(offset) }
            .lines().first { "<caret>" in it }.trim()
    }

    /** Puts [written] back in the place of the name [line] ends with. */
    private fun replaceTyped(line: String, written: String) {
        repeat(line.removeSuffix("<caret>").length - written.length) { myFixture.type('\b') }
        LookupManager.hideActiveLookup(project)
    }

    private companion object {
        /** The demo's core components, `Phoenix.Component`'s, and the module's own. */
        const val LOCAL = "async_result button dflt dynamic_tag flash focus_wrap form header icon input " +
            "inputs_for intersperse link list live_component live_file_input live_img_preview live_title own portal table"

        val SHAPE_NAMES = setOf("status", "later", "never")
        const val SHAPES = "  def status(a, b), do: {a, b}\n  def status(assigns), do: assigns\n" +
            "  def later(%{a: 1}), do: 1\n  def later(assigns), do: assigns\n  def never(%{a: 1}), do: 1\n  def never(b), do: b\n"

        const val FROM = "  require EEx\n  EEx.function_from_string(:def, :from_text, \"<p></p>\", [:assigns])\n" +
            "  EEx.function_from_file(:def, :from_file, \"lib/from.html.eex\", [:assigns])\n" +
            "  EEx.function_from_string(:def, :from_other, \"<p></p>\", [:value])\n" +
            "  import Mix.Generator\n  embed_template(:from_made, \"<p></p>\")\n  embed_text(:from_plain, \"<p></p>\")\n"

        val NAMES = arrayOf(
            Row("local", "<.<caret>"),
            Row("before a space", "<.<caret> />"),
            Row("in a component", "<.table id=\"a\" rows={[]}>\n  <.<caret>\n</.table>"),
            Row("of an alias", "<Layouts.<caret>"),
            Row("of a full name", "<Shop.Cards.<caret>"),
            Row("an end tag", "<.button>x</.<caret>"),
            Row("of an alias the template writes", "<% alias Shop.Cards %><Cards.<caret>"),
        )
    }
}
