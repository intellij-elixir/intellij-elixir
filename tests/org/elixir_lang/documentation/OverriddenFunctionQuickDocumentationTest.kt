package org.elixir_lang.documentation

import com.intellij.lang.injection.InjectedLanguageManager
import org.elixir_lang.declaration.OverriddenDefaults
import org.elixir_lang.injection.ElixirSigilInjector

/**
 * A `defoverridable` function overridden by a `def` with no `@doc` keeps the original's: Elixir keys the docs by name
 * and arity, and `defoverridable` takes the definition, not its docs. An override's own `@doc` replaces it.
 */
class OverriddenFunctionQuickDocumentationTest : QuickDocumentationTestCase() {
    fun testAnOverrideWithNoDocKeepsTheOriginalsDoc() =
        assertKeepsTheOriginalsDoc(
            """
            defmodule Overridden do
              @doc "Original."
              def f(x), do: x

              defoverridable f: 1

              def f(y), do: y
            end
            """
        )

    /** `super` keeps the original as a private definition of another name; its docs stay with `f/1`. */
    fun testAnOverrideCallingSuperKeepsTheOriginalsDoc() =
        assertKeepsTheOriginalsDoc(
            """
            defmodule Overridden do
              @doc "Original."
              def f(x), do: x

              defoverridable f: 1

              def f(y), do: super(y)
            end
            """
        )

    /** The walk reads both definitions as one function and shows both docs, so this is the expander's alone. */
    fun testAnOverridesOwnDocReplacesTheOriginalsWithTheExpanderOn() =
        withTheExpanderOn {
            assertShowsInsteadOf(
                """
                defmodule Overridden do
                  @doc "Original."
                  def f(x), do: x

                  defoverridable f: 1

                  @doc "Override."
                  def f(y), do: y
                end
                """,
                "Override.",
                "Original."
            )
        }

    /** A delegation's docs list the other arities of its name, an overridden one with what Elixir keeps of it. */
    fun testADelegationListsAnOverrideWithTheOriginalsDoc() {
        myFixture.addFileToProject("target.ex", "defmodule Target do\n  def f(x), do: x\nend\n")

        assertKeepsTheOriginalsDoc(
            """
            defmodule Overridden do
              @doc "Original."
              def f(x, y), do: {x, y}

              defoverridable f: 2

              def f(x, y), do: {y, x}

              defdelegate f(x), to: Target
            end
            """
        )
    }

    /** `@doc false` is the original's doc too, so an override that writes none stays hidden from another module. */
    fun testAnOverrideWithNoDocOfAHiddenOriginalIsNotListed() {
        val documentation = documentationOf(withF2(""))

        assertFalse("Expected no f/2, got: $documentation", "f(x, y)" in documentation)
    }

    /** The walk reads both definitions as one function, hidden by the original's `@doc false`, so this is the expander's alone. */
    fun testAnOverridesOwnDocListsAHiddenOriginalWithTheExpanderOn() =
        withTheExpanderOn {
            val documentation = documentationOf(withF2("@doc \"Override.\""))

            assertTrue("Expected f/2, got: $documentation", "f(x, y)" in documentation)
        }

    /** Elixir keeps the last doc written across a chain of overrides; the walk reads them all as one function. */
    fun testAChainKeepsTheLastDocWrittenWithTheExpanderOn() =
        withTheExpanderOn {
            assertShowsInsteadOf(
                """
                defmodule Overridden do
                  @doc "Original."
                  def f(x), do: x

                  defoverridable f: 1

                  @doc "Middle."
                  def f(x), do: x + 1

                  defoverridable f: 1

                  def f(x), do: x + 2
                end
                """,
                "Middle.",
                "Original."
            )
        }

    /** A doc written after a `@doc false` replaces it, as `use` over `use GenServer`'s `child_spec/1` writes. */
    fun testAChainListsADocWrittenAfterAHiddenOriginalWithTheExpanderOn() =
        withTheExpanderOn {
            val documentation = documentationOf(
                """
                defmodule Overridden do
                  @doc "Shown."
                  def f(x), do: x

                  @doc false
                  def f(x, y), do: {x, y}

                  defoverridable f: 2

                  @doc "Middle."
                  def f(x, y), do: {y, x}

                  defoverridable f: 2

                  def f(x, y), do: {x, x}
                end
                """
            )

            assertTrue("Expected f/2 with the middle @doc, got: $documentation", "f(x, y)" in documentation && "Middle." in documentation)
        }

    /** Each `@deprecated` replaces the earlier one, as metadata merges over the earlier's. */
    fun testAChainKeepsTheLastDeprecationWrittenWithTheExpanderOn() =
        withTheExpanderOn {
            assertShowsInsteadOf(
                """
                defmodule Overridden do
                  @doc "Original."
                  @deprecated "Use g/1."
                  def f(x), do: x

                  defoverridable f: 1

                  @deprecated "Use h/1."
                  def f(x), do: x + 1

                  defoverridable f: 1

                  def f(x), do: x + 2
                end
                """,
                "Use h/1.",
                "Use g/1."
            )
        }

    fun testAnOverrideOfADeprecatedDefaultShowsItsOwnDeprecation() =
        assertShowsInsteadOf(
            """
            defmodule Default do
              defmacro __using__(_) do
                quote do
                  @deprecated "Use g/1."
                  def f(x), do: x

                  defoverridable f: 1
                end
              end
            end

            defmodule Overridden do
              use Default

              @deprecated "Use h/1."
              def f(x), do: x
            end
            """,
            "Use h/1.",
            "Use g/1."
        )

    fun testAnOverrideOfADeprecatedDefaultShowsItsOwnDeprecationWithTheExpanderOn() =
        withTheExpanderOn(::testAnOverrideOfADeprecatedDefaultShowsItsOwnDeprecation)

    /** The last definition stands whatever arities its defaults add. */
    fun testAnOverrideThatAddsADefaultShowsItsOwnDeprecation() =
        assertShowsInsteadOf(
            """
            defmodule Default do
              defmacro __using__(_) do
                quote do
                  @deprecated "Use g/2."
                  def f(x, y), do: {x, y}

                  defoverridable f: 2
                end
              end
            end

            defmodule Overridden do
              use Default

              @deprecated "Use h/2."
              def f(x, y \\ 1), do: {x, y}
            end
            """,
            "Use h/2.",
            "Use g/2."
        )

    fun testAnOverrideThatAddsADefaultShowsItsOwnDeprecationWithTheExpanderOn() =
        withTheExpanderOn(::testAnOverrideThatAddsADefaultShowsItsOwnDeprecation)

    fun testAFunctionDeprecatedOnTwoClausesShowsTheLastWhereItAddsADefault() =
        assertShowsInsteadOf(
            """
            defmodule Overridden do
              @deprecated "Use g/2."
              def f(x, :a), do: x

              @deprecated "Use h/2."
              def f(x, y \\ 1), do: {x, y}
            end
            """,
            "Use h/2.",
            "Use g/2."
        )

    fun testAFunctionDeprecatedOnTwoClausesShowsTheLastWhereItAddsADefaultWithTheExpanderOn() =
        withTheExpanderOn(::testAFunctionDeprecatedOnTwoClausesShowsTheLastWhereItAddsADefault)

    /** The clauses of one function keep the last `@deprecated`, as metadata merges over the earlier clause's. */
    fun testAFunctionDeprecatedOnTwoClausesShowsTheLast() =
        assertShowsInsteadOf(
            """
            defmodule Overridden do
              @deprecated "Use g/1."
              def f(:a), do: :a

              @deprecated "Use h/1."
              def f(x), do: x
            end
            """,
            "Use h/1.",
            "Use g/1."
        )

    fun testAFunctionDeprecatedOnTwoClausesShowsTheLastWithTheExpanderOn() =
        withTheExpanderOn(::testAFunctionDeprecatedOnTwoClausesShowsTheLast)

    /** A `defdelegate` that is the override writes only its target, so the original's doc stays. */
    fun testADelegationOverridingAFunctionKeepsTheOriginalsDoc() {
        myFixture.addFileToProject("target.ex", "defmodule Target do\n  def f(x), do: x\nend\n")

        assertKeepsTheOriginalsDoc(
            """
            defmodule Overridden do
              @doc "Original."
              def f(x), do: x

              defoverridable f: 1

              defdelegate f(x), to: Target
            end
            """
        )
    }

    /** `@doc false` is the override's own doc, so a use of it shows none of the original's, as `use Agent`'s `child_spec/1` would. */
    fun testAHiddenOverrideShowsNoOriginalDocWithTheExpanderOn() =
        withTheExpanderOn {
            assertShowsInsteadOf(
                """
                defmodule Overridden do
                  @doc "Original."
                  def f(x), do: x

                  defoverridable f: 1

                  @doc false
                  def f(y), do: y
                end
                """,
                "def f(y)",
                "Original."
            )
        }

    fun testAHiddenDelegationOverridingAFunctionShowsNoOriginalDocWithTheExpanderOn() =
        withTheExpanderOn {
            myFixture.addFileToProject("target.ex", "defmodule Target do\n  def f(x), do: x\nend\n")

            assertShowsInsteadOf(
                """
                defmodule Overridden do
                  @doc "Original."
                  def f(x), do: x

                  defoverridable f: 1

                  @doc false
                  defdelegate f(x), to: Target
                end
                """,
                "defdelegate f(x)",
                "Original."
            )
        }

    fun testADelegationOverridingAFunctionKeepsTheOriginalsDocWithTheExpanderOn() =
        withTheExpanderOn(::testADelegationOverridingAFunctionKeepsTheOriginalsDoc)

    fun testAnOverrideWithNoDocOfAHiddenOriginalIsNotListedWithTheExpanderOn() =
        withTheExpanderOn(::testAnOverrideWithNoDocOfAHiddenOriginalIsNotListed)

    fun testADelegationListsAnOverrideWithTheOriginalsDocWithTheExpanderOn() =
        withTheExpanderOn(::testADelegationListsAnOverrideWithTheOriginalsDoc)

    fun testAnOverrideWithNoDocKeepsTheOriginalsDocWithTheExpanderOn() =
        withTheExpanderOn(::testAnOverrideWithNoDocKeepsTheOriginalsDoc)

    fun testAnOverrideCallingSuperKeepsTheOriginalsDocWithTheExpanderOn() =
        withTheExpanderOn(::testAnOverrideCallingSuperKeepsTheOriginalsDoc)

    fun testACallOpensAtTheDocsOfTheDefinitionThatTakesItsArity() = onTheWalk(::assertDocsOfTheArity)

    fun testACallOpensAtTheDocsOfTheDefinitionThatTakesItsArityWithTheExpanderOn() = withTheExpanderOn(::assertDocsOfTheArity)

    private fun assertDocsOfTheArity() {
        myFixture.addFileToProject("gaps.ex", OverriddenDefaults.GAPS)
        myFixture.addFileToProject("items.ex", OverriddenDefaults.ITEMS)
        val docs = listOf("Of the first.", "Of two.", "Of the use.", "Of its own.")

        assertEquals(
            listOf(
                "Gaps.f(1)" to listOf("Of the first."),
                "Gaps.f(1, 2)" to listOf("Of two."),
                "Gaps.f(1, 2, 3)" to listOf("Of the first."),
                "Items.insert(1)" to listOf("Of its own."),
                "Items.insert(1, 2)" to listOf("Of the use."),
            ).joinToString("\n"),
            listOf("Gaps.f(1)", "Gaps.f(1, 2)", "Gaps.f(1, 2, 3)", "Items.insert(1)", "Items.insert(1, 2)").joinToString("\n") { call ->
                val documentation = quickDocumentationIn("caller.ex", OverriddenDefaults.caller(call.replaceFirst(".", ".<caret>")))

                (call to docs.filter { it in anchoredEntry(documentation, myFixture.documentationAnchorAtCaret(project)) }).toString()
            },
        )
    }

    /** What Elixir records for a function a macro defines again with `super`, under the caller's own names. */
    fun testAFunctionAMacroRedefinesShowsTheRecordedDocWithTheExpanderOn() = withTheExpanderOn {
        assertRecorded("Generated.", "cmp(assigns)", redefined("Wraps", ""), "cmp(b)", "def cmp(assigns)")
        assertRecorded("Generated.", "cmp(assigns)", redefined("Wraps", "@doc \"Mine.\""), "cmp(b)", "def cmp(assigns)")
        assertRecorded("Mine.", "cmp(assigns)", redefined("WrapsPlain", "@doc \"Mine.\""), "cmp(b)", "def cmp(assigns)")
    }

    fun testAnOverrideOfAFunctionAMacroInjectedKeepsTheDocAboveTheMacrosCallWithTheExpanderOn() = withTheExpanderOn {
        assertRecorded("Injected.", "f(x)", OVER_AN_INJECTED, "f(y)", "def f(x), do: {")
    }

    /** Elixir hides it, as the macro writes `@doc false`; the caller's `@doc` is shown. */
    fun testAFunctionAMacroRedefinesUnderFalseShowsTheCallersDocWithTheExpanderOn() = withTheExpanderOn {
        assertRecorded("Mine.", "cmp(assigns)", redefined("WrapsHidden", "@doc \"Mine.\""), "cmp(b)", "def cmp(assigns)")
    }

    fun testAComponentAMacroRedefinesShowsTheRecordedDocAtItsTagWithTheExpanderOn() = withTheExpanderOn {
        assertTagShows("Generated.", "@before_compile Wraps", "")
    }

    fun testADocumentedComponentAMacroRedefinesShowsTheRecordedDocAtItsTagWithTheExpanderOn() = withTheExpanderOn {
        assertTagShows("Generated.", "@before_compile Wraps", "@doc \"Mine.\"")
    }

    fun testAComponentNoMacroRedefinesShowsItsOwnDocAtItsTagWithTheExpanderOn() = withTheExpanderOn {
        assertTagShows("Mine.", "", "@doc \"Mine.\"")
    }

    private fun assertTagShows(shown: String, callback: String, doc: String) {
        for ((place, documentation) in tagDocumentation(callback, doc)) {
            assertTrue("Expected \"$shown\" in the $place, got: $documentation", "cmp(assigns)" in documentation && shown in documentation)
        }
    }

    private fun assertKeepsTheOriginalsDoc(module: String) {
        val documentation = documentationOf(module)

        assertTrue("Expected the original's @doc, got: $documentation", "Original." in documentation)
    }

    /** Quick Documentation beside [module] shows [shown], what Elixir keeps, and not [dropped], what it replaced. */
    private fun assertShowsInsteadOf(module: String, shown: String, dropped: String) {
        val documentation = documentationOf(module)

        assertTrue("Expected \"$shown\", got: $documentation", shown in documentation)
        assertFalse("Expected no \"$dropped\", got: $documentation", dropped in documentation)
    }

    /** Quick Documentation at the call [call] of [module] and at its [definition] each shows [doc] under [head]. */
    private fun assertRecorded(doc: String, head: String, module: String, call: String, definition: String) {
        val text = "$MACROS\n$module"
        for (part in listOf("do: <caret>$call", definition.replaceFirst("def ", "def <caret>"))) {
            val written = part.replace("<caret>", "")
            check(written in text)
            val documentation = quickDocumentationIn("redefined.ex", text.replaceFirst(written, part))

            assertTrue("Expected \"$doc\" at $part, got: $documentation", head in documentation && doc in documentation)
            for (other in listOf("Generated.", "Mine.", "Injected.") - doc) {
                assertFalse("Expected no \"$other\" at $part, got: $documentation", other in documentation)
            }
        }
    }

    /** `Redefined`, whose `cmp/1` under [doc] the callback of [macro] defines again. */
    private fun redefined(macro: String, doc: String) =
        "defmodule Redefined do\n  @before_compile $macro\n\n  $doc\n  def cmp(assigns), do: assigns\n  def run(b), do: cmp(b)\nend\n"

    /** Quick Documentation at `<.cmp />` in a `~H` of the module that defines it under [doc], and in a template beside it. */
    private fun tagDocumentation(callback: String, doc: String): List<Pair<String, String>> {
        InjectedLanguageManager.getInstance(project).registerMultiHostInjector(ElixirSigilInjector(), testRootDisposable)
        myFixture.addFileToProject("macros.ex", MACROS + TILDE)
        val sigil = quickDocumentationIn(
            "sigil.ex",
            "defmodule Sigil do\n  import Tilde\n  $callback\n\n  $doc\n  def cmp(assigns), do: assigns\n" +
                "  def page(assigns), do: ~H\"<.c<caret>mp />\"\nend\n",
        )
        myFixture.addFileToProject(
            "live/page_live.ex",
            "defmodule Live.PageLive do\n  $callback\n\n  $doc\n  def cmp(assigns), do: assigns\nend\n",
        )
        myFixture.configureFromExistingVirtualFile(
            myFixture.addFileToProject("live/page_live.html.heex", "<.c<caret>mp />").virtualFile
        )

        return listOf("~H" to sigil, "template" to quickDocumentationAtCaret().orEmpty())
    }

    /** `Overridden`, with a documented `f/1` and an `f/2` written `@doc false` and overridden by a `def` under [doc]. */
    private fun withF2(doc: String): String =
        """
        defmodule Overridden do
          @doc "Shown."
          def f(x), do: x

          @doc false
          def f(x, y), do: {x, y}

          defoverridable f: 2

          $doc
          def f(x, y), do: {y, x}
        end
        """

    /** Quick Documentation at a call to `Overridden.f/1` from another module, beside [module]. */
    private fun documentationOf(module: String): String =
        quickDocumentationIn(
            "overridden.ex",
            module.trimIndent() + "\n\n" +
                """
                defmodule Caller do
                  def calls(z), do: Overridden.<caret>f(z)
                end
                """.trimIndent()
        )

    private companion object {
        val MACROS = """
            defmodule Wraps do
              defmacro __before_compile__(_env) do
                quote do
                  defoverridable cmp: 1

                  @doc "Generated."
                  def cmp(given), do: super(given)
                end
              end
            end

            defmodule WrapsPlain do
              defmacro __before_compile__(_env) do
                quote do
                  defoverridable cmp: 1

                  def cmp(given), do: super(given)
                end
              end
            end

            defmodule WrapsHidden do
              defmacro __before_compile__(_env) do
                quote do
                  defoverridable cmp: 1

                  @doc false
                  def cmp(given), do: super(given)
                end
              end
            end

            defmodule Gen do
              defmacro inject do
                quote do
                  def f(x), do: x
                  defoverridable f: 1
                end
              end
            end
        """.trimIndent() + "\n"

        val TILDE = """
            defmodule Tilde do
              defmacro sigil_H({:<<>>, _, [text]}, _modifiers), do: text
            end
        """.trimIndent() + "\n"

        /** #4760's module. */
        val OVER_AN_INJECTED = """
            defmodule Overridden do
              require Gen

              @doc "Injected."
              Gen.inject()

              def unrelated, do: 1

              def f(x), do: {x}

              def run(y), do: f(y)
            end
        """.trimIndent() + "\n"
    }
}
