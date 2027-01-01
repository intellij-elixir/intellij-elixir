package org.elixir_lang.beam.chunk.debug_info.v1.erl_abstract_code.abstract_code_compiler_options.abstract_code.attribute

import com.ericsson.otp.erlang.OtpErlangList
import com.ericsson.otp.erlang.OtpErlangObject
import com.ericsson.otp.erlang.OtpErlangTuple
import org.elixir_lang.Macro
import org.elixir_lang.NameArity
import org.elixir_lang.beam.chunk.debug_info.v1.elixir_erl.v1.type_specifications.Function
import org.elixir_lang.beam.chunk.debug_info.v1.erl_abstract_code.abstract_code_compiler_options.abstract_code.Attribute
import org.elixir_lang.beam.chunk.debug_info.v1.erl_abstract_code.abstract_code_compiler_options.abstract_code.attribute.spec.Value
import org.elixir_lang.beam.decompiler.Options

private const val ATTRIBUTE_NAME = "spec"

class Spec(attribute: Attribute): MacroString(attribute) {
    val name by lazy { nameArityTerm?.elementAt(0)?.let { Value.nameToString(it) } }
    val arity by lazy { nameArityTerm?.elementAt(1)?.let { Value.arityToBigInteger(it) } }

    /** The function this spec is of, or `null` if its key is not an atom name and an integer arity. */
    val nameArity: NameArity? by lazy { nameArityTerm?.let { NameArity.from(it) } }

    /** The spec's clauses, one `fun` type each. */
    val definitions: List<OtpErlangObject>? by lazy { (value?.let(Value::toDefinitions) as? OtpErlangList)?.toList() }

    override fun toMacroString(options: Options): String =
        nameArity
            ?.let { (name, arity) ->
                value?.let(Value::toDefinitions)?.let { Function.toQuotedList(name, arity.toLong(), it) }
            }
            .orEmpty()
            .joinToString("\n") { "@spec ${Macro.toString(it)}" }

    private val value get() = attribute.value as? OtpErlangTuple

    private val nameArityTerm by lazy { value?.let { Value.toNameArity(it) } as? OtpErlangTuple }

    companion object {
        fun from(attribute: Attribute): Spec? =
                if (attribute.name == ATTRIBUTE_NAME) {
                    Spec(attribute)
                } else {
                    null
                }
    }
}
