package org.elixir_lang.model.psi.function

import com.intellij.ide.impl.HeadlessDataManager
import org.elixir_lang.annotator.line
import org.elixir_lang.code_insight.highlightUsagesInFile
import org.elixir_lang.code_insight.renameTargetAtCaret
import org.elixir_lang.code_insight.usageViewUsagesAtCaret
import org.elixir_lang.declaration.ExpanderSettingTestCase
import org.elixir_lang.model.psi.config.caret

/** A definition's defaults are declared by one of its clauses, so Rename and Find Usages take all of them, from any use. */
class DefaultArgumentsRenameTest : ExpanderSettingTestCase() {
    override fun setUp() {
        super.setUp()
        HeadlessDataManager.fallbackToProductionDataManager(myFixture.testRootDisposable)
    }

    // --- A bodiless head ---
    fun testDefHead() = assertRenamesAll(bodiless("def"), "def f<caret>oo(a \\\\")

    fun testDefHeadOnTheWalk() = assertRenamesAllOnTheWalk(bodiless("def"), "def f<caret>oo(a \\\\")

    fun testDefClause() = assertRenamesAll(bodiless("def"), "def f<caret>oo(nil, b)")

    fun testDefCallWithNoArgument() = assertRenamesAll(bodiless("def"), "do: f<caret>oo()")

    fun testDefCallWithOneArgument() = assertRenamesAll(bodiless("def"), "do: f<caret>oo(1)")

    fun testDefCallWithOneArgumentOnTheWalk() = assertRenamesAllOnTheWalk(bodiless("def"), "do: f<caret>oo(1)")

    fun testDefCallWithEveryArgument() = assertRenamesAll(bodiless("def"), "do: f<caret>oo(1, 2)")

    fun testDefCaptureWithNoArgument() = assertRenamesAll(bodiless("def"), "&f<caret>oo/0")

    fun testDefCaptureWithOneArgument() = assertRenamesAll(bodiless("def"), "&f<caret>oo/1")

    fun testDefCaptureWithEveryArgument() = assertRenamesAll(bodiless("def"), "&f<caret>oo/2")

    fun testSpecWithNoArgument() = assertRenamesAll(bodiless("def", SPECS), "@spec f<caret>oo()")

    fun testSpecWithOneArgument() = assertRenamesAll(bodiless("def", SPECS), "@spec f<caret>oo(atom) ")

    fun testSpecWithEveryArgument() = assertRenamesAll(bodiless("def", SPECS), "@spec f<caret>oo(atom, integer)")

    fun testDefpHead() = assertRenamesAll(bodiless("defp"), "defp f<caret>oo(a \\\\")

    fun testDefpClause() = assertRenamesAll(bodiless("defp"), "defp f<caret>oo(nil, b)")

    fun testDefpCallWithNoArgument() = assertRenamesAll(bodiless("defp"), "do: f<caret>oo()")

    fun testDefpCallWithOneArgument() = assertRenamesAll(bodiless("defp"), "do: f<caret>oo(1)")

    fun testDefpCallWithEveryArgument() = assertRenamesAll(bodiless("defp"), "do: f<caret>oo(1, 2)")

    fun testDefpCaptureWithNoArgument() = assertRenamesAll(bodiless("defp"), "&f<caret>oo/0")

    fun testDefpCaptureWithOneArgument() = assertRenamesAll(bodiless("defp"), "&f<caret>oo/1")

    fun testDefpCaptureWithEveryArgument() = assertRenamesAll(bodiless("defp"), "&f<caret>oo/2")

    fun testDefmacroHead() = assertRenamesAll(bodiless("defmacro"), "defmacro f<caret>oo(a \\\\")

    fun testDefmacroClause() = assertRenamesAll(bodiless("defmacro"), "defmacro f<caret>oo(nil, b)")

    fun testDefmacroCallWithNoArgument() = assertRenamesAll(bodiless("defmacro"), "do: f<caret>oo()")

    fun testDefmacroCallWithOneArgument() = assertRenamesAll(bodiless("defmacro"), "do: f<caret>oo(1)")

    fun testDefmacroCallWithEveryArgument() = assertRenamesAll(bodiless("defmacro"), "do: f<caret>oo(1, 2)")

    fun testDefmacroCaptureWithNoArgument() = assertRenamesAll(bodiless("defmacro"), "&f<caret>oo/0")

    fun testDefmacroCaptureWithOneArgument() = assertRenamesAll(bodiless("defmacro"), "&f<caret>oo/1")

    fun testDefmacroCaptureWithEveryArgument() = assertRenamesAll(bodiless("defmacro"), "&f<caret>oo/2")

    fun testDefmacropHead() = assertRenamesAll(bodiless("defmacrop"), "defmacrop f<caret>oo(a \\\\")

    fun testDefmacropClause() = assertRenamesAll(bodiless("defmacrop"), "defmacrop f<caret>oo(nil, b)")

    fun testDefmacropCallWithNoArgument() = assertRenamesAll(bodiless("defmacrop"), "do: f<caret>oo()")

    fun testDefmacropCallWithOneArgument() = assertRenamesAll(bodiless("defmacrop"), "do: f<caret>oo(1)")

    fun testDefmacropCallWithEveryArgument() = assertRenamesAll(bodiless("defmacrop"), "do: f<caret>oo(1, 2)")

    fun testDefmacropCaptureWithNoArgument() = assertRenamesAll(bodiless("defmacrop"), "&f<caret>oo/0")

    fun testDefmacropCaptureWithOneArgument() = assertRenamesAll(bodiless("defmacrop"), "&f<caret>oo/1")

    fun testDefmacropCaptureWithEveryArgument() = assertRenamesAll(bodiless("defmacrop"), "&f<caret>oo/2")

    // --- Defaults on a clause with a body ---
    fun testFirstClauseWithDefaults() = assertRenamesAll(DEFAULTS_ON_THE_FIRST_CLAUSE, "def f<caret>oo(a, b \\\\")

    fun testClauseAfterTheOneWithDefaults() = assertRenamesAll(DEFAULTS_ON_THE_FIRST_CLAUSE, "def f<caret>oo(a, b),")

    fun testCallOfAFirstClauseWithDefaults() = assertRenamesAll(DEFAULTS_ON_THE_FIRST_CLAUSE, "do: f<caret>oo(1)")

    fun testLaterClauseWithDefaults() = assertRenamesAll(DEFAULTS_ON_A_LATER_CLAUSE, "def f<caret>oo(a, b \\\\")

    fun testLaterClauseWithDefaultsOnTheWalk() = assertRenamesAllOnTheWalk(DEFAULTS_ON_A_LATER_CLAUSE, "def f<caret>oo(a, b \\\\")

    fun testClauseBeforeTheOneWithDefaults() = assertRenamesAll(DEFAULTS_ON_A_LATER_CLAUSE, "def f<caret>oo([], b)")

    fun testClauseBeforeTheOneWithDefaultsOnTheWalk() =
        assertRenamesAllOnTheWalk(DEFAULTS_ON_A_LATER_CLAUSE, "def f<caret>oo([], b)")

    fun testCallOfALaterClauseWithDefaults() = assertRenamesAll(DEFAULTS_ON_A_LATER_CLAUSE, "do: f<caret>oo(1)")

    fun testCallOfALaterClauseWithDefaultsOnTheWalk() = assertRenamesAllOnTheWalk(DEFAULTS_ON_A_LATER_CLAUSE, "do: f<caret>oo(1)")

    // --- A `defimpl`'s helper ---
    fun testImplementationHelperHead() = assertRenamesAll(IMPLEMENTATION_HELPER, "def f<caret>oo(t, n \\\\")

    fun testImplementationHelperClause() = assertRenamesAll(IMPLEMENTATION_HELPER, "def f<caret>oo([], n)")

    fun testImplementationHelperCall() = assertRenamesAll(IMPLEMENTATION_HELPER, "do: f<caret>oo(t)")

    fun testImplementationHelperRecursiveCall() = assertRenamesAll(IMPLEMENTATION_HELPER, "do: f<caret>oo(t, n + 1)")

    // --- A protocol's function ---
    fun testProtocolImplementationClause() = assertRenamesAll(PROTOCOL, "def f<caret>oo([], n)")

    fun testProtocolImplementationClauseOnTheWalk() = assertRenamesAllOnTheWalk(PROTOCOL, "def f<caret>oo([], n)")

    fun testProtocolImplementationRecursiveCall() = assertRenamesAll(PROTOCOL, "do: f<caret>oo(t, n + 1)")

    fun testProtocolImplementationRecursiveCallOnTheWalk() = assertRenamesAllOnTheWalk(PROTOCOL, "do: f<caret>oo(t, n + 1)")

    fun testProtocolFunction() = assertRenamesAll(PROTOCOL, "def f<caret>oo(t)\nend")

    fun testProtocolFunctionOnTheWalk() = assertRenamesAllOnTheWalk(PROTOCOL, "def f<caret>oo(t)\nend")

    fun testProtocolImplementationHead() = assertRenamesAll(PROTOCOL, "def f<caret>oo(t, n \\\\")

    fun testProtocolImplementationHeadOnTheWalk() = assertRenamesAllOnTheWalk(PROTOCOL, "def f<caret>oo(t, n \\\\")

    fun testOtherProtocolImplementation() = assertRenamesAll(PROTOCOL, "def f<caret>oo(m)")

    fun testOtherProtocolImplementationOnTheWalk() = assertRenamesAllOnTheWalk(PROTOCOL, "def f<caret>oo(m)")

    fun testProtocolCall() = assertRenamesAll(PROTOCOL, "P.f<caret>oo(x)")

    fun testProtocolCallOnTheWalk() = assertRenamesAllOnTheWalk(PROTOCOL, "P.f<caret>oo(x)")

    fun testUsageViewFromAProtocolImplementationHead() = assertUsageView(PROTOCOL, "def f<caret>oo(t, n \\\\", PROTOCOL_USAGES)

    fun testUsageViewFromAProtocolImplementationClause() = assertUsageView(PROTOCOL, "def f<caret>oo([], n)", PROTOCOL_USAGES)

    fun testUsageViewFromAProtocolImplementationClauseOnTheWalk() =
        onTheWalk { assertUsageLines(PROTOCOL, "def f<caret>oo([], n)", PROTOCOL_USAGES) }

    // --- A callback ---
    fun testCallbackImplementationFirstClause() = assertRenamesAll(CALLBACK, "def f<caret>oo(x, :a)")

    fun testCallbackImplementationSecondClause() = assertRenamesAll(CALLBACK, "def f<caret>oo(x, option),")

    fun testCallback() = assertRenamesAll(CALLBACK, "@callback f<caret>oo(term)")

    fun testCallbackImplementationHead() = assertRenamesAll(CALLBACK, "def f<caret>oo(x, option \\\\")

    fun testCallbackImplementationCall() = assertRenamesAll(CALLBACK, "do: f<caret>oo(x)")

    fun testCallbackImplementationCallWithEveryArgument() = assertRenamesAll(CALLBACK, "do: f<caret>oo(x, :b)")

    fun testUsageViewFromACallbackImplementationHead() =
        assertUsageView(CALLBACK_IMPLEMENTED_TWICE, "def f<caret>oo(x, option \\\\", CALLBACK_USAGES)

    fun testUsageViewFromACallbackImplementationFirstClause() =
        assertUsageView(CALLBACK_IMPLEMENTED_TWICE, "def f<caret>oo(x, :a)", CALLBACK_USAGES)

    fun testUsageViewFromACallbackImplementationSecondClause() =
        assertUsageView(CALLBACK_IMPLEMENTED_TWICE, "def f<caret>oo(x, option),", CALLBACK_USAGES)

    fun testHighlightFromACallbackImplementationHead() =
        assertHighlights(CALLBACK_IMPLEMENTED_TWICE, "def f<caret>oo(x, option \\\\", CALLBACK_HIGHLIGHTS)

    fun testHighlightFromACallbackImplementationClause() =
        assertHighlights(CALLBACK_IMPLEMENTED_TWICE, "def f<caret>oo(x, :a)", CALLBACK_HIGHLIGHTS)

    // --- A delegation ---
    fun testDelegation() = assertRenamesAll(DELEGATION, "defdelegate f<caret>oo(a)")

    fun testDelegationCall() = assertRenamesAll(DELEGATION, "do: f<caret>oo(x)")

    fun testDelegationTargetHead() = assertRenamesAll(DELEGATION, "def f<caret>oo(a, b \\\\")

    fun testDelegationTargetClause() = assertRenamesAll(DELEGATION, "def f<caret>oo(nil, b)")

    // --- Two functions of one name ---
    fun testFunctionWithoutDefaultsBesideAnotherArity() =
        assertRenames(TWO_FUNCTIONS, "def f<caret>oo(a),", TWO_FUNCTIONS.replace("foo(a),", "renamed(a),").replace("foo(1)", "renamed(1)"))

    fun testCallOfAFunctionWithoutDefaultsBesideAnotherArity() =
        assertRenames(TWO_FUNCTIONS, "do: f<caret>oo(1)", TWO_FUNCTIONS.replace("foo(a),", "renamed(a),").replace("foo(1)", "renamed(1)"))

    fun testOtherArityBesideAFunctionWithoutDefaults() =
        assertRenames(TWO_FUNCTIONS, "def f<caret>oo(a, b)", TWO_FUNCTIONS.replace("foo(a, b)", "renamed(a, b)"))

    fun testHeadBesideALargerArity() =
        assertRenames(DEFAULTS_BESIDE_A_LARGER_ARITY, "def f<caret>oo(a, b \\\\", DEFAULTS_BESIDE_A_LARGER_ARITY.replace("foo(a, b", "renamed(a, b").replace("renamed(a, b, c)", "foo(a, b, c)"))

    fun testLargerArityBesideAHead() =
        assertRenames(DEFAULTS_BESIDE_A_LARGER_ARITY, "def f<caret>oo(a, b, c)", DEFAULTS_BESIDE_A_LARGER_ARITY.replace("foo(a, b, c)", "renamed(a, b, c)"))

    // --- Uses inside the clauses ---
    fun testHeadOfARecursiveFunction() = assertRenamesAll(RECURSIVE, "def f<caret>oo(rows, start \\\\")

    fun testCallOfARecursiveFunction() = assertRenamesAll(RECURSIVE, "do: f<caret>oo([])")

    fun testClauseOfARecursiveFunction() = assertRenamesAll(RECURSIVE, "def f<caret>oo([], start)")

    fun testUsageViewFromARecursiveFunctionsHead() = assertUsageView(RECURSIVE, "def f<caret>oo(rows, start \\\\", RECURSIVE_USAGES)

    fun testUsageViewFromACallOfARecursiveFunction() = assertUsageView(RECURSIVE, "do: f<caret>oo([])", RECURSIVE_USAGES)

    fun testUsageViewFromARecursiveFunctionsClause() = assertUsageView(RECURSIVE, "def f<caret>oo([], start)", RECURSIVE_USAGES)

    fun testHighlightFromARecursiveFunctionsHead() =
        assertHighlights(RECURSIVE, "def f<caret>oo(rows, start \\\\", listOf(2, 3, 4, 4, 5, 5, 6, 6, 7, 7, 9, 10))

    // --- Clauses in an `if` ---
    fun testHeadOfAClauseInAnIf() = assertRenamesAll(CLAUSE_IN_AN_IF, "def f<caret>oo(x, option \\\\")

    fun testCallOfAClauseInAnIf() = assertRenamesAll(CLAUSE_IN_AN_IF, "do: f<caret>oo(1)")

    fun testClauseBesideAnIf() = assertRenamesAll(CLAUSE_IN_AN_IF, "def f<caret>oo(x, :a)")

    fun testClauseInAnIf() = assertRenamesAll(CLAUSE_IN_AN_IF, "def f<caret>oo(y, option)")

    fun testUsageViewFromACallbackImplementedInAnIf() =
        assertUsageView(CALLBACK_IMPLEMENTED_IN_AN_IF, "@callback f<caret>oo(term, term)", listOf(9, 16))

    fun testUsageViewFromACallbackImplementedInEachBranch() =
        assertUsageView(CALLBACK_IMPLEMENTED_IN_EACH_BRANCH, "@callback f<caret>oo(term, term)", listOf(9, 11, 15))

    fun testHeadInAnIf() = assertRenamesAll(HEAD_IN_EACH_BRANCH, "def f<caret>oo(a, b \\\\ nil)")

    fun testHeadInAnElse() = assertRenamesAll(HEAD_IN_EACH_BRANCH, "def f<caret>oo(a, b \\\\ :none)")

    fun testCallOfAHeadInEachBranch() = assertRenamesAll(HEAD_IN_EACH_BRANCH, "do: f<caret>oo(1)")

    fun testClauseBelowAHeadInEachBranch() = assertRenamesAll(HEAD_IN_EACH_BRANCH, "def f<caret>oo(:z, c)")

    fun testFunctionBesideAPrivateOneWithDefaults() =
        assertRenamesAll(CALLBACK_IMPLEMENTED_BESIDE_A_PRIVATE_FUNCTION, "def f<caret>oo(a, b), do")

    fun testUsageViewFromACallbackImplementedBesideAPrivateFunctionWithDefaults() =
        assertUsageView(CALLBACK_IMPLEMENTED_BESIDE_A_PRIVATE_FUNCTION, "@callback f<caret>oo(term, term)", listOf(11))

    fun testFunctionWithDefaultsBesideAMacro() = assertRenames(
        FUNCTION_WITH_DEFAULTS_BESIDE_A_MACRO,
        "def f<caret>oo(x \\\\ nil)",
        FUNCTION_WITH_DEFAULTS_BESIDE_A_MACRO.replace("def foo", "def renamed")
    )

    fun testMacroHeadAboveAGuard() = assertRenamesAll(MACRO_HEAD_ABOVE_A_GUARD, "defmacro f<caret>oo(")

    fun testCallOfAMacroHeadAboveAGuard() = assertRenamesAll(MACRO_HEAD_ABOVE_A_GUARD, "do: f<caret>oo(nil)")

    private fun assertRenamesAll(source: String, caret: String) = assertRenames(source, caret, source.replace("foo", "renamed"))

    private fun assertRenames(source: String, caret: String, expected: String) =
        withTheExpanderOn { assertRenamedText(source, caret, expected) }

    private fun assertRenamesAllOnTheWalk(source: String, caret: String) =
        onTheWalk { assertRenamedText(source, caret, source.replace("foo", "renamed")) }

    private fun assertRenamedText(source: String, caret: String, expected: String) {
        configure(source, caret)
        myFixture.renameTargetAtCaret("renamed")

        assertEquals(expected, myFixture.file.text)
    }

    private fun assertUsageView(source: String, caret: String, lines: List<Int>) =
        withTheExpanderOn { assertUsageLines(source, caret, lines) }

    private fun assertUsageLines(source: String, caret: String, lines: List<Int>) {
        configure(source, caret)

        assertEquals(lines, myFixture.usageViewUsagesAtCaret(project).map { (_, range) -> line(source, range.startOffset) }.sorted())
    }

    private fun assertHighlights(source: String, caret: String, lines: List<Int>) = withTheExpanderOn {
        configure(source, caret)
        myFixture.highlightUsagesInFile()

        assertEquals(lines, myFixture.editor.markupModel.allHighlighters.map { line(source, it.startOffset) }.sorted())
    }

    private fun configure(source: String, caret: String) {
        myFixture.configureByText("m.ex", source)
        myFixture.caret(myFixture.file.virtualFile, caret)
    }

    private companion object {
        const val SPECS = "  @spec foo() :: term\n  @spec foo(atom) :: term\n  @spec foo(atom, integer) :: term\n"

        fun bodiless(kind: String, specs: String = ""): String =
            "defmodule M do\n$specs" + """
              $kind foo(a \\ nil, b \\ nil)
              $kind foo(nil, b), do: b
              $kind foo(a, b), do: {a, b}

              def zero, do: foo()
              def one, do: foo(1)
              def two, do: foo(1, 2)
              def zeros, do: &foo/0
              def ones, do: &foo/1
              def twos, do: &foo/2
            """.trimIndent().prependIndent("  ") + "\nend\n"

        val DEFAULTS_ON_THE_FIRST_CLAUSE = """
            defmodule M do
              def foo(a, b \\ nil) when is_list(a), do: {a, b}
              def foo(a, b), do: foo([a], b)

              def one, do: foo(1)
            end
        """.trimIndent()

        val DEFAULTS_ON_A_LATER_CLAUSE = """
            defmodule M do
              def foo([], b), do: b
              def foo(a, b \\ nil), do: {a, b}

              def one, do: foo(1)
            end
        """.trimIndent()

        val IMPLEMENTATION_HELPER = """
            defprotocol P do
              def size(t)
            end

            defimpl P, for: List do
              def size(t), do: foo(t)

              def foo(t, n \\ 0)
              def foo([], n), do: n
              def foo([_ | t], n), do: foo(t, n + 1)
            end
        """.trimIndent()

        val PROTOCOL = """
            defprotocol P do
              def foo(t)
            end

            defimpl P, for: List do
              def foo(t, n \\ 0)
              def foo([], n), do: n
              def foo([_ | t], n), do: foo(t, n + 1)
            end

            defimpl P, for: Map do
              def foo(m), do: map_size(m)
            end

            defmodule C do
              def one(x), do: P.foo(x)
            end
        """.trimIndent()

        val PROTOCOL_USAGES = listOf(6, 8, 12, 16)

        val CALLBACK = """
            defmodule B do
              @callback foo(term) :: term
            end

            defmodule I do
              @behaviour B

              @impl true
              def foo(x, option \\ nil)
              def foo(x, :a), do: x
              def foo(x, option), do: {x, option}

              def one(x), do: foo(x)
              def two(x), do: foo(x, :b)
            end
        """.trimIndent()

        val CALLBACK_IMPLEMENTED_TWICE = """
            defmodule B do
              @callback foo(term) :: term
            end

            defmodule I do
              @behaviour B

              @impl true
              def foo(x, option \\ nil)
              def foo(x, :a), do: x
              def foo(x, option), do: {x, option}

              def one, do: foo(1)
            end

            defmodule J do
              @behaviour B

              @impl true
              def foo(y), do: y

              def two, do: foo(2)
            end
        """.trimIndent()

        val CALLBACK_USAGES = listOf(9, 13, 20, 22)

        val CALLBACK_HIGHLIGHTS = listOf(2, 9, 10, 11, 13, 20, 22)

        val DELEGATION = """
            defmodule T do
              def foo(a, b \\ nil)
              def foo(nil, b), do: b
              def foo(a, b), do: {a, b}
            end

            defmodule D do
              defdelegate foo(a), to: T
              def one(x), do: foo(x)
            end
        """.trimIndent()

        val TWO_FUNCTIONS = """
            defmodule M do
              def foo(a), do: a
              def foo(a, b), do: {a, b}

              def one, do: foo(1)
            end
        """.trimIndent()

        val DEFAULTS_BESIDE_A_LARGER_ARITY = """
            defmodule M do
              def foo(a, b \\ nil)
              def foo(a, b), do: {a, b}
              def foo(a, b, c), do: {a, b, c}
            end
        """.trimIndent()

        val RECURSIVE = """
            defmodule M do
              def foo(rows, start \\ 0)
              def foo([], start), do: start
              def foo([row | rows], start), do: foo(rows, start + row)
              def foo(:c, start), do: &foo/2
              def foo(:d, start), do: foo(start)
              def foo(:e, start), do: &foo/1

              def empty, do: foo([])
              def full, do: foo([], 1)
            end
        """.trimIndent()

        val RECURSIVE_USAGES = listOf(4, 5, 6, 7, 9, 10)

        val CLAUSE_IN_AN_IF = """
            defmodule M do
              def foo(x, option \\ nil)
              def foo(x, :a), do: x

              if true do
                def foo(y, option), do: {y, option}
              end

              def one, do: foo(1)
            end
        """.trimIndent()

        val CALLBACK_IMPLEMENTED_IN_AN_IF = """
            defmodule B do
              @callback foo(term, term) :: term
            end

            defmodule M do
              @behaviour B

              @impl true
              def foo(x, option \\ nil)
              def foo(x, :a), do: x

              if true do
                def foo(y, option), do: {y, option}
              end

              def one, do: foo(1)
            end
        """.trimIndent()

        val HEAD_IN_EACH_BRANCH = """
            defmodule M do
              if true do
                def foo(a, b \\ nil), do: {a, b}
              else
                def foo(a, b \\ :none), do: [a, b]
              end

              def foo(:z, c), do: c
              def one, do: foo(1)
            end
        """.trimIndent()

        val CALLBACK_IMPLEMENTED_IN_EACH_BRANCH = """
            defmodule B do
              @callback foo(term, term) :: term
            end

            defmodule M do
              @behaviour B

              if true do
                def foo(a, b \\ nil), do: {a, b}
              else
                def foo(a, b \\ :none), do: [a, b]
              end

              def foo(:z, c), do: c
              def one, do: foo(1)
            end
        """.trimIndent()

        val CALLBACK_IMPLEMENTED_BESIDE_A_PRIVATE_FUNCTION = """
            defmodule B do
              @callback foo(term, term) :: term
            end

            defmodule M do
              @behaviour B

              if true do
                defp foo(a, b \\ nil), do: {a, b}
              else
                def foo(a, b), do: [a, b]
              end
            end
        """.trimIndent()

        val FUNCTION_WITH_DEFAULTS_BESIDE_A_MACRO = """
            defmodule M do
              if true do
                def foo(x \\ nil), do: x
              else
                defmacro foo(x), do: x
              end
            end
        """.trimIndent()

        val MACRO_HEAD_ABOVE_A_GUARD = """
            defmodule M do
              defmacro foo(a, b \\ nil)
              defguard foo(a, b) when a == b

              def one, do: foo(nil)
            end
        """.trimIndent()
    }
}
