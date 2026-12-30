package org.elixir_lang.code_insight

import com.intellij.codeInsight.completion.CompletionType
import org.elixir_lang.code_insight.completion.shownLookup
import org.elixir_lang.code_insight.completion.shownPresentation
import org.elixir_lang.declaration.ExpanderSettingTestCase
import org.elixir_lang.documentation.CompiledBuild
import org.elixir_lang.documentation.PLACED_LIB
import org.elixir_lang.documentation.UNQUOTED_NAME_MACRO_LIB
import org.elixir_lang.documentation.addCompiledLibrary
import org.elixir_lang.documentation.unquotedNameMacroCaller

/**
 * A head a macro's output placed, with nothing written declaring it, has the names Elixir stored for it, none of the macro's.
 * `use Application` defines `stop/1` at `def stop(_state)`, which names its parameter `state`.
 */
class PlacedHeadCompletionTest : ExpanderSettingTestCase() {
    fun testAHeadAMacroPlacedRendersItsOwnNamesWithTheExpanderOn() = withTheExpanderOn {
        assertEquals("(state)", shownPresentation(completed(STOP, "stop")).tailText)
    }

    fun testAHeadAMacroPlacedIsInsertedWithItsOwnNamesWithTheExpanderOn() = withTheExpanderOn {
        val document = inserted(STOP, "stop")

        assertTrue("Expected `stop(state)`, got: $document", "stop(state)" in document)
    }

    /**
     * A head a compiled macro places in the module that uses it is shown at the arity its quote writes, not at the arity
     * of the export of that name in the macro's `.beam`.
     */
    fun testAHeadACompiledMacroPlacedRendersItsOwnArityWithTheExpanderOn() = withTheExpanderOn {
        myFixture.addCompiledLibrary(PLACED_LIB, CompiledBuild("CompiledPlacedCompletion"))
        val f = completed("defmodule Placed do\n  use CompiledPlacedCompletion\n\n  def calls(y), do: f<caret>\nend\n", "f")

        assertEquals("(x)", shownPresentation(f).tailText)
    }

    /**
     * A head a compiled macro places at its own clause, whose name the decompiler unquotes, is not that clause's: `g/1`
     * renders its own `x`, not the parameter of the macro's clause, `n`.
     */
    fun testAHeadPlacedAtACompiledMacroWhoseNameIsUnquotedRendersItsOwnNamesWithTheExpanderOn() =
        withTheExpanderOn {
            myFixture.addCompiledLibrary(UNQUOTED_NAME_MACRO_LIB, CompiledBuild("CompiledUnquotedNameCompletion"))
            val g = completed(unquotedNameMacroCaller("CompiledUnquotedNameCompletion", "build g", "g<caret>", "1"), "g")

            assertEquals("(x)", shownPresentation(g).tailText)
        }

    /** A `def unquote(name)(x)` a macro's quote writes is shown with the parameters its quote writes. */
    fun testADefAQuoteWritesWithOnlyItsNameUnquotedRendersItsParametersWithTheExpanderOn() =
        withTheExpanderOn {
            myFixture.addFileToProject("gen.ex", GEN)
            assertEquals("(x)", shownPresentation(completed(NAMED, "hello")).tailText)
        }

    fun testADefAQuoteWritesWithOnlyItsNameUnquotedIsInsertedWithItsParametersWithTheExpanderOn() =
        withTheExpanderOn {
            myFixture.addFileToProject("gen.ex", GEN)
            assertInserted("hello(x)", NAMED)
        }

    /**
     * The macro and its call are in the file completed in, which completion expands as a copy with no file of its own:
     * a head the macro's quote writes keeps its parameters, whether the call that generates it is written above the
     * use or below it.
     */
    fun testADefAQuoteWritesInTheCompletedFileAboveItsUseIsInsertedWithItsParametersWithTheExpanderOn() =
        withTheExpanderOn {
            assertInserted("hello(x)", GEN + "\n\n" + NAMED)
        }

    fun testADefAQuoteWritesInTheCompletedFileBelowItsUseIsInsertedWithItsParametersWithTheExpanderOn() =
        withTheExpanderOn {
            assertInserted("hello(x)", GEN + "\n\n" + NAMED_BELOW)
        }

    fun testADefAQuoteWritesInTheCompletedFileAboveItsUseRendersItsParametersWithTheExpanderOn() =
        withTheExpanderOn {
            assertEquals("(x)", shownPresentation(completed(GEN + "\n\n" + NAMED, "hello")).tailText)
        }

    /** A default is legal only in a definition's head, so the call is inserted without it. */
    fun testAnUnquoteFragmentsDefWithADefaultIsInsertedWithoutItWithTheExpanderOn() =
        withTheExpanderOn {
            assertInserted("hello(a, b)", FRAGMENT.replace("CALLER", "def calls, do: hel<caret>"))
        }

    /** An `import` of the arity a default adds brings in the function, whose parameters at that arity are inserted. */
    fun testAnImportedArityAFragmentsDefaultAddsIsInsertedWithItsParametersWithTheExpanderOn() =
        withTheExpanderOn {
            assertInserted(
                "hello(a)",
                FRAGMENT.replace("CALLER", "") + "\n\ndefmodule Importing do\n  import Fragment, only: [hello: 1]\n\n  def calls, do: hel<caret>\nend\n"
            )
        }

    /**
     * An `import` of the arity a default adds, where a later clause than the first declares that default, inserts the
     * parameters the call at that arity fills.
     */
    fun testAnImportedArityAFragmentsLaterClausesDefaultAddsIsInsertedWithItsParametersWithTheExpanderOn() =
        withTheExpanderOn {
            assertInserted(
                "hello(a)",
                "$LATER_DEFAULT_FRAGMENT\n\ndefmodule Importing do\n  import Fragment, only: [hello: 1]\n\n  def calls, do: hel<caret>\nend\n"
            )
        }

    /**
     * An unquote fragment's head with a default declares `f/1` and `f/2`; replacing `f/2` leaves `f/1`, which is shown
     * with the default, as the same head written without `unquote` is, not by the stub. The override is the same
     * function, so it shows the signature Quick Documentation titles it with, the default's.
     */
    fun testAnUnquoteFragmentsDefaultHeadWhoseFullArityIsOverriddenRendersTheDefaultWithTheExpanderOn() =
        withTheExpanderOn {
            myFixture.configureByText(
                "placed.ex",
                """
                defmodule Overridden do
                  for name <- [:f] do
                    def unquote(name)(a, b \\ 1), do: {a, b}
                  end

                  defoverridable f: 2

                  def f(a, b), do: {b, a}

                  def run(y), do: f<caret>
                end
                """.trimIndent()
            )
            myFixture.complete(CompletionType.BASIC, 1)

            assertEquals(
                listOf("(a, b \\\\ 1)", "(a, b \\\\ 1) (placed.ex defmodule Overridden)"),
                myFixture.lookupElements.orEmpty()
                    .map { shownPresentation(it) }
                    .filter { it.itemText == "f" }
                    .map { it.tailText }
                    .sortedBy { it.orEmpty() }
            )
        }

    /**
     * As above, for a head whose default's value is unquoted: its parameters are the stub's, which mark no default, so an
     * `import` of `f/1` inserts the stub at that arity, not at the function's full arity.
     */
    fun testAnImportedArityOfAnUnquoteFragmentsHeadWithAnUnquotedDefaultIsInsertedAtThatArityWithTheExpanderOn() =
        withTheExpanderOn {
            val document = inserted(
                """
                defmodule Overridden do
                  for {name, default} <- [f: 1] do
                    def unquote(name)(a, b \\ unquote(default)), do: {a, b}
                  end

                  defoverridable f: 2

                  def f(a, b), do: {b, a}
                end

                defmodule Importing do
                  import Overridden, only: [f: 1]

                  def calls, do: f<caret>
                end
                """.trimIndent(),
                "f"
            )
            val call = document.substringAfterLast("def calls")

            assertTrue("Expected `f(arg1)`, got: $document", "f(arg1)" in call)
            assertFalse("Expected one argument, got: $document", "arg2" in call)
        }

    /** Elixir names the module a `quote` writes under the one its `use` injects it into. */
    fun testAFunctionOfAModuleAQuoteWritesIsInsertedWithItsParametersWithTheExpanderOn() = withTheExpanderOn {
        assertEquals("def calls, do: A.Inner.f(value)", lineInserted(quotedInner("Inner", "A.Inner.<caret>"), "f"))
    }

    fun testAFunctionOfAModuleAQuoteWritesInFullIsInsertedWithItsParametersWithTheExpanderOn() = withTheExpanderOn {
        assertEquals("def calls, do: A.Inner.f(value)", lineInserted(quotedInner("Elixir.A.Inner", "A.Inner.<caret>"), "f"))
    }

    fun testAFunctionOfAModuleAQuoteWritesIsInsertedInItWithItsParametersWithTheExpanderOn() = withTheExpanderOn {
        myFixture.configureByText("placed.ex", quotedInner("Inner", "A.Inner.f(1)", "\n\n      def g(x), do: __MODULE__.f<caret>"))

        assertNull("the one name offered is inserted", myFixture.completeBasic())
        assertEquals("def g(x), do: __MODULE__.f(value)", myFixture.file.text.lines().map(String::trim).last { it.startsWith("def g") })
    }

    /** `Outer.Inner`'s function is the one its own `use` injects, whether or not `Outer` has one of its name. */
    fun testAFunctionInjectedIntoAModuleAQuoteWritesIsInsertedWithItsOwnParametersWithTheExpanderOn() = withTheExpanderOn {
        for (own in listOf("", "\n\n  def greet(own), do: own")) {
            val text = """
                defmodule Greets do
                  defmacro __using__(_) do
                    quote do
                      def greet(greeted), do: greeted
                    end
                  end
                end

                defmodule Hooks do
                  defmacro __using__(_) do
                    quote do
                      defmodule Inner do
                        use Greets
                      end
                    end
                  end
                end

                defmodule Outer do
                  use Hooks
                end

                defmodule Caller do
                  def calls, do: Outer.Inner.gree<caret>
                end
            """.trimIndent().replace("  use Hooks", "  use Hooks$own")

            assertEquals("Outer has$own", "def calls, do: Outer.Inner.greet(greeted)", lineInserted(text, "greet"))
        }
    }

    /** `A` uses `U`, whose `quote` writes `defmodule [module]` with `f(value)` and [more]; `Caller.calls/0` is [call]. */
    private fun quotedInner(module: String, call: String, more: String = ""): String =
        "defmodule U do\n  defmacro __using__(_) do\n    quote do\n      defmodule $module do\n        def f(value), do: value$more\n      end\n    end\n  end\nend\n\n" +
            "defmodule A do\n  use U\nend\n\ndefmodule Caller do\n  def calls, do: $call\nend"

    /** The `def calls` line of [text] once [name] is inserted at its caret. */
    private fun lineInserted(text: String, name: String): String =
        inserted(text, name).lines().map(String::trim).last { it.startsWith("def calls") }

    private fun assertInserted(inserted: String, text: String) {
        val document = inserted(text, "hello")

        assertTrue("Expected `$inserted`, got: $document", inserted in document)
        assertFalse("Expected no default, got: $document", "\\\\" in document.substringAfterLast("def calls"))
    }

    /** The lookup named [name] that completion offers at the caret in [text]. */
    private fun completed(text: String, name: String) = run {
        myFixture.configureByText("placed.ex", text)
        val items = myFixture.shownLookup().items

        val lookup = items.firstOrNull { shownPresentation(it).itemText == name }
        assertNotNull("Expected `$name` among the lookups, got ${items.map { it.lookupString }} in ${myFixture.editor.document.text}", lookup)

        lookup!!
    }

    /** The document once the lookup named [name] that completion offers at the caret in [text] is chosen and inserted. */
    private fun inserted(text: String, name: String): String {
        val item = completed(text, name)
        myFixture.shownLookup().currentItem = item
        myFixture.finishLookup('\n')

        return myFixture.file.text
    }

    private companion object {
        /** A module that uses `Application`, completed at `sto`. */
        val STOP =
            """
            defmodule Placed do
              use Application

              def calls, do: sto<caret>
            end
            """.trimIndent()

        /** `Gen.named`, whose quote writes a `def` with only its name unquoted. */
        val GEN =
            """
            defmodule Gen do
              defmacro named(name) do
                quote do
                  def unquote(name)(x), do: x
                end
              end
            end
            """.trimIndent()

        /** `hello/1`, which [GEN]'s `Gen.named` defines, completed at `hel`. */
        val NAMED =
            """
            defmodule Named do
              require Gen

              Gen.named(:hello)

              def calls, do: hel<caret>
            end
            """.trimIndent()

        /** As [NAMED], with the `Gen.named` call written below the use. */
        val NAMED_BELOW =
            """
            defmodule Named do
              require Gen

              def calls, do: hel<caret>

              Gen.named(:hello)
            end
            """.trimIndent()

        /** `hello/2` and the `hello/1` its default adds, an unquote fragment's, with `CALLER` written after it. */
        val FRAGMENT =
            """
            defmodule Fragment do
              for name <- [:hello] do
                def unquote(name)(a, b \\ 1), do: {a, b}
              end

              CALLER
            end
            """.trimIndent()

        /** `hello/2`, and the `hello/1` the default its second clause declares adds, an unquote fragment's. */
        val LATER_DEFAULT_FRAGMENT =
            """
            defmodule Fragment do
              for name <- [:hello] do
                def unquote(name)(a, b) when is_nil(a), do: b
                def unquote(name)(a, b \\ 1), do: {a, b}
              end
            end
            """.trimIndent()
    }
}
