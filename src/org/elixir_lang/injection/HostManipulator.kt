package org.elixir_lang.injection

import com.intellij.codeInsight.intention.impl.QuickEditActionKeys
import com.intellij.openapi.util.TextRange
import com.intellij.openapi.util.text.StringUtil
import com.intellij.psi.AbstractElementManipulator
import com.intellij.util.IncorrectOperationException
import org.elixir_lang.injection.markdown.LiteralTextEscaper
import org.elixir_lang.psi.HeredocLiteral
import org.elixir_lang.psi.Interpolated
import org.elixir_lang.psi.Parent
import org.elixir_lang.psi.Sigil
import org.elixir_lang.psi.SigilLine

/** Writes text back into a sigil or string: the inverse of what [LiteralTextEscaper] decodes. */
internal class HostManipulator : AbstractElementManipulator<Parent>() {
    override fun getRangeInElement(element: Parent): TextRange = LiteralTextEscaper(element).relevantTextRange

    override fun handleContentChange(element: Parent, range: TextRange, newContent: String): Parent {
        val text = encoded(element, range, newContent)

        // Elixir has no spelling for some texts, such as one ending in a `\`
        if (text != element.text) {
            try {
                element.updateText(text)
            } catch (_: IncorrectOperationException) {
            }
        }

        return element
    }
}

/**
 * [host]'s text with [content] in place of what [range] decodes to. Only what changed is spelled afresh, so an
 * interpolation, or an escape, that the change leaves alone stays as written.
 */
private fun encoded(host: Parent, range: TextRange, content: String): String {
    val hostText = host.text
    val escaper = LiteralTextEscaper(host)
    val decoded = buildString { escaper.decode(range, this) }
    if (decoded == content) return hostText

    val interpolations = interpolationRanges(host)
    val whole = interpolations + ESCAPE.findAll(hostText).map { TextRange(it.range.first, it.range.last + 1) }

    fun inHost(offset: Int) = escaper.getOffsetInHost(offset, range)
    fun around(offset: Int) = whole.find { it.startOffset < inHost(offset) && inHost(offset) < it.endOffset }
    fun isCut(offset: Int) = around(offset) != null

    var kept = StringUtil.commonSuffixLength(decoded, content)
    var start = StringUtil.commonPrefixLength(decoded.dropLast(kept), content.dropLast(kept))
    // `#{y}` after `#{x}` could as well be `}#{y` inside it
    if (isCut(start) || isCut(decoded.length - kept)) {
        val first = StringUtil.commonPrefixLength(decoded, content)
        val last = StringUtil.commonSuffixLength(decoded.drop(first), content.drop(first))
        if (!isCut(first) && !isCut(decoded.length - last)) {
            start = first
            kept = last
        }
    }
    var end = decoded.length - kept
    var contentEnd = content.length - kept

    // The code of an interpolation is as written
    if (interpolations.any { it.startOffset + 2 <= inHost(start) && inHost(end) < it.endOffset }) {
        return hostText.replaceRange(inHost(start), inHost(end), content.substring(start, contentEnd))
    }

    val terminator = when (host) {
        is SigilLine -> host.terminator().toString()
        is Sigil -> host.sigilDelimiter()
        is HeredocLiteral -> hostText.take(3)
        else -> hostText.take(1)
    }

    // Whole escapes and interpolations, and what the change could make a `#{`, a terminator or an escape with
    fun joins(char: Char) = terminator.length > 1 && char == terminator[0]
    while (start > 0 && (isCut(start) || decoded[start - 1] == '#' || joins(decoded[start - 1]))) start--
    fun endsInBackslash() = (contentEnd - 1 downTo start).takeWhile { content[it] == '\\' }.size % 2 == 1
    while (end < decoded.length && (isCut(end) || decoded[end] == '{' || joins(decoded[end]) || endsInBackslash())) {
        end++
        contentEnd++
    }

    val lead = lineLead(host, escaper, range)
    // A line left empty keeps no indent
    fun leadBefore(offset: Int): String {
        val next = content.getOrNull(offset)
            ?: if (hostText[range.endOffset - 1] == '\n') '\n' else hostText.getOrElse(range.endOffset) { '\n' }

        return if (next == '\n') "" else lead
    }

    // A template's place starts after the `\` that Elixir drops
    var hostStart = around(start)?.startOffset ?: inHost(start)
    val hostEnd = inHost(end)
    if (lead.isNotEmpty() && hostText.startsWith("\n$lead", hostStart - lead.length - 1)) hostStart -= lead.length

    val codes = interpolations.filter { hostStart <= it.startOffset && it.endOffset <= hostEnd }
        .mapTo(ArrayList()) { it.substring(hostText) }
    val replaced = buildString {
        if (hostStart > 0 && hostText[hostStart - 1] == '\n') append(leadBefore(start))

        var i = start
        while (i < contentEnd) {
            val char = content[i]
            val code = codes.find { i + it.length <= contentEnd && content.startsWith(it, i) }
            when {
                char == '\\' && i + 1 < contentEnd && content[i + 1] != '\n' -> {
                    append(char).append(content[i + 1])
                    i += 2
                }

                code != null -> {
                    append(code)
                    codes.remove(code)
                    i += code.length
                }

                content.startsWith(terminator, i) -> {
                    append('\\').append(terminator)
                    i += terminator.length
                }

                host is Interpolated && content.startsWith("#{", i) -> {
                    append("\\#")
                    i++
                }

                else -> {
                    append(char)
                    i++
                    if (char == '\n') append(leadBefore(i))
                }
            }
        }
    }
    val heredocEnd = (host as? HeredocLiteral)?.heredocPrefix?.startOffsetInParent
    val before = hostText.substring(0, hostStart) + replaced

    // Elixir has no spelling for a `\` before more of the host's text, which it would escape
    if (endsInBackslash() && hostEnd < escaper.relevantTextRange.endOffset) return hostText

    return before + (if (hostEnd == heredocEnd && !before.endsWith('\n')) "\n" else "") + hostText.substring(hostEnd)
}

private val ESCAPE = Regex("""\\[\s\S]""")

/** What a new line starts with in [host], which the text decoded from [range] leaves out. */
private fun lineLead(host: Parent, escaper: LiteralTextEscaper, range: TextRange): String =
    if (host is HeredocLiteral && escaper.leavesOutIndentation(range)) host.heredocPrefix.text else ""

/**
 * Offers "Edit Fragment" in [host] only where its text is injected in one place: the platform keeps a marker for each of
 * the [places], and text typed over two of them is in neither, so it never reaches the source.
 */
internal fun offerFragmentEditor(host: Parent, places: Int) {
    // `null` and not `true`, which would offer it where the language says no
    host.putUserData(QuickEditActionKeys.EDIT_ACTION_AVAILABLE, if (places == 1) null else false)
}
