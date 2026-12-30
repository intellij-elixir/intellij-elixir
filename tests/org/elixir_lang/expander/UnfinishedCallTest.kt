package org.elixir_lang.expander

import com.intellij.testFramework.LightProjectDescriptor
import org.elixir_lang.PlatformTestCase
import org.elixir_lang.language_level.ElixirLanguageFeature
import org.elixir_lang.psi.Import.Term
import org.elixir_lang.snapshot.LegElixirProjectDescriptor

/** What a module's body knows of a value it can't work out, and of what a call given one leaves in doubt. */
class UnfinishedCallTest : PlatformTestCase() {
    override fun getProjectDescriptor(): LightProjectDescriptor = LegElixirProjectDescriptor

    /** A value of one type is never equal to one of another, but for an integer and a float by `==` and `!=`. */
    fun testAValueNotKnownIsOfItsType() = assertAttributes { value ->
        (TERMS + TERMS_NOT_KNOWN).flatMap { (term, kind) ->
            OPERATORS.flatMap { operator ->
                WRAPPERS.flatMap { wrapped ->
                    val equal = if (value.mayEqual(kind, strictly = operator == "===")) UNKNOWN else "${operator == "!="}"

                    listOf("${wrapped("v")} $operator ${wrapped(term)}", "${wrapped(term)} $operator ${wrapped("v")}").map { Triple("@NAME ($it)", it, equal) }
                }
            }
        }
    }

    /** The first clause isn't taken where its pattern is of another type, so what it writes stays unwritten. */
    fun testAPatternOfAnotherType() = assertAttributes { value ->
        TERMS.filter { it.second != Kind.FUNCTION }.flatMap { (term, kind) ->
            WRAPPERS.map { wrapped ->
                val taken = value.mayEqual(kind, strictly = true) || value.code == TEXT && kind == Kind.BITS
                val case = "case ${wrapped("v")} do ${wrapped(term)} -> @NAME 1; _ -> :ok end"

                Triple(case, case, if (taken) UNKNOWN else UNSET)
            }
        }
    }

    /** What is given a value not known of a type it doesn't take, answers as it does for any value of that type. */
    fun testAnArgumentOfATypeThatIsNotTaken() = assertAnswers(
        "try do :re.compile(\"a\", newline: $INTEGER); :ok rescue _ -> :error end" to "error",
        "try do :re.compile(\"a\", [$INTEGER]); :ok rescue _ -> :error end" to "error",
        "try do :re.compile(\"a\", [{$INTEGER, :lf}]); :ok rescue _ -> :error end" to "error",
        "try do Application.get_env($INTEGER, :k); :ok rescue _ -> :error end" to "error",
        "try do :application.set_env($INTEGER); :ok rescue _ -> :error end" to "error",
        "try do :application.set_env([], $TEXT); :ok rescue _ -> :error end" to "error",
        "try do :application.set_env(:zz, :k, 1, $BOOLEAN); :ok rescue _ -> :error end" to "error",
        "try do :application.set_env(:zz, :k, 1, timeout: $TEXT); :ok catch :exit, _ -> :error end" to "error",
        "try do ($TEXT and true); :ok rescue _ -> :error end" to "error",
        "try do :erlang.orelse($INTEGER, true); :ok rescue _ -> :error end" to "error",
        "try do i = $INTEGER; (for x when i <- [1], do: x); :ok rescue _ -> :error end" to "error",
        "try do Application.put_env(:zz, :k, %{}); Application.compile_env(:zz, [:k | $TEXT]); :ok rescue _ -> :error end" to "error",
        "try do <<($INTEGER)::binary>>; :ok rescue _ -> :error end" to "error",
        "try do (for <<c <- $INTEGER>>, do: c); :ok rescue _ -> :error end" to "error",
        "try do (for x <- $INTEGER, do: x); :ok rescue _ -> :error end" to "error",
        "try do (for x <- $TEXT, do: x); :ok rescue _ -> :error end" to "error",
        "try do (for x <- $BOOLEAN, do: x); :ok rescue _ -> :error end" to "error",
        "try do Enum.any?($INTEGER); :ok rescue _ -> :error end" to "error",
        "try do Enum.member?($TEXT, 1); :ok rescue _ -> :error end" to "error",
        "try do Enum.reverse($BOOLEAN); :ok rescue _ -> :error end" to "error",
        "try do Enum.map($INTEGER, & &1); :ok rescue _ -> :error end" to "error",
        "try do Enum.flat_map($TEXT, & &1); :ok rescue _ -> :error end" to "error",
        "try do Enum.concat($INTEGER, [1]); :ok rescue _ -> :error end" to "error",
        "try do Config.__merge__([app: $TEXT], [app: [k: 1]]); :ok rescue _ -> :error end" to "error",
        "try do Config.__merge__([app: [k: 1]], [app: $INTEGER]); :ok rescue _ -> :error end" to "error",
        "try do inspect(1, $INTEGER); :ok rescue _ -> :error end" to "error",
        "try do :os.system_time($TEXT); :ok rescue _ -> :error end" to "error",
        "try do :erlang.system_time($BOOLEAN); :ok rescue _ -> :error end" to "error",
        "try do :erlang.unique_integer($TEXT); :ok rescue _ -> :error end" to "error",
        "try do :erlang.unique_integer([$INTEGER]); :ok rescue _ -> :error end" to "error",
        "try do :erlang.nodes($INTEGER); :ok rescue _ -> :error end" to "error",
        "try do :erlang.nodes([$TEXT]); :ok rescue _ -> :error end" to "error",
        "try do :application.set_env(:zy, :k, 1, [:a | $TEXT]); :ok rescue _ -> :error end" to "error",
        "(:application.set_env(:zy, :a, 1, [$INTEGER]); Application.get_env(:zy, :a) == 1)" to "true",
        "(:application.set_env(:zy, :b, 1, [{$TEXT, 0}]); Application.get_env(:zy, :b) == 1)" to "true",
        "try do :elixir_env.trace({:x}, %{tracers: $INTEGER}); :ok rescue _ -> :error end" to "error",
        "case $TEXT do <<_::size(n)>> -> :fits; _ -> :other end" to "other",
        if (ElixirLanguageFeature.COMPILE_ENV_TAKES_ENV_FIRST.isSufficient(legLevel())) {
            "try do Application.compile_env($INTEGER, :zz, :k, nil); :ok rescue _ -> :error end" to "error"
        } else {
            "try do Application.__compile_env__(:zz, :k, nil, $INTEGER); :ok rescue _ -> :error end" to UNKNOWN
        },
        "is_integer(${merged(INTEGER)})" to "true",
        "is_integer(hd(${merged("[$INTEGER]")}))" to "true",
        "is_integer(elem(hd(${merged("[{$INTEGER, 1}]")}), 0))" to "true",
        "is_integer(${merged("String.to_atom($TEXT)")})" to UNKNOWN,
    )

    /** A value not known is as true as any of its type: only a boolean may be `false`, and none of a known type is `nil`. */
    fun testAValueOfATypeThatIsNeverFalse() = assertAnswers(
        "(cond do $INTEGER -> :a; true -> :b end)" to "a",
        "(cond do $TEXT -> :a; true -> :b end)" to "a",
        "((for x <- [1], n = $INTEGER, do: x) == [1])" to "true",
        "((for x <- [1], t = $TEXT, do: x) == [1])" to "true",
        "Enum.any?([$INTEGER])" to "true",
        "Enum.all?([1], fn _ -> $TEXT end)" to "true",
        "(Enum.filter([1], fn _ -> $INTEGER end) == [1])" to "true",
        "(cond do $BOOLEAN -> :a; true -> :b end)" to UNKNOWN,
        "(for x <- [1], b = $BOOLEAN, do: x)" to UNKNOWN,
    )

    /** A guard holds only for `true`. */
    fun testAGuardOfATypeThatIsNeverTrue() = assertAnswers(
        "case $TEXT do t when t -> :a; _ -> :b end" to "b",
        "case $INTEGER do n when n -> :a; _ -> :b end" to "b",
        "case $TEXT do t when t and true -> :a; _ -> :b end" to "b",
        "case $INTEGER do n when is_integer(n) and n -> :a; _ -> :b end" to "b",
        "case $BOOLEAN do b when b -> :a; _ -> :b end" to UNKNOWN,
    )

    /** A map pattern's pinned key may be a key of its type only, and a struct's name is an atom. */
    fun testAMapPatternOverAnotherType() = assertAnswers(
        "(k = $INTEGER; case %{a: 1} do %{^k => _} -> :in; _ -> :out end)" to "out",
        "case %{__struct__: $INTEGER} do %_{} -> :struct; _ -> :map end" to "map",
        "(k = $INTEGER; case %{:a => 1, 2 => 3} do %{^k => _} -> :in; _ -> :out end)" to UNKNOWN,
    )

    /** Only an atom names an app or a key that is read. */
    fun testAnEnvWrittenByATypeThatNamesNothing() = assertAnswers(
        "(:application.set_env(:zx, $INTEGER, 1); Application.get_env(:zx, :k, 2) == 2)" to "true",
        "(:application.set_env($TEXT, :k, 1); Application.get_env(:zx, :k, 2) == 2)" to "true",
        "(:application.set_env(String.to_atom($TEXT), $INTEGER, 1); Application.get_env(:zx, :k, 2) == 2)" to "true",
        "(:application.unset_env(:zx, $BOOLEAN); Application.get_env(:zx, :k, 2))" to UNKNOWN,
    )

    /** A text ends a list no proper list is equal to. */
    fun testAListATextEnds() = assertAnswers(
        "([1 | $TEXT] == [1, 2])" to "false",
        "([1, 2] === [1 | $TEXT])" to "false",
        "case [1 | $TEXT] do [1, 2] -> :list; _ -> :other end" to "other",
        "([1 | $TEXT] == [1 | $TEXT])" to UNKNOWN,
    )

    /** A raising function's frame has the arguments it was given only where they are a list, else its arity. */
    fun testAFrameOfArgumentsOfAnotherType() {
        myFixture.addFileToProject("lib/f.ex", "defmodule F do\n  def f(x), do: :erlang.error(:x, x)\nend\n")

        assertAnswers(
            "try do F.f($INTEGER); rescue _ -> elem(hd(__STACKTRACE__), 2) == 1 end" to "true",
            "try do F.f($TEXT); rescue _ -> elem(hd(__STACKTRACE__), 2) == 1 end" to "true",
        )
    }

    /** A project may implement `Enumerable` for a type Elixir doesn't. */
    fun testATypeTheProjectEnumeratesIsTaken() {
        myFixture.addFileToProject(
            "lib/digits.ex",
            """
            defimpl Enumerable, for: Integer do
              def count(_), do: {:error, __MODULE__}
              def member?(_, _), do: {:error, __MODULE__}
              def slice(_), do: {:error, __MODULE__}
              def reduce(n, acc, fun), do: Enumerable.List.reduce(Integer.digits(n), acc, fun)
            end
            """.trimIndent(),
        )

        assertAnswers(
            "try do Enum.any?($TEXT); :ok rescue _ -> :error end" to "error",
            "try do (for x <- $INTEGER, do: x); :ok rescue _ -> :error end" to UNKNOWN,
            "try do Enum.any?($INTEGER); :ok rescue _ -> :error end" to UNKNOWN,
        )
    }

    /** An option of a type `inspect/2` doesn't take raises, which the evaluator doesn't follow, so the `rescue` may have run. */
    fun testAnInspectOptionOfATypeThatIsNotTaken() = assertAnswers(
        "try do inspect(1, [$INTEGER]); :ok rescue _ -> :error end" to UNKNOWN,
    )

    /** What a value is by the one way through a `try` that is followed doesn't say what type it is by the other. */
    fun testATypeThatRestsOnATryIsNotAnswered() = assertAnswers(
        "(t = try do String.to_integer($TEXT); :ok rescue _ -> :error end)" to "ok",
        "is_binary(Path.expand(if t == :ok, do: $INTEGER, else: \"a\"))" to "true",
        "is_binary(Path.expand([if(t == :ok, do: $BOOLEAN, else: \"a\")]))" to "true",
    )

    /** A text a config sets again doesn't make a `try` after it less certain. */
    fun testATextSetAgainLeavesATryItsValue() = assertAnswers(
        "is_binary(${merged(TEXT)})" to "true",
        "try do String.to_integer(System.get_env(\"Y\", \"1\")); :ok rescue _ -> :error end" to "ok",
    )

    /** What `Config` gives for a key set to `[a: 1]`, then to [value]. */
    private fun merged(value: String) = "Config.__merge__([app: [k: [a: 1]]], [app: [k: $value]])[:app][:k]"

    /** What each attribute of a module whose `n` is a text not known holds, by its code in [rows]. */
    private fun assertAnswers(vararg rows: Pair<String, String>) {
        val body = rows.withIndex().joinToString("") { (row, it) -> "  @a$row (${it.first})\n" }
        val attributes = results("lib/a.ex", "defmodule A do\n  n = $TEXT\n${body}end\n").single().attributes.final

        assertEquals(
            rows.joinToString("\n") { (code, expected) -> "$code: $expected" },
            rows.withIndex().joinToString("\n") { (row, it) -> "${it.first}: ${answer(attributes["a$row"])}" },
        )
    }

    /** Elixir has just compiled the regex a module's attribute keeps, so keeping it can't raise. */
    fun testARegexInAnAttributeLeavesNoDoubt() {
        val rows = listOf(
            "a struct" to "  @token ~r/b/\n  defstruct [:a]\n  def token, do: @token\n",
            "a macro another file uses" to
                "  @token ~r/b/\n  defstruct [:a]\n  defmacro __using__(_), do: quote(do: def(g, do: 1))\n  def token, do: @token\n",
            "a module nested after it" to
                "  @token ~r/b/\n  defstruct [:a]\n  defmodule S do\n    defstruct [:b]\n  end\n  def token, do: @token\n",
        )

        for ((index, row) in rows.withIndex()) {
            val (label, body) = row
            val results = results("lib/a$index.ex", "defmodule A$index do\n${body}end\n")
            val uses = "__using__" in body
            val reader = results("lib/b$index.ex", "defmodule B$index do\n${if (uses) "  use A$index\n" else ""}  def s, do: %A$index{}\nend\n").single()

            assertEquals(label, emptyList<String>(), results.filter { it.assumed }.map { it.module })
            assertEquals(label, ExpansionResult.Ended.Compiled, reader.ended)
            assertEquals(label, if (uses) setOf("g", "s") else setOf("s"), reader.table.entries.keys.map { it.name }.toSet())
        }
    }

    /** Elixir raises for the pattern, as its header isn't one, so the clause of the `try` may have written. */
    fun testAPatternWrittenByHandMayRaise() {
        val import = ":re.import({:re_exported_pattern, $TEXT, \"b\", [], \"e\"})"
        val results = results(
            "lib/a.ex",
            "defmodule A do\n  @t (try do\n    $import\n    :ok\n  rescue\n    _ -> File.write!(\"written\", \"x\")\n  end)\n  def t, do: @t\nend\n",
        )

        assertTrue(results.single().assumed)
    }

    /** `U`'s attribute is written by code the evaluator declines to run in `U`, so a reader of it doesn't know it, or stops. */
    fun testACodeEvalThatDeclinesMayHaveWrittenItsModule() {
        for ((index, eval) in listOf("Code.eval_quoted(quote(do: @g 7), [], __ENV__)", "Code.eval_string(\"@g 7\", [], __ENV__)").withIndex()) {
            results("lib/u$index.ex", "defmodule U$index do\n  $eval\n  def r, do: @g\nend\n")
            val reader = results("lib/r$index.ex", "defmodule R$index do\n  @t U$index.r()\n  def t, do: @t\nend\n").single()

            val read = answer(reader.attributes.final["t"])

            // A reader that stops at the call sets nothing.
            assertTrue("$eval: $read", read == UNKNOWN || read == UNSET && !reader.certain)
        }
    }

    /** `W.go/2` declines in an `after` that has written `@g`, once `W`'s caller has a raise pass it. */
    fun testAnAfterARaisePassesMayHaveWrittenTheModule() {
        results(
            "lib/w.ex",
            """
            defmodule W do
              def go(f, {m, n}) do
                try do
                  f.()
                after
                  String.to_integer(System.get_env("K", "1"))
                  put(System.get_env("K2", "a"), [], m, n)
                end
              end

              defp put(<<c, rest::binary>>, acc, m, n), do: put(rest, [c | acc], m, n)
              defp put(<<>>, _acc, m, n), do: Module.put_attribute(m, n, 1)
            end
            """.trimIndent(),
        )
        val reader = results(
            "lib/a.ex",
            """
            defmodule A do
              try do
                W.go(fn -> defmodule(X, do: raise("x")) end, {__MODULE__, :g})
              rescue
                ArgumentError -> :ok
                RuntimeError -> :ok
              end

              @t Module.get_attribute(__MODULE__, :g)
              def t, do: @t
            end
            """.trimIndent(),
        ).single { it.module == "Elixir.A" }

        assertEquals(UNKNOWN, answer(reader.attributes.final["t"]))
    }

    /**
     * What each of the attributes [rows] writes holds at the end of a module whose `v` is each of [VALUES]: a row's text,
     * in which `NAME` is its attribute's name, its label and the answer expected.
     */
    private fun assertAttributes(rows: (Value) -> List<Triple<String, String, String>>) {
        val expected = StringBuilder()
        val actual = StringBuilder()

        for ((index, value) in VALUES.withIndex()) {
            val written = rows(value)
            val body = written.withIndex().joinToString("") { (row, it) -> "  ${it.first.replace("NAME", "a$row")}\n" }
            val attributes = results("lib/v$index.ex", "defmodule V$index do\n  v = ${value.code}\n${body}end\n").single().attributes.final

            for ((row, it) in written.withIndex()) {
                expected.appendLine("v = ${value.code}; ${it.second}: ${it.third}")
                actual.appendLine("v = ${value.code}; ${it.second}: ${answer(attributes["a$row"])}")
            }
        }

        assertEquals(expected.toString(), actual.toString())
    }

    private fun answer(value: AttributeValue?): String = when (value) {
        null -> UNSET
        is AttributeValue.Known -> (value.term as? Term.Atom)?.name ?: "${value.term}"
        else -> UNKNOWN
    }

    private fun results(path: String, text: String): List<ExpansionResult> =
        ProjectModules.results(expansion(ProjectModules.getInstance(project), myFixture.addFileToProject(path, text))).toList()

    private enum class Kind { INTEGER, FLOAT, ATOM, TRUE, NIL, TEXT, BITS, LIST, TUPLE, MAP, FUNCTION, BOOLEAN }

    /** A value not known, and the [kinds] of term it may be. */
    private class Value(val code: String, vararg val kinds: Kind) {
        fun mayEqual(kind: Kind, strictly: Boolean) = kind in kinds || !strictly && Kind.INTEGER in kinds && kind == Kind.FLOAT
    }

    private companion object {
        const val UNKNOWN = "not known"
        const val UNSET = "not set"
        const val TEXT = "System.get_env(\"X\", \"a\")"
        const val INTEGER = "System.system_time()"
        const val BOOLEAN = "($TEXT == \"b\")"

        val VALUES = listOf(
            Value(INTEGER, Kind.INTEGER),
            Value(TEXT, Kind.TEXT),
            Value("$TEXT == \"b\"", Kind.TRUE, Kind.BOOLEAN),
        )

        val TERMS = listOf(
            "7" to Kind.INTEGER,
            "2.5" to Kind.FLOAT,
            ":x" to Kind.ATOM,
            "true" to Kind.TRUE,
            "nil" to Kind.NIL,
            "\"q\"" to Kind.TEXT,
            "<<1::3>>" to Kind.BITS,
            "[1]" to Kind.LIST,
            "{1}" to Kind.TUPLE,
            "%{a: 1}" to Kind.MAP,
            "fn -> 1 end" to Kind.FUNCTION,
        )
        val TERMS_NOT_KNOWN = listOf(
            "System.os_time()" to Kind.INTEGER,
            "System.get_env(\"Y\", \"z\")" to Kind.TEXT,
            "(System.get_env(\"Y\", \"z\") == \"y\")" to Kind.BOOLEAN,
        )
        val OPERATORS = listOf("==", "===", "!=")
        val WRAPPERS = listOf<(String) -> String>({ it }, { "{:w, $it}" }, { "[0, $it]" })
    }
}
