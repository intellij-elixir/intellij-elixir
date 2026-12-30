package org.elixir_lang.model.psi.function

import com.intellij.ide.impl.HeadlessDataManager
import com.intellij.psi.PsiPolyVariantReference
import org.elixir_lang.code_insight.enclosingCallAtCaret
import org.elixir_lang.code_insight.gotoDeclarationTargetsAtCaret
import org.elixir_lang.code_insight.highlightUsagesInFile
import org.elixir_lang.code_insight.lineAt
import org.elixir_lang.code_insight.location
import org.elixir_lang.code_insight.renameTargetsAtCaret
import org.elixir_lang.code_insight.searchTargetsAtCaret
import org.elixir_lang.code_insight.singleTargetPsiUsagesAtCaret
import org.elixir_lang.declaration.ExpanderSettingTestCase
import org.elixir_lang.declaration.disableExpander
import org.elixir_lang.documentation.quickDocumentationAtCaret
import org.elixir_lang.expander.ExpanderSourceRows.locationOf
import org.elixir_lang.model.psi.config.caret

/**
 * With "Run the expander" on, a call into a module in two copies, either of which Elixir may load, offers each copy's
 * definition to Go To. Which one the call reaches isn't known, so neither rename nor Find Usages starts from the call,
 * and Highlight Usages in File marks nothing there, while each copy's own definition is still renamed from itself.
 */
@Suppress("UnstableApiUsage")
class UncertainNavigationTest : ExpanderSettingTestCase() {
    override fun setUp() {
        super.setUp()
        HeadlessDataManager.fallbackToProductionDataManager(myFixture.testRootDisposable)
        expanderOn()
        myFixture.addFileToProject("lib/b1.ex", B)
        myFixture.addFileToProject("lib/b2.ex", B)
    }

    fun testGoToOffersEachCopysDefinition() {
        atTheCall()

        assertEquals(listOf("b1.ex:2", "b2.ex:2"), goTo())
    }

    fun testNeitherRenameNorFindUsagesStartsAtTheCall() {
        atTheCall()

        assertEquals("rename [] | find usages []", renameAndFindUsages())
    }

    fun testHighlightUsagesInFileMarksNothingAtTheCall() {
        atTheCall()

        assertEquals(emptyList<String>(), myFixture.highlightUsagesInFile())
    }

    /** Highlight Usages in File marks a certain find's uses: what the rows above see as nothing is the action's answer. */
    fun testHighlightUsagesInFileMarksACertainFindsUses() {
        myFixture.configureByText("a.ex", "defmodule A do\n  def f(x), do: x\n  def g, do: <caret>f(1)\nend\n")

        assertEquals(listOf("f", "f"), myFixture.highlightUsagesInFile())
    }

    /** An MFA atom naming the function is a use of it as the call is: Go To offers each copy, and nothing else starts. */
    fun testAnMfaAtomOffersEachCopyAndNeitherRenameNorFindUsagesStartsAtIt() {
        myFixture.configureByText("a.ex", "defmodule A do\n  def g, do: apply(B, :<caret>f, [1])\nend\n")

        assertEquals("go to [b1.ex:2, b2.ex:2] | rename [] | find usages []", "go to ${goTo()} | ${renameAndFindUsages()}")
    }

    fun testOneCopysDefinitionIsRenamedFromItself() {
        myFixture.caret("lib/b1.ex", "def <caret>f(x)")

        assertEquals(
            listOf("FunctionSymbol(B.f/1, macro=false) in b1.ex"),
            myFixture.renameTargetsAtCaret().map { "$it in ${(it as FunctionSymbol).file.name}" },
        )
    }

    /** One copy overrides an arity of the default its `use` injects: the other still defines that arity by the default. */
    fun testGoToOffersTheDefaultThatOnlyTheFirstCopyOverridesAnArityOf() = assertOffersBothCopies(DEFAULT, "items1.ex")

    fun testGoToOffersTheDefaultThatOnlyTheFirstCopyOverridesAnArityOfOnTheWalk() {
        disableExpander(testRootDisposable)
        assertOffersBothCopies(DEFAULT, "items1.ex")
    }

    fun testGoToOffersTheDefaultThatOnlyTheSecondCopyOverridesAnArityOf() = assertOffersBothCopies(DEFAULT, "items2.ex")

    fun testGoToOffersTheDefaultThatOnlyTheSecondCopyOverridesAnArityOfOnTheWalk() {
        disableExpander(testRootDisposable)
        assertOffersBothCopies(DEFAULT, "items2.ex")
    }

    fun testGoToOffersTheDefinitionThatOnlyTheFirstCopyOverrides() = assertOffersBothCopies(ONE_ARITY, "items1.ex")

    fun testGoToOffersTheDefinitionThatOnlyTheFirstCopyOverridesOnTheWalk() {
        disableExpander(testRootDisposable)
        assertOffersBothCopies(ONE_ARITY, "items1.ex")
    }

    fun testGoToOffersTheDefinitionThatOnlyTheSecondCopyOverrides() = assertOffersBothCopies(ONE_ARITY, "items2.ex")

    fun testGoToOffersTheDefinitionThatOnlyTheSecondCopyOverridesOnTheWalk() {
        disableExpander(testRootDisposable)
        assertOffersBothCopies(ONE_ARITY, "items2.ex")
    }

    /** The copy that keeps the delegation leads to what it delegates to. */
    fun testGoToOffersTheTargetOfTheDelegationThatOnlyTheFirstCopyOverrides() = assertOffersBothCopies(DELEGATION, "items1.ex", "impl.ex:2")

    fun testGoToOffersTheTargetOfTheDelegationThatOnlyTheFirstCopyOverridesOnTheWalk() {
        disableExpander(testRootDisposable)
        assertOffersBothCopies(DELEGATION, "items1.ex", "impl.ex:2")
    }

    fun testGoToOffersTheTargetOfTheDelegationThatOnlyTheSecondCopyOverrides() = assertOffersBothCopies(DELEGATION, "items2.ex", "impl.ex:2")

    fun testGoToOffersTheTargetOfTheDelegationThatOnlyTheSecondCopyOverridesOnTheWalk() {
        disableExpander(testRootDisposable)
        assertOffersBothCopies(DELEGATION, "items2.ex", "impl.ex:2")
    }

    fun testGoToOffersTheTargetOfTheDelegationWithADefaultThatOnlyTheFirstCopyOverrides() = assertOffersBothCopies(DELEGATED_DEFAULT, "items1.ex", "impl.ex:3")

    fun testGoToOffersTheTargetOfTheDelegationWithADefaultThatOnlyTheFirstCopyOverridesOnTheWalk() {
        disableExpander(testRootDisposable)
        assertOffersBothCopies(DELEGATED_DEFAULT, "items1.ex", "impl.ex:3")
    }

    fun testGoToOffersTheTargetOfTheDelegationWithADefaultThatOnlyTheSecondCopyOverrides() = assertOffersBothCopies(DELEGATED_DEFAULT, "items2.ex", "impl.ex:3")

    fun testGoToOffersTheTargetOfTheDelegationWithADefaultThatOnlyTheSecondCopyOverridesOnTheWalk() {
        disableExpander(testRootDisposable)
        assertOffersBothCopies(DELEGATED_DEFAULT, "items2.ex", "impl.ex:3")
    }

    fun testGoToOffersTheTargetOfTheDelegationWithADefaultNoCopyOverrides() {
        atTheInsertCall(DELEGATED_DEFAULT)

        assertEquals(listOf("impl.ex:3"), goTo()?.distinct())
    }

    /** A call in a `quote` reaches what each module it is injected into has: one module's own definition hides only its own copy. */
    fun testGoToFromTheQuoteOffersTheTargetThatOnlyTheFirstModuleOverrides() = assertQuotedCallOffers("first.ex")

    fun testGoToFromTheQuoteOffersTheTargetThatOnlyTheSecondModuleOverrides() = assertQuotedCallOffers("second.ex")

    private fun assertQuotedCallOffers(overriding: String) {
        atTheQuotedCall(DELEGATED_DEFAULT, overriding)

        assertEquals(setOf("$overriding:3", "impl.ex:3"), goTo()?.toSet())
    }

    /** One copy's override replaces the delegation in that copy only, so the call still reaches what the other's calls. */
    fun testTheCallReachesTheTargetOfTheDelegationWithADefaultThatOnlyTheFirstCopyOverrides() = assertTheCallReachesTheTarget("items1.ex")

    fun testTheCallReachesTheTargetOfTheDelegationWithADefaultThatOnlyTheFirstCopyOverridesOnTheWalk() {
        disableExpander(testRootDisposable)
        assertTheCallReachesTheTarget("items1.ex")
    }

    fun testTheCallReachesTheTargetOfTheDelegationWithADefaultThatOnlyTheSecondCopyOverrides() = assertTheCallReachesTheTarget("items2.ex")

    fun testTheCallReachesTheTargetOfTheDelegationWithADefaultThatOnlyTheSecondCopyOverridesOnTheWalk() {
        disableExpander(testRootDisposable)
        assertTheCallReachesTheTarget("items2.ex")
    }

    private fun assertTheCallReachesTheTarget(overriding: String) {
        atTheInsertCall(DELEGATED_DEFAULT, overriding)

        assertEquals(setOf("impl.ex:3", "inserting.ex:4", "$overriding:3"), theCallReaches())
    }

    /** Quick Documentation shows the target the copy that keeps the delegation calls. */
    fun testQuickDocumentationShowsTheTargetOfTheDelegationWithADefaultThatOnlyTheFirstCopyOverrides() {
        atTheInsertCall(DELEGATED_DEFAULT, "items1.ex")

        assertTrue(myFixture.quickDocumentationAtCaret(project).orEmpty().contains("def insert(item, opts)"))
    }

    fun testTheQuotedCallReachesTheTargetThatOnlyTheFirstModuleOverrides() = assertTheQuotedCallReachesTheTarget(DELEGATED_DEFAULT, "first.ex", "impl.ex:3")

    fun testTheQuotedCallReachesTheTargetThatOnlyTheSecondModuleOverrides() = assertTheQuotedCallReachesTheTarget(DELEGATED_DEFAULT, "second.ex", "impl.ex:3")

    /** As the rows above, where the target has a name of its own. */
    fun testTheQuotedCallReachesTheRenamedTargetThatOnlyTheFirstModuleOverrides() = assertTheQuotedCallReachesTheTarget(DELEGATED_AS, "first.ex", "impl.ex:4")

    fun testTheQuotedCallReachesTheRenamedTargetThatOnlyTheSecondModuleOverrides() = assertTheQuotedCallReachesTheTarget(DELEGATED_AS, "second.ex", "impl.ex:4")

    private fun assertTheQuotedCallReachesTheTarget(quoted: String, overriding: String, target: String) {
        atTheQuotedCall(quoted, overriding)

        assertEquals(setOf("$overriding:3", target, "inserting.ex:4"), theCallReaches())
    }

    private fun theCallReaches(): Set<String?> {
        val call = myFixture.enclosingCallAtCaret { it.functionName() == "insert" }!!

        return (call.reference as PsiPolyVariantReference).multiResolve(false).mapTo(HashSet()) { it.element?.let(::locationOf) }
    }

    /** At an `insert/1` call in the `quote` that injects [quoted] into two modules, of which [overriding] defines its own. */
    private fun atTheQuotedCall(quoted: String, overriding: String) {
        myFixture.addFileToProject("lib/impl.ex", IMPL)
        for (module in listOf("First", "Second")) {
            val file = "${module.lowercase()}.ex"
            val own = if (file == overriding) "  def insert(only), do: only\n" else ""
            myFixture.addFileToProject("lib/$file", "defmodule $module do\n  use Inserting\n${own}end\n")
        }
        myFixture.configureByText(
            "inserting.ex",
            "defmodule Inserting do\n  defmacro __using__(_) do\n    quote do\n$quoted      def run(x), do: <caret>insert(x)\n    end\n  end\nend\n"
        )
    }

    /** The call reaches the target through the copy that keeps the delegation, so it is one of the target's usages. */
    fun testTheTargetsUsagesListTheCallWhereTheFirstCopyOverridesTheDelegationOnTheWalk() = assertTheCallUsesTheTarget("items1.ex")

    fun testTheTargetsUsagesListTheCallWhereTheSecondCopyOverridesTheDelegationOnTheWalk() = assertTheCallUsesTheTarget("items2.ex")

    fun testTheTargetsUsagesListTheCallWhereNoCopyOverridesTheDelegationOnTheWalk() = assertTheCallUsesTheTarget(null)

    private fun assertTheCallUsesTheTarget(overriding: String?) {
        disableExpander(testRootDisposable)
        atTheInsertCall(DELEGATION, overriding)
        myFixture.caret("lib/impl.ex", "def <caret>insert(item)")

        val usages = myFixture.singleTargetPsiUsagesAtCaret(project).map { lineAt(it.file, it.range.startOffset).location }

        assertTrue("$usages", "a.ex:2" in usages)
    }

    /** A definition a `use` puts in both copies, with neither overriding it, is one place to go to. */
    fun testGoToOffersOnceWhatBothCopiesInject() {
        atTheInsertCall(ONE_ARITY)

        assertEquals(listOf("inserting.ex:4"), goTo())
    }

    fun testGoToOffersOnceWhatBothCopiesInjectOnTheWalk() {
        disableExpander(testRootDisposable)
        atTheInsertCall(ONE_ARITY)

        assertEquals(listOf("inserting.ex:4"), goTo())
        assertEquals(listOf("insert"), myFixture.highlightUsagesInFile())
    }

    fun testGoToOffersOnceTheTargetOfTheDelegationBothCopiesInject() {
        atTheInsertCall(DELEGATION)

        assertEquals(listOf("impl.ex:2"), goTo())
    }

    fun testGoToOffersOnceTheTargetOfTheDelegationBothCopiesInjectOnTheWalk() {
        disableExpander(testRootDisposable)
        atTheInsertCall(DELEGATION)

        assertEquals(listOf("impl.ex:2"), goTo())
    }

    /**
     * Go To from `Items.insert(1)`, where both copies of `Items` inject [quoted], which leads to [injected], and the one in
     * [overriding] has an `insert/1` of its own.
     */
    private fun assertOffersBothCopies(quoted: String, overriding: String, injected: String = "inserting.ex:4") {
        atTheInsertCall(quoted, overriding)

        // A head with a default is listed for each arity it declares, so its place may repeat.
        assertEquals(listOf(injected, "$overriding:3").sorted(), goTo()?.distinct())
    }

    /**
     * The caret on `insert` in `Items.insert(1)`, where both copies of `Items` inject [quoted] and the one in [overriding]
     * adds an `insert/1` of its own.
     */
    private fun atTheInsertCall(quoted: String, overriding: String? = null) {
        myFixture.addFileToProject("lib/impl.ex", IMPL)
        myFixture.addFileToProject(
            "lib/inserting.ex",
            "defmodule Inserting do\n  defmacro __using__(_) do\n    quote do\n$quoted    end\n  end\nend\n"
        )
        for (copy in listOf("items1.ex", "items2.ex")) {
            val own = if (copy == overriding) "  def insert(only), do: only\n" else ""
            myFixture.addFileToProject("lib/$copy", "defmodule Items do\n  use Inserting\n${own}end\n")
        }
        myFixture.configureByText("a.ex", "defmodule A do\n  def g, do: Items.<caret>insert(1)\nend\n")
    }

    /** Go To's targets at the caret, each as `file:line`. */
    private fun goTo(): List<String?>? =
        myFixture.gotoDeclarationTargetsAtCaret()
            ?.map { target -> target.destination?.let(::locationOf) }
            ?.sortedBy { it.orEmpty() }

    /** The rename and Find Usages targets at the caret. */
    private fun renameAndFindUsages(): String =
        "rename ${myFixture.renameTargetsAtCaret()} | find usages ${myFixture.searchTargetsAtCaret(project)}"

    /** The caret on `f` in `a.ex`'s call `B.f(1)`. */
    private fun atTheCall() {
        myFixture.configureByText("a.ex", "defmodule A do\n  def g, do: B.<caret>f(1)\nend\n")
    }

    private companion object {
        const val B = "defmodule B do\n  def f(x), do: x\nend\n"
        const val IMPL = "defmodule Impl do\n  def insert(item), do: item\n  def insert(item, opts), do: {item, opts}\n  def put(item, opts), do: {item, opts}\nend\n"
        const val DEFAULT = "      def insert(item, opts \\\\ []), do: {item, opts}\n      defoverridable insert: 1, insert: 2\n"
        const val ONE_ARITY = "      def insert(item), do: item\n      defoverridable insert: 1\n"
        const val DELEGATION = "      defdelegate insert(item), to: Impl\n      defoverridable insert: 1\n"
        const val DELEGATED_DEFAULT =
            "      defdelegate insert(item, opts \\\\ []), to: Impl\n      defoverridable insert: 1, insert: 2\n"
        const val DELEGATED_AS =
            "      defdelegate insert(item, opts \\\\ []), to: Impl, as: :put\n      defoverridable insert: 1, insert: 2\n"
    }
}
