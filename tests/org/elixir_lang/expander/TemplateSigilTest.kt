package org.elixir_lang.expander

import com.intellij.lang.injection.InjectedLanguageManager
import com.intellij.openapi.util.TextRange
import com.intellij.psi.PsiFile
import com.intellij.testFramework.fixtures.CodeInsightTestFixture
import com.intellij.testFramework.fixtures.impl.CodeInsightTestFixtureImpl
import com.intellij.testFramework.fixtures.impl.CodeInsightTestFixtureImpl.SelectionAndCaretMarkupApplyPolicy.UPDATE_DOCUMENT_AND_LEAVE_IT_DIRTY
import org.elixir_lang.code_insight.lineAt
import org.elixir_lang.code_insight.location
import org.elixir_lang.code_insight.usageViewUsagesAtCaret
import org.elixir_lang.declaration.enableExpander
import org.elixir_lang.declaration.enableHtmlInjection
import org.elixir_lang.model.psi.config.caret

/**
 * Elixir inside a `~H` answers from the run of the module that compiles it, at the sigil, with "Run the expander" on. The
 * hosts are the Phoenix project [PhoenixRouterFixture.demo]'s own; on a leg other than its lock's these tests assert
 * nothing.
 */
class TemplateSigilTest : LegSdkFixtureTestCase() {
    /** `@flash` in a `~H` is an assign, not a call of `flash/1`: only the `<.flash>` tags are uses. */
    fun testFindUsagesOfAComponentListsNoAssignOfItsName() {
        demo() ?: return
        caretIn(CORE_COMPONENTS, "def fla<caret>sh(assigns)")

        assertEquals(
            listOf(88, 89, 91, 104, 106, 119).map { "layouts.ex:$it" },
            myFixture.usages().map(::lineOfUsage).sortedBy { it.substringAfter(':').toInt() },
        )
    }

    /** `@title` in the `~H` of a module that defines `title/0` is an assign too. */
    fun testFindUsagesOfAFunctionListsNoAssignOfItsName() {
        demo() ?: return
        val file = host("<p>{@title}{title()}</p>", body = "def title, do: 1")
        caretIn(CALLER, "def ti<caret>tle,")

        assertEquals(listOf(file to TextRange.from(file.text.indexOf("title()"), 5)), myFixture.usages())
    }

    /** `@x` in a module that defines `x/0` reads an attribute, and calls nothing. */
    fun testFindUsagesOfAFunctionListsNoAttributeOfItsName() {
        enableExpander(myFixture.testRootDisposable)
        caller("defmodule A do\n  @x 1\n  def x, do: @x\n  def y, do: x()\nend\n")
        caretIn(CALLER, "def <caret>x,")

        assertEquals("caller.ex:4", myFixture.usages().joinToString("\n", transform = ::lineOfUsage))
    }

    /** `lib/caller.ex`: a module of the demo's HTML helpers, [setup] and [body], whose `render/1` is a `~H` of [template]. */
    private fun host(template: String, setup: String = "", body: String = ""): PsiFile =
        demoFile(
            CALLER,
            "defmodule Host do\n  use DemoWeb, :html\n  @debug_heex_annotations false\n  $setup\n\n" +
                "  def render(assigns) do\n    ~H\"\"\"\n    $template\n    \"\"\"\n  end\n\n  $body\nend\n",
        )

    /** The demo's files as the module's, with the expander and `~H` injection on; `null` on a leg other than its lock's. */
    private fun demo(): PhoenixRouterFixture.Compiled? =
        phoenixDemo()?.also {
            (myFixture as CodeInsightTestFixtureImpl).setSelectionAndCaretMarkupApplyPolicy(UPDATE_DOCUMENT_AND_LEAVE_IT_DIRTY)
            enableExpander(myFixture.testRootDisposable)
            enableHtmlInjection(myFixture.testRootDisposable)
        }

    /** Opens [path] with the caret in [marked]. */
    private fun caretIn(path: String, marked: String) = myFixture.caret(file(path), marked)

    /** What Find Usages at the caret lists, one in a template as its file on disk holds it. */
    private fun CodeInsightTestFixture.usages(): List<Pair<PsiFile, TextRange>> {
        val injection = InjectedLanguageManager.getInstance(project)

        return usageViewUsagesAtCaret(project) { it.singleOrNull() }.map { (used, range) -> injection.getTopLevelFile(used) to injection.injectedToHost(used, range) }
    }

    private fun lineOfUsage(usage: Pair<PsiFile, TextRange>): String = lineAt(usage.first, usage.second.startOffset).location

    private companion object {
        const val CORE_COMPONENTS = "lib/demo_web/components/core_components.ex"
    }
}
