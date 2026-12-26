package org.elixir_lang.expander

/**
 * What code that isn't run may write of the module being compiled, where its expansion rewrote it. `M` has `@a 0` and
 * `@c 5`, then reads both: a cell is `@a, @c`, `?` being not known. `@a` is what the row may write, and Elixir gives 5
 * for `@c`, which nothing writes.
 */
class CodeNotRunHeavyTest : ProjectFilesHeavyTestCase() {
    fun testACapture() = assertRows(
        Row("Enum.each([1], &Module.put_attribute(<mod>, :a, &1))", "?, ?", "?, ?", "?, 5", "?, 5"),
        Row("Enum.each([1], &{PUT, &1})", "?, ?", "?, ?", "?, 5", "?, 5"),
        Row("x = &Module.put_attribute(<mod>, :a, &1)\nis_function(x)", "?, 5"),
    )

    fun testACase() = assertRows(Row("if <mod> != nil, do: Module.put_attribute(<mod>, :a, 1)", "?, 5"))

    fun testAQuote() = assertRows(
        Row("Process.put(:q, quote(do: <mod>.x))", "0, 5", "0, 5", "0, 5", "?, ?"),
        Row("x = quote(context: <mod>, do: y)\nis_tuple(x)", "0, 5", "0, 5", "?, ?", "?, ?"),
        Row("S.third(quote(context: <mod>, do: y))", "?, 5", "?, 5", "?, ?", "?, ?"),
        Row("S.third(quote(context: M, do: y))", "?, 5", "?, 5", "?, ?", "?, ?"),
        Row("x = <mod>\nS.third(quote(context: x, do: y))", "?, 5", "?, 5", "?, ?", "?, ?"),
        Row("x = quote(do: y)\nis_tuple(x)", "0, 5"),
        Row("x = quote(do: 1 + 2)\nis_tuple(x)", "0, 5"),
        Row("x = quote(bind_quoted: [y: 1], do: y + 1)\nis_tuple(x)", "0, 5"),
        Row("x = quote(do: quote(do: y))\nis_tuple(x)", "0, 5"),
        Row("Process.put(:q, quote(do: x + 1))", "0, 5", "0, 5", "0, 5", "?, ?"),
        Row("Module.put_attribute(<mod>, :a, quote(do: x + 1))", "?, 5"),
        Row("Module.put_attribute(<mod>, :a, S.kept(quote(do: x + 1)))", "?, 5"),
        Row("x = quote(do: {unquote(PUT), 1})\nis_tuple(x)", "?, 5"),
        Row("x = quote(do: {:y, [z: unquote(PUT)], nil})\nis_tuple(x)", "?, 5"),
        // Its block isn't built, as the file it names isn't known.
        Row("file = System.get_env(\"HOME\")\nx = quote(file: \"#{file}\", do: {unquote(PUT), 1})\nis_tuple(x)", "?, 5"),
        Row("f = :f\nx = quote(do: S.unquote(f)(1))\nis_tuple(x)", "0, 5"),
        Row("f = :f\nModule.put_attribute(<mod>, :a, S.kept(quote(do: S.unquote(f)(1))))", "?, 5"),
        // Not a `quote`, so the module may be taken out of it.
        Row("x = {:y, [], __MODULE__}\nis_tuple(x)", "0, 5", "0, 5", "?, ?", "?, ?"),
    )

    /** Quoted code that names the module, which `S.run/1` runs. */
    fun testAQuotedAlias() {
        val code = "S.run(quote(do: Module.put_attribute(Me, :a, 2)))"
        val aliased = Place.entries.map { place ->
            val sources = if (place.inAFunction) {
                sources(place, code, calleeBefore = "alias M, as: Me")
            } else {
                sources(place, code, alias = "alias __MODULE__, as: Me")
            }

            "aliased, ${place.text}: ${read(sources, "Elixir.M")}"
        }
        val nested = Place.entries.filterNot(Place::inAFunction).map { place ->
            val sources = sources(place, code.replace("Me", "Inner"), nested = true)

            "nested, ${place.text}: ${read(sources, "Elixir.M.Inner")}"
        }

        assertEquals(
            "aliased, in a function: ?, ?\naliased, after a value not known: ?, ?\naliased, in an arm: ?, ?\n" +
                "aliased, in a closure: ?, ?\nnested, in an arm: ?, ?\nnested, in a closure: ?, ?",
            (aliased + nested).joinToString("\n"),
        )
    }

    /** What the callee's module gives a call beside its code: an alias its env holds, and an attribute's value. */
    fun testAValueThatHoldsTheModule() {
        val rows = listOf(
            Triple("alias M, as: Me", "S.eval(\"Module.put_attribute(Me, :a, 2)\", __ENV__)", "?, ?"),
            Triple("@t {1, 2, M}", "S.third(@t)", "?, 5"),
            Triple("@t {1, 2, N}", "S.third(@t)", "0, 5"),
        )
        val places = Place.entries.filter(Place::inAFunction)

        assertEquals(
            rows.joinToString("\n") { (before, code, expected) -> places.joinToString("\n") { "$before, $code, ${it.text}: $expected" } },
            rows.joinToString("\n") { (before, code) ->
                places.joinToString("\n") { "$before, $code, ${it.text}: ${read(sources(it, code, calleeBefore = before), "Elixir.M")}" }
            },
        )
    }

    private fun assertRows(vararg rows: Row) = assertEquals(
        rows.joinToString("\n") { row -> Place.entries.joinToString("\n") { "${row.code}, ${it.text}: ${row.expected(it)}" } },
        rows.joinToString("\n") { row ->
            Place.entries.joinToString("\n") { "${row.code}, ${it.text}: ${read(sources(it, row.code), "Elixir.M")}" }
        },
    )

    /** What [module] reads of `@a` and of `@c`. */
    private fun read(sources: List<Pair<String, String>>, module: String): String {
        val root = project(*sources.toTypedArray())
        val result = expanded(root, "lib/m.ex", "lib/pats.ex", "lib/s.ex", "lib/callee.ex").modules.withNested().single { it.module == module }

        return listOf("got_a", "got_c").joinToString(", ") { name -> got(result, name).replace("unknown", "?") }
    }

    /**
     * [code] in [place]: `<mod>` is the module being compiled, as the place names it, and `PUT` a macro that writes its
     * `@a`. The callee's function follows [calleeBefore], and `M`'s attributes and code [alias], in a module `Inner` of it
     * where [nested].
     */
    private fun sources(place: Place, code: String, calleeBefore: String = "", alias: String = "", nested: Boolean = false): List<Pair<String, String>> {
        val here = code
            .replace("PUT", if (place.inAFunction) "Pats.put_var()" else "Pats.put_here()")
            .replace("<mod>", if (place.inAFunction) "mod" else "__MODULE__")
        val callee = when (place) {
            Place.CALLEE -> "def f(mod) do\n  :ok\n  $here\nend"
            Place.AFTER -> "def f(mod) do\n  Process.get(:k, 2)\n  $here\nend"
            else -> "def run(g) do\n  Process.get(:k, 2)\n  g.()\nend"
        }
        val m = when (place) {
            Place.CALLEE -> "for _ <- String.to_charlist(inspect(self())), do: Callee.f(__MODULE__)"
            Place.AFTER -> "Callee.f(__MODULE__)"
            Place.ARM -> "if Process.get(:k, 2) == 2, do: ($here)"
            Place.CLOSURE -> "Callee.run(fn -> $here end)"
        }
        val attributes = "require Pats\n$alias\n@a 0\n@c 5\n$m\n@got_a @a\n@got_c @c\ndef got, do: {@got_a, @got_c}"

        return listOf(
            "lib/pats.ex" to PATS,
            "lib/s.ex" to S,
            "lib/callee.ex" to "defmodule Callee do\n  require Pats\n  $calleeBefore\n$callee\nend\n",
            "lib/m.ex" to "defmodule M do\n${if (nested) "defmodule Inner do\n$attributes\nend" else attributes}\nend\n",
        )
    }

    /** Where a row's code stands: none of it is known to run. */
    private enum class Place(val text: String, val inAFunction: Boolean) {
        /** A function called in a loop that may not run. */
        CALLEE("in a function", true),

        /** A function that runs, after a value not known. */
        AFTER("after a value not known", true),
        ARM("in an arm", false),

        /** An `fn` whose call stops. */
        CLOSURE("in a closure", false),
    }

    /** A row's [code], and what `M` reads after it in each [Place]: the one [cells] holds, or one for each in order. */
    private class Row(val code: String, private vararg val cells: String) {
        fun expected(place: Place): String = cells.singleOrNull() ?: cells[place.ordinal]
    }

    private companion object {
        val PATS = """
            defmodule Pats do
              defmacro put_var(), do: quote(do: Module.put_attribute(var!(mod), :a, 2))
              defmacro put_here(), do: quote(do: Module.put_attribute(__MODULE__, :a, 2))
            end
        """.trimIndent() + "\n"

        /** `kept/1` can't be followed, and `run/1` runs quoted code. */
        val S = """
            defmodule S do
              def eval(code, env), do: Code.eval_string(code, [], env)
              def f(x), do: x
              def kept(x), do: apply(:erlang, String.to_atom("hd"), [[x]])
              def run(code), do: Code.eval_quoted(code, [], [])
              def third({_, _, module}), do: Module.put_attribute(module, :a, 2)
            end
        """.trimIndent() + "\n"
    }
}
