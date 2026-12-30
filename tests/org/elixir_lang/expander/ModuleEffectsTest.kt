package org.elixir_lang.expander

import com.intellij.openapi.util.TextRange
import org.elixir_lang.NameArity
import org.elixir_lang.expander.Effect.*
import org.elixir_lang.language_level.ElixirLanguageLevel
import org.elixir_lang.lowering.ElixirAst
import org.elixir_lang.lowering.Meta
import org.elixir_lang.psi.Import.Term
import org.junit.Assert.assertEquals
import org.junit.Test
import java.math.BigInteger

/** What a remote call in [MODULE]'s body does to its attributes, by the call's dispatch and its arguments' values. */
class ModuleEffectsTest {
    @Test
    fun `put_attribute writes the value`() =
        assertEffect("Elixir.Module", "put_attribute", listOf(atom(MODULE), atom("x"), int(1)), Write("x", int(1)))

    @Test
    fun `the put_attribute that @ builds writes the value`() {
        val args = listOf(atom(MODULE), atom("x"), int(1), int(3))

        assertEffect("Elixir.Module", "__put_attribute__", args, Write("x", int(1)), until = "1.14.0-rc.0")
        assertEffect("Elixir.Module", "__put_attribute__", args + Term.List(emptyList()), Write("x", int(1)), "1.14.0-rc.0")
    }

    @Test
    fun `the put_attribute of another leg's arity does nothing`() {
        val args = listOf(atom(MODULE), atom("x"), int(1), int(3))

        assertEffect("Elixir.Module", "__put_attribute__", args, null, "1.14.0-rc.0")
        assertEffect("Elixir.Module", "__put_attribute__", args + Term.List(emptyList()), null, until = "1.14.0-rc.0")
    }

    @Test
    fun `a call on another module is that module's effect`() {
        assertEffect("Elixir.Module", "put_attribute", listOf(atom("Elixir.Other"), atom("x"), int(1)), OtherModule("Elixir.Other", Write("x", int(1))))
        assertEffect("Elixir.Module", "delete_attribute", listOf(atom("Elixir.Other"), atom("x")), OtherModule("Elixir.Other", Delete("x")))
    }

    @Test
    fun `a module that isn't known is an unknown effect on any module`() =
        assertEffect("Elixir.Module", "put_attribute", listOf(NODE, atom("x"), int(1)), OtherModule(null, UnknownEffect))

    @Test
    fun `an attribute that isn't known is an unknown effect`() {
        assertEffect("Elixir.Module", "put_attribute", listOf(atom(MODULE), NODE, int(1)), UnknownEffect)
        assertEffect("Elixir.Module", "delete_attribute", listOf(atom(MODULE), NODE), UnknownEffect)
        assertEffect("Elixir.Module", "register_attribute", listOf(atom(MODULE), NODE, list()), UnknownEffect)
    }

    @Test
    fun `an unknown value is still a write`() =
        assertEffect("Elixir.Module", "put_attribute", listOf(atom(MODULE), atom("x"), NODE), Write("x", NODE))

    @Test
    fun `delete_attribute deletes`() =
        assertEffect("Elixir.Module", "delete_attribute", listOf(atom(MODULE), atom("x")), Delete("x"))

    @Test
    fun `register_attribute accumulates when its accumulate option is truthy`() {
        assertRegister(list(pair("accumulate", atom("true"))), true)
        assertRegister(list(pair("persist", atom("true")), pair("accumulate", atom("true"))), true)
        assertRegister(list(pair("accumulate", int(1))), true)
    }

    @Test
    fun `register_attribute does not accumulate when its accumulate option is absent or falsy`() {
        assertRegister(list(), false)
        assertRegister(list(pair("persist", atom("true"))), false)
        assertRegister(list(pair("accumulate", atom("false"))), false)
        assertRegister(list(pair("accumulate", atom("nil"))), false)
    }

    /** `Keyword.get/2` takes the first `accumulate` pair. */
    @Test
    fun `register_attribute reads the first accumulate option`() =
        assertRegister(list(pair("accumulate", atom("false")), pair("accumulate", atom("true"))), false)

    @Test
    fun `register_attribute whose accumulate option isn't known`() {
        assertRegister(NODE, null)
        assertRegister(list(pair("accumulate", NODE)), null)
        assertRegister(list(NODE, pair("accumulate", atom("true"))), null)
        assertRegister(Term.List(listOf(pair("persist", atom("true"))), NODE), null)
    }

    @Test
    fun `a typespec writes its attribute`() =
        assertEffect(
            "Elixir.Kernel.Typespec",
            "deftypespec",
            listOf(atom("type"), NODE, int(3), Term.Binary("nofile".toByteArray()), atom(MODULE), int(0)),
            TypespecWrite("type", TypespecSignature.None),
        )

    /** `name :: _` and `name(args) :: _`, before a `when` too for a function's. */
    @Test
    fun `a typespec's signature`() {
        for (kind in listOf("type", "spec", "callback")) {
            assertSignature(kind, TypespecSignature.Of(NameArity("foo", 0)), call("::", variable("foo"), variable("term")))
            assertSignature(kind, TypespecSignature.Of(NameArity("pair", 1)), call("::", call("pair", variable("a")), variable("a")))
        }
        for (kind in listOf("spec", "callback", "macrocallback")) {
            assertSignature(kind, TypespecSignature.Of(NameArity("t", 0)), call("when", call("::", variable("t"), variable("x")), nodeList(NODE_AST)))
        }
    }

    @Test
    fun `a typespec with no signature`() {
        for (kind in listOf("type", "typep", "opaque", "spec", "callback", "macrocallback")) {
            assertSignature(kind, TypespecSignature.None, variable("foo"))
            assertSignature(kind, TypespecSignature.None, call("pair", variable("a")))
            assertSignature(kind, TypespecSignature.None, call("when", call("pair", variable("a")), nodeList(NODE_AST)))
            assertSignature(kind, TypespecSignature.None, call("::", ElixirAst.Literal.Integer(META, BigInteger.ONE), variable("term")))
            assertSignature(kind, TypespecSignature.None, call("::", call("::", variable("a"), variable("b")), variable("term")))
            assertSignature(kind, TypespecSignature.None, call("::", tuple(call(".", variable("m"), NODE_AST), nodeList(), nodeList()), variable("term")))
        }
        for (kind in listOf("type", "typep", "opaque")) {
            assertSignature(kind, TypespecSignature.None, call("when", call("::", variable("t"), variable("x")), nodeList(NODE_AST)))
        }
    }

    /** `unquote(spec)`, `unquote(name)(a) :: term` and `foo(unquote_splicing(args)) :: term`, whose code is a node. */
    @Test
    fun `a typespec whose signature isn't known`() {
        for (kind in listOf("type", "spec", "callback")) {
            assertSignature(kind, TypespecSignature.Unknown, UNQUOTED)
            assertSignature(kind, TypespecSignature.Unknown, call("::", UNQUOTED, variable("term")))
            assertSignature(kind, TypespecSignature.Unknown, call("::", tuple(UNQUOTED, nodeList(), nodeList(variable("a"))), variable("term")))
            assertSignature(kind, TypespecSignature.Unknown, call("::", tuple(ElixirAst.Literal.Atom(META, "foo"), nodeList(), UNQUOTED), variable("term")))
            assertSignature(kind, TypespecSignature.Unknown, call("::", call("foo", ElixirAst.Call(META, ElixirAst.Literal.Atom(META, "|"), listOf(variable("a"), UNQUOTED))), variable("term")))
        }
    }

    /** `deftypespec` of [kind], given the code that builds the escaped [spec], reads [expected]. */
    private fun assertSignature(kind: String, expected: TypespecSignature, spec: ElixirAst) {
        val args = listOf(atom(kind), NODE, int(3), Term.Binary("nofile".toByteArray()), atom(MODULE), int(0))
        val nodes = List(args.size) { index -> if (index == 1) spec else NODE_AST }
        val change = ModuleEffects.of(Term.Atom("Elixir.Kernel.Typespec"), "deftypespec", args, nodes, MODULE, ElixirLanguageLevel.of("1.20.4"))

        assertEquals("@$kind", TypespecWrite(kind, expected), (change as ModuleEffects.Change.Attributes?)?.effect)
    }

    private fun call(name: String, vararg arguments: ElixirAst) = tuple(ElixirAst.Literal.Atom(META, name), nodeList(), nodeList(*arguments))

    private fun variable(name: String) = tuple(ElixirAst.Literal.Atom(META, name), nodeList(), NODE_AST)

    private fun tuple(vararg elements: ElixirAst) = ElixirAst.Tuple(META, elements.toList())

    private fun nodeList(vararg elements: ElixirAst) = ElixirAst.ListNode(META, elements.toList())

    @Test
    fun `other calls do nothing`() {
        assertEffect("Elixir.Module", "get_attribute", listOf(atom(MODULE), atom("x")), null)
        assertEffect("Elixir.String", "length", listOf(Term.Binary("a".toByteArray())), null)
    }

    private fun assertRegister(options: Term, accumulate: Boolean?) =
        assertEffect(
            "Elixir.Module",
            "register_attribute",
            listOf(atom(MODULE), atom("r"), options),
            Register("r", accumulate),
        )

    /** At every leg from [since] up to [until], the call gives [expected]. */
    private fun assertEffect(
        receiver: String,
        name: String,
        args: List<Term>,
        expected: Effect?,
        since: String = "1.11.4",
        until: String? = null,
    ) {
        val legs = LEGS.filter { leg ->
            val elixir = ElixirLanguageLevel.of(leg).elixir

            elixir >= ElixirLanguageLevel.of(since).elixir &&
                (until == null || elixir < ElixirLanguageLevel.of(until).elixir)
        }

        assertEquals(
            legs.joinToString("\n") { "$it: $expected" },
            legs.joinToString("\n") { leg ->
                val nodes = args.map { NODE_AST }
                val change = ModuleEffects.of(Term.Atom(receiver), name, args, nodes, MODULE, ElixirLanguageLevel.of(leg))

                "$leg: ${(change as ModuleEffects.Change.Attributes?)?.effect}"
            },
        )
    }

    private companion object {
        const val MODULE = "Elixir.M"

        val META = Meta(TextRange.EMPTY_RANGE, Meta.Position(1, 1), Meta.Position(1, 1))

        /** The node each argument was expanded from, which only a typespec's spec is read from. */
        val NODE_AST = ElixirAst.Literal.Atom(META, "nil")

        /** The code an `unquote` leaves in what is escaped. */
        val UNQUOTED = ElixirAst.Call(META, ElixirAst.Literal.Atom(META, "x"), null)

        val LEGS = listOf(
            "1.11.4", "1.12.3", "1.13.4", "1.14.5", "1.15.8", "1.16.3", "1.17.3", "1.18.4", "1.19.5", "1.20.4",
        )

        fun atom(name: String) = Term.Atom(name)

        fun int(value: Int) = Term.Integer(BigInteger.valueOf(value.toLong()))

        fun pair(key: String, value: Term) = Term.Pair(atom(key), value)

        fun list(vararg elements: Term) = Term.List(elements.toList())
    }
}
