package org.elixir_lang.injection.markdown

import com.intellij.codeInsight.editorActions.AutoHardWrapHandler
import com.intellij.codeInsight.editorActions.enter.EnterHandlerDelegate
import com.intellij.codeInsight.editorActions.enter.EnterHandlerDelegateAdapter
import com.intellij.injected.editor.DocumentWindow
import com.intellij.lang.Language
import com.intellij.lang.injection.InjectedLanguageManager
import com.intellij.openapi.actionSystem.DataContext
import com.intellij.openapi.editor.Document
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.project.Project
import com.intellij.psi.PsiDocumentManager
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.codeStyle.lineIndent.LineIndentProvider
import com.intellij.psi.impl.source.codeStyle.lineIndent.FormatterBasedLineIndentProvider
import com.intellij.psi.impl.source.tree.injected.InjectedLanguageEditorUtil
import com.intellij.psi.util.PsiUtilCore
import com.intellij.psi.util.parentOfType
import com.intellij.psi.util.parentOfTypes
import com.intellij.util.DocumentUtil
import com.intellij.util.text.CharArrayUtil
import org.elixir_lang.psi.HeredocLiteral
import org.intellij.plugins.markdown.injection.MarkdownCodeFenceUtils
import org.intellij.plugins.markdown.lang.psi.impl.MarkdownBlockQuote
import org.intellij.plugins.markdown.lang.psi.impl.MarkdownCodeFence
import org.intellij.plugins.markdown.lang.psi.impl.MarkdownListItem
import org.intellij.plugins.markdown.settings.MarkdownCodeInsightSettings

private fun isAutoWrapping(editor: Editor): Boolean =
    editor.getUserData(AutoHardWrapHandler.AUTO_WRAP_LINE_IN_PROGRESS_KEY) == true

private fun isQuoted(fence: PsiElement): Boolean = fence.parentOfType<MarkdownBlockQuote>() != null

/** The column [documentation] closes at. A `"..."` string strips no indent, so it closes at column 0. */
internal fun closingIndent(documentation: PsiElement): Int =
    (documentation as? HeredocLiteral)?.heredocPrefix?.textLength ?: 0

/**
 * The platform's [answer] for the line at [offset] of [document], or [LineIndentProvider.DO_NOT_ADJUST], which keeps
 * the line's indent, where the line is indented at least as far as the answer, is in [documentation] and the answer is
 * left of its closing indent. [documentation] is looked up only once the line's indent allows it.
 */
internal inline fun platformIndent(
    answer: String,
    document: Document,
    offset: Int,
    documentation: () -> PsiElement?
): String =
    if (DocumentUtil.getIndentLength(document, offset) >= answer.length &&
        documentation()?.let { answer.length < closingIndent(it) } == true
    ) {
        LineIndentProvider.DO_NOT_ADJUST
    } else {
        answer
    }

/**
 * From 2026.3, Markdown's Enter handler adds a fence's column to an injected file's new line after the line indent
 * provider has answered, looking back past blank lines for the fence. Ordered after it, this writes that answer over
 * what the line then has. For a fence in a block quote the provider has no answer, and what Markdown adds is the whole
 * prefix, so the platform's indent left after it goes.
 */
internal class DocumentationFenceEnterHandler : EnterHandlerDelegateAdapter() {
    private val lineIndent = DocumentationLineIndentProvider()

    override fun postProcessEnter(file: PsiFile, editor: Editor, dataContext: DataContext): EnterHandlerDelegate.Result {
        val window = editor.document as? DocumentWindow

        if (window != null && file.language === ElixirDocumentationMarkdownLanguage && !isAutoWrapping(editor)) {
            val fence = fenceAbove(file, window, editor.caretModel.offset)

            if (fence != null) {
                val topLevelEditor = InjectedLanguageEditorUtil.getTopLevelEditor(editor)

                if (isQuoted(fence)) {
                    MarkdownCodeFenceUtils.getIndent(fence)?.let { removeIndentAfter(topLevelEditor, it) }
                } else {
                    lineIndent.claimedIndent(file, editor, editor.caretModel.offset)
                        ?.let { writeIndent(topLevelEditor, it) }
                }
            }
        }

        return EnterHandlerDelegate.Result.Continue
    }

    /** The fenced code block holding the last text above [offset]'s line, where a quote's prefix may already be. */
    private fun fenceAbove(file: PsiFile, window: DocumentWindow, offset: Int): MarkdownCodeFence? {
        val above = window.getLineStartOffset(window.getLineNumber(offset)) - 1
        val last = CharArrayUtil.shiftBackward(window.charsSequence, above, " \t\n")

        return if (last < 0) null else MarkdownCodeFenceUtils.getCodeFence(PsiUtilCore.getElementAtOffset(file, last))
    }

    private fun writeIndent(editor: Editor, indent: String) {
        val start = DocumentUtil.getLineStartOffset(editor.caretModel.offset, editor.document)

        editor.document
            .replaceString(start, CharArrayUtil.shiftForward(editor.document.charsSequence, start, " \t"), indent)
        editor.caretModel.moveToOffset(start + indent.length)
    }

    private fun removeIndentAfter(editor: Editor, prefix: String) {
        val start = DocumentUtil.getLineStartOffset(editor.caretModel.offset, editor.document)

        if (CharArrayUtil.regionMatches(editor.document.charsSequence, start, prefix)) {
            val end = start + prefix.length

            editor.document.deleteString(end, CharArrayUtil.shiftForward(editor.document.charsSequence, end, " \t"))
            editor.caretModel.moveToOffset(end)
        }
    }
}

internal class DocumentationLineIndentProvider : FormatterBasedLineIndentProvider() {
    override fun getLineIndent(project: Project, editor: Editor, language: Language?, offset: Int): String? {
        val documentManager = PsiDocumentManager.getInstance(project)

        return documentManager.getPsiFile(editor.document)?.let { claimedIndent(it, editor, offset) }
            ?: super.getLineIndent(project, editor, language, offset)?.let { answer ->
                platformIndent(answer, editor.document, offset) {
                    // `super` has committed the document, so its file is read again
                    documentManager.getPsiFile(editor.document)
                        ?.let(InjectedLanguageManager.getInstance(project)::getInjectionHost)
                }
            }
    }

    override fun isSuitableFor(language: Language?): Boolean = language === ElixirDocumentationMarkdownLanguage

    /** Documentation's own indent for the line at [offset], or `null` where the platform's answer stands. */
    fun claimedIndent(file: PsiFile, editor: Editor, offset: Int): String? {
        val host = InjectedLanguageManager.getInstance(file.project).getInjectionHost(file)
        val window = editor.document as? DocumentWindow

        // Auto-wrap, which `MarkdownListEnterHandlerDelegate` marks on the editor, keeps the platform's indent
        return if (window != null && host != null && !isAutoWrapping(editor)) {
            indent(file, window, window.getLineNumber(offset), closingIndent(host))
        } else {
            null
        }
    }

    /**
     * The indent [line] gets in documentation closed at column [closing], before Markdown's own Enter adds to it, or
     * `null` for a quote's line.
     */
    private fun indent(file: PsiFile, window: DocumentWindow, line: Int, closing: Int): String? {
        if (line == 0) return " ".repeat(closing)

        val typedLine = line - 1
        val lastOnTypedLine = lastElementOnLine(file, window, typedLine)
        val onTypedLine = lastOnTypedLine ?: file.findElementAt(window.getLineStartOffset(typedLine))
        val fence = onTypedLine?.let(MarkdownCodeFenceUtils::getCodeFence)

        // A quote's line is left to the platform and to Markdown's Enter handler, which from 2026.3 writes its `>`
        if (fence != null) {
            if (isQuoted(fence)) return null

            // A fence in a list item indents to the fence, any other fence keeps the line's indent
            val kept = if (fence.parentOfType<MarkdownListItem>() != null) {
                " ".repeat(indentOf(window, window.getLineNumber(fence.textRange.startOffset)).length)
            } else {
                indentOf(window, typedLine)
            }

            return if (kept.length < closing) " ".repeat(closing) else kept
        }

        if (onTypedLine?.let(::listItemOrBlockQuote) is MarkdownBlockQuote) return null

        val item = itemMarkdownWritesAMarkerFor(file, window, line, lastOnTypedLine) ?: return " ".repeat(closing)

        // Markdown writes the item line's own indent, so only what that lacks of the closing indent is added
        val itemIndent = indentOf(window, window.getLineNumber(item.textRange.startOffset))

        return " ".repeat((closing - itemIndent.length).coerceAtLeast(0))
    }

    /**
     * The list item whose indent and marker `MarkdownListEnterHandlerDelegate` writes on [line], which Enter made after
     * [lastOnTypedLine], the last element on the line typed on.
     */
    @Suppress("UnstableApiUsage") // `MarkdownCodeInsightSettings`, which the delegate reads, is `@Experimental`
    private fun itemMarkdownWritesAMarkerFor(
        file: PsiFile,
        window: DocumentWindow,
        line: Int,
        lastOnTypedLine: PsiElement?
    ): MarkdownListItem? {
        if (!MarkdownCodeInsightSettings.getInstance().state.smartEnterAndBackspace) return null

        // The item at the caret: it ends the line typed on or, when only indent is left there, goes on after the caret.
        // The PSI is still the one from before Enter, so the caret is where the line typed on now ends.
        val atCaret = lastOnTypedLine
            ?: file.findElementAt(window.getLineEndOffset(line - 1))
                .takeUnless { isBlank(window, line) || isBlank(window, line - 2) }

        return atCaret?.let(::listItemOrBlockQuote) as? MarkdownListItem
    }

    private fun listItemOrBlockQuote(element: PsiElement): PsiElement? =
        element.parentOfTypes(MarkdownListItem::class, MarkdownBlockQuote::class, withSelf = true)

    /** [line]'s indent, which the injected document has as the host does. */
    private fun indentOf(window: DocumentWindow, line: Int): String {
        val start = window.getLineStartOffset(line)

        return window.charsSequence.substring(start, CharArrayUtil.shiftForward(window.charsSequence, start, " \t"))
    }

    private fun isBlank(window: DocumentWindow, line: Int): Boolean =
        line < 0 ||
            CharArrayUtil.isEmptyOrSpaces(window.charsSequence, window.getLineStartOffset(line), window.getLineEndOffset(line))

    private fun lastElementOnLine(file: PsiFile, window: DocumentWindow, line: Int): PsiElement? {
        val start = window.getLineStartOffset(line)
        val last = CharArrayUtil.shiftBackward(window.charsSequence, start, window.getLineEndOffset(line) - 1, " \t")

        return if (last < start) null else PsiUtilCore.getElementAtOffset(file, last)
    }
}
