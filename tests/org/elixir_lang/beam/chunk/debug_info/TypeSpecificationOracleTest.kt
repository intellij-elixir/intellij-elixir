package org.elixir_lang.beam.chunk.debug_info

import com.ericsson.otp.erlang.OtpErlangBinary
import com.ericsson.otp.erlang.OtpErlangList
import com.ericsson.otp.erlang.OtpErlangObject
import com.ericsson.otp.erlang.OtpErlangTuple
import org.elixir_lang.PlatformTestCase
import org.elixir_lang.beam.BeamReader
import org.elixir_lang.beam.chunk.debug_info.v1.elixir_erl.V1
import org.elixir_lang.beam.chunk.debug_info.v1.elixir_erl.v1.type_specifications.Function
import org.elixir_lang.beam.chunk.debug_info.v1.elixir_erl.v1.type_specifications.TypeSpecification
import org.elixir_lang.beam.term.inspect
import org.elixir_lang.documentation.compiledList
import org.elixir_lang.expander.ExpandedAstTest
import org.elixir_lang.expander.elixirString
import org.elixir_lang.expander.utf8

/**
 * A compiled type or spec for each clause of `Code.Typespec` is the quoted form that the leg's Elixir gives for it.
 */
class TypeSpecificationOracleTest : PlatformTestCase() {
    fun testEachCompiledTypeAndSpecIsQuotedAsElixirQuotesIt() {
        val (binary, types, specs) = (compiledList(code()).single() as OtpErlangTuple).elements()
        val compiled = BeamReader.read((binary as OtpErlangBinary).binaryValue(), "Forms.beam") {
            (it.debugInfo as V1).typeSpecificationAttributes
        }!!
        val differences = mutableListOf<String>()

        fun compare(name: String, elixirs: List<OtpErlangObject>, ours: List<OtpErlangObject?>) {
            // A list of small integers, such as the arguments of `-1`, is sent as a string.
            val expected = elixirs.map { ExpandedAstTest.stripped(it, emptySet()) }

            if (expected != ours) differences += "$name: Elixir gives ${expected.map(::inspect)}, the plugin ${ours.map { it?.let(::inspect) }}"
        }

        val typeRows = (types as OtpErlangList).elements().map { (it as OtpErlangTuple).elements() }
        for ((name, quoted) in typeRows) {
            val value = compiled.types.single { it.name == utf8(name) }.value

            compare(utf8(name), listOf(quoted), listOf(value?.let(TypeSpecification::toQuoted)))
        }

        val specRows = (specs as OtpErlangList).elements().map { (it as OtpErlangTuple).elements() }
        for ((nameTerm, arityTerm, clauses) in specRows) {
            val name = utf8(nameTerm)
            val arity = utf8(arityTerm).toInt()
            val definitions = compiled.spec(name, arity)!!.definitions!!

            compare(name, (clauses as OtpErlangList).toList(), Function.toQuotedList(name, arity.toLong(), OtpErlangList(definitions.toTypedArray())))
        }

        assertEmpty(differences.joinToString("\n"), differences)
        // `of/2`, which "applied" names, is a type too.
        assertEquals(TYPES.size + 1, typeRows.size)
        assertEquals(SPECS.size + OPERATOR_AND_CLAUSES, specRows.size)
    }

    private companion object {
        /** Each type's name and its body as Elixir source. */
        val TYPES = listOf(
            "remote" to "String.t()",
            "local" to "remote()",
            "applied" to "of(atom(), 1)",
            "any_tuple" to "tuple()",
            "empty_tuple" to "{}",
            "pair" to "{atom(), 1}",
            "triple" to "{atom(), 1, -1000}",
            "keywords" to "[a: atom(), b: 1]",
            "keyword_or" to "[{:a, atom()} | 1]",
            "one_keyword" to "[a: atom()]",
            "empty" to "[]",
            "any_list" to "list()",
            "of_list" to "[atom()]",
            "any_nonempty" to "nonempty_list()",
            "dots" to "[...]",
            "nonempty" to "[atom(), ...]",
            "improper" to "maybe_improper_list(atom(), 1)",
            "any_map" to "map()",
            "empty_map" to "%{}",
            "atom_keys" to "%{a: atom(), b: 1}",
            "required" to "%{required(:a) => atom(), required(atom()) => 1}",
            "optional" to "%{optional(:a) => atom(), optional(atom()) => 1}",
            "optional_nil" to "%{optional(nil) => 1}",
            "struct_of" to "%Forms{a: atom()}",
            "other_struct" to "%URI{}",
            "open_struct" to "%{:__struct__ => Forms, optional(:a) => atom()}",
            "nil_struct" to "%{__struct__: nil, a: 1}",
            "any_struct" to "struct()",
            "sized" to "<<_::8>>",
            "unit" to "<<_::_*4>>",
            "both" to "<<_::8, _::_*4>>",
            "bitstring_" to "bitstring()",
            "union" to "atom() | 1 | nil",
            "nested_union" to "{atom() | 1, (() -> 1 | 2) | nil}",
            "fun_0" to "(() -> 1)",
            "fun_1" to "(atom() -> 1)",
            "fun_2" to "(atom(), 1 -> (1 -> 2))",
            "fun_any" to "(... -> 1)",
            "function_" to "function()",
            "range" to "1000..2000",
            "negative_range" to "-2000..-1000",
            "null" to "nil",
            "yes" to "true",
            "quoted_atom" to ":\"a b\"",
            "a_module" to "String",
            "negative" to "-1000",
            "character" to "?a",
            "annotated" to "name :: atom()",
            "annotated_union" to "(name :: atom()) | 1",
            "chars" to "charlist()",
            "nonempty_chars" to "nonempty_charlist()",
            "boolean_as" to "as_boolean(atom())",
            "any_keyword" to "keyword()",
            "of_keyword" to "keyword(1)",
            "builtin" to "non_neg_integer()",
        )

        /** Each spec as Elixir source, and the arity of its function. */
        val SPECS = listOf(
            "plain(atom(), 1) :: 1 | 2" to 2,
            "none() :: 1" to 0,
            "only_nil(nil) :: 1" to 1,
            "free(a) :: {a, b} | b when a: var, b: var" to 1,
            "constrained(a) :: a when a: atom()" to 1,
            "mixed(a, b) :: {a, b} when a: atom(), b: var" to 2,
            "named(x :: atom()) :: y :: 1" to 1,
            "within(x :: a, a) :: Enumerable.t() when a: var" to 2,
            "calls(a, (a -> b)) :: b when a: var, b: var" to 2,
            "underscored(_Item) :: _Item when _Item: var" to 1,
        )

        const val OPERATOR_AND_CLAUSES = 2

        fun code(): String {
            val types = TYPES.joinToString("\n") { (name, type) -> "  @type $name :: $type" }
            val specs = SPECS.joinToString("\n") { (spec, arity) ->
                "  @spec $spec\n  def ${spec.substringBefore("(")}(${(1..arity).joinToString { "_a$it" }}), do: 1"
            }
            val module = """
defmodule Forms do
  import Kernel, except: [+: 1]
  defstruct a: nil, b: 1
  @type of(a, b) :: {a, b}
$types
$specs
  @spec clauses(atom()) :: 1
  @spec clauses(integer()) :: 2
  def clauses(_), do: 1
  @spec +integer() :: 1
  def +_a, do: 1
end
"""
            return """
                [{module, binary} | _] = Code.compile_string(${elixirString(module)})
                :code.delete(module)
                :code.purge(module)

                # The metadata differs across releases, as do a variable's context, `{:{}, _, [a, b]}` for a pair and
                # `...` with an empty list for its arguments.
                plain = fn
                  {:{}, _, [left, right]} -> {left, right}
                  {:..., _, _} -> {:..., [], nil}
                  {name, _, context} when is_atom(name) and is_atom(context) -> {name, [], nil}
                  quoted -> Macro.update_meta(quoted, fn _ -> [] end)
                end

                {:ok, types} = Code.Typespec.fetch_types(binary)
                {:ok, specs} = Code.Typespec.fetch_specs(binary)

                types =
                  for {_, {name, _, _} = type} <- types do
                    {:"::", _, [_, body]} = Code.Typespec.type_to_quoted(type)
                    {Atom.to_string(name), Macro.prewalk(body, plain)}
                  end

                specs =
                  for {{name, arity}, clauses} <- specs do
                    quoted = for clause <- clauses, do: Macro.prewalk(Code.Typespec.spec_to_quoted(name, clause), plain)
                    {Atom.to_string(name), Integer.to_string(arity), quoted}
                  end

                IntellijElixir.Quoter.Probe.send(__ENV__, [{binary, types, specs}])
            """.trimIndent()
        }
    }
}
