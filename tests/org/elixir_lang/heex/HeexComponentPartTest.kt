package org.elixir_lang.heex

import com.intellij.psi.impl.source.tree.injected.InjectedLanguageEditorUtil

/**
 * An attribute on a component's or a slot's tag names the `attr` that declares it, and a slot's tag the `slot`, in a `~H` and
 * in a template file.
 */
class HeexComponentPartTest : HeexShopTestCase() {
    fun testGoTo() {
        for (on in listOf(false, true)) {
            val gone = answers(
                on,
                Row("attribute", "<Shop.Cards.card to<caret>ne=\"plain\" />"),
                Row("attribute without a value", "<Shop.Cards.card wi<caret>de />"),
                Row("attribute with braces", "<Shop.Cards.card ta<caret>gs={[]} />"),
                Row("imported component's", "<.button vari<caret>ant=\"primary\">x</.button>"),
                Row("own component's", "<.own ki<caret>nd=\"x\" />"),
                Row("below its template's macro", "<.form_part ki<caret>nd=\"a\" />", EMBEDS + FORM_PART),
                Row("above its template's macro", "<.form_part ki<caret>nd=\"a\" />", FORM_PART + EMBEDS),
                Row("slot", "<Shop.Cards.card><:to<caret>p side=\"left\">x</:top></Shop.Cards.card>"),
                Row("slot, end tag", "<Shop.Cards.card><:top side=\"left\">x</:to<caret>p></Shop.Cards.card>"),
                Row("imported component's slot", "<.table id=\"a\" rows={[]}><:co<caret>l label=\"x\"></:col></.table>"),
                Row("slot's attribute", "<Shop.Cards.card><:top si<caret>de=\"left\">x</:top></Shop.Cards.card>"),
                Row("after a stop", "<.button vari<caret>ant=\"primary\">x</.button>", STOP + OWN),
                Row("included by a global", "<Shop.Cards.card hr<caret>ef=\"x\" />"),
                Row("undeclared", "<Shop.Cards.card no<caret>pe=\"x\" />"),
                Row("special", "<Shop.Cards.card :i<caret>f={true} />"),
                Row("component's on its slot", "<Shop.Cards.card><:top to<caret>ne=\"plain\">x</:top></Shop.Cards.card>"),
                Row("HTML tag's", "<div to<caret>ne=\"plain\"></div>"),
                Row("undeclared slot", "<Shop.Cards.card><:to<caret>ne>x</:tone></Shop.Cards.card>"),
                Row("slot of no component found", "<Shop.Cards.nope><:to<caret>p></:top></Shop.Cards.nope>"),
                Row("slot in an HTML tag", "<Shop.Cards.card><div><:to<caret>p></:top></div></Shop.Cards.card>"),
                Row("reserved slot", "<Shop.Cards.card><:inner<caret>_block>x</:inner_block></Shop.Cards.card>"),
                ask = ::goTo,
            ) ?: return

            assertEquals(
                "expander on: $on",
                """
                attribute: cards.ex:5
                attribute without a value: cards.ex:7
                attribute with braces: cards.ex:8
                imported component's: core_components.ex:100
                own component's: own.ex:4
                below its template's macro: own.ex:4
                above its template's macro: own.ex:3
                slot: cards.ex:10
                slot, end tag: cards.ex:10
                imported component's slot: core_components.ex:357
                slot's attribute: cards.ex:11
                after a stop: core_components.ex:100
                included by a global: none
                undeclared: none
                special: none
                component's on its slot: none
                HTML tag's: none
                undeclared slot: itself
                slot of no component found: itself
                slot in an HTML tag: itself
                reserved slot: itself
                """.trimIndent(),
                gone,
            )
        }
    }

    /** From the declaration and from a use, in the module, in another and in a template of it; none can be renamed. */
    fun testUsages() {
        for (on in listOf(false, true)) for (host in Host.entries) {
            shop(on) ?: return
            val own = written(Row("", PANEL_TAGS, PANEL), host)
            val module = moduleIn(own)
            val other = written(Row("", "<$module.panel variant=\"b\"><:header side=\"c\">x</:header></$module.panel>", ""), host)
            val (from, elsewhere) = listOf(own, other).map { if (host == Host.SIGIL) it else "${it.removeSuffix(".ex")}/page.html.heex" }
            val (at, atOther) = listOf(from, elsewhere).map { "${it.substringAfterLast('/')}:" }

            val listed = listOf(
                Triple(own, Host.FILE, "attr :vari<caret>ant, :string\n  slot :header"),
                Triple(own, Host.FILE, "attr <caret>:variant, :string\n  slot :header"),
                Triple(from, host, "panel vari<caret>ant="),
                Triple(own, Host.FILE, "slot :head<caret>er"),
                Triple(from, host, "<:head<caret>er"),
                Triple(from, host, "</:head<caret>er"),
                Triple(own, Host.FILE, "attr :si<caret>de"),
                Triple(from, host, "si<caret>de="),
                Triple(own, Host.FILE, "attr :sa<caret>me"),
                Triple(own, Host.FILE, "slot :sa<caret>me"),
                Triple(own, Host.FILE, "attr :vari<caret>ant, :string\n  def other"),
            ).joinToString("\n") { (path, asked, marked) ->
                caretIn(path, marked)
                val offered = offeredActions(asked)
                val listed = if (offered.endsWith("usages 1")) "$offered: ${usages().replace(Regex(":\\d+ "), ":")}" else offered
                // Reopened with the caret in its `~H`, the module would be given as that fragment.
                InjectedLanguageEditorUtil.getTopLevelEditor(myFixture.editor).caretModel.moveToOffset(0)

                listed
            }

            val variant = "rename 0, usages 1: ${at}variant, ${atOther}variant"
            val header = "rename 0, usages 1: ${at}header, ${at}header, ${atOther}header, ${atOther}header"
            val side = "rename 0, usages 1: ${at}side, ${atOther}side"
            assertEquals(
                "expander on: $on, $host",
                listOf(
                    variant, variant, variant, header, header, header, side, side, "rename 0, usages 1: ${at}same",
                    "rename 0, usages 1: ${at}same, ${at}same", "rename 0, usages 1: ${at}variant",
                ).joinToString("\n"),
                listed,
            )
        }
    }

    /** What isn't declared is searched for from nowhere. */
    fun testUsagesOfWhatIsNotDeclared() {
        for (on in listOf(false, true)) {
            val offered = answers(
                on,
                Row("attribute", "<Shop.Cards.card no<caret>pe=\"x\" />"),
                Row("included by a global", "<Shop.Cards.card hr<caret>ef=\"x\" />"),
                Row("special", "<Shop.Cards.card :i<caret>f={true} />"),
                Row("slot", "<Shop.Cards.card><:to<caret>ne>x</:tone></Shop.Cards.card>"),
                ask = ::offeredActions,
            ) ?: return

            assertEquals(
                "expander on: $on",
                listOf("attribute", "included by a global", "special", "slot").joinToString("\n") { "$it: rename 0, usages 0" },
                offered,
            )
        }
    }

    /** An `attr` or `slot` that names nothing found may not be Phoenix's, so it is a place to go and nothing Find Usages starts from. */
    fun testUsagesOfWhatMayNotBeDeclared() {
        val attribute = "  attr :tone, :string\n  def card(assigns), do: assigns\nend\n"
        val slot = "  slot :top do\n    attr :side, :string\n  end\n  def card(assigns), do: assigns\nend\n"
        shop(false) ?: return
        for ((name, body) in listOf("attribute" to attribute, "slot" to slot)) {
            demoFile("lib/shop/read_$name.ex", "defmodule Shop.Read.${name.replaceFirstChar(Char::uppercase)} do\n  use Phoenix.Component\n$body")
            demoFile("lib/shop/unread_$name.ex", "defmodule Shop.Unread.${name.replaceFirstChar(Char::uppercase)} do\n$body")
        }
        for (on in listOf(false, true)) {
            val fromTags = answers(
                on,
                *listOf("Read", "Unread").flatMap { module ->
                    listOf(
                        Row("$module tone", "<Shop.$module.Attribute.card to<caret>ne=\"a\" />"),
                        Row("$module top", "<Shop.$module.Slot.card><:to<caret>p side=\"b\">x</:top></Shop.$module.Slot.card>"),
                        Row("$module side", "<Shop.$module.Slot.card><:top si<caret>de=\"b\">x</:top></Shop.$module.Slot.card>"),
                    )
                }.toTypedArray(),
            ) { host -> "${offeredActions(host)}, ${landed()}" }
            val fromDeclarations = listOf("read", "unread").joinToString("\n") { file ->
                listOf("attribute" to "attr :to<caret>ne", "slot" to "slot :to<caret>p", "slot" to "attr :si<caret>de").joinToString(prefix = "$file: ") { (name, marked) ->
                    caretIn("lib/shop/${file}_$name.ex", marked)
                    offeredActions(Host.FILE)
                }
            }

            assertEquals(
                "expander on: $on",
                """
                Read tone: rename 0, usages 1, read_attribute.ex:3
                Read top: rename 0, usages 1, read_slot.ex:3
                Read side: rename 0, usages 1, read_slot.ex:4
                Unread tone: rename 0, usages 0, unread_attribute.ex:2
                Unread top: rename 0, usages 0, unread_slot.ex:2
                Unread side: rename 0, usages 0, unread_slot.ex:3
                read: rename 0, usages 1, rename 0, usages 1, rename 0, usages 1
                unread: rename 0, usages 0, rename 0, usages 0, rename 0, usages 0
                """.trimIndent(),
                "$fromTags\n$fromDeclarations",
            )
        }
    }

    /**
     * Below a statement the run stops at, an `attr` or a `slot` is whatever the project has of the name: Phoenix's where no
     * other macro is found, as a function of the name declares nothing. An `attr` in a `slot`'s block is as certain as both.
     */
    fun testUsagesBelowAStop() {
        shop(true) ?: return
        demoFile(
            "lib/shop/below.ex",
            "defmodule Shop.Below do\n  nothing_here()\n  use Phoenix.Component\n  attr :tone, :string\n  slot :top do\n    attr :side, :string\n  end\n" +
                "  def card(assigns), do: assigns\nend\n",
        )
        val card = "<Shop.Below.card tone=\"a\"><:top side=\"b\">x</:top></Shop.Below.card>"
        val offered = {
            val fromTags = answers(
                true,
                *listOf("tone", "top", "side").map { Row(it, card.replaceFirst(it, it.replaceRange(2, 2, "<caret>"))) }.toTypedArray(),
            ) { host -> "${offeredActions(host)}, ${landed()}" }
            val fromDeclarations = listOf("attr :to<caret>ne", "slot :to<caret>p", "attr :si<caret>de").joinToString { marked ->
                caretIn("lib/shop/below.ex", marked)
                offeredActions(Host.FILE)
            }

            "$fromTags\n$fromDeclarations"
        }

        assertEquals(
            """
            tone: rename 0, usages 1, below.ex:4
            top: rename 0, usages 1, below.ex:5
            side: rename 0, usages 1, below.ex:6
            rename 0, usages 1, rename 0, usages 1, rename 0, usages 1
            """.trimIndent(),
            offered(),
        )

        demoFile(
            "lib/shop/libraries.ex",
            "defmodule Shop.Surface do\n  defmacro slot(name, opts \\\\ []), do: {name, opts}\nend\n\n" +
                "defmodule Shop.Jumper do\n  def attr(name, opts), do: {name, opts}\nend\n",
        )
        assertEquals(
            """
            tone: rename 0, usages 1, below.ex:4
            top: rename 0, usages 0, below.ex:5
            side: rename 0, usages 0, below.ex:6
            rename 0, usages 1, rename 0, usages 0, rename 0, usages 0
            """.trimIndent(),
            offered(),
        )
    }

    private fun moduleIn(path: String): String = psi(path).text.substringAfter("defmodule ").substringBefore(" do")

    private companion object {
        const val PANEL = "  attr :variant, :string\n  slot :header do\n    attr :side, :string\n  end\n  attr :same, :string\n  slot :same\n" +
            "  def panel(assigns), do: ~H\"<p></p>\"\n  attr :variant, :string\n  def other(assigns), do: ~H\"<p></p>\"\n"
        const val PANEL_TAGS = "<.panel variant=\"a\" same=\"d\"><:header side=\"c\">x</:header><:same>y</:same></.panel><.other variant=\"e\" /><p title=\"variant\"></p>"
    }
}
