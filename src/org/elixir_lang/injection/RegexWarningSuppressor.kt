package org.elixir_lang.injection

import com.intellij.codeInspection.InspectionSuppressor
import com.intellij.codeInspection.SuppressQuickFix
import com.intellij.psi.PsiElement
import org.intellij.lang.regexp.RegExpCapability
import org.intellij.lang.regexp.RegExpLanguageHosts
import org.intellij.lang.regexp.psi.RegExpChar
import org.intellij.lang.regexp.psi.RegExpClass

/** Hides the platform's warnings on a class in a `~r` that is there to keep its character from being syntax. */
internal class RegexWarningSuppressor : InspectionSuppressor {
    override fun isSuppressedFor(element: PsiElement, toolId: String): Boolean =
        element is RegExpClass && isNeeded(element)

    override fun getSuppressActions(element: PsiElement?, toolId: String): Array<SuppressQuickFix> =
        SuppressQuickFix.EMPTY_ARRAY
}

/**
 * Whether [regExpClass] is there to keep its one character from being syntax. The platform asks that of the sigil's
 * text: in `~r([\)])` it sees `\)`, though the regex has `[)]`. It doesn't ask it of a `#` in a `~r` with the `x`
 * modifier.
 */
private fun isNeeded(regExpClass: RegExpClass): Boolean {
    val text = (regExpClass.elements.singleOrNull() as? RegExpChar)?.unescapedText ?: return false

    return text in SYNTAX ||
        text == "#" && RegExpCapability.COMMENT_MODE in RegExpLanguageHosts.getInstance().getCapabilities(regExpClass)
}

// The platform's own list, in `RegExpSimplifiableInspection`
private val SYNTAX = "[{}().*+?|$".map(Char::toString)
