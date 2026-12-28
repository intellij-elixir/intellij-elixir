package org.elixir_lang.injection

import com.intellij.openapi.util.TextRange
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiFileFactory
import com.intellij.psi.impl.source.PsiFileImpl
import org.elixir_lang.ElixirLanguage
import org.elixir_lang.injection.markdown.LiteralTextEscaper
import org.elixir_lang.psi.Sigil

/** The Elixir view of a template's file, whose text is what [escaper] decodes from [range] of the host. */
internal class TemplateFile(val elixir: PsiFile, private val escaper: LiteralTextEscaper, private val range: TextRange) {
    /** Where [rangeInTemplate] of the template's text is in the host. */
    fun rangeInHost(rangeInTemplate: TextRange): TextRange =
        TextRange(
            escaper.getOffsetInHost(rangeInTemplate.startOffset, range),
            escaper.getOffsetInHost(rangeInTemplate.endOffset, range),
        )
}

/**
 * The file [sigil]'s text parses as, with no injection: what Elixir reads from the first range [sigilInjection]
 * gives to the last, in the language and under the name it gives, or `null` where it gives none, the range fails to
 * decode, or the language has no Elixir.
 *
 * The Elixir file's original is [sigil]'s file, so every element answers the language level of the host's module.
 */
internal fun templateFile(sigil: Sigil): TemplateFile? {
    val injection = sigilInjection(sigil) ?: return null
    val range = TextRange(injection.ranges.first().startOffset, injection.ranges.last().endOffset)
    val escaper = LiteralTextEscaper(sigil, decodesTemplates = true)
    val text = StringBuilder()
    if (!escaper.decode(range, text)) return null

    val template = PsiFileFactory.getInstance(sigil.project).createFileFromText(
        injection.extension?.let { "template.$it" } ?: "template",
        injection.language,
        text,
        false,
        false,
    )
    val elixir = template.viewProvider.getPsi(ElixirLanguage) ?: return null

    (elixir as? PsiFileImpl)?.originalFile = sigil.containingFile

    return TemplateFile(elixir, escaper, range)
}
