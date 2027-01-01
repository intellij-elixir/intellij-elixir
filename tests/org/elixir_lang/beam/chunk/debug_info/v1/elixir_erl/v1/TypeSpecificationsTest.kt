package org.elixir_lang.beam.chunk.debug_info.v1.elixir_erl.v1

import com.ericsson.otp.erlang.OtpErlangAtom
import com.ericsson.otp.erlang.OtpErlangList
import com.ericsson.otp.erlang.OtpErlangLong
import com.ericsson.otp.erlang.OtpErlangObject
import org.elixir_lang.beam.chunk.debug_info.v1.elixir_erl.v1.type_specifications.Tree
import org.elixir_lang.junit.UnitTestCase
import org.elixir_lang.otpErlangTuple
import javax.swing.tree.DefaultTreeModel

class TypeSpecificationsTest : UnitTestCase() {
    /** `-export_type([t/0, u/0]).` */
    fun testTheViewerListsTheTypesThatAreExported() {
        val names = listOf("t", "u").map { otpErlangTuple(OtpErlangAtom(it), OtpErlangLong(0)) }
        val exported = attribute("export_type", OtpErlangList(names.toTypedArray()))
        val types =
            TypeSpecifications.from(OtpErlangList(arrayOf(exported, type("t"), type("private"), type("u"))))!!.types
        val tree = Tree(DefaultTreeModel(null))

        assertEquals(
            listOf("t/0", "u/0"),
            (0 until types.size()).map {
                tree.convertValueToText(
                    types[it], selected = false, expanded = false, leaf = true, row = it, hasFocus = false,
                )
            },
        )
    }

    private fun type(name: String) =
        attribute("type", otpErlangTuple(OtpErlangAtom(name), OtpErlangAtom("x"), OtpErlangList()))

    private fun attribute(name: String, value: OtpErlangObject) =
        otpErlangTuple(OtpErlangAtom("attribute"), OtpErlangLong(1), OtpErlangAtom(name), value)
}
