package org.elixir_lang

import com.ericsson.otp.erlang.OtpErlangAtom
import com.ericsson.otp.erlang.OtpErlangBinary
import com.ericsson.otp.erlang.OtpErlangList
import com.ericsson.otp.erlang.OtpErlangLong
import com.ericsson.otp.erlang.OtpErlangObject
import com.ericsson.otp.erlang.OtpErlangString
import com.ericsson.otp.erlang.OtpErlangTuple
import org.elixir_lang.junit.logs.UnexpectedLogsRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class MacroToStringTest {
    @get:Rule
    val unexpectedLogs = UnexpectedLogsRule()

    // Clause heads

    @Test
    fun fnClauseGuardEndingInAnEndSuffixedVariableIsNotParenthesized() {
        val fn = call(
            "fn",
            arrow(listOf(call("when", variable("a"), variable("b"), call("==", variable("b"), variable("line_end")))), variable("a")),
            arrow(listOf(variable("a"), variable("b")), variable("b"))
        )

        assertClauseHead(fn, "(a, b) when b == line_end ->")
    }

    @Test
    fun caseClauseGuardEndingInAnEndSuffixedVariableIsNotParenthesized() {
        val case = caseOf(
            variable("x"),
            arrow(listOf(call("when", variable("y"), call("==", variable("y"), variable("backend")))), variable("y"))
        )

        assertClauseHead(case, "y when y == backend ->")
    }

    @Test
    fun caseClausePatternThatIsAnEndSuffixedVariableIsNotParenthesized() {
        val case = caseOf(variable("x"), arrow(listOf(variable("line_end")), variable("line_end")))

        assertClauseHead(case, "line_end ->")
    }

    @Test
    fun caseClauseGuardEndingInAnAtomWithACombiningMarkBeforeEndIsNotParenthesized() {
        val atom = "q\u0301end"
        val case = caseOf(
            variable("x"),
            arrow(listOf(call("when", variable("y"), call("==", variable("y"), OtpErlangAtom(atom)))), variable("y"))
        )

        assertClauseHead(case, "y when y == :$atom ->")
    }

    @Test
    fun caseClauseConditionEndingInADoBlockIsStillParenthesized() {
        val inner = caseOf(variable("a"), arrow(listOf(variable("b")), variable("b")))
        val outer = call("cond", keywords("do" to OtpErlangList(arrow(listOf(call("=", variable("source"), inner)), variable("source")))))

        val rendered = Macro.toString(outer)

        assertTrue(rendered, rendered.lines().any { it.trimStart().startsWith("(source = case") })
        assertTrue(rendered, rendered.lines().any { it.trim() == "end )->" })
    }

    // Charlists

    @Test
    fun charlistSingleQuoteIsEscaped() {
        assertEquals("'it\\'s'", Macro.toString(charlist("it's")))
    }

    @Test
    fun charlistNonAsciiWithSingleQuoteIsEscaped() {
        assertEquals("'\u1455\\''", Macro.toString(charlist("\u1455'")))
    }

    @Test
    fun charlistBackslashIsEscaped() {
        assertEquals("'a\\\\'", Macro.toString(charlist("a\\")))
    }

    @Test
    fun charlistInterpolationIsEscaped() {
        assertEquals("'\\#{a}'", Macro.toString(charlist("#{a}")))
    }

    @Test
    fun charlistControlCharactersAreEscaped() {
        val escapeByCharacter = mapOf(
            '\b' to "\\b",
            '\t' to "\\t",
            '\n' to "\\n",
            '\u000B' to "\\v",
            '\u000C' to "\\f",
            '\r' to "\\r",
            '\u001B' to "\\e"
        )

        for ((character, escape) in escapeByCharacter) {
            assertEquals("'\u00E9$escape'", Macro.toString(charlist("\u00E9$character")))
        }
    }

    @Test
    fun charlistLineBreakAndBidirectionalCharactersAreEscaped() {
        val codePoints = buildList {
            add(0x2028)
            add(0x2029)
            addAll(0x202A..0x202E)
            addAll(0x2066..0x2069)
        }

        for (codePoint in codePoints) {
            val escape = "\\u" + "%04X".format(codePoint)

            assertEquals("'a$escape'", Macro.toString(charlist("a" + Character.toString(codePoint))))
        }
    }

    @Test
    fun charlistWithoutSpecialCharactersIsUnchanged() {
        assertEquals("'ab\u00E9'", Macro.toString(charlist("ab\u00E9")))
    }

    // Names

    @Test
    fun localCaptureWritesTheNameAsALocalCall() =
        assertEquals("&reverse_order_by/1", Macro.toString(capture(variable("reverse_order_by"), 1)))

    @Test
    fun remoteCaptureQuotesTheNameAsARemoteCall() =
        assertEquals("&Mod.\"foo bar\"/1", Macro.toString(capture(remote("Elixir.Mod", "foo bar"), 1)))

    @Test
    fun erlangRemoteCaptureQuotesTheNameAsARemoteCall() =
        assertEquals("&:erlang.\"foo bar\"/1", Macro.toString(capture(remote("erlang", "foo bar"), 1)))

    @Test
    fun kernelOperatorCaptureIsWrittenBare() =
        assertEquals("&+/2", Macro.toString(capture(remote("erlang", "+"), 2)))

    @Test
    fun kernelComparisonCaptureIsWrittenBare() =
        assertEquals("&>=/2", Macro.toString(capture(remote("erlang", ">="), 2)))

    @Test
    fun kernelReservedWordCaptureIsWrittenBare() =
        assertEquals("&not/1", Macro.toString(capture(remote("erlang", "not"), 1)))

    @Test
    fun moduleAttributeNameIsNotQuotedAsAnErlangAtom() =
        assertEquals("@_private 1", Macro.toString(call("@", call("_private", OtpErlangLong(1)))))

    // Small integers

    // The external term format writes a list of integers 0 to 255 as a string, which Jinterface decodes as an
    // `OtpErlangString`, so these arguments reach the printer as strings.

    @Test
    fun bitStringOfSmallIntegers() =
        assertEquals("<<1, 2, 3>>", Macro.toString(smallIntegerCall("<<>>", 1, 2, 3)))

    @Test
    fun blockOfSmallIntegers() =
        assertEquals("(\n  1\n  2\n)", Macro.toString(smallIntegerCall("__block__", 1, 2)))

    @Test
    fun multiAliasOfSmallIntegers() {
        val dot = call(".", variable("a"), OtpErlangAtom("{}"))

        assertEquals(
            "a.{1, 2}",
            Macro.toString(OtpErlangTuple(arrayOf(dot, OtpErlangList(), smallIntegers(1, 2))))
        )
    }

    @Test
    fun whenSplatOfSmallIntegers() =
        assertEquals("(1, 2) when 3", Macro.toString(smallIntegerCall("when", 1, 2, 3)))

    @Test
    fun fnClauseWithSmallIntegerArguments() {
        val clause = call("->", smallIntegers(1), OtpErlangAtom("a"))

        assertEquals("fn 1 -> :a end", Macro.toString(call("fn", clause)))
    }

    @Test
    fun anAliasIsItsSegments() =
        assertEquals("Phoenix.JS", Macro.toString(call("__aliases__", OtpErlangAtom("Phoenix"), OtpErlangAtom("JS"))))

    @Test
    fun aStructsNameIsItsAlias() =
        assertEquals("%JS{}", Macro.toString(call("%", call("__aliases__", OtpErlangAtom("JS")), call("%{}"))))

    // Code nothing expanded

    @Test
    fun anAliasOfAModuleIsItsSegments() =
        assertEquals("__MODULE__.Foo", Macro.toString(call("__aliases__", variable("__MODULE__"), OtpErlangAtom("Foo"))))

    @Test
    fun aSigilIsWrittenBetweenItsOwnDelimiters() {
        val delimited = mapOf("(" to ")", "[" to "]", "{" to "}", "<" to ">", "/" to "/", "|" to "|", "\"" to "\"", "'" to "'")

        for ((open, close) in delimited) assertEquals("~s${open}a b$close", Macro.toString(sigil("s", open, binary("a b"))))
    }

    @Test
    fun aSigilWithNoDelimiterIsWrittenBetweenQuotes() =
        assertEquals("~s\"a\"", Macro.toString(sigil("s", null, binary("a"))))

    @Test
    fun aSigilsHeredocKeepsItsLines() =
        assertEquals("~S\"\"\"\nx\n\"\"\"", Macro.toString(sigil("S", "\"\"\"", binary("x\n"))))

    @Test
    fun aSigilsTextIsAsWrittenWithItsClosingDelimiterEscaped() =
        assertEquals("~r/a\\/b\\d\"/", Macro.toString(sigil("r", "/", binary("a/b\\d\""))))

    @Test
    fun aSigilsModifiersFollowIt() {
        assertEquals("~w(a b)a", Macro.toString(sigil("w", "(", binary("a b"), modifiers = OtpErlangList(OtpErlangLong('a'.code.toLong())))))
        assertEquals("~r/a/iu", Macro.toString(sigil("r", "/", binary("a"), modifiers = OtpErlangString("iu"))))
    }

    @Test
    fun aSigilsInterpolationIsWrittenAsOne() =
        assertEquals("~s(a#{b}c)", Macro.toString(sigil("s", "(", binary("a"), interpolated(variable("b")), binary("c"))))

    @Test
    fun aStringsInterpolationIsWrittenAsOne() =
        assertEquals("\"a\\\"#{b}\\n\"", Macro.toString(call("<<>>", binary("a\""), interpolated(variable("b")), binary("\n"))))

    @Test
    fun bytesThatAreNoTextAreNotReplaced() {
        val bytes = OtpErlangBinary(byteArrayOf(0xFF.toByte()))

        assertEquals("<<(<<255>>), Kernel.to_string(b)::binary>>", Macro.toString(call("<<>>", bytes, interpolated(variable("b")))))
    }

    @Test
    fun aBitstringOfStringsIsNoInterpolation() =
        assertEquals("<<\"a\", \"b\">>", Macro.toString(call("<<>>", binary("a"), binary("b"))))

    @Test
    fun aBitstringThatInterpolatesAsAnotherTypeIsNoInterpolation() {
        val part = call("::", kernelToString(variable("b")), variable("bytes"))

        assertEquals("<<Kernel.to_string(b)::bytes>>", Macro.toString(call("<<>>", part)))
    }

    @Test
    fun aCaptureThroughAModuleIsWrittenAsOne() {
        val mod = call("__aliases__", OtpErlangAtom("Mod"))

        assertEquals("&Mod.fun/2", Macro.toString(capture(remote(mod, "fun"), 2)))
        assertEquals("&mod.fun/1", Macro.toString(capture(remote(variable("mod"), "fun"), 1)))
        assertEquals("&__MODULE__.fun/1", Macro.toString(capture(remote(variable("__MODULE__"), "fun"), 1)))
        assertEquals("&Mod.<>/2", Macro.toString(capture(remote(mod, "<>"), 2)))
        assertEquals("&Mod.\"foo bar\"/2", Macro.toString(capture(remote(mod, "foo bar"), 2)))
    }

    @Test
    fun aCaptureOfAnOperatorIsWrittenBare() {
        assertEquals("&</2", Macro.toString(capture(variable("<"), 2)))
        assertEquals("& &&/2", Macro.toString(capture(variable("&&"), 2)))
        assertEquals("&not/1", Macro.toString(capture(variable("not"), 1)))
    }

    @Test
    fun aSteppedRangeIsWrittenAsOne() =
        assertEquals("a..b//2", Macro.toString(call("..//", variable("a"), variable("b"), OtpErlangLong(2))))

    @Test
    fun aSteppedRangeIsGroupedAsAnOperand() {
        val range = call("..//", variable("a"), variable("b"), OtpErlangLong(2))
        val x = variable("x")

        assertEquals("!(a..b//2)", Macro.toString(call("!", range)))
        assertEquals("(a..b//2) + x", Macro.toString(call("+", range, x)))
        assertEquals("x + (a..b//2)", Macro.toString(call("+", x, range)))
        assertEquals("(a..b//2) ++ x", Macro.toString(call("++", range, x)))
        assertEquals("x ++ (a..b//2)", Macro.toString(call("++", x, range)))
        assertEquals("x in a..b//2", Macro.toString(call("in", x, range)))
        assertEquals("(a..b//2)..x//1", Macro.toString(call("..//", range, x, OtpErlangLong(1))))
        assertEquals("f(a..b//2)", Macro.toString(call("f", range)))
    }

    /** Before a `.` or a `[`. */
    @Test
    fun anOperationIsGroupedWhereSomethingIsReadFromIt() {
        val a = variable("a")
        val either = call("||", a, variable("b"))
        val case = caseOf(a, arrow(listOf(variable("b")), variable("b")))

        for ((written, receiver) in listOf(
            "(a..b//2)" to call("..//", a, variable("b"), OtpErlangLong(2)),
            "(a || b)" to either,
            "(-a)" to call("-", a),
            "(&f/1)" to call("&", call("/", variable("f"), OtpErlangLong(1))),
            "@a" to call("@", a),
            "(${Macro.toString(case)})" to case,
        )) {
            assertEquals("$written.y", Macro.toString(field(receiver, "y")))
            assertEquals("$written[:y]", Macro.toString(accessY(receiver)))
            assertEquals("&$written.y/1", Macro.toString(call("&", call("/", field(receiver, "y"), OtpErlangLong(1)))))
        }
        assertEquals("&1.y", Macro.toString(field(call("&", OtpErlangLong(1)), "y")))
        assertEquals("&1[:y]", Macro.toString(accessY(call("&", OtpErlangLong(1)))))
    }

    @Test
    fun aCaptureIsGroupedWhereAnOperatorWouldBeReadIntoIt() {
        val a = variable("a")
        val b = variable("b")
        val f = capture(variable("f"), 1)

        assertEquals("(&f/1) |> g()", Macro.toString(call("|>", f, call("g"))))
        assertEquals("a || (&f/1)", Macro.toString(call("||", a, f)))
        assertEquals("a == (&f/1) == b", Macro.toString(call("==", call("==", a, f), b)))
        assertEquals("(&Mod.f/1) == b", Macro.toString(call("==", capture(remote(call("__aliases__", OtpErlangAtom("Mod")), "f"), 1), b)))
        assertEquals("a = &f/1", Macro.toString(call("=", a, f)))
        assertEquals("(&f/1) = a", Macro.toString(call("=", f, a)))
        assertEquals("a \\\\ &f/1", Macro.toString(call("\\\\", a, f)))
        assertEquals("&1 + a", Macro.toString(call("+", call("&", OtpErlangLong(1)), a)))
        assertEquals("a + &1", Macro.toString(call("+", a, call("&", OtpErlangLong(1)))))
    }

    /** Elixir's parser keeps the parentheses of `(!a)` and `(not a)` as a block of one expression. */
    @Test
    fun aNegationInParenthesesKeepsThemWhereTheyMatter() {
        val a = variable("a")
        val b = variable("b")

        for ((written, operator) in listOf("!a" to "!", "not(a)" to "not")) {
            val negation = call("__block__", call(operator, a))

            assertEquals("($written) in b", Macro.toString(call("in", negation, b)))
            assertEquals("($written) not in b", Macro.toString(call("not", call("in", negation, b))))
            assertEquals("b in $written", Macro.toString(call("in", b, negation)))
            assertEquals("$written == b", Macro.toString(call("==", negation, b)))
            assertEquals("!($written)", Macro.toString(call("!", negation)))
            assertEquals("($written).y", Macro.toString(field(negation, "y")))
            assertEquals("($written)[:y]", Macro.toString(accessY(negation)))
        }
        assertEquals("-a in b", Macro.toString(call("in", call("-", a), b)))
    }

    @Test
    fun theOperandsOfNotInAreGrouped() {
        val a = variable("a")
        val either = call("||", a, variable("b"))

        assertEquals("(a || b) not in a", Macro.toString(call("not", call("in", either, a))))
        assertEquals("a not in (a || b)", Macro.toString(call("not", call("in", a, either))))
    }

    /** `is_nil(a)` compiles to `:erlang.==(a, nil)`, and a local `==` calls a function the module defines. */
    @Test
    fun onlyErlangsEqualityWithNilIsIsNil() {
        val a = variable("a")
        val isNil = erlang("==", a, OtpErlangAtom("nil"))

        assertEquals("is_nil(a)", Macro.toString(isNil))
        assertEquals("!is_nil(a)", Macro.toString(call("!", isNil)))
        assertEquals("a == nil", Macro.toString(call("==", a, OtpErlangAtom("nil"))))
    }

    /** As Elixir 1.19 and older store them. */
    @Test
    fun aConditionalKeepsItsBranches() {
        val a = variable("a")
        val b = variable("b")
        val c = variable("c")
        val either = falsyCase(a, b)

        assertEquals("if(a) do\n  b\nelse\n  c\nend", Macro.toString(falsyCase(a, c, b)))
        assertEquals("!a", Macro.toString(falsyCase(a, OtpErlangAtom("true"), OtpErlangAtom("false"))))
        assertEquals("a || b", Macro.toString(either))
        assertEquals("a || b || c", Macro.toString(falsyCase(either, c)))
        assertEquals("(a || b) == c", Macro.toString(call("==", either, c)))
        assertEquals("(a || b).c", Macro.toString(field(either, "c")))
    }

    /** `case subject do x when x in [false, nil] -> falsy; ... end`: [truthy] for any other value, else the value itself. */
    private fun falsyCase(subject: OtpErlangObject, falsy: OtpErlangObject, truthy: OtpErlangObject? = null): OtpErlangTuple {
        val x = variable("x")
        fun isExactly(value: String) = erlang("=:=", x, OtpErlangAtom(value))

        return caseOf(
            subject,
            arrow(listOf(call("when", x, erlang("orelse", isExactly("false"), isExactly("nil")))), falsy),
            if (truthy == null) arrow(listOf(x), x) else arrow(listOf(variable("_")), truthy),
        )
    }

    private fun erlang(function: String, vararg arguments: OtpErlangObject): OtpErlangTuple =
        Macro.expr(remote("erlang", function).elementAt(0), OtpErlangList(), OtpErlangList(arguments))

    @Test
    fun aNotInIsGroupedAsAnOperand() {
        val a = variable("a")
        val b = variable("b")
        val c = variable("c")
        val notIn = call("not", call("in", a, b))

        assertEquals("(a not in b) + c", Macro.toString(call("+", notIn, c)))
        assertEquals("c ++ (a not in b)", Macro.toString(call("++", c, notIn)))
        assertEquals("c in (a not in b)", Macro.toString(call("in", c, notIn)))
        assertEquals("a not in b == c", Macro.toString(call("==", notIn, c)))
        assertEquals("(a not in b).c", Macro.toString(field(notIn, "c")))
    }

    @Test
    fun powersAndListOperatorsAreWrittenBetweenTheirOperands() {
        val a = variable("a")
        val b = variable("b")

        assertEquals("a ** b", Macro.toString(call("**", a, b)))
        assertEquals("(a * b) ** a", Macro.toString(call("**", call("*", a, b), a)))
        assertEquals("a ** b * a", Macro.toString(call("*", call("**", a, b), a)))
        assertEquals("a +++ b", Macro.toString(call("+++", a, b)))
        assertEquals("(a --- b) --- a", Macro.toString(call("---", call("---", a, b), a)))
    }

    @Test
    fun aRangeWithNoEndsAndAnEllipsisAreWrittenBare() {
        assertEquals("..", Macro.toString(call("..")))
        assertEquals("...", Macro.toString(call("...")))
        assertEquals("f(..)", Macro.toString(call("f", call(".."))))
    }

    /** Elixir writes the parentheses of a call through a module's name whether or not the source does. */
    @Test
    fun aCallWrittenWithNoParenthesesIsWrittenWithoutThem() {
        val x = variable("x")
        val mod = call("__aliases__", OtpErlangAtom("Mod"))

        assertEquals("x.y", Macro.toString(field(x, "y")))
        assertEquals("x.y.z", Macro.toString(field(field(x, "y"), "z")))
        assertEquals("@conf.timeout", Macro.toString(field(call("@", variable("conf")), "timeout")))
        assertEquals("x.y()", Macro.toString(field(x, "y", noParentheses = false)))
        assertEquals("Mod.y()", Macro.toString(field(mod, "y")))
        assertEquals(":mod.y()", Macro.toString(field(OtpErlangAtom("mod"), "y")))
        assertEquals("__MODULE__.y()", Macro.toString(field(variable("__MODULE__"), "y")))
    }

    // Types

    @Test
    fun anEllipsisThatIsAVariableIsWrittenBare() {
        assertEquals("...", Macro.toString(variable("...")))
        assertEquals("[atom(), ...]", Macro.toString(OtpErlangList(arrayOf(call("atom"), variable("...")))))
        assertEquals("(... -> atom())", Macro.toString(OtpErlangList(arrow(listOf(variable("...")), call("atom")))))
    }

    @Test
    fun anAnnotatedSideOfAUnionIsGrouped() {
        val annotated = call("::", variable("name"), call("atom"))

        assertEquals("(name :: atom()) | nil", Macro.toString(call("|", annotated, OtpErlangAtom("nil"))))
        assertEquals("nil | (name :: atom())", Macro.toString(call("|", OtpErlangAtom("nil"), annotated)))
    }

    @Test
    fun aUnionOnTheLeftOfAnotherIsGrouped() {
        val union = call("|", OtpErlangAtom("a"), OtpErlangAtom("b"))

        assertEquals("(:a | :b) | :c", Macro.toString(call("|", union, OtpErlangAtom("c"))))
        assertEquals(":c | :a | :b", Macro.toString(call("|", OtpErlangAtom("c"), union)))
    }

    /** `&` takes in the `|`, and the `end` of a block doesn't. */
    @Test
    fun aListsHeadIsGroupedOnlyWhereItWouldTakeInTheTail() {
        fun cons(head: OtpErlangObject) = Macro.toString(OtpErlangList(arrayOf(call("|", head, variable("t")))))

        assertEquals("[fn -> 1 end | t]", cons(call("fn", arrow(emptyList(), OtpErlangLong(1)))))
        assertEquals("[(&(&1)) | t]", cons(call("&", call("&", OtpErlangLong(1)))))
        assertEquals("[x = 1 | t]", cons(call("=", variable("x"), OtpErlangLong(1))))
    }

    @Test
    fun aCallsOnlyArgumentIsWrittenWhereItIsNil() {
        val nil = OtpErlangAtom("nil")

        assertEquals("f(nil)", Macro.toString(call("f", nil)))
        assertEquals("not(nil)", Macro.toString(call("not", nil)))
        assertEquals("-nil", Macro.toString(call("-", nil)))
        assertEquals("@a nil", Macro.toString(call("@", call("a", nil))))
        assertEquals("{nil}", Macro.toString(call("{}", nil)))
        assertEquals("<<nil>>", Macro.toString(call("<<>>", nil)))
    }

    @Test
    fun aMapWhoseStructIsNilIsNoStruct() {
        val nilStruct = OtpErlangTuple(arrayOf(OtpErlangAtom("__struct__"), OtpErlangAtom("nil")))

        assertEquals("%{__struct__: nil}", Macro.toString(call("%{}", nilStruct)))
    }

    @Test
    fun aFunctionTypeWithNoArgumentsStartsAtItsArrow() =
        assertEquals("(-> atom())", Macro.toString(OtpErlangList(arrow(emptyList(), call("atom")))))

    /** A type may be named `fn`. */
    @Test
    fun aCallNamedFnIsNoAnonymousFunction() {
        assertEquals("unquote(:fn)()", Macro.toString(call("fn")))
        assertEquals("unquote(:fn)(:a)", Macro.toString(call("fn", OtpErlangAtom("a"))))
    }

    @Test
    fun anAnonymousFunctionWithNoArgumentsStartsAtItsArrow() =
        assertEquals("fn -> :ok end", Macro.toString(call("fn", arrow(emptyList(), OtpErlangAtom("ok")))))

    private fun field(receiver: OtpErlangObject, name: String, noParentheses: Boolean = true): OtpErlangTuple =
        Macro.expr(
            remote(receiver, name).elementAt(0),
            if (noParentheses) otpErlangList(otpErlangTuple(OtpErlangAtom("no_parens"), OtpErlangAtom("true"))) else OtpErlangList(),
            OtpErlangList(),
        )

    private fun accessY(receiver: OtpErlangObject): OtpErlangTuple =
        Macro.expr(
            remote(OtpErlangAtom("Elixir.Access"), "get").elementAt(0),
            OtpErlangList(),
            otpErlangList(receiver, OtpErlangAtom("y")),
        )

    private fun sigil(name: String, delimiter: String?, vararg parts: OtpErlangObject, modifiers: OtpErlangObject = OtpErlangList()): OtpErlangTuple =
        OtpErlangTuple(
            arrayOf(
                OtpErlangAtom("sigil_$name"),
                delimiter?.let { keywords("delimiter" to binary(it)) } ?: OtpErlangList(),
                OtpErlangList(arrayOf(call("<<>>", *parts), modifiers)),
            )
        )

    private fun binary(text: String): OtpErlangBinary = OtpErlangBinary(text.toByteArray())

    private fun interpolated(expression: OtpErlangObject): OtpErlangTuple =
        call("::", kernelToString(expression), variable("binary"))

    private fun kernelToString(expression: OtpErlangObject): OtpErlangTuple =
        OtpErlangTuple(
            arrayOf(call(".", OtpErlangAtom("Elixir.Kernel"), OtpErlangAtom("to_string")), OtpErlangList(), OtpErlangList(expression))
        )

    private fun smallIntegerCall(name: String, vararg integers: Int): OtpErlangTuple =
        OtpErlangTuple(arrayOf(OtpErlangAtom(name), OtpErlangList(), smallIntegers(*integers)))

    private fun smallIntegers(vararg integers: Int): OtpErlangString =
        OtpErlangString(integers.joinToString("") { it.toChar().toString() })

    private fun capture(nameOrCall: OtpErlangObject, arity: Long): OtpErlangTuple =
        call("&", call("/", nameOrCall, OtpErlangLong(arity)))

    private fun remote(module: String, function: String): OtpErlangTuple = remote(OtpErlangAtom(module), function)

    private fun remote(module: OtpErlangObject, function: String): OtpErlangTuple =
        OtpErlangTuple(
            arrayOf(
                call(".", module, OtpErlangAtom(function)),
                OtpErlangList(),
                OtpErlangList(),
            )
        )

    private fun assertClauseHead(macro: OtpErlangObject, expected: String) {
        val rendered = Macro.toString(macro)

        assertTrue("no clause head `$expected` in:\n$rendered", rendered.lines().any { it.trim() == expected })
    }

    private fun charlist(text: String): OtpErlangList =
        OtpErlangList(text.codePoints().toArray().map { OtpErlangLong(it.toLong()) }.toTypedArray<OtpErlangObject>())

    private fun caseOf(subject: OtpErlangObject, vararg clauses: OtpErlangObject): OtpErlangTuple =
        call("case", subject, keywords("do" to OtpErlangList(clauses)))

    private fun keywords(vararg pairs: Pair<String, OtpErlangObject>): OtpErlangList =
        OtpErlangList(pairs.map { (key, value) -> OtpErlangTuple(arrayOf(OtpErlangAtom(key), value)) }.toTypedArray<OtpErlangObject>())

    private fun arrow(left: List<OtpErlangObject>, right: OtpErlangObject): OtpErlangTuple =
        call("->", OtpErlangList(left.toTypedArray()), right)

    private fun variable(name: String): OtpErlangTuple =
        OtpErlangTuple(arrayOf(OtpErlangAtom(name), OtpErlangList(), OtpErlangAtom("nil")))

    private fun call(name: String, vararg arguments: OtpErlangObject): OtpErlangTuple =
        OtpErlangTuple(arrayOf(OtpErlangAtom(name), OtpErlangList(), OtpErlangList(arguments)))
}
