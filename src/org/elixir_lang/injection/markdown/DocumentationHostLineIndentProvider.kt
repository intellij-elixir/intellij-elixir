package org.elixir_lang.injection.markdown

import com.intellij.injected.editor.DocumentWindow
import com.intellij.lang.Language
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.project.Project
import com.intellij.psi.PsiDocumentManager
import com.intellij.psi.impl.source.codeStyle.lineIndent.FormatterBasedLineIndentProvider
import com.intellij.psi.impl.source.tree.injected.InjectedLanguageEditorUtil
import com.intellij.psi.util.parentOfType
import org.elixir_lang.ElixirLanguage
import org.elixir_lang.psi.HeredocLiteral

/**
 * Elixir's line indent, which goes through [platformIndent] in a documentation heredoc. The host editor's Enter asks
 * Elixir's provider, not the injected Markdown's.
 */
internal class DocumentationHostLineIndentProvider : FormatterBasedLineIndentProvider() {
    override fun getLineIndent(project: Project, editor: Editor, language: Language?, offset: Int): String? =
        super.getLineIndent(project, editor, language, offset)
            ?.let { platformIndent(it, editor.document, offset) { documentationHeredocAt(project, editor, offset) } }

    override fun isSuitableFor(language: Language?): Boolean = language === ElixirLanguage

    /** The documentation heredoc at [offset] of [editor], which may be injected into the file holding it. */
    private fun documentationHeredocAt(project: Project, editor: Editor, offset: Int): HeredocLiteral? {
        val hostDocument = InjectedLanguageEditorUtil.getTopLevelEditor(editor).document
        val hostOffset = (editor.document as? DocumentWindow)?.injectedToHost(offset) ?: offset

        // `super` has committed the host
        return PsiDocumentManager.getInstance(project)
            .getPsiFile(hostDocument)
            ?.findElementAt(hostOffset)
            ?.parentOfType<HeredocLiteral>(withSelf = true)
            ?.takeIf { prose(it) == it }
    }
}
