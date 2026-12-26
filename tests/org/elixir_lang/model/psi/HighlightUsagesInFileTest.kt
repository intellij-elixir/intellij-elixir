@file:Suppress("UnstableApiUsage")

package org.elixir_lang.model.psi

import com.intellij.find.usages.api.PsiUsage
import com.intellij.ide.impl.HeadlessDataManager
import com.intellij.lang.injection.InjectedLanguageManager
import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.openapi.actionSystem.IdeActions
import com.intellij.openapi.application.ReadAction
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.util.TextRange
import com.intellij.psi.PsiFile
import com.intellij.psi.search.GlobalSearchScope
import com.intellij.psi.search.LocalSearchScope
import com.intellij.psi.search.SearchScope
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.testFramework.fixtures.CodeInsightTestFixture
import org.elixir_lang.code_insight.renameTargetDirectly
import org.elixir_lang.code_insight.renameTargetsAtCaret
import org.elixir_lang.code_insight.searchTargetsAtCaret
import org.elixir_lang.code_insight.singleTargetPsiUsagesAtCaretInScope
import org.elixir_lang.code_insight.usageViewUsagesAtCaret
import org.elixir_lang.declaration.ExpanderSettingTestCase
import org.elixir_lang.heex.reference.heexSigilModuleText
import org.elixir_lang.injection.ElixirSigilInjector
import org.elixir_lang.psi.call.Call
import java.io.File
import java.util.concurrent.Callable

/**
 * Highlight Usages in File and Find Usages limited to a scope find a usage only where the scope holds it: a target
 * declared in another file is not marked in the caller's editor, while rename still renames the declaration.
 */
class HighlightUsagesInFileTest : ExpanderSettingTestCase() {
    override fun setUp() {
        super.setUp()
        HeadlessDataManager.fallbackToProductionDataManager(myFixture.testRootDisposable)
    }

    fun testACallIntoAnotherFileMarksOnlyTheCall() {
        callIntoAnotherFile()

        assertEquals(listOf("far"), myFixture.highlightUsagesInFileByAction())
    }

    fun testADeclarationPastTheCallersEndThrowsNothing() {
        myFixture.addFileToProject(
            "lib/b.ex",
            "defmodule Bshort do\n" +
                (1..8).joinToString("") { "  def padding$it, do: :padding_padding_padding\n" } +
                "  def far(x), do: x\nend\n"
        )
        myFixture.configureByText("a.ex", CALLER)

        assertEquals(listOf("far"), myFixture.highlightUsagesInFileByAction())
    }

    fun testACallToACallbackImplementationMarksOnlyTheCall() {
        myFixture.addFileToProject("lib/beh.ex", "defmodule Beh do\n  @callback run(term) :: term\nend\n")
        myFixture.addFileToProject("lib/impl.ex", "defmodule Impl do\n  @behaviour Beh\n\n  def run(x), do: x\nend\n")
        myFixture.configureByText("a.ex", "defmodule A do\n  def g, do: Impl.<caret>run(1)\nend\n")

        assertEquals(listOf("run"), myFixture.highlightUsagesInFileByAction())
    }

    fun testACallToADelegationMarksOnlyTheCall() {
        myFixture.addFileToProject("lib/b.ex", "defmodule B do\n  def far(x), do: x\nend\n")
        myFixture.addFileToProject("lib/d.ex", "defmodule D do\n  defdelegate far(x), to: B\nend\n")
        myFixture.configureByText("a.ex", "defmodule A do\n  def g, do: D.<caret>far(1)\nend\n")

        assertEquals(listOf("far"), myFixture.highlightUsagesInFileByAction())
    }

    /** As `Enum.to_list(1..arity//1)` (Elixir v1.20.4 `exception.ex:2696`), a call of `Kernel`'s `..//` written at its `//`. */
    fun testASteppedRangesStepMarksTheStep() {
        myFixture.addFileToProject("lib/kernel.ex", "defmodule Kernel do\n  defmacro first..last//step do\n    {first, last, step}\n  end\nend\n")
        myFixture.configureByText("a.ex", "defmodule E do\n  def args(arity), do: Enum.to_list(1..arity/<caret>/1)\nend\n")

        assertEquals(listOf("//"), myFixture.highlightUsagesInFileByAction())
    }

    /**
     * Kernel's `defmacro defguard(guard)` (Elixir v1.20.4 `kernel.ex:5917`): its head `defguard(guard)` is named like a
     * definer but declares nothing, so `guard` is a parameter, used in the body.
     */
    fun testAParameterOfAMacroNamedLikeADefinerMarksItsUse() {
        myFixture.configureByText(
            "kernel.ex",
            "defmodule Kernel do\n  defmacro defguard(gu<caret>ard) do\n    define_guard(:defmacro, guard, __CALLER__)\n  end\nend\n"
        )

        assertEquals(listOf("guard", "guard"), myFixture.highlightUsagesInFileByAction())
    }

    /**
     * Kernel's `defmacro defdelegate(funs, opts)` (Elixir v1.20.4 `kernel.ex:6204`): its head `defdelegate(funs, opts)`
     * is named like a delegation but declares nothing, so `funs` is a parameter, used in the body.
     */
    fun testAParameterOfAMacroNamedLikeADelegationMarksItsUse() {
        myFixture.configureByText(
            "kernel.ex",
            "defmodule Kernel do\n  defmacro defdelegate(fu<caret>ns, opts) do\n    Macro.escape(funs, unquote: true)\n  end\nend\n"
        )

        assertEquals(listOf("funs", "funs"), myFixture.highlightUsagesInFileByAction())
    }

    /**
     * Kernel's `defmacro defexception(fields)` (Elixir v1.20.4 `kernel.ex:5692`): its head `defexception(fields)` is
     * named like an exception but declares nothing, so `fields` is a parameter, used in the body.
     */
    fun testAParameterOfAMacroNamedLikeAnExceptionMarksItsUse() {
        myFixture.configureByText(
            "kernel.ex",
            "defmodule Kernel do\n  defmacro defexception(fi<caret>elds) do\n    quote bind_quoted: [fields: fields] do\n    end\n  end\nend\n"
        )

        assertEquals(listOf("fields", "fields"), myFixture.highlightUsagesInFileByAction())
    }

    fun testFindUsagesInTheCallersFileFindsNothingElsewhere() {
        callIntoAnotherFile()
        val file = myFixture.file

        for (scope in listOf(LocalSearchScope(file), GlobalSearchScope.fileScope(file))) {
            val usages = myFixture.singleTargetPsiUsagesAtCaretInScope(project, scope).map { describeUsage(it) }

            assertTrue("$scope: every usage in a.ex, got $usages", usages.all { it.startsWith("a.ex:") })
            assertTrue("$scope: the call is among $usages", "a.ex:2:far" in usages)

            val listed = usageViewAtCaret(scope)
            assertTrue("$scope: every listed usage in a.ex, got $listed", listed.all { it.startsWith("a.ex:") })
            assertTrue("$scope: the call is listed in $listed", "a.ex:2:far" in listed)
        }
    }

    fun testFindUsagesInAPartOfTheFileFindsNoAttributeWriteOutsideIt() {
        myFixture.configureByText("a.ex", "defmodule A do\n  @attr 1\n  def f, do: @attr\n  @attr 2\n  def g, do: @a<caret>ttr\nend\n")
        val defG = ReadAction.nonBlocking(Callable {
            PsiTreeUtil.getParentOfType(myFixture.file.findElementAt(myFixture.file.text.indexOf("def g")), Call::class.java)!!
        }).executeSynchronously()

        assertEquals(
            listOf("a.ex:5:attr"),
            myFixture.singleTargetPsiUsagesAtCaretInScope(project, LocalSearchScope(defG)).map { describeUsage(it) }
        )
        assertEquals(listOf("a.ex:5:attr"), usageViewAtCaret(LocalSearchScope(defG)))
    }

    fun testFindUsagesFromALaterAttributeWriteListsEveryWriteAndRead() {
        myFixture.configureByText(
            "usages_module_attribute_declaration.ex",
            File("testData/org/elixir_lang/model/psi/module_attribute/usages_module_attribute_declaration.ex")
                .readText()
                .replace("<caret>", "")
                .replace("@module_attribute 2", "@module_<caret>attribute 2")
        )

        val usages = myFixture.singleTargetPsiUsagesAtCaretInScope(project, myFixture.platformFindUsagesScope()).map { describeUsage(it) }

        assertEquals(
            listOf(
                "usages_module_attribute_declaration.ex:2:module_attribute",
                "usages_module_attribute_declaration.ex:3:module_attribute",
                "usages_module_attribute_declaration.ex:4:module_attribute (declaration)",
                "usages_module_attribute_declaration.ex:6:module_attribute"
            ),
            usages.sorted()
        )
        assertEquals(
            listOf(
                "usages_module_attribute_declaration.ex:2:module_attribute",
                "usages_module_attribute_declaration.ex:3:module_attribute",
                "usages_module_attribute_declaration.ex:6:module_attribute"
            ),
            usageViewAtCaret(myFixture.platformFindUsagesScope())
        )
    }

    fun testACallInsideATemplateSigilIsMarked() {
        templateSigilInjection()
        myFixture.configureByText(
            "test.ex",
            heexSigilModuleText(
                entranceModuleText = HEEX_ENTRANCE.readText().trimEnd('\n'),
                heexBody = HEEX_BODY.readText().trimEnd('\n'),
            )
        )

        assertEquals(listOf("some_function", "some_function"), myFixture.highlightUsagesInFileByAction())
    }

    fun testFindUsagesOnAVariableInATemplateFindsItsUses() {
        templateSigilInjection()
        myFixture.configureByText(
            "test.ex",
            "defmodule A do\n" +
                "  def render(assigns) do\n" +
                "    ~H'''\n" +
                "    <li :for={<caret>x <- @items}>{x}</li>\n" +
                "    '''\n" +
                "  end\n" +
                "end\n"
        )

        assertEquals(
            listOf("test.ex:4:x", "test.ex:4:x (declaration)"),
            myFixture.singleTargetPsiUsagesAtCaretInScope(project, myFixture.platformFindUsagesScope()).map { describeUsage(it) }.sorted()
        )
        assertEquals(listOf("test.ex:4:x"), usageViewAtCaret(myFixture.platformFindUsagesScope()))
    }

    fun testFindUsagesOnAVariableInADocumentationExampleFindsItsUses() {
        myFixture.configureByText(
            "a.ex",
            "defmodule A do\n" +
                "  @doc \"\"\"\n" +
                "  Example:\n" +
                "\n" +
                "      y = 1\n" +
                "      <caret>y + 1\n" +
                "  \"\"\"\n" +
                "  def f, do: :ok\n" +
                "end\n"
        )

        assertEquals(
            listOf("a.ex:5:y (declaration)", "a.ex:6:y"),
            myFixture.singleTargetPsiUsagesAtCaretInScope(project, myFixture.platformFindUsagesScope()).map { describeUsage(it) }.sorted()
        )
        assertEquals(listOf("a.ex:6:y"), usageViewAtCaret(myFixture.platformFindUsagesScope()))
    }

    fun testARenameScopedToTheCallersFileStillRenamesTheDeclaration() {
        callIntoAnotherFile()
        val target = myFixture.renameTargetsAtCaret().single()

        myFixture.renameTargetDirectly(target, "near", GlobalSearchScope.fileScope(myFixture.file))

        assertTrue(
            "b.ex reads def near(x)",
            FileDocumentManager.getInstance().getDocument(myFixture.findFileInTempDir("lib/b.ex"))!!.text.contains("def near(x)")
        )
    }

    /** What the Find Usages tool window lists in [scope], each as [describeRange]. */
    private fun usageViewAtCaret(scope: SearchScope): List<String> {
        val found = myFixture.usageViewUsagesAtCaret(project, scope)

        return ReadAction.nonBlocking(Callable { found.map { (file, range) -> describeRange(file, range) } })
            .executeSynchronously()
            .sorted()
    }

    private fun callIntoAnotherFile() {
        myFixture.addFileToProject("lib/b.ex", "defmodule Bshort do\n  def far(x), do: x\nend\n")
        myFixture.configureByText("a.ex", CALLER)
    }

    private fun templateSigilInjection() {
        InjectedLanguageManager.getInstance(project).registerMultiHostInjector(ElixirSigilInjector(), testRootDisposable)
    }

    private companion object {
        const val CALLER = "defmodule A do\n  def g, do: Bshort.<caret>far(1)\nend\n"
        val HEEX_ENTRANCE = File("testData/org/elixir_lang/heex/reference/embedded_call_find_usages/local/page_live.ex")
        val HEEX_BODY = File("testData/org/elixir_lang/heex/reference/embedded_call_find_usages/local/page_live.html.heex")
    }
}

/** What Highlight Usages in File, run at the caret through its action id, marks: each highlighter's text, sorted. */
internal fun CodeInsightTestFixture.highlightUsagesInFileByAction(): List<String> {
    val action = ActionManager.getInstance().getAction(IdeActions.ACTION_HIGHLIGHT_USAGES_IN_FILE)
    org.junit.Assert.assertTrue("Highlight Usages in File ran", testAction(action).isEnabled)
    val text = editor.document.text

    return editor.markupModel.allHighlighters.map { text.substring(it.startOffset, it.endOffset) }.sorted()
}

/** The scope Find Usages searches: the target's local maximal scope, else the dialog's, here all of it. */
internal fun CodeInsightTestFixture.platformFindUsagesScope(): SearchScope {
    val target = searchTargetsAtCaret(project).single()

    return ReadAction.nonBlocking(Callable { target.maximalSearchScope as? LocalSearchScope })
        .executeSynchronously()
        ?: GlobalSearchScope.allScope(project)
}

/** [range] of [file] as `file:line:marked text`, the line counted in [file]. */
internal fun describeRange(file: PsiFile, range: TextRange): String {
    val text = file.text

    return "${file.name}:${text.take(range.startOffset).count { it == '\n' } + 1}:${range.substring(text)}"
}

/** [usage] as [describeRange], marked when it is a declaration. */
internal fun describeUsage(usage: PsiUsage): String =
    ReadAction.nonBlocking(Callable {
        describeRange(usage.file, usage.range) + if (usage.declaration) " (declaration)" else ""
    }).executeSynchronously()
