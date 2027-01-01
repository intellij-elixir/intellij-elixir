package org.elixir_lang.beam.chunk.debug_info.v1.elixir_erl.v1

import com.ericsson.otp.erlang.OtpErlangList
import com.ericsson.otp.erlang.OtpErlangObject
import org.elixir_lang.NameArity
import org.elixir_lang.beam.chunk.debug_info.v1.elixir_erl.v1.type_specifications.*
import org.elixir_lang.beam.chunk.debug_info.v1.erl_abstract_code.abstract_code_compiler_options.abstract_code.Attributes

class TypeSpecifications(
    private val typeSpecificationList: List<TypeSpecification>,
    private val attributes: Attributes,
) {
    val callbacks: Callbacks by lazy {
        typeSpecificationList
                .filterIsInstance<Callback>()
                .let { Callbacks(it) }
    }

    val optionalCallbacks: OptionalCallbacks by lazy {
        typeSpecificationList
                .filterIsInstance<OptionalCallback>()
                .let { OptionalCallbacks(it) }
    }

    val specifications: Specifications by lazy {
        typeSpecificationList
                .filterIsInstance<Specification>()
                .let { Specifications(it) }
    }

    val types: Types by lazy {
        typeSpecificationList
                .filterIsInstance<Type>()
                .filter { isExported(it.name, it.arity) }
                .let { Types(it) }
    }

    val opaques: Opaques by lazy {
        typeSpecificationList
                .filterIsInstance<Opaque>()
                .let { Opaques(it) }
    }

    operator fun get(index: Int) = typeSpecificationList[index]
    fun indexOf(typeSpecification: TypeSpecification): Int = typeSpecificationList.indexOf(typeSpecification)
    fun size() = typeSpecificationList.size

    fun isExported(name: String, arity: Int): Boolean =
        NameArity(name, arity) in attributes.exportTypeNameAritySet

    companion object {
        fun from(term: OtpErlangObject?): TypeSpecifications? =
            if (term is OtpErlangList) {
                from(term)
            } else {
                null
            }

        private fun from(list: OtpErlangList): TypeSpecifications =
            TypeSpecifications(list.mapNotNull { TypeSpecification.from(it) }, Attributes.from(list))
    }
}
