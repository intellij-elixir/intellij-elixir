package org.elixir_lang.heex

import com.intellij.psi.util.PsiTreeUtil
import org.elixir_lang.declaration.Resolved
import org.elixir_lang.declaration.Use
import org.elixir_lang.expander.ExpanderSourceRows.locationOf
import org.elixir_lang.expander.ExpanderSourceRows.read
import org.elixir_lang.psi.call.Call

/**
 * `<.button>` and `<Layouts.app>` name what `button(assigns)` and `Layouts.app(assigns)` would, called where the tag is
 * written, with "Run the expander" on and off, in a `~H` and in a template file.
 */
class HeexTagTest : HeexShopTestCase() {
    /** `{own(%{})}` beside the tags, and `{form_part(%{})}`, whose head a macro writes too. */
    fun testACallInTheTemplateGoesToTheSameFunction() {
        val gone = answers(
            true,
            Row("own", "{ow<caret>n(%{})}"),
            Row("written below its template's macro", "{form<caret>_part(%{kind: 1})}", EMBEDS + FORM_PART),
            ask = ::goTo,
        ) ?: return

        assertEquals("own: own.ex:5\nwritten below its template's macro: own.ex:5", gone)
    }

    /** A delegation a macro writes comes before what it delegates to, which is written: another function's head. */
    fun testAPlacedDelegationComesBeforeItsTarget() {
        demo() ?: return
        demoFile("lib/target.ex", "defmodule OdTarget do\n  def show(x), do: x\nend\n")
        demoFile(
            "lib/macro.ex",
            "defmodule OdMacro do\n  defmacro __using__(_) do\n    quote do\n      defdelegate show(x), to: OdTarget\n    end\n  end\nend\n",
        )
        demoFile("lib/use.ex", "defmodule OdUse do\n  use OdMacro\n  def go, do: show(1)\nend\n")
        caretIn("lib/use.ex", "do: sh<caret>ow(1)")
        val call = PsiTreeUtil.getParentOfType(myFixture.file.findElementAt(myFixture.caretOffset), Call::class.java)!!

        val results = read { Resolved.results(Resolved.projection(Use.of(call)!!, false)).map { locationOf(it.element!!) } }

        assertEquals(listOf("macro.ex:4", "target.ex:2"), results)
    }
}
