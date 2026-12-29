package org.elixir_lang.heex

import com.intellij.codeInsight.editorActions.enter.EnterHandlerDelegate
import com.intellij.injected.editor.DocumentWindow
import com.intellij.openapi.actionSystem.DataContext
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.editor.ScrollType
import com.intellij.openapi.editor.actionSystem.EditorActionHandler
import com.intellij.openapi.editor.highlighter.HighlighterIterator
import com.intellij.openapi.util.Ref
import com.intellij.psi.PsiFile
import com.intellij.psi.impl.source.tree.injected.InjectedLanguageEditorUtil
import com.intellij.psi.xml.XmlTokenType
import com.intellij.util.DocumentUtil
import org.elixir_lang.injection.indentTemplateLine
import org.elixir_lang.injection.isTemplateFragment

/**
 * Enter between an opening tag and its own closing tag indents both as `mix format` does: the closing tag at the
 * indent of the line the opening tag starts on, never left of a template's closing indent, and the caret between them,
 * two columns further in. HEEx and a template sigil have no formatter for the platform to ask.
 */
class EnterBetweenTagsHandler : EnterHandlerDelegate {
    override fun preprocessEnter(
        file: PsiFile,
        editor: Editor,
        caretOffset: Ref<Int>,
        caretAdvance: Ref<Int>,
        dataContext: DataContext,
        originalHandler: EditorActionHandler?,
    ): EnterHandlerDelegate.Result {
        if (!file.isInHeex() && !isTemplateFragment(file)) return EnterHandlerDelegate.Result.Continue

        val offset = caretOffset.get()
        val openingTag = openingTagStart(editor, offset) ?: return EnterHandlerDelegate.Result.Continue

        val document = editor.document
        // The closing tag's line goes in first, as the caret's is two columns further in than it ends up
        document.insertString(offset, "\n${DocumentUtil.getIndent(document, openingTag)}")

        val host = InjectedLanguageEditorUtil.getTopLevelEditor(editor)
        val hostOffset = (document as? DocumentWindow)?.injectedToHost(offset + 1) ?: (offset + 1)
        indentTemplateLine(file.project, host, host.document.getLineNumber(hostOffset))

        val caretLine = "\n${DocumentUtil.getIndent(document, offset + 1)}  "

        document.insertString(offset, caretLine)
        editor.caretModel.moveToOffset(offset + caretLine.length)
        editor.scrollingModel.scrollToCaret(ScrollType.RELATIVE)

        return EnterHandlerDelegate.Result.Stop
    }

    /**
     * Where the opening tag that ends at [offset] starts, when its own closing tag starts there. Told from the
     * highlighter's tokens, among which a `>` or a tag inside `{...}` isn't a tag's.
     */
    private fun openingTagStart(editor: Editor, offset: Int): Int? {
        val text = editor.document.charsSequence
        if (offset == 0 || text[offset - 1] != '>' || !text.startsWith("</", offset)) return null

        val closing = editor.highlighter.createIterator(offset)
        if (closing.atEnd() || closing.tokenType != XmlTokenType.XML_END_TAG_START) return null
        closing.advance()
        val closingName = closing.tagName(text) ?: return null

        val opening = editor.highlighter.createIterator(offset - 1)
        if (opening.atEnd() || opening.tokenType != XmlTokenType.XML_TAG_END) return null
        var openingName: String? = null

        while (!opening.atEnd()) {
            when (opening.tokenType) {
                XmlTokenType.XML_END_TAG_START -> return null
                XmlTokenType.XML_TAG_NAME -> openingName = opening.tagName(text)
                XmlTokenType.XML_START_TAG_START ->
                    return opening.start.takeIf { openingName == closingName && !isWhitespaceShown(editor, offset) }
            }
            opening.retreat()
        }

        return null
    }

    /** Whether [offset] is in a `pre` or a `textarea`, at any depth: the spaces there show on the page. */
    private fun isWhitespaceShown(editor: Editor, offset: Int): Boolean {
        val text = editor.document.charsSequence
        val tags = editor.highlighter.createIterator(offset - 1)
        var name: String? = null
        var selfClosed = false
        // Those of each name closed before the caret, whose opening tags the walk has still to pass.
        val closed = mutableMapOf<String, Int>()

        while (!tags.atEnd()) {
            when (val type = tags.tokenType) {
                XmlTokenType.XML_EMPTY_ELEMENT_END -> selfClosed = true
                XmlTokenType.XML_TAG_NAME -> name = tags.tagName(text)
                XmlTokenType.XML_START_TAG_START, XmlTokenType.XML_END_TAG_START -> {
                    if (!selfClosed && (name == "pre" || name == "textarea")) {
                        val change = if (type == XmlTokenType.XML_END_TAG_START) 1 else -1
                        val count = closed.getOrDefault(name, 0) + change
                        if (count < 0) return true
                        closed[name] = count
                    }
                    name = null
                    selfClosed = false
                }
            }

            tags.retreat()
        }

        return false
    }

    private fun HighlighterIterator.tagName(text: CharSequence): String? =
        if (atEnd() || tokenType != XmlTokenType.XML_TAG_NAME) null else text.substring(start, end)
}
