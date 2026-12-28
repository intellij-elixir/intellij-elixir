package org.elixir_lang.injection.markdown

import com.intellij.lang.injection.MultiHostInjector
import com.intellij.lang.injection.MultiHostRegistrar
import com.intellij.openapi.diagnostic.RuntimeExceptionWithAttachments
import com.intellij.openapi.util.TextRange
import com.intellij.psi.PsiElement
import com.intellij.psi.util.PsiTreeUtil
import org.elixir_lang.ElixirLanguage
import org.elixir_lang.errorreport.Logger
import org.elixir_lang.injection.PsiLanguageInjectionHost.isDocumentation
import org.elixir_lang.injection.PsiLanguageInjectionHost.isDocumentationHost
import org.elixir_lang.injection.offerFragmentEditor
import org.elixir_lang.injection.partsOutsideInterpolations
import org.elixir_lang.injection.sigilLanguage
import org.elixir_lang.psi.*
import org.elixir_lang.psi.impl.keywordAtom

/**
 * Whether [host] takes documentation's Markdown: a documentation value, other than a sigil mapped to a language, which
 * is that language's fragment.
 */
internal fun takesDocumentationMarkdown(host: PsiElement): Boolean =
    sigilLanguage(host) == null && isDocumentation(host)

/** The prose that takes Markdown in the documentation attribute around [value], or `null` where there is none. */
internal fun prose(value: PsiElement): PsiElement? =
    PsiTreeUtil.getParentOfType(value, AtUnqualifiedNoParenthesesCall::class.java)
        ?.takeIf(::isDocumentationHost)
        ?.argument
        ?.let(::proseInQuote)

/** [element] when it is a documentation heredoc, which takes documentation's Markdown and Elixir. */
internal fun documentationHeredoc(element: PsiElement?): HeredocLiteral? =
    (element as? HeredocLiteral)?.takeIf { prose(it) == it }

private fun proseInQuote(documentation: PsiElement): PsiElement? =
    when (documentation) {
        is HeredocLiteral, is ElixirLine -> documentation.takeIf(::takesDocumentationMarkdown)
        // `deprecated:` is the one metadata key whose value is prose; any other key is data
        is QuotableKeywordList ->
            documentation
                .quotableKeywordPairList()
                .firstOrNull()
                ?.takeIf { it.keywordAtom() == "deprecated" }
                ?.let { proseInQuote(it.keywordValue) }

        // Any other value shape is not prose to inject into
        else -> null
    }

/**
 * Registered after the platform's injection-contributor adapter: the platform keeps only the first injector that fills
 * an element, so a value a `# language=` comment fills gets no Markdown.
 */
class Injector : MultiHostInjector {
    override fun getLanguagesToInject(registrar: MultiHostRegistrar, context: PsiElement) {
        when (context) {
            is HeredocLiteral -> documentationHeredoc(context)?.let { documentation ->
                // One place per run of documentation between code blocks, rather than one per line: each place is
                // a shred, and validating the injected document walks every shred on nearly every access
                val places = markdownInjection(documentation).places
                val blocks = codeBlocks(documentation)

                offerFragmentEditor(documentation, places.size + blocks.sumOf { block -> block.sumOf { it.places.size } })
                injectMarkdownInQuote(registrar, documentation, places)
                injectElixirInCodeBlocksInQuote(registrar, documentation, blocks)
            }

            is ElixirLine -> if (prose(context) == context) injectMarkdownInQuote(registrar, context)
        }
    }

    private fun injectMarkdownInQuote(
        registrar: MultiHostRegistrar,
        documentation: HeredocLiteral,
        places: List<MarkdownPlace>,
    ) {
        if (places.isEmpty()) return

        registrar.startInjecting(ElixirDocumentationMarkdownLanguage)

        // Caught per addPlace, not around the whole loop: doneInjecting() below must still run even when
        // one place fails, or the registrar is left mid-startInjecting and the next startInjecting() -
        // for this heredoc's own Elixir code blocks, or anywhere else in the file - throws
        // IllegalStateException
        for (place in places) {
            try {
                registrar.addPlace(null, place.suffix, documentation, place.rangeInHost)
            } catch (runtimeExceptionWithAttachments: RuntimeExceptionWithAttachments) {
                Logger.error(
                    javaClass,
                    "Cannot inject markdown in Heredoc",
                    documentation,
                    runtimeExceptionWithAttachments
                )
            }
        }

        registrar.doneInjecting()
    }

    private fun injectMarkdownInQuote(registrar: MultiHostRegistrar, documentation: ElixirLine) {
        val parts = partsOutsideInterpolations(documentation, LiteralTextEscaper(documentation).relevantTextRange)

        // doneInjecting() throws when nothing was added, as it is for a value that is all interpolation
        if (parts.isEmpty()) return

        offerFragmentEditor(documentation, parts.size)
        registrar.startInjecting(ElixirDocumentationMarkdownLanguage)
        parts.forEach { registrar.addPlace(null, null, documentation, it) }
        registrar.doneInjecting()
    }

    private fun injectElixirInCodeBlocksInQuote(
        registrar: MultiHostRegistrar,
        documentation: HeredocLiteral,
        blocks: List<List<CodeBlockLine>>,
    ) {
        for (block in blocks) {
            registrar.startInjecting(ElixirLanguage)
                .frankensteinInjection(true)
            for (line in block) {
                line.places.forEach { (range, suffix) -> registrar.addPlace(null, suffix, documentation, range) }
            }
            registrar.doneInjecting()
        }
    }

    override fun elementsToInjectIn(): List<Class<out PsiElement>> =
        listOf(HeredocLiteral::class.java, ElixirLine::class.java)
}

/** A line of a code block's Elixir: its index among the heredoc's lines, and its [elixirPlaces]. */
internal class CodeBlockLine(val index: Int, val places: List<Pair<TextRange, String?>>)

/**
 * [documentation]'s code blocks as its Elixir injection holds them, each the lines that have Elixir. They come from the
 * classification that the Markdown injection is built from, so the two cannot disagree about where a code block starts
 * or ends. Line [standIn], when given, is a line of the block it is in whatever its kind, with no places: one an edit
 * has taken out of its code block, whose Elixir the caller has.
 */
internal fun codeBlocks(documentation: HeredocLiteral, standIn: Int? = null): List<List<CodeBlockLine>> {
    val blocks = mutableListOf<List<CodeBlockLine>>()
    var block = mutableListOf<CodeBlockLine>()

    for ((index, line) in classifyLines(documentation).withIndex()) {
        if (index == standIn) {
            block += CodeBlockLine(index, emptyList())
        } else if (line.kind.endsCodeBlock) {
            if (block.isNotEmpty()) blocks += block
            block = mutableListOf()
        } else if (line.kind == LineKind.CODE) {
            val places = elixirPlaces(documentation, line)

            if (places.isNotEmpty()) block += CodeBlockLine(index, places)
        }
    }

    if (block.isNotEmpty()) blocks += block

    return blocks
}

/**
 * The places, each with its suffix, of [line]'s Elixir. The line's newline is the last place's suffix, not host text,
 * so a caret at the next line's start is not at the end of the code block's window.
 */
private fun elixirPlaces(documentation: HeredocLiteral, line: ClassifiedLine): List<Pair<TextRange, String?>> {
    val range = line.elixirRangeRelativeToQuote ?: return emptyList()
    val parts = partsOutsideInterpolations(documentation, range)

    if (!line.elixirOwnsNewline) return parts.map { it to null }

    // With no part before the newline, a zero-length place at it carries the newline
    val places = parts.ifEmpty { listOf(TextRange.from(range.endOffset, 0)) }

    return places.mapIndexed { i, place -> place to "\n".takeIf { i == places.lastIndex } }
}
