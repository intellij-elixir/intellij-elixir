package org.elixir_lang.beam.chunk.debug_info.v1.erl_abstract_code.abstract_code_compiler_options.abstract_code.attribute

import com.ericsson.otp.erlang.OtpErlangList
import com.ericsson.otp.erlang.OtpErlangObject
import org.elixir_lang.Macro
import org.elixir_lang.NameArity
import org.elixir_lang.beam.chunk.debug_info.v1.elixir_erl.v1.type_specifications.Function
import org.elixir_lang.beam.chunk.debug_info.v1.elixir_erl.v1.type_specifications.Specification
import org.elixir_lang.beam.chunk.debug_info.v1.erl_abstract_code.abstract_code_compiler_options.abstract_code.Attribute
import org.elixir_lang.beam.decompiler.Options

private const val ATTRIBUTE_NAME = "spec"

class Spec(attribute: Attribute): MacroString(attribute) {
    private val specification by lazy { attribute.value?.let { Specification.from(it) } }

    /** The function this spec is of, or `null` if its key is not an atom name and an integer arity. */
    val nameArity: NameArity? by lazy { specification?.let { NameArity(it.function, it.arity.toInt()) } }

    /** The spec's clauses, one `fun` type each. */
    val definitions: List<OtpErlangObject>? by lazy { (specification?.body as? OtpErlangList)?.toList() }

    override fun toMacroString(options: Options): String =
        specification
            ?.let { Function.toQuotedList(it.function, it.arity, it.body) }
            .orEmpty()
            .joinToString("\n") { "@spec ${Macro.toString(it)}" }

    companion object {
        fun from(attribute: Attribute): Spec? =
                if (attribute.name == ATTRIBUTE_NAME) {
                    Spec(attribute)
                } else {
                    null
                }
    }
}
