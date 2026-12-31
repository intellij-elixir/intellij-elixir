package org.elixir_lang.injection

import com.intellij.codeInsight.CodeInsightSettings
import com.intellij.codeInsight.editorActions.enter.EnterHandlerDelegate
import com.intellij.codeInsight.editorActions.enter.EnterHandlerDelegateAdapter
import com.intellij.formatting.InjectedFormattingOptionsProvider
import com.intellij.injected.editor.EditorWindow
import com.intellij.lang.LanguageFormattingRestriction
import com.intellij.lang.injection.InjectedLanguageManager
import com.intellij.openapi.actionSystem.DataContext
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.editor.actionSystem.EditorActionHandler
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Key
import com.intellij.openapi.util.Ref
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.codeStyle.lineIndent.LineIndentProvider
import com.intellij.psi.impl.source.tree.injected.InjectedLanguageEditorUtil
import com.intellij.util.DocumentUtil
import org.elixir_lang.injection.markdown.closingIndent
import org.elixir_lang.injection.markdown.heredocAt
import org.elixir_lang.injection.markdown.heredocLineAt
import org.elixir_lang.psi.HeredocLiteral
import org.elixir_lang.psi.SigilHeredocLiteral

private fun isTemplate(literal: PsiElement?): Boolean =
    literal is SigilHeredocLiteral && sigilHoldsElixir(literal.sigilName())

/** Whether [file] is the fragment of a template sigil's heredoc. An injection made by hand is not. */
internal fun isTemplateFragment(file: PsiFile): Boolean =
    isTemplate(InjectedLanguageManager.getInstance(file.project).getInjectionHost(file))

/**
 * Leaves each line of a template sigil's heredoc where it was typed, as a `.heex` does. The Elixir formatter would
 * indent it as the line that opens the heredoc, and EEx's by a `.eex`'s own rules.
 */
internal class TemplateFormattingOptions : InjectedFormattingOptionsProvider, LanguageFormattingRestriction {
    override fun shouldDelegateToTopLevel(file: PsiFile): Boolean? = if (isTemplateFragment(file)) false else null

    override fun isFormatterAllowed(context: PsiElement): Boolean =
        context.containingFile?.let(::isTemplateFragment) != true
}

/**
 * The template sigil's heredoc at [offset] of the top-level editor [host], and which of its lines the one there is, or
 * `null` elsewhere and on the opening and closing lines.
 */
private fun templateLineAt(project: Project, host: Editor, offset: Int): Pair<HeredocLiteral, Int>? {
    val heredoc = heredocAt(project, host, offset)?.takeIf(::isTemplate) ?: return null

    return heredocLineAt(heredoc, host.document, offset)?.let { heredoc to it }
}

/**
 * The indent of the new line at [offset] of the top-level editor [host] in a template sigil's heredoc, or `null`
 * elsewhere and on the closing line: the one the editor copied from the line above, but never left of the closing
 * indent, and the closing indent after the line that opens the heredoc, whose own is Elixir's.
 */
internal fun templateLineIndent(project: Project, host: Editor, offset: Int): String? {
    val (heredoc, line) = templateLineAt(project, host, offset) ?: return null
    val closing = closingIndent(heredoc)

    return if (line > 0 && DocumentUtil.getIndentLength(host.document, offset) >= closing) {
        LineIndentProvider.DO_NOT_ADJUST
    } else {
        " ".repeat(closing)
    }
}

/** The template sigil's heredoc one of whose lines is the line at [offset] of the top-level editor [host], or `null`. */
internal fun templateAt(project: Project, host: Editor, offset: Int): HeredocLiteral? =
    templateLineAt(project, host, offset)?.first

private val LINES_BEFORE_ENTER: Key<Int> = Key.create("elixir.templateLinesBeforeEnter")

/** Moves an Enter's new lines in a template sigil's heredoc to [templateLineIndent]. */
internal class TemplateEnterHandler : EnterHandlerDelegateAdapter() {
    // Registered first, as a later handler's answer can end the walk before this one
    override fun preprocessEnter(
        file: PsiFile,
        editor: Editor,
        caretOffset: Ref<Int>,
        caretAdvance: Ref<Int>,
        dataContext: DataContext,
        originalHandler: EditorActionHandler?
    ): EnterHandlerDelegate.Result {
        val host = InjectedLanguageEditorUtil.getTopLevelEditor(editor)
        val inTemplate = editor is EditorWindow && isTemplateFragment(file)
        host.putUserData(LINES_BEFORE_ENTER, host.document.lineCount.takeIf { inTemplate })

        return EnterHandlerDelegate.Result.Continue
    }

    override fun postProcessEnter(file: PsiFile, editor: Editor, dataContext: DataContext): EnterHandlerDelegate.Result {
        val host = InjectedLanguageEditorUtil.getTopLevelEditor(editor)
        val linesBefore = host.getUserData(LINES_BEFORE_ENTER)

        if (linesBefore != null && CodeInsightSettings.getInstance().SMART_INDENT_ON_ENTER) {
            val line = host.caretModel.logicalPosition.line

            // Between two tags the platform makes two lines, and the closing tag's is one of them
            for (made in line until line + host.document.lineCount - linesBefore) indentTemplateLine(file.project, host, made)
        }

        return EnterHandlerDelegate.Result.Continue
    }
}

/** Moves the new line [line] of the top-level editor [host] to its [templateLineIndent], in a template sigil's heredoc. */
internal fun indentTemplateLine(project: Project, host: Editor, line: Int) {
    val document = host.document
    val start = document.getLineStartOffset(line)
    val indent = templateLineIndent(project, host, start)?.takeUnless { it === LineIndentProvider.DO_NOT_ADJUST } ?: return
    val end = start + DocumentUtil.getIndentLength(document, start)
    val caret = host.caretModel.offset

    document.replaceString(start, end, indent)
    if (caret in start..end) host.caretModel.moveToOffset(start + indent.length)
}
