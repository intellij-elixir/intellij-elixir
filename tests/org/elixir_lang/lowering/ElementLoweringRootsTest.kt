package org.elixir_lang.lowering

import com.intellij.lang.injection.InjectedLanguageManager
import com.intellij.openapi.command.WriteCommandAction
import com.intellij.psi.PsiDocumentManager
import com.intellij.psi.PsiFile
import com.intellij.psi.util.PsiTreeUtil
import org.elixir_lang.ElixirLanguage
import org.elixir_lang.PlatformTestCase
import org.elixir_lang.model.psi.config.withSigilInjection
import org.elixir_lang.psi.ElementFactory
import org.elixir_lang.psi.HeredocLiteral

/** [ElementLowering] on each kind of file root the IDE lowers elements in. */
class ElementLoweringRootsTest : PlatformTestCase() {
    override fun getTestDataPath(): String = RootGoldens.DIRECTORY

    fun testPlain() {
        myFixture.configureByFile("plain.ex")
        RootGoldens.assertQuotes("plain", myFixture.file)
    }

    fun testAnEditMovesTheLines() {
        myFixture.configureByFile("plain.ex")
        RootGoldens.assertQuotes("plain", myFixture.file)

        insertTwoLines(0)

        RootGoldens.assertQuotes("plainAfterEdit", myFixture.file)
    }

    fun testEex() {
        myFixture.configureByFile("template.html.eex")
        RootGoldens.assertQuotes("eex", myFixture.file.viewProvider.getPsi(ElixirLanguage))
    }

    fun testHeex() {
        myFixture.configureByFile("template.html.heex")
        RootGoldens.assertQuotes("heex", myFixture.file.viewProvider.getPsi(ElixirLanguage))
    }

    fun testAnEditMovesTheLinesInHeex() {
        myFixture.configureByFile("template.html.heex")
        RootGoldens.assertQuotes("heex", myFixture.file.viewProvider.getPsi(ElixirLanguage))

        insertTwoLines(0)

        RootGoldens.assertQuotes("heexAfterEdit", myFixture.file.viewProvider.getPsi(ElixirLanguage))
    }

    fun testDocExample() {
        myFixture.configureByFile("doc.ex")
        val heredoc = PsiTreeUtil.findChildrenOfType(myFixture.file, HeredocLiteral::class.java).first()
        val injected = mutableListOf<PsiFile>()
        InjectedLanguageManager.getInstance(project).enumerateEx(heredoc, myFixture.file, true) { psi, _ ->
            if (psi.language == ElixirLanguage) injected += psi
        }

        RootGoldens.assertQuotes("doc", injected.singleOrNull())
    }

    fun testTemplateSigil() = withSigilFile { RootGoldens.assertQuotes("sigil", inSigil()) }

    fun testAnEditInATemplateSigilMovesTheLines() = withSigilFile {
        RootGoldens.assertQuotes("sigil", inSigil())

        insertTwoLines(myFixture.file.text.indexOf("    <div>"))

        RootGoldens.assertQuotes("sigilAfterEdit", inSigil())
    }

    fun testCompletionCopy() {
        myFixture.configureByFile("plain.ex")
        RootGoldens.assertQuotes("plain", myFixture.file.copy() as PsiFile)
    }

    fun testDocumentationLinkFile() {
        RootGoldens.assertQuotes("documentationLink", ElementFactory.createFile(project, ":lists"))
    }

    /** [test], with `sigil.ex`, whose `~H` is injected, in the editor. */
    private fun withSigilFile(test: () -> Unit) = myFixture.withSigilInjection {
        myFixture.configureByFile("sigil.ex")
        test()
    }

    /** The Elixir injected in the editor's `~H`. */
    private fun inSigil(): PsiFile? =
        InjectedLanguageManager.getInstance(project)
            .findInjectedElementAt(myFixture.file, myFixture.file.text.indexOf(":b"))
            ?.containingFile?.viewProvider?.getPsi(ElixirLanguage)

    private fun insertTwoLines(offset: Int) {
        WriteCommandAction.runWriteCommandAction(project) {
            myFixture.editor.document.insertString(offset, "\n\n")
            PsiDocumentManager.getInstance(project).commitDocument(myFixture.editor.document)
        }
    }
}
