package org.elixir_lang.junit

import com.intellij.codeInsight.editorActions.enter.EnterHandlerDelegate
import com.intellij.openapi.actionSystem.DataContext
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.editor.actionSystem.EditorActionHandler
import com.intellij.openapi.util.Key
import com.intellij.openapi.util.Ref
import com.intellij.openapi.util.UserDataHolder
import com.intellij.psi.PsiFile

/**
 * Holds the indent state the platform saves at Enter between braces in an injected fragment. A headless test's data
 * context holds it only weakly, so a garbage collection before the platform reads it back drops it.
 *
 * Register it last, so its [preprocessEnter] runs after the save.
 */
class InjectedIndentStateHolder : EnterHandlerDelegate {
    // Never cleared: a `postProcessEnter` here could run before the platform's, as both are ordered last
    private var state: Any? = null

    override fun preprocessEnter(
        file: PsiFile,
        editor: Editor,
        caretOffset: Ref<Int>,
        caretAdvance: Ref<Int>,
        dataContext: DataContext,
        originalHandler: EditorActionHandler?
    ): EnterHandlerDelegate.Result {
        // The platform's key is private, and exists only once the class that saves under it is initialised
        @Suppress("DEPRECATION")
        val key = Key.findKeyByName("EnterBetweenBracesFinalHandler.injectedIndentState")
        state = key?.let { (dataContext as? UserDataHolder)?.getUserData(it) }

        return EnterHandlerDelegate.Result.Continue
    }
}
