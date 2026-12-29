package org.elixir_lang.injection

import com.intellij.codeInsight.daemon.impl.HighlightInfo
import com.intellij.codeInspection.LocalInspectionEP
import com.intellij.lang.annotation.HighlightSeverity
import com.intellij.lang.injection.InjectedLanguageManager
import com.intellij.openapi.actionSystem.IdeActions
import com.intellij.psi.PsiDocumentManager
import org.elixir_lang.PlatformTestCase

/** A quick fix inside a sigil or documentation writes its change, and one Undo takes it back. */
class SigilQuickFixTest : PlatformTestCase() {
    private var files = 0

    override fun setUp() {
        super.setUp()
        InjectedLanguageManager.getInstance(project).registerMultiHostInjector(ElixirSigilInjector(), testRootDisposable)
    }

    fun testARegexFix() {
        enableInspections("RegExp")

        assertRows(
            listOf(
                Fix("Remove redundant escape", "x = ~r/foo\\-bar/\n", "x = ~r/foo-bar/\n"),
                Fix("Replace with '\\/'", "x = ~r/foo[\\/]bar/\n", "x = ~r/foo\\/bar/\n"),
                Fix("Replace with '\\\"'", "x = ~r\"foo[\\\"]bar\"\n", "x = ~r\"foo\\\"bar\"\n"),
                Fix("Replace with '\\>'", "x = ~r<a[\\>]b>\n", "x = ~r<a\\>b>\n"),
                Fix("Remove redundant escape", "x = ~r{a\\-b\\}c}\n", "x = ~r{a-b\\}c}\n"),
                Fix("Replace with '#'", "x = ~r/foo[#]{2}bar/\n", "x = ~r/foo\\#{2}bar/\n"),
                Fix("Replace with ' {2}'", "x = ~r/foo  bar/\n", "x = ~r/foo {2}bar/\n"),
            )
        ) { assertFixes(it) }
    }

    fun testARegexFixInAHeredoc() {
        enableInspections("RegExp")
        val shapes = listOf(
            Triple("", listOf("foo\\-bar", "  baz\\-q"), "\"\"\""),
            Triple("x", listOf("foo\\-bar", "  baz\\-q"), "\"\"\"x"),
            Triple("", listOf("foo\\-bar", "", "  baz\\-q"), "\"\"\" with a blank line"),
        )
        val rows = shapes.flatMap { (opening, lines, name) ->
            val before = heredoc("r", lines, opening)
            listOf(
                Fix("Remove redundant escape", before, heredoc("r", lines.replacing("foo\\-bar", "foo-bar"), opening), "o\\-bar", name),
                Fix("Remove redundant escape", before, heredoc("r", lines.replacing("  baz\\-q", "  baz-q"), opening), "z\\-q", name),
                Fix("Replace with ' {2}'", before, heredoc("r", lines.replacing("  baz\\-q", " {2}baz\\-q"), opening), "  baz", name),
            )
        }

        assertRows(rows) { assertFixes(it) }
    }

    /** The platform's fixes for its errors, which it still shows beside an interpolation, write no placeholder. */
    fun testAFixBesideAnInterpolation() {
        assertRows(
            listOf(
                Fix("Swap '3' and '2'", "x = ~r/#{x}a{3,2}/\n", "x = ~r/#{x}a{2,3}/\n"),
                Fix("Swap 'z' and 'a'", "x = ~r/[z-a]#{x}/\n", "x = ~r/[a-z]#{x}/\n"),
                Fix("Swap '3' and '2'", heredoc("r", listOf("a{3,2}", "#{x}")), heredoc("r", listOf("a{2,3}", "#{x}"))),
            )
        ) { assertFixes(it) }
    }

    fun testNoWarningOnANeededClass() {
        enableInspections("RegExp")
        val needed = listOf(
            "x = ~r(foo[\\)]bar)\n",
            "x = ~r|a[\\|]b|\n",
            "x = ~r/a[#]b/x\n",
            heredoc("r", listOf("a[#]b"), "", "x"),
            "x = ~r/a[#]{2}b/x\n",
            "x = ~r{foo[\\}]bar}\n",
            "x = ~r/a[}]b/\n",
        )
        val guards = listOf(
            "~r/a[#]b/", "~r/a[\\#]b/x", "~r/foo[\\/]bar/", "~r\"foo[\\\"]bar\"", "~r'foo[\\']bar'", "~r<a[\\>]b>", "~r/a[\\.]b/",
            "~r/a[\\)]b/", "~r/a[b]c/", "~r/a[\\^]c/", "~r/a[\\\\]c/",
        ).map { "x = $it\n" }

        assertRows(needed.map { it to false } + guards.map { it to true }) { (source, warns) ->
            open(source)
            val simplifiable = warnings().filter { "can be simplified" in it }

            assertEquals("can be simplified: $simplifiable", warns, simplifiable.isNotEmpty())
        }
    }

    fun testAnEscapedHashIsNotRedundant() {
        enableInspections("RegExp")

        assertRows(
            listOf("x = ~r/a\\#{2}/\n", "x = ~r/a\\#b/\n", heredoc("r", listOf("a\\#{2}")), heredoc("r", listOf("a\\#b")))
        ) {
            open(it)
            assertEmpty(warnings())
        }

        open("x = ~r/a\\-b/\n")
        assertNotEmpty(warnings())
    }

    fun testRemoveAnAttributeWhoseValueIsCode() {
        enableInspections("HTML", "XML")
        val rows = listOf(
            Template(
                heredoc("H", listOf("<div id=\"1\" other={@foo} foo=\"b\"></div>")),
                removed = heredoc("H", listOf("<div id=\"1\"  foo=\"b\"></div>")),
                untagged = emptied("H"),
            ),
            Template(
                heredoc("H", listOf("<div :type={MyComponent} id=\"1\" other={@foo}>", "  {@foo}", "</div>")),
                removed = heredoc("H", listOf("<div :type={MyComponent} id=\"1\" >", "  {@foo}", "</div>")),
                untagged = emptied("H", "  {@foo}"),
            ),
            Template(
                heredoc("H", listOf("<div other=\"a\">", "  b", "</div>")),
                removed = heredoc("H", listOf("<div >", "  b", "</div>")),
                untagged = emptied("H", "  b"),
            ),
            Template(
                heredoc("H", listOf("<div other={@foo}>", "  <p foo={%{a: 1}} class={@b}>a</p>", "</div>")),
                removed = heredoc("H", listOf("<div >", "  <p foo={%{a: 1}} class={@b}>a</p>", "</div>")),
                untagged = emptied("H", "  <p foo={%{a: 1}} class={@b}>a</p>"),
            ),
            Template(
                heredoc("H", listOf("<div other={\"é\"}>", "", "  é<%= @a %>", "</div>")),
                removed = heredoc("H", listOf("<div >", "", "  é<%= @a %>", "</div>")),
                untagged = emptied("H", "", "  é<%= @a %>"),
            ),
            Template(
                heredoc("L", listOf("<div other=\"<%= @foo %>\" id=\"1\">", "  <%= @b %>", "</div>")),
                removed = heredoc("L", listOf("<div  id=\"1\">", "  <%= @b %>", "</div>")),
                untagged = emptied("L", "  <%= @b %>"),
            ),
            Template(
                "x = ~H|<div other={@foo} id=\"1\"></div>|\n",
                removed = "x = ~H|<div  id=\"1\"></div>|\n",
                untagged = "x = ~H||\n",
            ),
            Template(
                "x = ~H\"<div other={@foo} id='1'></div>\"\n",
                removed = "x = ~H\"<div  id='1'></div>\"\n",
                untagged = "x = ~H\"\"\n",
            ),
            Template(
                "x = ~E|<div other=\"<%= @foo %>\" id=\"1\"></div>|\n",
                removed = "x = ~E|<div  id=\"1\"></div>|\n",
                untagged = "x = ~E||\n",
            ),
            Template(
                "x = ~L|<div <%= @a %> other=\"<%= @foo %>\" id=\"1\"></div>|\n",
                removed = "x = ~L|<div <%= @a %>  id=\"1\"></div>|\n",
                untagged = "x = ~L||\n",
            ),
        )

        assertRows(rows.flatMap { row ->
            listOf(
                Fix("Remove attribute other", row.before, row.removed, "other"),
                Fix(REMOVE_TAG, row.before, row.untagged, "div"),
            )
        }) { assertFixes(it) }
    }

    fun testHtmlFixes() {
        enableInspections("HTML", "XML")
        val rows = listOf(
            Triple("x = ~H|<img src=\"a\">|\n", "x = ~H|<img src=\"a\" alt=\"\">|\n", "x = ~H||\n"),
            Triple("x = ~H|<img src={@a}>|\n", "x = ~H|<img src={@a} alt=\"\">|\n", "x = ~H||\n"),
            Triple(
                heredoc("H", listOf("    <img src=\"a\">")),
                heredoc("H", listOf("    <img src=\"a\" alt=\"\">")),
                heredoc("H", listOf("    ")),
            ),
        )

        assertRows(rows.flatMap { (before, alted, untagged) ->
            listOf(
                Fix("Insert required attribute 'alt'", before, alted, "img"),
                Fix(REMOVE_TAG, before, untagged, "img"),
            )
        }) { assertFixes(it) }
    }

    fun testDocumentationFixes() {
        enableInspections("Markdown")

        assertRows(
            listOf(
                Fix(
                    "Fix list item numbering",
                    doc("1. a", "3. b", "", "```elixir", "x = 1", "```"),
                    doc("1. a", "2. b", "", "```elixir", "x = 1", "```"),
                    "3.",
                ),
                Fix(
                    "Reformat table",
                    doc("| a | bb |", "|---|----|", "| ccc | d |"),
                    doc("| a   | bb |", "|-----|----|", "| ccc | d  |"),
                    "ccc",
                ),
                Fix("Replace with: my%20file.md", doc("[a](my file.md)"), doc("[a](my%20file.md)"), "my "),
                Fix(
                    "Replace with: my%20file.md",
                    "defmodule A do\n  @doc \"[a](my file.md)\"\n  def a, do: 1\nend\n",
                    "defmodule A do\n  @doc \"[a](my%20file.md)\"\n  def a, do: 1\nend\n",
                    "my ",
                ),
                Fix(
                    "Replace with: my%20file.md",
                    "defmodule A do\n  @doc \"[a](my file.md) \\\"q\\\"\"\n  def a, do: 1\nend\n",
                    "defmodule A do\n  @doc \"[a](my%20file.md) \\\"q\\\"\"\n  def a, do: 1\nend\n",
                    "my ",
                ),
            )
        ) { assertFixes(it) }
    }

    private data class Fix(
        val name: String,
        val before: String,
        val after: String,
        /** The caret goes one character into this text; with none, on each warning in turn. */
        val at: String? = null,
        val shape: String? = null,
    ) {
        override fun toString(): String = "$name on ${shape ?: before.trimEnd()}"
    }

    private class Template(val before: String, val removed: String, val untagged: String)

    private companion object {
        const val REMOVE_TAG = "Remove tag (preserves children)"
    }

    private fun assertFixes(fix: Fix) {
        open(fix.before)
        val highlights = myFixture.doHighlighting()
        val offsets = fix.at?.let { listOf(fix.before.indexOf(it) + 1) } ?: highlights.map { it.startOffset }

        val action = offsets.firstNotNullOfOrNull { offset ->
            myFixture.editor.caretModel.moveToOffset(offset)
            myFixture.filterAvailableIntentions(fix.name).firstOrNull { it.text == fix.name }
        }
        if (action == null) {
            val offered = offsets.flatMap { offset ->
                myFixture.editor.caretModel.moveToOffset(offset)
                myFixture.availableIntentions.map { it.text }
            }.distinct()
            fail("no such fix; offered $offered, highlighted ${describe(highlights)}")
        }
        myFixture.launchAction(action!!)
        PsiDocumentManager.getInstance(project).commitAllDocuments()

        assertEquals(fix.after, myFixture.editor.document.text)
        assertEquals("the syntax tree", fix.after, myFixture.file.node.text)

        myFixture.performEditorAction(IdeActions.ACTION_UNDO)
        PsiDocumentManager.getInstance(project).commitAllDocuments()

        assertEquals("one Undo", fix.before, myFixture.editor.document.text)
    }

    private fun heredoc(sigil: String, lines: List<String>, opening: String = "", modifiers: String = ""): String {
        val body = lines.joinToString("") { if (it.isEmpty()) "\n" else "  $it\n" }

        return "def f do\n  ~$sigil\"\"\"$opening\n$body  \"\"\"$modifiers\nend\n"
    }

    /** A heredoc whose first line the fix left with the closing indent alone, over [rest]. */
    private fun emptied(sigil: String, vararg rest: String): String =
        heredoc(sigil, listOf("") + rest).replaceFirst("\"\"\"\n\n", "\"\"\"\n  \n")

    private fun doc(vararg lines: String): String {
        val body = lines.joinToString("") { if (it.isEmpty()) "\n" else "  $it\n" }

        return "defmodule A do\n  @doc \"\"\"\n$body  \"\"\"\n  def a, do: 1\nend\n"
    }

    private fun List<String>.replacing(old: String, new: String): List<String> = map { if (it == old) new else it }

    private fun open(source: String) {
        myFixture.configureByText("f${files++}.ex", source)
    }

    private fun warnings(): List<String> = myFixture.doHighlighting()
        .filter { it.severity >= HighlightSeverity.WEAK_WARNING }
        .map { it.description.orEmpty() }

    private fun describe(highlights: List<HighlightInfo>) = highlights.mapNotNull { it.description }

    private fun enableInspections(vararg languages: String) {
        val tools = LocalInspectionEP.LOCAL_INSPECTION.extensionList
            .filter { it.enabledByDefault && it.language in languages }
            .map { it.instantiateTool() }
        myFixture.enableInspections(*tools.toTypedArray())
    }

    private fun <T> assertRows(rows: List<T>, check: (T) -> Unit) {
        val failures = rows.mapNotNull { row ->
            runCatching { check(row) }.exceptionOrNull()?.let { "$row: ${it.javaClass.simpleName}: ${it.message}" }
        }

        assertTrue("${failures.size} of ${rows.size} rows:\n${failures.joinToString("\n")}", failures.isEmpty())
    }
}
