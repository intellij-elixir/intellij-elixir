package org.elixir_lang.model.psi.function

import org.elixir_lang.code_insight.parameterInfoSignaturesAtCaret
import org.elixir_lang.declaration.Feature
import org.elixir_lang.declaration.sourceFor
import org.elixir_lang.documentation.quickDocumentationAtCaret
import org.elixir_lang.expander.ExpanderSourceRows.locationOf
import org.elixir_lang.expander.ExpanderSourceRows.read
import org.elixir_lang.psi.call.Call

/** A function a macro makes overridable and defines again, as Phoenix does each component with an `attr`. */
class RedefinedFunctionTest : WrappedDefinitionTestCase() {
    override fun setUp() {
        super.setUp()
        myFixture.addFileToProject("wrap.ex", PHOENIX_SHAPED_DEF)
        myFixture.addFileToProject("redefining.ex", REDEFINING)
    }

    fun testAFunctionAMacroRedefinesIsDeclaredAtItsDef() = onTheWalk(::assertDeclaredAtItsDef)

    fun testAFunctionAMacroRedefinesIsDeclaredAtItsDefWithTheExpanderOn() = withTheExpanderOn(::assertDeclaredAtItsDef)

    fun testAFunctionAMacroRedefinesIsDeclaredAtItsDefUnderTheSwitch() = underTheSwitch(::assertDeclaredAtItsDef)

    fun testAnOverrideThatCallsNoSuperDeclares() = onTheWalk {
        assertCall("goto 4 | usages 5 | rename 4,5", NO_SUPER)
        assertCall("goto 5 | usages 6 | rename 5,6", SUPER_THEN_NO_SUPER)
    }

    fun testAnOverrideThatCallsNoSuperDeclaresWithTheExpanderOn() = withTheExpanderOn { assertTheMacroDeclares("") }

    fun testAnOverrideThatCallsNoSuperDeclaresUnderTheSwitch() = underTheSwitch { assertTheMacroDeclares(null) }

    fun testTheCallersOwnOverrideDeclares() = onTheWalk(::assertTheCallersOwnOverrideDeclares)

    fun testTheCallersOwnOverrideDeclaresWithTheExpanderOn() = withTheExpanderOn(::assertTheCallersOwnOverrideDeclares)

    fun testTheCallersOwnOverrideDeclaresUnderTheSwitch() = underTheSwitch(::assertTheCallersOwnOverrideDeclares)

    fun testAFunctionOnlyMacrosWriteIsDeclaredByTheUsedModule() = onTheWalk {
        assertEquals("redefining.ex:${lineOf("def cmp(used)")}", goTo(ALL_MACROS, CALL))
    }

    fun testAFunctionOnlyMacrosWriteIsDeclaredByTheLastWithTheExpanderOn() = withTheExpanderOn(::assertTheLastMacroDeclares)

    fun testAFunctionOnlyMacrosWriteIsDeclaredByTheLastUnderTheSwitch() = underTheSwitch(::assertTheLastMacroDeclares)

    fun testARedefinedFunctionsDocumentation() = onTheWalk {
        assertDocumentation(noSuper = "assigns", ownTwice = "second", overAUse = "assigns")
    }

    fun testARedefinedFunctionsDocumentationWithTheExpanderOn() = withTheExpanderOn {
        assertDocumentation(noSuper = "other", ownTwice = "first", overAUse = "used")
    }

    /** What a definition replaced is every one but those `super` reaches, down to the caller's. */
    fun testReplacedLeavesOutWhatSuperReachesWithTheExpanderOn() = withTheExpanderOn {
        val used = "redefining.ex:${lineOf("def cmp(used)")}"
        val rows = listOf(
            COMPONENT to listOf(),
            CAPTURED to listOf(),
            CLAUSES to listOf(),
            DEFAULT to listOf(),
            TWO_SUPERS to listOf(),
            MACRO to listOf(),
            ONLY_OVERRIDABLE to listOf(),
            OVER_A_USE to listOf(used),
            OWN_TWICE to listOf("a.ex:4"),
            NO_SUPER to listOf("a.ex:4"),
            SUPER_THEN_NO_SUPER to listOf("a.ex:5", "a.ex:1"),
            OWN_OVER_A_USE to listOf(used),
            OWN_TWICE_ALONE to listOf("a.ex:2"),
        )

        assertEquals(
            rows.joinToString("\n") { (code, replaced) -> "${moduleOf(code)} $replaced" },
            rows.joinToString("\n") { (code, _) ->
                myFixture.configureByText("a.ex", code)
                val name = if (code == MACRO) "mcmp" else "cmp"

                read {
                    val module = myFixture.file.children.filterIsInstance<Call>().first()

                    "${moduleOf(code)} ${sourceFor(Feature.DOCUMENTATION).replaced(module, null, name)?.map { locationOf(it.element) }}"
                }
            },
        )
    }

    private fun assertDeclaredAtItsDef() {
        val rows = listOf(
            Row(COMPONENT, CALL, "4", "5", "4,5"),
            Row(COMPONENT, "def |cmp(assigns)", "4", "5", "4,5"),
            Row(CAPTURED, "{|cmp(b)", "4", "5,5", "4,5"),
            Row(CAPTURED, "def |cmp(assigns)", "4", "5,5", "4,5"),
            Row(CLAUSES, CALL, "4,5", "6", "4,5,6"),
            Row(CLAUSES, "def |cmp(%{", "4", "6", "4,5,6"),
            Row(CLAUSES, "def |cmp(assigns)", "5", "6", "4,5,6"),
            Row(DEFAULT, "{|cmp()", "4", "5,5", "4,5"),
            Row(DEFAULT, "), |cmp(b)", "4", "5,5", "4,5"),
            Row(DEFAULT, "def |cmp(assigns", "4", "5,5", "4,5"),
            Row(TWO_SUPERS, CALL, "5", "6", "5,6"),
            Row(TWO_SUPERS, "def |cmp(assigns)", "5", "6", "5,6"),
            Row(OVER_A_USE, CALL, "5", "6", "5,6"),
            Row(OVER_A_USE, "def |cmp(assigns)", "5", "6", "5,6"),
            Row(OWN_TWICE, CALL, "6", "7", "4,6,7"),
            Row(OWN_TWICE, "def |cmp(first)", "4", "7", "4,6,7"),
            Row(OWN_TWICE, "def |cmp(second)", "6", "7", "4,6,7"),
            Row(MACRO, MACRO_CALL, "4", "10", "4,10"),
            Row(MACRO, "defmacro |mcmp(a)", "4", "10", "4,10"),
            Row(ONLY_OVERRIDABLE, CALL, "5", "6", "5,6"),
            Row(ONLY_OVERRIDABLE, "def |cmp(assigns)", "5", "6", "5,6"),
        )

        assertEquals(
            rows.joinToString("\n") { "${it.at} goto ${it.goto} | usages ${it.usages} | rename ${it.rename}" },
            rows.joinToString("\n") { "${it.at} ${gestures(it.code, it.caret)}" },
        )
    }

    /** [usages] `null` for the call's own line. */
    private fun assertTheMacroDeclares(usages: String?) {
        val macro = "redefining.ex:${lineOf("def cmp(other)")}"
        val refusal = "refused: cmp cannot be renamed: it is declared by `quote`"

        assertCall("goto $macro | usages ${usages ?: "5"} | rename $refusal", NO_SUPER)
        assertCall("goto $macro | usages ${usages ?: "6"} | rename $refusal", SUPER_THEN_NO_SUPER)
    }

    private fun assertTheCallersOwnOverrideDeclares() {
        assertCall("goto 4 | usages 5 | rename 4,5", OWN_OVER_A_USE)
        assertCall("goto 4 | usages 5 | rename 2,4,5", OWN_TWICE_ALONE)
    }

    private fun assertTheLastMacroDeclares() {
        assertEquals("redefining.ex:${lineOf("def cmp(given)")}", goTo(ALL_MACROS, CALL))
    }

    private fun assertCall(expected: String, code: String) {
        assertEquals(expected, gestures(code, CALL))
    }

    /**
     * [noSuper] is the parameter of the definition shown where a macro redefines without `super`; [ownTwice] and [overAUse]
     * are Parameter Info of a function its own module defines twice, and of one it defines over a `use`'s.
     */
    private fun assertDocumentation(noSuper: String, ownTwice: String, overAUse: String) {
        val own = "cmp(assigns)"
        val rows = listOf(
            Shown(COMPONENT, "cmp(b|)", listOf("assigns"), own),
            Shown(CAPTURED, "{cmp(b|)", listOf("assigns"), own),
            Shown(CLAUSES, "cmp(b|)", listOf("assigns"), own),
            Shown(DEFAULT, "{cmp(|)", listOf("assigns \\\\ %{}"), "cmp(assigns \\\\ %{})"),
            Shown(DEFAULT, ", cmp(b|)", listOf("assigns \\\\ %{}"), "cmp(assigns \\\\ %{})"),
            Shown(TWO_SUPERS, "cmp(b|)", listOf("assigns"), own),
            Shown(OVER_A_USE, "cmp(b|)", listOf(overAUse), own),
            Shown(OWN_TWICE, "cmp(b|)", listOf(ownTwice), "cmp(first)"),
            Shown(MACRO, "mcmp(b|)", listOf("a"), "mcmp(a)"),
            Shown(ONLY_OVERRIDABLE, "cmp(b|)", listOf("assigns"), own),
            Shown(NO_SUPER, "cmp(b|)", listOf("assigns"), "cmp($noSuper)"),
            Shown(SUPER_THEN_NO_SUPER, "cmp(b|)", listOf("assigns"), "cmp($noSuper)"),
            Shown(OWN_OVER_A_USE, "cmp(b|)", listOf(overAUse), own),
            Shown(OWN_TWICE_ALONE, "cmp(b|)", listOf(ownTwice), "cmp(first)"),
        )

        assertEquals(
            rows.joinToString("\n") { "${it.module} ${it.parameters} ${it.head}" },
            rows.joinToString("\n") { row ->
                open(row.code, row.arguments)
                val parameters = myFixture.parameterInfoSignaturesAtCaret()
                open(row.code, row.arguments.replace("|", "").replace("cmp", "|cmp").replace("m|cmp", "|mcmp"))
                val documentation = myFixture.quickDocumentationAtCaret(project).orEmpty()

                "${row.module} $parameters ${row.head.takeIf { it in documentation } ?: documentation}"
            },
        )
    }

    private val Row.at: String get() = "${moduleOf(code)} $caret"

    /** What a call's [arguments] give Parameter Info, and the [head] Quick Documentation shows at its name. */
    private class Shown(val code: String, val arguments: String, val parameters: List<String>, val head: String) {
        val module: String get() = moduleOf(code)
    }

    private companion object {
        const val CALL = "do: |cmp(b)"
        const val MACRO_CALL = "RedefinedMacro.|mcmp(b)"

        fun moduleOf(code: String) = code.substringAfter("defmodule ").substringBefore(" do")

        fun lineOf(part: String) = REDEFINING.lines().indexOfFirst { part in it } + 1

        /** The macros, each compiled with its callers below on Elixir 1.20.4. */
        val REDEFINING = """
            defmodule Comp do
              defmacro __using__(_) do
                quote do
                  use Wrap
                  @before_compile Comp
                end
              end

              defmacro __before_compile__(_env) do
                def_body =
                  quote do
                    case :ok do
                      :ok -> super(assigns)
                    end
                  end

                quote do
                  defoverridable [{:cmp, 1}]

                  Kernel.unquote(:def)(unquote(:cmp)(assigns)) do
                    unquote(def_body)
                  end
                end
              end
            end

            defmodule Behave do
              defmacro __using__(_) do
                quote do
                  def cmp(used), do: used

                  defoverridable cmp: 1
                end
              end
            end

            defmodule CompAgain do
              defmacro __before_compile__(_env) do
                quote do
                  defoverridable cmp: 1

                  def cmp(again), do: {:again, super(again)}
                end
              end
            end

            defmodule NoSuper do
              defmacro __before_compile__(_env) do
                quote do
                  defoverridable cmp: 1

                  def cmp(other), do: {:no_super, other}
                end
              end
            end

            defmodule OnlyOverridable do
              defmacro __before_compile__(_env) do
                quote do
                  defoverridable cmp: 1
                end
              end
            end

            defmodule MacComp do
              defmacro __before_compile__(_env) do
                quote do
                  defoverridable mcmp: 1

                  defmacro mcmp(wrapped), do: super(wrapped)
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
        """.trimIndent() + "\n"

        val COMPONENT = """
            defmodule Component do
              use Comp

              def cmp(assigns), do: {:own, assigns}
              def go(b), do: cmp(b)
            end
        """.trimIndent() + "\n"

        val CAPTURED = """
            defmodule Captured do
              @before_compile Comp

              def cmp(assigns), do: {:own, assigns}
              def go(b), do: {cmp(b), &cmp/1}
            end
        """.trimIndent() + "\n"

        val CLAUSES = """
            defmodule Clauses do
              use Comp

              def cmp(%{a: 1} = assigns), do: {:one, assigns}
              def cmp(assigns), do: {:own, assigns}
              def go(b), do: cmp(b)
            end
        """.trimIndent() + "\n"

        val DEFAULT = """
            defmodule Default do
              use Comp

              def cmp(assigns \\ %{}), do: {:own, assigns}
              def go(b), do: {cmp(), cmp(b)}
            end
        """.trimIndent() + "\n"

        val TWO_SUPERS = """
            defmodule TwoSupers do
              use Comp
              @before_compile CompAgain

              def cmp(assigns), do: {:own, assigns}
              def go(b), do: cmp(b)
            end
        """.trimIndent() + "\n"

        val OVER_A_USE = """
            defmodule OverAUse do
              use Behave
              @before_compile Comp

              def cmp(assigns), do: {:own, super(assigns)}
              def go(b), do: cmp(b)
            end
        """.trimIndent() + "\n"

        val OWN_TWICE = """
            defmodule OwnTwice do
              @before_compile Comp

              def cmp(first), do: {:first, first}
              defoverridable cmp: 1
              def cmp(second), do: {:second, super(second)}
              def go(b), do: cmp(b)
            end
        """.trimIndent() + "\n"

        val MACRO = """
            defmodule RedefinedMacro do
              @before_compile MacComp

              defmacro mcmp(a), do: {:own, a}
            end

            defmodule RedefinedMacroCaller do
              require RedefinedMacro

              def go(b), do: RedefinedMacro.mcmp(b)
            end
        """.trimIndent() + "\n"

        val ONLY_OVERRIDABLE = """
            defmodule SuperThenOverridable do
              @before_compile Comp
              @before_compile OnlyOverridable

              def cmp(assigns), do: {:own, assigns}
              def go(b), do: cmp(b)
            end
        """.trimIndent() + "\n"

        val NO_SUPER = """
            defmodule DroppedByAMacro do
              @before_compile NoSuper

              def cmp(assigns), do: {:own, assigns}
              def go(b), do: cmp(b)
            end
        """.trimIndent() + "\n"

        val SUPER_THEN_NO_SUPER = """
            defmodule WrappedThenDropped do
              @before_compile Comp
              @before_compile NoSuper

              def cmp(assigns), do: {:own, assigns}
              def go(b), do: cmp(b)
            end
        """.trimIndent() + "\n"

        val OWN_OVER_A_USE = """
            defmodule OwnOverAUse do
              use Behave

              def cmp(assigns), do: {:own, super(assigns)}
              def go(b), do: cmp(b)
            end
        """.trimIndent() + "\n"

        val OWN_TWICE_ALONE = """
            defmodule OwnTwiceAlone do
              def cmp(first), do: {:first, first}
              defoverridable cmp: 1
              def cmp(second), do: {:own, super(second)}
              def go(b), do: cmp(b)
            end
        """.trimIndent() + "\n"

        val ALL_MACROS = """
            defmodule AllMacros do
              use Behave
              @before_compile WrapsPlain

              def go(b), do: cmp(b)
            end
        """.trimIndent() + "\n"
    }
}
