package org.elixir_lang.code_insight.enter

import com.intellij.psi.PsiDocumentManager
import com.intellij.psi.impl.source.tree.injected.InjectedLanguageEditorUtil
import com.intellij.testFramework.fixtures.CodeInsightTestFixture

/** The host document's text with `▮` at each caret, which Enter may leave past its line's end, in virtual space. */
fun CodeInsightTestFixture.textWithCarets(): String {
    val host = InjectedLanguageEditorUtil.getTopLevelEditor(editor)
    val text = StringBuilder(host.document.text)

    for (caret in host.caretModel.allCarets.sortedByDescending { it.offset }) {
        val past = caret.visualPosition.column - host.offsetToVisualPosition(caret.offset).column
        text.insert(caret.offset, " ".repeat(maxOf(0, past)) + "▮")
    }

    return text.toString()
}

/** Types [text] with the documents committed before each character, as they are when a user types. */
fun CodeInsightTestFixture.typeCommitted(text: String) = text.forEach {
    PsiDocumentManager.getInstance(project).commitAllDocuments()
    type(it)
}
