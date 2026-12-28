package org.elixir_lang.model.psi.variable

import com.intellij.ide.impl.HeadlessDataManager
import org.elixir_lang.PlatformTestCase
import org.elixir_lang.code_insight.assertGotoDeclarationChosenAtCaret
import org.elixir_lang.code_insight.assertShowUsagesChosenAtCaret
import org.elixir_lang.code_insight.gotoDeclarationDestinationAtCaret
import org.elixir_lang.code_insight.nonDeclarationUsageCountAtCaret
import org.elixir_lang.code_insight.renameTargetAtCaret
import org.elixir_lang.code_insight.searchTargetCountAtCaret
import org.elixir_lang.declaration.eachExpander
import org.elixir_lang.model.psi.MarkedSource
import org.elixir_lang.model.psi.assertNoRenameTarget
import org.elixir_lang.model.psi.assertRenames

class VariableFindUsagesTest : PlatformTestCase() {
    override fun getTestDataPath(): String = "testData/org/elixir_lang/model/psi/variable"

    override fun setUp() {
        super.setUp()
        HeadlessDataManager.fallbackToProductionDataManager(myFixture.testRootDisposable)
    }

    fun testTypedSegment() {
        val bodies = listOf(
            "for 1! <- [], do: <<1::binary>>",
            "1! = 8\n<<1::size(1)>>",
            "fn <<1!::binary>> -> 1 end",
            "<<0::binary>>\n0",
        )
        val sources = bodies.flatMap { body ->
            listOf(
                "typed.exs" to body,
                "typed.ex" to "defmodule Typed do\n${body.prependIndent("  ")}\nend",
                "typed.ex" to "defmodule Typed do\n  def run do\n${body.prependIndent("    ")}\n  end\nend",
            )
        }

        assertEquals(
            "",
            sources.flatMap { (fileName, marked) -> MarkedVariables("$marked\n") { "task" }.mismatches(myFixture, fileName) }.joinToString("\n")
        )
    }

    fun testReadAfterAParameterIsBoundAgain() = assertInAFunctionOfTask(
        "1b! = 5\n1b",
        "1b! = 1 + 5\n1b",
        "1b! = f(1)\n1b",
        "1b! = %{1 | a: 5}\n1b",
        "1b! = 1 |> f()\n1b",
        "1b! = if(true, do: 1)\n1b",
        "1b! = \"#{1}\"\n1b",
        "if true do\n  1b! = 5\n  1b\nend\n1",
        "case 5 do\n  _ -> 1b! = 5\nend\n1",
        "fn -> 1b! = 5 end\n1",
    )

    fun testReadAfterAMatchThatReadsTheNameItBinds() = assertInAFunctionOfTask(
        "1b! = 1 <> \"!\"\n1b",
        "1b! = [1]\n1b",
        "1b! = {1, 1}\n1b",
        "1b! = %{a: 1}\n1b",
        "1b! = 1\n1b",
        "1b! = [5 | 1]\n1b",
        "1b! = 1 ++ [5]\n1b",
        "{:ok, 1b!} = {:ok, 1}\n1b",
        "2! = 5\n2b! = [2]\n2b",
        "y = 1\n1",
        "y = [1]\n1",
        "a = 2! = 1\n{1, 2}",
    )

    fun testPinnedNameReadsPastItsOwnPattern() = eachExpander(module, testRootDisposable) {
        assertInAFunctionOfTask(
            "fn {2!, ^1} -> 2 end",
            "fn {^1, 2!} -> 2 end",
            "fn {2!, ^(1)} -> 2 end",
            "fn {2!, ^((1))} -> 2 end",
            "fn {2!, (^1)} -> 2 end",
            "fn {5, ({2!, ^1})} -> 2 end",
            "for ({2!, ^1}) <- [], do: 2",
            "case 5 do\n  ({2!, ^1}) -> 2\nend",
            "fn 2!, ^1 -> 2 end",
            "fn %{^1 => 2!} -> 2 end",
            "fn %{%{^1 => 5} => 2!} -> 2 end",
            "fn {2!, ^1} when is_atom(2) -> 2 end",
            "fn 2! -> case 5 do\n    {3!, ^2} -> 3\n  end end",
            "case 5 do\n  {2!, ^1} -> 2\nend",
            "receive do\n  {2!, ^1} -> 2\nend",
            "try do\n  5\ncatch\n  2!, ^1 -> 2\nend",
            "for {2!, ^1} <- [], do: 2",
            "for 2! <- [], ^2 <- [], do: 2",
            "with {2!, ^1} <- 5, {3!, ^2} <- 6, do: 3",
            "{1b!, ^1} = 5\n1b",
            "{^1, 1b!} = 5\n1b",
            "<<1b!::8, ^1::8>> = 5\n1b",
            "{1b!, _ = ^1} = 5\n1b",
            "{{_, ^1} = _, 1b!} = 5\n1b",
            "{_, ^1} = {1b!, _} = 5\n1b",
            "{1b!, _} = {_, ^1} = 5\n1b",
            "1b! = with 2! <- 5, {^2, 2b!} = 5, do: 2b\n1b",
            "1b! = 5\n^1b = 5\n1b",
            "if (1b! = 5), do: ^1b = 5",
            "{1b!, ^(1)} = 5\n1b",
            "({1b!, ^1}) = 5\n1b",
            "^(1) = 5\n1",
            "if {1b!, 5} = ({_, ^1} = 5), do: 1b",
            "if {1b!, 5} = {_, ^1} = 5, do: 1b",
            "from(u in User, where: u.id == ^1)",
            "1b! = from(u in User, where: u.id == ^1)\n1b",
        ) { "task" }
    }

    fun testMatchInAFunctionUnderAPinBindsItsName() = eachExpander(module, testRootDisposable) {
        assertInAFunctionOfTask(
            "from(u in User, where: u.id in ^Enum.map([], fn id ->\n  1b! = id\n  1b\nend))",
            "from(u in User, where: u.id in ^Enum.map([], fn id -> 1b! = id end))",
        ) { "task" }
    }

    fun testNameInParenthesesInAPatternIsBound() = eachExpander(module, testRootDisposable) {
        assertInAFunctionOfTask(
            "fn {(2!), 5} -> 2 end",
            "fn {5, ({2!, 5})} -> 2 end",
            "fn (2!) -> 2 end",
            "(1b! = 5)\n1b",
        ) { "task" }
    }

    fun testParenthesisedGuardReadsWhatItsPatternBinds() = eachExpander(module, testRootDisposable) {
        assertInAFunctionOfTask(
            "f = fn 2! when (is_atom(2)) -> 2 end",
            "f = fn 2! when (is_atom(2)) or ((is_list(2))) -> 2 end",
            "f = case 5 do\n  2! when (is_atom(2)) -> 2\nend",
        ) { "task" }
    }

    fun testPinInAMatchQuestionReadsPastItsPattern() = eachExpander(module, testRootDisposable) {
        val questions = listOf(
            "match?({task, ^task}, 5)",
            "match?({^task, task}, 5)",
            "match?({task, ^(task)}, 5)",
            "match?({task, ^task} when is_atom(task), 5)",
            "match?({task, ^task} = _, 5)",
            "ok = match?({task, ^task}, 5)",
            "{task, ^task} |> match?(5)",
            "Enum.filter([], &match?({task, ^task}, &1))",
        )
        val sources = questions.flatMap { question ->
            listOf(
                "bound.exs" to "task = 5\n$question\n",
                "bound.ex" to "defmodule Bound do\n  def run(task) do\n    task = 5\n    $question\n  end\nend\n",
            )
        }

        for ((fileName, source) in sources) {
            val pin = Regex("""\^\(?""").find(source)!!.range.last + 1

            myFixture.configureAfresh(fileName, StringBuilder(source).insert(pin + 1, "<caret>").toString())

            assertEquals(source, source.indexOf("task = 5"), myFixture.gotoDeclarationDestinationAtCaret()?.textRange?.startOffset)
        }
    }

    fun testRenameWithAPinInAMatchQuestionKeepsThePinOnItsBinding() = eachExpander(module, testRootDisposable) {
        val bodies = mapOf(
            "ta<caret>sk = 5\n    match?({task, ^task}, 5)" to "renamed = 5\n    match?({task, ^renamed}, 5)",
            "task = 5\n    match?({task, ^ta<caret>sk}, 5)" to "renamed = 5\n    match?({task, ^renamed}, 5)",
            "task = 5\n    match?({ta<caret>sk, ^task}, 5)" to "task = 5\n    match?({renamed, ^task}, 5)",
        )

        for ((body, expected) in bodies) {
            myFixture.configureAfresh("bound.ex", "defmodule Bound do\n  def run do\n    $body\n  end\nend\n")

            myFixture.renameTargetAtCaret("renamed")

            assertEquals(body, "defmodule Bound do\n  def run do\n    $expected\n  end\nend\n", myFixture.file.text)
        }
    }

    fun testRenameOfAParameterReachesAPinnedStructNameInAPatternThatBindsTheName() {
        myFixture.configureByText("bound.ex", "defmodule Bound do\n  def run(ta<caret>sk), do: fn {task, %^task{}} -> task end\nend\n")

        myFixture.renameTargetAtCaret("renamed")

        myFixture.checkResult("defmodule Bound do\n  def run(renamed), do: fn {task, %^renamed{}} -> task end\nend\n")
    }

    /** Checks each of [bodies] in a function whose parameter `task` is `1`. */
    private fun assertInAFunctionOfTask(
        vararg bodies: String,
        nameOf: (Char) -> String = { digit -> if (digit == '1') "task" else "other" }
    ) = assertEquals(
        "",
        bodies.flatMap { body ->
            val source = "defmodule Bound do\n  def run(1!) do\n${body.prependIndent("    ")}\n  end\nend\n"
            MarkedVariables(source, nameOf).mismatches(myFixture, "bound.ex")
        }.joinToString("\n")
    )

    fun testGotoDeclarationFromATestParametersSegmentSize() {
        myFixture.configureByText(
            "typed_test.exs",
            "defmodule TypedTest do\n  use ExUnit.Case\n\n  test \"a\", <<task::8, d::binary-size(ta<caret>sk)>> do\n    d\n  end\nend\n"
        )

        assertEquals(myFixture.file.text.indexOf("task"), myFixture.gotoDeclarationDestinationAtCaret()?.textRange?.startOffset)
    }

    fun testCtrlClickOnParameterDeclarationChoosesShowUsages() {
        myFixture.configureByFiles("usages_parameter_declaration.ex")
        myFixture.assertShowUsagesChosenAtCaret()
        assertEquals(1, myFixture.searchTargetCountAtCaret())
    }

    fun testFindUsagesOnParameterDeclarationFindsBodyRead() {
        assertEquals(1, nonDeclarationUsageCount("usages_parameter_declaration.ex"))
    }

    fun testCtrlClickOnVariableDeclarationChoosesShowUsages() {
        myFixture.configureByFiles("usages_variable_declaration.ex")
        myFixture.assertShowUsagesChosenAtCaret()
        assertEquals(1, myFixture.searchTargetCountAtCaret())
    }

    fun testFindUsagesOnVariableDeclarationFindsBodyRead() {
        assertEquals(1, nonDeclarationUsageCount("usages_variable_declaration.ex"))
    }

    fun testFindUsagesOnVariableDeclaredInInterpolationFindsLaterRead() {
        // `_ = "#{variable = 1}"` binds `variable` for the code after the string, as a match anywhere else does.
        assertEquals(1, nonDeclarationUsageCount("usages_variable_declared_in_interpolation.ex"))
    }

    fun testFindUsagesOnVariableDeclarationFindsReadInsideInterpolationArgument() {
        // `IO.puts("#{variable}")` is a read like `IO.puts(variable)`; neither is "a variable" to the syntactic walk,
        // and both resolve to the declaration.
        assertEquals(1, nonDeclarationUsageCount("usages_variable_read_in_interpolation_argument.ex"))
    }

    fun testFindUsagesOnComprehensionGeneratorFindsReadInGeneratedTestName() {
        // `test "handles #{variable}"` reads the generator; the string is a macro argument, not a pattern.
        assertEquals(2, nonDeclarationUsageCount("usages_comprehension_generator_read_in_test_name.ex"))
    }

    fun testFindUsagesOnVariableDeclaredInNestedMatchFindsLaterRead() {
        // `_ = (variable = 1)` declares `variable` on the left of the inner match, although the inner match sits on
        // the right of the outer one.
        assertEquals(1, nonDeclarationUsageCount("usages_variable_declared_in_nested_match.ex"))
    }

    fun testFindUsagesOnVariableDeclaredInMapKeyFindsLaterRead() {
        assertEquals(1, nonDeclarationUsageCount("usages_variable_declared_in_map_key.ex"))
    }

    fun testFindUsagesOnVariableDeclarationIgnoresSameNameInOtherModule() {
        assertEquals(1, nonDeclarationUsageCount("usages_variable_same_name_other_module.ex"))
    }

    fun testFindUsagesOnVariableDeclarationIncludesRebindingAndPinReads() {
        assertEquals(5, nonDeclarationUsageCount("usages_variable_rebinding_and_pin.ex"))
    }

    fun testFindUsagesOnRebindingDeclarationCoversWholeChain() {
        // A rebinding chain (`value = parameter; ^value = value; value = value + 1; value`) is one
        // user-facing variable, so Find Usages from ANY of its bindings covers the whole chain:
        // the first binding (write), the pin read, both same-line rhs reads, and the final read.
        // (Previously the same-line rhs read and everything before the caret's binding were
        // excluded - renaming from a later binding then corrupted the chain.)
        assertEquals(5, nonDeclarationUsageCount("usages_variable_rebinding_declaration_same_line_rhs.ex"))
    }

    fun testFindUsagesOnParameterDeclarationIncludesPinRead() {
        assertEquals(2, nonDeclarationUsageCount("usages_parameter_pin_read.ex"))
    }

    fun testFindUsagesOnParameterDeclarationIgnoresSiblingClauseSameName() {
        assertEquals(1, nonDeclarationUsageCount("usages_parameter_sibling_clause_same_name.ex"))
    }

    fun testFindUsagesOnVariableDeclarationIgnoresShadowingAnonymousFunctionBinding() {
        // An `fn` parameter that reuses an outer name is an independent binding, so only the
        // trailing read belongs to the outer variable - the `fn`'s own parameter and body read
        // do not. Rename shares this search, so over-reporting here silently rewrites them.
        assertEquals(1, nonDeclarationUsageCount("usages_variable_shadowed_in_anonymous_function.ex"))
    }

    fun testFindUsagesOnAnonymousFunctionParameterIgnoresShadowedOuterBinding() {
        // The mirror direction: from the `fn` parameter, only its own body read is a usage.
        assertEquals(1, nonDeclarationUsageCount("usages_variable_shadowing_anonymous_function_parameter.ex"))
    }

    fun testFindUsagesOnVariableDeclarationIgnoresShadowingCaseClauseBinding() {
        assertEquals(1, nonDeclarationUsageCount("usages_variable_shadowed_in_case_clause.ex"))
    }

    fun testFindUsagesOnVariableDeclarationIgnoresShadowingComprehensionBinding() {
        assertEquals(1, nonDeclarationUsageCount("usages_variable_shadowed_in_comprehension.ex"))
    }

    fun testFindUsagesOnVariableDeclarationIgnoresShadowingComprehensionDoBlockBinding() {
        assertEquals(1, nonDeclarationUsageCount("usages_variable_shadowed_in_comprehension_do_block.ex"))
    }

    fun testFindUsagesOnComprehensionKeywordDoGeneratorFindsBodyRead() {
        assertEquals(1, nonDeclarationUsageCount("usages_comprehension_keyword_do_generator.ex"))
    }

    fun testFindUsagesOnNestedComprehensionKeywordDoGeneratorFindsBodyRead() {
        // The inner generator sits in the OUTER comprehension's `do:` value, so it must still read
        // as a binding of its own rather than as a body read of the outer one.
        assertEquals(1, nonDeclarationUsageCount("usages_nested_comprehension_keyword_do_generator.ex"))
    }

    fun testCtrlClickOnIgnoredParameterDeclarationChoosesShowUsages() {
        myFixture.configureByFiles("usages_ignored_parameter_declaration.ex")
        myFixture.assertShowUsagesChosenAtCaret()
        assertEquals(1, myFixture.searchTargetCountAtCaret())
    }

    fun testCtrlClickOnIgnoredVariableDeclarationChoosesShowUsages() {
        myFixture.configureByFiles("usages_ignored_variable_declaration.ex")
        myFixture.assertShowUsagesChosenAtCaret()
        assertEquals(1, myFixture.searchTargetCountAtCaret())
    }

    fun testCtrlClickOnVariableUsageChoosesGotoDeclaration() {
        assertCtrlClickChoosesGotoDeclaration("goto_declaration_variable_usage.ex")
    }

    fun testCtrlClickOnParameterUsageChoosesGotoDeclaration() {
        assertCtrlClickChoosesGotoDeclaration("goto_declaration_parameter_usage.ex")
    }

    fun testGoToDeclarationFromVariableUsageNavigatesToDeclaration() {
        myFixture.configureByFiles("goto_declaration_variable_usage.ex")
        val target = myFixture.gotoDeclarationDestinationAtCaret()
        assertNotNull("Go To Declaration should navigate to variable declaration", target)
        assertEquals("variable", target!!.text)
    }

    fun testGoToDeclarationFromLaterUseNavigatesIntoInterpolation() {
        myFixture.configureByFiles("goto_declaration_variable_declared_in_interpolation.ex")
        val target = myFixture.gotoDeclarationDestinationAtCaret()
        assertNotNull("Go To Declaration should navigate to the declaration inside the interpolation", target)
        assertEquals("variable", target!!.text)
    }

    fun testGoToDeclarationFromLaterUseNavigatesIntoQuotedAtom() =
        assertGotoDeclarationNavigatesToVariable("goto_declaration_variable_declared_in_quoted_atom.ex")

    fun testGoToDeclarationFromLaterUseNavigatesIntoQuotedKeywordKey() =
        assertGotoDeclarationNavigatesToVariable("goto_declaration_variable_declared_in_quoted_keyword_key.ex")

    fun testGoToDeclarationFromLaterUseNavigatesIntoMapUpdate() =
        assertGotoDeclarationNavigatesToVariable("goto_declaration_variable_declared_in_map_update.ex")

    fun testGoToDeclarationFromLaterUseNavigatesIntoBareList() =
        assertGotoDeclarationNavigatesToVariable("goto_declaration_variable_declared_in_bare_list.ex")

    fun testGoToDeclarationFromLaterUseNavigatesIntoBareString() =
        assertGotoDeclarationNavigatesToVariable("goto_declaration_variable_declared_in_bare_string.ex")

    fun testGoToDeclarationFromLaterUseNavigatesIntoCallArgument() =
        assertGotoDeclarationNavigatesToVariable("goto_declaration_variable_declared_in_call_argument.ex")

    fun testGoToDeclarationFromUseInsideInterpolationNavigatesToDeclaration() {
        myFixture.configureByFiles("goto_declaration_variable_used_in_interpolation.ex")
        val target = myFixture.gotoDeclarationDestinationAtCaret()
        assertNotNull("Go To Declaration should navigate to the declaration before the string", target)
        assertEquals("variable", target!!.text)
    }

    fun testCtrlClickOnMatchRhsVariableUsageChoosesGotoDeclaration() {
        // `y = variable` reads `variable`; the gesture must navigate to its declaration, not show the read's own usages.
        assertCtrlClickChoosesGotoDeclaration("goto_declaration_variable_usage_match_rhs.ex")
    }

    fun testCtrlClickOnMatchRhsVariableUsageInListChoosesGotoDeclaration() {
        assertCtrlClickChoosesGotoDeclaration("goto_declaration_variable_usage_match_rhs_list.ex")
    }

    fun testCtrlClickOnMatchRhsVariableUsageInInterpolationChoosesGotoDeclaration() {
        assertCtrlClickChoosesGotoDeclaration("goto_declaration_variable_usage_match_rhs_interpolation.ex")
    }

    fun testCtrlClickOnPinnedMatchRhsVariableChoosesGotoDeclaration() {
        assertCtrlClickChoosesGotoDeclaration("goto_declaration_pin_match_rhs.ex")
    }

    fun testCtrlClickOnPinnedMatchLhsVariableChoosesGotoDeclaration() {
        assertCtrlClickChoosesGotoDeclaration("goto_declaration_pin_match_lhs.ex")
    }

    fun testCtrlClickOnPinnedMatchRhsVariableInMapPatternChoosesGotoDeclaration() {
        assertCtrlClickChoosesGotoDeclaration("goto_declaration_pin_match_rhs_map.ex")
    }

    fun testCtrlClickOnPinnedMatchRhsVariableInListPatternChoosesGotoDeclaration() {
        assertCtrlClickChoosesGotoDeclaration("goto_declaration_pin_match_rhs_list.ex")
    }

    fun testCtrlClickOnPinnedMatchRhsVariableInSingleElementListPatternChoosesGotoDeclaration() {
        assertCtrlClickChoosesGotoDeclaration("goto_declaration_pin_match_rhs_list_many.ex")
    }

    fun testCtrlClickOnPinnedMatchLhsVariableInMapPatternChoosesGotoDeclaration() {
        assertCtrlClickChoosesGotoDeclaration("goto_declaration_pin_match_lhs_map.ex")
    }

    fun testCtrlClickOnPinnedMatchLhsVariableInListPatternChoosesGotoDeclaration() {
        assertCtrlClickChoosesGotoDeclaration("goto_declaration_pin_match_lhs_list.ex")
    }

    fun testCtrlClickOnPinnedMatchLhsVariableInListPatternWithSiblingChoosesGotoDeclaration() {
        assertCtrlClickChoosesGotoDeclaration("goto_declaration_pin_match_lhs_list_many.ex")
    }

    fun testCtrlClickOnPinnedMatchRhsVariableInTuplePatternChoosesGotoDeclaration() {
        assertCtrlClickChoosesGotoDeclaration("goto_declaration_pin_match_rhs_tuple.ex")
    }

    fun testCtrlClickOnPinnedMatchLhsVariableInTuplePatternChoosesGotoDeclaration() {
        assertCtrlClickChoosesGotoDeclaration("goto_declaration_pin_match_lhs_tuple.ex")
    }

    fun testCtrlClickOnPinnedMatchRhsVariableInListHeadTailPatternChoosesGotoDeclaration() {
        assertCtrlClickChoosesGotoDeclaration("goto_declaration_pin_match_rhs_list_head_tail.ex")
    }

    fun testCtrlClickOnPinnedMatchLhsVariableInListHeadTailPatternChoosesGotoDeclaration() {
        assertCtrlClickChoosesGotoDeclaration("goto_declaration_pin_match_lhs_list_head_tail.ex")
    }

    /** Kernel's own `defmacro defdelegate(funs, opts)` is a macro clause, whose parameters its body reads. */
    fun testParameterOfAMacroHeadedAsADelegation() {
        myFixture.configureByText(
            "kernel.ex",
            "defmodule Kernel do\n  defmacro defdelegate(funs, opts) do\n    {<caret>funs, opts}\n  end\nend\n"
        )

        assertEquals(1, myFixture.nonDeclarationUsageCountAtCaret(project))
    }

    /** A call that shares a parameter's name - with parentheses, piped into, given a `do` block or captured - is no use of it. */
    fun testFindUsagesOnParameterIgnoresCallsOfItsName() {
        myFixture.configureByText("m.ex", CALLS_OF_ITS_NAME)

        assertEquals(1, myFixture.nonDeclarationUsageCountAtCaret(project))
    }

    /** Rename edits what Find Usages finds, so it leaves the calls that share the parameter's name. */
    fun testRenameOfParameterLeavesCallsOfItsName() {
        myFixture.configureByText("m.ex", CALLS_OF_ITS_NAME)
        myFixture.renameTargetAtCaret("y")

        assertEquals(
            "defmodule M do\n  def x(a), do: a\n\n  def name(y, v) do\n    x(v)\n    v |> x\n    &x/1\n\n    x do\n      1\n    end\n\n    y\n  end\nend\n",
            myFixture.file.text
        )
    }

    /** A function is given its `do` block as a value, so a match in it binds for the code after the call. */
    fun testFindUsagesOnAMatchInAFunctionsDoBlockFindsTheReadAfterTheCall() {
        myFixture.configureByText("m.ex", FUNCTION_DO_BLOCK.replace("      deps =", "      <caret>deps ="))

        assertEquals(1, myFixture.nonDeclarationUsageCountAtCaret(project))
    }

    fun testFindUsagesOnAMatchInAFunctionsDoKeywordFindsTheReadAfterTheCall() {
        myFixture.configureByText("m.ex", FUNCTION_DO_KEYWORD.replace("(do: deps =", "(do: <caret>deps ="))

        assertEquals(1, myFixture.nonDeclarationUsageCountAtCaret(project))
    }

    /** Rename edits what Find Usages finds, so it renames the read after the call, and leaves the function. */
    fun testRenameOfAMatchInAFunctionsDoBlockRenamesTheReadAfterTheCall() {
        myFixture.configureByText("m.ex", FUNCTION_DO_BLOCK.replace("      deps =", "      <caret>deps ="))
        myFixture.renameTargetAtCaret("found")

        assertEquals(
            FUNCTION_DO_BLOCK.replace("      deps =", "      found =").replace("deps: deps]", "deps: found]"),
            myFixture.file.text
        )
    }

    /** An operator has no body, so a `[do: ...]` default leaves the parameter's scope the clause's. */
    fun testFindUsagesOnAParameterDefaultingToADoListFindsTheBodyRead() {
        myFixture.configureByText("m.ex", "defmodule M do\n  def f(<caret>p \\\\ [do: 1]), do: p\nend\n")

        assertEquals(1, myFixture.nonDeclarationUsageCountAtCaret(project))
    }

    fun testFindUsagesOnParameterDeclarationFindsAfterHeadRead() {
        assertEquals(2, nonDeclarationUsageCount("usages_after_timeout.ex"))
    }

    fun testFindUsagesOnParameterDeclarationFindsKeywordAfterHeadRead() {
        assertEquals(2, nonDeclarationUsageCount("usages_after_keyword.ex"))
    }

    fun testFindUsagesOnParameterDeclarationFindsParenthesizedKeywordAfterHeadRead() {
        assertEquals(2, nonDeclarationUsageCount("usages_after_keyword_parentheses.ex"))
    }

    fun testGoToDeclarationFromAfterHeadNavigatesToParameter() =
        assertGotoDeclarationNavigatesToTheFirst("timeout", "goto_declaration_after_head.ex")

    fun testGoToDeclarationFromSplicedHeadArgumentNavigatesToItsBinding() =
        assertGotoDeclarationNavigatesToTheFirst("args", "goto_declaration_spliced_head_argument.ex")

    fun testGoToDeclarationFromAnUnquotedNameMatchedInAHeadNavigatesToItsBinding() =
        assertGotoDeclarationNavigatesToTheFirst("var", "goto_declaration_unquoted_name_matched_in_head.ex")

    fun testGoToDeclarationFromBodyReadOfANameWrittenTwiceInAHeadListLandsOnTheFirst() =
        assertGotoDeclarationNavigatesToTheFirst("elem", "goto_declaration_name_written_twice_in_head_list.ex")

    fun testRenameLeavesAnOptionOfTheVariablesName() = myFixture.assertRenames(NAMED_AS_OPTIONS, "", "1", "2")

    fun testAnOptionOfAVariablesNameHasNoRenameTarget() = myFixture.assertNoRenameTarget(
        NAMED_AS_OPTIONS.text,
        "<<binary::bin<caret>ary>>",
        "<<integer::int<caret>eger>>",
        "<<bytes::by<caret>tes>>"
    )

    fun testRenameTakesAVariableInASizeAndTimesAUnit() = myFixture.assertRenames(
        MarkedSource(
            """
            defmodule Sizes do
              def sized(<<«size»::8, rest::binary-size(«size»)>>), do: {«size», rest}
              def times(«1:len», v), do: <<v::«1:len»*8>>
              def binary(«2:len», v), do: <<v::binary-«2:len»*8>>
              def head(<<«3:len»::8, v::integer-«3:len»*8, rest::binary>>), do: {«3:len», v, rest}
            end
            """.trimIndent()
        ),
        "",
        "1",
        "2",
        "3"
    )

    private fun nonDeclarationUsageCount(vararg files: String): Int {
        myFixture.configureByFiles(*files)
        return myFixture.nonDeclarationUsageCountAtCaret(project)
    }

    private fun assertGotoDeclarationNavigatesToVariable(fileName: String) {
        myFixture.configureByFiles(fileName)
        val target = myFixture.gotoDeclarationDestinationAtCaret()
        assertNotNull("Go To Declaration should navigate to the declaration", target)
        assertEquals("variable", target!!.text)
    }

    private fun assertGotoDeclarationNavigatesToTheFirst(name: String, fileName: String) {
        myFixture.configureByFiles(fileName)
        val target = myFixture.gotoDeclarationDestinationAtCaret()
        assertNotNull("Go To Declaration should navigate to the declaration", target)
        assertEquals(myFixture.file.text.indexOf(name), target!!.textRange.startOffset)
    }

    private fun assertCtrlClickChoosesGotoDeclaration(fileName: String) {
        myFixture.configureByFiles(fileName)
        myFixture.assertGotoDeclarationChosenAtCaret()
    }

    private companion object {
        const val FUNCTION_DO_BLOCK =
            "defmodule M do\n  def project do\n    IO.inspect do\n      deps = [ghost: \"1.0\"]\n    end\n\n    [app: :a, deps: deps]\n  end\n\n  defp deps, do: []\nend\n"
        const val FUNCTION_DO_KEYWORD =
            "defmodule M do\n  def project do\n    IO.inspect(do: deps = [ghost: \"1.0\"])\n\n    [app: :a, deps: deps]\n  end\n\n  defp deps, do: []\nend\n"
        const val CALLS_OF_ITS_NAME =
            "defmodule M do\n  def x(a), do: a\n\n  def name(<caret>x, v) do\n    x(v)\n    v |> x\n    &x/1\n\n    x do\n      1\n    end\n\n    x\n  end\nend\n"

        val NAMED_AS_OPTIONS = MarkedSource(
            """
            defmodule Named do
              def head(<<«binary»::binary>>), do: «binary»
              def body(«1:integer»), do: <<«1:integer»::integer>>

              def match(x) do
                <<«2:bytes»::bytes-size(2)>> = x
                <<«2:bytes»::bytes>>
              end
            end
            """.trimIndent()
        )
    }
}
