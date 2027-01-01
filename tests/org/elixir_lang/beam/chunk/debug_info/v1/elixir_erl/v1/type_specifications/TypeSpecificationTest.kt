package org.elixir_lang.beam.chunk.debug_info.v1.elixir_erl.v1.type_specifications

import com.ericsson.otp.erlang.OtpErlangAtom
import com.ericsson.otp.erlang.OtpErlangLong
import com.ericsson.otp.erlang.OtpErlangObject
import com.ericsson.otp.erlang.OtpErlangTuple
import org.elixir_lang.Macro
import org.elixir_lang.code.InspectAtom
import org.elixir_lang.junit.UnitTestCase
import org.elixir_lang.otpErlangList
import org.elixir_lang.otpErlangTuple
import java.math.BigInteger

class TypeSpecificationTest : UnitTestCase() {
    fun testARecordIsItsNameAndFields() =
        assertType("state(name :: atom(), count :: 1)", record(atom("state"), field("name", builtin("atom")), field("count", integer(1))))

    fun testARecordsFieldWhoseNameNoVariableHasIsUnquoted() =
        assertType("state(unquote(:Name)() :: atom(), unquote(:end)() :: 1)", record(atom("state"), field("Name", builtin("atom")), field("end", integer(1))))

    fun testARecordsFieldWithAUnionIsWrittenWhole() =
        assertType("state(name :: :a | :b)", record(atom("state"), field("name", type("union", atom("a"), atom("b")))))

    fun testARecordWhoseNameIsNotCallableIsUnquoted() =
        assertType("unquote(:State)()", record(atom("State")))

    fun testTheNamelessBuiltinRecord() =
        assertType("record()", record())

    fun testARemoteNativeRecord() =
        assertType(":shapes.point()", record(form("tuple", otpErlangList(atom("shapes"), atom("point")))))

    /** A remote record's name is quoted, not wrapped in a local `unquote`. */
    fun testARemoteNativeRecordWhoseNameIsNotCallable() =
        assertType(":shapes.\"Point\"()", record(form("tuple", otpErlangList(atom("shapes"), atom("Point")))))

    fun testAnAnonymousVariableIsAnyType() {
        assertType("any()", variable("_"))
        assertType("{any(), atom()}", type("tuple", variable("_"), builtin("atom")))
        assertType("(any() -> any())", type("fun", type("product", variable("_")), variable("_")))
    }

    fun testAnAnonymousVariableOfASpecIsAnyTypeAndIsNotNamed() =
        assertSpec("f(any(), a) :: any() when a: var", variable("_"), variable("A"), returns = variable("_"))

    fun testErlangsStringIsACharlist() {
        assertType("charlist()", builtin("string"))
        assertType("[char(), ...]", builtin("nonempty_string"))
    }

    fun testAnyFunctionIsWrittenAlikeOnEveryRelease() {
        assertType("(... -> any())", builtin("fun"))
        assertType("(... -> atom())", type("fun", otpErlangTuple(OtpErlangAtom("type"), LINE, OtpErlangAtom("any")), builtin("atom")))
    }

    /** Elixir prints `[{String, 1}, {Foo, 2}]` and `[{String, 1}, foo: 2]`, which are no types. */
    fun testAListOfPairsWithAKeyThatIsAModuleIsAUnion() {
        assertType("[{String, 1} | {Foo, 2}]", listOfPairs("Elixir.String" to 1, "Elixir.Foo" to 2))
        assertType("[{String, 1} | {:foo, 2}]", listOfPairs("Elixir.String" to 1, "foo" to 2))
    }

    /** Elixir prints `f do 1 else 2 end`. */
    fun testAnArgumentIsNeverABlock() {
        val doElse = listOfPairs("do" to 1, "else" to 2)
        val keyword = form("remote_type", otpErlangList(atom("Elixir.Keyword"), atom("t"), otpErlangList(doElse)))

        assertSpec("f([do: 1, else: 2]) :: 1", doElse, returns = integer(1))
        assertSpec("f([do: 1]) :: 1", type("list", pair("do", 1)), returns = integer(1))
        assertType("p([do: 1, else: 2])", form("user_type", OtpErlangAtom("p"), otpErlangList(doElse)))
        assertType("Keyword.t([do: 1, else: 2])", keyword)
    }

    fun testTheOnlyArgumentIsWrittenWhereItIsNil() {
        assertSpec("f(nil) :: 1", atom("nil"), returns = integer(1))
        assertType("wrap(nil)", form("user_type", OtpErlangAtom("wrap"), otpErlangList(atom("nil"))))
        assertType("%{optional(nil) => 1}", type("map", type("map_field_assoc", atom("nil"), integer(1))))
    }

    /** As in `:dict`'s `segs(_Key, _Value)`. */
    fun testAVariableAfterAnUnderscoreIsInLowerCase() {
        assertType("_key", variable("_Key"))
        assertType("_1", variable("_1"))
    }

    fun testAVariableWhoseNameIsAReservedWordIsRenamed() =
        assertType("erlangVariableIn", variable("In"))

    fun testAnAnnotationsNameIsTheVariableItIsElsewhere() {
        val annotated = form("ann_type", otpErlangList(variable("Q1"), variable("Q1")))

        assertEquals(Macro.expr("::", Macro.variable("q1"), Macro.variable("q1")), TypeSpecification.toQuoted(annotated))
        assertType("_ :: atom()", form("ann_type", otpErlangList(variable("_"), builtin("atom"))))
    }

    fun testAnEmptyBinary() =
        assertType("<<>>", type("binary", integer(0), integer(0)))

    fun testABinarysSizeAndUnitAreKeptWhateverTheirSize() {
        val large = form("integer", OtpErlangLong(BigInteger.TWO.pow(64)))

        assertType("<<_::18446744073709551616>>", type("binary", large, integer(0)))
        assertType("<<_::_*18446744073709551616>>", type("binary", integer(0), large))
    }

    fun testATypeWhoseNameIsNotCallableIsUnquoted() =
        assertType("unquote(:OctetString)()", form("user_type", OtpErlangAtom("OctetString"), otpErlangList(emptyList())))

    /** Elixir prints `-spec '{}'(1)` as `{1}`, a tuple. */
    fun testANameThatIsElixirsSyntaxIsUnquoted() {
        val written = { name: String, arguments: List<String> -> "unquote(${InspectAtom.literal(name)})(${arguments.joinToString()})" }
        val cases = SYNTAX.flatMap { name -> (0..3).map { arity -> name to List(arity) { integer(it.toLong()) } } }

        assertEquals(
            cases.joinToString("\n") { (name, arguments) -> "${written(name, arguments.indices.map(Int::toString))} :: atom()" },
            cases.joinToString("\n") { (name, arguments) -> attempt { specs(name, arguments, builtin("atom")).single() } },
        )
        assertEquals(
            cases.joinToString("\n") { (name, arguments) -> written(name, arguments.indices.map(Int::toString)) },
            cases.joinToString("\n") { (name, arguments) ->
                attempt { Macro.toString(TypeSpecification.toQuoted(form("user_type", OtpErlangAtom(name), otpErlangList(arguments)))!!) }
            },
        )
        assertType("unquote(:{})(unquote(:%{})() :: 1)", record(atom("{}"), field("%{}", integer(1))))
    }

    /** As `Code.Typespec` does, which prints every other type of `:elixir` with its module. */
    fun testOnlyElixirsOwnTypesLoseTheirModule() {
        val own = listOf("charlist" to 0, "nonempty_charlist" to 0, "struct" to 0, "as_boolean" to 1, "keyword" to 0, "keyword" to 1)
        val other = listOf("foo" to 0, "char_list" to 0, "charlist" to 1, "as_boolean" to 0, "{}" to 1, "%{}" to 1)

        assertEquals(
            listOf("charlist()", "nonempty_charlist()", "struct()", "as_boolean(1)", "keyword()", "keyword(1)"),
            own.map { (name, arity) -> attempt { elixirType(name, arity) } },
        )
        assertEquals(
            listOf(":elixir.foo()", ":elixir.char_list()", ":elixir.charlist(1)", ":elixir.as_boolean()", ":elixir.{1}", ":elixir.\"%{}\"(1)"),
            other.map { (name, arity) -> attempt { elixirType(name, arity) } },
        )
    }

    fun testASpecOfAnOperatorIsWrittenAsTheOperator() {
        val written = listOf("+" to 1, "+" to 2, "and" to 2, "in" to 2, "not" to 1).map { (name, arity) ->
            specs(name, List(arity) { builtin("atom") }, integer(1)).single()
        }

        assertEquals(listOf("+atom() :: 1", "atom() + atom() :: 1", "atom() and atom() :: 1", "atom() in atom() :: 1", "not(atom()) :: 1"), written)
    }

    /** In a function's body `==` with `nil` is what `is_nil/1` compiles to. */
    fun testASpecOfEqualityWithNilKeepsItsNameAndArguments() {
        assertEquals(listOf("term() == nil :: boolean()"), specs("==", listOf(builtin("term"), atom("nil")), builtin("boolean")))
        assertType("1 == nil", form("user_type", OtpErlangAtom("=="), otpErlangList(integer(1), atom("nil"))))
    }

    /** Elixir compiles it from 1.18.4. */
    fun testABinaryWhoseSizeIsAProduct() =
        assertType("<<_::3*8>>", type("binary", form("op", OtpErlangAtom("*"), integer(3), integer(8)), integer(0)))

    /** Elixir compiles it to this form before 1.19. */
    fun testFunWithOneArgument() =
        assertType("fun(integer())", type("fun", builtin("integer")))

    /** `fun([integer()], atom())` compiles to a function type whose arguments aren't a `product`. */
    fun testFunWithTwoArguments() =
        assertType("([integer()] -> atom())", type("fun", type("list", builtin("integer")), builtin("atom")))

    fun testACharacterIsItsCodePoint() =
        assertType("97", form("char", OtpErlangLong(97)))

    private fun assertType(expected: String, type: OtpErlangObject) =
        assertEquals(expected, TypeSpecification.toQuoted(type)?.let(Macro::toString))

    private fun assertSpec(expected: String, vararg arguments: OtpErlangObject, returns: OtpErlangObject) =
        assertEquals(listOf(expected), specs("f", arguments.toList(), returns))

    private fun specs(name: String, arguments: List<OtpErlangObject>, returns: OtpErlangObject): List<String> {
        val clause = type("fun", type("product", *arguments.toTypedArray()), returns)

        return Function.toQuotedList(name, arguments.size.toLong(), otpErlangList(clause)).map(Macro::toString)
    }

    private fun elixirType(name: String, arity: Int): String {
        val type = form("remote_type", otpErlangList(atom("elixir"), atom(name), otpErlangList(List(arity) { integer(1) })))

        return Macro.toString(TypeSpecification.toQuoted(type)!!)
    }

    /** What [text] gives, or what it throws, so that one name's failure doesn't hide the rest. */
    private fun attempt(text: () -> String): String =
        try {
            text()
        } catch (e: Exception) {
            e.toString()
        } catch (e: AssertionError) {
            e.toString()
        }

    private fun record(vararg nameAndFields: OtpErlangObject) = type("record", *nameAndFields)

    private fun listOfPairs(vararg pairs: Pair<String, Long>) =
        type("list", type("union", *pairs.map { (key, value) -> pair(key, value) }.toTypedArray()))

    private fun pair(key: String, value: Long) = type("tuple", atom(key), integer(value))

    private fun field(name: String, type: OtpErlangObject) = type("field_type", atom(name), type)

    private fun builtin(name: String) = type(name)

    private fun type(name: String, vararg arguments: OtpErlangObject) =
        form("type", OtpErlangAtom(name), otpErlangList(arguments.toList()))

    private fun variable(name: String) = form("var", OtpErlangAtom(name))

    private fun atom(name: String) = form("atom", OtpErlangAtom(name))

    private fun integer(value: Long) = form("integer", OtpErlangLong(value))

    private fun form(tag: String, vararg parts: OtpErlangObject): OtpErlangTuple =
        otpErlangTuple(listOf(OtpErlangAtom(tag), LINE) + parts)

    companion object {
        private val LINE = OtpErlangLong(1)

        /** The names that head a syntax node of Elixir's tree, written out so that they check `InspectAtom.isSyntax`. */
        internal val SYNTAX = listOf(
            "%", "%{}", "{}", "<<>>", ".", "->", "::", "|", "when", "&", "@", "..", "..//", "...", "__block__", "__aliases__",
        )
    }
}
