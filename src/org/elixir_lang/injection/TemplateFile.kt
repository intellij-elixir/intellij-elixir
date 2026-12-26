package org.elixir_lang.injection

import com.intellij.openapi.util.TextRange
import com.intellij.psi.LiteralTextEscaper
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiFileFactory
import com.intellij.psi.impl.source.PsiFileImpl
import org.elixir_lang.ElixirLanguage
import org.elixir_lang.psi.Parent
import org.elixir_lang.psi.Sigil

/** The Elixir view of a template's file, whose text is what [range] of the host decodes to. */
internal class TemplateFile(val elixir: PsiFile, val range: TextRange)

/**
 * The file [sigil]'s text parses as, with no injection: what [escaper] decodes from the range
 * [sigilInjection] gives, in the language and under the name it gives, or `null` where it gives none, the range fails to
 * decode, or the language has no Elixir. Only a regular expression has several ranges, and it has no Elixir.
 *
 * The Elixir file's original is [sigil]'s file, so every element answers the language level of the host's module.
 */
internal fun templateFile(sigil: Sigil, escaper: LiteralTextEscaper<Parent>): TemplateFile? {
    val injection = sigilInjection(sigil) ?: return null
    val range = injection.ranges.singleOrNull() ?: return null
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

    return TemplateFile(elixir, range)
}
