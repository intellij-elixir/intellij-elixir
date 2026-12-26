package org.elixir_lang.model.psi.function

import com.intellij.ide.impl.HeadlessDataManager
import com.intellij.openapi.vfs.LocalFileSystem
import org.elixir_lang.beam.BeamLibraryFixture
import org.elixir_lang.code_insight.assertGotoDeclarationChosenAtCaret
import org.elixir_lang.code_insight.assertShowUsagesChosenAtCaret
import org.elixir_lang.code_insight.chosenTargetPsiUsagesAtCaret
import org.elixir_lang.code_insight.destinationLine
import org.elixir_lang.code_insight.gotoDeclarationDestinationAtCaret
import org.elixir_lang.code_insight.gotoDeclarationTargetsAtCaret
import org.elixir_lang.code_insight.nonDeclarationUsageCountAtCaret
import org.elixir_lang.declaration.ExpanderSettingBeamLibraryTestCase
import java.io.File

/**
 * Behavioural Go To Declaration and Find Usages coverage for functions defined in decompiled BEAM modules, e.g.
 * `:queue.new/0` from the Erlang stdlib.
 */
class BeamFunctionGotoDeclarationTest : ExpanderSettingBeamLibraryTestCase() {
    override fun getTestDataPath(): String = "testData/org/elixir_lang/model/psi/function"

    override val ebinDirectory: java.io.File = ERLANG_STDLIB_EBIN

    override fun setUp() {
        super.setUp()
        HeadlessDataManager.fallbackToProductionDataManager(myFixture.testRootDisposable)
    }

    fun testCtrlClickOnRemoteBeamFunctionChoosesGotoDeclaration() {
        myFixture.configureByFiles("beam_qualified_call_goto.ex")
        myFixture.assertGotoDeclarationChosenAtCaret()
    }

    fun testGoToDeclarationNavigatesToRemoteBeamFunction() {
        myFixture.configureByFiles("beam_qualified_call_goto.ex")
        val target = myFixture.gotoDeclarationDestinationAtCaret()
        assertNotNull("Go To Declaration should navigate into the decompiled :queue module", target)
        assertTrue(
            "Should land in the decompiled queue.beam, not the source file (was ${target!!.containingFile.name})",
            target.containingFile.name.startsWith("queue")
        )
        assertTrue(
            "Should land on the decompiled `def new` definition (was '${target.text}')",
            target.text.contains("new")
        )
    }

    /**
     * A remote call of a decompiled function with several clauses offers each clause, as a multi-clause source function
     * does, where a one-clause function such as `:queue.new/0` jumps ([testGoToDeclarationNavigatesToRemoteBeamFunction]).
     */
    fun testGoToDeclarationFromARemoteCallOfAMultiClauseBeamFunctionOffersEachClause() {
        myFixture.configureByFiles("beam_qualified_call_multi_clause_goto.ex")

        val destinations = myFixture.gotoDeclarationTargetsAtCaret().orEmpty().map { it.destination }
        val decompiled = destinations.firstNotNullOfOrNull { it?.containingFile }
        assertNotNull("Go To Declaration should navigate into the decompiled :queue module", decompiled)
        val document = decompiled!!.viewProvider.document!!

        val clauses = Regex("""^ *def in_r\(""", RegexOption.MULTILINE).findAll(document.text).map { document.getLineNumber(it.range.first) }.toList()

        assertEquals(3, clauses.size)
        assertEquals(
            clauses,
            destinations.map { destination -> destination?.takeIf { it.containingFile == decompiled }?.let { document.getLineNumber(it.textOffset) } },
        )
    }

    /** Capturing a decompiled function must navigate into the `.beam` mirror the same way calling it does. */
    fun testGoToDeclarationNavigatesFromCaptureToRemoteBeamFunction() {
        myFixture.configureByFiles("beam_capture_goto.ex")
        val target = myFixture.gotoDeclarationDestinationAtCaret()
        assertNotNull("Go To Declaration should navigate into the decompiled :queue module", target)
        assertTrue(
            "Should land in the decompiled queue.beam, not the source file (was ${target!!.containingFile.name})",
            target.containingFile.name.startsWith("queue")
        )
        assertTrue(
            "Should land on the decompiled `def new` definition (was '${target.text}')",
            target.text.contains("new")
        )
    }

    fun testFindUsagesFromRemoteBeamFunctionUsageFindsSourceUsages() {
        myFixture.configureByFiles("beam_qualified_call_find_usages.ex")
        assertEquals(
            "Find Usages from a `:queue.new()` call should find the two source call sites plus the within-beam " +
                "call site of `new/0` in the decompiled queue.beam",
            3,
            myFixture.nonDeclarationUsageCountAtCaret(project)
        )
    }

    fun testFindUsagesFromWithinBeamFunctionFindsSourceUsages() {
        myFixture.configureByFiles("beam_qualified_call_find_usages.ex")
        openBeamAndMoveCaretTo("queue.beam", "def new")
        assertEquals(
            "Find Usages on the `def new` clause inside the decompiled queue.beam should find the two source call " +
                "sites plus the within-beam call site of `new/0` - the same total as from a source `:queue.new()` " +
                "call of the same symbol",
            3,
            myFixture.nonDeclarationUsageCountAtCaret(project)
        )
    }

    fun testUsagesFromARemoteCallHoldEachClauseOfTheBeamFunctionOnce() = assertUsagesFromACallHoldEachClauseOnce()

    fun testUsagesFromARemoteCallHoldEachClauseOfTheBeamFunctionOnceWithTheExpanderOn() =
        withTheExpanderOn { assertUsagesFromACallHoldEachClauseOnce() }

    fun testUsagesFromWithinTheBeamHoldEachClauseOnce() = assertUsagesFromTheBeamHoldEachClauseOnce()

    fun testUsagesFromWithinTheBeamHoldEachClauseOnceWithTheExpanderOn() =
        withTheExpanderOn { assertUsagesFromTheBeamHoldEachClauseOnce() }

    private fun assertUsagesFromACallHoldEachClauseOnce() {
        myFixture.configureByFiles("beam_qualified_call_find_usages.ex")
        assertDeclarationsAtCaret(1)

        myFixture.configureByFiles("beam_qualified_call_multi_clause_goto.ex")
        assertDeclarationsAtCaret(3)
    }

    private fun assertUsagesFromTheBeamHoldEachClauseOnce() {
        openBeamAndMoveCaretTo("queue.beam", "def new")
        assertDeclarationsAtCaret(1)

        openBeamAndMoveCaretTo("queue.beam", "def in_r")
        assertDeclarationsAtCaret(3)
    }

    /** The usage view leaves declarations out, so they are read from the search itself. */
    @Suppress("UnstableApiUsage")
    private fun assertDeclarationsAtCaret(clauses: Int) {
        val usages = myFixture.chosenTargetPsiUsagesAtCaret(project) { it.first() }
        val places = usages.map { it.file.originalFile to it.range }

        assertEquals("No place is given twice", places.distinct(), places)
        assertEquals(clauses, usages.count { it.declaration })
    }

    fun testCtrlClickWithinBeamFunctionChoosesShowUsages() {
        myFixture.configureByFiles("beam_qualified_call_find_usages.ex")
        openBeamAndMoveCaretTo("queue.beam", "def new")
        myFixture.assertShowUsagesChosenAtCaret(
            "Ctrl+Click on the `def new` clause inside the decompiled queue.beam should choose show-usages"
        )
    }

    fun testGoToDeclarationFromWithinBeamFunctionUsageNavigatesToDefinition() {
        myFixture.configureByFiles("beam_qualified_call_find_usages.ex")
        // Caret on the `in_r` call in the body of `def cons(x, q), do: in_r(x, q)`; that is a usage of the
        // `in_r/2` function, defined in the same beam. `in_r/2` has several clauses, so Ctrl+Click offers a
        // chooser of declarations (outcome GTD) rather than jumping straight to one - exactly as it would for a
        // multi-clause source function. Before the fix the caret sat on the coarse `def cons` declaration and the
        // outcome was "show usages", so nothing navigated to `in_r`.
        openBeamAndMoveCaretTo("queue.beam", "do: in_r")
        myFixture.assertGotoDeclarationChosenAtCaret(
            "Ctrl+Click on the `in_r` call inside the decompiled queue.beam should navigate to its declaration"
        )
    }

    /**
     * A call into a library's compiled module, whose attached source delegates the function, lands on every clause of
     * what the `defdelegate` delegates to, as a call of a project delegation does.
     */
    fun testGoToDeclarationThroughALibrarysSourceDelegationLandsOnEveryTargetClause() {
        assertGoToDeclarationThroughALibrarysSourceDelegationLandsOnEveryTargetClause()
    }

    fun testGoToDeclarationThroughALibrarysSourceDelegationLandsOnEveryTargetClauseWithTheExpanderOn() = withTheExpanderOn {
        assertGoToDeclarationThroughALibrarysSourceDelegationLandsOnEveryTargetClause()
    }

    /** kaffy 0.9.1 `layout_view.ex:8`: an `only:` key lands where a call of what it names lands. */
    fun testGoToDeclarationFromAnOnlyKeyThroughALibrarysSourceDelegationLandsOnEveryTargetClause() {
        assertGoToDeclarationThroughALibrarysSourceDelegationLandsOnEveryTargetClause(ONLY_KEY)
    }

    fun testGoToDeclarationFromAnOnlyKeyThroughALibrarysSourceDelegationLandsOnEveryTargetClauseWithTheExpanderOn() = withTheExpanderOn {
        assertGoToDeclarationThroughALibrarysSourceDelegationLandsOnEveryTargetClause(ONLY_KEY)
    }

    private fun assertGoToDeclarationThroughALibrarysSourceDelegationLandsOnEveryTargetClause(
        caller: String = "defmodule Caller do\n  def run, do: Delegating.<caret>f(1)\nend\n",
    ) {
        val library = File(testDataPath, "library_delegation").absoluteFile
        val root = { name: String -> LocalFileSystem.getInstance().refreshAndFindFileByIoFile(File(library, name))!! }
        BeamLibraryFixture.addLibrary(project, module, "library-delegation", listOf(root("ebin")), listOf(root("lib")))
        myFixture.configureByText("caller.ex", caller)

        assertEquals(
            listOf("delegating.ex: def f(0), do: 0", "delegating.ex: def f(x), do: x"),
            myFixture.gotoDeclarationTargetsAtCaret().orEmpty().map { it.destinationLine().let { (file, _, text) -> "$file: $text" } },
        )
    }

    private companion object {
        const val ONLY_KEY = "defmodule Caller do\n  import Delegating, only: [<caret>f: 1]\n  def run, do: f(1)\nend\n"
    }
}
