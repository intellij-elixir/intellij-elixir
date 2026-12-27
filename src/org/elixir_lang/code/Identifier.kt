package org.elixir_lang.code

import com.ericsson.otp.erlang.OtpErlangAtom
import com.ericsson.otp.erlang.OtpErlangObject
import org.elixir_lang.language_level.ElixirLanguageFeature
import org.elixir_lang.language_level.ElixirLanguageLevel

typealias Precedence = Int

// https://github.com/elixir-lang/elixir/blob/v1.6.0-rc.1/lib/elixir/lib/code/identifier.ex
object Identifier {
    enum class Associativity {
        LEFT,
        NON_ASSOCIATIVE,
        RIGHT
    }


    data class AssociativityPrecedence(val associativity: Associativity, val precedence: Precedence)

    // https://github.com/elixir-lang/elixir/blob/v1.6.0-rc.1/lib/elixir/lib/code/identifier.ex#L23-L53
    fun binaryOperator(atom: OtpErlangAtom) = binaryOperator(atom.atomValue())

    fun binaryOperator(atomValue: String): AssociativityPrecedence? = BINARY_OPERATORS[atomValue]

    internal val BINARY_OPERATORS: Map<String, AssociativityPrecedence> = buildMap {
        operators(Associativity.RIGHT, 10, "->")
        operators(Associativity.LEFT, 40, "<-", "\\\\")
        operators(Associativity.RIGHT, 50, "when")
        operators(Associativity.RIGHT, 60, "::")
        operators(Associativity.RIGHT, 70, "|")
        operators(Associativity.RIGHT, 100, "=")
        operators(Associativity.LEFT, 130, "||", "|||", "or")
        operators(Associativity.LEFT, 140, "&&", "&&&", "and")
        operators(Associativity.LEFT, 150, "==", "!=", "=~", "===", "!==")
        operators(Associativity.LEFT, 160, "<", "<=", ">=", ">")
        operators(Associativity.LEFT, 170, "|>", "<<<", ">>>", "<~", "~>", "<<~", "~>>", "<~>", "<|>")
        operators(Associativity.LEFT, 180, "in")
        operators(Associativity.LEFT, 190, "^^^")
        operators(Associativity.RIGHT, 200, "++", "--", "..", "<>", "+++", "---")
        operators(Associativity.LEFT, 210, "+", "-")
        operators(Associativity.LEFT, 220, "*", "/")
        operators(Associativity.LEFT, 230, "**")
        operators(Associativity.LEFT, 310, ".")
    }

    /** A stepped range's `//`, which has three operands: `first..last//step`. */
    val STEP = AssociativityPrecedence(Associativity.RIGHT, 195)

    /** The name of a remote call, or with [local] of a local call or definition head. */
    fun inspectAsFunction(atom: OtpErlangAtom, local: Boolean = false): String =
            inspectAsFunction(atom.atomValue(), local)

    fun inspectAsFunction(string: String, local: Boolean = false): String =
            if (local) InspectAtom.localCall(string) else InspectAtom.remoteCall(string)

    fun inspectAsKey(atom: OtpErlangAtom): String = inspectAsKey(atom.atomValue())

    fun inspectAsKey(atomValue: String): String = InspectAtom.key(atomValue)

    // https://github.com/elixir-lang/elixir/blob/v1.6.0-rc.1/lib/elixir/lib/code/identifier.ex#L4-L21
    fun unaryOperator(atom: OtpErlangAtom) = unaryOperator(atom.atomValue())

    fun unaryOperator(term: OtpErlangObject) =
            when (term) {
                is OtpErlangAtom -> unaryOperator(term)
                else -> null
            }

    /** The unary operator every release has, so not `...`. */
    fun unaryOperator(atomValue: String): AssociativityPrecedence? =
        UNARY_OPERATORS[atomValue]?.takeIf { atomValue != "..." }

    /** The unary operator [level] has: `...` is one from [ElixirLanguageFeature.ELLIPSIS_NULLARY_CALL], and only it reads [level]. */
    internal inline fun unaryOperator(atomValue: String, level: () -> ElixirLanguageLevel): AssociativityPrecedence? =
        UNARY_OPERATORS[atomValue]?.takeIf { atomValue != "..." || ElixirLanguageFeature.ELLIPSIS_NULLARY_CALL.isSufficient(level()) }

    internal val UNARY_OPERATORS: Map<String, AssociativityPrecedence> = buildMap {
        operators(Associativity.NON_ASSOCIATIVE, 90, "&", "...")
        operators(Associativity.NON_ASSOCIATIVE, 300, "!", "^", "not", "+", "-", "~~~")
        operators(Associativity.NON_ASSOCIATIVE, 320, "@")
    }

    private fun MutableMap<String, AssociativityPrecedence>.operators(
        associativity: Associativity,
        precedence: Precedence,
        vararg names: String,
    ) = names.forEach { put(it, AssociativityPrecedence(associativity, precedence)) }
}
