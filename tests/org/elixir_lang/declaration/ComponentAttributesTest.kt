package org.elixir_lang.declaration

import com.intellij.psi.ResolveState
import com.intellij.psi.util.PsiTreeUtil
import org.elixir_lang.expander.ExpanderSourceRows.read
import org.elixir_lang.heex.HeexShopTestCase
import org.elixir_lang.psi.CallDefinitionClause
import org.elixir_lang.psi.call.Call

/** Whose the `attr`s and `slot`s above a module's functions are, and what is known of a name none of them declares. */
class ComponentAttributesTest : HeexShopTestCase() {
    fun testADeclarationIsTheNextComponents() {
        for (on in listOf(true, false)) {
            assertAnswers(
                on,
                "default: [a] a declared, x not declared" to
                    module("$USE  attr :a, :string\n  def f(assigns \\\\ %{}), do: ~H\"\"\n") { of("f", "a", "x") },
                "guard: [a] a declared, x not declared" to
                    module("$USE  attr :a, :string\n  def f(assigns) when is_map(assigns), do: ~H\"\"\n") { of("f", "a", "x") },
                "pattern: [a] a declared; [b] b declared" to
                    module(
                        "$USE  attr :a, :string\n  def f(%{a: _} = given), do: given\n  attr :b, :string\n  def g(%{b: _}), do: 1\n"
                    ) { "${of("f", "a")}; ${of("g", "b")}" },
                "underscored: [a] a declared; not known" to
                    module("$USE  attr :a, :string\n  def __x__(a, b), do: {a, b}\n  def f(%{a: _}), do: 1\n") {
                        "${of("f", "a")}; ${of("__x__", "a").substringAfter("a ")}"
                    },
                "clauses: [a] a declared, x not declared" to
                    module("$USE  attr :a, :string\n  def f(%{a: 1}), do: 1\n  def f(_), do: 2\n") { of("f", "a", "x") },
                "head: [a] a declared, x not declared" to
                    module("$USE  attr :a, :string\n  def f(assigns)\n  def f(_), do: 2\n") { of("f", "a", "x") },
                "slot: [s, a] s declared, side not declared, s's side declared, s's x not declared" to
                    module("$USE  slot :s do\n    attr :side, :string\n  end\n  attr :a, :string\n  def f(assigns), do: ~H\"\"\n") {
                        of("f", "s", "side", "s's side", "s's x")
                    },
            )
        }
    }

    fun testADeclarationThatDoesNotCompileIsNobodys() {
        for (on in listOf(true, false)) {
            assertAnswers(
                on,
                "later clause: [a] a declared, b not declared" to
                    module("$USE  attr :a, :string\n  def f(%{a: 1}), do: 1\n  attr :b, :string\n  def f(_), do: 2\n") { of("f", "a", "b") },
                "later clause alone: [] b not declared" to
                    module("$USE  def f(%{a: 1}), do: 1\n  attr :b, :string\n  def f(_), do: 2\n") { of("f", "b") },
                "no function after: [] a not declared" to
                    module("$USE  def f(assigns), do: ~H\"\"\n  attr :a, :string\n") { of("f", "a") },
                "two arguments: [] a not declared" to
                    module("$USE  attr :a, :string\n  def helper(a, b), do: {a, b}\n  def f(assigns), do: ~H\"\"\n") { of("f", "a") },
            )
        }
    }

    fun testANameThatMayBeDeclaredIsNotKnown() {
        for (on in listOf(true, false)) {
            assertAnswers(
                on,
                "macro: [a] a declared, id not known, x not known" to
                    module("$USE  import Whose.Macros\n  common()\n  attr :a, :string\n  def f(assigns), do: ~H\"\"\n") { of("f", "a", "id", "x") },
                "others: [a] a declared, x not declared" to
                    module(
                        "$USE  import Enum, only: [sort: 1]\n  embed_templates \"own_parts/*\"\n  defstruct [:k]\n  @doc \"F.\"\n" +
                            "  attr :a, :string\n  def f(assigns), do: ~H\"\"\n"
                    ) { of("f", "a", "x") },
                "unresolved: [a] a not known, x not known" to
                    module("  attr :a, :string\n  def f(assigns), do: assigns\n") { of("f", "a", "x") },
                "another's: [] a not known" to
                    module("  import Whose.Attr\n  attr :a, :string\n  def f(assigns), do: assigns\n") { of("f", "a") },
                "computed: [a] a declared, x not known" to
                    module("$USE  @name :n\n  attr @name, :string\n  attr :a, :string\n  def f(assigns), do: ~H\"\"\n") { of("f", "a", "x") },
            )
        }
    }

    fun testAUseDeclaresWhatItsQuotesWrite() {
        val component = "  attr :a, :string\n  def f(assigns), do: ~H\"\"\n  attr :b, :string\n  def g(assigns), do: ~H\"\"\n"

        for (on in listOf(true, false)) {
            assertAnswers(
                on,
                *listOf("Used" to "Whose.Used", "Through" to "Whose.Through", "Twice" to "Whose.Twice", "Given" to "Whose.Given, of: Whose.Used")
                    .map { (id, used) ->
                        "$id: [a] a declared, id not known, x not known; [b] x not declared" to
                            module("$USE  use $used\n$component") { "${of("f", "a", "id", "x")}; ${of("g", "x")}" }
                    }.toTypedArray(),
                "Plain: [a] id not declared; [b] x not declared" to
                    module("$USE  use Whose.Plain\n$component") { "${of("f", "id")}; ${of("g", "x")}" },
            )
        }
    }

    /** Whichever of a function's clauses is asked, what any of them says counts. */
    fun testWhichFunctionsAreComponents() {
        for (on in listOf(true, false)) {
            assertAnswers(
                on,
                "of the module: declared bound matched defaulted hygienic template later private" to
                    module(USE + COMPONENTS + NO_COMPONENTS) { components() },
                "of a quote: declared bound matched defaulted hygienic template later private" to
                    module("  defmacro __using__(_) do\n    quote do\n$COMPONENTS${NO_COMPONENTS}end\n  end\n") { components() },
            )
        }
    }

    /** Each value as it is shown, and the string it is where it is one. */
    fun testWhatAListOfAnOptionHolds() {
        val q = "\"\"\""
        for (on in listOf(true, false)) {
            assertAnswers(
                on,
                *listOf(
                    Triple("words", "~w(plain bold)", "\"plain\" is plain, \"bold\" is bold"),
                    Triple("words over two lines", "~w(plain\n    bold)", "\"plain\" is plain, \"bold\" is bold"),
                    Triple("words of a heredoc", "~w$q\n  plain\n  bold\n  $q", "\"plain\" is plain, \"bold\" is bold"),
                    Triple("atoms", "~w(one two)a", ":one, :two"),
                    Triple("escapes", "~w(a\\tb c)", "\"a\" is a, \"b\" is b, \"c\" is c"),
                    Triple("escapes of ~W", "~W(a\\tb c)", "\"a\\\\tb\" is a\\tb, \"c\" is c"),
                    Triple("strings", "[\"left\", \"right\"]", "\"left\" is left, \"right\" is right"),
                    Triple("each kind", "[:one, \"two\", 3, nil, %{a: 1}, URI]", ":one, \"two\" is two, 3, nil, %{a: 1}, URI"),
                    Triple("a module attribute", "@tones", "not read"),
                    Triple("a call", "tones()", "not read"),
                    Triple("words interpolated", "~w(#{tone()} b)", "not read"),
                    Triple("a tail", "[\"a\" | @tones]", "not read"),
                    Triple("a string", "\"a\"", "not read"),
                ).map { (id, list, held) ->
                    "$id: $held; $held" to
                        module("$USE  attr :a, :any, values: $list\n  attr :b, :any, examples: $list\n  def f(assigns), do: ~H\"\"\n") { lists() }
                }.toTypedArray(),
                "none: not given; not given" to module("$USE  attr :a, :any\n  attr :b, :any\n  def f(assigns), do: ~H\"\"\n") { lists() },
            )
        }
    }

    private var modules = 0

    /** The module asked about. */
    private var path = ""

    private class Asked(val body: String, val ask: () -> String)

    private fun module(body: String, ask: () -> String) = Asked(body, ask)

    private fun assertAnswers(on: Boolean, vararg rows: Pair<String, Asked>) {
        shop(on) ?: return
        if (modules == 0) demoFile("lib/whose.ex", WHOSE)

        assertEquals(
            rows.joinToString("\n") { it.first },
            rows.joinToString("\n") { (expected, asked) ->
                path = "lib/shop/whose_${++modules}.ex"
                demoFile(path, "defmodule Shop.Whose$modules do\n${asked.body}end\n")
                myFixture.configureFromExistingVirtualFile(file(path))

                "${expected.substringBefore(':')}: ${read(asked.ask)}"
            }
        )
    }

    /**
     * What is declared for the function [name], whichever of its clauses is asked, and what is known of each of [names],
     * one after `s's` in the slot `s`.
     */
    private fun of(name: String, vararg names: String): String =
        PsiTreeUtil.findChildrenOfType(psi(path), Call::class.java)
            .filter { CallDefinitionClause.`is`(it) && CallDefinitionClause.nameArityInterval(it, ResolveState.initial())?.name == name }
            .map { clause ->
                val declared = ComponentAttributes.of(clause)
                val all = declared.slots.map { it.name } + declared.attributes.map { it.name }

                names.joinToString(", ", "$all ") { "$it ${known(declared, it)}" }
            }
            .distinct()
            .joinToString(" or ")

    /** What the `values:` of the first attribute of `f/1` and the `examples:` of its second hold. */
    private fun lists(): String {
        val clause = PsiTreeUtil.findChildrenOfType(psi(path), Call::class.java).single { CallDefinitionClause.`is`(it) }
        val (first, second) = ComponentAttributes.of(clause).attributes

        return listOf(first.values, second.examples).joinToString("; ") { list ->
            if (list == null) "not given" else list.values?.joinToString { value -> value.shown + value.string?.let { " is $it" }.orEmpty() } ?: "not read"
        }
    }

    /** The names of the functions each clause of which is a component's, those with a clause that isn't marked. */
    private fun components(): String =
        PsiTreeUtil.findChildrenOfType(psi(path), Call::class.java)
            .filter { CallDefinitionClause.`is`(it) }
            .groupBy({ CallDefinitionClause.nameArityInterval(it, ResolveState.initial())?.name }, ComponentAttributes::isComponent)
            .filterValues { true in it }
            .map { (name, answers) -> if (false in answers) "$name in part" else name }
            .joinToString(" ")

    private fun known(declared: ComponentAttributes, name: String): String {
        val slot = name.substringBefore("'s ", "")
        if (slot.isNotEmpty()) return known(declared.slots.single { it.name == slot }.declared, name.substringAfter("'s "))
        val answers = listOf(declared.attribute(name), declared.slot(name))

        return when {
            answers.any { it is DeclaredName.Declared } -> "declared"
            answers.any { it is DeclaredName.NotKnown } -> "not known"
            else -> "not declared"
        }
    }

    private companion object {
        const val USE = "  use DemoWeb, :html\n"

        const val COMPONENTS = "  attr :a, :string\n  def declared(%{a: _}), do: 1\n  def bound(assigns), do: assigns\n" +
            "  def matched(%{a: _} = assigns), do: assigns\n  def defaulted(assigns \\\\ %{}), do: assigns\n" +
            "  def hygienic(var!(assigns)), do: assigns\n  def template(given), do: ~H\"<p></p>\"\n" +
            "  def later(%{a: 1}), do: 1\n  def later(assigns), do: assigns\n  defp private(assigns), do: assigns\n"
        const val NO_COMPONENTS = "  def never(%{a: 1}), do: 1\n  def never(b), do: b\n  def two(assigns, b), do: {assigns, b}\n" +
            "  defmacro mac(assigns), do: assigns\n"

        /** Modules whose macros write an `attr`, or none, in the ways a `use` or a call can. */
        const val WHOSE = "defmodule Whose.Macros do\n  defmacro common, do: quote(do: attr(:id, :string, required: true))\nend\n\n" +
            "defmodule Whose.Attr do\n  defmacro attr(_name, _type), do: nil\nend\n\n" +
            "defmodule Whose.Used do\n  defmacro __using__(_), do: quote(do: attr(:id, :string, required: true))\nend\n\n" +
            "defmodule Whose.Through do\n  defmacro __using__(_), do: quote(do: use(Whose.Used))\nend\n\n" +
            "defmodule Whose.Twice do\n  defmacro __using__(_), do: quote(do: use(Whose.Through))\nend\n\n" +
            "defmodule Whose.Given do\n  defmacro __using__(opts), do: quote(do: use(unquote(opts[:of])))\nend\n\n" +
            "defmodule Whose.Plain do\n  defmacro __using__(_), do: quote(do: import(Enum, only: [map: 2]))\nend\n"
    }
}
