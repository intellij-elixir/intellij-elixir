package org.elixir_lang.beam.chunk.debug_info.v1.erl_abstract_code.abstract_code_compiler_options.abstract_code.attribute

import org.elixir_lang.beam.chunk.debug_info.v1.elixir_erl.v1.type_specifications.Callback as CallbackSpecification
import org.elixir_lang.beam.chunk.debug_info.v1.erl_abstract_code.abstract_code_compiler_options.abstract_code.Attribute
import org.elixir_lang.beam.decompiler.Options

private const val ATTRIBUTE_NAME = "callback"

/** A `-callback`, which Elixir's debug info holds for a `@callback` too. */
class Callback(attribute: Attribute): MacroString(attribute) {
    /** What it declares, or `null` if its key is not an atom name and an integer arity. */
    val specification: CallbackSpecification? by lazy { attribute.value?.let { CallbackSpecification.from(it) } }

    override fun toMacroString(options: Options): String =
        specification?.toString().orEmpty()

    companion object {
        fun from(attribute: Attribute): Callback? =
                if (attribute.name == ATTRIBUTE_NAME) {
                    Callback(attribute)
                } else {
                    null
                }
    }
}
