package org.elixir_lang.annotator

import com.intellij.psi.PsiComment
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiWhiteSpace
import com.intellij.psi.tree.TokenSet
import com.intellij.psi.util.PsiTreeUtil
import org.elixir_lang.psi.ElixirTypes

/** The first leaf after [element] that is neither whitespace, a comment nor blank. */
internal fun nextCodeLeaf(element: PsiElement): PsiElement? =
    generateSequence(PsiTreeUtil.nextLeaf(element)) { PsiTreeUtil.nextLeaf(it) }.firstOrNull(::isCode)

/** The last leaf before [element] that is neither whitespace, a comment nor blank. */
internal fun previousCodeLeaf(element: PsiElement): PsiElement? =
    generateSequence(PsiTreeUtil.prevLeaf(element)) { PsiTreeUtil.prevLeaf(it) }.firstOrNull(::isCode)

/** [leaf] and the non-empty leaves before it, nearest first. */
internal fun leavesBackFrom(leaf: PsiElement?): Sequence<PsiElement> =
    generateSequence(leaf) { PsiTreeUtil.prevLeaf(it, true) }

/** Whether a leaf after [start] and before [end] holds a newline that is not a line continuation. */
internal fun hasNewlineBetween(start: PsiElement, end: PsiElement): Boolean {
    val endOffset = end.textRange.startOffset

    return generateSequence(PsiTreeUtil.nextLeaf(start)) { PsiTreeUtil.nextLeaf(it) }
        .takeWhile { it.textRange.startOffset < endOffset }
        .any(::endsLine)
}

/** Whether [leaf] is neither whitespace, a comment nor blank. */
internal fun isCode(leaf: PsiElement): Boolean = leaf !is PsiWhiteSpace && leaf !is PsiComment && leaf.text.isNotBlank()

/** Whether [leaf] holds a newline that is not a line continuation. */
internal fun endsLine(leaf: PsiElement): Boolean = leaf.textContains('\n') && '\n' in withoutLineContinuations(leaf.text)

/** The tokens that close a bracket: `)`, `]`, `}` and `>>`. */
internal val CLOSING_BRACKETS: TokenSet = TokenSet.create(
    ElixirTypes.CLOSING_PARENTHESIS,
    ElixirTypes.CLOSING_BRACKET,
    ElixirTypes.CLOSING_CURLY,
    ElixirTypes.CLOSING_BIT,
)
