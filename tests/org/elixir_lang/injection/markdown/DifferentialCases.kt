package org.elixir_lang.injection.markdown

import com.intellij.openapi.util.text.StringUtil
import com.intellij.testFramework.EditorTestUtil.CARET_TAG
import com.intellij.util.text.CharArrayUtil
import org.elixir_lang.expander.EscapeMap
import org.elixir_lang.expander.Unescaped
import org.elixir_lang.expander.unescapeString
import org.elixir_lang.language_level.ElixirLanguageLevel
import org.elixir_lang.lowering.AtomName

internal const val INTERPOLATION = "#{x}"

/** A Markdown construct, written once as a `.md` file's lines. */
internal class Construct(val name: String, vararg lines: String) {
    val lines: List<String> = lines.toList()
}

internal val CONSTRUCTS = listOf(
    Construct("paragraph-one", "One line of text."),
    Construct("paragraph-two", "One line", "and a second."),
    Construct("atx-sections", "# Head", "", "Some text.", "", "## Other"),
    Construct("atx-sibling-sections", "## One", "", "One.", "", "## Two"),
    Construct("setext", "Title", "====="),
    Construct("list-star-tight", "* one", "* two"),
    Construct("list-star-loose", "* one", "", "* two"),
    Construct("list-dash-tight", "- one", "- two"),
    Construct("list-dash-loose", "- one", "", "- two"),
    Construct("list-ordered-tight", "1. one", "2. two"),
    Construct("list-ordered-loose", "1. one", "", "2. two"),
    Construct("list-nested", "* one", "  * two", "    * three"),
    Construct("list-tab-led", "* one", "\t* two"),
    Construct("list-continuation", "* one", "  more"),
    Construct("list-paragraph", "* one", "", "  Second paragraph."),
    Construct("list-lone-marker-deep", "* one", "    *"),
    Construct("list-empty-item", "* one", "*", "* three"),
    Construct("list-indented", "  * one", "  * two"),
    Construct("code-after-blank", "Code:", "", "    x = 1"),
    Construct("code-tab-led", "Code:", "", "\tx = 1"),
    Construct("code-space-tab", "Code:", "", "  \tx = 1"),
    Construct("code-two-paragraphs", "Code:", "", "    x = 1", "", "    y = 2"),
    Construct("whitespace-after-paragraph", "Text", "    ", "More"),
    Construct("whitespace-after-blank", "Text", "", "    ", "More"),
    Construct("whitespace-after-code", "Code:", "", "    x = 1", "    ", "More"),
    Construct("code-in-item", "* item", "", "      x = 1"),
    Construct("code-tab-in-item", "* item", "", "\t\tx = 1"),
    Construct("code-next-line", "Code:", "", "    x = 1", "after"),
    Construct("fence-margin", "```", "x = 1", "```"),
    Construct("fence-in-item", "* item", "", "  ```", "  x = 1", "  ```"),
    Construct("fence-blank-inside", "```", "x", "", "    y", "```"),
    Construct("fence-in-quote", "> ```", "> x", "> ```"),
    Construct("fence-tab-line", "```", "\tx = 1", "```"),
    Construct("html-block", "<div>", "    x", "</div>"),
    Construct("quote-one", "> quoted"),
    Construct("quote-continuation", "> one", "> two"),
    Construct("quote-lazy", "> one", "lazy"),
    Construct("quote-nested", "> > one", "> > two"),
    Construct("quote-lazy-deep", "> one", "    lazy"),
    Construct("doctest-prompt", "    iex> 1 +", "    ...> 1", "    2"),
    Construct("doctest-exception", "    iex> raise ArgumentError", "    ** (ArgumentError) argument error", "    more"),
    Construct("doctest-dbg", "    iex> dbg(1)", "    *DBG* 1", "    1"),
    Construct("table", "| a | b |", "|---|---|", "| 1 | 2 |"),
    Construct("inline-html", "Text <span>x</span> more."),
    Construct("backslash-escape", "\\*not emphasis\\*"),
)

/** Where the construct sits in the documentation: after the lines [before] it. */
internal enum class Position(val key: String, private val before: List<String>) {
    FIRST("first", emptyList()),

    /** After `Text.` and a blank line. */
    LATER("later", listOf("Text.", ""));

    fun documentation(construct: Construct): List<String> = buildList {
        addAll(before)
        addAll(construct.lines)
        add("")
        add("Second.")
    }

    /** The index, in [documentation], of the construct's first line. */
    val firstLine: Int
        get() = before.size
}

internal enum class Interpolation(val key: String) {
    NONE("none"),
    OPENING("opening"),
    ENDING("ending"),

    /** Ending the line above the construct's first line, which only a later construct has. */
    ABOVE("above");

    /** [lines] with this interpolation in, where the construct is at [position]. */
    fun into(lines: List<String>, position: Position): List<String> = when (this) {
        NONE -> lines
        OPENING -> lines.editedAt(position.firstLine) { INTERPOLATION + it }
        ENDING -> lines.editedAt(position.firstLine, ::appended)
        ABOVE -> lines.editedAt(position.firstLine - 1, ::appended)
    }

    companion object {
        fun of(host: Host, position: Position): List<Interpolation> = when {
            !host.interpolates -> listOf(NONE)
            position == Position.FIRST -> listOf(NONE, OPENING, ENDING)
            else -> entries
        }
    }
}

internal fun List<String>.editedAt(index: Int, edit: (String) -> String) =
    mapIndexed { i, line -> if (i == index) edit(line) else line }

/** [line] with [INTERPOLATION] at the end of its text, before a caret there. */
private fun appended(line: String): String =
    if (line.endsWith(CARET_TAG)) line.removeSuffix(CARET_TAG) + INTERPOLATION + CARET_TAG else line + INTERPOLATION

/**
 * A documentation value that takes the Markdown dialect, whose last line is followed in the value by [end]: a heredoc's
 * newline before its close, or nothing.
 */
internal sealed class Host(val key: String, val indentKey: String, val interpolates: Boolean, private val end: String) {
    /** The lines Elixir strips the indent of, as far as this. */
    abstract val closingIndent: Int

    /** The text [source] writes before the documentation's text, and after it. */
    private val around: Pair<String, String> by lazy {
        source(listOf(MARK)).let { it.substringBefore(MARK) to it.substringAfter(MARK) }
    }

    /** The line of [source]'s text the documentation's first line is on. */
    val firstLine: Int by lazy { StringUtil.countNewLines(around.first) }

    /** The documentation's [lines] as this host writes them. */
    abstract fun body(lines: List<String>): List<String>

    /** The module holding documentation whose lines are written as [body]. */
    abstract fun source(body: List<String>): String

    /**
     * The documentation's lines, as written, in [text], which [source] wrote from [body] and an edit may have changed, or
     * null when the edit changed Elixir's text: [text] outside them, or an interpolation.
     */
    fun edited(body: List<String>, text: String): List<String>? =
        text.removeSurrounding(around.first, around.second).split("\n")
            .takeIf { source(it) == text && interpolations(it) == interpolations(body) }

    private fun interpolations(body: List<String>): Int =
        body.sumOf { StringUtil.getOccurrenceCount(it.replace(CARET_TAG, ""), INTERPOLATION) }

    /**
     * How many of [body]'s lines Elixir reads as outdented, and warns on the first of: text before [closingIndent]'s
     * column that is not an interpolation.
     */
    fun outdented(body: List<String>): Int = body.count { line ->
        val text = line.replace(CARET_TAG, "")
        val indent = textStart(text, 0)
        val rest = text.substring(indent)

        rest.isNotEmpty() && indent < closingIndent && !(interpolates && rest.startsWith(INTERPOLATION))
    }

    /** A heredoc of [attribute] opened by [open], closed at [closingIndent]. */
    class Heredoc(private val attribute: String, private val open: String, override val closingIndent: Int) :
        Host("$attribute $open", "$closingIndent", interpolates = open != "~S\"\"\"", end = "\n") {
        override fun body(lines: List<String>): List<String> = indented(lines, closingIndent)

        override fun source(body: List<String>): String = documentationSource(body, closingIndent, open, attribute)
    }

    /** A `"..."` or `'...'` line whose lines after the first are written at [laterIndent], its cases keyed by [key]. */
    class Line(private val quote: Char, private val laterIndent: Int, key: String = "@moduledoc $quote...$quote") :
        Host(key, "$laterIndent", interpolates = true, end = "") {
        override val closingIndent = 0

        override fun body(lines: List<String>): List<String> = lines.take(1) + indented(lines.drop(1), laterIndent)

        override fun source(body: List<String>): String = body.joinToString("\n").let {
            if (quote == '"') stringDocumentationSource(it) else charListDocumentationSource(it)
        }
    }

    /** Elixir's reading of [body], as one string: [closingIndent] stripped, interpolations empty, escapes decoded. */
    fun valueText(body: List<String>): String =
        (unindented(body.joinToString("\n"), closingIndent, true) + end).let { if (interpolates) decodedEscapes(it) else it }
}

internal val STATIC_HOSTS: List<Host> = buildList {
    for (indent in listOf(0, 1, 2, 4)) DOCUMENTATION_OPENS.mapTo(this) { Host.Heredoc("@doc", it, indent) }
    listOf("@moduledoc", "@typedoc", "@doc deprecated:").mapTo(this) { Host.Heredoc(it, "\"\"\"", 2) }
    for (indent in listOf(0, 2)) listOf('"', '\'').mapTo(this) { Host.Line(it, indent) }
}

/** The offset of the first character past the whitespace of the line of [text] starting at [lineStart]. */
internal fun textStart(text: String, lineStart: Int): Int = CharArrayUtil.shiftForward(text, lineStart, " \t")

/** [line] less as much of its leading whitespace as reaches [indent], each space or tab one column. */
private fun stripped(line: String, indent: Int): String {
    val caret = line.indexOf(CARET_TAG)
    val text = line.replace(CARET_TAG, "")
    val strip = textStart(text, 0).coerceAtMost(indent)
    val result = text.substring(strip)

    return if (caret < 0) result else {
        val at = (caret - strip).coerceAtLeast(0)
        result.substring(0, at) + CARET_TAG + result.substring(at)
    }
}

/** [text] with Elixir's escapes decoded, any [CARET_TAG] kept in place. */
private fun decodedEscapes(text: String): String {
    val caret = text.indexOf(CARET_TAG)
    if (caret < 0) return decoded(text)

    val before = text.substring(0, caret)
    val split = if ((before.length - before.trimEnd('\\').length) % 2 == 1) caret - 1 else caret

    return decoded(text.substring(0, split)) + CARET_TAG + decoded(text.substring(split).replaceFirst(CARET_TAG, ""))
}

/** [text] as the newest Elixir's `elixir_interpolation:unescape_string/2` decodes it. */
private fun decoded(text: String): String =
    when (val unescaped = unescapeString(text.toByteArray(), EscapeMap.DEFAULT, ElixirLanguageLevel.FALLBACK)) {
        is Unescaped.Text -> AtomName.text(unescaped.bytes) ?: error("Elixir reads $text as bytes that are not UTF-8")
        is Unescaped.Failed -> error("Elixir raises ${unescaped.kind} decoding $text")
    }

/**
 * [text] less as much leading whitespace as reaches [indent] after each newline, and at its start when it
 * [startsLine], and less each interpolation.
 */
internal fun unindented(text: String, indent: Int, startsLine: Boolean): String =
    text.split("\n").mapIndexed { i, line ->
        if (i > 0 || startsLine) stripped(line, indent) else line
    }.joinToString("\n").replace(INTERPOLATION, "")

/** Stands for the documentation's text in the source a [Host] writes around it. */
private const val MARK = "\u0000"
