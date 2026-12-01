package org.elixir_lang.injection

import com.intellij.openapi.util.TextRange
import com.intellij.psi.LiteralTextEscaper
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiFileFactory
import com.intellij.psi.impl.source.PsiFileImpl
import org.elixir_lang.ElixirLanguage
import org.elixir_lang.psi.Parent
import org.elixir_lang.psi.Sigil

/** The Elixir view of a template's file, and where each of the host's ranges is in its text. */
internal class TemplateFile(val elixir: PsiFile, val parts: List<Part>) {
    /** The text [range] of the host decodes to, at [start] until [end] in the template. */
    class Part(val range: TextRange, val start: Int, val end: Int)
}

/**
 * The file [sigil]'s text parses as, with no injection: what [escaper] decodes from each of the ranges
 * [sigilInjection] gives, in the language and under the name it gives, or `null` where it gives none, a range fails to
 * decode, or the language has no Elixir.
 *
 * The Elixir file's original is [sigil]'s file, so every element answers the language level of the host's module.
 */
internal fun templateFile(sigil: Sigil, escaper: LiteralTextEscaper<Parent>): TemplateFile? {
    val injection = sigilInjection(sigil) ?: return null
    val text = StringBuilder()
    val parts = injection.ranges.map { range ->
        val start = text.length
        if (!escaper.decode(range, text)) return null

        TemplateFile.Part(range, start, text.length)
    }
    val template = PsiFileFactory.getInstance(sigil.project).createFileFromText(
        injection.extension?.let { "template.$it" } ?: "template",
        injection.language,
        text,
        false,
        false,
    )
    val elixir = template.viewProvider.getPsi(ElixirLanguage) ?: return null

    (elixir as? PsiFileImpl)?.originalFile = sigil.containingFile

    return TemplateFile(elixir, parts)
}
