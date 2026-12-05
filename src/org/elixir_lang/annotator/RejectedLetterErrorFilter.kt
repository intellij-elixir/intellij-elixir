package org.elixir_lang.annotator

import com.intellij.codeInsight.highlighting.HighlightErrorFilter
import com.intellij.psi.PsiErrorElement
import com.intellij.psi.PsiWhiteSpace
import com.intellij.psi.util.PsiTreeUtil
import org.elixir_lang.ElixirLanguage

/**
 * Hides the parser's error at a bad character whose problem [InvalidToken] reports in Elixir's words. The character is
 * the error's only child, or, when the parser reports what it expected there, the first leaf after an empty error that
 * is not whitespace.
 */
internal class RejectedLetterErrorFilter : HighlightErrorFilter() {
    override fun shouldHighlightErrorElement(element: PsiErrorElement): Boolean {
        // An error element takes the language of the leaf after it, which another bad character doesn't have.
        if (element.parent?.language?.isKindOf(ElixirLanguage) != true) return true

        val badCharacter = if (element.textLength == 0) {
            generateSequence(PsiTreeUtil.nextLeaf(element)) { PsiTreeUtil.nextLeaf(it) }
                .firstOrNull { it !is PsiWhiteSpace }
        } else {
            element.firstChild?.takeIf { it.nextSibling == null }
        } ?: return true

        return Injection.of(badCharacter) == Injection.UNCOMPILED || badCharacterProblem(badCharacter) == null
    }
}
