package org.elixir_lang.expander

import com.intellij.psi.PsiFile
import com.intellij.psi.PsiFileFactory
import com.intellij.psi.stubs.StubElement
import com.intellij.psi.util.PsiTreeUtil
import org.elixir_lang.ElixirFileType
import org.elixir_lang.PlatformTestCase
import org.elixir_lang.psi.Definition
import org.elixir_lang.psi.Implementation
import org.elixir_lang.psi.call.Call
import org.elixir_lang.psi.stub.call.Stubbic
import org.elixir_lang.psi.stub.type.File

/** A `defimpl`'s stub keeps what [LexicalAliases.protocolSettledBy] answers of its file's tree. */
class SettledProtocolStubTest : PlatformTestCase() {
    fun testRows() = assertKept(SettledProtocolFiles.rows().associate { it.name to it.text })

    fun testElixirsOwnFiles() = assertKept(SettledProtocolFiles.elixirsOwn())

    private fun assertKept(texts: Map<String, String>) {
        val kept = texts.mapValues { (_, text) ->
            stubs(File.INSTANCE.builder.buildStubTree(file(text))).filterIsInstance<Stubbic>()
                .filter { it.definition == Definition.IMPLEMENTATION }.map { it.settledProtocol }
        }
        val answered = texts.mapValues { (_, text) ->
            PsiTreeUtil.findChildrenOfType(file(text), Call::class.java).filter(Implementation::`is`)
                .map { LexicalAliases.protocolSettledBy(it).orEmpty() }
        }

        assertEquals(rendered(answered), rendered(kept))
        assertTrue("some are settled", kept.values.flatten().any { it.isNotEmpty() })
    }

    private fun file(text: String): PsiFile =
        PsiFileFactory.getInstance(project).createFileFromText("settled.ex", ElixirFileType.INSTANCE, text)

    private fun stubs(stub: StubElement<*>): List<StubElement<*>> = listOf(stub) + stub.childrenStubs.flatMap(::stubs)

    private fun rendered(protocols: Map<String, List<String>>): String =
        protocols.entries.joinToString("\n") { (name, atoms) -> "$name: $atoms" }
}
