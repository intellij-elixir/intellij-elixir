package org.elixir_lang.model.psi.type

import org.elixir_lang.PlatformTestCase
import org.elixir_lang.code_insight.assertShowUsagesChosenAtCaret
import org.elixir_lang.code_insight.nonDeclarationUsageCountAtCaret
import org.elixir_lang.code_insight.psiUsagesAtCaret
import org.elixir_lang.code_insight.renameTargetAtCaret
import org.elixir_lang.code_insight.searchTargetsAtCaret
import org.elixir_lang.code_insight.usageViewUsagesAtCaret
import org.elixir_lang.declaration.eachExpanderSetting

class TypeFindUsagesTest : PlatformTestCase() {
    override fun getTestDataPath(): String = "testData/org/elixir_lang/model/psi/type"

    fun testCtrlClickOnTypeDeclarationChoosesShowUsages() {
        myFixture.configureByFiles("usages_basic.ex")
        myFixture.assertShowUsagesChosenAtCaret()
    }

    fun testFindUsagesOnTypeDeclarationFindsSpecSites() {
        assertEquals(2, nonDeclarationUsageCount("usages_basic.ex"))
    }

    fun testFindUsagesIgnoresSameNamedTypeInAnotherModule() {
        assertEquals(1, nonDeclarationUsageCount("usages_cross_module.ex"))
    }

    fun testFindUsagesDoesNotTreatFunctionHeadVariableAsTypeUsage() {
        assertEquals(0, nonDeclarationUsageCount("usages_variable_name_not_type_usage.ex"))
    }

    /** The name a typespec specifies is a function's, whichever attribute writes it. */
    fun testFindUsagesIgnoresTheNamesTypespecsSpecify() {
        myFixture.configureByText(
            "names.ex",
            "defmodule M do\n  @type <caret>t :: integer\n  @spec t() :: t()\n  def t, do: 1\n  @callback t() :: t()\n  @macrocallback t() :: t()\nend\n"
        )

        val document = myFixture.editor.document

        assertEquals(
            listOf("3:16", "5:20", "6:25"),
            myFixture.usageViewUsagesAtCaret(project).map { (_, range) -> range.startOffset }.sorted().map { offset ->
                val line = document.getLineNumber(offset)
                "${line + 1}:${offset - document.getLineStartOffset(line) + 1}"
            }
        )
    }

    /** `@type unquote(:t)()` defines `t/0`. */
    fun testFindUsagesAtAnUnquotedTypeNameFindsItsSpecUse() {
        myFixture.configureByText(
            "unquoted.ex",
            "defmodule M do\n  @type <caret>unquote(:t)() :: integer\n  @spec f() :: t()\n  def f, do: 1\nend\n"
        )

        val usages = myFixture.psiUsagesAtCaret(project).filterNot { it.declaration }

        assertEquals(listOf("t"), usages.map { it.file.text.substring(it.range.startOffset, it.range.endOffset) })
        assertEquals(listOf(3), usages.map { myFixture.editor.document.getLineNumber(it.range.startOffset) + 1 })
    }

    /** What `args` holds decides the arity, so the head names no one type. */
    fun testATypeWhoseArityIsNotKnownHasNoUsagesToFind() {
        myFixture.configureByText(
            "spliced.ex",
            "defmodule M do\n  args = [{:a, [], nil}]\n  @type <caret>t(unquote_splicing(args)) :: term\nend\n"
        )

        assertEquals(emptyList<Any>(), myFixture.searchTargetsAtCaret(project))
    }

    /** Renaming `t/0` rewrites the atom `unquote` names it by, and its uses. */
    fun testRenameAtAUseOfAnUnquotedTypeNameRewritesItsAtom() {
        myFixture.configureByText(
            "unquoted.ex",
            "defmodule M do\n  @type unquote(:t)() :: integer\n  @spec f() :: <caret>t()\n  def f, do: 1\nend\n"
        )

        myFixture.renameTargetAtCaret("u")

        assertEquals(
            "defmodule M do\n  @type unquote(:u)() :: integer\n  @spec f() :: u()\n  def f, do: 1\nend\n",
            myFixture.editor.document.text
        )
    }

    /** The label of `name :: type` names no type. */
    fun testALabelIsNoUseOfTheTypeOfItsName() = eachExpanderSetting(testRootDisposable) { setting ->
        for (label in listOf("my_id", "(my_id)")) {
            val code = "defmodule M do\n  @type %s :: integer\n  @spec go($label :: %s()) :: %s()\nend\n"

            myFixture.configureByText("m.ex", code.format("<caret>my_id", "my_id", "my_id"))
            assertEquals("$setting $label", 2, myFixture.nonDeclarationUsageCountAtCaret(project))

            myFixture.renameTargetAtCaret("renamed")
            myFixture.checkResult(code.format("renamed", "renamed", "renamed"))
        }
    }

    private fun nonDeclarationUsageCount(vararg files: String): Int {
        myFixture.configureByFiles(*files)
        return myFixture.nonDeclarationUsageCountAtCaret(project)
    }
}
