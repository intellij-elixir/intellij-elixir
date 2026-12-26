package org.elixir_lang.expander

import org.elixir_lang.language_level.ElixirLanguageFeature.BITSTRING_SIZE_EXPANDED_AS_GUARD
import org.elixir_lang.language_level.ElixirLanguageFeature.DEFSTRUCT_ESCAPES_STRUCT
import org.elixir_lang.language_level.ElixirLanguageFeature.FIELD_OF_NON_MAP_RAISES_BADKEY
import org.elixir_lang.language_level.ElixirLanguageFeature.FIELD_OF_NON_MAP_RAISES_BADMAP
import org.elixir_lang.language_level.ElixirLanguageFeature.MAP_UPDATE_RAISES_WHERE_DISCARDED
import org.elixir_lang.language_level.ElixirLanguageFeature.UNDEFINED_VARIABLE_RAISES

/**
 * A macro called where the code's shape is read: a generator's pattern, a map's pairs, a segment. Each row's code runs in
 * a function another file calls, and as statements of a module's body, and answers as the same code with the macro's
 * output written in place of the call.
 */
class MacroOutputInCodeHeavyTest : ProjectFilesHeavyTestCase() {
    fun testAMacroWhereAShapeIsRead() = assertRows(
        buildList {
            add(Row("a generator's variable", "l = for Pats.bind() <- [e], do: n\nlength(l)", NOT_KNOWN, "1"))
            add(Row("a map's pair", "_ = e\nm = %{Pats.pair()}\nMap.get(m, :a)", "1", "1"))
            // Before, a struct's value isn't known however its pairs are written.
            val struct = if (DEFSTRUCT_ESCAPES_STRUCT.isSufficient(legLevel())) "1" else "unknown"
            add(Row("a struct's pair", "_ = e\nm = %S{Pats.pair()}\nMap.get(m, :a)", "1", struct))
            add(Row("a map pattern's pair", "%{Pats.pair()} = e\n:matched", "%{a: 1}", ":matched"))
            add(Row("a struct pattern's pair", "%S{Pats.pair()} = e\n:matched", "%{__struct__: S, a: 1}", ":matched"))
            add(Row("a generator's segment", "n = -1\nl = for Pats.seg() <- [e], do: :x\nlength(l)", NOT_KNOWN, "0"))
            if (!MAP_UPDATE_RAISES_WHERE_DISCARDED.isSufficient(legLevel())) addAll(discardedUpdates(":went_on"))
        },
    )

    fun testAPatternThatNamesItsModule() {
        val rows = listOf(
            "case e do\n  __MODULE__ -> :matched\n  _ -> :other\nend" to "MODULE",
            "%{__struct__: __MODULE__} = e\n:matched" to "%{__struct__: MODULE, a: 1}",
            // Elixir refuses it in the body of the module whose struct it is.
            "%__MODULE__{a: a} = e\na" to "%{__struct__: MODULE, a: :matched}",
        )

        assertCases(
            rows.map { (code, given) ->
                Case(
                    "$code, in a function",
                    "defstruct [:a]\ndef f(e) do\n${code.prependIndent("  ")}\nend",
                    ":matched",
                    "@got Callee.f(${given.replace("MODULE", "Callee")})",
                )
            } + rows.dropLast(1).map { (code, given) ->
                Case("$code, in a body", "", ":matched", "e = ${given.replace("MODULE", "M")}\n@got (\n${code.prependIndent("  ")}\n)")
            },
        )
    }

    /** Elixir refuses the code before 1.14. */
    fun testASegmentsSizeByAnOperator() {
        if (!BITSTRING_SIZE_EXPANDED_AS_GUARD.isSufficient(legLevel())) return

        assertRows(
            listOf("Bitwise.bsl(n, 1)", "Bitwise.bsl(Bitwise.bsl(n, 0), 1)", "Bitwise.bsl(n, 0) + 2", ":erlang.+(n, 2)").map { size ->
                Row(
                    "a size of $size",
                    "n = 2\nr = for <<1::size($size), y::4 <- e>>, reduce: 0, do: (acc -> acc + y)\nr",
                    "<<2::4, 5::4, 1::4, 7::4>>",
                    "7",
                )
            },
        )
    }

    fun testWhatWasRight() = assertRows(
        buildList {
            add(Row("a match's variable", "Pats.bind() = e\nlength([n])", NOT_KNOWN, "1"))
            add(Row("a match's underscore", "Pats.blank() = e\n:went_on", NOT_KNOWN, ":went_on"))
            add(Row("a map pattern's key", "k = :a\n%{Pats.key() => v} = e\nv", "%{a: 1}", "1"))
            add(Row("an else's variable", "r = with {:ok, x} <- e do\n  x\nelse\n  Pats.bind() -> n\nend\nr", "3", "3"))
            if (MAP_UPDATE_RAISES_WHERE_DISCARDED.isSufficient(legLevel())) addAll(discardedUpdates("raises Elixir.KeyError"))
        },
    )

    /** An attribute's value is read before the atom it holds is asked for by its name. */
    fun testAnAttributesAtomsAreSeen() {
        val read = "String.to_existing_atom(\"attribute\" <> \"_key\")"

        assertCases(
            listOf(":attribute_key", "%{attribute_key: 1}", "{1, 2, :attribute_key}").map { value ->
                Case("$value read", "@m $value\ndef f(_e) do\n  _ = @m\n  $read\nend", ":attribute_key")
            } + Case(
                "{1, 2, :attribute_key} matched",
                "@m {1, 2, :attribute_key}\ndef f(e) do\n  try do\n    @m = {1, 2, e}\n  rescue\n    MatchError -> :badmatch\n  end\n\n  $read\nend",
                ":attribute_key",
            ),
        )
    }

    /** Elixir refuses the code from 1.15. */
    fun testAMacroCalledWithoutParentheses() {
        if (UNDEFINED_VARIABLE_RAISES.isSufficient(legLevel())) return

        assertRows(
            listOf(
                Row("alone", "_ = e\nimport Pats\none", "1", "1"),
                Row("as a map's pair", "_ = e\nimport Pats\nm = %{pair}\nMap.get(m, :a)", "1", "1"),
                Row("in a call", "import Pats\nx = [one, e]\nhd(x)", "2", "1"),
                Row("a function", "_ = e\nimport S, only: [given: 0]\nx = {given, 1}\nelem(x, 0)", "1", "5"),
            ),
        )
    }

    fun testAFieldOfAValue() {
        val raised = when {
            FIELD_OF_NON_MAP_RAISES_BADMAP.isSufficient(legLevel()) -> "{:badmap, {1, 2, 3}}"
            FIELD_OF_NON_MAP_RAISES_BADKEY.isSufficient(legLevel()) -> "{:badkey, :a, {1, 2, 3}}"
            else -> ":badarg"
        }

        assertCases(
            listOf(
                Case("a macro's __ENV__, in a function", "def f(_e), do: Pats.env().module", "Callee"),
                Case("a macro's __ENV__, in a body", "", "M", "@got Pats.env().module"),
                Case(
                    "a tuple",
                    "@t {1, 2, 3}\ndef f(_e) do\n  try do\n    @t.a\n  catch\n    :error, reason -> reason\n  end\nend",
                    raised,
                ),
            ),
        )
    }

    /** Only a list written before the last argument is options: one a macro gives there is a filter or a clause. */
    fun testAListBeforeTheOptions() {
        assertRows(
            listOf(
                Row("a filter", "r = for x <- [e, e], Pats.options(), do: x\nr", "1", "[1, 1]"),
                Row("options as written", "r = for x <- [e, e], [uniq: true], do: x\nr", "1", "[1]"),
                Row("a with's clause", "r = with {:ok, x} <- e, Pats.clauses(), do: x\nr", "3", "3"),
            ),
        )
        assertCases(
            listOf(
                Case("an attribute as a filter, in a function", "@kw [uniq: true]\ndef f(e), do: (for x <- [e, e], @kw, do: x)", "[3, 3]"),
                Case("an attribute as a filter, in a body", "", "[3, 3]", "@kw [uniq: true]\n@got (for x <- [3, 3], @kw, do: x)"),
            ),
        )
    }

    fun testAWithClauseThatCantFail() = assertCases(
        listOf(
            "with x <- e, do: x" to "3",
            "with(x <- e, do: x, else: (_ -> :else))" to "3",
            "with x <- e, y <- x + 1, do: y" to "4",
            "with {:ok, x} = e, do: x" to ":badmatch",
            "with x <- e, {:ok, y} = x, do: y" to ":badmatch",
            "with x <- e, {:ok, y} <- x, do: y" to "3",
            "with Pats.bind() <- e, do: n" to "3",
            "with x <- Pats.sum(e, 1), do: x" to "4",
        ).flatMap { (code, expected) ->
            listOf(
                Case(code, "def f(e) do\n  try do\n    $code\n  rescue\n    MatchError -> :badmatch\n  end\nend", expected),
                Case("$code, in a body", "", expected, "e = 3\n@got (try do\n  $code\nrescue\n  MatchError -> :badmatch\nend)"),
            )
        },
    )

    /**
     * A macro's expansion stops at the call of one nobody can run, so what follows it was never reached. A later function
     * of the module runs the macro.
     */
    fun testWhatTheExpansionNeverReached() {
        for (code in listOf("h()", "Pats.one()", "Pats", "[Pats.one(), {h(), 2}]")) {
            val body = "def h(), do: 1\ndefmacro f(e) do\n  case e do\n    0 -> Pats.strange()\n    _ -> $code\n  end\nend\n" +
                "def used(), do: f(3)\n@got 1"
            val declined = expanded(Case(code, "", "1", body)).opaque.mapNotNull { it.declined }

            assertTrue("$code: $declined", declined.any { "its expansion didn't reach" in it })
        }

        val module = "defmacro f(e) do\n  case e do\n    0 -> Pats.strange()\n    _ -> __MODULE__\n  end\nend\ndef used(), do: f(3)\n@got 1"
        val declined = expanded(Case("__MODULE__", "", "1", module)).opaque.mapNotNull { it.declined }

        assertTrue("$declined", declined.none { "__MODULE__" in it })
    }

    fun testADefaultArity() = assertCases(
        listOf(
            "def f(e, x \\\\ Pats.one()), do: e + x" to "4",
            "def f(e, x \\\\ Pats.pair()), do: elem(x, 1) + e" to "4",
            "def f(e, x \\\\ Pats.sum(1, 2)), do: e + x" to "6",
            "def f(x \\\\ Pats.sum(1, 2), e), do: x * 10 + e" to "33",
            "def f(e, x \\\\ Pats.one(), y \\\\ Pats.sum(4, 5)), do: e + x * 10 + y * 100" to "913",
            "defmacro f(e, x \\\\ Pats.sum(1, 2)), do: e + x" to "6",
        ).map { (code, expected) -> Case(code, code, expected) },
    )

    /** A map update of a key the map hasn't, whose value nothing reads. */
    private fun discardedUpdates(expected: String) = listOf(
        Row("an update as a statement", "Pats.bump(e)\n:went_on", "%{}", expected),
        Row("an update matched with an underscore", "Pats.blank() = %{e | nope: 1}\n:went_on", "%{}", expected),
    )

    private fun assertRows(rows: List<Row>) = assertCases(rows.flatMap { listOf(it.inAFunction(), it.inABody()) })

    private fun assertCases(cases: List<Case>) = assertEquals(
        cases.joinToString("\n") { "${it.name}: ${it.expected}" },
        cases.joinToString("\n") { "${it.name}: ${got(expanded(it), "got")}" },
    )

    private fun expanded(case: Case): ExpansionResult {
        val root = project(
            "lib/pats.ex" to PATS,
            "lib/s.ex" to "defmodule S do\n  defstruct [:a]\n  def given(), do: 5\nend\n",
            "lib/callee.ex" to "defmodule Callee do\n  require Pats\n${case.callee.prependIndent("  ")}\nend\n",
            "lib/m.ex" to "defmodule M do\n  require Pats\n  require Callee\n${case.body.prependIndent("  ")}\n  def got, do: @got\nend\n",
        )

        return expanded(root, "lib/m.ex", "lib/pats.ex", "lib/s.ex", "lib/callee.ex").modules.single()
    }

    /**
     * @property code what gives the row's value, `e` being [given]
     * @property expected what Elixir gives
     */
    private class Row(val name: String, val code: String, val given: String, val expected: String) {
        fun inAFunction() = Case("$name, in a function", "def f(e) do\n${code.prependIndent("  ")}\nend", expected, "@got Callee.f($given)")

        fun inABody(): Case {
            val lines = code.lines()

            return Case("$name, in a body", "", expected, (listOf("e = $given") + lines.dropLast(1) + "@got ${lines.last()}").joinToString("\n"))
        }
    }

    /**
     * @property callee what the module `Callee` holds
     * @property expected what Elixir gives for `@got`
     * @property body what the module `M` holds
     */
    private class Case(val name: String, val callee: String, val expected: String, val body: String = "@got Callee.f(3)")

    private companion object {
        val PATS = """
            defmodule Pats do
              defmacro bind(), do: quote(do: var!(n))
              defmacro blank(), do: quote(do: _)
              defmacro bump(m), do: quote(do: %{unquote(m) | nope: 1})
              defmacro clauses(), do: [else: 1]
              defmacro env(), do: quote(do: __ENV__)
              defmacro key(), do: quote(do: ^var!(k))
              defmacro one(), do: 1
              defmacro options(), do: [uniq: true]
              defmacro pair(), do: {:a, 1}
              defmacro seg(), do: quote(do: <<_::size(var!(n))>>)
              defmacro strange(), do: :no_such_module.f()
              defmacro sum(a, b), do: quote(do: unquote(a) + unquote(b))
            end
        """.trimIndent() + "\n"

        /** A value the evaluator doesn't know. */
        const val NOT_KNOWN = "System.system_time(:second)"
    }
}
