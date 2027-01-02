package org.elixir_lang.heex.documentation

import com.intellij.codeInsight.lookup.LookupManager
import com.intellij.lang.documentation.DocumentationMarkup
import com.intellij.openapi.util.text.StringUtil
import org.elixir_lang.code_insight.completion.shownLookup
import org.elixir_lang.documentation.quickDocumentationOf
import org.elixir_lang.heex.HeexShopTestCase
import java.io.File

/**
 * A component's Quick Documentation lists the attributes and slots it declares where Phoenix's own docs do, and an attribute
 * and a slot have one of their own.
 */
class HeexComponentPartDocumentationTest : HeexShopTestCase() {
    /** `Shop.DocTexts` has each function of `Shop.DocRows` with the text Phoenix gives it as its `@doc`. */
    fun testListsOfAComponent() {
        shop(false) ?: return
        val rows = File("testData/org/elixir_lang/heex/documentation/doc_rows.ex").readText()
        demoFile("lib/shop/doc_rows.ex", rows)
        val names = Regex("def (d\\d+)\\(").findAll(rows).map { it.groupValues[1] }.toSet() - "d7"
        for (on in listOf(false, true)) {
            shop(on)

            for (host in Host.entries) {
                val (listed, texts) = listOf("DocRows", "DocTexts").map { module ->
                    names.joinToString("\n") { name ->
                        opened(Row("", "<Shop.$module.${name.dropLast(1)}<caret>${name.last()} />"), host)
                        "$name: ${content(documentation(host))}"
                    }
                }

                assertEquals("expander on: $on, $host", texts, listed)
            }
            val (listed, text) = listOf("DocRows", "DocTexts").map { module ->
                opened(Row("", "{Shop.$module.__hid<caret>den__(%{})}"), Host.FILE)
                content(documentation(Host.FILE))
            }
            assertEquals("expander on: $on, __hidden__", text, listed)

            // The run records what Phoenix wrote, with a heading for each list it then left empty.
            opened(Row("", "<Shop.DocRows.d<caret>7 />"), Host.FILE)
            assertEquals("expander on: $on, d7", if (on) "All hidden. Attributes Slots" else "All hidden.", text(content(documentation(Host.FILE))))
        }
    }

    /** Phoenix writes no docs for a `defp`, and the run records those of a function a template is made into. */
    fun testListsOfOtherComponents() {
        for (on in listOf(false, true)) {
            val shown = answers(
                on,
                Row("private", "<.sec<caret>ret />", "  attr :kind, :string\n  slot :top\n  defp secret(assigns), do: ~H\"<p></p>\"\n"),
                Row("called", "{sec<caret>ret(%{})}", "  attr :kind, :string\n  slot :top\n  defp secret(assigns), do: ~H\"<p></p>\"\n"),
                Row("below its template's macro", "<.form<caret>_part />", EMBEDS + FORM_PART),
                Row("above its template's macro", "<.form<caret>_part />", FORM_PART + EMBEDS),
            ) { host -> text(content(documentation(host))) } ?: return

            assertEquals(
                "expander on: $on",
                "private: Attributes kind (:string) Slots top\ncalled: Attributes kind (:string) Slots top\n" +
                    "below its template's macro: Attributes kind (:string)\nabove its template's macro: Attributes kind (:string)",
                shown,
            )
        }
    }

    fun testAnAttributeAndASlot() {
        for (on in listOf(false, true)) {
            val shown = answers(
                on,
                Row("values", "<Shop.Cards.card to<caret>ne=\"plain\" />"),
                Row("default", "<Shop.Cards.card si<caret>ze={1} />"),
                Row("required", "<Shop.Cards.card ta<caret>gs={[]} />"),
                Row("slot", "<Shop.Cards.card><:to<caret>p side=\"left\">x</:top></Shop.Cards.card>"),
                Row("slot, end tag", "<Shop.Cards.card><:top side=\"left\">x</:to<caret>p></Shop.Cards.card>"),
                Row("slot's attribute", "<Shop.Cards.card><:top si<caret>de=\"left\">x</:top></Shop.Cards.card>"),
                Row("imported component's slot", "<.table id=\"a\" rows={[]}><:co<caret>l label=\"x\"></:col></.table>"),
                ask = { text(documentation(it)) },
            ) ?: return

            assertEquals(
                "expander on: $on",
                "values: module Shop.Cards attr :tone, :string How it looks. Must be one of \"plain\", or \"bold\".\n" +
                    "default: module Shop.Cards attr :size, :integer Defaults to 1. Examples include 1, and 2.\n" +
                    "required: module Shop.Cards attr :tags, :list, required: true\n" +
                    "slot: module Shop.Cards slot :top On top. Accepts attributes: " +
                    "side (:string) - Which side. Must be one of \"left\", or \"right\".\n" +
                    "slot, end tag: module Shop.Cards slot :top On top. Accepts attributes: " +
                    "side (:string) - Which side. Must be one of \"left\", or \"right\".\n" +
                    "slot's attribute: module Shop.Cards attr :side, :string Which side. Must be one of \"left\", or \"right\".\n" +
                    "imported component's slot: module DemoWeb.CoreComponents slot :col, required: true Accepts attributes: label (:string)",
                shown,
            )
        }
    }

    /**
     * An `attr` still being written has no type yet, and its module doesn't compile. A name Elixir quotes is quoted after the
     * `:` alone.
     */
    fun testNamesAndTypesAsWritten() {
        val declared = "  attr :label\n  attr :hint, required: true\n  attr :\"aria-label\", :string\n  slot :\"top-bar\"\n  def odd(assigns), do: ~H\"<p></p>\"\n"
        for (on in listOf(false, true)) {
            val shown = answers(
                on,
                Row("no type", "<.odd la<caret>bel=\"x\" />", declared),
                Row("options and no type", "<.odd hi<caret>nt=\"x\" />", declared),
                Row("quoted", "<.odd aria-la<caret>bel=\"x\" />", declared),
                Row("quoted slot", "<.odd><:top-b<caret>ar>x</:top-bar></.odd>", declared),
                Row("lists", "<.od<caret>d />", declared),
            ) { host -> text(documentation(host)).replace(Regex("module \\S+ "), "") } ?: return

            assertEquals(
                "expander on: $on",
                "no type: attr :label\noptions and no type: attr :hint, required: true\nquoted: attr :\"aria-label\", :string\nquoted slot: slot :\"top-bar\"\n" +
                    "lists: " + (if (on) "The expander could not confirm that this is the definition used here. " else "") +
                    "odd(assigns) def odd(assigns) Attributes label hint (required) aria-label (:string) Slots top-bar",
                shown,
            )
        }
    }

    /** The lists leave a `:global`'s default out, as Phoenix does. */
    fun testTheDefaultOfAGlobalAttribute() {
        val declared = "  attr :rest, :global, default: %{\"class\" => \"a\"}, include: ~w(form), doc: \"The rest\"\n  def odd(assigns), do: ~H\"<p></p>\"\n"
        val listed = "  attr :rest, :global, default: %{}, doc: \"The rest:\\n\\n* one\"\n  def odd(assigns), do: ~H\"<p></p>\"\n"
        for (on in listOf(false, true)) {
            val shown = answers(
                on,
                Row("itself", "<.odd re<caret>st={%{}} />", declared),
                Row("lists", "<.od<caret>d />", declared),
                Row("after a list", "<.odd re<caret>st={%{}} />", listed),
            ) { host ->
                text(documentation(host).replace("</ul>", "(end of list)")).substringAfter("attr :rest, ").substringAfter("Attributes ")
            } ?: return

            assertEquals(
                "expander on: $on",
                "itself: :global Global attributes are accepted. The rest. Supports all globals plus: [\"form\"]. Defaults to %{\"class\" => \"a\"}.\n" +
                    "lists: Global attributes are accepted. The rest. Supports all globals plus: [\"form\"]. (end of list)\n" +
                    "after a list: :global Global attributes are accepted. The rest: one (end of list) Defaults to %{}.",
                shown,
            )
        }
    }

    /** An attribute no `attr` declares goes to the tag the component writes, so HTML's page for it is the right one. */
    fun testWhatIsNotDeclared() {
        for (on in listOf(false, true)) {
            val shown = answers(
                on,
                Row("attribute", "<Shop.Cards.card cla<caret>ss=\"x\" />"),
                Row("slot", "<Shop.Cards.card><:co<caret>l>x</:col></Shop.Cards.card>"),
                Row("slot of no component found", "<Shop.Cards.nope><:co<caret>l>x</:col></Shop.Cards.nope>"),
            ) { host -> text(documentation(host)).take(60) } ?: return

            assertEquals("expander on: $on", "attribute: class Widely available across major browsers Chrome 1, Chrom\nslot: \nslot of no component found: ", shown)
        }
    }

    fun testOfAnOfferedName() {
        for (on in listOf(false, true)) {
            val shown = answers(
                on,
                Row("tone", "<Shop.Cards.card to<caret> />"),
                Row("side", "<Shop.Cards.card><:top si<caret>></:top></Shop.Cards.card>"),
                Row("top", "<Shop.Cards.card><:to<caret></Shop.Cards.card>"),
                Row("card", "<Shop.Cards.ca<caret>"),
            ) { text(offeredDocumentation()).take(75) } ?: return

            assertEquals(
                "expander on: $on",
                "tone: module Shop.Cards attr :tone, :string How it looks. Must be one of \"plain\",\n" +
                    "side: module Shop.Cards attr :side, :string Which side. Must be one of \"left\", or\n" +
                    "top: module Shop.Cards slot :top On top. Accepts attributes: side (:string) - Wh\n" +
                    "card: module Shop.Cards card(assigns) def card(assigns) A card. Attributes tone (",
                shown,
            )
        }
    }

    /** The documentation completion's popup shows for the item the caret's row is named for. */
    private fun offeredDocumentation(): String {
        val item = myFixture.shownLookup().items.first { it.lookupString in setOf("tone", "side", "top", "card") }

        return myFixture.quickDocumentationOf(project, item).orEmpty().also { LookupManager.hideActiveLookup(project) }
    }

    private fun content(documentation: String): String =
        documentation.substringAfter(DocumentationMarkup.CONTENT_START, "")

    /** [html] as it reads, its tags out. */
    private fun text(html: String): String =
        StringUtil.unescapeXmlEntities(html.replace(Regex("<[^>]*>"), " ")).replace("&nbsp;", " ").replace(Regex("\\s+"), " ")
            .replace(Regex(" (?=[.,)])"), "").replace("( ", "(").trim()
}
