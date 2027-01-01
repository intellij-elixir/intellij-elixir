package org.elixir_lang.heex

import com.intellij.openapi.actionSystem.IdeActions
import com.intellij.openapi.editor.colors.EditorColorsManager
import com.intellij.openapi.editor.highlighter.EditorHighlighter
import com.intellij.openapi.editor.highlighter.EditorHighlighterFactory
import com.intellij.openapi.editor.highlighter.HighlighterClient
import com.intellij.openapi.editor.impl.DocumentImpl
import com.intellij.openapi.ide.CopyPasteManager
import com.intellij.testFramework.LexerTestCase
import org.elixir_lang.ElixirSyntaxHighlighter
import org.elixir_lang.PlatformTestCase
import org.elixir_lang.declaration.DistinctKeyScheme

/**
 * Golden test for [TemplateHighlighter] and the [org.elixir_lang.heex.html.HeexHTMLFileHighlighter]
 * it delegates to. Dumps the highlighter's token stream via the same
 * `LexerTestCase.printTokens(HighlighterIterator)` used for the plugin's other highlighter goldens,
 * covering the HTML layer, the Elixir layer, and a masked component tag.
 *
 * Uses `myFixture.editor.highlighter` rather than constructing a `TemplateHighlighter` directly -
 * `heex/file/Type.kt`'s `init` block registers it via `FileTypeEditorHighlighterProviders`, so a
 * `.html.heex` fixture's own editor already carries the real one, correctly bound to a `Document`
 * (`LexerTestCase.printTokens(HighlighterIterator)` needs `iterator.getDocument()` non-null, which a
 * bare `highlighter.setText(text)` does not provide).
 */
class HeexHighlighterTest : PlatformTestCase() {
    private fun printTokens(text: String): String {
        myFixture.configureByText("test.html.heex", text)
        return LexerTestCase.printTokens(myFixture.editor.highlighter.createIterator(0))
    }

    fun testHtmlLayer() {
        assertSameLines(
            """
            XML_START_TAG_START ('<')
            XML_TAG_NAME ('div')
            XML_TAG_END ('>')
            XML_DATA_CHARACTERS ('hi')
            XML_END_TAG_START ('</')
            XML_TAG_NAME ('div')
            XML_TAG_END ('>')

            """.trimIndent(),
            printTokens("<div>hi</div>")
        )
    }

    fun testElixirLayer() {
        val tokens = printTokens("<%= @x %>")
        // The Elixir layer highlights the expression body as real Elixir tokens (identifier, @,
        // whitespace), not as opaque HEEx Data - this is the point of TemplateHighlighter's second
        // registered layer.
        assertTrue(tokens.contains("identifier ('x')"))
        assertTrue(tokens.contains("@ ('@')"))
    }

    fun testComponentTag() {
        // The highlighter reports the unmasked name ('.button', not 'Cbutton'); only the token
        // boundaries depend on the masking underneath.
        assertSameLines(
            """
            XML_START_TAG_START ('<')
            XML_TAG_NAME ('.button')
            XML_TAG_END ('>')
            XML_DATA_CHARACTERS ('Click')
            XML_END_TAG_START ('</')
            XML_TAG_NAME ('.button')
            XML_TAG_END ('>')

            """.trimIndent(),
            printTokens("<.button>Click</.button>")
        )
    }

    /** By the name's shape, so a component not found has it too; what colour it is, the scheme says. */
    fun testKeysOfComponentsAndSlots() {
        val markup = "<.button id=\"a\"><:col x=\"b\">c</:col></.button><Layouts.app></Layouts.app><div><.nope /></div><Nope />"
        val component = ElixirSyntaxHighlighter.HEEX_COMPONENT
        val slot = ElixirSyntaxHighlighter.HEEX_SLOT
        val scheme = DistinctKeyScheme(testRootDisposable)

        for ((file, text) in listOf("page.html.heex" to markup, "page.ex" to "defmodule Page do\n  def page(assigns), do: ~H\"\"\"\n  $markup\n  \"\"\"\nend\n")) {
            myFixture.configureByText(file, text)

            assertEquals(
                file,
                listOf(".button" to component, ":col" to slot, ":col" to slot, ".button" to component, "Layouts.app" to component, "Layouts.app" to component, ".nope" to component),
                myFixture.doHighlighting().sortedBy { it.startOffset }
                    .mapNotNull { info -> scheme.keys(info.forcedTextAttributes).singleOrNull { it == component || it == slot }?.let { info.text to it } },
            )
        }
    }

    fun testAttributeAfterBraces() {
        val rows = listOf(
            "<div id={@id} class=\"flex gap-2\">",
            "<div :if={@a} class=\"flex gap-2\">",
            "<div id={@id} class='flex gap-2'>",
            "<div id=<%= @id %> class=\"flex gap-2\">",
        )

        val failures = rows.mapNotNull { row ->
            val tokens = printTokens(row)
            val missing = listOf("XML_NAME ('class')", "XML_ATTRIBUTE_VALUE_TOKEN ('flex gap-2')")
                .filterNot { it in tokens }
            if (missing.isEmpty() && tokens.trimEnd().endsWith("XML_TAG_END ('>')")) null else "$row:\n$tokens"
        } + listOfNotNull(
            printTokens("<input id={@id} disabled>").takeUnless { "XML_NAME ('disabled')" in it }
        )

        assertEmpty(failures.joinToString("\n"), failures)
    }

    fun testTagEndAfterBraces() {
        val rows = listOf(
            "<div class={@x}/>" to "XML_EMPTY_ELEMENT_END ('/>')",
            "<.icon name={@x} />" to "XML_EMPTY_ELEMENT_END ('/>')",
            "<div class={@x}>" to "XML_TAG_END ('>')",
        )

        val failures = rows.mapNotNull { (row, last) ->
            val tokens = printTokens(row)
            if (tokens.trimEnd().endsWith(last)) null else "$row:\n$tokens"
        }

        assertEmpty(failures.joinToString("\n"), failures)
    }

    private val page = """
        <%!-- top --%>
        <div id={@id} class="flex gap-2" :if={%{a: 1}}>
          <%= if @a do %>
            <.button kind="x" on={fn -> {1, 2} end}>Go {@name}</.button>
          <% else %>
            text <b>bold</b> <br/>
          <% end %>
          <!-- note {x} -->
          <Foo.bar :let={y} a='q'>{y}</Foo.bar>
        </div>
        <style>.a { color: red; }</style>
        <script>let a = {b: 1};</script>

    """.trimIndent()

    /** After any edit the colours are those of the same text opened afresh. */
    fun testColoursAfterAnEdit() {
        val typed = listOf(
            "<%!-- c --%>", "<!-- c -->", "{f(%{a: 1})}", "<% x %>", "<%x%>", "<%\nx %>", "<%= x %>", " class=\"a b\"",
            "<Foo.link a={1}>", "</Foo.link>", "</b{@a}>", "<style>a{b:c}</style>", "<script>let a = {b: 1}</script>",
        )
        val failures = mutableListOf<String>()

        for (extension in listOf("html.heex", "html.eex")) for (text in typed) {
            for (place in listOf("text ", "<b", "Go ", "<% else %>\n    ", "bar>\n")) {
                myFixture.configureByText("page.$extension", page)
                myFixture.editor.caretModel.moveToOffset(page.indexOf(place) + place.length)

                fun check(edit: String) {
                    val live = tokens(myFixture.editor.highlighter)
                    val fresh = EditorHighlighterFactory.getInstance()
                        .createEditorHighlighter(project, myFixture.file.virtualFile)
                        .also { it.setText(myFixture.editor.document.immutableCharSequence) }
                    if (live != tokens(fresh)) failures += "$extension: $edit `$text` after `$place`"
                }

                for (char in text) {
                    myFixture.type(char)
                    check("typing `$char` of")
                }
                repeat(text.length) {
                    myFixture.type('\b')
                    check("deleting")
                }
                CopyPasteManager.copyTextToClipboard(text)
                myFixture.performEditorAction(IdeActions.ACTION_EDITOR_PASTE)
                check("pasting")
                myFixture.performEditorAction(IdeActions.ACTION_UNDO)
                check("undoing the paste of")
            }
        }

        assertEmpty(failures.joinToString("\n"), failures)
    }

    private fun tokens(highlighter: EditorHighlighter): List<String> {
        val iterator = highlighter.createIterator(0)
        return buildList {
            while (!iterator.atEnd()) {
                add("${iterator.start}-${iterator.end} ${iterator.tokenType} ${iterator.textAttributesKeys.toList()}")
                iterator.advance()
            }
        }
    }

    /** Typing in one place reads none of the page after it again. */
    fun testTypingColoursNothingFarAway() {
        val file = myFixture.addFileToProject("page.html.heex", "").virtualFile
        val highlighter = object : TemplateHighlighter(project, file, EditorColorsManager.getInstance().globalScheme) {
            // The highlighter leaves its lexer at the token it stopped reading at.
            fun readTo() = lexer.tokenStart
        }
        val document = DocumentImpl(page.repeat(20), true)
        highlighter.setEditor(object : HighlighterClient {
            override fun getProject() = this@HeexHighlighterTest.project
            override fun getDocument() = document
            override fun repaint(start: Int, end: Int) = Unit
        })
        highlighter.setText(document.immutableCharSequence)
        document.addDocumentListener(highlighter)
        val failures = mutableListOf<String>()

        for (place in listOf("bold", "@name", "kind=\"x", "color: ")) {
            var offset = document.text.indexOf(place, document.textLength / 2) + place.length
            for (char in "abc") {
                document.insertString(offset++, char.toString())
                val end = highlighter.readTo()
                if (end !in offset..offset + page.length) failures += "`$char` after `$place` at $offset read to $end of ${document.textLength}"
            }
        }

        assertEmpty(failures.joinToString("\n"), failures)
    }
}
