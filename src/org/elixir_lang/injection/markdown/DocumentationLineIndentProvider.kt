package org.elixir_lang.injection.markdown

import com.intellij.application.options.CodeStyle
import com.intellij.codeInsight.editorActions.AutoHardWrapHandler
import com.intellij.codeInsight.editorActions.enter.EnterHandlerDelegate
import com.intellij.codeInsight.editorActions.enter.EnterHandlerDelegateAdapter
import com.intellij.injected.editor.DocumentWindow
import com.intellij.injected.editor.EditorWindow
import com.intellij.lang.Language
import com.intellij.lang.injection.InjectedLanguageManager
import com.intellij.openapi.actionSystem.DataContext
import com.intellij.openapi.editor.Caret
import com.intellij.openapi.editor.Document
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.editor.event.DocumentEvent
import com.intellij.openapi.editor.event.DocumentListener
import com.intellij.openapi.editor.ex.util.EditorUtil
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Disposer
import com.intellij.psi.PsiDocumentManager
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.codeStyle.lineIndent.LineIndentProvider
import com.intellij.psi.impl.source.codeStyle.lineIndent.FormatterBasedLineIndentProvider
import com.intellij.psi.impl.source.tree.injected.InjectedLanguageEditorUtil
import com.intellij.psi.impl.source.tree.injected.InjectedLanguageUtil
import com.intellij.psi.util.PsiUtilCore
import com.intellij.psi.util.parentOfType
import com.intellij.psi.util.parentOfTypes
import com.intellij.psi.util.parentsOfType
import com.intellij.util.DocumentUtil
import com.intellij.util.text.CharArrayUtil
import org.elixir_lang.documentation.fenceLanguage
import org.elixir_lang.psi.ElixirFile
import org.elixir_lang.psi.HeredocLiteral
import org.elixir_lang.psi.heredocLineTextStart
import org.intellij.plugins.markdown.injection.MarkdownCodeFenceUtils
import org.intellij.plugins.markdown.lang.MarkdownTokenTypes
import org.intellij.plugins.markdown.lang.psi.impl.MarkdownBlockQuote
import org.intellij.plugins.markdown.lang.psi.impl.MarkdownCodeFence
import org.intellij.plugins.markdown.lang.psi.impl.MarkdownListItem
import org.intellij.plugins.markdown.settings.MarkdownCodeInsightSettings

private fun isAutoWrapping(editor: Editor): Boolean =
    editor.getUserData(AutoHardWrapHandler.AUTO_WRAP_LINE_IN_PROGRESS_KEY) == true

private fun isQuoted(element: PsiElement): Boolean = element.parentOfType<MarkdownBlockQuote>() != null

/** The column [documentation] closes at. A `"..."` string strips no indent, so it closes at column 0. */
internal fun closingIndent(documentation: PsiElement): Int =
    (documentation as? HeredocLiteral)?.heredocPrefix?.textLength ?: 0

/**
 * What Tab inserts at [hostOffset] on a line of [markdown], after [indent], the whitespace before that offset, with the
 * caret [beyond] columns right of it, as a `.md` file's Tab does: a tab character where Markdown's Use tab character asks
 * for one, and otherwise spaces to the next tab stop, in a fence's code its language's counted from the fence's column,
 * elsewhere Markdown's counted from the closing indent, as a `.md` file counts from its column 0.
 */
internal fun textToTabStop(
    project: Project,
    markdown: DocumentationMarkdown,
    hostOffset: Int,
    indent: CharSequence,
    beyond: Int
): String {
    val settings = CodeStyle.getSettings(project)
    val markdownOptions = settings.getIndentOptionsByDocument(project, markdown.window.document)
    val code = fencedCodeAt(markdown, hostOffset)
    val origin = code?.column ?: closingIndent(markdown.heredoc)
    val options = code?.let { settings.getIndentOptions(it.language.associatedFileType) } ?: markdownOptions
    val atCaret = indent.toString() + " ".repeat(beyond)
    // Left of the origin, which a `.md` file has no column for, Tab steps as from the origin
    val toOrigin = maxOf(0, origin - atCaret.length)

    // As `TabAction`, which takes Use tab character from the `.md` file and Smart tabs from the options it steps by
    if (markdownOptions.USE_TAB_CHARACTER && (!options.SMART_TABS || indent.drop(origin).all { it == '\t' })) {
        return " ".repeat(toOrigin) + "\t"
    }

    val column = EditorUtil.calcColumnNumber(null, atCaret, minOf(origin, atCaret.length), atCaret.length, options.TAB_SIZE)

    return " ".repeat(toOrigin + options.INDENT_SIZE - column % maxOf(1, options.INDENT_SIZE))
}

/** A code line of a fence that names its language: the host column of the fence and the language. */
private class FencedCode(val column: Int, val language: Language)

/** The code of a fence naming a language the IDE knows, on the line at [hostOffset] of [markdown], or `null`. */
private fun fencedCodeAt(markdown: DocumentationMarkdown, hostOffset: Int): FencedCode? {
    val window = markdown.window.document
    val offset = window.hostToInjected(hostOffset)
    val fence = markdown.window.injectedFile.findElementAt(offset)?.let(MarkdownCodeFenceUtils::getCodeFence) ?: return null
    val start = fence.node.findChildByType(MarkdownTokenTypes.CODE_FENCE_START) ?: return null
    // As a `.md` file's fence injection, which injects no language into an unclosed fence or one with no code yet
    val end = fence.node.findChildByType(MarkdownTokenTypes.CODE_FENCE_END) ?: return null
    fence.node.findChildByType(MarkdownTokenTypes.CODE_FENCE_CONTENT) ?: return null
    val line = window.getLineNumber(offset)

    if (line == window.getLineNumber(start.startOffset) || line == window.getLineNumber(end.startOffset)) return null

    val language = fenceLanguage(fence.node.findChildByType(MarkdownTokenTypes.FENCE_LANG)?.chars) ?: return null
    val hostStart = window.injectedToHost(start.startOffset)

    return FencedCode(hostStart - DocumentUtil.getLineStartOffset(hostStart, window.delegate), language)
}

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

/** Whether the line at [lineStart] of [document] stands left of the closing indent of [documentation]. */
internal inline fun isLeftOfClosingIndent(document: Document, lineStart: Int, documentation: () -> PsiElement?): Boolean =
    platformIndent(" ".repeat(DocumentUtil.getIndentLength(document, lineStart)), document, lineStart, documentation) ===
        LineIndentProvider.DO_NOT_ADJUST

/**
 * The documentation heredoc at [offset] of [editor], which may be injected into the file holding it, committing the
 * file first.
 */
internal fun documentationHeredocAt(project: Project, editor: Editor, offset: Int): HeredocLiteral? =
    documentationHeredoc(heredocAt(project, editor, offset))

/** The innermost heredoc at [offset] of [editor], which may be injected into the file holding it, committing the file first. */
internal fun heredocAt(project: Project, editor: Editor, offset: Int): HeredocLiteral? {
    val hostDocument = InjectedLanguageEditorUtil.getTopLevelEditor(editor).document
    val hostOffset = (editor.document as? DocumentWindow)?.injectedToHost(offset) ?: offset
    val documentManager = PsiDocumentManager.getInstance(project)
    val file = documentManager.getCachedPsiFile(hostDocument) as? ElixirFile ?: return null

    documentManager.commitDocument(hostDocument)

    return file.findElementAt(hostOffset)?.parentOfType<HeredocLiteral>(withSelf = true)
}

/**
 * The documentation heredoc whose closing indent binds the line at [offset] of [editor], which may be injected into the
 * file holding it: [documentationHeredocAt] where that line starts one of the heredoc's lines, whose indent Elixir
 * strips, or is its closing line. A line inside an interpolation is Elixir's, with nothing stripped.
 */
internal fun closingIndentHeredocAt(project: Project, editor: Editor, offset: Int): HeredocLiteral? {
    val document = InjectedLanguageEditorUtil.getTopLevelEditor(editor).document
    val hostOffset = (editor.document as? DocumentWindow)?.injectedToHost(offset) ?: offset

    return documentationHeredocAt(project, editor, offset)?.takeIf { heredoc ->
        isClosingLine(heredoc, document, hostOffset) || heredocLineAt(heredoc, document, hostOffset) != null
    }
}

/**
 * Which of [heredoc]'s lines, whose indent Elixir strips, starts the line at [offset] of the host's [document], or `null`
 * on its opening and closing lines and on a line that starts inside an interpolation.
 */
internal fun heredocLineAt(heredoc: HeredocLiteral, document: Document, offset: Int): Int? {
    val lineStart = DocumentUtil.getLineStartOffset(offset, document)

    return heredoc.heredocLineList.indexOfFirst { it.textRange.startOffset == lineStart }.takeIf { it >= 0 }
}

/** Which of [heredoc]'s lines holds the text at [offset] of the host's document, its interpolations included. */
internal fun heredocLineHolding(heredoc: HeredocLiteral, offset: Int): Int? =
    heredoc.heredocLineList.indexOfFirst { it.textRange.contains(offset) }.takeIf { it >= 0 }

/** A documentation heredoc and the window of the Markdown injected into it, in the top-level editor. */
internal class DocumentationMarkdown(val heredoc: HeredocLiteral, val window: EditorWindow)

/**
 * The documentation whose Markdown holds the line at [offset] of the top-level editor [host]: [closingIndentHeredocAt],
 * less the heredoc's closing line, where Markdown is injected, which it isn't where another language is.
 */
internal fun documentationMarkdownAt(project: Project, host: Editor, offset: Int): DocumentationMarkdown? {
    val heredoc = closingIndentHeredocAt(project, host, offset)?.takeUnless { isClosingLine(it, host.document, offset) }
        ?: return null
    val markdown = InjectedLanguageManager.getInstance(project)
        .getInjectedPsiFiles(heredoc)
        ?.map { it.first }
        ?.filterIsInstance<PsiFile>()
        ?.find { it.language === ElixirDocumentationMarkdownLanguage }
        ?: return null
    // Without the caret, whose selection may leave the window's place, which gives the host editor
    val window = InjectedLanguageUtil.getInjectedEditorForInjectedFile(host, null, markdown) as? EditorWindow ?: return null

    return DocumentationMarkdown(heredoc, window)
}

/**
 * The columns [caret] of the top-level editor [host] stands right of its offset: inside a tab, or past the line's end
 * with virtual space.
 */
internal fun columnsRightOfTheOffset(host: Editor, caret: Caret): Int =
    caret.logicalPosition.column - host.offsetToLogicalPosition(caret.offset).column

/**
 * The columns of virtual space between [caret] of the top-level editor [host] and its line's end, as the platform's
 * `EditorModificationUtilEx.calcAfterLineEnd` counts them, or 0 where it stands before the end, as inside a tab.
 */
internal fun columnsPastTheLineEnd(host: Editor, caret: Caret): Int {
    val lineEnd = host.document.getLineEndOffset(caret.logicalPosition.line)

    return maxOf(0, caret.logicalPosition.column - host.offsetToLogicalPosition(lineEnd).column)
}

private fun isClosingLine(heredoc: HeredocLiteral, document: Document, offset: Int): Boolean =
    document.getLineNumber(heredoc.textRange.endOffset) == document.getLineNumber(offset)

/** Whether documentation's Markdown holds one of [lines] of the top-level editor [host] left of its closing indent. */
internal fun documentationLeftOfItsClosingIndent(project: Project, host: Editor, lines: Collection<Int>): Boolean {
    val document = host.document

    return lines.any { line ->
        val lineStart = document.getLineStartOffset(line)

        isLeftOfClosingIndent(document, lineStart) { documentationMarkdownAt(project, host, lineStart)?.heredoc }
    }
}

/** What a press changes in [document], recorded as it runs, so the lines whose indent it changed are known and it can be undone. */
internal class RecordedPress(private val document: Document) {
    private class Change(val offset: Int, val oldText: String, val newLength: Int)

    private val lineCount = document.lineCount
    private val indentsBefore = mutableMapOf<Int, String>()
    private val changes = mutableListOf<Change>()

    fun run(press: () -> Unit) {
        val listening = Disposer.newDisposable()

        document.addDocumentListener(object : DocumentListener {
            override fun beforeDocumentChange(event: DocumentEvent) {
                val first = document.getLineNumber(event.offset)
                val last = document.getLineNumber(event.offset + event.oldLength)

                for (line in first..last) {
                    indentsBefore.getOrPut(line) { indent(line) }
                }
            }

            override fun documentChanged(event: DocumentEvent) {
                changes.add(Change(event.offset, event.oldFragment.toString(), event.newLength))
            }
        }, listening)

        try {
            press()
        } finally {
            Disposer.dispose(listening)
        }
    }

    /** The lines whose indent the press changed; none where it joined or split lines, which moves the lines after. */
    fun linesWithChangedIndent(): Set<Int> =
        if (document.lineCount == lineCount) {
            indentsBefore.filter { (line, before) -> indent(line).length != before.length }.keys
        } else {
            emptySet()
        }

    /** The indent of [line] as it is now. */
    fun indent(line: Int): String = DocumentUtil.getIndent(document, document.getLineStartOffset(line)).toString()

    /** The indent [line], one the press changed, had before it. */
    fun indentBefore(line: Int): String = indentsBefore.getValue(line)

    fun undo() {
        for (change in changes.asReversed()) {
            document.replaceString(change.offset, change.offset + change.newLength, change.oldText)
        }
    }
}

/**
 * The fenced code block of documentation holding the last text above the line [editor]'s caret is on, where a quote's
 * prefix may already be, or `null` where there is none or the new line is auto-wrap's.
 */
private fun fenceAbove(file: PsiFile, editor: Editor): MarkdownCodeFence? {
    val window = editor.document as? DocumentWindow

    if (window == null || file.language !== ElixirDocumentationMarkdownLanguage || isAutoWrapping(editor)) return null

    val above = window.getLineStartOffset(window.getLineNumber(editor.caretModel.offset)) - 1
    val last = CharArrayUtil.shiftBackward(window.charsSequence, above, " \t\n")

    return if (last < 0) null else MarkdownCodeFenceUtils.getCodeFence(PsiUtilCore.getElementAtOffset(file, last))
}

/**
 * From 2026.3, Markdown's Enter handler adds a fence's column to an injected file's new line after the line indent
 * provider has answered, looking back past blank lines for the fence. Ordered before it, this stops Enter's delegates
 * on a line after a fence outside a block quote, so the provider's answer is the line's only indent.
 */
internal class DocumentationUnquotedFenceEnterHandler : EnterHandlerDelegateAdapter() {
    override fun postProcessEnter(file: PsiFile, editor: Editor, dataContext: DataContext): EnterHandlerDelegate.Result =
        if (fenceAbove(file, editor)?.let(::isQuoted) == false) {
            EnterHandlerDelegate.Result.Stop
        } else {
            EnterHandlerDelegate.Result.Continue
        }
}

/**
 * After a fence in a block quote, what Markdown's Enter handler adds from 2026.3 is the whole prefix. Ordered after it,
 * this removes the platform's indent left after that prefix.
 */
internal class DocumentationFenceEnterHandler : EnterHandlerDelegateAdapter() {
    override fun postProcessEnter(file: PsiFile, editor: Editor, dataContext: DataContext): EnterHandlerDelegate.Result {
        fenceAbove(file, editor)
            ?.takeIf(::isQuoted)
            ?.let { MarkdownCodeFenceUtils.getIndent(it) }
            ?.let { removeIndentAfter(InjectedLanguageEditorUtil.getTopLevelEditor(editor), it) }

        return EnterHandlerDelegate.Result.Continue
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

/**
 * The host column [text], from a heredoc line's start, ends at: [closing], where the block's text has its column 0, and
 * the columns Markdown counts past the indentation Elixir strips. A line left of [closing] counts from it too.
 */
private fun markdownHostColumn(text: CharSequence, closing: Int): Int =
    closing + columns(text.subSequence(heredocLineTextStart(text, 0, closing), text.length))

/**
 * Where the text of the line of [window] starting at [lineStart] starts: past the heredoc's indentation, which a line that
 * starts after an interpolation does not have. [context] is in the window's file.
 */
private fun markdownTextStart(window: DocumentWindow, context: PsiElement, lineStart: Int, closing: Int): Int {
    // Where an interpolation was, the right side is where the line's text is
    val host = InjectedLanguageManager.getInstance(context.project).injectedToHost(context, lineStart, false)

    return if (host == DocumentUtil.getLineStartOffset(host, window.delegate)) {
        lineStart + heredocLineTextStart(window.charsSequence, lineStart, closing)
    } else {
        lineStart
    }
}

/**
 * The host column of [offset] of [window]: [closing], where the block's text has its column 0, and the columns Markdown
 * counts to it.
 */
private fun windowColumn(window: DocumentWindow, context: PsiElement, offset: Int, closing: Int): Int {
    val lineStart = window.getLineStartOffset(window.getLineNumber(offset))

    return closing + columns(window.charsSequence.subSequence(markdownTextStart(window, context, lineStart, closing), offset))
}

/**
 * The indent of a new line after line [line] of [window] in [fence], a fence in [documentation]'s Markdown, whose file
 * [context] is in: in a list item the fence's column, past the item's marker where the fence opens on its line, and
 * elsewhere the indent written where the line starts, at least the closing indent.
 */
private fun fenceIndent(
    window: DocumentWindow,
    context: PsiElement,
    line: Int,
    fence: PsiElement,
    documentation: PsiElement
): String {
    val closing = closingIndent(documentation)

    if (fence.parentOfType<MarkdownListItem>() != null) {
        // The element can start at the item's text column, before the fence
        val opener = CharArrayUtil.shiftForward(window.charsSequence, fence.textRange.startOffset, " \t")

        return " ".repeat(windowColumn(window, fence, opener, closing))
    }

    val lineStart = window.getLineStartOffset(line)
    // The left side, as an interpolation that starts the line can end on a later line of the file
    val hostStart = InjectedLanguageManager.getInstance(context.project).injectedToHost(context, lineStart, true)
    // A `"..."` string's first line follows its quote, so its indent is the one in the window. Any other line's is the
    // host's, which has it whole where an interpolation starts the text
    val followsQuote = DocumentUtil.getLineStartOffset(hostStart, window.delegate) < documentation.textRange.startOffset
    val kept = if (followsQuote) {
        DocumentUtil.getIndent(window, lineStart)
    } else {
        DocumentUtil.getIndent(window.delegate, hostStart)
    }

    return if (kept.length < closing) " ".repeat(closing) else kept.toString()
}

/**
 * The column that lines pasted after text at [offset] of the top-level editor [host] keep their own indent from, or
 * `null` outside documentation and with only blanks before [offset], which the lines repeat. It is the column of the code
 * block, fence or list item that [offset] is in, and elsewhere the closing indent, as text further right would be a code
 * block of its own.
 */
internal fun documentationPasteColumn(project: Project, host: Editor, offset: Int): Int? {
    val heredoc = documentationHeredocAt(project, host, offset) ?: return null
    val closing = closingIndent(heredoc)
    val lineStart = DocumentUtil.getLineStartOffset(offset, host.document)
    val before = host.document.charsSequence.subSequence(lineStart, offset)

    if (isBlankLine(before)) return null

    // As Enter in a code block: a file line that an interpolation's end starts is still its heredoc line's
    val line = heredocLineHolding(heredoc, offset) ?: return closing
    // A code block's or fence's column stands even right of the caret, as it does for Enter
    val codeLine = codeLineHostColumn(heredoc, line, newLineAfter = true)

    if (codeLine != null) return closing + codeLine

    val heredocLineStart = heredoc.heredocLineList[line].textRange.startOffset
    // After an interpolation's end the caret is past where any block's text starts
    val caret = if (heredocLineStart == lineStart) markdownHostColumn(before, closing) else Int.MAX_VALUE

    return documentationMarkdownAt(project, host, heredocLineStart)?.let {
        val indentEnd = markdownHostColumn(DocumentUtil.getIndent(host.document, heredocLineStart), closing)

        blockColumn(it, offset, caret, indentEnd)
    } ?: closing
}

private fun lastElementOnLine(file: PsiFile, window: DocumentWindow, line: Int): PsiElement? {
    val start = window.getLineStartOffset(line)
    val last = CharArrayUtil.shiftBackward(window.charsSequence, start, window.getLineEndOffset(line) - 1, " \t")

    return if (last < start) null else PsiUtilCore.getElementAtOffset(file, last)
}

/** The element that tells which block [line] of [window] is in: its last text's, or where it has none its start's. */
private fun elementOnLine(file: PsiFile, window: DocumentWindow, line: Int): PsiElement? =
    lastElementOnLine(file, window, line) ?: file.findElementAt(window.getLineStartOffset(line))

/** The host column of the fence's or list item's text at [hostOffset], or `null` in neither. */
private fun blockColumn(markdown: DocumentationMarkdown, hostOffset: Int, caret: Int, indentEnd: Int): Int? {
    val window = markdown.window.document
    val file = markdown.window.injectedFile
    val closing = closingIndent(markdown.heredoc)
    val line = window.getLineNumber(window.hostToInjected(hostOffset))
    val fence = elementOnLine(file, window, line)?.let(MarkdownCodeFenceUtils::getCodeFence)

    if (fence != null) {
        if (isQuoted(fence)) return null

        return markdownHostColumn(fenceIndent(window, file, line, fence, markdown.heredoc), closing)
    }

    val last = CharArrayUtil.shiftBackward(window.charsSequence, window.getLineEndOffset(line) - 1, " \t\n")

    if (last < 0) return null

    // A line that is all interpolation is blank here, and its text starts where its indent ends, not at the caret
    val textUpTo = if (last < window.getLineStartOffset(line)) indentEnd else caret

    return PsiUtilCore.getElementAtOffset(file, last).parentsOfType<MarkdownListItem>()
        .filterNot(::isQuoted)
        .mapNotNull { contentColumn(window, it, closing) }
        .firstOrNull { it <= textUpTo }
}

/** The host column [item]'s text starts at, after its marker. */
private fun contentColumn(window: DocumentWindow, item: MarkdownListItem, closing: Int): Int? {
    val marker = item.markerElement ?: return null
    val markerEnd = marker.textRange.startOffset + marker.text.trimEnd().length
    val line = window.getLineNumber(markerEnd)
    val textStart = markdownTextStart(window, item, window.getLineStartOffset(line), closing)
    // After the marker as written, as an interpolation there is not in the window
    val host = window.delegate
    val hostMarkerEnd =
        InjectedLanguageManager.getInstance(item.project).injectedToHost(item, markerEnd - 1, false) + 1
    val rest = host.charsSequence.subSequence(hostMarkerEnd, DocumentUtil.getLineEndOffset(hostMarkerEnd, host))
    val text = window.charsSequence.substring(textStart, markerEnd) + rest

    return closing + listContentColumn(text, markerEnd - textStart)
}

internal class DocumentationLineIndentProvider : FormatterBasedLineIndentProvider() {
    override fun getLineIndent(project: Project, editor: Editor, language: Language?, offset: Int): String? =
        PsiDocumentManager.getInstance(project).getCachedPsiFile(editor.document)?.let { claimedIndent(it, editor, offset) }
            ?: super.getLineIndent(project, editor, language, offset)?.let { answer ->
                platformIndent(answer, editor.document, offset) { documentationHeredocAt(project, editor, offset) }
            }

    override fun isSuitableFor(language: Language?): Boolean = language === ElixirDocumentationMarkdownLanguage

    /** Documentation's own indent for the line at [offset], or `null` where the platform's answer stands. */
    private fun claimedIndent(file: PsiFile, editor: Editor, offset: Int): String? {
        val host = InjectedLanguageManager.getInstance(file.project).getInjectionHost(file)
        val window = editor.document as? DocumentWindow

        // Auto-wrap, which `MarkdownListEnterHandlerDelegate` marks on the editor, keeps the platform's indent
        return if (window != null && host != null && !isAutoWrapping(editor)) {
            indent(file, window, window.getLineNumber(offset), host)
        } else {
            null
        }
    }

    /**
     * The indent [line] gets in [documentation], before Markdown's own Enter adds to it, or `null` for a quote's line.
     */
    private fun indent(file: PsiFile, window: DocumentWindow, line: Int, documentation: PsiElement): String? {
        val closing = closingIndent(documentation)

        if (line == 0) return " ".repeat(closing)

        val typedLine = line - 1
        val lastOnTypedLine = lastElementOnLine(file, window, typedLine)
        val onTypedLine = elementOnLine(file, window, typedLine)
        val fence = onTypedLine?.let(MarkdownCodeFenceUtils::getCodeFence)

        // A quote's line is left to the platform and to Markdown's Enter handler, which from 2026.3 writes its `>`
        if (fence != null) {
            if (isQuoted(fence)) return null

            return fenceIndent(window, file, typedLine, fence, documentation)
        }

        if (onTypedLine?.let(::listItemOrBlockQuote) is MarkdownBlockQuote) return null

        val item = itemMarkdownWritesAMarkerFor(file, window, line, lastOnTypedLine) ?: return " ".repeat(closing)

        // Markdown writes the item line's own indent, so only what that lacks of the closing indent is added
        val itemIndent = DocumentUtil.getIndent(window, item.textRange.startOffset)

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

    private fun isBlank(window: DocumentWindow, line: Int): Boolean =
        line < 0 || isBlankLine(window.charsSequence.subSequence(window.getLineStartOffset(line), window.getLineEndOffset(line)))
}
