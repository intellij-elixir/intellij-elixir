package org.elixir_lang.heex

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
}
