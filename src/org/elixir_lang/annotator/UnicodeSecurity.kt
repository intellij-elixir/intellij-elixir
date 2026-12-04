package org.elixir_lang.annotator

import com.intellij.lang.annotation.AnnotationHolder
import com.intellij.lang.annotation.Annotator
import com.intellij.openapi.project.DumbAware
import com.intellij.psi.PsiComment
import com.intellij.psi.PsiElement
import com.intellij.psi.util.PsiTreeUtil
import org.elixir_lang.annotator.unicode_security.UnicodeSecurityCheck
import org.elixir_lang.psi.Body
import org.elixir_lang.psi.ElixirAtom
import org.elixir_lang.psi.ElixirInterpolation
import org.elixir_lang.psi.ElixirTypes
import org.elixir_lang.language_level.ElixirLanguageLevelResolver
import org.elixir_lang.language_level.ElixirLanguageLevel
import org.elixir_lang.annotator.unicode_security.UnicodeSecurityCheck.Problem
import org.elixir_lang.psi.rejectedAtomNameAt

/**
 * Reports, as errors, the Unicode that the module's Elixir rejects for security reasons.
 */
internal class UnicodeSecurity : Annotator, DumbAware {
    override fun annotate(element: PsiElement, holder: AnnotationHolder) {
        if (element.firstChild != null) {
            if (element is ElixirAtom) atomColon(element, holder)
            return
        }

        val injection = Injection.of(element)
        if (injection == Injection.UNCOMPILED) return

        val text = element.node?.chars ?: return

        if (element.node.elementType == ElixirTypes.ATOM_FRAGMENT) {
            if (text.any { it.code > 127 }) atomName(element, holder)
            return
        }

        val problems = when {
            // A template's characters are also the text of its host sigil, which reports them.
            injection == Injection.TEMPLATE || !UnicodeSecurityCheck.hasBidiOrLineBreak(text) -> return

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

    private fun atomName(fragment: PsiElement, holder: AnnotationHolder) {
        val languageLevel = ElixirLanguageLevelResolver.languageLevelFor(fragment)
        // A problem past the name is that of the bad character after it, which `InvalidToken` reports.
        val (range, message, tooltip, firstLetter) = atomNameProblem(fragment) { languageLevel }
            ?.takeIf { it.range.endOffset <= fragment.textRange.endOffset }
            ?: return

        // [atomColon] reports a first letter on its atom's colon.
        if (firstLetter && atomColonOf(fragment) != null) return

        holder.error(range, message, tooltip)
    }

    /** An atom whose name cannot start with its first code point fails at its colon, which Elixir names. */
    private fun atomColon(atom: ElixirAtom, holder: AnnotationHolder) {
        val colon = atom.firstChild?.takeIf { it.node.elementType == ElixirTypes.COLON } ?: return
        val fragment = colon.nextSibling?.takeIf { it.node.elementType == ElixirTypes.ATOM_FRAGMENT } ?: return
        if (Injection.of(atom) == Injection.UNCOMPILED) return

        val problem =
            UnicodeSecurityCheck.inIdentifier(fragment.node.chars, ElixirLanguageLevelResolver.languageLevelFor(atom))
        if (problem?.firstLetter != true) return

        val contents = atom.containingFile.viewProvider.contents
        holder.error(colon.textRange, unexpectedToken(':'.code, column(contents, colon.textRange.startOffset)))
    }

}

/** The problem of the atom's or keyword key's name [fragment] starts, in the file. */
internal fun atomNameProblem(fragment: PsiElement, languageLevel: () -> ElixirLanguageLevel): Problem? {
    val contents = fragment.containingFile.viewProvider.contents
    // Elixir counts an atom's columns from its colon.
    val column = column(contents, (atomColonOf(fragment) ?: fragment).textRange.startOffset)

    return rejectedAtomNameAt(contents, fragment.textRange.startOffset, column, languageLevel)
}

private fun atomColonOf(fragment: PsiElement): PsiElement? =
    fragment.prevSibling?.takeIf { it.node.elementType == ElixirTypes.COLON && fragment.parent is ElixirAtom }
