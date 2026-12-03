package org.elixir_lang.model.psi.protocol

import com.intellij.psi.util.PsiTreeUtil
import org.elixir_lang.declaration.ExpanderSettingTestCase
import org.elixir_lang.psi.Protocol
import org.elixir_lang.psi.call.Call

/**
 * The `defimpl`s a protocol's reverse reading finds, where the `defimpl` names its protocol through a nesting or an
 * alias. With "Run the expander" on, it finds each `defimpl` whose protocol Elixir expands to this one; with it off,
 * it finds each whose protocol is written as this one's name.
 */
class NestedImplementationPairingTest : ExpanderSettingTestCase() {
    fun testANestedImplementationWithTheSettingOff() =
        assertEquals(listOf("outer.ex:6"), implementations(NESTED, "outer.ex", 2))

    fun testANestedImplementationWithTheSettingOn() = withTheExpanderOn {
        assertEquals(listOf("outer.ex:6"), implementations(NESTED, "outer.ex", 2))
    }

    fun testAnAliasedImplementationWithTheSettingOff() =
        assertEquals(listOf("y.ex:4"), implementations(ALIASED, "x.ex", 2))

    fun testAnAliasedImplementationWithTheSettingOn() = withTheExpanderOn {
        assertEquals(listOf("y.ex:4"), implementations(ALIASED, "x.ex", 2))
    }

    /** With the setting off, the written `SC` names no protocol. */
    fun testAnImplementationOfAnAsAliasWithTheSettingOff() =
        assertEquals(emptyList<String>(), implementations(AS_ALIASED, "chars.ex", 1))

    fun testAnImplementationOfAnAsAliasWithTheSettingOn() = withTheExpanderOn {
        assertEquals(listOf("z.ex:4"), implementations(AS_ALIASED, "chars.ex", 1))
    }

    fun testANestedImplementationWithoutForWithTheSettingOff() =
        assertEquals(listOf("outer.ex:6"), implementations(NESTED_WITHOUT_FOR, "outer.ex", 2))

    fun testANestedImplementationWithoutForWithTheSettingOn() = withTheExpanderOn {
        assertEquals(listOf("outer.ex:6"), implementations(NESTED_WITHOUT_FOR, "outer.ex", 2))
    }

    /** With the setting off, both protocols are written `P`, so each finds the `defimpl`. */
    fun testATopLevelAndANestedProtocolOfOneNameWithTheSettingOff() {
        assertEquals(listOf("outer.ex:6"), implementations(TOP_LEVEL_AND_NESTED, "outer.ex", 2))
        assertEquals(listOf("outer.ex:6"), implementations(TOP_LEVEL_AND_NESTED, "p.ex", 1))
    }

    /** `defimpl P` in `Outer` beside its own `defprotocol P` implements `Outer.P`, not the top-level `P`. */
    fun testATopLevelAndANestedProtocolOfOneNameWithTheSettingOn() = withTheExpanderOn {
        assertEquals(listOf("outer.ex:6"), implementations(TOP_LEVEL_AND_NESTED, "outer.ex", 2))
        assertEquals(emptyList<String>(), implementations(TOP_LEVEL_AND_NESTED, "p.ex", 1))
    }

    /** Each `defimpl` [files] holds that the reverse reading of the `defprotocol` on [line] of [file] finds, as `file:line`. */
    private fun implementations(files: Map<String, String>, file: String, line: Int): List<String> {
        for ((name, text) in files) if (myFixture.findFileInTempDir(name) == null) myFixture.addFileToProject(name, text)

        val defprotocol = PsiTreeUtil.collectElementsOfType(psiManager.findFile(myFixture.findFileInTempDir(file))!!, Call::class.java)
            .single { Protocol.`is`(it) && it.location() == "$file:$line" }

        return buildList { Protocol.processImplementations(defprotocol) { add(it.location()) } }
    }

    private companion object {
        val NESTED = mapOf("outer.ex" to NESTED_PROTOCOL_AND_IMPLEMENTATION)
        val ALIASED = mapOf("x.ex" to ALIASED_PROTOCOL, "y.ex" to ALIASED_IMPLEMENTATION)
        val AS_ALIASED = mapOf("chars.ex" to STR_CHARS_PROTOCOL, "z.ex" to SC_IMPLEMENTATION)
        val NESTED_WITHOUT_FOR = mapOf("outer.ex" to NESTED_PROTOCOL_AND_IMPLEMENTATION.replace("defimpl P, for: Map", "defimpl P"))
        val TOP_LEVEL_AND_NESTED = NESTED + ("p.ex" to TOP_LEVEL_PROTOCOL)
    }
}
