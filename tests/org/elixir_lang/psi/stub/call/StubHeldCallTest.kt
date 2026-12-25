package org.elixir_lang.psi.stub.call

import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.PsiManager
import com.intellij.psi.impl.source.PsiFileImpl
import com.intellij.psi.search.GlobalSearchScope
import com.intellij.psi.stubs.StubIndex
import com.intellij.util.IdempotenceChecker
import org.elixir_lang.declaration.ExpanderSettingTestCase
import org.elixir_lang.expander.dropPsi
import org.elixir_lang.psi.CallDefinitionClause
import org.elixir_lang.psi.Implementation
import org.elixir_lang.psi.Modular
import org.elixir_lang.psi.Module
import org.elixir_lang.psi.NamedElement
import org.elixir_lang.psi.Protocol
import org.elixir_lang.psi.call.Call
import org.elixir_lang.psi.call.StubBased
import org.elixir_lang.psi.call.SyntacticCall
import org.elixir_lang.psi.isLoaded
import org.elixir_lang.psi.loads
import org.elixir_lang.psi.stub.index.ModularName

/** A call held by its stub answers as its tree does, and no question about it loads its file. */
class StubHeldCallTest : ExpanderSettingTestCase() {
    /** [name] is the called name of the row's call, [wanted] the questions it answers yes to. */
    private class Row(val id: String, val name: String, val text: String, val wanted: Set<String>, val stub: Boolean = true)

    override fun setUp() {
        super.setUp()
        IdempotenceChecker.disableRandomChecksUntil(testRootDisposable)
    }

    fun testACallHeldByItsStubAnswersAsItsTreeDoesAndLoadsNoFile() = onTheWalk(::assertStubHeldAsTreeHeld)

    fun testACallHeldByItsStubAnswersAsItsTreeDoesAndLoadsNoFileWithTheExpanderOn() =
        withTheExpanderOn(::assertStubHeldAsTreeHeld)

    private fun assertStubHeldAsTreeHeld() {
        val wrong = mutableListOf<String>()
        val files = ROWS.mapIndexed { index, row -> row to myFixture.addFileToProject("lib/row_$index.ex", row.text).virtualFile }

        for ((row, file) in files) {
            wrong += if (row.stub) wrongAnswers(row, file) else wrongStubs(row, file)
        }

        assertEquals("", wrong.joinToString("\n"))
    }

    private fun wrongAnswers(row: Row, file: VirtualFile): List<String> =
        QUESTIONS.flatMap { (question, ask) ->
            dropPsi(project)
            val call = stubbed(file).last { it.functionName() == row.name }
            assertNotNull("${row.id}'s call has a stub", call.stub)
            assertFalse("${row.id}'s file is let go", isLoaded(project, file))

            val (held, loaded) = loads(project) { ask(call) }
            psi(file).node
            assertNull("${row.id}'s call is read from its tree", call.stub)
            val tree = ask(call)

            val yes = held != null && held != false
            listOfNotNull(
                "${row.id} $question: $held, by its tree $tree".takeIf { held != tree },
                "${row.id} $question: $held, wanted ${question in row.wanted}".takeIf { yes != (question in row.wanted) },
                "${row.id} $question: loads ${loaded.map { it.name }}".takeIf { loaded.isNotEmpty() }
            )
        }

    /** A call with no stub, asked nothing, as no reader holds one. */
    private fun wrongStubs(row: Row, file: VirtualFile): List<String> {
        dropPsi(project)
        val held = stubbed(file).map { it.functionName() }
        val indexed = StubIndex.getInstance().getAllKeys(ModularName.KEY, project).filter { key ->
            StubIndex.getElements(ModularName.KEY, key, project, GlobalSearchScope.fileScope(project, file), NamedElement::class.java)
                .isNotEmpty()
        }
        val outer = if (row.text.startsWith("defmodule $OUTER ")) listOf("defmodule") else emptyList()

        return listOfNotNull(
            "${row.id}: stubs $held, index $indexed".takeIf {
                row.name in held.drop(outer.size) || held.take(outer.size) != outer || indexed.any { it != OUTER }
            }
        )
    }

    /** The calls of [file] that have a stub, each held by it. */
    private fun stubbed(file: VirtualFile): List<StubBased<*>> {
        val psi = psi(file)
        assertFalse("$file is let go", psi.isContentsLoaded)

        return psi.stubTree!!.plainList.filterIsInstance<Stub<*>>().map { it.psi as StubBased<*> }
    }

    private fun psi(file: VirtualFile): PsiFileImpl = PsiManager.getInstance(project).findFile(file) as PsiFileImpl

    private companion object {
        const val OUTER = "Outer"
        val MODULE = setOf("Module.is", "Modular.is")
        val PROTOCOL = setOf("Protocol.is", "Modular.is")
        val IMPLEMENTATION = setOf("Implementation.is", "Modular.is")
        val CLAUSE = setOf("definer", "CallDefinitionClause.is")
        val HEAD = setOf("isWrittenHead")

        /** What is built on a call's arity, `do` block and place as a head. */
        val QUESTIONS: Map<String, (Call) -> Any?> = linkedMapOf(
            "Implementation.is" to { call -> Implementation.`is`(call) },
            "Module.is" to { call -> Module.`is`(call) },
            "Protocol.is" to { call -> Protocol.`is`(call) },
            "Modular.is" to { call -> Modular.`is`(call) },
            "Module.isCreate" to { call -> Module.isCreate(SyntacticCall.of(call)) },
            "definer" to { call -> CallDefinitionClause.definer(call) },
            "isWrittenHead" to { call -> CallDefinitionClause.isWrittenHead(SyntacticCall.of(call)) },
            "CallDefinitionClause.is" to { call -> CallDefinitionClause.`is`(call) },
        )

        fun inOuter(text: String) = "defmodule $OUTER do\n  $text\nend\n"

        val ROWS = listOf(
            Row("module, block", "defmodule", "defmodule A do\nend\n", MODULE),
            Row("module, keyword", "defmodule", "defmodule A, do: nil\n", MODULE),
            Row("module, parentheses", "defmodule", "defmodule(A, do: nil)\n", MODULE),
            Row("module, dotted", "defmodule", "defmodule A.B do\nend\n", MODULE),
            Row("module, atom", "defmodule", "defmodule :a do\nend\n", MODULE),
            Row("module, qualified", "defmodule", "Kernel.defmodule A do\nend\n", MODULE),
            Row("nested module", "defmodule", inOuter("defmodule B do\n  end"), MODULE),
            Row("nested protocol", "defprotocol", inOuter("defprotocol Q do\n  end"), PROTOCOL),
            Row("nested implementation", "defimpl", inOuter("defimpl P, for: T do\n  end"), IMPLEMENTATION),
            Row("module in an if", "defmodule", "if true do\n  defmodule C do\n  end\nend\n", MODULE),
            Row("definition, keyword", "def", inOuter("def f(a), do: a"), CLAUSE),
            Row("definition, guard", "def", inOuter("def f(a) when a do\n  end"), CLAUSE),
            Row("definition, bodiless", "def", inOuter("def f(a)"), CLAUSE),
            Row("protocol, block", "defprotocol", "defprotocol P do\nend\n", PROTOCOL),
            Row("protocol, keyword", "defprotocol", "defprotocol P, do: nil\n", PROTOCOL),
            Row("implementation, for", "defimpl", "defimpl P, for: T do\nend\n", IMPLEMENTATION),
            Row("implementation, in a module", "defimpl", inOuter("defimpl P do\n  end"), IMPLEMENTATION),
            Row("piped, block", "defmodule", "A |> defmodule do\nend\n", MODULE),
            Row("piped, keyword", "defmodule", "A |> defmodule(do: nil)\n", MODULE),
            Row("no body", "defmodule", "defmodule A\n", emptySet(), stub = false),
            Row("no body, parentheses", "defmodule", "defmodule(A)\n", emptySet(), stub = false),
        ) + listOf("defmodule", "defprotocol", "defimpl").flatMap { name ->
            listOf(
                Row("written head $name, plain", name, inOuter("defmacro $name(name, do: block)"), emptySet(), stub = false),
                Row(
                    "written head $name, body",
                    name,
                    inOuter("defmacro $name(name, do: block) do\n    block\n  end"),
                    emptySet(),
                    stub = false
                ),
                Row(
                    "written head $name, when",
                    name,
                    inOuter("defmacro $name(name, do: block) when is_atom(name) do\n    block\n  end"),
                    emptySet(),
                    stub = false
                ),
                Row("delegated $name", name, inOuter("defdelegate $name(name, block), to: X"), HEAD),
                Row("delegated $name, do", name, inOuter("defdelegate $name(name, do: block), to: X"), HEAD),
            )
        }
    }
}
