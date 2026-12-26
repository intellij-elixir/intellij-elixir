package org.elixir_lang.code_insight.completion

import org.elixir_lang.declaration.ExpanderSettingTestCase
import org.elixir_lang.declaration.enableExpander
import org.elixir_lang.declaration.enableHtmlInjection

/**
 * Where the expander has no inputs, in a file with no SDK and in a template's Elixir view, completion at an unqualified
 * name offers what the name index defines under the prefix typed, a private function only in the module the call is
 * in, as resolve finds a call's name there; after a qualifier it offers nothing, as no env says what the module
 * defines. With Run the expander off, the walk's offer stands.
 */
class NoInputsCompletionTest : ExpanderSettingTestCase() {
    fun testWithoutAnSdkTheWalkOffersTheModulesFunctions() =
        assertContainsElements(myFixture.shownLookupStrings("no_sdk.ex", UNQUALIFIED), "foo_bar", "foo_baz")

    fun testWithoutAnSdkAnUnqualifiedPrefixOffersTheIndexsNamesWithTheExpanderOn() {
        enableExpander(testRootDisposable)
        val offered = myFixture.shownLookupStrings("no_sdk.ex", UNQUALIFIED)

        assertContainsElements(offered, "foo_bar", "foo_baz")
        assertDoesntContain(offered, "foo_other")
    }

    fun testWithoutAnSdkAQualifiedPrefixOffersNothingWithTheExpanderOn() {
        enableExpander(testRootDisposable)

        assertEmpty(myFixture.shownLookupStrings("no_sdk.ex", QUALIFIED))
    }

    /** A prefix typed decomposed reads the index as Elixir reads it, composed, so `été_x` is offered at `e\u0301`. */
    fun testWithoutAnSdkADecomposedPrefixOffersTheIndexsComposedNameWithTheExpanderOn() {
        enableExpander(testRootDisposable)

        assertContainsElements(
            myFixture.shownLookupStrings(
                "no_sdk.ex",
                "defmodule M do\n  def \u00e9t\u00e9_x, do: 1\n  def go, do: e\u0301<caret>\nend\n",
            ),
            "\u00e9t\u00e9_x",
        )
    }

    fun testInATemplateTheWalkOffersKernel() = onTheWalk {
        assertContainsElements(
            myFixture.shownLookupStrings("view.html.eex", "<p><%= to_st<caret> %></p>\n"),
            "to_string",
        )
    }

    fun testInATemplateAnUnqualifiedPrefixOffersTheIndexsNamesWithTheExpanderOn() = withTheExpanderOn {
        myFixture.addFileToProject("helpers.ex", HELPERS)

        assertContainsElements(
            myFixture.shownLookupStrings("view.html.eex", "<p><%= format_<caret> %></p>\n"),
            "format_price",
        )
    }

    fun testInATemplateAQualifiedPrefixOffersNothingWithTheExpanderOn() = withTheExpanderOn {
        myFixture.addFileToProject("helpers.ex", HELPERS)

        assertEmpty(myFixture.shownLookupStrings("view.html.eex", "<p><%= Helpers.format_<caret> %></p>\n"))
    }

    /** `P3` defines `max/2` as Kernel does. */
    fun testInATemplateKernelsNamesKeepTheirRowsWithTheExpanderOn() = withTheExpanderOn {
        myFixture.addFileToProject("p3.ex", MAX)

        assertEquals(
            listOf("view.html.eex", "view.html.heex").joinToString("\n") { "$it $KERNEL_ROWS" },
            listOf("view.html.eex", "view.html.heex").joinToString("\n") { file ->
                "$file " + KERNEL_TYPED.flatMap { (typed, name) -> rows(file, "<p><%= $typed<caret> %></p>\n", name) }
            },
        )
    }

    fun testInASigilKernelsNamesKeepTheirRowsWithTheExpanderOn() = withTheExpanderOn {
        enableHtmlInjection(testRootDisposable)
        myFixture.addFileToProject("p3.ex", MAX)

        assertEquals(
            KERNEL_ROWS,
            KERNEL_TYPED.flatMapIndexed { index, (typed, name) ->
                rows(
                    "live$index.ex",
                    "defmodule L$index do\n  def render(assigns) do\n    ~H\"\"\"\n    <p><%= $typed<caret> %></p>\n" +
                        "    \"\"\"\n  end\nend\n",
                    name,
                )
            },
        )
    }

    fun testInATemplateANameSeveralModulesDefineIsOneRowWithTheExpanderOn() = withTheExpanderOn {
        several()

        assertEquals(listOf("zorbe"), rows("view.html.eex", "<p><%= zorb<caret> %></p>\n", "zorbe"))
    }

    fun testWithoutAnSdkANameSeveralModulesDefineIsOneRowWithTheExpanderOn() {
        enableExpander(testRootDisposable)
        several()

        assertEquals(listOf("zorbe"), rows("no_sdk.ex", "defmodule M do\n  def go, do: zorb<caret>\nend\n", "zorbe"))
    }

    /** An Elixir module named by an atom is called only through an `import` of it, as an Erlang one is. */
    fun testInATemplateAnAtomNamedModulesNamesAreOfferedOnlyWhereTheTemplateImportsIt() = withTheExpanderOn {
        myFixture.addFileToProject("atom.ex", "defmodule :zorb_atom do\n  def zorb_it(a), do: a\nend\n")

        assertDoesntContain(myFixture.shownLookupStrings("view.html.eex", "<p><%= zorb<caret> %></p>\n"), "zorb_it")
        assertEquals(
            listOf("zorb_it(a)"),
            rows("imports.html.eex", "<% import :zorb_atom %>\n<p><%= zorb<caret> %></p>\n", "zorb_it"),
        )
    }

    fun testInASigilAnAtomNamedModulesNamesAreOfferedWhereTheModuleAroundItImportsIt() = withTheExpanderOn {
        enableHtmlInjection(testRootDisposable)
        myFixture.addFileToProject("atom.ex", "defmodule :zorb_atom do\n  def zorb_it(a), do: a\nend\n")
        fun sigil(module: String, import: String) =
            "defmodule $module do\n  $import\n\n  def render(assigns) do\n    ~H\"\"\"\n    <p><%= zorb<caret> %></p>\n" +
                "    \"\"\"\n  end\nend\n"

        assertDoesntContain(myFixture.shownLookupStrings("plain.ex", sigil("Plain", "")), "zorb_it")
        assertEquals(
            listOf("zorb_it(a)"),
            rows("imports.ex", sigil("Imports", "import :zorb_atom"), "zorb_it"),
        )
    }

    fun testInATemplateFileAnAtomNamedModulesNamesAreOfferedWhereItsModuleImportsIt() = withTheExpanderOn {
        myFixture.addFileToProject("atom.ex", "defmodule :zorb_atom do\n  def zorb_it(a), do: a\nend\n")
        myFixture.addFileToProject("zorb_live.ex", "defmodule ZorbLive do\n  import :zorb_atom\nend\n")

        assertEquals(listOf("zorb_it(a)"), rows("zorb_live.html.heex", "<p><%= zorb<caret> %></p>\n", "zorb_it"))
    }

    /** A documentation example isn't compiled in the module around it, so that module's `import` doesn't reach it. */
    fun testInADocumentationExampleTheModuleAroundItsImportsOfferNothing() = withTheExpanderOn {
        myFixture.addFileToProject("atom.ex", "defmodule :zorb_atom do\n  def zorb_it(a), do: a\nend\n")
        val text = "defmodule Docs do\n  import :zorb_atom\n\n  @doc \"\"\"\n      iex> zorb<caret>\n  \"\"\"\n" +
            "  def go, do: :ok\nend\n"

        assertDoesntContain(myFixture.shownLookupStrings("docs.ex", text), "zorb_it")
    }

    fun testInAHeexFileItsModulesOwnFunctionsKeepTheirRowsWithTheExpanderOn() = withTheExpanderOn {
        ownAndOthers()
        myFixture.addFileToProject("zorb_live.ex", OWN.format("ZorbLive"))
        myFixture.configureByText("zorb_live.html.heex", "<p><%= zorb<caret> %></p>\n")

        assertEquals(
            listOf(
                "zorb_own(assigns) (/src/zorb_live.ex defmodule ZorbLive)",
                "zorb_secret(assigns) (/src/zorb_live.ex defmodule ZorbLive)",
                "zorb_aaa(a) (/src/other1.ex defmodule Other1)",
            ),
            zorbRows(),
        )
    }

    fun testInAnEexFileItsModulesOwnFunctionsKeepTheirRowsWithTheExpanderOn() = withTheExpanderOn {
        ownAndOthers()
        myFixture.addFileToProject("views/zorb_view.ex", OWN.format("ZorbView"))
        val template = myFixture.addFileToProject("templates/zorb/show.html.eex", "<p><%= zorb<caret> %></p>\n")
        myFixture.configureFromExistingVirtualFile(template.virtualFile)

        assertEquals(
            listOf(
                "zorb_own(assigns) (/src/views/zorb_view.ex defmodule ZorbView)",
                "zorb_secret(assigns) (/src/views/zorb_view.ex defmodule ZorbView)",
                "zorb_aaa(a) (/src/other1.ex defmodule Other1)",
            ),
            zorbRows(),
        )
    }

    fun testInATemplateFileAnImportIsReadThroughItsModulesAliases() = withTheExpanderOn {
        myFixture.addFileToProject("atom.ex", "defmodule :zorb_atom do\n  def zorb_it(a), do: a\nend\n")
        myFixture.addFileToProject("zorb_live.ex", "defmodule ZorbLive do\n  alias :zorb_atom, as: Zorbs\nend\n")

        assertEquals(
            listOf("zorb_it(a)"),
            rows("zorb_live.html.heex", "<% import Zorbs %>\n<p><%= zorb<caret> %></p>\n", "zorb_it"),
        )
    }

    private fun ownAndOthers() {
        myFixture.addFileToProject(
            "other1.ex",
            "defmodule Other1 do\n  def zorb_aaa(a), do: a\n  def zorb_own(a), do: a\n  def zorb_secret(a), do: a\nend\n",
        )
        myFixture.addFileToProject(
            "other2.ex",
            "defmodule Other2 do\n  def zorb_own(a), do: a\n  def zorb_secret(a), do: a\nend\n",
        )
    }

    /** The lookup's rows of names starting `zorb`, as drawn, in its order. */
    private fun zorbRows(): List<String> =
        myFixture.shownLookup().items.filter { it.lookupString.startsWith("zorb") }.map {
            val presentation = shownPresentation(it)

            presentation.itemText + presentation.tailText.orEmpty()
        }

    private fun several() = (1..2).forEach {
        myFixture.addFileToProject("p$it.ex", "defmodule P$it do\n  def zorbe(a), do: a\n  def zorbing(a), do: a\nend\n")
    }

    /** Each row of [name], as it is drawn without where it is defined. */
    private fun rows(fileName: String, text: String, name: String): List<String> {
        myFixture.configureByText(fileName, text)
        // A lookup left open by the file before would answer for this one.
        myFixture.lookup?.hideLookup(true)

        return myFixture.shownLookup().items.filter { it.lookupString == name }.map {
            shownPresentation(it).itemText + parameterTail(it)
        }
    }

    private companion object {
        const val MAX = "defmodule P3 do\n  def max(one, two), do: {one, two}\nend\n"
        val KERNEL_TYPED = listOf("to_str" to "to_string", "ma" to "max", "quo" to "quote")
        val KERNEL_ROWS = listOf("to_string(term)", "max(first, second)", "quote(opts, block)")
        const val MODULES = "defmodule M do\n  def foo_bar, do: 1\n  defp foo_baz, do: 2\n  def go, do: %s\nend\n\n" +
            "defmodule N do\n  def foo_n, do: 3\n  defp foo_other, do: 4\nend\n"
        val UNQUALIFIED = MODULES.format("foo_<caret>")
        val QUALIFIED = MODULES.format("N.foo_<caret>")
        const val HELPERS = "defmodule Helpers do\n  def format_price(x), do: x\nend\n"
        const val OWN = "defmodule %s do\n  def zorb_own(assigns), do: assigns\n" +
            "  defp zorb_secret(assigns), do: assigns\nend\n"
    }
}
