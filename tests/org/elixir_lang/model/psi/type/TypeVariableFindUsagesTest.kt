package org.elixir_lang.model.psi.type

import com.intellij.ide.impl.HeadlessDataManager
import org.elixir_lang.PlatformTestCase
import org.elixir_lang.code_insight.assertShowUsagesChosenAtCaret
import org.elixir_lang.code_insight.nonDeclarationUsageCountAtCaret
import org.elixir_lang.code_insight.psiUsagesAtCaret
import org.elixir_lang.code_insight.renameTargetAtCaret
import org.elixir_lang.code_insight.searchTargetCountAtCaret
import org.elixir_lang.declaration.eachExpanderSetting

class TypeVariableFindUsagesTest : PlatformTestCase() {
    override fun getTestDataPath(): String = "testData/org/elixir_lang/model/psi/type"

    override fun setUp() {
        super.setUp()
        HeadlessDataManager.fallbackToProductionDataManager(myFixture.testRootDisposable)
    }

    fun testCtrlClickOnTypeHeadVariableDeclarationChoosesShowUsages() {
        myFixture.configureByFiles("usages_type_variable_head_declaration.ex")
        myFixture.assertShowUsagesChosenAtCaret()
        assertEquals(1, myFixture.searchTargetCountAtCaret())
    }

    fun testFindUsagesOnTypeHeadVariableDeclarationFindsBodyUsage() {
        assertEquals(1, nonDeclarationUsageCount("usages_type_variable_head_declaration.ex"))
    }

    fun testCtrlClickOnSpecWhenVariableDeclarationChoosesShowUsages() {
        myFixture.configureByFiles("usages_spec_type_variable_when_declaration.ex")
        myFixture.assertShowUsagesChosenAtCaret()
        assertEquals(1, myFixture.searchTargetCountAtCaret())
    }

    fun testFindUsagesOnSpecWhenVariableDeclarationFindsParameterAndReturnUsages() {
        assertEquals(2, nonDeclarationUsageCount("usages_spec_type_variable_when_declaration.ex"))
    }

    /** A `=` typed for the `::` leaves the variable's uses its uses. */
    fun testRenameOfAnUnfinishedTypesVariableRenamesItsUses() {
        val renamed = listOf("type", "typep", "opaque").flatMap { attribute ->
            listOf("pair(%s) = {%s, %s}", "pair(%s) = {%s, %s} when b: term", "pair(b, %s) = %%{b => [%s]}", "pair(%s) = %s | nil").map {
                "@$attribute $it"
            }
        }.associateWith { type ->
            val uses = type.split("%s").size - 2
            myFixture.configureByText("m.ex", inModule(type, listOf("<caret>a") + List(uses) { "a" }))
            myFixture.renameTargetAtCaret("c")
            myFixture.file.text to inModule(type, List(uses + 1) { "c" })
        }

        assertEquals(renamed.mapValues { it.value.second }, renamed.mapValues { it.value.first })
    }

    fun testRenameOfAnUnfinishedSpecsVariableRenamesItsUses() {
        myFixture.configureByText("m.ex", inModule("@spec id(%s) = %s when %s: term", listOf("a", "a", "<caret>a")))
        myFixture.renameTargetAtCaret("c")
        myFixture.checkResult(inModule("@spec id(%s) = %s when %s: term", listOf("c", "c", "c")))
    }

    fun testRenameOfATypeVariableRenamesAFunctionTypesParameters() = eachExpanderSetting(testRootDisposable) {
        myFixture.configureByText("m.ex", inModule("@type reducer(%s) :: (atom, %s -> %s)", listOf("a", "<caret>a", "a")))
        myFixture.renameTargetAtCaret("c")
        myFixture.checkResult(inModule("@type reducer(%s) :: (atom, %s -> %s)", listOf("c", "c", "c")))
    }

    /** A type of the parameter's name is another thing than the parameter. */
    fun testFindUsagesOfATypeLeavesOutAnotherTypesParameterOfItsName() = eachExpanderSetting(testRootDisposable) { setting ->
        myFixture.configureByText("m.ex", "defmodule M do\n  @type box(t) :: t\n  @type <caret>t :: term\n  @type other :: t()\nend\n")

        assertEquals(setting, listOf("t()"), nonDeclarationUsages())

        myFixture.configureByText("m.ex", "defmodule M do\n  @type box(<caret>t) :: t\n  @type t :: term\n  @type other :: t()\nend\n")

        assertEquals(setting, listOf("t\n"), nonDeclarationUsages())
    }

    fun testRenameOfATypeVariableRestrictedInAListRenamesItsUses() = eachExpanderSetting(testRootDisposable) {
        myFixture.configureByText("m.ex", inModule("@spec id(%s) :: %s when [%s: term]", listOf("a", "a", "<caret>a")))
        myFixture.renameTargetAtCaret("c")
        myFixture.checkResult(inModule("@spec id(%s) :: %s when [%s: term]", listOf("c", "c", "c")))
    }

    /** The label of `name :: type` is no use of a variable of its name. */
    fun testALabelIsNoUseOfTheTypeVariableOfItsName() = eachExpanderSetting(testRootDisposable) { setting ->
        for (label in listOf("a", "(a)")) {
            val type = "@type box(%s) :: {$label :: integer, %s}"
            myFixture.configureByText("m.ex", inModule(type, listOf("<caret>a", "a")))

            assertEquals("$setting $label", listOf("a}"), nonDeclarationUsages())

            myFixture.configureByText("m.ex", inModule(type, listOf("a", "<caret>a")))
            myFixture.renameTargetAtCaret("c")
            myFixture.checkResult(inModule(type, listOf("c", "c")))
        }
    }

    /** `dest()` is the type, as in Elixir, and `dest` the variable. */
    fun testATypeWithParenthesesIsNoUseOfTheTypeVariableOfItsName() = eachExpanderSetting(testRootDisposable) { setting ->
        for (typespec in listOf("@type box(%s) :: {dest(), %s}", "@spec f(%s) :: %s when %s: dest()")) {
            val code = "@type dest :: pid\n  $typespec"
            val uses = code.split("%s").size - 1

            for (caret in 0 until uses) {
                myFixture.configureByText("m.ex", inModule(code, List(uses) { if (it == caret) "<caret>dest" else "dest" }))
                assertEquals("$setting $typespec $caret", uses - 1, myFixture.nonDeclarationUsageCountAtCaret(project))

                myFixture.renameTargetAtCaret("d")
                myFixture.checkResult(inModule(code, List(uses) { "d" }))
            }
        }
    }

    /** What Find Usages at the caret lists but the declaration, each with the text just after it. */
    @Suppress("UnstableApiUsage")
    private fun nonDeclarationUsages(): List<String> =
        myFixture.psiUsagesAtCaret(project).filterNot { it.declaration }.map {
            val text = it.file.text.substring(it.range.startOffset)

            if (text.startsWith("t()")) "t()" else text.take(2)
        }

    private fun inModule(type: String, names: List<String>): String =
        "defmodule M do\n  ${type.format(*names.toTypedArray())}\nend\n"

    private fun nonDeclarationUsageCount(vararg files: String): Int {
        myFixture.configureByFiles(*files)
        return myFixture.nonDeclarationUsageCountAtCaret(project)
    }
}
