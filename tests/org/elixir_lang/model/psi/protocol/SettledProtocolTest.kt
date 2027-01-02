package org.elixir_lang.model.psi.protocol

import com.intellij.openapi.application.runWriteActionAndWait
import com.intellij.openapi.vfs.VfsUtil
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.PsiDocumentManager
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiManager
import com.intellij.psi.search.searches.DefinitionsScopedSearch
import com.intellij.psi.util.PsiTreeUtil
import org.elixir_lang.declaration.enableExpander
import org.elixir_lang.declaration.underTheAssertionKey
import org.elixir_lang.expander.LegSdkFixtureTestCase
import org.elixir_lang.expander.ProjectModules
import org.elixir_lang.expander.dropPsi
import org.elixir_lang.expander.edit
import org.elixir_lang.junit.onPooledThread
import org.elixir_lang.junit.read
import org.elixir_lang.psi.Implementation
import org.elixir_lang.psi.Protocol
import org.elixir_lang.psi.call.Call
import org.elixir_lang.psi.loads

/**
 * With "Run the expander" on, a `defimpl` whose protocol its file's text settles is paired with it from that text: its
 * file is neither run nor parsed. One after a `use`, which may alias the name, is paired as its file's run says.
 */
class SettledProtocolTest : LegSdkFixtureTestCase() {
    fun testASettledImplementationsFileIsNotRun() {
        val protocols = addImplementations()

        val (found, runs) = onPooledThread { ProjectModules.getInstance(project).runs { read { implementations(protocols, "Q.P") } } }

        assertEquals("$ALIASED:4, $USES:4", read { places(found) })
        assertEquals("runs: $runs", emptyList<String>(), runs.filter { it in SETTLED })
    }

    fun testASettledImplementationsFileIsNotParsed() {
        val protocols = addImplementations()
        dropPsi(project)

        val (found, loaded) = loads(project) { onPooledThread { read { implementations(protocols, "Q.P") } } }

        assertEquals("$ALIASED:4, $USES:4", read { places(found) })
        assertEquals("loaded: $loaded", emptyList<String>(), loaded.map { it.name }.filter { it in SETTLED })
    }

    /** The EDT may not run a file, and its text is enough. */
    fun testAColdFilesProtocolIsFoundOnTheEdt() {
        addImplementations()
        val defimpl = calls(psi(file("lib/$ALIASED"))).single(Implementation::`is`)

        val protocols = underTheAssertionKey(myFixture.testRootDisposable) { Implementation.protocols(defimpl) }

        assertEquals("$PROTOCOLS:5", places(protocols))
    }

    fun testAnEditThatUnsettlesTheProtocol() = assertFollowsEachText { file, text -> edit(project, psi(file), text) }

    fun testAWriteToAFileWithNoTree() = assertFollowsEachText { file, text ->
        PsiManager.getInstance(project).dropPsiCaches()
        runWriteActionAndWait { VfsUtil.saveText(file, text) }
        PsiDocumentManager.getInstance(project).commitAllDocuments()
    }

    /** Each text of one file, [write] putting it there, has its `defimpl` found from the protocol Elixir gives it, and from no other. */
    private fun assertFollowsEachText(write: (VirtualFile, String) -> Unit) {
        enableExpander(myFixture.testRootDisposable)
        val protocols = caller(PROTOCOLS_TEXT, "lib/$PROTOCOLS").virtualFile
        val file = caller(TEXTS.first().second, "lib/implementation.ex").virtualFile

        for ((expected, text) in TEXTS + TEXTS.reversed()) {
            write(file, text)

            val found = listOf("P", "Q.P").filter { name -> onPooledThread { read { implementations(protocols, name) } }.isNotEmpty() }
            assertEquals(text, listOf(expected), found)
        }
    }

    /** Adds the files, and gives the one of the protocols. */
    private fun addImplementations(): VirtualFile {
        enableExpander(myFixture.testRootDisposable)
        // For a module of the project: before Elixir 1.13 a run of the protocol's file also runs what implements it for a
        // built-in type, as `impl_for/1` calls each by name.
        val defimpl = DEFIMPL.replace("Integer", "Plain")
        caller("defmodule Aliased do\n  alias Q.P\n\n  $defimpl\nend", "lib/$ALIASED")
        caller("defmodule Uses do\n  use Brings\n\n  $defimpl\nend", "lib/$USES")
        caller("defmodule Plain do\n  $defimpl\nend", "lib/$PLAIN")

        return caller(PROTOCOLS_TEXT, "lib/$PROTOCOLS").virtualFile
    }

    /** What Go to Implementation finds for the `defprotocol` of [protocols] named [name]. */
    private fun implementations(protocols: VirtualFile, name: String): List<PsiElement> {
        val protocol = calls(psi(protocols)).single { Protocol.`is`(it) && it.name == name }

        return DefinitionsScopedSearch.search(protocol).findAll().toList()
    }

    private fun calls(file: PsiFile): Collection<Call> = PsiTreeUtil.findChildrenOfType(file, Call::class.java)

    private fun psi(file: VirtualFile): PsiFile = PsiManager.getInstance(project).findFile(file)!!

    private fun places(elements: List<PsiElement>): String = elements.map { place(it).removePrefix("lib/") }.sorted().joinToString()

    private companion object {
        const val PROTOCOLS = "protocols.ex"
        const val ALIASED = "aliased.ex"
        const val USES = "uses.ex"
        const val PLAIN = "plain.ex"
        val SETTLED = setOf(ALIASED, PLAIN)

        const val PROTOCOLS_TEXT = """defprotocol P do
  def f(x)
end

defprotocol Q.P do
  def f(x)
end

defmodule Brings do
  defmacro __using__(_) do
    quote do
      alias Q.P
    end
  end
end"""

        const val DEFIMPL = "defimpl P, for: Integer do\n    def f(_), do: 1\n  end"

        /** Settled as `P`; `Q.P` through a `use`, and so not settled; settled as `Q.P`; `P` after an `import`, and so not settled. */
        val TEXTS = listOf(
            "P" to "defmodule Outer do\n  $DEFIMPL\nend\n",
            "Q.P" to "defmodule Outer do\n  use Brings\n  $DEFIMPL\nend\n",
            "Q.P" to "defmodule Outer do\n  alias Q.P\n  $DEFIMPL\nend\n",
            "P" to "defmodule Outer do\n  import Enum\n  $DEFIMPL\nend\n",
        )
    }
}
