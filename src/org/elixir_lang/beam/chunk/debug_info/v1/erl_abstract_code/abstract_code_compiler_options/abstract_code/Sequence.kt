package org.elixir_lang.beam.chunk.debug_info.v1.erl_abstract_code.abstract_code_compiler_options.abstract_code

import com.ericsson.otp.erlang.OtpErlangList
import com.ericsson.otp.erlang.OtpErlangObject
import org.elixir_lang.beam.chunk.debug_info.v1.erl_abstract_code.abstract_code_compiler_options.abstract_code.comprehension.Qualifier

data class Separator(val string: String, val group: Boolean) {
    fun group(macroString: MacroString): String =
            if (group) {
                macroString.group().string
            } else {
                macroString.string
            }

}

val COMMA = Separator(", ", group = true)

object Sequence {
    fun toCommaSeparatedString(term: OtpErlangList, scope: Scope = Scope.EMPTY): String =
            toCommaSeparatedMacroStringDeclaredScope(term, scope).macroString.string

    fun toCommaSeparatedMacroStringDeclaredScope(term: OtpErlangObject?, scope: Scope): MacroStringDeclaredScope =
            when (term) {
                is OtpErlangList -> toCommaSeparatedMacroStringDeclaredScope(term, scope)
                else -> unknown(scope)
            }

    fun toCommaSeparatedMacroStringDeclaredScope(term: OtpErlangList, scope: Scope): MacroStringDeclaredScope =
            toMacroStringDeclaredScope(term, scope, "", COMMA, "")

    fun toMacroStringDeclaredScope(term: OtpErlangList,
                                   scope: Scope,
                                   open: String, separator: Separator, close: String): MacroStringDeclaredScope =
            toMacroStringDeclaredScope(term, scope) { macroStringList ->
                val separatedString =  macroStringList.joinToString(separator.string) { macroString ->
                    separator.group(macroString)
                }

                "$open$separatedString$close"
            }

    fun unknown() = unknown(Scope.EMPTY)
    fun unknown(scope: Scope) = MacroStringDeclaredScope("unknown_sequence", doBlock = false, scope)

    fun toMacroStringDeclaredScope(term: OtpErlangList,
                                   scope: Scope,
                                   joiner: (List<MacroString>) -> String): MacroStringDeclaredScope =
            toMacroStringListDeclaredScope(term, scope).let { (macroStringList, declaredScope) ->
                val string = joiner(macroStringList)

                MacroStringDeclaredScope(string, doBlock = false, declaredScope)
            }

    fun toMacroStringListDeclaredScope(term: OtpErlangList, scope: Scope): Pair<List<MacroString>, Scope> =
            term.fold(Pair(mutableListOf<MacroString>(), scope)) { (accMacroStringList, accScope), qualifier ->
                val (qualifierMacroString, qualifierDeclaredScope) = Qualifier.toMacroStringDeclaredScope(qualifier, accScope)
                accMacroStringList.add(qualifierMacroString)

                Pair(accMacroStringList, accScope.union(qualifierDeclaredScope))
            }

    fun toMacroStringDeclaredScope(term: OtpErlangObject?,
                                   scope: Scope,
                                   open: String, separator: Separator, close: String): MacroStringDeclaredScope =
            when (term) {
                is OtpErlangList -> toMacroStringDeclaredScope(term, scope, open, separator, close)
                else -> unknown()
            }
}
