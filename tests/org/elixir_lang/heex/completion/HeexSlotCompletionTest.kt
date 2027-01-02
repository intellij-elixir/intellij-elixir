package org.elixir_lang.heex.completion

import org.elixir_lang.heex.HeexShopTestCase

/** After `<:` completion offers the slots the component around the tag declares and nothing else, in a `~H` and in a template file. */
class HeexSlotCompletionTest : HeexShopTestCase() {
    fun testNames() {
        for (on in listOf(false, true)) {
            val offered = answers(
                on,
                Row("of a full name", inCard("<:<caret>")),
                Row("imported", "<.table id=\"a\" rows={[]}>\n  <:<caret>\n</.table>"),
                Row("before another", inCard("<:<caret>\n  <:top>x</:top>")),
                Row("outside a component", "<:<caret>"),
                Row("in an HTML tag", "<div>\n  <:<caret>\n</div>"),
                Row("in an HTML tag in a component", inCard("<div>\n    <:<caret>\n  </div>")),
                Row("in a tag HTML would have closed", inCard("<p>\n    <ul></ul>\n    <:<caret>\n  </p>")),
                Row("in an if", inCard("<%= if true do %>\n    <:<caret>\n  <% end %>")),
                Row("in a for", inCard("<%= for _ <- [1] do %>\n    <:<caret>\n  <% end %>")),
                Row("in an else", inCard("<%= if true do %>\n    <:top>x</:top>\n  <% else %>\n    <:<caret>\n  <% end %>")),
                Row("after an if", inCard("<%= if true do %>\n    x\n  <% end %>\n  <:<caret>")),
                Row("in a component in an if", "<%= if true do %>\n  <Shop.Cards.card tags={[]}>\n    <:<caret>\n  </Shop.Cards.card>\n<% end %>"),
                Row("after a tag still being written", inCard("<.icon\n  <:<caret>")),
                Row("in a slot", inCard("<:top>\n    <:<caret>\n  </:top>")),
                Row("in a component that is not found", "<Shop.Cards.nope>\n  <:<caret>\n</Shop.Cards.nope>"),
                Row("in one with no slot but its content", "<.link>\n  <:<caret>\n</.link>"),
                ask = { names() },
            ) ?: return

            assertEquals(
                "expander on: $on",
                "of a full name: top\nimported: action col\nbefore another: top\noutside a component: none\nin an HTML tag: none\n" +
                    "in an HTML tag in a component: none\nin a tag HTML would have closed: none\nin an if: none\nin a for: none\nin an else: none\n" +
                    "after an if: top\nin a component in an if: top\nafter a tag still being written: top\nin a slot: none\nin a component that is not found: none\n" +
                    "in one with no slot but its content: none",
                offered,
            )
        }
    }

    fun testInsertedNames() {
        for (on in listOf(false, true)) {
            val table = "<.table id=\"a\" rows={[]}>\n  <:<caret>\n</.table>"
            val inserted = listOf(
                "top" to Row("top", inCard("<:<caret>")),
                "top" to Row("typed", inCard("<:to<caret>")),
                "top" to Row("before an attribute", inCard("<:to<caret> side=\"left\">x</:top>")),
                "action" to Row("action", table),
                "col" to Row("col", table),
            ).map { (name, row) -> answers(on, row) { inserted(name) } ?: return }

            assertEquals(
                "expander on: $on",
                listOf(
                    "top: <:top<caret>",
                    "typed: <:top<caret>",
                    "before an attribute: <:top<caret> side=\"left\">x</:top>",
                    "action: <:action<caret>",
                    "col: <:col<caret>",
                ),
                inserted,
            )
        }
    }

    private fun inCard(content: String) = "<Shop.Cards.card tags={[]}>\n  $content\n</Shop.Cards.card>"
}
