package org.elixir_lang.expander

import org.elixir_lang.NameArity
import org.elixir_lang.declaration.NamedFunction
import org.elixir_lang.language_level.ElixirLanguageLevel
import org.elixir_lang.lowering.ElixirAst

/**
 * A `quote`'s run-time options, which its prelude binds as variables in the `elixir_quote` context, and the trace
 * events of the imports it quotes. Each expansion renders its variables with their contexts, then the dispatches and
 * quoted imports in the order the observer is told of them.
 */
class QuotePreludeExpanderTest : ExpanderTestCase() {
    override val exports: Exports = Exports { module ->
        when (module) {
            "Elixir.String" ->
                ModuleExports.Present(listOf(NameArity("length", 1), NameArity("trim", 1)), emptyList(), hasInfo = true)
            "Elixir.Access" -> ModuleExports.Present(listOf(NameArity("get", 2)), emptyList(), hasInfo = true)
            else -> ModuleExports.Absent
        }
    }

    override val kernel = KernelImports(
        functions = listOf(
            NameArity("/", 2),
            NameArity("context", 0),
            NameArity("inspect", 1),
            NameArity("inspect", 2),
            NameArity("is_atom", 1),
            NameArity("line", 0),
        ),
        macros = listOf(NameArity("and", 2), NameArity("if", 2), NameArity("is_nil", 1)),
    )

    override val module: String = "Elixir.Case"

    // The prelude

    fun testADynamicLineIsBoundInTheQuotesContext() =
        assertEvery("l = 3\nquote(line: l, do: x)", "expanded {l/nil:0 line/elixir_quote:1} next 2; $VALIDATE")

    /** The prelude's call is given the option as expanded, so Elixir expands it again. */
    fun testADynamicContextIsBoundAfterItsValueBindsAgain() =
        assertEvery("quote(context: c = Foo, do: x)", "expanded {c/nil:1 context/elixir_quote:2} next 3; $VALIDATE")

    fun testADynamicFileIsBoundInTheQuotesContext() =
        assertEvery("f = \"x.ex\"\nquote(file: f, do: x)", "expanded {f/nil:0 file/elixir_quote:1} next 2; $VALIDATE")

    fun testTheFileIsBoundBeforeTheLine() =
        assertEvery(
            "l = 3\nf = \"x.ex\"\nquote(line: l, file: f, do: x)",
            "expanded {f/nil:1 file/elixir_quote:2 l/nil:0 line/elixir_quote:3} next 4; $VALIDATE, $VALIDATE",
        )

    fun testAnInvalidLineIsValidatedAtRunTime() =
        assertEvery("l = :bad\nquote(line: l, do: 1)", "expanded {l/nil:0 line/elixir_quote:1} next 2; $VALIDATE")

    fun testALiteralLineThatIsNoLineIsValidatedAtRunTime() =
        assertEvery("quote(line: :bad, do: 1)", "expanded {line/elixir_quote:0} next 1; $VALIDATE")

    fun testANilContextIsValidatedAtRunTime() =
        assertEvery("quote(context: nil, do: x)", "expanded {context/elixir_quote:0} next 1; $VALIDATE")

    /** Before 1.17 `bind_quoted`'s values are expanded a second time, after the prelude. */
    fun testBindQuotedValuesBindAgainAfterThePreludeBefore1_17() =
        assertSplit(
            "quote(context: c = Foo, bind_quoted: [b: z = 2], do: b)",
            "1.17.0-rc.0",
            "expanded {c/nil:2 context/elixir_quote:3 z/nil:4} next 5; $VALIDATE",
            "expanded {c/nil:2 context/elixir_quote:3 z/nil:1} next 4; $VALIDATE",
        )

    /** Elixir expands the prelude's value, a call's included, a second time. */
    fun testADynamicValueHoldingACallIsExpandedAgain() =
        assertEvery(
            "quote(file: f = String.trim(\"x.ex\"), do: x)",
            "expanded {f/nil:1 file/elixir_quote:2} next 3; $TRIM, $VALIDATE, $TRIM",
        )

    fun testACallAsALineIsExpandedAgain() =
        assertEvery(
            "quote(line: String.length(\"a\"), do: x)",
            "expanded {line/elixir_quote:0} next 1; $LENGTH, $VALIDATE, $LENGTH",
        )

    /** A field access is a remote call on a variable, which traces nothing. */
    fun testAFieldAccessAsALineIsExpandedAgain() =
        assertEvery("m = %{line: 1}\nquote(line: m.line, do: x)", "expanded {line/elixir_quote:1 m/nil:0} next 2; $VALIDATE")

    fun testAFieldOfTheCallerAsALineIsExpandedAgain() =
        assertEquals(
            LEVELS.joinToString("\n") { "$it: expanded {line/elixir_quote:0} next 1; $VALIDATE" },
            LEVELS.joinToString("\n") { "$it: " + expandAndRender("quote(line: __CALLER__.line, do: x)", it, caller = true) },
        )

    fun testAnAccessAsALineIsExpandedAgain() =
        assertEvery(
            "o = [line: 1]\nquote(line: o[:line], do: x)",
            "expanded {line/elixir_quote:1 o/nil:0} next 2; $ACCESS_GET, $VALIDATE, $ACCESS_GET",
        )

    fun testACallThatBindsAsALineIsExpandedAgain() =
        assertEvery(
            "quote(line: l = String.length(\"a\"), do: x)",
            "expanded {l/nil:1 line/elixir_quote:2} next 3; $LENGTH, $VALIDATE, $LENGTH",
        )

    /** The second pass is of the macro's expansion, a `case` on a literal, which traces nothing and takes a version. */
    fun testAMacroAsALineIsExpandedAgain() =
        assertSplit(
            "quote(line: if(true, do: 1), do: x)",
            "1.20.0-rc.5",
            "expanded {line/elixir_quote:0} next 1; imported_macro Elixir.Kernel.if/2, $VALIDATE",
            "expanded {line/elixir_quote:2} next 3; imported_macro Elixir.Kernel.if/2, $VALIDATE",
        )

    fun testABindQuotedValueHoldingACallIsExpandedAgainBefore1_17() =
        assertSplit(
            "quote(bind_quoted: [b: String.length(\"a\")], do: b)",
            "1.17.0-rc.0",
            "expanded {} next 0; $LENGTH, $LENGTH",
            "expanded {} next 0; $LENGTH",
        )

    fun testAFieldAccessAsABindQuotedValue() =
        assertEvery("m = %{x: 1}\nquote(bind_quoted: [b: m.x], do: b)", "expanded {m/nil:0} next 1; no events")

    /**
     * Before 1.15 an undefined variable is expanded as a local call, which dispatches to its import, so the second pass
     * is of a remote call.
     */
    fun testAnUndefinedVariableAsAValueIsExpandedAgainAsACallBefore1_15() =
        assertSplit(
            "quote(line: context, do: x)",
            "1.15.0-rc.0",
            "expanded {line/elixir_quote:0} next 1; $CONTEXT, $VALIDATE, $REMOTE_CONTEXT",
            "error undefined_var `context`; no events",
        )

    fun testAPseudoVariableAsABindQuotedValueIsNoCall() =
        assertEvery("quote(bind_quoted: [m: __MODULE__], do: m)", "expanded {} next 0; no events")

    /** From 1.13 a variable whose metadata says `if_undefined: :apply` is expanded as a local call in every mode. */
    fun testAnUndefinedVariableToApplyAsAValueIsExpandedAgainAsACall() =
        withKeys("context" to listOf(entry("if_undefined", atom("apply")))) {
            assertEvery(
                "quote(line: context, do: x)",
                "expanded {line/elixir_quote:0} next 1; $CONTEXT, $VALIDATE, $REMOTE_CONTEXT",
            )
        }

    /** Elixir runs the prelude once, so a write its value makes is made once. */
    fun testAWriteInAValueExpandedAgainIsMadeOnce() =
        assertWritesOnce(
            """
            defmodule A do
              quote(line: (Module.put_attribute(__MODULE__, :a, 1); 3), do: x)
            end
            """,
        )

    /** Before 1.17 Elixir's second pass expands a `bind_quoted` value as the first gave it, so a macro in it runs once. */
    fun testAMacroInABindQuotedValueRunsOnce() =
        assertWritesOnce(
            """
            defmodule M do
              defmacro value do
                Module.put_attribute(__CALLER__.module, :a, 1)
                3
              end
            end

            defmodule A do
              require M
              quote(bind_quoted: [x: M.value()], do: x)
            end
            """,
        )

    /** Elixir's second expansion is of the first one's result, so the source is left once. */
    fun testTheSecondExpansionOfAValueIsNotObserved() =
        assertLeftOnce("quote(context: c = Foo, bind_quoted: [b: z = 2], do: b)", "c = Foo", "z = 2")

    fun testTheSecondExpansionOfAValueHoldingACallIsNotObserved() =
        assertLeftOnce(
            "quote(file: f = String.trim(\"x\"), bind_quoted: [b: z = String.length(\"a\")], do: b)",
            "f = String.trim(\"x\")",
            "z = String.length(\"a\")",
        )

    /** `{Key, Meta, elixir_quote}` has the quote's metadata, so the counter linify gives the quote is its context. */
    fun testThePreludeOfAQuoteWithACounterBindsInTheCountersContext() =
        withKeys("quote(line: l, do: x)" to listOf(counter(1))) {
            assertEvery("l = 3\nquote(line: l, do: x)", "expanded {l/nil:0 line/{Elixir.Case,1}:1} next 2; $VALIDATE")
        }

    /** `do_quote_call` quotes the context, here the variable the prelude binds, and so traces its import. */
    fun testADynamicContextIsQuotedInAnUnquotedCall() {
        val code = "c = Foo\nquote(context: c, do: Bar.unquote(:f)(1))"

        assertEquals(
            LEVELS.joinToString("\n") { version ->
                "$version: " + if (isBefore(version, "1.14.0-rc.0")) {
                    "imported_function Elixir.Kernel.context/0"
                } else {
                    "imported_quoted Elixir.Kernel.context [0]"
                }
            },
            LEVELS.joinToString("\n") { version ->
                val events = mutableListOf<String>()

                expand(code, version, observer(events, dispatches = false))

                "$version: " + events.joinToString()
            },
        )
    }

    /** Before 1.13 `do_quote_call` quotes the call's metadata, which holds the line the prelude binds, ahead of the rest. */
    fun testADynamicLineIsQuotedInAnUnquotedCallsMetadataBefore1_13() {
        val code = "c = Foo\nl = 3\nquote(context: c, line: l, do: Bar.unquote(:f)(1))"

        assertEquals(
            LEVELS.joinToString("\n") { version ->
                "$version: " + when {
                    isBefore(version, "1.13.0-rc.0") ->
                        "imported_function Elixir.Kernel.line/0, imported_function Elixir.Kernel.context/0"
                    isBefore(version, "1.14.0-rc.0") -> "imported_function Elixir.Kernel.context/0"
                    else -> "imported_quoted Elixir.Kernel.context [0]"
                }
            },
            LEVELS.joinToString("\n") { version ->
                val events = mutableListOf<String>()

                expand(code, version, observer(events, dispatches = false))

                "$version: " + events.joinToString()
            },
        )
    }

    /** `{'__block__', [], Prelude ++ [Quoted]}`. */
    fun testAQuoteWithAPreludeIsABlock() =
        assertEquals(
            LEVELS.joinToString("\n") { "$it: $NODE" },
            LEVELS.joinToString("\n") { "$it: " + (expand("quote(line: :bad, do: 1)", it) as Expansion.Expanded).value },
        )

    /** `{'{}', [], ['__block__', [], Bindings ++ [Quoted]]}`. */
    fun testAQuoteWithBindQuotedIsABlock() =
        assertEquals(
            LEVELS.joinToString("\n") { "$it: $NODE" },
            LEVELS.joinToString("\n") { version ->
                "$version: " + (expand("quote(bind_quoted: [a: 1], do: true)", version) as Expansion.Expanded).value
            },
        )

    /** From 1.20 a quote outside a pattern or guard is `:elixir_quote.validate_quote(EBlock)`. */
    fun testAQuoteIsAValidatedNodeFrom1_20() =
        assertEquals(
            LEVELS.joinToString("\n") { "$it: ${isBefore(it, "1.20.0")}" },
            LEVELS.joinToString("\n") { "$it: " + ((expand("quote(do: 1)", it) as Expansion.Expanded).value != NODE) },
        )

    // Quoted imports

    fun testQuotedImportsAreTracedLastArgumentFirst() =
        assertSplit(
            "quote(do: is_atom(1) and is_nil(2))",
            "1.14.0-rc.0",
            "expanded {} next 0; imported_macro Elixir.Kernel.and/2, imported_macro Elixir.Kernel.is_nil/1, " +
                "imported_function erlang.is_atom/1",
            "expanded {} next 0; imported_quoted Elixir.Kernel.and [2], imported_quoted Elixir.Kernel.is_nil [1], " +
                "imported_quoted Elixir.Kernel.is_atom [1]",
        )

    fun testAQuotedCaptureTracesItsImportAndThenItsArguments() =
        assertSplit(
            "quote(do: &inspect/1)",
            "1.14.0-rc.0",
            "expanded {} next 0; imported_function Elixir.Kernel.inspect/1, imported_function erlang.//2",
            "expanded {} next 0; imported_function Elixir.Kernel.inspect/1, imported_quoted Elixir.Kernel./ [2], " +
                "imported_quoted Elixir.Kernel.inspect [1, 2]",
        )

    fun testAQuotedNameTracesEveryArityFrom1_14() =
        assertSplit(
            "quote(do: inspect)",
            "1.14.0-rc.0",
            "expanded {} next 0; no events",
            "expanded {} next 0; imported_quoted Elixir.Kernel.inspect [1, 2]",
        )

    /** From 1.17 the prelude is expanded before the body is quoted. */
    fun testTheBodyIsQuotedBeforeThePreludeBefore1_17() {
        val boundaries = listOf("1.14.0-rc.0", "1.17.0-rc.0")

        assertLevels(
            "l = 3\nquote(line: l, do: is_atom(1))",
            (LEVELS + boundaries).sortedBy { ElixirLanguageLevel.of(it).elixir },
        ) { version ->
            val imported = if (isBefore(version, "1.14.0-rc.0")) {
                "imported_function erlang.is_atom/1"
            } else {
                "imported_quoted Elixir.Kernel.is_atom [1]"
            }
            val events = if (isBefore(version, "1.17.0-rc.0")) "$imported, $VALIDATE" else "$VALIDATE, $imported"

            "expanded {l/nil:0 line/elixir_quote:1} next 2; $events"
        }
    }

    // Helpers

    override fun expandAndRender(code: String, version: String): String = expandAndRender(code, version, caller = false)

    /** As [expandAndRender], in a macro's body, where `__CALLER__` can be read, when [caller]. */
    private fun expandAndRender(code: String, version: String, caller: Boolean): String {
        val events = mutableListOf<String>()
        val level = ElixirLanguageLevel.of(version)
        val expansion = expand(code, level, observer(events, dispatches = true), ExState.empty(level).copy(caller = caller))

        return "${render(code, expansion)}; ${events.joinToString().ifEmpty { "no events" }}"
    }

    /** [code]'s module `A` writes its attribute `a` once at every level. */
    private fun assertWritesOnce(code: String) =
        assertEquals(
            LEVELS.joinToString("\n") { "$it: [a]" },
            LEVELS.joinToString("\n") { version ->
                val level = ElixirLanguageLevel.of(version)
                val file = Expander.expandFile(
                    lower(code.trimIndent(), level),
                    Env.empty(level, AttributeFixtures.KERNEL),
                    level,
                    AttributeFixtures.EXPORTS,
                    structs,
                    NO_APP_ENV,
                )
                val module = file.modules.single { it.module == "Elixir.A" }

                "$version: ${module.attributes.effects.mapNotNull { (it.effect as? Effect.Write)?.name }}"
            },
        )

    /** Each of [values], the sources of [code]'s option values, is left once at every level. */
    private fun assertLeftOnce(code: String, vararg values: String) =
        assertEquals(
            LEVELS.joinToString("\n") { version -> "$version: " + values.joinToString { "$it left 1" } },
            LEVELS.joinToString("\n") { version ->
                val left = mutableMapOf<String, Int>()

                expand(code, version, object : ExpansionObserver {
                    override fun entering(node: ElixirAst, state: ExState, env: Env) {}

                    override fun left(node: ElixirAst, expansion: Expansion) {
                        left.merge(node.meta.origin.substring(code), 1, Int::plus)
                    }
                })

                "$version: " + values.joinToString { "$it left ${left[it]}" }
            },
        )

    /** Adds to [events] each quoted import, and each dispatch when [dispatches], in the order it is told of them. */
    private fun observer(events: MutableList<String>, dispatches: Boolean) =
        object : ExpansionObserver {
            override fun entering(node: ElixirAst, state: ExState, env: Env) {}

            override fun dispatched(node: ElixirAst, dispatch: Dispatch, called: NamedFunction) {
                if (dispatches) events.add(render(dispatch))
            }

            override fun quotedImport(
                node: ElixirAst,
                kind: QuotedImportKind,
                module: String,
                name: String,
                arities: List<Int>,
            ) {
                val event = kind.name.lowercase()

                events.add(
                    if (kind == QuotedImportKind.IMPORTED_QUOTED) {
                        "$event $module.$name $arities"
                    } else {
                        "$event $module.$name/${arities.single()}"
                    }
                )
            }
        }

    /** As [ExpanderTestCase.render], with each variable's context. */
    override fun render(code: String, expansion: Expansion): String =
        when (expansion) {
            is Expansion.Expanded -> {
                val state = expansion.state
                val read = state.read.entries
                    .sortedWith(compareBy(VARIABLE_ORDER) { it.key })
                    .joinToString(" ") { (variable, version) ->
                        "${variable.name}/${context(variable.context)}:$version"
                    }

                "expanded {$read} next ${state.version}"
            }
            else -> super.render(code, expansion)
        }

    private fun context(context: Variable.Context): String =
        when (context) {
            is Variable.Context.Atom -> context.text
            is Variable.Context.Counter -> when (val counter = context.counter) {
                is Env.Counter.InModule -> "{${counter.module},${counter.n}}"
                is Env.Counter.Unique -> "${counter.n}"
            }
        }

    private companion object {
        const val VALIDATE = "remote_function elixir_quote.validate_runtime/2"
        const val TRIM = "remote_function Elixir.String.trim/1"
        const val LENGTH = "remote_function Elixir.String.length/1"
        const val ACCESS_GET = "remote_function Elixir.Access.get/2"
        const val CONTEXT = "imported_function Elixir.Kernel.context/0"
        const val REMOTE_CONTEXT = "remote_function Elixir.Kernel.context/0"
    }
}
