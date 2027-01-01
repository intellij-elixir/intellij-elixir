package org.elixir_lang.model.psi.callback

import com.intellij.usages.UsageInfo2UsageAdapter
import org.elixir_lang.PlatformTestCase
import org.elixir_lang.code_insight.assertShowUsagesChosenAtCaret
import org.elixir_lang.code_insight.renameTargetsAtCaret
import org.elixir_lang.code_insight.searchTargetsAtCaret
import org.elixir_lang.code_insight.singleTargetPsiUsagesAtCaret
import org.elixir_lang.declaration.eachExpanderSetting
import org.elixir_lang.declaration.legSdkWhenTheExpanderIsOn
import org.elixir_lang.expander.TypeQualifierShapes.QUOTE_WITH_OPTIONS
import org.elixir_lang.expander.TypeQualifierShapes.using
import org.elixir_lang.psi.CallDefinitionClause
import org.elixir_lang.psi.call.Call

/**
 * Behavior-level tests for forward Find/Show Usages: invoking Find Usages on a `@callback` lists the
 * implementing `def`/`defmacro` clauses.
 *
 * These drive the SAME production search pipeline the Find Usages action uses - the `SearchTarget`
 * resolved at the caret (via [com.intellij.find.usages.impl.searchTargets], i.e. our `Callback` symbol) fed through [com.intellij.find.usages.impl.buildQuery]
 * (which runs `ElixirSymbolUsageSearcher` and yields the very [com.intellij.find.usages.api.PsiUsage]s the tool window would
 * display).
 */
class CallbackFindUsagesTest : PlatformTestCase() {
    override fun getTestDataPath(): String = "testData/org/elixir_lang/model/psi/callback"

    fun testUseInjectedImplementationIsFound() {
        assertTrue(
            "Expected the implementing def (via `use`-injected @behaviour) among the callback's usages",
            implementationDefUsageCount("usages_use_injected.ex", "kernel.ex") >= 1
        )
    }

    fun testLiteralBehaviourImplementationIsFound() {
        assertTrue(
            "Expected the implementing def (via literal @behaviour) among the callback's usages",
            implementationDefUsageCount("usages_literal_behaviour.ex", "kernel.ex") >= 1
        )
    }

    fun testDefaultImplementationInUsingIsFound() {
        assertTrue(
            "Expected the default def inside __using__ among the callback's usages",
            implementationDefUsageCount("usages_default_impl.ex", "kernel.ex") >= 1
        )
    }

    fun testAtomBehaviourWrittenUnquotedImplementationIsFound() {
        assertTrue(
            "Expected the implementing def (via @behaviour :usages_requoted) among the callback's usages",
            implementationDefUsageCount("usages_requoted_atom_behaviour.ex", "kernel.ex") >= 1
        )
    }

    /**
     * Ctrl-Click decision (the original thrust): on a `@callback` - a declaration/`SearchTarget` - the
     * "Go To Declaration or Usages" handler that Ctrl-Click uses
     * (`GotoDeclarationAction implements CtrlMouseAction` -> `GotoDeclarationOrUsageHandler2`) chooses
     * **Show Usages** rather than doing nothing or navigating to itself.
     */
    fun testCtrlClickOnCallbackChoosesShowUsages() {
        myFixture.configureByFiles("usages_use_injected.ex", "kernel.ex")
        myFixture.assertShowUsagesChosenAtCaret()
    }

    fun testNonImplementingDefIsNotListed() {
        assertEquals(
            "A same-named def in a module that implements no behaviour must not be a callback usage",
            0,
            implementationDefUsageCount("usages_non_implementing.ex", "kernel.ex")
        )
    }

    /**
     * The calls to an implementation are uses of the callback, as a rename of it renames them: the implementing
     * function's local call and capture, and a call qualified by the implementing module, besides its `@spec`. The
     * `@callback` is a declaration.
     */
    fun testCallToImplementationIsListed() {
        myFixture.configureByFiles("usages_implementation_calls.ex")

        assertEquals(
            listOf(
                "@callback size(term) :: integer" to true,
                "@spec size(list) :: integer" to false,
                "def size(list), do: length(list)" to false,
                "def twice(list), do: size(list) * 2" to false,
                "def capture, do: &size/1" to false,
                "def by_implementation(data), do: UsagesImplementationCallsImpl.size(data)" to false
            ),
            usageEntriesAtCaret()
        )
    }

    /**
     * A default argument's header implements the callback, and its separate clauses of the longer arity belong to the
     * same function, so they are listed with it, as declarations, and so is the call to it.
     */
    fun testSeparateClausesOfADefaultArgumentHeaderAreListed() {
        myFixture.configureByFiles("usages_implementation_defaults.ex")

        assertEquals(
            listOf(
                "@callback run(term) :: term" to true,
                "def run(x, option \\\\ nil)" to false,
                "def run(x, :a), do: x" to true,
                "def run(x, option), do: {x, option}" to true,
                "def twice(x), do: run(x, :a)" to false
            ),
            usageEntriesAtCaret()
        )
    }

    /** What the usage view lists from a callback a `use` injects: the implementing head, besides its call. */
    fun testUsageViewFromAUseInjectedCallbackListsTheImplementation() {
        assertEquals(
            listOf("def perform(job), do: job", "def run(job), do: UsagesViewIngest.perform(job)"),
            usageViewLines("usages_view_use_injected.ex", "kernel.ex")
        )
    }

    /** What the usage view lists from a callback of a literal `@behaviour`: each implementing head. */
    fun testUsageViewFromALiteralBehavioursCallbackListsEachImplementation() {
        assertEquals(
            listOf("def perform, do: :ok", "def perform, do: :other"),
            usageViewLines("usages_view_literal_behaviour.ex", "kernel.ex")
        )
    }

    /**
     * From an implementing head, the search target is the callback that head implements, so the usage view lists
     * each implementing head, that one included; the `@callback` is the view's target.
     */
    fun testUsageViewFromAnImplementationListsEachImplementation() {
        assertEquals(
            listOf("def perform(job), do: job", "def perform(job), do: {:export, job}"),
            usageViewLines("usages_view_from_implementation.ex", "kernel.ex")
        )
    }

    /**
     * From a call of an implementation behind a default argument's header, the search target is the callback, so the
     * usage view lists the header as the implementation, not the clauses behind it, and each call.
     */
    fun testUsageViewFromACallOfADefaultArgumentImplementationListsItsHeader() {
        legSdkWhenTheExpanderIsOn(module, testRootDisposable)

        assertEquals(STACK_USAGE_VIEW, usageViewLines("usages_view_from_call.ex", "kernel.ex"))
    }

    /** As from the call with every argument, from the call that leaves the default argument out. */
    fun testUsageViewFromACallLeavingTheDefaultOutListsItsHeader() {
        legSdkWhenTheExpanderIsOn(module, testRootDisposable)

        assertEquals(STACK_USAGE_VIEW, usageViewLines("usages_view_from_default_call.ex", "kernel.ex"))
    }

    /**
     * A clause after an unquote fragment's open arity is no clause behind a default argument's header, so the usage
     * view lists it as an implementation.
     */
    fun testUsageViewListsAClauseAfterAnUnquoteFragment() =
        assertContainsElements(usageViewLines("usages_view_unquote_fragment.ex", "kernel.ex"), "def run(x), do: x")

    /** Each module that injects the `quote` has a callback of its own there, as in a `quote` without options. */
    fun testACallbackInAQuoteHasNoUsagesToFind() = eachExpanderSetting(testRootDisposable) { setting ->
        listOf("quote", QUOTE_WITH_OPTIONS).forEach { quote ->
            myFixture.configureByText("quoted.ex", using("Q", "@callback <caret>handle(term) :: term", quote))

            assertEquals("$quote, expander $setting", emptyList<Any>(), myFixture.searchTargetsAtCaret(project))
            assertEquals("$quote, expander $setting", emptyList<Any>(), myFixture.renameTargetsAtCaret())
        }
    }

    /** The line of each usage the Find Usages action shows from the caret in [files], sorted. */
    private fun usageViewLines(vararg files: String): List<String> =
        myFixture.testFindUsagesUsingAction(*files).map { (it as UsageInfo2UsageAdapter).plainText.trim() }.sorted()

    /** Each usage's line and whether it is a declaration. */
    private fun usageEntriesAtCaret(): List<Pair<String, Boolean>> =
        myFixture.singleTargetPsiUsagesAtCaret(project)
            .sortedBy { it.range.startOffset }
            .map { usage ->
                val text = usage.file.text
                text.lines()[text.take(usage.range.startOffset).count { it == '\n' }].trim() to usage.declaration
            }

    /**
     * Runs Find Usages on the `@callback` at the caret in [files] and counts usages located on the name of a
     * call-definition clause (`def`/`defmacro`) - i.e. implementations. The
     * callback's own self-declaration usage is on the `@callback`, not on a clause. We resolve each
     * usage by its `(file, range)` - the searcher models a [com.intellij.find.usages.api.PsiUsage] as file + absolute range (so its
     * `.element` is the file, not the def name), matching how the tool window navigates.
     */
    @Suppress("UnstableApiUsage")
    private fun implementationDefUsageCount(vararg files: String): Int {
        myFixture.configureByFiles(*files)
        return myFixture.singleTargetPsiUsagesAtCaret(project)
            .count { usage ->
                val element = usage.file.findElementAt(usage.range.startOffset)
                element != null && generateSequence(element) { it.parent }
                    .filterIsInstance<Call>()
                    .any { CallDefinitionClause.`is`(it) }
            }
    }

    private companion object {
        val STACK_USAGE_VIEW = listOf(
            "UsagesViewListStack.push([], 1),",
            "UsagesViewListStack.push([])",
            "def push(stack, item \\\\ nil)"
        ).sorted()
    }
}
