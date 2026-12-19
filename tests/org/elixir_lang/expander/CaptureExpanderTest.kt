package org.elixir_lang.expander

import org.elixir_lang.language_level.ElixirLanguageLevel
import org.elixir_lang.lowering.ElixirAst

/**
 * `&`, over lowered snippets at every supported minor and at the first tag of each version difference. A capture that
 * needs no function lookup expands as the `fn` Elixir rewrites it to, whose parameters, one per distinct `&N`, each take
 * a version; one that needs a lookup isn't ported.
 */
class CaptureExpanderTest : ExpanderTestCase() {
    fun testAListCapture() = assertVersioned("&[&1]", "{} next 1", "{} next 2")

    fun testEachDistinctArgumentTakesAVersion() = assertVersioned("&[&2, &1, &2]", "{} next 2", "{} next 3")

    fun testAPairCapture() = assertVersioned("&{&1, 1}", "{} next 1", "{} next 2")

    fun testAPairOfSequentialArgumentsIsATupleSpecialForm() = assertVersioned("&{&1, &2}", "{} next 2", "{} next 3")

    fun testATupleOfOneArgument() = assertVersioned("&{&1}", "{} next 1", "{} next 2")

    fun testABitstringOfOneArgument() = assertVersioned("&<<&1>>", "{} next 1", "{} next 2")

    fun testAMapCapture() = assertVersioned("&%{a: &1}", "{} next 1", "{} next 2")

    fun testTheIdentityCapture() {
        assertVersioned("& &1", "{} next 1", "{} next 2")
        assertVersioned("&(&1)", "{} next 1", "{} next 2")
    }

    fun testACaptureReadsTheVariablesBeforeIt() = assertVersioned("x = 1\n&{&1, x}", "{x:0} next 2", "{x:0} next 3")

    fun testWhatACaptureBindsIsNotVisibleAfterIt() = assertVersioned("&[y = &1]", "{} next 2", "{} next 3")

    fun testAnFnInsideACapture() = assertVersioned("&(fn x -> &1 end)", "{} next 2", "{} next 4")

    fun testACaptureOfARemoteFunctionOnAVariable() = assertEvery("m = :lists\n&m.reverse/1", "expanded {m:0} next 1")

    fun testACaptureOfARemoteCallOfSequentialArgumentsOnAVariable() =
        assertEvery("m = :lists\n&m.reverse(&1)", "expanded {m:0} next 1")

    fun testACaptureOfARemoteCallOfOtherArgumentsOnAVariable() =
        assertSplit("m = :lists\n&m.reverse(&1, 1)", "1.20.0-rc.5", "expanded {m:0} next 2", "expanded {m:0} next 3")

    fun testACaptureArgumentOutsideACaptureIsAnError() {
        assertEvery("&1", "error capture_arg_outside_of_capture `&1`")
        assertEvery("&0", "error capture_arg_outside_of_capture `&0`")
    }

    fun testANonPositiveArgumentInsideACaptureIsAnError() =
        assertSplit(
            "&[&0]",
            "1.14.0-rc.0",
            "error unallowed_capture_arg `&0`",
            "error invalid_arity_for_capture `&0`"
        )

    fun testAnArgumentWithoutItsPredecessorIsAnError() {
        assertSplit(
            "&(&2)",
            "1.16.0-rc.0",
            "error capture_arg_without_predecessor `&(&2)`",
            "error capture_arg_without_predecessor `&2`"
        )
        assertEvery("&[&2]", "error capture_arg_without_predecessor `&[&2]`")
    }

    fun testAPairWithAGapIsAnErrorAtTheCapture() =
        assertEvery("&{&1, &3}", "error capture_arg_without_predecessor `&{&1, &3}`")

    fun testACallWithAGapIsAnErrorAtTheCaptureBefore1_16AndAtTheCallFrom() {
        val code = "&(\nfoo(&2)\n)"

        assertSplit(
            code,
            "1.16.0-rc.0",
            "error capture_arg_without_predecessor `$code`",
            "error capture_arg_without_predecessor `foo(&2)`"
        )
    }

    fun testACallWithoutArgumentsIsAnErrorAtTheCaptureBefore1_16AndAtTheCallFrom() =
        assertSplit("&foo(1)", "1.16.0-rc.0", "error invalid_args_for_capture `&foo(1)`", "error invalid_args_for_capture `foo(1)`")

    fun testARemoteCallWithoutArgumentsIsAnErrorAtTheCaptureBefore1_14_0_rc_1AndAtTheCallFrom() =
        assertSplit(
            "m = :lists\n&m.reverse(1)",
            "1.14.0-rc.1",
            "error invalid_args_for_capture `&m.reverse(1)`",
            "error invalid_args_for_capture `m.reverse(1)`"
        )

    fun testAMultiLineRemoteCallIsAnErrorOnTheCapturesLineBefore1_14_0_rc_1AndOnTheCallsFrom() =
        assertSplit(
            "x = :lists\n&(\nx.foo(1))",
            "1.14.0-rc.1",
            "error invalid_args_for_capture `&(\nx.foo(1))`",
            "error invalid_args_for_capture `x.foo(1)`"
        )

    fun testARemoteCallWithAnArgumentInItsModuleIsAnErrorAtTheCaptureBefore1_16AndAtTheCallFrom() =
        assertSplit(
            "&(&1).reverse(&3)",
            "1.16.0-rc.0",
            "error capture_arg_without_predecessor `&(&1).reverse(&3)`",
            "error capture_arg_without_predecessor `(&1).reverse(&3)`"
        )

    fun testAnEmptyListIsAnError() = assertEvery("&[]", "error invalid_args_for_capture `&[]`")

    fun testALiteralIsAnError() = assertEvery("&:a", "error invalid_args_for_capture `&:a`")

    fun testAVariableIsAnError() = assertEvery("x = 1\n&x", "error invalid_args_for_capture `&x`")

    fun testABlockIsAnError() = assertEvery("&(1; 2)", "error block_expr_in_capture `&(1; 2)`")

    fun testANestedCaptureIsAnError() = assertEvery("&[&1, &(&2)]", "error nested_capture `&(&2)`")

    fun testACaptureOfACaptureIsAnError() = assertEvery("&(&(&1))", "error nested_capture `&(&1)`")

    fun testAnArityAbove255IsAnError() {
        assertEvery("&foo/256", "error invalid_arity_for_capture `&foo/256`")
        assertEvery("&m.reverse/256", "error invalid_arity_for_capture `&m.reverse/256`")
    }

    fun testACaptureInAPatternIsAnError() {
        assertEvery("(&[&1]) = 1", "error invalid_pattern_in_match `&[&1]`")
        assertEvery("(&1) = 1", "error invalid_pattern_in_match `&1`")
        assertEvery("(&super/1) = 1", "error invalid_pattern_in_match `&super/1`")
    }

    fun testACaptureInAGuardIsAnError() =
        assertEvery("x = 1\ncase x do\ny when &[&1] -> y\nend", "error invalid_expr_in_guard `&[&1]`")

    /** With nothing imported, a capture by name in a module body is of a local function, which it can't have. */
    fun testACaptureThatNeedsALookup() {
        assertEvery("&foo/1", "error undefined_local_capture `&foo/1`")
        assertEvery("&:erlang.abs/1", "expanded {} next 0")
        assertEvery("&__MODULE__.abs/1", "expanded {} next 0")
        assertEvery("&foo(&1)", "error undefined_local_capture `&foo(&1)`")
        assertEvery("&(&1 + &2)", "error undefined_local_capture `&(&1 + &2)`")
        assertEvery("&super(&1)", "error invalid_expr_in_scope `&super(&1)`")
        assertEvery("&super/1", "error invalid_expr_in_scope `&super/1`")
    }

    fun testACapturesBodyIsExpandedAsAnFnBody() = assertEvery("&(&1 + 1)", "error undefined_function `&1 + 1`")

    /** A block of one expression, which source never lowers to, captures that expression. */
    fun testABlockOfOneExpression() {
        val code = "&[&1]"

        assertEquals(
            LEVELS.joinToString("\n") { "$it: expanded {} next " + if (isBefore(it, "1.20.0-rc.5")) 1 else 2 },
            LEVELS.joinToString("\n") { version ->
                val level = ElixirLanguageLevel.of(version)
                val capture = lower(code, level) as ElixirAst.Call
                val list = capture.arguments!!.single()
                val ast = ElixirAst.Call(capture.meta, capture.callee, listOf(ElixirAst.Block(list.meta, listOf(list))))

                "$version: " + render(code, Expander.expand(ast, ExState.empty(level), Env.empty(level, NO_KERNEL), level, NO_EXPORTS, NO_STRUCTS, NO_APP_ENV))
            }
        )
    }

    /** A variable in a macro's context, which only macro output has, keeps that context inside a capture. */
    fun testAVariableInAMacrosContextKeepsItInsideACapture() {
        val code = "&[&1, x]"

        assertEquals(
            LEVELS.joinToString("\n") { "$it: expanded {x:0} next " + if (isBefore(it, "1.20.0-rc.5")) 2 else 3 },
            LEVELS.joinToString("\n") { version ->
                val level = ElixirLanguageLevel.of(version)
                val capture = lower(code, level) as ElixirAst.Call
                val list = capture.arguments!!.single() as ElixirAst.ListNode
                val (argument, x) = list.elements.map { it as ElixirAst.Call }
                val inKernel = ElixirAst.Call(x.meta, x.callee, null, ElixirAst.VariableContext.Atom("Kernel"))
                val ast = ElixirAst.Call(
                    capture.meta,
                    capture.callee,
                    listOf(ElixirAst.ListNode(list.meta, listOf(argument, inKernel))),
                )
                val state = ExState.empty(level)
                    .copy(read = mapOf(Variable("x", Variable.Context.Atom("Kernel")) to 0), version = 1)
                val env = Env.empty(level, NO_KERNEL)

                "$version: " + render(code, Expander.expand(ast, state, env, level, NO_EXPORTS, NO_STRUCTS, NO_APP_ENV))
            }
        )
    }

    /*
     * Where a capture raises before it expands any of its operands, what it holds was read in the env the capture was
     * entered in; once a remote capture's module part is expanded, it was not.
     */

    fun testABlockRaisesBeforeItsOperands() = assertRaisesBeforeItsOperands("&(1; 2)")

    fun testAnArgumentOutsideACaptureRaisesBeforeItsOperands() = assertRaisesBeforeItsOperands("&1")

    fun testALiteralRaisesBeforeItsOperands() = assertRaisesBeforeItsOperands("&:a")

    fun testAnArityAbove255RaisesBeforeItsOperands() = assertRaisesBeforeItsOperands("&foo/256")

    fun testARemoteArityAbove255RaisesBeforeItsOperands() = assertRaisesBeforeItsOperands("&m.reverse/256")

    fun testANestedCaptureRaisesBeforeItsOperands() = assertRaisesBeforeItsOperands("&[&1, &(&2)]")

    fun testANonPositiveArgumentRaisesBeforeItsOperands() = assertRaisesBeforeItsOperands("&[&0]")

    fun testACallWithoutCaptureArgumentsRaisesBeforeItsOperands() = assertRaisesBeforeItsOperands("&foo(1)")

    fun testAnArgumentWithoutItsPredecessorRaisesBeforeItsOperands() = assertRaisesBeforeItsOperands("&foo(&2)")

    fun testACaptureOfALocalOutsideAFunctionRaisesBeforeItsOperands() = assertRaisesBeforeItsOperands("&foo/1")

    fun testANestedCaptureInARemoteCapturesModuleRaisesBeforeItsOperands() =
        assertRaisesBeforeItsOperands("&(&:lists.reverse/1).f(&1)")

    fun testARemoteCaptureRaisesAfterItsModuleIsExpanded() =
        assertRaisesBeforeItsOperands("&:lists.reverse(&2)", before = false)

    fun testARemoteCaptureOnAVariableRaisesAfterItsModuleIsExpanded() =
        assertRaisesBeforeItsOperands("m = :lists\n&m.reverse(&2)", before = false)

    /** [code] raises at every level in [LEVELS], [before] any of its capture's operands is expanded or not. */
    private fun assertRaisesBeforeItsOperands(code: String, before: Boolean = true) =
        assertEquals(
            LEVELS.joinToString("\n") { "$it: $before" },
            LEVELS.joinToString("\n") { version ->
                val expansion = expand(code, version)

                "$version: " + ((expansion as? Expansion.Error)?.beforeOperands ?: render(code, expansion))
            }
        )

    /** [code] expands to `expanded [before]` before 1.20.0-rc.5, and to `expanded [from]` from it. */
    private fun assertVersioned(code: String, before: String, from: String) =
        assertSplit(code, "1.20.0-rc.5", "expanded $before", "expanded $from")
}
