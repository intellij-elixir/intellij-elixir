@file:Suppress("UnstableApiUsage")

package org.elixir_lang.model.psi

import com.intellij.codeInsight.template.impl.TemplateManagerImpl
import com.intellij.injected.editor.DocumentWindow
import com.intellij.lang.injection.InjectedLanguageManager
import com.intellij.model.Symbol
import com.intellij.model.psi.impl.targetSymbols
import com.intellij.openapi.actionSystem.IdeActions
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.command.WriteCommandAction
import com.intellij.openapi.util.TextRange
import com.intellij.psi.PsiDocumentManager
import com.intellij.psi.PsiFile
import org.elixir_lang.PlatformTestCase
import org.elixir_lang.code_insight.renameTargetAtCaret
import org.elixir_lang.code_insight.usageViewUsagesAtCaret
import org.elixir_lang.declaration.disableExpander
import org.elixir_lang.declaration.enableHtmlInjection
import org.elixir_lang.injection.ElixirSigilInjector
import org.elixir_lang.junit.read
import org.elixir_lang.model.psi.alias.AliasSymbol
import org.elixir_lang.model.psi.callback.Callback
import org.elixir_lang.model.psi.function.FunctionSymbol
import org.elixir_lang.model.psi.function.NearMiss
import org.elixir_lang.model.psi.generic_server.GenServerHandlerTarget
import org.elixir_lang.model.psi.module.ModuleSymbol
import org.elixir_lang.model.psi.module_attribute.ModuleAttributeSymbol
import org.elixir_lang.model.psi.protocol.ProtocolFunction
import org.elixir_lang.model.psi.type.TypeSymbol
import org.elixir_lang.model.psi.type.TypeVariableSymbol
import org.elixir_lang.model.psi.variable.VariableSymbol

/** A documentation heredoc carries Markdown and Elixir fragments, so a place in one is found, renamed and held on its host. */
class DocumentationExampleUsagesTest : PlatformTestCase() {
    fun testFindUsagesListsEveryCallInADocumentationExample() {
        val docs = configureCallsInExamples()
        val expected = docs.text.lines()
            .mapIndexedNotNull { index, line -> "docs.ex:${index + 1}:double".takeIf { "Calc.double(" in line } }

        val (found, logged) = captureLoggedErrors { myFixture.usageViewUsagesAtCaret(project) }
        val described = read { found.map { (file, range) -> describeRange(file, range) } }

        assertEquals(12, expected.size)
        assertEquals(
            expected.sorted() to emptyList<String>(),
            described.sorted() to logged.map { it.message.lines().first() }
        )
    }

    fun testRenameRewritesEveryCallInADocumentationExample() {
        val docs = configureCallsInExamples()
        val before = docs.text

        myFixture.renameTargetAtCaret("triple")

        assertEquals(before.replace("Calc.double(", "Calc.triple("), documentText(docs))
    }

    fun testShiftF6InADocumentationExampleOpensTheRenameDialog() {
        myFixture.configureByText("a.ex", EXAMPLE_VARIABLE)

        assertShiftF6OpensTheDialog("z")
    }

    fun testShiftF6InATemplateOpensTheRenameDialog() {
        configureTemplate()

        assertShiftF6OpensTheDialog("w")
    }

    fun testTheDialogRenamesAVariableInADocumentationExample() {
        myFixture.configureByText("a.ex", EXAMPLE_VARIABLE)

        myFixture.renameTargetAtCaret("z")

        assertEquals(
            EXAMPLE_VARIABLE.replace("<caret>", "").replace("y = 1", "z = 1").replace("y + 1", "z + 1"),
            hostText()
        )
    }

    fun testTheDialogRenamesAVariableInATemplate() {
        configureTemplate()
        val before = hostText()

        myFixture.renameTargetAtCaret("w")

        assertEquals(before.replace("{x <- @items}>{x}", "{w <- @items}>{w}"), hostText())
    }

    fun testTheDialogRenamesAFunctionDeclaredInADocumentationExample() {
        myFixture.configureByText("a.ex", EXAMPLE_FUNCTION)

        myFixture.renameTargetAtCaret("bump")

        assertEquals(EXAMPLE_FUNCTION.replace("<caret>", "").replace("increment", "bump"), hostText())
    }

    fun testTheDialogRenamesAModuleDeclaredInADocumentationExample() {
        myFixture.configureByText("a.ex", EXAMPLE_MODULE)

        myFixture.renameTargetAtCaret("Tally")

        assertEquals(EXAMPLE_MODULE.replace("<caret>", "").replace("Counter", "Tally"), hostText())
    }

    fun testRenameAddsAsToADelegationInADocumentationExample() {
        val written = (0 until 24).map { n ->
            myFixture.configureByText(
                "a$n.ex",
                "defmodule A$n do\n  @doc \"\"\"\n  Example:\n\n      defmodule D$n do\n" +
                    "        defdelegate dou<caret>ble(x), to: Missing\n      end\n\n  More prose.\n  \"\"\"\n" +
                    "  def f, do: :ok\nend\n"
            )
            val before = hostText()

            myFixture.renameTargetAtCaret("triple")

            before.replace("double(x), to: Missing", "triple(x), to: Missing, as: :double") to hostText()
        }

        assertEquals(written.map { it.first }, written.map { it.second })
    }

    fun testAVariablePointerInADocumentationExampleRestoresAfterAnEdit() {
        assertPointersRestore<VariableSymbol>("y = 1\n<caret>y + 1")
    }

    fun testAParameterPointerInADocumentationExampleRestoresAfterAnEdit() {
        assertPointersRestore<VariableSymbol>("defmodule C{n} do\n  def g(x), do: <caret>x\nend")
    }

    fun testAFunctionPointerInADocumentationExampleRestoresAfterAnEdit() {
        assertPointersRestore<FunctionSymbol>("defmodule C{n} do\n  def <caret>inc(x), do: x\nend")
    }

    fun testAModulePointerInADocumentationExampleRestoresAfterAnEdit() {
        assertPointersRestore<ModuleSymbol>("defmodule <caret>C{n} do\nend")
    }

    fun testAModuleAttributePointerInADocumentationExampleRestoresAfterAnEdit() {
        assertPointersRestore<ModuleAttributeSymbol>("defmodule C{n} do\n  @<caret>limit 1\n  def g, do: @limit\nend")
    }

    fun testATypePointerInADocumentationExampleRestoresAfterAnEdit() {
        assertPointersRestore<TypeSymbol>("defmodule C{n} do\n  @type <caret>t :: integer()\nend")
    }

    fun testATypeVariablePointerInADocumentationExampleRestoresAfterAnEdit() {
        assertPointersRestore<TypeVariableSymbol>("defmodule C{n} do\n  @type box(<caret>item) :: [item]\nend")
    }

    fun testACallbackPointerInADocumentationExampleRestoresAfterAnEdit() {
        assertPointersRestore<Callback>("defmodule C{n} do\n  @callback <caret>run(term()) :: :ok\nend")
    }

    fun testAProtocolFunctionPointerInADocumentationExampleRestoresAfterAnEdit() {
        assertPointersRestore<ProtocolFunction>("defprotocol P{n} do\n  def <caret>size(data)\nend")
    }

    fun testAGenServerHandlerPointerInADocumentationExampleRestoresAfterAnEdit() {
        assertPointersRestore<GenServerHandlerTarget>(
            "defmodule S{n} do\n  use GenServer\n  def get(pid), do: GenServer.call(pid, :g<caret>et)\n" +
                "  def handle_call(:get, _from, s), do: {:reply, s, s}\nend"
        )
    }

    fun testAnAliasPointerInADocumentationExampleRestoresAfterAnEdit() {
        assertPointersRestore<AliasSymbol>("alias Foo.Bar, as: <caret>Baz\nBaz.run()")
    }

    fun testAWrongArityPointerInADocumentationExampleRestoresAfterAnEdit() {
        // A near miss is the walk's answer: with Run the expander on there is none to point at.
        disableExpander(testRootDisposable)
        assertPointersRestore<NearMiss>("defmodule C{n} do\n  def inc(x), do: x\n  def g, do: <caret>inc(1, 2)\nend")
    }

    /**
     * That a pointer to the [T] at the caret in [example], written in documentation, restores after an edit above it to
     * the [T] at the caret then. Which injected language the platform would restore into differs from file to file, so
     * many files are tried.
     */
    private inline fun <reified T : Symbol> assertPointersRestore(example: String) {
        val lost = (0 until 24).filter { n ->
            val code = "defmodule A$n do\n  @doc \"\"\"\n  Example:\n\n" +
                example.replace("{n}", "$n").prependIndent("      ") +
                "\n\n  More prose.\n  \"\"\"\n  def f, do: :ok\nend\n"
            myFixture.configureByText("a$n.ex", code)
            val host = topLevelFile()
            val offset = code.indexOf("<caret>")
            val pointer = read { symbolAt(host, offset).filterIsInstance<T>().single().createPointer() }

            WriteCommandAction.runWriteCommandAction(project) {
                val documents = PsiDocumentManager.getInstance(project)
                documents.getDocument(host)!!.insertString(0, ABOVE)
                documents.commitAllDocuments()
            }

            read {
                val restored = pointer.dereference()
                val written = symbolAt(host, offset + ABOVE.length).filterIsInstance<T>().single()

                restored == null || restored != written || placeOf(restored) != placeOf(written)
            }
        }

        assertEquals(emptyList<Int>(), lost)
    }

    /** Where [symbol] is, which its equality leaves out. */
    private fun placeOf(symbol: Symbol): Pair<PsiFile, TextRange> = when (symbol) {
        is ElixirSymbolWithUsages -> symbol.file to symbol.range
        is GenServerHandlerTarget -> symbol.file to symbol.range
        is NearMiss -> placeOf(symbol.renameTarget)
        else -> error("No place is known for $symbol")
    }

    private fun symbolAt(host: PsiFile, offset: Int): Collection<Symbol> {
        val element = InjectedLanguageManager.getInstance(project).findInjectedElementAt(host, offset)!!
        val fragment = element.containingFile
        val window = PsiDocumentManager.getInstance(project).getDocument(fragment) as DocumentWindow

        return targetSymbols(fragment, window.hostToInjected(offset))
    }

    /** `def double` at the caret, and twelve `@doc` examples that call it, each with text after it in its heredoc. */
    private fun configureCallsInExamples(): PsiFile {
        val docs = (1..12).joinToString("") { n ->
            "  @doc \"\"\"\n" +
                "  Doubles the number given to it, as this example of the function shows:\n" +
                "\n" +
                "      iex> Calc.double($n)\n" +
                "      ${2 * n}\n" +
                "\n" +
                "  \"\"\"\n" +
                "  def f$n, do: :ok\n\n"
        }
        val file = myFixture.addFileToProject("lib/docs.ex", "defmodule Docs do\n$docs end\n")
        myFixture.configureByText("calc.ex", "defmodule Calc do\n  def dou<caret>ble(x), do: x * 2\nend\n")

        return file
    }

    private fun configureTemplate() {
        enableHtmlInjection(testRootDisposable)
        InjectedLanguageManager.getInstance(project).registerMultiHostInjector(ElixirSigilInjector(), testRootDisposable)
        myFixture.configureByText(
            "a.ex",
            "defmodule A do\n  def render(assigns) do\n    ~H'''\n    <li :for={<caret>x <- @items}>{x}</li>\n" +
                "    '''\n  end\nend\n"
        )
    }

    /** Shift+F6, then typing [newName] into an in-place rename if one started. */
    private fun assertShiftF6OpensTheDialog(newName: String) {
        TemplateManagerImpl.setTemplateTesting(testRootDisposable)
        val before = hostText()
        var dialog = false

        ApplicationManager.getApplication().invokeAndWait {
            try {
                myFixture.performEditorAction(IdeActions.ACTION_RENAME)
            } catch (e: IllegalStateException) {
                // A headless dialog is never modal, so the Rename dialog's showAndGet throws once it is built.
                if (e.stackTrace.none { it.methodName == "showDialogAndRename" }) throw e
                dialog = true
            }
            if (TemplateManagerImpl.getTemplateState(myFixture.editor) != null) myFixture.type(newName)
        }

        assertEquals(before to true, hostText() to dialog)
    }

    private fun hostText(): String = documentText(topLevelFile())

    private fun documentText(file: PsiFile): String =
        read { PsiDocumentManager.getInstance(project).getDocument(file)!!.text }

    private companion object {
        const val ABOVE = "# above\n# the module\n"
        const val EXAMPLE_VARIABLE = "defmodule A do\n  @doc \"\"\"\n  Example:\n\n      y = 1\n      <caret>y + 1\n\n" +
            "  More prose.\n  \"\"\"\n  def f, do: :ok\nend\n"
        const val EXAMPLE_FUNCTION = "defmodule A do\n  @doc \"\"\"\n  Example:\n\n      defmodule Counter do\n" +
            "        def <caret>increment(x), do: x + 1\n        def twice(x), do: increment(increment(x))\n" +
            "      end\n\n  More prose.\n  \"\"\"\n  def f, do: :ok\nend\n"
        const val EXAMPLE_MODULE = "defmodule A do\n  @doc \"\"\"\n  Example:\n\n      defmodule <caret>Counter do\n" +
            "        def zero, do: 0\n      end\n\n  More prose.\n  \"\"\"\n" +
            "  def f, do: :ok\nend\n"
    }
}
