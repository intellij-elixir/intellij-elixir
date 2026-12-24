package org.elixir_lang.code_insight.enter

import com.intellij.codeInsight.CodeInsightSettings
import com.intellij.codeInsight.editorActions.enter.EnterHandlerDelegate
import com.intellij.codeInsight.highlighting.BraceMatchingUtil
import com.intellij.codeInsight.lookup.Lookup
import com.intellij.codeInsight.lookup.LookupManager
import com.intellij.injected.editor.EditorWindow
import com.intellij.lang.injection.InjectedLanguageManager
import com.intellij.openapi.actionSystem.DataContext
import com.intellij.openapi.actionSystem.IdeActions
import com.intellij.openapi.editor.Caret
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.editor.actionSystem.EditorActionHandler
import com.intellij.openapi.editor.actionSystem.EditorActionManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Ref
import com.intellij.psi.PsiDocumentManager
import com.intellij.psi.PsiFile
import com.intellij.psi.impl.source.tree.injected.InjectedLanguageEditorUtil
import com.intellij.psi.tree.IElementType
import com.intellij.util.DocumentUtil
import com.intellij.util.text.CharArrayUtil
import org.elixir_lang.ElixirLanguage
import org.elixir_lang.psi.ElixirDoBlock
import org.elixir_lang.psi.ElixirFile
import org.elixir_lang.psi.ElixirTypes

/**
 * Enter at the end of an unclosed `do` writes its `end` on a line of its own, at the depth of the line on which the
 * call that owns the `do` starts.
 */
class EndAfterDoEnterHandler : EnterHandlerDelegate {
    override fun preprocessEnter(
        file: PsiFile,
        editor: Editor,
        caretOffset: Ref<Int>,
        caretAdvance: Ref<Int>,
        dataContext: DataContext,
        originalHandler: EditorActionHandler?,
    ): EnterHandlerDelegate.Result {
        val offset = caretOffset.get()

        if (file !is ElixirFile || !CodeInsightSettings.getInstance().INSERT_BRACE_ON_ENTER ||
            blockOpenerEndingAt(file, editor, offset) != ElixirTypes.DO
        ) {
            return EnterHandlerDelegate.Result.Continue
        }

        val text = editor.document.charsSequence
        val next = CharArrayUtil.shiftForward(text, offset, " \t")

        // Other code or a comment after the `do` is the start of the block's body.
        if (next < text.length && text[next] !in "\n)]},") return EnterHandlerDelegate.Result.Continue
        if (!isUnclosed(file, editor, offset)) return EnterHandlerDelegate.Result.Continue

        insertEnd(file.project, editor, offset, next)

        return EnterHandlerDelegate.Result.DefaultForceIndent
    }

    /**
     * Writes the `end` at [next], under the `do`'s line first, as the parser needs it to give the `do` its block, then
     * moves it under the line the owning call starts on. All on the host document: committing replaces the file
     * injected in a documentation code block.
     */
    private fun insertEnd(project: Project, editor: Editor, offset: Int, next: Int) {
        val document = InjectedLanguageEditorUtil.getTopLevelEditor(editor).document
        val window = (editor as? EditorWindow)?.document
        val hostOffset = window?.injectedToHost(offset) ?: offset
        val hostNext = window?.injectedToHost(next) ?: next
        val doIndent = DocumentUtil.getIndent(document, hostOffset)

        document.insertString(hostNext, "\n${doIndent}end")

        val documentManager = PsiDocumentManager.getInstance(project)
        documentManager.commitDocument(document)

        val hostFile = documentManager.getPsiFile(document) ?: return
        val injectedLanguageManager = InjectedLanguageManager.getInstance(project)
        val doToken = injectedLanguageManager.findInjectedElementAt(hostFile, hostOffset - 1)
            ?: hostFile.findElementAt(hostOffset - 1)
        // A `do` that opens no block, as after `def foo(x), do`, keeps the indent of its own line.
        val call = (doToken?.parent as? ElixirDoBlock)?.parent ?: return
        val callStart = injectedLanguageManager.injectedToHost(call, call.textRange.startOffset)

        document.replaceString(hostNext + 1, hostNext + 1 + doIndent.length, DocumentUtil.getIndent(document, callStart))
    }
}

/**
 * Enter on a completion list whose highlighted item is the `do` already typed is the editor's Enter, so that
 * [EndAfterDoEnterHandler] writes its `end`. Any other item is chosen as before.
 */
class EndAfterDoLookupHandler(private val original: EditorActionHandler) : EditorActionHandler() {
    override fun isEnabledForCaret(editor: Editor, caret: Caret, dataContext: DataContext?): Boolean =
        original.isEnabled(editor, caret, dataContext)

    override fun doExecute(editor: Editor, caret: Caret?, dataContext: DataContext?) {
        val lookup = LookupManager.getActiveLookup(editor)

        if (lookup != null && isTypedDo(lookup)) {
            val typedIn = lookup.editor
            editor.project?.let(LookupManager::hideActiveLookup)
            EditorActionManager.getInstance()
                .getActionHandler(IdeActions.ACTION_EDITOR_ENTER)
                .execute(typedIn, null, dataContext)
        } else {
            original.execute(editor, caret, dataContext)
        }
    }

    /** Told by the item's text: any item that reads `do` with `do` typed would only write it again. */
    private fun isTypedDo(lookup: Lookup): Boolean {
        val item = lookup.currentItem ?: return false
        val file = lookup.psiFile

        return file is ElixirFile && item.lookupString == "do" && lookup.itemPattern(item) == "do" &&
            blockOpenerEndingAt(file, lookup.editor, lookup.editor.caretModel.offset) == ElixirTypes.DO
    }
}

/**
 * Whether more blocks are open at [offset] than the `end`s after it close. The brace matcher tells a block's `do`,
 * `fn` and `end` from a keyword key and from a name after a dot.
 */
internal fun isUnclosed(file: PsiFile, editor: Editor, offset: Int): Boolean {
    val matcher = BraceMatchingUtil.getBraceMatcher(file.fileType, ElixirLanguage)
    val text = editor.document.charsSequence
    val iterator = editor.highlighter.createIterator(0)
    var openAtOffset = 0
    var openedAfter = 0

    while (!iterator.atEnd()) {
        val isAfter = iterator.start >= offset
        val tokenType = iterator.tokenType

        if ((tokenType == ElixirTypes.DO || tokenType == ElixirTypes.FN) &&
            matcher.isLBraceToken(iterator, text, file.fileType)
        ) {
            if (isAfter) openedAfter++ else openAtOffset++
        } else if (tokenType == ElixirTypes.END && matcher.isRBraceToken(iterator, text, file.fileType)) {
            if (openedAfter > 0) {
                openedAfter--
            } else if (openAtOffset > 0) {
                openAtOffset--

                if (isAfter && openAtOffset == 0) return false
            }
        }

        iterator.advance()
    }

    return openAtOffset > 0
}

/** The `do` or `fn` ending at [offset] where the brace matcher counts it as opening a block. */
internal fun blockOpenerEndingAt(file: PsiFile, editor: Editor, offset: Int): IElementType? {
    if (offset == 0) return null

    val iterator = editor.highlighter.createIterator(offset - 1)
    if (iterator.atEnd() || iterator.end != offset) return null

    val tokenType = iterator.tokenType
    if (tokenType != ElixirTypes.DO && tokenType != ElixirTypes.FN) return null

    val matcher = BraceMatchingUtil.getBraceMatcher(file.fileType, ElixirLanguage)

    return tokenType.takeIf { matcher.isLBraceToken(iterator, editor.document.charsSequence, file.fileType) }
}
