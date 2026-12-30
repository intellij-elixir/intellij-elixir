package org.elixir_lang.expander

import com.intellij.codeInsight.lookup.LookupManager
import com.intellij.lang.injection.InjectedLanguageManager
import com.intellij.openapi.util.TextRange
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiManager
import com.intellij.psi.xml.XmlTag
import com.intellij.testFramework.fixtures.CodeInsightTestFixture
import com.intellij.testFramework.fixtures.impl.CodeInsightTestFixtureImpl
import com.intellij.testFramework.fixtures.impl.CodeInsightTestFixtureImpl.SelectionAndCaretMarkupApplyPolicy.UPDATE_DOCUMENT_AND_LEAVE_IT_DIRTY
import org.elixir_lang.code_insight.completion.INDEX_ONLY
import org.elixir_lang.code_insight.completion.shownLookup
import org.elixir_lang.code_insight.completion.shownLookupStrings
import org.elixir_lang.code_insight.lineAt
import org.elixir_lang.code_insight.location
import org.elixir_lang.code_insight.usageViewUsagesAtCaret
import org.elixir_lang.declaration.enableExpander
import org.elixir_lang.expander.ExpanderSourceRows.locationOf
import org.elixir_lang.expander.ExpanderSourceRows.read
import org.elixir_lang.inspection.UnresolvableModuleQualifier
import org.elixir_lang.model.psi.config.caret

/**
 * Elixir in a template of the Phoenix project [PhoenixRouterFixture.demo], with "Run the expander" on; on a leg other than
 * its lock's [demo] gives `null`.
 */
abstract class DemoTemplateTestCase : LegSdkFixtureTestCase() {
    /** The demo's files as the module's, with the expander on; `null` on a leg other than its lock's. */
    internal fun demo(): PhoenixRouterFixture.Compiled? =
        phoenixDemo()?.also {
            (myFixture as CodeInsightTestFixtureImpl).setSelectionAndCaretMarkupApplyPolicy(UPDATE_DOCUMENT_AND_LEAVE_IT_DIRTY)
            enableExpander(myFixture.testRootDisposable)
        }

    protected fun psi(path: String): PsiFile = PsiManager.getInstance(project).findFile(file(path))!!

    /** Opens [path] with the caret in [marked]. */
    protected fun caretIn(path: String, marked: String) = myFixture.caret(file(path), marked)

    /** Writes `First.Repo` and `Second.Repo`, whose `all/0` is on line 2 of each file. */
    protected fun repos(): List<PsiFile> =
        listOf("First", "Second").map { demoFile("lib/${it.lowercase()}.ex", "defmodule $it.Repo do\n  def all, do: 1\nend\n") }

    /** Writes `Formats`, whose `fmt/1` is on line 2. */
    protected fun formats(): PsiFile = demoFile(FORMATS, "defmodule Formats do\n  def fmt(item), do: item\nend\n")

    /**
     * Where Go To Declaration at the caret lands: each target's file and line, `itself` for a tag that names nothing, and
     * what is written there for a decompiled `.beam`'s.
     */
    protected fun landed(): String =
        destinationsAtCaret({ target ->
            when {
                target is XmlTag || target.parent is XmlTag -> "itself"
                ".beam" in target.containingFile.name ->
                    "${target.containingFile.name.substringBefore(".decompiled")} ${target.text.lineSequence().first()}"
                else -> locationOf(target)
            }
        }).replace("\n", ", ")

    protected fun lineOfFmt(file: PsiFile): String = lineAt(file, file.text.indexOf("def fmt")).location

    /** What completion offers at the caret, its list then closed. */
    protected fun shown(): List<String> = myFixture.shownLookupStrings().also { LookupManager.hideActiveLookup(project) }

    /** The items named [name] completion offers at the caret, each `in scope` or `index only`, with where it is defined. */
    protected fun offered(name: String): List<String> =
        myFixture.shownLookup().items.filter { it.lookupString == name }.map { item ->
            "${if (item.getUserData(INDEX_ONLY) == null) "in scope" else "index only"} ${read { item.psiElement?.let(::locationOf) }}"
        }

    /**
     * Completion at `Repo.a`, below a macro that aliases it, offers `Second.Repo`'s `all`, in the template [write] puts in
     * the file at [path]; with [afterAnother], after a completion in the macro's argument, which reads the macro with what
     * completion writes at the caret there.
     */
    protected fun assertOffersSecondRepo(path: String, afterAnother: Boolean, write: (template: String) -> Unit) {
        demo() ?: return
        repos().forEach(::held)
        held(demoFile(HELPERS, HELPERS_TEXT))
        write("<% Helpers.install(Second.Repo) %><%= Repo.a() %>")
        myFixture.openFileInEditor(file(path))
        val afterAll = myFixture.editor.document.text.indexOf("Repo.a()") + "Repo.a".length
        if (afterAnother) {
            myFixture.editor.caretModel.moveToOffset(afterAll - ") %><%= Repo.a".length)
            myFixture.shownLookup()
            LookupManager.hideActiveLookup(project)
        }
        myFixture.editor.caretModel.moveToOffset(afterAll)

        assertEquals(listOf("in scope second.ex:2"), offered("all"))
    }

    /** Each module in the editor's file that the inspection reports. */
    protected fun unresolvedModules(): List<String> {
        myFixture.enableInspections(UnresolvableModuleQualifier::class.java)

        return myFixture.doHighlighting().filter { it.inspectionToolId == "UnresolvableModuleQualifier" }.map { it.text }
    }

    /** What Find Usages at the caret lists, one in a template as its file on disk holds it. */
    protected fun CodeInsightTestFixture.usages(): List<Pair<PsiFile, TextRange>> {
        val injection = InjectedLanguageManager.getInstance(project)

        return usageViewUsagesAtCaret(project) { it.singleOrNull() }.map { (used, range) ->
            injection.getTopLevelFile(used) to injection.injectedToHost(used, range)
        }
    }

    protected fun lineOfUsage(usage: Pair<PsiFile, TextRange>): String = lineAt(usage.first, usage.second.startOffset).location

    protected companion object {
        const val FORMATS = "lib/formats.ex"
        const val HELPERS = "lib/helpers.ex"
        const val HELPERS_TEXT = "defmodule Helpers do\n  defmacro install_alias, do: quote(do: alias(Second.Repo))\n" +
            "  defmacro install(module), do: quote(do: alias(unquote(module), as: Repo))\n" +
            "  defmacro install_with(value) do\n    quote do\n      alias Second.Repo\n      unquote(value)\n    end\n  end\n" +
            "  defmacro same(x), do: x\n  def none, do: nil\nend\n"
    }
}
