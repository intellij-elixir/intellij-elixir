package org.elixir_lang.model.psi.config

import com.intellij.openapi.util.TextRange
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.PsiFile
import com.intellij.psi.search.GlobalSearchScope
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.util.concurrency.annotations.RequiresReadLock
import com.intellij.util.indexing.FileBasedIndex
import org.elixir_lang.ElixirLanguage
import org.elixir_lang.injection.markdown.LiteralTextEscaper
import org.elixir_lang.injection.templateFile
import org.elixir_lang.model.psi.words.Spellings
import org.elixir_lang.model.psi.words.SpellingsIndex
import org.elixir_lang.model.psi.words.templateSigils
import org.elixir_lang.psi.Sigil
import org.elixir_lang.psi.call.Call

/**
 * The reads inside template sigils (`~H`, `~E`, `~L`), whether or not sigils are injection hosts: each sigil's injected
 * text is parsed as a file of the language the injector gives it, and [Read.of] runs on that file's Elixir.
 */
internal object TemplateReads {
    /** [read], in a template, whose key is at [range] in [host]. */
    class TemplateRead(val read: Read, val host: Sigil, val range: TextRange)

    /** The files in [scope] with a template sigil. */
    @RequiresReadLock
    fun files(scope: GlobalSearchScope): Collection<VirtualFile> =
        FileBasedIndex.getInstance().getContainingFiles(Spellings.NAME, SpellingsIndex.SIGIL_MARKER, scope)

    /** The reads in [file]'s template sigils. */
    @RequiresReadLock
    fun of(file: PsiFile): List<TemplateRead> =
        file.viewProvider.getPsi(ElixirLanguage)?.let(::templateSigils).orEmpty().flatMap(::of)

    private fun of(sigil: Sigil): List<TemplateRead> {
        val escaper = LiteralTextEscaper(sigil, decodesTemplates = true)
        val template = templateFile(sigil, escaper) ?: return emptyList()
        val reads = mutableListOf<TemplateRead>()

        PsiTreeUtil.processElements(template.elixir, Call::class.java) { call ->
            Read.of(call)?.let { read ->
                val range = Keys.range(read.element).shiftRight(read.element.textRange.startOffset)

                reads += TemplateRead(
                    read,
                    sigil,
                    TextRange(
                        escaper.getOffsetInHost(range.startOffset, template.range),
                        escaper.getOffsetInHost(range.endOffset, template.range),
                    ),
                )
            }

            true
        }

        return reads
    }
}
