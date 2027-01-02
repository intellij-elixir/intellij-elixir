package org.elixir_lang.expander

import com.intellij.codeInsight.highlighting.actions.HighlightUsagesAction
import com.intellij.openapi.application.WriteAction
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiManager
import com.intellij.psi.PsiPolyVariantReference
import com.intellij.psi.search.LocalSearchScope
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.refactoring.rename.impl.RenameOptions
import com.intellij.refactoring.rename.impl.TextOptions
import com.intellij.refactoring.rename.impl.buildQuery
import org.elixir_lang.beam.Decompiler
import org.elixir_lang.code_insight.GtduTarget
import org.elixir_lang.code_insight.gotoDeclarationTargetsAtCaret
import org.elixir_lang.code_insight.completion.parameterTail
import org.elixir_lang.code_insight.completion.shownLookup
import org.elixir_lang.code_insight.completion.shownPresentation
import org.elixir_lang.code_insight.parameterInfoSignaturesAtCaret
import org.elixir_lang.code_insight.renameTargetsAtCaret
import org.elixir_lang.declaration.CandidateSource
import org.elixir_lang.declaration.Use
import org.elixir_lang.declaration.enableExpander
import org.elixir_lang.declaration.underTheAssertionKey
import org.elixir_lang.documentation.CompiledBuild
import org.elixir_lang.documentation.ElixirDocumentationProvider
import org.elixir_lang.documentation.LIBRARY_SOURCE
import org.elixir_lang.documentation.addCompiledLibrary
import org.elixir_lang.documentation.addCompiledSource
import org.elixir_lang.documentation.quickDocumentationAtCaret
import org.elixir_lang.expander.ExpanderSourceRows.locationOf
import org.elixir_lang.expander.ExpanderSourceRows.read
import org.elixir_lang.expander.ExpanderSourceRows.rows
import org.elixir_lang.expander.ExpanderSourceRows.use
import org.elixir_lang.expander.TypeQualifierShapes.using
import org.elixir_lang.intellij_elixir.Quoter
import org.elixir_lang.language_level.ElixirLanguageFeature.UNREQUIRED_MACRO_CALLED_AS_FUNCTION
import org.elixir_lang.model.psi.ElixirRenameTarget
import org.elixir_lang.model.psi.config.caret
import org.elixir_lang.model.psi.highlightUsagesInFileByAction
import org.elixir_lang.psi.AtUnqualifiedNoParenthesesCall
import kotlin.time.Duration.Companion.seconds

/**
 * The value navigation reads: what lies outside the asker's own expansion only where it is held, each ask that finds
 * it not held starting its warm-up, and the computing value, which every other feature reads, sharing what is warmed.
 */
class NavigationHeldTest : LegSdkFixtureTestCase() {
    override val source: CandidateSource = ExpanderSource.Navigation

    private val holder: ProjectModules get() = ProjectModules.getInstance(project)

    private val warmUp: ExpanderWarmUp get() = ExpanderWarmUp.getInstance(project)

    override fun setUp() {
        // Before the platform counts the threads a test leaves, so the quoter's connection is already open.
        Quoter.compile(":ok", 60.seconds)
        super.setUp()
        enableExpander(myFixture.testRootDisposable)
    }

    /**
     * A remote call into a module whose expansion isn't held runs no expansion of it: the index finds the definition,
     * uncertain, and once the warm-up the ask started has run, the expansion's. Before Elixir 1.13 the asker's own run
     * reads the macros of each module it calls, so the expansion is held already.
     */
    fun testAColdCallIntoAnotherModuleRunsNoExpansionOfItAndTheAskAfterTheWarmUpFindsItsDefinition() {
        val use = remoteCallIntoB()

        val (cold, runs) = cold(use)

        assertEquals(
            rows(
                "cold" to FIRST_FOUND_IN_B,
                "runs" to "",
                "warm" to FOUND_IN_B,
            ),
            rows("cold" to cold, "runs" to runs, "warm" to ask(use)),
        )
    }

    /**
     * A call in a `quote` whose using module's expansion isn't held runs no expansion of it: nothing is known, and once
     * the warm-up the ask started has run, Go to Declaration lands on the using module's definition.
     */
    fun testAColdCallInAQuoteRunsNoExpansionOfTheUsingModuleAndGoToAfterTheWarmUpLandsOnItsDefinition() {
        add("a.ex", USES_U)
        val use = heldUse(QUOTES_X, "do: x(1)", "x(1)", "u.ex")

        val (cold, runs) = cold(use)
        myFixture.caret("lib/u.ex", "do: <caret>x(1)")

        assertEquals(
            rows("cold" to "absence MODULE", "runs" to "", "warm" to "a.ex:3"),
            rows("cold" to cold, "runs" to runs, "warm" to goTo().orEmpty().joinToString()),
        )
    }

    /**
     * A `@spec` in a `quote` whose using module's expansion isn't held finds nothing, though the quote's own module
     * defines the name it specifies: that module's definition is not where the injected `@spec` is read.
     */
    fun testAColdSpecInAQuoteFindsNothingOfTheQuotesOwnModule() {
        add("a.ex", USES_U)
        val file = add(
            "u.ex",
            "defmodule U do\n  def x(a), do: {:u, a}\n\n  defmacro __using__(_) do\n    quote do\n" +
                "      @spec x(integer) :: integer\n      def run, do: x(1)\n    end\n  end\nend\n",
        )
        held(file)
        val use = read {
            val head = ExpanderSourceRows.call(file, "@spec x(integer)", "x(integer)")
            Use.specification(head, PsiTreeUtil.getParentOfType(head, AtUnqualifiedNoParenthesesCall::class.java)!!)!!
        }

        val (cold, runs) = cold(use)

        assertEquals(rows("cold" to "absence MODULE", "runs" to ""), rows("cold" to cold, "runs" to runs))
    }

    /** Highlighting the quote's file holds the using module's expansion, so the first Go to Declaration needs no warm-up. */
    fun testTheFirstGoToAtACallInAQuoteAfterItsFileIsHighlightedLandsOnTheUsingModulesDefinitionWithNoWarmUp() {
        add("a.ex", USES_U)
        add("u.ex", QUOTES_X)
        myFixture.caret("lib/u.ex", "do: <caret>x(1)")
        myFixture.doHighlighting()

        val (landed, runs, started) = firstGoTo()

        assertEquals(
            rows("landed" to "a.ex:3", "runs" to "", "warm-up started" to "false"),
            rows("landed" to landed, "runs" to runs, "warm-up started" to started),
        )
    }

    /** The using module's expansion outlives its file's PSI, so the first Go to Declaration after a GC needs no warm-up. */
    fun testTheFirstGoToAtACallInAQuoteAfterItsFileIsHighlightedAndTheUsingModulesPsiIsCollectedLandsWithNoWarmUp() {
        val a = add("a.ex", USES_U).virtualFile
        add("u.ex", QUOTES_X)
        myFixture.caret("lib/u.ex", "do: <caret>x(1)")
        myFixture.doHighlighting()
        val collected = psiLetGo(project, a)

        val (landed, runs, started) = firstGoTo()

        assertEquals(
            rows("a.ex collected" to "true", "landed" to "a.ex:3", "runs" to "", "warm-up started" to "false"),
            rows("a.ex collected" to collected.toString(), "landed" to landed, "runs" to runs, "warm-up started" to started),
        )
    }

    /** A module in two source copies runs neither's expansion, and once warmed, each copy's definition is offered. */
    fun testACallIntoAModuleInTwoCopiesRunsNeithersExpansionAndTheAskAfterTheWarmUpOffersBoth() {
        add("b1.ex", B)
        add("b2.ex", B)
        val use = asker()

        val (cold, runs) = cold(use)

        assertEquals(
            rows(
                "cold" to "B.f/1 INDEXED VALID via [] line 2 INDEX\nabsence SEVERAL",
                "runs" to "",
                "warm" to "B.f/1 OWN VALID via [] line 2 SEVERAL\nB.f/1 OWN VALID via [] line 2 SEVERAL\nabsence SEVERAL",
            ),
            rows("cold" to cold, "runs" to runs, "warm" to ask(use)),
        )
    }

    /**
     * A head a `.beam`'s macro injected, whose mirror isn't built, is no find but an UNPLACED gap, not the call of the
     * macro, and the ask builds no mirror; once the warm-up has built it, the head is placed in it, as the computing
     * value places it.
     */
    fun testAHeadACompiledMacroInjectedIsUnplacedUntilItsMirrorIsBuiltThenPlacedAsTheComputingValuePlacesIt() {
        val beam = addPlaced()
        val use = placedAsker()

        val (cold, runs) = cold(use)
        val warm = ask(use)

        assertEquals(
            rows(
                "cold" to "absence UNPLACED",
                "runs" to "",
                "warm" to "A.f/0 USE VALID via [use Placed] line ${usingLine(beam)}\nabsence certain",
                "computing" to warm,
            ),
            rows("cold" to cold, "runs" to runs, "warm" to warm, "computing" to ask(use, ExpanderSource)),
        )
    }

    /** Go to Declaration at a call of a function an argument of a `.beam`'s macro names lands on that argument with no mirror built. */
    fun testTheFirstGoToAtAFunctionAnArgumentOfACompiledMacroNamesLandsOnTheArgument() {
        openCallOfNamed("greet(1)", "do: <caret>greet(1)")

        val (landed, runs) = firstGoTo()

        assertEquals(
            rows("landed" to "a.ex:3", "runs" to "", "warm" to "a.ex:3"),
            rows("landed" to landed, "runs" to runs, "warm" to goTo().orEmpty().joinToString()),
        )
    }

    /**
     * Parameter Info at a call of such a function, on the EDT as the IDE has it, which may not read the text of the macro,
     * shows nothing rather than what the call of the macro says, and its parameters once the warm-up that asks for has run.
     */
    fun testParameterInfoOnTheEdtAtAFunctionAnArgumentOfACompiledMacroNamesShowsItsParametersOnceWarmed() {
        openCallOfNamed("greet()", "do: greet(<caret>)")

        val cold = inTheBackground { underTheAssertionKey(myFixture.testRootDisposable) { myFixture.parameterInfoSignaturesAtCaret() } }.first

        assertEquals(
            rows("cold" to "", "warm" to "person"),
            rows("cold" to cold.joinToString(), "warm" to myFixture.parameterInfoSignaturesAtCaret().joinToString()),
        )
    }

    /** The first Quick Documentation at a call of such a function, in the background as the IDE asks it, shows its parameters and docs. */
    fun testTheFirstQuickDocumentationAtAFunctionAnArgumentOfACompiledMacroNamesShowsItsParametersAndDocs() {
        openCallOfNamed("greet(1)", "do: <caret>greet(1)")

        val documentation = inTheBackground { myFixture.quickDocumentationAtCaret(project).orEmpty() }.first

        assertEquals(
            rows("head" to "greet(person)", "documented" to "true"),
            rows("head" to documentation.lines().firstOrNull { it.startsWith("greet") }.orEmpty(), "documented" to ("Says hello." in documentation).toString()),
        )
    }

    /** The first completion of such a function, in the background as the IDE asks it, shows its parameters. */
    fun testTheFirstCompletionOfAFunctionAnArgumentOfACompiledMacroNamesShowsItsParameters() {
        openCallOfNamed("gree", "do: gree<caret>")

        val shown = inTheBackground { myFixture.shownLookup().items.map { shownPresentation(it).itemText + parameterTail(it) } }.first

        assertEquals(listOf("greet(person)", "greeted(person)"), shown)
    }

    /**
     * A head a `.beam`'s macro injected, asked for while a warm-up for the `.beam` as it was is still queued, and again
     * once the `.beam` is rebuilt, is placed in the rebuilt `.beam`'s mirror once the warm-ups have run: the queued
     * warm-up builds the `.beam`'s mirror as it is, not as the first ask read it.
     */
    fun testAHeadAskedForAfterItsBeamIsRebuiltIsPlacedOnceTheWarmUpsHaveRun() {
        val beam = addPlaced()
        val use = placedAsker()

        // No warm-up runs while the write action holds, so the first ask's is still queued when the second asks.
        val (stale, rebuilt) = inAWriteAction {
            val stale = answered(use)
            beam.setBinaryContent(beam.contentsToByteArray())
            stale to answered(use)
        }

        assertEquals(
            rows(
                "stale" to "absence UNPLACED",
                "rebuilt" to "absence UNPLACED",
                "after" to "A.f/0 USE VALID via [use Placed] line ${usingLine(beam)}\nabsence certain",
            ),
            rows("stale" to stale, "rebuilt" to rebuilt, "after" to warmUp.asynchronous { ask(use) }),
        )
    }

    /**
     * A call into another module, asked for while a warm-up another file's ask queued for that module is still queued,
     * finds the module's definition once the warm-ups have run, though that other file is deleted before its warm-up runs.
     */
    fun testACallAskedForWhileADeletedFilesWarmUpIsQueuedFindsItsDefinitionOnceTheWarmUpsHaveRun() {
        add("b.ex", B)

        assertEquals(
            rows("asked" to FIRST_FOUND_IN_B, "after" to FOUND_IN_B),
            askedWhileADeletedFilesWarmUpIsQueued(),
        )
    }

    /**
     * A call into a module in two copies, asked for while a warm-up another file's ask queued for those copies is still
     * queued, offers each copy's definition once the warm-ups have run, though that other file is deleted before its
     * warm-up runs.
     */
    fun testACallIntoTwoCopiesAskedForWhileADeletedFilesWarmUpIsQueuedOffersBothOnceTheWarmUpsHaveRun() {
        add("b1.ex", B)
        add("b2.ex", B)

        assertEquals(
            rows(
                "asked" to "B.f/1 INDEXED VALID via [] line 2 INDEX\nabsence SEVERAL",
                "after" to "B.f/1 OWN VALID via [] line 2 SEVERAL\nB.f/1 OWN VALID via [] line 2 SEVERAL\nabsence SEVERAL",
            ),
            askedWhileADeletedFilesWarmUpIsQueued(),
        )
    }

    /**
     * A call into a module in two copies, the first deleted while the warm-up its ask queued is still queued, finds the
     * other copy's definition once the warm-ups have run.
     */
    fun testACallIntoTwoCopiesTheFirstDeletedWhileItsWarmUpIsQueuedFindsTheOtherOnceTheWarmUpsHaveRun() =
        assertACopyDeletedWhileItsWarmUpIsQueuedLeavesTheOther("b1.ex")

    /**
     * A call into a module in two copies, the second deleted while the warm-up its ask queued is still queued, finds the
     * other copy's definition once the warm-ups have run.
     */
    fun testACallIntoTwoCopiesTheSecondDeletedWhileItsWarmUpIsQueuedFindsTheOtherOnceTheWarmUpsHaveRun() =
        assertACopyDeletedWhileItsWarmUpIsQueuedLeavesTheOther("b2.ex")

    /** `a.ex`'s ask for `B.f(1)`, `B` in `b1.ex` and `b2.ex`, with [deleted] gone before the warm-up the ask queued runs. */
    private fun assertACopyDeletedWhileItsWarmUpIsQueuedLeavesTheOther(deleted: String) {
        val copies = listOf("b1.ex", "b2.ex").associateWith { add(it, B) }
        val use = asker()

        // No warm-up runs while the write action holds, so the ask's is still queued when the copy goes.
        val asked = inAWriteAction {
            val asked = answered(use)
            copies.getValue(deleted).virtualFile.delete(this)
            asked
        }

        assertEquals(
            rows("asked" to "B.f/1 INDEXED VALID via [] line 2 INDEX\nabsence SEVERAL", "after" to "B.f/1 OWN VALID via [] line 2\nabsence certain"),
            rows("asked" to asked, "after" to warmUp.asynchronous { ask(use) }),
        )
    }

    /**
     * `a.ex`'s and `c.ex`'s asks for `B.f(1)`, with `a.ex` deleted before the warm-up its ask queued runs: `c.ex`'s
     * answer then, and once the warm-ups have run.
     */
    private fun askedWhileADeletedFilesWarmUpIsQueued(): String {
        val deleted = asker()
        val use = heldUse("defmodule C do\n  def g, do: B.f(1)\nend\n", "B.f(1)", "B.f(1)", "c.ex")

        // No warm-up runs while the write action holds, so `a.ex`'s is still queued when `c.ex` asks and `a.ex` goes.
        val asked = inAWriteAction {
            answered(deleted)
            val asked = answered(use)
            deleted.entrance.containingFile.virtualFile.delete(this)
            asked
        }

        return rows("asked" to asked, "after" to warmUp.asynchronous { ask(use) })
    }

    /** What the navigation value's ask warmed, the computing value's next answer reads, running nothing again. */
    fun testAWarmUpTheNavigationValueStartsServesTheComputingValuesNextAnswerWithNoSecondRun() {
        val use = remoteCallIntoB()
        val (_, coldRuns) = cold(use)

        val (answer, runs) = holder.runs { ask(use, ExpanderSource) }

        assertEquals(
            rows("cold runs" to "", "computing" to "B.f/1 OWN VALID via [] line 2\nabsence certain", "runs" to ""),
            rows("cold runs" to coldRuns, "computing" to answer, "runs" to runs.joinToString()),
        )
    }

    /** Outside [ExpanderWarmUp.asynchronous], a test's first ask warms first, so it finds what the IDE finds once warmed. */
    fun testOutsideAsynchronousTheFirstAskFindsTheDefinition() {
        val use = remoteCallIntoB()

        assertEquals("B.f/1 OWN VALID via [] line 2\nabsence certain", ask(use))
    }

    /**
     * The call's reference, which caches what it resolves to, resolves a head a compiled macro injected to nothing
     * while its mirror isn't built, and once the warm-up has built it, to the placed clause, not what it cached.
     */
    fun testAReferenceResolvedBeforeTheWarmUpResolvesToThePlacedHeadAfterIt() {
        val beam = addPlaced()
        val reference = reference(placedAsker())

        val (cold, runs) = inTheBackground { resolved(reference) }

        assertEquals(
            rows("cold" to "", "runs" to "", "warm" to "Elixir.Placed.beam.decompiled.ex:${usingLine(beam)} defmacro __using__(_) do"),
            rows("cold" to cold, "runs" to runs, "warm" to resolved(reference)),
        )
    }

    /** Go to Declaration at a call of a head a compiled macro injected lands, once warmed, on the clause that places it. */
    fun testGoToAtAHeadACompiledMacroInjectedLandsOnItsPlacedClause() {
        val beam = addPlaced()
        add("a.ex", "defmodule A do\n  use Placed\n  def g, do: f()\nend\n")
        myFixture.caret("lib/a.ex", "do: <caret>f()")

        assertEquals(listOf("Elixir.Placed.beam.decompiled.ex:${usingLine(beam)}"), goTo())
    }

    /**
     * The first Go to Declaration at a call of a function a compiled `use` writes, its module's expansion held, lands on the
     * `def` in the attached source, building no mirror.
     */
    fun testTheFirstGoToAtAFunctionACompiledUseWritesLandsOnItsDefInTheAttachedSource() {
        myFixture.addCompiledSource(DEPOT)
        held(add("shop.ex", USES_DEPOT))
        myFixture.caret(add("a.ex", CALLS_SHOP).virtualFile, "Shop.<caret>insert(1)")
        held(myFixture.file)

        val (landed, runs, _) = firstGoTo()

        assertEquals(rows("landed" to INSERT, "runs" to ""), rows("landed" to landed, "runs" to runs))
    }

    /**
     * An ask on the EDT that finds the module's expansion held, but nothing of the library's source, finds nothing and
     * parses nothing. The next, once the warm-up it started has run, finds the `def`.
     */
    fun testAnAskOnTheEdtFindsAFunctionACompiledUseWritesOnceItsSourceIsWarmed() {
        val use = askerOfShop(shopHeld = true)

        assertEquals(
            rows("cold" to "absence UNPLACED", "runs" to "", "warm" to INSERT),
            onTheEdt(use).let { (cold, runs) -> rows("cold" to cold, "runs" to runs, "warm" to foundOnTheEdt(use).first) },
        )
    }

    /** With no expansion held either, each ask on the EDT finds nothing until it finds the `def`, never the mirror. */
    fun testAnAskOnTheEdtFindsAFunctionACompiledUseWritesOnceItsModuleAndItsSourceAreWarmed() {
        val use = askerOfShop(shopHeld = false)

        val asks = generateSequence { foundOnTheEdt(use) }.take(MOST_WAITS + 1).toList()

        assertEquals(rows("runs" to "", "last" to INSERT), rows("runs" to asks.joinToString("") { it.second }, "last" to asks.last().first))
        assertEmpty(asks.map { it.first }.filterNot { it == INSERT || it.isEmpty() })
    }

    /** Highlight Usages in File on the EDT at the same call marks it once the warm-ups have run, and expands nothing there. */
    fun testHighlightUsagesInFileOnTheEdtAtAFunctionACompiledUseWritesMarksItOnceWarmed() {
        askerOfShop(shopHeld = false)
        myFixture.caret("lib/a.ex", "Shop.<caret>insert(1)")

        val asks = generateSequence {
            inTheBackground { underTheAssertionKey(myFixture.testRootDisposable) { myFixture.highlightUsagesInFileByAction() } }
        }.take(MOST_WAITS + 1).toList()

        assertEquals(
            rows("runs" to "", "marked" to "insert"),
            rows("runs" to asks.joinToString("") { it.second }, "marked" to asks.flatMap { it.first }.distinct().joinToString()),
        )
    }

    /** The use of `Shop.insert/1`, which the compiled `use Depot` writes, in `a.ex`, whose own expansion is held. */
    private fun askerOfShop(shopHeld: Boolean): Use.OfCall {
        myFixture.addCompiledSource(DEPOT)
        val shop = add("shop.ex", USES_DEPOT)
        if (shopHeld) held(shop)

        return heldUse(CALLS_SHOP, "Shop.insert(1)", "Shop.insert(1)")
    }

    /** [cold], on the EDT as the IDE has it, which may not expand. */
    private fun onTheEdt(use: Use): Pair<String, String> =
        inTheBackground { underTheAssertionKey(myFixture.testRootDisposable) { ask(use) } }

    /** Where [use]'s finds are as [onTheEdt] asks, `, `-separated, and the runs the ask made there. */
    private fun foundOnTheEdt(use: Use): Pair<String, String> = inTheBackground {
        underTheAssertionKey(myFixture.testRootDisposable) {
            read { source.candidates(use, false).joinToString { locationOf(it.element) } }
        }
    }

    /** Go to Declaration at a `defdelegate` to a head a compiled macro injected lands, once warmed, on its placed clause. */
    fun testGoToAtADelegationToAHeadACompiledMacroInjectedLandsOnItsPlacedClause() {
        val beam = addPlaced()
        add("a.ex", "defmodule A do\n  use Placed\nend\n")
        add("d.ex", "defmodule D do\n  defdelegate f(), to: A\nend\n")
        myFixture.caret("lib/d.ex", "defdelegate <caret>f()")

        assertEquals(listOf("Elixir.Placed.beam.decompiled.ex:${usingLine(beam)}"), goTo())
    }

    /** The call's reference into a module in two copies resolves to the one the index finds, then, once warmed, to both. */
    fun testAReferenceResolvedBeforeTheWarmUpResolvesToEachCopyAfterIt() {
        add("b1.ex", B)
        add("b2.ex", B)
        val reference = reference(asker())

        val (cold, runs) = inTheBackground { resolved(reference) }

        assertEquals(
            rows("cold" to "b1.ex:2 def f(x), do: x", "runs" to "", "warm" to "b1.ex:2 def f(x), do: x\nb2.ex:2 def f(x), do: x"),
            rows("cold" to cold, "runs" to runs, "warm" to resolved(reference)),
        )
    }

    /** Highlight Usages in File, on the EDT at a call of a head a compiled macro injected, builds no mirror. */
    fun testHighlightUsagesInFileOnTheEdtBuildsNoMirror() =
        assertTheEdtBuildsNoMirror(USES_PLACED, " <caret>f()", DELEGATES_TO_A) { assertTrue(myFixture.testAction(HighlightUsagesAction()).isEnabled) }

    /**
     * Highlight Usages in File, on the EDT at a type of `Placed`, which has no source and no `@type`, builds no mirror.
     */
    fun testHighlightUsagesInFileOnTheEdtAtATypeOfACompiledModuleBuildsNoMirror() =
        assertTheEdtBuildsNoMirror(TYPE_OF_PLACED, "Placed.<caret>t()") { myFixture.testAction(HighlightUsagesAction()) }

    /**
     * Highlight Usages in File, on the EDT at a definition in a `quote`, reads the behaviours of the module that `use`s it
     * only where they are held, so it runs no expansion of that module.
     */
    fun testHighlightUsagesInFileOnTheEdtAtADefinitionInAQuoteRunsNoExpansionOfTheUsingModule() =
        assertTheEdtBuildsNoMirror(QUOTES_X_DEFINITION, "def <caret>x(a)", USES_U_AND_B) {
            myFixture.highlightUsagesInFileByAction()
        }

    /**
     * The rename dialog's validator, on the EDT, at a function an EEx call declares in a module whose `use` also injects
     * a head of its name, builds no mirror, though a delegation in another module renames with it.
     */
    fun testTheRenameDialogsValidatorOnTheEdtBuildsNoMirror() =
        assertTheEdtBuildsNoMirror(USES_PLACED, ":<caret>f,", DELEGATES_TO_A) {
            renameTargets().forEach { (it as ElixirRenameTarget).validator() }
        }

    /** In-place rename's search of the file, on the EDT, from the same function, builds no mirror. */
    fun testInPlaceRenamesSearchOnTheEdtBuildsNoMirror() =
        assertTheEdtBuildsNoMirror(USES_PLACED, ":<caret>f,", DELEGATES_TO_A) {
            val options = RenameOptions(TextOptions(commentStringOccurrences = false, textOccurrences = false), LocalSearchScope(myFixture.file))
            renameTargets().forEach { target -> buildQuery(project, target, options).findAll() }
        }

    fun testHighlightUsagesInFileOnTheEdtAtAnImplementationOfACompiledCallbackBuildsNoText() =
        assertTheEdtBuildsNoTextOfABehaviour { myFixture.highlightUsagesInFileByAction() }

    fun testTheRenameDialogsValidatorOnTheEdtAtAnImplementationOfACompiledCallbackBuildsNoText() =
        assertTheEdtBuildsNoTextOfABehaviour { (renameTargets().single() as ElixirRenameTarget).validator() }

    fun testInPlaceRenamesSearchOnTheEdtAtAnImplementationOfACompiledCallbackBuildsNoText() =
        assertTheEdtBuildsNoTextOfABehaviour {
            val options = RenameOptions(TextOptions(commentStringOccurrences = false, textOccurrences = false), LocalSearchScope(myFixture.file))
            buildQuery(project, renameTargets().single(), options).findAll()
        }

    /** Completion holds the behaviour's `.beam` for a callback it offers, and reads its text only when asked for its docs. */
    fun testOfferingACompiledCallbackBuildsNoText() =
        assertTheEdtBuildsNoTextOfABehaviour(head = "def g<caret>") {
            assertContainsElements(myFixture.shownLookup().items.map { it.lookupString }, "go")
        }

    /** As a popup kept open over the list, such as Quick Definition's, asks for each item it moves to. */
    fun testAskingForTheElementOfAnOfferedCompiledCallbackBuildsNoText() =
        assertTheEdtBuildsNoTextOfABehaviour(head = "def g<caret>") {
            val item = myFixture.shownLookup().items.single { it.lookupString == "go" }

            assertNull(ElixirDocumentationProvider().getDocumentationElementForLookupItem(PsiManager.getInstance(project), item.`object`, myFixture.file))
        }

    /**
     * [gesture] on the EDT as the IDE has it, at [head] in a module of the behaviour `Ruled`, which has no source, builds
     * no decompiled text. At the head of an implementation its target is the callback.
     */
    private fun assertTheEdtBuildsNoTextOfABehaviour(head: String = "def <caret>go(x), do: x", gesture: () -> Unit) {
        val beam = myFixture.addCompiledLibrary("defmodule Ruled do\n  @callback go(term) :: term\nend\n", CompiledBuild("Ruled"))
            .findChild("Elixir.Ruled.beam")!!
        add("a.ex", "defmodule A do\n  @behaviour Ruled\n\n  ${head.replace("<caret>", "")}\nend\n")
        myFixture.caret("lib/a.ex", head)
        held(myFixture.file)
        // Held, as the text goes with it.
        val compiled = read { PsiManager.getInstance(project).findFile(beam)!! }

        assertEquals("", inTheBackground { underTheAssertionKey(myFixture.testRootDisposable, gesture) }.second)
        assertNull(read { holder.builtMirror(compiled.virtualFile) })
        if (head.contains(", do:")) assertEquals("[Callback(Ruled.go/1, macro=false)]", renameTargets().toString())
    }

    /**
     * [gesture] at the caret in [marked] in `a.ex`, [text], beside [others] (each a `lib/` path and its text), on the EDT
     * as the IDE has it, which may not expand and leaves each warm-up to the background: it reads no mirror and runs no
     * expansion.
     */
    private fun assertTheEdtBuildsNoMirror(text: String, marked: String, vararg others: Pair<String, String>, gesture: () -> Unit) {
        addPlaced()
        others.forEach { (path, other) -> add(path, other) }
        add("a.ex", text)
        myFixture.caret("lib/a.ex", marked)
        held(myFixture.file)

        assertEquals("", inTheBackground { underTheAssertionKey(myFixture.testRootDisposable, gesture) }.second)
    }

    /** The rename targets at the caret, at least one. */
    private fun renameTargets() = myFixture.renameTargetsAtCaret().also { assertNotEmpty(it) }

    /** `b.ex`, [B], and the use of `B.f/1` in the asker, `a.ex`, whose expansion is held. */
    private fun remoteCallIntoB(): Use {
        add("b.ex", B)

        return asker()
    }

    /** The use of `B.f/1` in `a.ex`, whose own expansion is held. */
    private fun asker(): Use.OfCall = heldUse("defmodule A do\n  def g, do: B.f(1)\nend\n", "B.f(1)", "B.f(1)")

    /** The use of `f/0`, the head `use Placed` injects, in `a.ex`, whose own expansion is held. */
    private fun placedAsker(): Use.OfCall = heldUse(CALLS_PLACED, "do: f()", "f()")

    /** The use written as [call] at [at] in [path], [text], whose own expansion is held. */
    private fun heldUse(text: String, at: String, call: String, path: String = "a.ex"): Use.OfCall {
        val file = add(path, text)
        held(file)

        return use(file, at, call)
    }

    /** [source]'s answer to [use] with each warm-up left to the background, as [inTheBackground] runs it. */
    private fun cold(use: Use): Pair<String, String> = inTheBackground { ask(use) }

    /**
     * [block]'s value with each warm-up left to the background, as in the IDE, then the runs it made on this thread,
     * `, `-separated; the warm-up it started, if any, has run, and the re-read it queued.
     */
    private fun <T> inTheBackground(block: () -> T): Pair<T, String> {
        val (answer, runs) = withWarmUpsInTheBackground { holder.runs(block) }

        return answer to runs.joinToString()
    }

    /** [block]'s value, computed in a write action [inTheBackground]. */
    private fun <T> inAWriteAction(block: () -> T): T = inTheBackground { WriteAction.compute<T, Throwable> { block() } }.first

    /** The reference of [use]'s call. */
    private fun reference(use: Use.OfCall): PsiPolyVariantReference = read { use.entrance.reference } as PsiPolyVariantReference

    /** What [reference] resolves to, one a line: its file, line and first line of text. */
    private fun resolved(reference: PsiPolyVariantReference): String =
        read {
            reference.multiResolve(false).joinToString("\n") { result ->
                result.element!!.let { "${locationOf(it)} ${it.text.lineSequence().first()}" }
            }
        }

    /** Go to Declaration's targets at the caret, each as `file:line`. */
    private fun goTo(): List<String?>? = myFixture.gotoDeclarationTargetsAtCaret()?.map(::landing)

    /**
     * [goTo]'s targets with each warm-up left to the background, `, `-separated, the runs the thread that resolved them
     * made, `, `-separated, and whether it started a warm-up.
     */
    private fun firstGoTo(): Triple<String, String, String> {
        val before = warmUp.pending
        val (targets, runs) = withWarmUpsInTheBackground { myFixture.gotoDeclarationTargetsAtCaret(holder::runs) }

        return Triple(targets?.map(::landing).orEmpty().joinToString(), runs.joinToString(), (warmUp.pending !== before).toString())
    }

    /** Where [target] lands, as `file:line`. */
    private fun landing(target: GtduTarget): String? = target.destination?.let(::locationOf)

    /** The line [beam]'s decompiled text writes `defmacro __using__` on, which moves with the Elixir that compiled it. */
    private fun usingLine(beam: VirtualFile): Int =
        Decompiler().decompile(beam).lineSequence().indexOfFirst { it.trimStart().startsWith("defmacro __using__(") } + 1

    /**
     * `a.ex`, its expansion held, open at the caret in [marked]: `:greet` and `:greeted` are what the compiled [NAMES]'s
     * macro names functions by, and `g/0` is [call].
     */
    private fun openCallOfNamed(call: String, marked: String) {
        myFixture.addCompiledSource(NAMES, emptyList())
        add("a.ex", "defmodule A do\n  require Names\n  Names.named :greet\n  Names.named :greeted\n  def g, do: $call\nend\n")
        myFixture.caret("lib/a.ex", marked)
        held(myFixture.file)
    }

    /** [text] as the project's `lib/[path]`, indexed. */
    private fun add(path: String, text: String): PsiFile = caller(text, "lib/$path")

    private companion object {
        /** `B.f(1)` once `B`'s expansion is held. */
        const val FOUND_IN_B = "B.f/1 OWN VALID via [] line 2\nabsence certain"

        /** `B.f(1)` at the first ask, its asker's own expansion held. */
        val FIRST_FOUND_IN_B =
            if (UNREQUIRED_MACRO_CALLED_AS_FUNCTION.isSufficient(legLevel())) {
                "B.f/1 INDEXED VALID via [] line 2 INDEX\nabsence MODULE"
            } else {
                FOUND_IN_B
            }

        /** `A` uses `Placed`, declares `f/1` with EEx, and calls both `f`s. */
        const val USES_PLACED = "defmodule A do\n  use Placed\n  require EEx\n  EEx.function_from_string(:def, :f, \"<%= a %>\", [:a])\n" +
            "  def g, do: f()\n  def h, do: f(1)\nend\n"

        /** `c.ex`, delegating `f/1` to `A`. */
        val DELEGATES_TO_A = "c.ex" to "defmodule C do\n  defdelegate f(a), to: A\nend\n"

        /** `Depot`, whose `__using__` quotes a definition of `insert/2`, on line 4, with a default. */
        const val DEPOT = "defmodule Depot do\n  defmacro __using__(_) do\n    quote do\n      def insert(struct, opts \\\\ []), do: {struct, opts}\n" +
            "    end\n  end\nend\n"

        /** Where [DEPOT] writes `insert/2`. */
        const val INSERT = "$LIBRARY_SOURCE:4"

        const val USES_DEPOT = "defmodule Shop do\n  use Depot\nend\n"

        const val CALLS_SHOP = "defmodule A do\n  def go, do: Shop.insert(1)\nend\n"

        /** The expansion, then the source's forms: what an ask in [CALLS_SHOP] waits for, one ask after another. */
        const val MOST_WAITS = 2

        const val TYPE_OF_PLACED = "defmodule A do\n  @type p :: Placed.t()\nend\n"

        /** `Names`, whose `named/1` quotes a documented definition, of one parameter, by the name it is given. */
        const val NAMES = "defmodule Names do\n  defmacro named(name) do\n    quote do\n      @doc \"Says hello.\"\n" +
            "      def unquote(name)(person), do: person\n    end\n  end\nend\n"

        const val B = "defmodule B do\n  def f(x), do: x\nend\n"

        /** `U`, whose `__using__` quotes a call of `x/1`. */
        val QUOTES_X = using("U", "def run, do: x(1)")

        /** `U`, whose `__using__` quotes a definition of `x/1`. */
        val QUOTES_X_DEFINITION = using("U", "def x(a), do: a")

        /** `c.ex`, whose `C` uses `U` and implements the `x/1` callback of `B`, beside it. */
        val USES_U_AND_B = "c.ex" to "defmodule B do\n  @callback x(term) :: term\nend\n\ndefmodule C do\n  @behaviour B\n  use U\nend\n"

        /** `A`, which uses `U` and defines `x/1`. */
        const val USES_U = "defmodule A do\n  use U\n  def x(a), do: {:a, a}\nend\n"
    }
}
