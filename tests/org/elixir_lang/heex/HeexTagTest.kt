package org.elixir_lang.heex

import com.intellij.lang.injection.InjectedLanguageManager
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.psi.PsiDocumentManager
import com.intellij.psi.search.GlobalSearchScope
import com.intellij.psi.util.PsiTreeUtil
import org.elixir_lang.code_insight.renameTargetAtCaret
import org.elixir_lang.code_insight.singleTargetPsiUsagesAtCaretInScope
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

    /** `Badge` is the module an `alias` in the template names, over the one the module's `alias` does. */
    fun testUsagesOfAModuleTheTemplateAliases() {
        for (on in listOf(false, true)) for ((written, name) in listOf("" to "Badge", ", as: C" to "C")) {
            shop(on) ?: return
            for (host in Host.entries) {
                val (app, other) = aliased(host, written, name)
                val at = if (host == Host.SIGIL) "used.ex:7" else "used.html.heex:1"
                val module = listOf("$at ${app.uppercase()}.Badge") + List(if (name == "C") 0 else 3) { "$at Badge" }
                val function = listOf("show", "$name.show", "$name.show").map { "$at $it" }

                assertEquals(
                    "expander on: $on, $host, as $name",
                    listOf(module.joinToString(), function.joinToString(), "used.ex:3 ${other.uppercase()}.Badge").joinToString("\n"),
                    listOf("$app.ex" to "${app.uppercase()}.Bad<caret>ge", "$app.ex" to "def sh<caret>ow", "$other.ex" to "${other.uppercase()}.Bad<caret>ge")
                        .joinToString("\n") { (file, marked) -> caretIn("lib/$file", marked).let { usages() } },
                )
            }
        }
    }

    fun testRenameOfAModuleTheTemplateAliases() {
        for (on in listOf(false, true)) for ((written, name) in listOf("" to "Badge", ", as: C" to "C")) for (host in Host.entries) {
            shop(on) ?: return
            val (app, _, path) = aliased(host, written, name)
            caretIn("lib/$app.ex", "${app.uppercase()}.Bad<caret>ge")

            myFixture.renameTargetAtCaret("${app.uppercase()}.Chip")

            val renamed = if (name == "C") "C" else "Chip"
            assertEquals(
                "expander on: $on, $host",
                "<% alias ${app.uppercase()}.Chip$written %>{$renamed.show(%{})}<$renamed.show>b</$renamed.show>",
                textOf(path).lines().first { "show" in it }.trim(),
            )
        }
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

    /** What Find Usages at the caret lists in the project: each usage's file, line and text. */
    @Suppress("UnstableApiUsage")
    private fun usages(): String {
        val injection = InjectedLanguageManager.getInstance(project)

        return myFixture.singleTargetPsiUsagesAtCaretInScope(project, GlobalSearchScope.projectScope(project))
            .filterNot { it.declaration }
            .map { usage ->
                val top = injection.getTopLevelFile(usage.file)
                val at = injection.injectedToHost(usage.file, usage.range)

                Triple(top.name, at.startOffset, "${lineOfUsage(top to at)} ${at.subSequence(top.viewProvider.contents)}")
            }
            .sortedWith(compareBy({ it.first }, { it.second }))
            .joinToString { it.third }
    }

    private fun textOf(path: String): String {
        PsiDocumentManager.getInstance(project).commitAllDocuments()

        return FileDocumentManager.getInstance().getDocument(file(path))!!.text
    }

    private var pairs = 0

    /**
     * Two `Badge` modules, the first aliased in the template, by [written], and the second in the module that holds it, each
     * called [name]: their files' names, and the path of the file the template is in.
     */
    private fun aliased(host: Host, written: String, name: String): Triple<String, String, String> {
        val n = ++pairs
        val app = "ma$n"
        val other = "mo$n"
        for (it in listOf(app, other)) {
            demoFile("lib/$it.ex", "defmodule ${it.uppercase()}.Badge do\n  use Phoenix.Component\n  def show(assigns), do: ~H\"<b></b>\"\nend\n")
        }
        val markup = "<% alias ${app.uppercase()}.Badge$written %>{$name.show(%{})}<$name.show>b</$name.show>"
        val head = "defmodule Used$n do\n  use Phoenix.Component\n  alias ${other.uppercase()}.Badge$written\n"
        val path = if (host == Host.SIGIL) "lib/used$n/used.ex" else "lib/used$n/used/used.html.heex"
        if (host == Host.SIGIL) {
            demoFile(path, "$head\n  def page(assigns) do\n    ~H\"\"\"\n    $markup\n    \"\"\"\n  end\nend\n")
        } else {
            demoFile(path, markup)
            demoFile("lib/used$n/used.ex", "$head  embed_templates \"used/*\"\nend\n")
        }

        return Triple(app, other, path)
    }
}
