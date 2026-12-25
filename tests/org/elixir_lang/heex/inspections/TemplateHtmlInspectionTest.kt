package org.elixir_lang.heex.inspections

import com.intellij.codeInspection.LocalInspectionEP
import com.intellij.lang.annotation.HighlightSeverity
import com.intellij.lang.injection.InjectedLanguageManager
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.psi.xml.XmlTag
import org.elixir_lang.PlatformTestCase
import org.elixir_lang.declaration.enableHtmlInjection
import org.elixir_lang.file.elixirWritesAttributesOf
import org.elixir_lang.injection.ElixirSigilInjector
import org.elixir_lang.injection.buildInjectedFragments
import kotlin.system.measureTimeMillis

/** What a template's HTML is reported to be missing, against what Elixir writes into it. */
class TemplateHtmlInspectionTest : PlatformTestCase() {
    override fun setUp() {
        super.setUp()
        enableHtmlInjection(testRootDisposable)
        InjectedLanguageManager.getInstance(project).registerMultiHostInjector(ElixirSigilInjector(), testRootDisposable)
        val tools = LocalInspectionEP.LOCAL_INSPECTION.extensionList
            .filter { it.enabledByDefault && it.language in setOf("HTML", "XML") }
            .map { it.instantiateTool() }
        myFixture.enableInspections(*tools.toTypedArray())
    }

    fun testHeadThatElixirWritesInto() = assertReported(
        TITLE, expected = false,
        heads(
            "heex", "<.live_title>{@t}</.live_title>", "<Layouts.head />", "{render_slot(@inner_block)}", LIVE_TITLE_TAG, IF_META,
        ) + heads("eex", LIVE_TITLE_TAG, IF_META) + heads("leex", LIVE_TITLE_TAG, IF_META)
    )

    fun testHeadWithoutATitle() = assertReported(
        TITLE, expected = true,
        listOf("heex", "eex", "leex").flatMap {
            heads(it, "<meta charset=\"utf-8\">", "<%# comment %>", "<% x = 1 %>", "<script>var a = {b: 1};</script>")
        } + heads("heex", "<%!-- comment --%>", "<meta content={@a}>", "<div><.live_title>x</.live_title></div>") +
            listOf("eex", "leex").map { it to page("<html lang=\"en\">", "<meta charset=\"utf-8\">").replace("<head>", "<head <%= @attrs %>>") }
    )

    fun testAttributesFromAnExpression() = assertReported(
        MISSING, expected = false,
        listOf(
            "<img src=\"a.png\" {@rest}>", "<img {@rest}>", "<area {@rest}>", "<input type=\"image\" src=\"a.png\" {@rest}>",
            "<optgroup {@rest}></optgroup>", page("<html {@attrs}>", "<title>x</title>"),
        ).map { "heex" to it } + listOf("eex", "leex").flatMap { extension ->
            listOf(
                "<img src=\"a.png\" <%= @rest %>>", "<img <%= @rest %> src=\"a.png\">", "<img src=\"a.png\"<%= @rest %>>",
                "<img src=\"a.png\" class=<%= @c %> <%= @rest %>>", "<img src=\"a.png\" <%= if @a do %>class=\"b\"<% end %>>",
                "<img src=\"a.png\" <%# c %><%= @rest %>class=\"b\">", "<img src=\"a.png\" <%= @a %><%= @rest %>>",
                "<optgroup <%= @rest %>></optgroup>", page("<html <%= @attrs %>>", "<title>x</title>"),
                "<img src=<%= @src %> alt=\"x\">",
            ).map { extension to it }
        }
    )

    fun testMissingAttributes() = assertReported(
        MISSING, expected = true,
        listOf(
            "heex" to "<img src=\"a.png\">", "heex" to "<img src=\"a.png\" class={@c}>", "heex" to "<optgroup></optgroup>",
            "heex" to page("<html>", "<title>x</title>"),
        ) + listOf("eex", "leex").flatMap { extension ->
            listOf(
                "<img src=\"a.png\">", "<img src=\"a.png\" class=<%= @c %>>", "<img src=\"a.png\" class= <%= @c %>>",
                "<img src=\"a.png\" class=\"<%= @c %>\">", "<img src=\"a.png\" data-<%= @k %>=\"v\">", "<img src=\"a.png\" <% x = 1 %>>",
                "<img src=\"a.png\" <%# c %>>", "<optgroup><%= @options %></optgroup>",
                "<img src=\"a.png\" class=a<%= @c %>>", "<img src=\"a.png\" class=<%= @a %><%= @b %>>",
                "<img src=\"a.png\" <% x = 1 %>class=\"b\">", "<img src=\"a.png\" <%# c %>class=\"b\">",
            ).map { extension to it }
        }
    )

    fun testAskingEveryTagOfALongTemplateIsQuick() {
        myFixture.configureByText("long.html.heex", "<div>\n" + "<p>{@a}</p>\n<img {@rest}>\n".repeat(10_000) + "</div>\n")
        val html = myFixture.file.viewProvider.allFiles.single { it.language.id == "HTML" }
        val tags = PsiTreeUtil.findChildrenOfType(html, XmlTag::class.java).filter { it.name == "img" }
        assertEquals(10_000, tags.size)

        val millis = measureTimeMillis { assertTrue(tags.all { elixirWritesAttributesOf(it) }) }

        assertTrue("asking ${tags.size} tags took $millis ms", millis < 2_000)
    }

    fun testAttributesInASigil() {
        assertReported(MISSING, expected = false, sigils("H", "<img src=\"a.png\" {@rest}>", "<optgroup {@rest}></optgroup>") + sigils("L", "<img src=\"a.png\" <%= @rest %>>"))
        assertReported(MISSING, expected = true, sigils("H", "<img src=\"a.png\">", "<optgroup></optgroup>") + sigils("L", "<img src=\"a.png\">"))
    }

    fun testSelfClosedTagInHeex() = assertReported(
        EMPTY_TAG, expected = false,
        listOf("<div />", "<span class={@c} />", "<textarea />", "<div {@rest} />").map { "heex" to it }
    )

    fun testSelfClosedTagInEex() = assertReported(EMPTY_TAG, expected = true, listOf("eex" to "<div />", "leex" to "<div />"))

    private fun sigils(name: String, vararg tags: String) = tags.flatMap {
        listOf("ex" to "defmodule A do\n  def r(assigns), do: ~$name|$it|\nend\n", "ex" to "defmodule A do\n  def r(assigns) do\n    ~$name\"\"\"\n    $it\n    \"\"\"\n  end\nend\n")
    }

    private fun heads(extension: String, vararg heads: String) = heads.map { extension to page("<html lang=\"en\">", it) }

    private fun page(html: String, head: String) = "<!DOCTYPE html>\n$html\n<head>\n$head\n</head>\n<body>\n</body>\n</html>\n"

    private fun assertReported(problem: Regex, expected: Boolean, templates: List<Pair<String, String>>) {
        val wrong = templates.mapIndexedNotNull { index, (extension, text) ->
            myFixture.configureByText(if (extension == "ex") "t$index.ex" else "t$index.html.$extension", text)
            myFixture.buildInjectedFragments()
            val shown = myFixture.doHighlighting().filter { it.severity >= HighlightSeverity.WEAK_WARNING }.mapNotNull { it.description }
            if (shown.any(problem::containsMatchIn) == expected) null else "$extension: ${text.trim()}\n  shows $shown"
        }

        assertTrue("Expected ${if (expected) "a" else "no"} problem like '$problem':\n${wrong.joinToString("\n")}", wrong.isEmpty())
    }
}

private const val LIVE_TITLE_TAG = "<%= live_title_tag @t %>"
private const val IF_META = "<%= if @a do %><meta charset=\"utf-8\"><% end %>"
private val TITLE = Regex("Missing required 'title' element")
private val MISSING = Regex("Missing required '(alt|lang)' attribute|doesn't have required attribute")
private val EMPTY_TAG = Regex("Empty tag doesn't work in some browsers")
