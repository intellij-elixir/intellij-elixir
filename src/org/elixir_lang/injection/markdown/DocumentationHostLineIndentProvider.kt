package org.elixir_lang.injection.markdown

import com.intellij.application.options.CodeStyle
import com.intellij.injected.editor.DocumentWindow
import com.intellij.lang.Language
import com.intellij.lang.injection.InjectedLanguageManager
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.editor.ex.util.EditorUtil
import com.intellij.openapi.project.Project
import com.intellij.psi.PsiDocumentManager
import com.intellij.psi.impl.source.codeStyle.lineIndent.FormatterBasedLineIndentProvider
import com.intellij.psi.impl.source.tree.injected.InjectedLanguageEditorUtil
import com.intellij.util.DocumentUtil
import org.elixir_lang.ElixirLanguage
import org.elixir_lang.injection.templateLineIndent

/**
 * Elixir's line indent, which goes through [platformIndent] on a line a documentation heredoc's closing indent binds.
 * The host editor's Enter asks Elixir's provider, not the injected Markdown's. A line of documentation's Elixir is
 * indented at [codeLineHostColumn], in host columns, and a template sigil's at [templateLineIndent].
 */
internal class DocumentationHostLineIndentProvider : FormatterBasedLineIndentProvider() {
    override fun getLineIndent(project: Project, editor: Editor, language: Language?, offset: Int): String? {
        val window = editor.document as? DocumentWindow

        if (window != null) {
            if (isDocumentationsElixir(project, window)) {
                return hostIndentInWindow(project, editor, window, language, offset)
            }
        } else {
            templateLineIndent(project, editor, offset)?.let { return it }
        }

        // The host editor formats nothing, so the closing stands where it is
        val indent = (if (window == null) codeLineIndent(project, editor, offset) else null)
            ?: super.getLineIndent(project, editor, language, offset)

        return indent?.let { platformIndent(it, editor.document, offset) { closingIndentHeredocAt(project, editor, offset) } }
    }

    /**
     * The host formatter's answer, which reads [codeLineHostColumn] for a documentation code line, in host columns, less
     * the host column the window's line starts at; the floor compares it in host columns.
     */
    private fun hostIndentInWindow(
        project: Project,
        editor: Editor,
        window: DocumentWindow,
        language: Language?,
        offset: Int
    ): String? {
        val host = window.delegate
        val lineStart = { window.injectedToHost(window.getLineStartOffset(window.getLineNumber(offset))) }
        // Read before any commit, which drops a line the edit took out of its code block from the injection
        val hostLineStart = lineStart()
        val windowLine = windowLine(window, offset)
        val inHost = windowLine
            ?.let { codeLineIndent(project, InjectedLanguageEditorUtil.getTopLevelEditor(editor), hostLineStart, it) }
            ?: super.getLineIndent(project, editor, language, offset)
            ?: return null
        if (inHost === DO_NOT_ADJUST) return inHost
        val hostOffset = if (windowLine != null) hostLineStart else lineStart()
        // Both in the formatter's columns, where a tab reaches the next tab stop
        val tabSize = CodeStyle.getIndentOptions(project, host).TAB_SIZE
        val own = EditorUtil.calcColumnNumber(null, host.immutableCharSequence, DocumentUtil.getLineStartOffset(hostOffset, host), hostOffset, tabSize)
        val answer = indentColumns(inHost, tabSize)
        val floored = platformIndent(" ".repeat(maxOf(own, answer)), host, window.injectedToHost(offset)) {
            closingIndentHeredocAt(project, editor, offset)
        }

        return if (floored === DO_NOT_ADJUST) floored else " ".repeat(maxOf(0, answer - own))
    }

    /**
     * The window line at [offset], when it has text and is not the window's first: its text, and as its code column the
     * host column where the window line above starts, where the line's Elixir started before an edit.
     */
    private fun windowLine(window: DocumentWindow, offset: Int): WindowLine? {
        val line = window.getLineNumber(offset)
        if (line == 0) return null
        val text = window.getText(DocumentUtil.getLineTextRange(window, line))
        if (isBlankLine(text)) return null
        val above = window.injectedToHost(window.getLineStartOffset(line - 1))

        return WindowLine(text, above - DocumentUtil.getLineStartOffset(above, window.delegate))
    }

    /**
     * [codeLineHostColumn]'s host column, where the closing stands, for the documentation line at [hostOffset] of
     * [hostEditor], read as [windowLine] when the edit has taken that line out of its code block.
     */
    private fun codeLineIndent(project: Project, hostEditor: Editor, hostOffset: Int, windowLine: WindowLine? = null): String? {
        val documentation = documentationHeredocAt(project, hostEditor, hostOffset) ?: return null
        // A code block's window line can start after an interpolation's `}`, on a document line that starts no heredoc line
        val found = if (windowLine == null) {
            heredocLineAt(documentation, hostEditor.document, hostOffset)
        } else {
            heredocLineHolding(documentation, hostOffset)
        }
        val line = found ?: return null
        val column = codeLineHostColumn(documentation, line, window = windowLine) ?: return null

        return " ".repeat(closingIndent(documentation) + column)
    }

    override fun isSuitableFor(language: Language?): Boolean = language === ElixirLanguage
}

/** Whether [window] shows the Elixir injected into a documentation heredoc. */
private fun isDocumentationsElixir(project: Project, window: DocumentWindow): Boolean {
    val file = PsiDocumentManager.getInstance(project).getPsiFile(window) ?: return false

    return file.language === ElixirLanguage &&
        documentationHeredoc(InjectedLanguageManager.getInstance(project).getInjectionHost(file)) != null
}
