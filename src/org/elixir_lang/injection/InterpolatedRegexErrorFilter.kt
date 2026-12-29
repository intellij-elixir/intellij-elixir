package org.elixir_lang.injection

import com.intellij.codeInsight.daemon.impl.HighlightInfo
import com.intellij.codeInsight.daemon.impl.HighlightInfoFilter
import com.intellij.lang.annotation.HighlightSeverity
import com.intellij.psi.PsiFile
import com.intellij.psi.util.PsiTreeUtil
import org.intellij.lang.regexp.psi.RegExpBackref
import org.intellij.lang.regexp.psi.RegExpNamedGroupRef

/**
 * Hides the platform's problems in a `~r` with an interpolation that the source can't decide: all of them where an
 * interpolation is inside a part of the regex, and elsewhere those on a reference to a group, as the interpolation may
 * hold groups, so which group `\1` means can't be known. It asks each time, as the platform keeps the "frankenstein" mark
 * on an injected file it updates, even once the interpolation is deleted.
 */
internal class InterpolatedRegexErrorFilter : HighlightInfoFilter {
    override fun accept(highlightInfo: HighlightInfo, file: PsiFile?): Boolean =
        highlightInfo.severity < HighlightSeverity.WEAK_WARNING || file == null ||
            !isInterpolatedRegex(file) ||
            !(hasInterpolationInsideAPart(file) || isOnGroupReference(highlightInfo, file))

    private fun isOnGroupReference(highlightInfo: HighlightInfo, file: PsiFile): Boolean {
        val reference = PsiTreeUtil.getParentOfType(
            file.findElementAt(highlightInfo.startOffset),
            RegExpBackref::class.java,
            RegExpNamedGroupRef::class.java,
        )

        return reference != null && highlightInfo.endOffset <= reference.textRange.endOffset
    }
}
