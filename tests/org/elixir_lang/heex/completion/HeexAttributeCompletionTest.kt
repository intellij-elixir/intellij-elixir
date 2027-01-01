package org.elixir_lang.heex.completion

import com.intellij.codeInsight.lookup.LookupManager
import org.elixir_lang.code_insight.completion.shownLookup
import org.elixir_lang.code_insight.completion.shownPresentation
import org.elixir_lang.heex.HeexShopTestCase

/**
 * On a component's or a slot's tag completion offers the attributes it declares and the special ones it takes, and in an
 * attribute's quotes the strings it lists, in a `~H` and in a template file.
 */
class HeexAttributeCompletionTest : HeexShopTestCase() {
    fun testNames() {
        for (on in listOf(false, true)) {
            val offered = answers(
                on,
                Row("imported", "<.button <caret>"),
                Row("before the end", "<.button <caret>/>"),
                Row("of a full name", "<Shop.Cards.card <caret> />"),
                Row("beside another", "<Shop.Cards.card tone=\"plain\" :if={true} <caret> />"),
                Row("before another", "<Shop.Cards.card <caret> tone=\"plain\" />"),
                Row("beside one of HTML's", "<Shop.Cards.card class=\"wide\" <caret> />"),
                Row("of a slot", "<Shop.Cards.card tags={[]}><:top <caret>></:top></Shop.Cards.card>"),
                Row("of an undeclared slot", "<Shop.Cards.card tags={[]}><:nope <caret>></:nope></Shop.Cards.card>"),
                Row("below its template's macro", "<.form_part <caret> />", EMBEDS + FORM_PART),
                Row("above its template's macro", "<.form_part <caret> />", FORM_PART + EMBEDS),
                Row("of nothing found", "<.nope <caret> />"),
                Row("declared after a global one", "<.linked <caret> />", LINKED),
                Row("in an svg", "<svg><Shop.Cards.card <caret> /></svg>"),
                Row("of two arguments", "<.pair <caret> />", PAIR),
                Row("after two arguments", "<.single <caret> />", PAIR),
                ask = { attributeNames() },
            ) ?: return

            assertEquals(
                "expander on: $on",
                """
                imported: :for :if :key :let class disabled download href id method name navigate patch value variant
                before the end: :for :if :key :let class disabled download href id method name navigate patch value variant
                of a full name: :for :if :key :let class href id size tags tone wide
                beside another: :for :key :let class href id size tags wide
                before another: :for :if :key :let class href id size tags wide
                beside one of HTML's: :for :if :key :let href id size tags tone wide
                of a slot: :for :if :let side
                of an undeclared slot: :for :if :let
                below its template's macro: :for :if :key :let kind
                above its template's macro: :for :if :key :let kind
                of nothing found: :for :if :key :let
                declared after a global one: :for :if :key :let class href id
                in an svg: :for :if :key :let class href id size tags tone wide
                of two arguments: :for :if :key :let
                after two arguments: :for :if :key :let
                """.trimIndent(),
                offered,
            )
        }
    }

    /** An HTML tag has HTML's attributes, and the special ones HEEx takes there. */
    fun testNamesOfAnHtmlTag() {
        for (on in listOf(false, true)) {
            val offered = answers(on, Row("names", "<div <caret>></div>"), Row("special", "<div :<caret>></div>")) {
                attributeNames()
            } ?: return

            assertEquals("expander on: $on", "names: :for :if :key :type class id\nspecial: :for :if :key :type", offered)
        }
    }

    fun testHowNamesAreShown() {
        for (on in listOf(false, true)) {
            val offered = answers(on, Row("card", "<Shop.Cards.card <caret> />")) {
                myFixture.shownLookup().items.asSequence().map(::shownPresentation)
                    .filter { it.typeText.orEmpty().startsWith(":") }
                    .map { "${it.itemText}${it.tailText.orEmpty()} ${it.typeText}" }
                    .sorted().joinToString()
                    .also { LookupManager.hideActiveLookup(project) }
            } ?: return

            assertEquals("expander on: $on", "card: href :global, size :integer, tags (required) :list, tone :string, wide :boolean", offered)
        }
    }

    /** A component with a `:global` attribute takes HTML's names too, and they come after its own. */
    fun testOwnNamesComeFirst() {
        for (on in listOf(false, true)) {
            val offered = answers(on, Row("card", "<Shop.Cards.card <caret> />")) {
                shown().take(9).sorted().joinToString(" ")
            } ?: return

            assertEquals("expander on: $on", "card: :for :if :key :let href size tags tone wide", offered)
        }
    }

    fun testInsertedNames() {
        for (on in listOf(false, true)) {
            val card = "<Shop.Cards.card <caret> />"
            val rows = listOf(
                Triple(card, "tone", "<Shop.Cards.card tone=\"<caret>\" />"),
                Triple("<Shop.Cards.card to<caret> />", "tone", "<Shop.Cards.card tone=\"<caret>\" />"),
                Triple("<Shop.Cards.card to<caret>=\"plain\" />", "tone", "<Shop.Cards.card tone=\"<caret>plain\" />"),
                Triple("<Shop.Cards.card to<caret>={@tone} />", "tone", "<Shop.Cards.card tone<caret>={@tone} />"),
                Triple("<Shop.Cards.card wi<caret> />", "wide", "<Shop.Cards.card wide<caret> />"),
                Triple("<Shop.Cards.card ta<caret> />", "tags", "<Shop.Cards.card tags={<caret>} />"),
                Triple("<Shop.Cards.card ta<caret>={[]} />", "tags", "<Shop.Cards.card tags<caret>={[]} />"),
                Triple("<Shop.Cards.card ta<caret> = {[]} />", "tags", "<Shop.Cards.card tags<caret> = {[]} />"),
                Triple("<Shop.Cards.card ta<caret>\n  = {[]} />", "tags", "<Shop.Cards.card tags<caret>"),
                Triple("<Shop.Cards.card to<caret> = \"plain\" />", "tone", "<Shop.Cards.card tone<caret> = \"plain\" />"),
                Triple("<Shop.Cards.card to<caret>= \"plain\" />", "tone", "<Shop.Cards.card tone<caret>= \"plain\" />"),
                Triple("<Shop.Cards.card to<caret>= {@tone} />", "tone", "<Shop.Cards.card tone<caret>= {@tone} />"),
                Triple("<Shop.Cards.card to<caret>= />", "tone", "<Shop.Cards.card tone=\"<caret>\" />"),
                Triple("<Shop.Cards.card to<caret> = />", "tone", "<Shop.Cards.card tone=\"<caret>\" />"),
                Triple("<Shop.Cards.card ta<caret>= />", "tags", "<Shop.Cards.card tags={<caret>} />"),
                Triple("<Shop.Cards.card ta<caret> = />", "tags", "<Shop.Cards.card tags={<caret>} />"),
                Triple("<Shop.Cards.card ta<caret>= tone=\"plain\" />", "tags", "<Shop.Cards.card tags={<caret>} tone=\"plain\" />"),
                Triple(card, "size", "<Shop.Cards.card size={<caret>} />"),
                Triple(card, "href", "<Shop.Cards.card href={<caret>} />"),
                Triple("<.linked <caret> />", "href", "<.linked href=\"<caret>\" />"),
                Triple(card, "id", "<Shop.Cards.card id=\"<caret>\" />"),
                Triple(card, "itemscope", "<Shop.Cards.card itemscope<caret> />"),
                Triple("<Shop.Cards.card :i<caret> />", ":if", "<Shop.Cards.card :if={<caret>} />"),
                Triple(card, ":let", "<Shop.Cards.card :let={<caret>} />"),
                Triple(card, ":for", "<Shop.Cards.card :for={<caret>} />"),
                Triple(card, ":key", "<Shop.Cards.card :key={<caret>} />"),
                Triple("<div :t<caret>></div>", ":type", "<div :type={<caret>}></div>"),
                Triple("<Shop.Cards.card tags={[]}><:top si<caret>></:top></Shop.Cards.card>", "side", "<Shop.Cards.card tags={[]}><:top side=\"<caret>\"></:top></Shop.Cards.card>"),
            )
            val inserted = rows.map { (shape, name) -> answers(on, Row(name, shape, LINKED)) { inserted(name) } ?: return }

            assertEquals("expander on: $on", rows.map { (_, name, written) -> "$name: $written" }, inserted)
        }
    }

    /** `=` typed after an offered name chooses it, and isn't written a second time. */
    fun testNamesChosenWithAnEqualsSign() {
        for (on in listOf(false, true)) {
            val inserted = answers(
                on,
                Row("string", "<Shop.Cards.card to<caret> />"),
                Row("boolean", "<Shop.Cards.card wi<caret> />"),
                Row("list", "<Shop.Cards.card ta<caret> />"),
                Row("string with a value", "<Shop.Cards.card to<caret> = {@tone} />"),
                Row("list with a value", "<Shop.Cards.card ta<caret> = {[]} />"),
                Row("boolean with a value", "<Shop.Cards.card wi<caret>={@wide} />"),
                Row("boolean with a value after spaces", "<Shop.Cards.card wi<caret> = {@wide} />"),
                Row("HTML's boolean with a value", "<Shop.Cards.card itemsc<caret>={@wide} />"),
                Row("string with quotes", "<Shop.Cards.card to<caret>=\"plain\" />"),
            ) {
                myFixture.shownLookup()
                myFixture.type('=')
                line()
            } ?: return

            assertEquals(
                "expander on: $on",
                "string: <Shop.Cards.card tone=\"<caret>\" />\nboolean: <Shop.Cards.card wide=\"<caret>\" />\nlist: <Shop.Cards.card tags={<caret>} />\n" +
                    "string with a value: <Shop.Cards.card tone<caret> = {@tone} />\nlist with a value: <Shop.Cards.card tags<caret> = {[]} />\n" +
                    "boolean with a value: <Shop.Cards.card wide<caret>={@wide} />\nboolean with a value after spaces: <Shop.Cards.card wide<caret> = {@wide} />\n" +
                    "HTML's boolean with a value: <Shop.Cards.card itemscope<caret>={@wide} />\nstring with quotes: <Shop.Cards.card tone=\"<caret>plain\" />",
                inserted,
            )
        }
    }

    /** `phx-` bindings aren't completed on any tag. */
    fun testBindings() {
        for (on in listOf(false, true)) {
            val offered = answers(on, Row("binding", "<Shop.Cards.card phx-<caret> />"), ask = { names() }) ?: return

            assertEquals("expander on: $on", "binding: none", offered)
        }
    }

    /** What a quoted value can't be isn't offered: an atom or a number, and a string with the quote that would end it. */
    fun testValues() {
        for (on in listOf(false, true)) {
            val offered = answers(
                on,
                Row("words", "<Shop.Cards.card tone=\"<caret>\" />"),
                Row("in single quotes", "<Shop.Cards.card tone='<caret>' />"),
                Row("of a slot", "<Shop.Cards.card tags={[]}><:top side=\"<caret>\"></:top></Shop.Cards.card>"),
                Row("imported", "<.button variant=\"<caret>\" />"),
                Row("examples", "<.listed eg=\"<caret>\" />", LISTED),
                Row("numbers", "<Shop.Cards.card size=\"<caret>\" />"),
                Row("atoms", "<.listed atoms=\"<caret>\" />", LISTED),
                Row("words as atoms", "<.listed words=\"<caret>\" />", LISTED),
                Row("of each kind", "<.listed any=\"<caret>\" />", LISTED),
                Row("not written out", "<.listed held=\"<caret>\" />", LISTED),
                Row("with quotes in them", "<.listed said=\"<caret>\" />", LISTED),
                Row("with quotes in them, in single quotes", "<.listed said='<caret>' />", LISTED),
                Row("without quotes", "<Shop.Cards.card tone=<caret> />"),
                Row("undeclared", "<.listed nope=\"<caret>\" />", LISTED),
                ask = { names() },
            ) ?: return

            assertEquals(
                "expander on: $on",
                "words: bold plain\nin single quotes: bold plain\nof a slot: left right\nimported: primary\nexamples: a b c\nnumbers: none\n" +
                    "atoms: none\nwords as atoms: none\nof each kind: two\nnot written out: none\n" +
                    "with quotes in them: c it's\nwith quotes in them, in single quotes: c say \"hi\"\nwithout quotes: none\nundeclared: none",
                offered,
            )
        }
    }

    fun testInsertedValues() {
        for (on in listOf(false, true)) {
            val rows = listOf(
                Triple("<Shop.Cards.card tone=\"<caret>\" />", "plain", "<Shop.Cards.card tone=\"plain<caret>\" />"),
                Triple("<Shop.Cards.card tone=\"bo<caret>\" />", "bold", "<Shop.Cards.card tone=\"bold<caret>\" />"),
                Triple("<.listed eg=\"<caret>\" />", "a b", "<.listed eg=\"a b<caret>\" />"),
            )
            val inserted = rows.map { (shape, value) ->
                answers(on, Row(value, shape, LISTED)) { inserted(value) } ?: return
            }

            assertEquals("expander on: $on", rows.map { (_, value, written) -> "$value: $written" }, inserted)
        }
    }

    /** What completion offers at the caret, and of what only HTML names, `class` and `id`. */
    private fun attributeNames(): String =
        myFixture.shownLookup().items.asSequence().map(::shownPresentation)
            .filter { it.itemText!!.startsWith(":") || it.typeText.orEmpty().startsWith(":") || it.itemText in listOf("class", "id") }
            .map { it.itemText!! }
            .sorted().joinToString(" ")
            .also { LookupManager.hideActiveLookup(project) }

    private companion object {
        /** An `attr` above a function of two arguments, which is nobody's. */
        const val PAIR = "  attr :lost, :string\n  def pair(a, b), do: {a, b}\n  def single(assigns), do: ~H\"<p></p>\"\n"

        /** A `:global` attribute above one whose name it includes, and one that HTML has too. */
        const val LINKED = "  attr :rest, :global, include: ~w(href)\n  attr :href, :string\n  attr :class, :string\n" +
            "  def linked(assigns), do: ~H\"<p></p>\"\n"

        const val LISTED = "  @tones [\"x\"]\n  attr :eg, :string, examples: [\"a b\", \"c\"]\n  attr :atoms, :atom, values: [:info, :error]\n" +
            "  attr :words, :atom, values: ~w(info error)a\n  attr :any, :any, values: [:one, \"two\", 3]\n  attr :held, :string, values: @tones\n" +
            "  attr :said, :string, examples: [\"say \\\"hi\\\"\", \"it's\", \"c\"]\n" +
            "  def listed(assigns), do: ~H\"<p></p>\"\n"
    }
}
