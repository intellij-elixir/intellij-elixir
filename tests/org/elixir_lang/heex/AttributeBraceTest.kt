package org.elixir_lang.heex

import com.intellij.psi.PsiDocumentManager
import com.intellij.psi.impl.source.tree.injected.InjectedLanguageEditorUtil
import org.elixir_lang.code_insight.completion.chooseItem
import org.elixir_lang.code_insight.enter.textWithCarets
import org.elixir_lang.code_insight.enter.typeCommitted
import org.elixir_lang.heex.reference.HeexHostTestCase
import org.elixir_lang.heex.reference.heexHeredocModuleText
import org.elixir_lang.injection.markdown.assertNoProblems

/** A `{` typed after an attribute's `=` in HEEx, over the quotes the editor or the user wrote. */
class AttributeBraceTest : HeexHostTestCase() {
    /** A file holding a body, which [linePrefix] stands before on its line. */
    private class Host(val name: String, val linePrefix: String, private val text: (String) -> String) {
        fun file(body: String): String = text(body)
    }

    private val heex = Host("page.html.heex", "  ") { "<div>\n  $it\n</div>\n" }

    /** A `.heex` file, a `~H` heredoc and a one-line `~H(...)`. */
    private val hosts = listOf(
        heex,
        Host("heredoc.ex", "    ", ::heexHeredocModuleText),
        Host("line.ex", "    ~H(") { "defmodule M do\n  def r(assigns) do\n    ~H($it)\n  end\nend\n" },
    )

    fun testBraceAfterEquals() {
        val typed = listOf(
            "<.link phx-click={JS.",
            "<.link navigate={~p\"/",
            "<div class={@x",
            "<div :if={@x",
            "<div class={[\"a\", @b]}>",
            "<div class={@x} id={@y}>",
            "<.button {@rest}",
        )

        assertLines(typed.flatMap { text -> hosts.map { Row(it, "<caret>", text) { type(text) } } })
    }

    fun testBraceAfterAnAcceptedAttribute() {
        val rows = hosts.flatMap { host ->
            listOf(
                Row(host, "<caret>", "<a href={~p\"/") {
                    type("<a hr")
                    accept("href")
                    type("{~p\"/")
                },
                Row(host, "<caret>", "<div class={@x") {
                    type("<div cla")
                    accept("class")
                    type("{@x")
                },
            )
        }

        assertLines(rows)
    }

    /** Each caret has its own quotes. */
    fun testBraceAfterEqualsAtTwoCarets() {
        for (host in hosts.take(2)) {
            myFixture.configureByText("two_${host.name}", host.file("<caret>\n<caret>"))
            type("<div class={@x")
            val lines = caretLines().map { it.substringBefore('▮').trim() }

            assertEquals(host.name, List(2) { "<div class={@x" }, lines)
        }
    }

    fun testQuotesTheUserTypedStay() {
        val rows = mutableListOf<Row>()
        for (text in listOf("<div class=\"a", "<div x-data=\"{open")) {
            rows.add(Row(heex, "<caret>", text) { type(text) })
        }
        rows.add(Row(heex, "<div class=<caret>>", "<div class=\"{@x") { type("\"{@x") })
        for (host in hosts) {
            rows.add(Row(host, "<div class=\"<caret>\" id=\"\">", "<div class=\"{@x") { type("{@x") })
            rows.add(Row(host, "<div class=\"\" id<caret>>", "<div class=\"{@x") {
                type("=")
                val editor = InjectedLanguageEditorUtil.getTopLevelEditor(myFixture.editor)
                editor.caretModel.moveToOffset(editor.document.text.indexOf("class=\"") + "class=\"".length)
                type("{@x")
            })
        }

        assertLines(rows)
    }

    fun testQuotesStayWithoutABrace() {
        assertLines(
            listOf(
                Row(heex, "<caret>", "<div id=\"a", "\"") { type("<div id=a") },
                Row(heex, "<caret>", "<div class=\"a", "\"") {
                    type("<div cla")
                    accept("class")
                    type("a")
                },
            )
        )
    }

    fun testOtherTemplates() {
        assertLines(
            listOf("page.html.eex", "page.html").map { name ->
                Row(Host(name, "  ") { "<div>\n  $it\n</div>\n" }, "<caret>", "<div class=\"{@x", "\"") { type("<div class={@x") }
            }
        )
    }

    /** An attribute after a `{}` value is read as one, so the quotes typed after it pair. */
    fun testQuotesAfterBraces() {
        assertLines(listOf(Row(heex, "<caret>", "<div id={@id} class=\"a b\">", "</div>") { type("<div id={@id} class=\"a b\">") }))
    }

    /** After [act] in [host], the caret's line up to the caret is [expected], and what follows starts with [after]. */
    private class Row(
        val host: Host,
        val body: String,
        val expected: String,
        val after: String = "",
        val act: () -> Unit,
    )

    private fun assertLines(rows: List<Row>) = assertNoProblems {
        rows.forEachIndexed { index, row ->
            myFixture.configureByText("$index${row.host.name}", row.host.file(row.body))
            row.act()
            val expected = "${row.host.linePrefix}${row.expected}▮${row.after}"
            val actual = caretLines().single()
            if (!actual.startsWith(expected)) add("${row.host.name}: expected <$expected> but was <$actual>")
        }
    }

    private fun type(text: String) = myFixture.typeCommitted(text)

    private fun accept(name: String) {
        PsiDocumentManager.getInstance(project).commitAllDocuments()
        myFixture.chooseItem(null, name)
        val line = caretLines().single()
        assertTrue(line, "$name=\"▮" in line)
    }

    /** The lines of the host document that hold a caret, `▮`. */
    private fun caretLines(): List<String> = myFixture.textWithCarets().lines().filter { '▮' in it }
}
