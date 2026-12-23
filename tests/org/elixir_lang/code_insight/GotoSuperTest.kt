package org.elixir_lang.code_insight

import com.intellij.openapi.actionSystem.IdeActions
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.beam.BeamLibraryTestCase
import org.elixir_lang.declaration.enableExpander
import org.elixir_lang.declaration.underTheAssertionKey
import org.elixir_lang.model.psi.protocol.CLAUSE_BEHIND_A_DEFAULTS_HEAD
import org.elixir_lang.model.psi.protocol.NESTED_PROTOCOL_AND_IMPLEMENTATION
import org.elixir_lang.model.psi.protocol.SC_IMPLEMENTATION
import org.elixir_lang.model.psi.protocol.STR_CHARS_PROTOCOL
import org.elixir_lang.model.psi.protocol.caretLocation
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

    /** The head's defaults give the clause the arity the protocol declares. */
    fun testAClauseBehindADefaultsHeadNavigatesToTheProtocolFunction() {
        myFixture.configureByText("p.ex", CLAUSE_BEHIND_A_DEFAULTS_HEAD.replace("def foo([], n)", "def f<caret>oo([], n)"))

        myFixture.performEditorAction(IdeActions.ACTION_GOTO_SUPER)

        assertEquals(myFixture.file.text.indexOf("def foo(t)") + "def ".length, myFixture.caretOffset)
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
        myFixture.configureByText("outer.ex", NESTED_PROTOCOL_AND_IMPLEMENTATION.replace("def p(_)", "def <caret>p(_)"))

        myFixture.performEditorAction(IdeActions.ACTION_GOTO_SUPER)

        assertEquals(myFixture.file.text.indexOf("def p(x)") + "def ".length, myFixture.caretOffset)
    }

    /**
     * Go To Super finds the protocol's function off the EDT, where the expander may run, then goes to it: with "Run the
     * expander" on, `alias Str.Chars, as: SC; defimpl SC` implements `Str.Chars`.
     */
    fun testFindsTheProtocolFunctionOffTheEdt() {
        myFixture.addFileToProject("chars.ex", STR_CHARS_PROTOCOL)
        myFixture.configureByText("z.ex", SC_IMPLEMENTATION.replace("def to_s(", "def <caret>to_s("))
        enableExpander(module, testRootDisposable)

        // On the EDT, as in the IDE, the expander then runs nothing.
        underTheAssertionKey(testRootDisposable) { myFixture.performEditorAction(IdeActions.ACTION_GOTO_SUPER) }

        assertEquals("chars.ex:2", project.caretLocation())
    }
}
