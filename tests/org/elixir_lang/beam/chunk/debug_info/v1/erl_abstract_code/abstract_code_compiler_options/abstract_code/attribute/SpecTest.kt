package org.elixir_lang.beam.chunk.debug_info.v1.erl_abstract_code.abstract_code_compiler_options.abstract_code.attribute

import com.ericsson.otp.erlang.OtpErlangAtom
import com.ericsson.otp.erlang.OtpErlangList
import com.ericsson.otp.erlang.OtpErlangLong
import com.ericsson.otp.erlang.OtpErlangObject
import org.elixir_lang.beam.chunk.debug_info.v1.elixir_erl.v1.type_specifications.Callback
import org.elixir_lang.beam.chunk.debug_info.v1.elixir_erl.v1.type_specifications.OptionalCallback
import org.elixir_lang.beam.chunk.debug_info.v1.elixir_erl.v1.type_specifications.Specification
import org.elixir_lang.beam.chunk.debug_info.v1.elixir_erl.v1.type_specifications.TypeSpecification
import org.elixir_lang.beam.chunk.debug_info.v1.erl_abstract_code.abstract_code_compiler_options.abstract_code.Attribute
import org.elixir_lang.beam.chunk.debug_info.v1.erl_abstract_code.abstract_code_compiler_options.abstract_code.Tree
import org.elixir_lang.junit.UnitTestCase
import org.elixir_lang.otpErlangTuple
import javax.swing.tree.DefaultTreeModel
import org.elixir_lang.beam.chunk.debug_info.v1.elixir_erl.v1.type_specifications.Tree as TypeSpecificationsTree

class SpecTest : UnitTestCase() {
    fun testTheViewersTreesNameASpecsFunctionAndArity() {
        val name = OtpErlangAtom("encode")
        val arity = OtpErlangLong(2)

        assertEquals("@spec encode/2", label(name, arity))
        assertEquals("@spec encode/2", label(OtpErlangAtom("json"), name, arity))
        assertEquals("encode/2", typeSpecificationLabel(name, arity))
        assertEquals("json.encode/2", typeSpecificationLabel(OtpErlangAtom("json"), name, arity))
    }

    /** `-spec json:encode(atom()) -> atom().` */
    fun testASpecWrittenWithItsModuleIsNamedByTheFunctionAlone() {
        val atomType = otpErlangTuple(OtpErlangAtom("type"), OtpErlangLong(1), OtpErlangAtom("atom"), OtpErlangList())
        val arguments =
            otpErlangTuple(OtpErlangAtom("type"), OtpErlangLong(1), OtpErlangAtom("product"), OtpErlangList(atomType))
        val function = otpErlangTuple(
            OtpErlangAtom("type"), OtpErlangLong(1), OtpErlangAtom("fun"), OtpErlangList(arrayOf(arguments, atomType)),
        )
        val key = otpErlangTuple(OtpErlangAtom("json"), OtpErlangAtom("encode"), OtpErlangLong(1))

        assertEquals(
            "@spec encode(atom()) :: atom()",
            Specification.from(otpErlangTuple(key, OtpErlangList(function))).toString(),
        )
    }

    fun testTheViewersTreeNamesACallbackAndAnOptionalCallback() {
        val key = otpErlangTuple(OtpErlangAtom("init"), OtpErlangLong(1))

        assertEquals("init/1", typeSpecificationLabel(Callback.from(otpErlangTuple(key, OtpErlangList()))))
        assertEquals("init/1", typeSpecificationLabel(OptionalCallback.from(OtpErlangList(key))))
    }

    private fun label(vararg key: OtpErlangObject): String {
        val form = otpErlangTuple(OtpErlangAtom("attribute"), OtpErlangLong(1), OtpErlangAtom("spec"), specOf(key))

        return Tree(DefaultTreeModel(null)).convertValueToText(
            Spec(Attribute(form)), selected = false, expanded = false, leaf = true, row = 0, hasFocus = false,
        )
    }

    private fun typeSpecificationLabel(vararg key: OtpErlangObject): String =
        typeSpecificationLabel(Specification.from(specOf(key)))

    private fun typeSpecificationLabel(typeSpecification: TypeSpecification?): String =
        TypeSpecificationsTree(DefaultTreeModel(null)).convertValueToText(
            typeSpecification, selected = false, expanded = false, leaf = true, row = 0, hasFocus = false,
        )

    private fun specOf(key: Array<out OtpErlangObject>) = otpErlangTuple(otpErlangTuple(*key), OtpErlangList())
}
