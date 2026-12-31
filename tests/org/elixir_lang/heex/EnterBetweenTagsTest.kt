package org.elixir_lang.heex

import com.intellij.openapi.actionSystem.IdeActions
import org.elixir_lang.code_insight.enter.textWithCarets
import org.elixir_lang.code_insight.enter.typeCommitted
import org.elixir_lang.heex.reference.HeexHostTestCase
import org.elixir_lang.heex.reference.heexHeredocModuleText
import org.elixir_lang.injection.markdown.assertNoProblems
import org.elixir_lang.injection.markdown.compare

/** Enter between an opening tag and its closing tag indents both as `mix format` does. */
class EnterBetweenTagsTest : HeexHostTestCase() {
    private var files = 0

    /** `▮` is the caret; after Enter it is [caret] wide on its own line, the closing tag at [closing]. */
    private class Split(val before: String, val caret: String, val closing: String) {
        constructor(before: String, caret: Int, closing: Int) : this(before, " ".repeat(caret), " ".repeat(closing))

        val after: String = before.replace("▮", "\n$caret▮\n$closing")
    }

    private val rows = listOf(
        Split("<section>\n  <div class='x'>▮</div>\n</section>", 4, 2),
        Split("<main>\n  <section>\n    <div>▮</div>\n  </section>\n</main>", 6, 4),
        Split("<section>\n  <.header>▮</.header>\n</section>", 4, 2),
        Split("<.header>\n  <:actions>▮</:actions>\n</.header>", 4, 2),
        Split("<Layouts.app flash={@flash}>▮</Layouts.app>", 2, 0),
        Split("<ul>\n  <li><div>▮</div></li>\n</ul>", 4, 2),
        Split("<div>\n  a <b>▮</b>\n</div>", 4, 2),
        Split("<section>\n  <div\n    id=\"a\"\n    class={@x}\n  >▮</div>\n</section>", 4, 2),
        Split("<section>\n  <div id=\"a\"\n       class={@x}>▮</div>\n</section>", 4, 2),
        Split("<section>\n  <%= if @x do %>\n    <p>▮</p>\n  <% end %>\n</section>", 6, 4),
        Split("<section>\n  <div class={[\"<a>\", @b > 1 && \"</a>\"]}>▮</div>\n</section>", 4, 2),
        Split("<section>\n  <div class=\"<%= @x %>\">▮</div>\n</section>", 4, 2),
        Split("<ul>\n  <li :for={i <- @is}>▮</li>\n</ul>", 4, 2),
        Split("<section>\n  <p>\n  <div>▮</div>\n</section>", 4, 2),
        Split("<section>\n    <div>\n  <div>▮</div>\n</section>", 4, 2),
        Split("<div>\n  <script>▮</script>\n</div>", 4, 2),
        Split("<section>\n\t<div>▮</div>\n</section>", "\t  ", "\t"),
        Split("<section>\n  <div id={@id} class=\"flex gap-2\">▮</div>\n</section>", 4, 2),
        Split("<section>\n  <div id={@id} class='a b'>▮</div>\n</section>", 4, 2),
        Split("<section>\n  <.link navigate={@x} class=\"a b\">▮</.link>\n</section>", 4, 2),
        Split("<div>\n  <span :if={@label} class=\"label mb-1\">▮</span>\n</div>", 4, 2),
        Split("<section>\n  <div\n    id={@id}\n    class=\"a b\"\n  >▮</div>\n</section>", 4, 2),
        Split("<section>\n  <div id=<%= @id %> class=\"a b\">▮</div>\n</section>", 4, 2),
        Split("<section>\n  <pre><textarea></textarea></pre>\n  <div>▮</div>\n</section>", 4, 2),
        Split("<form>\n  <textarea name=\"a\" />\n  <div>▮</div>\n</form>", 4, 2),
        Split("<form>\n  <pre class=\"a\" />\n  <div>▮</div>\n</form>", 4, 2),
    )

    fun testEnterBetweenTags() = assertNoProblems {
        for (row in rows) {
            configure("page.html.heex", row.before)
            pressEnter()
            compare(row.before, row.after, myFixture.textWithCarets())
        }
        // In a `~H` heredoc every line is four columns further in, and so is the tag's line.
        for (row in rows) {
            configure("caret.ex", heexHeredocModuleText(row.before))
            pressEnter()
            compare("~H ${row.before}", heexHeredocModuleText(row.after), myFixture.textWithCarets())
        }
    }

    // `~E` holds EEx, which has no formatter to ask either, and no components, slots or `{...}` attributes
    fun testInATemplateSigil() = assertNoProblems {
        for (row in rows.filterNot { row -> listOf("<.", "<:", "={").any { it in row.before } }) {
            configure("caret.ex", eexHeredocModuleText(row.before))
            pressEnter()
            compare("~E ${row.before}", eexHeredocModuleText(row.after), myFixture.textWithCarets())
        }
    }

    fun testEnterAfterATypedTag() = assertNoProblems {
        for (tag in listOf("<div>", "<.header>", "<:actions>", "<Layouts.app>", "<div id={@id} class=\"a b\">")) {
            configure("page.html.heex", "<section>\n  ▮\n</section>\n")
            type(tag)
            pressEnter()
            val closing = "</" + tag.substring(1).substringBefore(' ').removeSuffix(">") + ">"
            compare(tag, "<section>\n  $tag\n    ▮\n  $closing\n</section>\n", myFixture.textWithCarets())
        }

        configure("page.html.heex", "<section>\n  ▮\n</section>\n")
        type("<ul>")
        pressEnter()
        type("<li>")
        pressEnter()
        type("a")
        compare("<ul>, <li>", "<section>\n  <ul>\n    <li>\n      a▮\n    </li>\n  </ul>\n</section>\n", myFixture.textWithCarets())

        configure("page.html.heex", "▮")
        type("<div>")
        pressEnter()
        compare("<div> in an empty file", "<div>\n  ▮\n</div>", myFixture.textWithCarets())
    }

    fun testEnterElsewhere() = assertNoProblems {
        for ((before, after) in listOf(
            "a<br>▮</p>" to "a<br>\n▮</p>",
            "<div>▮\n  </div>" to "<div>\n▮\n  </div>",
            "<p>a</p>▮\n</section>" to "<p>a</p>\n▮\n</section>",
            "<p>a▮b</p>" to "<p>a\n▮b</p>",
            "<div▮ class={@x}></div>" to "<div\n ▮class={@x}></div>",
            "<a>▮</b>" to "<a>\n▮\n</b>",
            "<%!-- <a>▮</a> --%>" to "<%!-- <a>\n▮</a> --%>",
            "<!-- <a>▮</a> -->" to "<!-- <a>\n▮</a> -->",
            "<div class={\"<a>▮</a>\"}></div>" to "<div class={\"<a>\n▮</a>\"}></div>",
            "<%= if @x do %>▮" to "<%= if @x do %>\n▮",
            "<div>▮ </div>" to "<div>\n ▮</div>",
            "<div class={@x}/>▮</section>" to "<div class={@x}/>\n▮</section>",
            "<pre>▮</pre>" to "<pre>\n▮\n</pre>",
            "<textarea>▮</textarea>" to "<textarea>\n▮\n</textarea>",
            "<pre><code>▮</code></pre>" to "<pre><code>\n▮\n</code></pre>",
            "<textarea><b>▮</b></textarea>" to "<textarea><b>\n▮</b></textarea>",
            "<pre><textarea></textarea><b><i>▮</i></b></pre>" to "<pre><textarea></textarea><b><i>\n▮\n</i></b></pre>",
            "<pre><textarea /><b>▮</b></pre>" to "<pre><textarea /><b>\n▮\n</b></pre>",
            "<pre>a</textarea><div>▮</div></pre>" to "<pre>a</textarea><div>\n▮\n</div></pre>",
        )) {
            configure("page.html.heex", before)
            pressEnter()
            compare(before, after, myFixture.textWithCarets())

            configure("caret.ex", heexHeredocModuleText(before))
            pressEnter()
            compare("~H $before", heexHeredocModuleText(after), myFixture.textWithCarets())
        }
    }

    fun testUndo() {
        val before = rows.first().before
        configure("page.html.heex", before)
        pressEnter()

        myFixture.performEditorAction(IdeActions.ACTION_UNDO)

        assertEquals(before, myFixture.textWithCarets())
    }

    fun testOtherTemplates() = assertNoProblems {
        for (name in listOf("page.html.eex", "page.html")) {
            val row = rows.first()
            configure(name, row.before)
            pressEnter()
            compare(name, "<section>\n  <div class='x'>\n      ▮\n  </div>\n</section>", myFixture.textWithCarets())
        }
    }

    private fun configure(name: String, text: String) {
        myFixture.configureByText("${files++}$name", text.replace("▮", "<caret>"))
    }

    private fun type(text: String) = myFixture.typeCommitted(text)

    private fun pressEnter() = type("\n")

    /** [heexHeredocModuleText] with `~E` for `~H`. */
    private fun eexHeredocModuleText(body: String): String =
        heexHeredocModuleText(body).replace("~H\"\"\"", "~E\"\"\"")
}
