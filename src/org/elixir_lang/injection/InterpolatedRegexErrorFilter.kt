package org.elixir_lang.injection

import com.intellij.codeInsight.daemon.impl.HighlightInfo
import com.intellij.codeInsight.daemon.impl.HighlightInfoFilter
import com.intellij.codeInsight.highlighting.HighlightErrorFilter
import com.intellij.lang.annotation.HighlightSeverity
import com.intellij.lang.injection.InjectedLanguageManager
import com.intellij.psi.PsiErrorElement
import com.intellij.psi.PsiFile
import org.elixir_lang.psi.Sigil

/**
 * Hides the errors of a `~r` with an interpolation, from the parser and from the platform's `RegExpAnnotator`: `[]+\z`
 * left of `[#{x}]+\z` parses as a class that holds the `\z`. It asks each time, as the platform keeps the
 * "frankenstein" mark on an injected file it updates, even once the interpolation is deleted.
 */
internal class InterpolatedRegexErrorFilter : HighlightErrorFilter(), HighlightInfoFilter {
    override fun shouldHighlightErrorElement(element: PsiErrorElement): Boolean =
        !isInterpolatedRegex(element.containingFile)

    override fun accept(highlightInfo: HighlightInfo, file: PsiFile?): Boolean =
        highlightInfo.severity != HighlightSeverity.ERROR || file == null || !isInterpolatedRegex(file)

    private fun isInterpolatedRegex(file: PsiFile): Boolean {
        val host = InjectedLanguageManager.getInstance(file.project).getInjectionHost(file) as? Sigil

        return host?.let(::sigilInjection)?.interpolated == true
    }
}
