package org.elixir_lang.code_insight.completion

import org.elixir_lang.code_insight.CompletionAttempt
import org.elixir_lang.code_insight.completionAttemptAtCaret
import org.elixir_lang.declaration.CompletionPosition
import org.elixir_lang.declaration.Visible
import org.elixir_lang.declaration.disableExpander
import org.elixir_lang.declaration.enableExpander
import org.elixir_lang.expander.ExpanderSource
import org.elixir_lang.expander.ExpanderSourceRows.arity
import org.elixir_lang.expander.ExpanderSourceRows.call
import org.elixir_lang.expander.ExpanderSourceRows.read
import org.elixir_lang.expander.ExpanderSourceRows.renderVisible
import org.elixir_lang.expander.ExpanderSourceRows.withExpanderSwitch
import org.elixir_lang.expander.LegSdkFixtureTestCase
import org.elixir_lang.expander.TypeQualifierShapes.STOPS
import org.elixir_lang.expander.legLevel
import org.elixir_lang.language_level.ElixirLanguageFeature.NORMALIZED_IDENTIFIERS
import org.elixir_lang.model.psi.config.caret
import org.elixir_lang.psi.call.Call

/**
 * What basic completion offers where the expander can't be sure a definition is Elixir's: completion suggests, so it
 * offers such a definition too. The walk, which marks nothing, offers what it offered before.
 */
class UncertainCompletionHeavyTest : LegSdkFixtureTestCase() {
    fun testAfterAModuleWrittenTwiceTheWalkOffersItsFunctions() {
        disableExpander(testRootDisposable)
        twice()

        assertContainsElements(offered("Twice.g<caret>"), "g")
    }

    fun testAfterAModuleWrittenTwiceItsFunctionsAreOfferedWithTheExpanderBehindCompletion() {
        enableExpander(testRootDisposable)
        twice()

        assertContainsElements(withExpanderSwitch { offered("Twice.g<caret>") }, "g")
    }

    /** `g` once, as after any module, marked `SEVERAL`: Elixir loads one of the copies, and which isn't known. */
    fun testAfterAModuleWrittenTwiceItsFunctionIsMarkedSeveral() {
        twice()
        val call = callIn("Twice.g")

        assertEquals(
            "g/1 line 2 SEVERAL",
            renderVisible(read { ExpanderSource.visible(call) }, marked = true),
        )
    }

    fun testAFunctionInBranchesTheExpanderCannotChooseTheWalkOffers() {
        disableExpander(testRootDisposable)
        unchosen()

        assertContainsElements(offered("do: unc<caret>"), "unchosen")
    }

    /** Each clause of `unchosen` is in a branch of an `if` the expander can't choose, so neither may be Elixir's. */
    fun testAFunctionInBranchesTheExpanderCannotChooseIsOfferedWithTheExpanderBehindCompletion() {
        enableExpander(testRootDisposable)
        unchosen()

        assertContainsElements(withExpanderSwitch { offered("do: unc<caret>") }, "unchosen")
    }

    /** The walk reads no stop, so past one it offers what is in scope only. */
    fun testPastAStopTheWalkOffersNoFunctionOnlyTheIndexFinds() {
        disableExpander(testRootDisposable)
        pastAStop("def go, do: oth")

        assertDoesntContain(offered("do: oth<caret>"), "other_fun")
    }

    /** Past a stop, an `import` the expander didn't see may bring in any module's function, so the index's are offered. */
    fun testPastAStopAFunctionOnlyTheIndexFindsIsOfferedWithTheExpanderBehindCompletion() {
        enableExpander(testRootDisposable)
        pastAStop("def go, do: oth")

        assertContainsElements(withExpanderSwitch { offered("do: oth<caret>") }, "other_fun")
    }

    /** Past a stop, no `module_info` is offered: Elixir's `import` brings in none of what the compilers add. */
    fun testPastAStopNoModuleInfoIsOfferedWithTheExpanderBehindCompletion() = assertNotOfferedPastAStop("module_i", "module_info")

    /** Past a stop, no `__info__` is offered: Elixir's `import` brings in none of what the compilers add. */
    fun testPastAStopNoInfoIsOfferedWithTheExpanderBehindCompletion() = assertNotOfferedPastAStop("__inf", "__info__")

    /** Past a stop, no `behaviour_info` is offered: Elixir's `import` brings in none of what the compilers add. */
    fun testPastAStopNoBehaviourInfoIsOfferedWithTheExpanderBehindCompletion() =
        assertNotOfferedPastAStop("behaviour_i", "behaviour_info")

    /**
     * Past a stop, a `behaviour_info` a module's source writes is offered, and no other: Elixir's `import` leaves out only
     * the one the compilers add.
     */
    fun testPastAStopABehaviourInfoASourceWritesIsOfferedWithTheExpanderBehindCompletion() {
        enableExpander(testRootDisposable)
        myFixture.addFileToProject("lib/own.ex", "defmodule Own do\n  def behaviour_info(:callbacks), do: []\nend\n")
        pastAStop("def go, do: be")

        assertEquals(listOf("own.ex"), withExpanderSwitch { offeredFiles("do: be<caret>", "behaviour_info") })
    }

    /**
     * Past a stop, a micro sign typed reads the index as Elixir reads it: from 1.14 as a Greek mu, so `μb` is offered;
     * before, as a letter of its own, so it isn't.
     */
    fun testPastAStopAMicroSignReadsTheIndexsNameWrittenWithAMuAsTheSdkDoesWithTheExpanderOn() {
        enableExpander(testRootDisposable)
        myFixture.addFileToProject("lib/mu.ex", "defmodule Mu do\n  def \u03bcb(a), do: a\nend\n")
        pastAStop("def go, do: \u00b5")
        val offered = offered("do: \u00b5<caret>")

        if (NORMALIZED_IDENTIFIERS.isSufficient(legLevel())) {
            assertContainsElements(offered, "\u03bcb")
        } else {
            assertDoesntContain(offered, "\u03bcb")
        }
    }

    /**
     * Past a stop, the index's definitions of the names typed so far are marked `INDEX`, each function once beside what
     * the env at the stop sees, Kernel's `struct!`s, which are marked as the env is, `OPAQUE` past `M.m()`.
     */
    fun testPastAStopTheIndexsFindsAreMarkedIndexAndTheEnvsAsTheEnvIs() {
        pastAStop("def go, do: stru")

        assertEquals(
            "marks [INDEX, OPAQUE]\nstruct!/1 Elixir.Kernel.beam OPAQUE\nstruct!/1 other.ex INDEX\nstruct!/2 Elixir.Kernel.beam OPAQUE\nstruct!/2 Elixir.Macro.beam INDEX",
            marks(read { ExpanderSource.visible(CompletionPosition.OfCall(callIn("stru"), "stru")) }),
        )
    }

    /** Past a stop, a caret with nothing typed offers what the env at the stop sees, Kernel's `struct!`s, and no index's. */
    fun testPastAStopNothingTypedOffersTheEnvsDefinitionsOnly() {
        enableExpander(testRootDisposable)
        pastAStop("def go do\n    \n  end")

        assertEquals(
            listOf("Elixir.Kernel.beam", "Elixir.Kernel.beam"),
            withExpanderSwitch { offeredFiles("go do\n    <caret>\n", "struct!") },
        )
    }

    /** With no prefix, the caret's place in the call isn't known, so no index is read. */
    fun testPastAStopWithNoPrefixNoIndexIsRead() {
        pastAStop("def go, do: stru")

        assertEquals(
            "marks [OPAQUE]\nstruct!/1 Elixir.Kernel.beam OPAQUE\nstruct!/2 Elixir.Kernel.beam OPAQUE",
            marks(read { ExpanderSource.visible(CompletionPosition.OfCall(callIn("stru"))) }),
        )
    }

    /** Before a stop later in its module, what the module defines isn't known, so the index's for the module are offered. */
    fun testBeforeAStopLaterInItsModuleAFunctionDefinedAfterItIsOfferedWithTheExpanderBehindCompletion() {
        enableExpander(testRootDisposable)
        stopper()
        caller("defmodule Caller do\n  require M\n  def go, do: hel\n  M.m()\n  def helper(a), do: a\nend")

        assertContainsElements(withExpanderSwitch { offered("do: hel<caret>") }, "helper")
    }

    /**
     * `stru|` past a stop offers each `struct!`: the env's, Kernel's, and, as an `import` may bring them in, `Macro`'s and
     * `Other`'s.
     */
    fun testPastAStopAPrefixOffersTheEnvsAndTheIndexsDefinitionsOfAName() {
        enableExpander(testRootDisposable)
        pastAStop("def go, do: stru")

        assertEquals(
            listOf("Elixir.Kernel.beam", "Elixir.Kernel.beam", "Elixir.Macro.beam", "other.ex"),
            withExpanderSwitch { offeredFiles("do: stru<caret>", "struct!") },
        )
    }

    /** `struct!|(x)` past a stop, the whole name typed, offers each `struct!` as `stru|` does. */
    fun testPastAStopAWholeNameOffersTheEnvsAndTheIndexsDefinitionsOfIt() {
        enableExpander(testRootDisposable)
        pastAStop("def go(x), do: struct!(x)")

        assertEquals(
            listOf("Elixir.Kernel.beam", "Elixir.Kernel.beam", "Elixir.Macro.beam", "other.ex"),
            withExpanderSwitch { offeredFiles("do: struct!<caret>(x)", "struct!") },
        )
    }

    /** `run!|` past a stop, the whole name typed at a line's end, where no reference covers the caret, offers what `ru|` does. */
    fun testPastAStopAWholeNameAtALinesEndOffersWhatItsStartDoes() {
        enableExpander(testRootDisposable)
        pastAStop("def go, do: run!\n  def again, do: ru")

        val whole = withExpanderSwitch { offeredFiles("do: run!<caret>\n", "run!") }
        myFixture.lookup?.hideLookup(true)
        val start = withExpanderSwitch { offeredFiles("do: ru<caret>\n", "run!") }

        assertContainsElements(start, "other.ex")
        assertEquals(start, whole)
    }

    /*
     * A name whose own expression doesn't parse past the caret, as with no arity yet after a `/`, stops the expansion
     * at the name, not before it: Elixir reads only what is before the caret, so the name isn't past a stop and no
     * index is read.
     */

    fun testANameWithADanglingOperatorAfterItInsertsTheOneNameInScopeWithTheExpanderBehindCompletion() =
        assertInserts("uniq<caret>/", "unique_name()/")

    fun testAnArgumentWithADanglingOperatorAfterItInsertsTheOneNameInScopeWithTheExpanderBehindCompletion() =
        assertInserts("foo(uniq<caret>/)", "foo(unique_name()/)")

    fun testAParenthesisedNameWithADanglingOperatorAfterItInsertsTheOneNameInScopeWithTheExpanderBehindCompletion() =
        assertInserts("x = (uniq<caret>/)", "x = (unique_name()/)")

    fun testACaptureWithNoArityYetInsertsTheOneNameInScopeWithTheExpanderBehindCompletion() =
        assertInserts("&uniq<caret>/", "&unique_name/")

    fun testAParenthesisedCaptureWithNoArityYetInsertsTheOneNameInScopeWithTheExpanderBehindCompletion() =
        assertInserts("&(uniq<caret>/)", "&(unique_name/)")

    /** An `import` before such a name is in the env it is completed in, so the one name it imports is inserted. */
    fun testAfterAnImportANameWithADanglingOperatorAfterItInsertsTheImportedNameWithTheExpanderBehindCompletion() =
        assertInserts(
            "import String, only: [capitalize: 1]\n    capi<caret>/",
            "import String, only: [capitalize: 1]\n    capitalize(string)/",
        )

    /**
     * `&(uniq|)` raises on the capture, before the name, so the name is past a stop, as in any node whose stop starts
     * before it: the index's `uniq` names are offered beside the module's own.
     */
    fun testACaptureOfABareNameIsPastAStopWithTheExpanderBehindCompletion() {
        enableExpander(testRootDisposable)
        myFixture.configureByText("go.ex", inGo("&(uniq<caret>)"))
        val offered = withExpanderSwitch { myFixture.completionAttemptAtCaret() }.candidates.orEmpty()

        assertContainsElements(offered, "unique_name", "uniq", "uniq_by")
    }

    /**
     * Completing `<caret>` in [line] of `Go.go`, where only `unique_name` starts with `uniq` in scope,
     * leaves [inserted].
     */
    private fun assertInserts(line: String, inserted: String) {
        enableExpander(testRootDisposable)
        myFixture.configureByText("go.ex", inGo(line))
        val attempt = withExpanderSwitch { myFixture.completionAttemptAtCaret() }

        assertEquals(CompletionAttempt(null, inGo(inserted)), attempt)
    }

    /** `Go`, defining `unique_name`, with [line] in its `go`. */
    private fun inGo(line: String): String =
        "defmodule Go do\n  def unique_name, do: :ok\n\n  def go do\n    $line\n  end\nend"

    /** `M`, whose macro `m` the expander can't see past, and `Other`, whose functions only the index finds from a caller. */
    private fun stopper() {
        myFixture.addFileToProject("lib/m.ex", STOPS)
        myFixture.addFileToProject(
            "lib/other.ex",
            "defmodule Other do\n  def other_fun(a), do: a\n  def struct!(a), do: a\n  def run!(a), do: a\nend\n",
        )
    }

    /** That completion past a stop, with the expander behind it, at [prefix] offers no [name]. */
    private fun assertNotOfferedPastAStop(prefix: String, name: String) {
        enableExpander(testRootDisposable)
        pastAStop("def go, do: $prefix")

        assertDoesntContain(withExpanderSwitch { offered("do: $prefix<caret>") }, name)
    }

    /** A caller whose [definitions] follow a call of `M.m()`, a stop. */
    private fun pastAStop(definitions: String) {
        stopper()
        caller("defmodule Caller do\n  require M\n  M.m()\n  $definitions\nend")
    }

    /** The call in [CALLER] whose text is [text]. */
    private fun callIn(text: String): Call =
        read { call(myFixture.psiManager.findFile(myFixture.findFileInTempDir(CALLER))!!, text, text) }

    /** The files that declare each item completion shows at `<caret>` in [marked] whose lookup string is [name], sorted. */
    private fun offeredFiles(marked: String, name: String): List<String> {
        myFixture.caret(CALLER, marked)

        return myFixture.shownLookup().items.filter { it.lookupString == name }.map { it.psiElement?.containingFile?.name.toString() }.sorted()
    }

    /** `Twice`, written in two files, each defining `g/1`, and a caller of `Twice.g`. */
    private fun twice() {
        myFixture.addFileToProject("lib/twice_a.ex", "defmodule Twice do\n  def g(a), do: a\nend\n")
        myFixture.addFileToProject("lib/twice_b.ex", "defmodule Twice do\n  def g(a), do: a\nend\n")
        caller("defmodule Caller do\n  def go, do: Twice.g\nend")
    }

    /** `Unchosen`, whose `unchosen/1` is defined in each branch of an `if` on a call the expander can't run. */
    private fun unchosen() {
        caller(
            """
            defmodule Unchosen do
              if Unknown.legacy?() do
                def unchosen(a), do: a
              else
                def unchosen(a), do: [a]
              end

              def go, do: unc
            end
            """
        )
    }

    /** What completion shows at `<caret>` in [marked], in the caller. */
    private fun offered(marked: String): List<String> {
        myFixture.caret(CALLER, marked)

        return myFixture.shownLookupStrings()
    }

    /** Each mark [visible] holds, then its `struct!`s, each with its arity, the file that declares it and its mark. */
    private fun marks(visible: List<Visible>): String =
        read {
            val structs = visible.filter { it.lookupName == "struct!" }
                .map { "struct!/${arity(it.declaration!!.arity)} ${it.element.containingFile.name} ${it.uncertain}" }
                .sorted()

            "marks ${visible.map { it.uncertain.toString() }.toSortedSet()}\n${structs.joinToString("\n")}"
        }
}
