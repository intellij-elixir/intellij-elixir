package org.elixir_lang.parser_definition

import com.intellij.psi.PsiElement
import com.intellij.psi.PsiErrorElement
import com.intellij.psi.PsiFile
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.psi.util.elementType
import org.elixir_lang.psi.ElixirMapArguments
import org.elixir_lang.psi.call.Call

/**
 * A map or struct with an entry still being typed, in a function `f` with a function `g` after it. Where its `}` is
 * there, the braces end at it with an error inside them, and `g` is a definition of the module.
 */
class HalfTypedMapTestCase : ParsingTestCase() {
    fun testAMapEndsAtItsOwnBraceWithTheErrorInIt() {
        val lost = KEPT.flatMap { it.closed() }.mapNotNull { source -> lost(source)?.let { "${source.name}: $it" } }

        assertEquals("", lost.joinToString("\n"))
    }

    /** What is wrong with [source]'s tree, or `null`. */
    private fun lost(source: Source): String? {
        val file = createPsiFile("a", source.text)
        val braces = PsiTreeUtil.findChildrenOfType(file, ElixirMapArguments::class.java)
            .find { it.textRange.startOffset == source.open }
            ?: return "no map starts at its `{`"

        return when {
            braces.textRange.endOffset != source.close + 1 -> "its braces are `${braces.text}`"
            PsiTreeUtil.findChildOfType(braces, PsiErrorElement::class.java) == null -> "no error in its braces"
            !definesG(file) -> "`g` is not in `M`"
            else -> null
        }
    }

    private fun definesG(file: PsiFile): Boolean {
        val g = PsiTreeUtil.findChildrenOfType(file, Call::class.java).find { it.text.startsWith("def g(") }

        return g != null && PsiTreeUtil.getParentOfType(g, Call::class.java)?.text?.startsWith("defmodule M") == true
    }

    /** Every tree with no `}`, or with a gap that is not read past, on a line of its own: its composites, each with its length. */
    fun testAnUnclosedMapParsesAsItDid() {
        val sources = listOf(
            (ROWS - INTERPOLATED).flatMap { it.open() },
            ROWS.filter { it !in KEPT }.flatMap { it.closed() },
            listOf(BARE_KEY.source(lines = true, closed = true)),
        ).flatten()
        val trees = sources.joinToString("") { "${it.name}\n${composites(createPsiFile("a", it.text))}\n" }

        assertSameLinesWithFile("$myFullDataPath/Unclosed.txt", trees)
    }

    private fun composites(element: PsiElement): String {
        val inside = element.children.joinToString("") { " " + composites(it) }

        return "(${element.elementType} ${element.textLength}$inside)"
    }

    fun testALoneCommaIsAnError() {
        myFile = createPsiFile("a", "%{,}\n")

        assertWithLocalError()
    }

    override fun getTestDataPath(): String = "${super.getTestDataPath()}/half_typed_map"

    /**
     * A map or struct as typed so far, in `f`'s body, or for a [head] in place of `f`. `⏎` ends a line where the
     * entries are on lines of their own and is nothing where they are not, `↵` ends a line or is a space, and `«}»` is
     * the `}` that an unclosed one lacks.
     */
    private class Row(private val template: String, private val head: Boolean = false) {
        fun open(): List<Source> = listOf(source(lines = false, closed = false), source(lines = true, closed = false))

        fun closed(): List<Source> =
            listOfNotNull(source(lines = false, closed = true), source(lines = true, closed = true).takeIf { this !== BARE_KEY })

        fun source(lines: Boolean, closed: Boolean): Source {
            val map = template.replace("⏎", if (lines) "\n" else "").replace("↵", if (lines) "\n" else " ")
            val marked = "defmodule M do\n" + (if (head) "  $map\n" else "  def f(s) do\n    $map\n  end\n") +
                "\n  def g(x), do: {:ok, %{x: x}}\nend\n"
            val close = marked.indexOf('«')
            val text = if (closed) marked.replace("«", "").replace("»", "") else marked.replace("«}»", "")

            return Source("$template ${if (closed) "closed" else "open"}, on ${if (lines) "several lines" else "one line"}", text, close)
        }
    }

    /** @property close where the map's `}` is, or would be */
    private class Source(val name: String, val text: String, val close: Int) {
        /** The `{` that the `}` at [close] closes. */
        val open: Int
            get() {
                var depth = 0

                return (close downTo 0).first { index ->
                    if (text[index] == '}') depth++ else if (text[index] == '{') depth--

                    depth == 0
                }
            }
    }

    private companion object {
        val BARE_KEY = Row("%S{⏎a: 1,↵b⏎«}»")
        val INTERPOLATED = Row("\"#{%S{⏎a: 1,↵b: ⏎«}»}\"")
        val OPEN_LIST = Row("def f(%S{⏎a: [⏎«}», y), do: y", head = true)

        val ROWS = listOf(
            Row("%S{⏎a: 1,↵b: ⏎«}»"),
            Row("%S{⏎b: ,↵c: 1⏎«}»"),
            Row("%__MODULE__{⏎a: 1,↵b: ⏎«}»"),
            Row("%S{⏎s |↵b: ⏎«}»"),
            Row("%{⏎a: 1,↵b: ⏎«}»"),
            Row("foo(%S{⏎a: ⏎«}»)"),
            Row("%S{⏎a: ⏎«}»"),
            BARE_KEY,
            Row("%S{⏎a: %T{⏎b: ⏎},↵c: 1⏎«}»"),
            Row("%S{⏎a: %T{⏎b: ⏎«}»,↵c: 1⏎}"),
            Row("%{⏎\"a\" => 1,↵\"b\" => ⏎«}»"),
            Row("x = %S{⏎a: 1,↵b: ⏎«}»\n    y = 2"),
            INTERPOLATED,
            Row("%S{⏎b: ,↵c: foo(1),↵d: 2⏎«}»"),
            Row("%S{⏎b: ,↵c: [1]⏎«}»"),
            Row("%S{⏎b: ,↵c: {1, 2}⏎«}»"),
            Row("%S{⏎b: ,↵c: %{x: 1},↵d: 2⏎«}»"),
            Row("%S{⏎b: ,↵c: \"a#{s}\"⏎«}»"),
            Row("%S{⏎b: ,↵c: fn -> 1 end⏎«}»"),
            Row("%{⏎\"a\" => ,↵\"b\" => 2⏎«}»"),
            Row("def f(%S{⏎a: 1,↵b: ⏎«}») do\n    :ok\n  end", head = true),
            Row("case s do\n      %S{⏎b: ⏎«}» -> 1\n      %S{c: 2} -> 3\n    end"),
            Row("%S{⏎a: 1,↵b: ,↵c: 3⏎«}»"),
            Row("%S{⏎s |↵a: 1,↵b: ,↵c: 3⏎«}»"),
            Row("%S{⏎a: 1,↵,↵c: 3⏎«}»"),
            Row("%S{⏎,↵a: 1⏎«}»"),
            Row("%{⏎\"a\" => 1,↵,↵\"b\" => 2⏎«}»"),
            Row("%S{⏎s |↵a: 1,↵,↵c: 3⏎«}»"),
            Row("%{⏎A.B.t() => ⏎«}»"),
            Row("%S{⏎A.B.f(s) |↵b: ⏎«}»"),
            Row("%S{⏎b: ,↵c: ⏎«}»"),
            Row("%S{⏎a: 1,↵b: ,↵c: ,↵d: 2⏎«}»"),
            Row("%S{⏎a: 1↵b: %T{x: 1}⏎«}»"),
            Row("%S{⏎b↵a: %T{x: 1}⏎«}»"),
            Row("Enum.map(s, fn %{⏎b↵a: %{x: 1}⏎«}» -> 1 end)"),
            OPEN_LIST,
        )

        /** The rows whose map is kept: [OPEN_LIST]'s value has a bracket open. */
        val KEPT = ROWS - OPEN_LIST
    }
}
