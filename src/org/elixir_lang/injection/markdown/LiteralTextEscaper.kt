package org.elixir_lang.injection.markdown

import com.intellij.openapi.util.TextRange
import com.intellij.psi.util.CachedValueProvider
import com.intellij.psi.util.CachedValuesManager
import com.intellij.util.text.CharSequenceSubSequence
import com.intellij.util.text.TextRangeUtil
import org.elixir_lang.injection.injectsDecodedText
import org.elixir_lang.language_level.ElixirLanguageLevel
import org.elixir_lang.language_level.ElixirLanguageLevelResolver
import org.elixir_lang.lowering.Piece
import org.elixir_lang.lowering.sigilEscape
import org.elixir_lang.lowering.textStamp
import org.elixir_lang.psi.Body
import org.elixir_lang.psi.ElixirLine
import org.elixir_lang.psi.HeredocLiteral
import org.elixir_lang.psi.Parent
import org.elixir_lang.psi.Sigil
import org.elixir_lang.psi.SigilHeredocLiteral
import org.elixir_lang.psi.SigilLine
import org.elixir_lang.psi.decodedTextStart
import java.util.concurrent.ConcurrentHashMap

/**
 * @param decodesTemplates whether a template sigil's text is decoded, its escapes and its heredoc indentation. The
 * platform's fragment of a template is not (see [injectsDecodedText]); a caller that reads the decoded text itself is.
 */
class LiteralTextEscaper(parent: Parent, private val decodesTemplates: Boolean = false) :
    com.intellij.psi.LiteralTextEscaper<Parent>(parent) {
    /**
     * The range the paired `offsets` (or its absence, when `null`) was decoded for.
     *
     * Read locks are shared, not exclusive, so two threads can call [decode]/[getOffsetInHost] on the
     * same escaper instance concurrently for two different ranges. Bundling the range and its offsets
     * into one immutable pair behind a single `@Volatile` reference means a reader always sees a range
     * and its own matching offsets together, never one thread's range paired with another's table.
     */
    private class Decoded(val range: TextRange, val offsets: IntArray?)

    @Volatile
    private var decoded: Decoded? = null

    override fun decode(rangeInsideHost: TextRange, outChars: StringBuilder): Boolean {
        val host = myHost
        val hostStart = host.textRange.startOffset
        // The file's text is cached, where the host's own would be built afresh
        val hostText = CharSequenceSubSequence(host.containingFile.node.chars, hostStart, hostStart + host.textLength)
        val parts = partsToDecode(rangeInsideHost).orEmpty()

        decoded = Decoded(rangeInsideHost, decodeParts(hostText, rangeInsideHost, parts, outChars))

        return true
    }

    override fun getOffsetInHost(offsetInDecoded: Int, rangeInsideHost: TextRange): Int {
        // The contract does not guarantee decode() was last called for this same range - answering from
        // a stale offsets table built for a different range would silently mismatch, so recompute rather
        // than assume.
        var current = decoded

        if (current == null || current.range != rangeInsideHost) {
            decode(rangeInsideHost, StringBuilder())
            current = decoded
        }

        val offsets = current?.offsets ?: return rangeInsideHost.startOffset + offsetInDecoded

        return if (offsetInDecoded in offsets.indices) offsets[offsetInDecoded] else -1
    }

    override fun getRelevantTextRange(): TextRange =
        when (val host = myHost) {
            is HeredocLiteral -> heredocLinesRangeInHost(host) ?: TextRange.from(1, 0)
            is ElixirLine -> host.lineBody?.textRangeInParent ?: TextRange.from(1, 0)
            is SigilLine -> host.body?.textRangeInParent ?: super.getRelevantTextRange()
            else -> super.getRelevantTextRange()
        }

    override fun isOneLine(): Boolean = false

    /**
     * Whether the text [decode] gives for [rangeInsideHost] of a heredoc is without its lines' indentation: it is
     * decoded, or it is a documentation's range that is empty, or a doctest's, which starts after the indentation.
     */
    fun leavesOutIndentation(rangeInsideHost: TextRange): Boolean {
        if (partsToDecode(rangeInsideHost) != null) return true
        val host = myHost

        return takesDocumentationMarkdown(host) &&
            (rangeInsideHost.isEmpty || host.text[rangeInsideHost.startOffset - 1] != '\n')
    }

    /** What of [rangeInsideHost] stands for other text, or `null` where its text is the host's as it is. */
    private fun partsToDecode(rangeInsideHost: TextRange): List<Pair<TextRange, String>>? {
        val host = myHost
        val contentRanges = markdownContentRanges(rangeInsideHost)

        return when {
            // Everything outside the Markdown decodes to nothing
            contentRanges.isNotEmpty() -> TextRangeUtil.excludeRanges(rangeInsideHost, contentRanges).map { it to "" }
            // Elixir's value, unless the language's fragment is parsed from the host's text
            host is Sigil && (decodesTemplates || injectsDecodedText(host)) ->
                partsIn(decodedParts(host), rangeInsideHost)
            else -> null
        }
    }

    /**
     * [rangeInsideHost] of [hostText] with each of [parts], which are in order, replaced by its text, appended to
     * [outChars], and each decoded offset's offset in the host, or `null` where there is no part.
     */
    private fun decodeParts(
        hostText: CharSequence,
        rangeInsideHost: TextRange,
        parts: List<Pair<TextRange, String>>,
        outChars: StringBuilder
    ): IntArray? {
        if (parts.isEmpty()) {
            outChars.append(hostText, rangeInsideHost.startOffset, rangeInsideHost.endOffset)

            return null
        }

        // `hostToInjectedUnescaped` binary-searches the offsets over the host's length, which is longer than the decoded
        // text by what was dropped, so the ones past its end stay at the range's end
        val offsets = IntArray(rangeInsideHost.length + 1) { rangeInsideHost.endOffset }
        var offsetInDecoded = 0
        var offset = rangeInsideHost.startOffset

        fun copyTo(end: Int) {
            outChars.append(hostText, offset, end)
            while (offset < end) offsets[offsetInDecoded++] = offset++
        }

        for ((range, text) in parts) {
            copyTo(range.startOffset)
            // The first character is at the `\`, and the others, which end the escape, at their own place
            for (index in text.indices) {
                offsets[offsetInDecoded++] = if (index > 0) range.endOffset - text.length + index else range.startOffset
            }
            outChars.append(text)
            offset = range.endOffset
        }

        copyTo(rangeInsideHost.endOffset)

        return offsets
    }

    /**
     * The [parts] [rangeInsideHost] covers: an escape wholly inside it, and an indentation, which decodes to nothing, as
     * far as the range covers it.
     */
    private fun partsIn(parts: List<Pair<TextRange, String>>, rangeInsideHost: TextRange): List<Pair<TextRange, String>> {
        // The comparator never answers 0, so the search always gives the insertion point: the first part ending past the start
        val first = -parts.binarySearch { (range, _) -> if (range.endOffset <= rangeInsideHost.startOffset) -1 else 1 } - 1
        val covered = ArrayList<Pair<TextRange, String>>()

        for (part in parts.subList(first, parts.size)) {
            val (range, text) = part

            if (range.startOffset >= rangeInsideHost.endOffset) break

            when {
                text.isEmpty() -> range.intersection(rangeInsideHost)?.let { covered.add(it to text) }
                rangeInsideHost.contains(range) -> covered.add(part)
            }
        }

        return covered
    }

    /**
     * The Markdown [rangeInsideHost] covers, clipped to it; empty when it covers none, which is how the
     * Elixir injected into a documentation code block is recognised.
     *
     * Clipping rather than matching the range against the registered places matters because
     * `InjectionRegistrarImpl.reparse` hands back a range grown from the shred's own marker, which is
     * greedy at both ends, and against a host in the uncommitted tree. A grown Markdown range still covers
     * its own content, and a code block's indent and prompt are not host ranges at all, so a grown Elixir
     * range still covers none.
     */
    private fun markdownContentRanges(rangeInsideHost: TextRange): List<TextRange> {
        val host = myHost as? HeredocLiteral ?: return emptyList()

        if (!takesDocumentationMarkdown(host)) return emptyList()

        return markdownInjection(host)
            .contentRanges
            .mapNotNull { contentRange -> contentRange.intersection(rangeInsideHost) }
            .filterNot { it.isEmpty }
    }
}

/**
 * Each part of [sigil]'s text that decodes to other text, by its range in the host, in order: an escape in its body,
 * and the indentation of a heredoc line, which decodes to none. They are collected once per language level, until
 * the file changes.
 */
internal fun decodedParts(sigil: Sigil): List<Pair<TextRange, String>> =
    CachedValuesManager.getCachedValue(sigil) {
        CachedValueProvider.Result.create(
            ConcurrentHashMap<ElixirLanguageLevel, List<Pair<TextRange, String>>>(),
            textStamp(sigil.containingFile),
        )
    }.computeIfAbsent(ElixirLanguageLevelResolver.languageLevelFor(sigil)) { languageLevel ->
        val hostStart = sigil.textRange.startOffset

        buildList {
            fun addEscapes(body: Body) {
                body.node.getChildren(null).mapNotNullTo(this) { node ->
                    sigilEscape(sigil, Piece(node.elementType, node.text, node), languageLevel)
                        ?.takeIf { it != node.text }
                        ?.let { node.textRange.shiftLeft(hostStart) to it }
                }
            }

            when (sigil) {
                is SigilLine -> sigil.body?.let { addEscapes(it) }
                is SigilHeredocLiteral -> {
                    val indentation = sigil.heredocPrefix.textLength

                    // A line's indentation comes before its body's escapes, so the parts stay in host order
                    for (line in sigil.heredocLineList) {
                        val textStart = line.decodedTextStart(indentation)

                        if (textStart > 0) add(TextRange.from(line.textRangeInParent.startOffset, textStart) to "")
                        addEscapes(line.body)
                    }
                }
            }
        }
    }
