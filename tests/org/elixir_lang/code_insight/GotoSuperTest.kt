package org.elixir_lang.code_insight

import com.intellij.openapi.actionSystem.IdeActions
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.beam.BeamLibraryTestCase
import org.elixir_lang.declaration.enableExpander
import org.elixir_lang.psi.CallDefinitionClause
import org.elixir_lang.psi.Protocol
import org.elixir_lang.psi.call.Call
import java.io.File

class GotoSuperTest : BeamLibraryTestCase() {
    override fun getTestDataPath(): String = "testData/org/elixir_lang/code_insight/goto_super"

    /** `Count`, a compiled protocol, from `beam/count.ex.txt`. */
    override val ebinDirectory: File
        get() = File("testData/org/elixir_lang/model/psi/protocol/implementation_rule/ebin").absoluteFile

    @RequiresReadLock
    fun testDefimplFunctionNavigatesToProtocolFunction() {
        myFixture.configureByFile("defimpl_to_defprotocol.ex")

        myFixture.performEditorAction(IdeActions.ACTION_GOTO_SUPER)

        val leaf = myFixture.file.findElementAt(myFixture.caretOffset)
        assertNotNull("Goto Super should move caret to a protocol function", leaf)

        val callDefinitionClause = generateSequence(leaf!!) { it.parent }
            .filterIsInstance<Call>()
            .firstOrNull { CallDefinitionClause.`is`(it) }
        assertNotNull("Caret should be inside a call-definition clause", callDefinitionClause)

        val enclosingModular = CallDefinitionClause.enclosingModularMacroCall(callDefinitionClause!!)
        assertNotNull("Expected enclosing modular macro call", enclosingModular)
        assertTrue("Expected enclosing modular to be defprotocol", Protocol.`is`(enclosingModular!!))
        assertEquals("run", CallDefinitionClause.nameIdentifier(callDefinitionClause)?.text)
    }

    @RequiresReadLock
    fun testDefimplOfModuleAliasFunctionNavigatesToProtocolFunction() {
        myFixture.configureByFile("defimpl_of_module_alias_to_defprotocol.ex")

        myFixture.performEditorAction(IdeActions.ACTION_GOTO_SUPER)

        assertEquals(myFixture.file.text.indexOf("def run(value)") + "def ".length, myFixture.caretOffset)
    }

    fun testDefimplOfACompiledProtocolNavigatesToTheCompiledFunction() {
        myFixture.configureByText(
            "count_impl.ex",
            "defimpl Count, for: List do\n  def <caret>count(list), do: length(list)\nend\n"
        )

        myFixture.performEditorAction(IdeActions.ACTION_GOTO_SUPER)

        assertEquals(
            listOf("Elixir.Count.beam"),
            FileEditorManager.getInstance(project).selectedFiles.map { it.name }
        )
    }

    /** With "Run the expander" on, `defimpl P` beside a nested `defprotocol P` implements `Outer.P`. */
    fun testANestedDefimplFunctionNavigatesToItsNestedProtocolFunction() {
        enableExpander(module, testRootDisposable)
        myFixture.configureByText(
            "outer.ex",
            "defmodule Outer do\n  defprotocol P do\n    def p(x)\n  end\n\n  defimpl P, for: Map do\n    def <caret>p(_), do: 1\n  end\nend\n"
        )

        myFixture.performEditorAction(IdeActions.ACTION_GOTO_SUPER)

        assertEquals(myFixture.file.text.indexOf("def p(x)") + "def ".length, myFixture.caretOffset)
    }
}
