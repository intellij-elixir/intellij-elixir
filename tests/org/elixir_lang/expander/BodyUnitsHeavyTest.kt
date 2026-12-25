package org.elixir_lang.expander

import com.intellij.openapi.util.TextRange
import org.elixir_lang.expander.ExpansionResult.Ended
import org.elixir_lang.golden.CommittedGolden

/**
 * What the evaluator runs of a body at each kind of unit the walk knows by its written node: a definition, a write, a
 * nested module, a macro's output in a list, in a match, in an argument and in an attribute's value. One run twice, or
 * not met, moves what the module holds.
 */
class BodyUnitsHeavyTest : ProjectFilesHeavyTestCase() {
    fun testEachUnitRunsOnce() {
        val root = project("lib/macros.ex" to MACROS, "lib/body.ex" to BODY, "lib/own.ex" to "defmodule Own do\n  defstruct []\nend\n")
        val modules = expanded(root, "lib/body.ex", "lib/macros.ex").modules.withNested()
        // A module that stops early shows nothing of its units after the stop. `Kept` stops at an `fn` a macro gives.
        val stopped = modules.filter { it.ended !is Ended.Compiled }.map { it.module }

        // The attributes Elixir itself gives a module, which differ by its version.
        val own = expanded(root, "lib/own.ex").modules.single().attributes.final.keys

        assertEquals(listOf("Elixir.Kept"), stopped)
        CommittedGolden.assertMatches("testData/org/elixir_lang/expander/body_units.txt", modules.joinToString("\n") { rendered(it, own) }, REGENERATE)
    }

    /** [result]'s definitions, exports, attributes but its [own] and errors, each at its line of [BODY]. */
    private fun rendered(result: ExpansionResult, own: Set<String>): String = buildString {
        appendLine("${result.module}: ${ending(result)}, exports ${stored(result)}")
        for ((nameArity, entry) in result.table.entries) {
            appendLine("  ${entry.kind} ${nameArity.name}/${nameArity.arity} line ${entry.line} clauses ${entry.clauses}")
        }
        for ((effect, at, _, tie) in result.attributes.effects) {
            appendLine("  ${unidentified(effect)} at ${at(at.meta.origin)}, from ${tie?.call?.let(::at)}")
        }
        for ((name, at, _, value) in result.attributes.reads.filter { it.name !in own }) appendLine("  read $name at ${at(at.meta.origin)}: ${rendered(value)}")
        for ((name, value) in (result.attributes.final - own).toSortedMap()) appendLine("  final $name ${rendered(value)}")
        result.errors.forEach { appendLine("  error ${unidentified(it)}") }
    }

    private fun at(range: TextRange): String = "${BODY.take(range.startOffset).count { it == '\n' } + 1} `${range.substring(BODY).lines().first()}`"

    /** [value]'s text without the identity hashes of the nodes it holds. */
    private fun unidentified(value: Any): String = value.toString().replace(IDENTITY, "")

    private companion object {
        const val REGENERATE = "./gradlew test --tests org.elixir_lang.expander.BodyUnitsHeavyTest -PoverwriteTestData=true"

        val IDENTITY = Regex("@[0-9a-f]{4,8}\\b")

        val MACROS = """
            defmodule Writer do
              def add(module, name), do: Module.put_attribute(module, name, 1)
            end

            defmodule Macros do
              defmacro define(name), do: quote(do: def(unquote(name)(), do: unquote(name)))
              defmacro put(name, value), do: quote(do: Module.put_attribute(__MODULE__, unquote(name), unquote(value)))
              defmacro listed(name, value), do: [quote(do: Module.put_attribute(__MODULE__, unquote(name), unquote(value)))]

              defmacro define_and_put(name) do
                quote do
                  def unquote(name)(), do: unquote(name)
                  Module.put_attribute(__MODULE__, unquote(name), :put)
                end
              end

              defmacro matches(value), do: quote(do: matched = unquote(value))
              defmacro match_put(name), do: quote(do: done = Module.put_attribute(__MODULE__, unquote(name), 1))
              defmacro add(name), do: quote(do: Writer.add(__MODULE__, unquote(name)))
              defmacro same(code), do: code
              defmacro struct_of(field), do: quote(do: defstruct([unquote(field)]))
              defmacro named(value), do: {:named, value}
              defmacro turn(), do: Module.get_attribute(Body, :turn)

              defmacro define_turn() do
                turn = Module.get_attribute(Body, :turn)
                quote(do: def(unquote(turn)(), do: unquote(turn)))
              end
            end
        """.trimIndent() + "\n"

        val BODY = """
            require Macros
            Macros.matches(1)
            f = fn x -> y = x; y end
            f.(1)
            x = y = Enum.sum([1, 2])

            defmodule Body do
              require Macros

              if true do
                def in_if, do: 1
              end

              Macros.define_and_put(:a)
              Macros.same(Macros.define_and_put(:b))
              Enum.each([:c, :d], fn name -> Module.put_attribute(__MODULE__, name, name) end)
              put = fn name -> Module.put_attribute(__MODULE__, name, :kept) end
              put.(:e)
              x = y = Enum.sum([1, 2])
              @sum x + y
              for name <- [:g, :h], do: def unquote(name)(), do: 1
              @read 1
              @written @read

              defmodule Nested do
                Macros.define_and_put(:n)
                @v Macros.named(1)
              end

              Module.create(Created, quote(do: def(made, do: 1)), __ENV__)
              Enum.each([1], fn _ -> if(true, do: Macros.define_and_put(:i)) end)
              Module.put_attribute(__MODULE__, :m1, Macros.matches(3))
              Module.put_attribute(__MODULE__, :m2, Macros.put(:inner, 4))
              Macros.listed(:in_list, 5)
              Enum.each([1], fn _ -> Macros.listed(:in_fn_list, 6) end)
              for _ <- [1], do: Macros.define(:j)
              for _ <- [1], do: Macros.put(:k, 1)
              if true, do: Macros.define(:l)
              if true, do: Macros.put(:o, 1)
              if Enum.sum([1]) == 1, do: Macros.define(:p)
              if Enum.sum([1]) == 1, do: Macros.put(:q, 1)
              {Macros.matches(1), Macros.put(:in_tuple, 1)}
              [z = 1, Macros.put(:in_plain_list, 1)]
              blocked = (Macros.put(:in_block, 1); Macros.matches(2))
              @from_block blocked
              Macros.same((Macros.put(:in_same, 1); w = Macros.matches(5); Macros.put(:from_same, w)))
              Enum.sum([Macros.matches(6), (Macros.put(:in_argument, 1); 1)])

              for v <- [:one, :two] do
                Module.put_attribute(__MODULE__, :turn, v)

                defmodule Looped do
                  @where Macros.turn()
                  Macros.define_turn()
                  @named Macros.named(@where)
                end
              end

              @taken Macros.matches(7)
              @taken_in [Macros.matches(8), Macros.same(Macros.matches(9))]
              @taken_put Macros.put(:in_taken, 1)
              @taken_block (Macros.put(:in_run, 1); Macros.matches(2))
              @taken_argument Enum.sum([(Macros.put(:in_sum, 1); 1), Macros.matches(4)])
              @taken_subject (case Macros.matches(3) do
                               3 -> Macros.put(:in_case, 1)
                             end)

              defmodule WithStruct do
                struct = Macros.struct_of(:a)
                @taken struct
                @again Macros.same(struct)
              end

              @last Macros.named(x)
            end

            defmodule Ran do
              require Macros

              for name <- [:tuple, :map, :argument, :subject, :right, :value, :put, :left, :in_a_tuple, :in_a_block] do
                Module.register_attribute(__MODULE__, name, accumulate: true)
              end

              _ = {Macros.match_put(:tuple), 2}
              a = {Macros.match_put(:tuple), 2}
              b = %{k: Macros.match_put(:map)}
              c = List.wrap(Macros.match_put(:argument))
              d = case(Macros.match_put(:subject), do: (:ok -> 1))
              e = Macros.match_put(:right)
              @from_match Macros.match_put(:value)
              Module.put_attribute(__MODULE__, :from_put, Macros.match_put(:put))
              f = Macros.match_put(:left) == :ok and true
              g = {written = Module.put_attribute(__MODULE__, :in_a_tuple, 1), Macros.matches(2)}
              h = Macros.same({Macros.same(Macros.match_put(:tuple)), Macros.matches(3)})
              @from_block (Macros.put(:in_a_block, 1); 42)
              @from_writer (Macros.add(:in_a_block); Macros.same(43))
              i = case (Macros.add(:in_a_block); Macros.matches(1)) do
                1 -> :one
              end
              def unquote(i)(), do: 1
              @all {a, b, c, d, e, f, g, h}
              defstruct [b: Macros.match_put(:right)]
              @counted {@tuple, @map, @argument, @subject, @right, @value, @put, @left, @in_a_tuple, @in_a_block}
              def counted, do: @counted
            end

            defmodule Taken do
              require Macros

              for name <- [:block, :tuple, :match, :right, :put, :writer, :argument, :macro_block, :macro_tuple] do
                Module.register_attribute(__MODULE__, name, accumulate: true)
              end

              @from_block (Module.put_attribute(__MODULE__, :block, 1); Macros.same(42))
              @from_tuple {Module.put_attribute(__MODULE__, :tuple, 1), Macros.same(2)}
              @from_match {a = Module.put_attribute(__MODULE__, :match, 1), Macros.same(2)}
              @from_right b = Module.put_attribute(__MODULE__, :right, Macros.same(1))
              Module.put_attribute(__MODULE__, :from_put, {c = Module.put_attribute(__MODULE__, :put, 1), Macros.same(2)})
              @from_writer (Writer.add(__MODULE__, :writer); Macros.same(42))
              @from_argument List.wrap(Module.put_attribute(__MODULE__, :argument, Macros.same(1)))
              @from_macro_block (Macros.put(:macro_block, 1); 42)
              @from_macro_tuple {Macros.match_put(:macro_tuple), Macros.same(2)}
              @counted {@block, @tuple, @match, @right, @put, @writer, @argument, @macro_block, @macro_tuple}
              def counted, do: @counted
              @values {@from_block, @from_tuple, @from_match, @from_right, @from_put, @from_writer, @from_argument, @from_macro_block, @from_macro_tuple}
              def values, do: @values
            end

            defmodule TakenPlainStruct do
              require Macros
              s = {defstruct([a: Macros.same(1)]), Macros.same(2)}
              @struct_of s
              def struct_of, do: @struct_of
            end

            defmodule Late do
              require Macros

              for v <- [:one, :two] do
                defmodule Declining do
                  Macros.define(:late)
                  @named Macros.named(1)
                end

                if Process.get(:k, 1) == 1, do: Module.put_attribute(__MODULE__, :late, v)
              end

              @after_late 1
            end

            defmodule Kept do
              require Macros
              kept = Macros.same(fn name -> Macros.put(name, :kept) end)
              kept.(:r)
              @after_kept 1
            end
        """.trimIndent() + "\n"
    }
}
