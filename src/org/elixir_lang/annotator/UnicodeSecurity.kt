package org.elixir_lang.annotator

import com.intellij.lang.annotation.AnnotationHolder
import com.intellij.lang.annotation.Annotator
import com.intellij.openapi.project.DumbAware
import com.intellij.psi.PsiComment
import com.intellij.psi.PsiElement
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.util.io.IOUtil
import org.elixir_lang.annotator.unicode_security.UnicodeSecurityCheck
import org.elixir_lang.annotator.unicode_security.UnicodeSecurityCheck.Problem
import org.elixir_lang.language_level.ElixirLanguageLevel
import org.elixir_lang.language_level.ElixirLanguageLevelResolver
import org.elixir_lang.psi.Body
import org.elixir_lang.psi.ElixirAtom
import org.elixir_lang.psi.ElixirInterpolation
import org.elixir_lang.psi.ElixirTypes
import org.elixir_lang.psi.rejectedAtomNameAt

/**
 * Reports, as errors, the Unicode that the module's Elixir rejects for security reasons.
 */
internal class UnicodeSecurity : Annotator, DumbAware {
    override fun annotate(element: PsiElement, holder: AnnotationHolder) {
        if (element.firstChild != null) {
            if (element is ElixirAtom) {
                element.firstChild.nextSibling
                    ?.takeIf { it.node.elementType == ElixirTypes.ATOM_FRAGMENT }
                    ?.let { atomName(it, holder) }
            }
            return
        }

        // A keyword key's name; an atom's is checked from the atom, which holds its colon.
        if (element.node?.elementType == ElixirTypes.ATOM_FRAGMENT) {
            if (element.parent !is ElixirAtom) atomName(element, holder)
            return
        }

        val text = element.node?.chars ?: return
        if (!UnicodeSecurityCheck.hasBidiOrLineBreak(text)) return

        val injection = Injection.of(element)
        if (injection == Injection.UNCOMPILED) return

        val problems = when {
            // A template's characters are also the text of its host sigil, which reports them.
            injection == Injection.TEMPLATE -> return

            element is PsiComment ->
                UnicodeSecurityCheck.inComment(text, ElixirLanguageLevelResolver.languageLevelFor(element))

            PsiTreeUtil.getParentOfType(element, Body::class.java, ElixirInterpolation::class.java) is Body ->
                UnicodeSecurityCheck.inQuoted(text, ElixirLanguageLevelResolver.languageLevelFor(element))

            else -> return
        }

        val offset = element.textRange.startOffset

        for ((range, message, tooltip) in problems) {
            holder.error(range.shiftRight(offset), message, tooltip)
        }
    }

    /** The problem of an atom's or keyword key's name. */
    private fun atomName(fragment: PsiElement, holder: AnnotationHolder) {
        if (IOUtil.isAscii(fragment.node.chars) || Injection.of(fragment) == Injection.UNCOMPILED) return

        val languageLevel = ElixirLanguageLevelResolver.languageLevelFor(fragment)
        val (range, message, tooltip) = atomNameProblem(fragment) { languageLevel } ?: return

        // A problem past the name is that of the bad character after it, which `InvalidToken` reports.
        if (range.endOffset <= fragment.textRange.endOffset) holder.error(range, message, tooltip)
    }
}

/** The problem of the atom's or keyword key's name [fragment] starts, in the file. */
internal fun atomNameProblem(fragment: PsiElement, languageLevel: () -> ElixirLanguageLevel): Problem? =
    rejectedAtomNameAt(
        fragment.containingFile.viewProvider.contents,
        fragment.textRange.startOffset,
        atomColonOf(fragment)?.textRange,
        languageLevel,
    )

private fun atomColonOf(fragment: PsiElement): PsiElement? =
    fragment.prevSibling?.takeIf { it.node.elementType == ElixirTypes.COLON && fragment.parent is ElixirAtom }
