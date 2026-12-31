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
import org.elixir_lang.expander.LegSdkFixtureTestCase
import org.elixir_lang.expander.TypeQualifierShapes.STOPS
import org.elixir_lang.expander.legLevel
import org.elixir_lang.language_level.ElixirLanguageFeature.NORMALIZED_IDENTIFIERS
import org.elixir_lang.language_level.atLanguageLevel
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

    fun testAfterAModuleWrittenTwiceItsFunctionsAreOfferedWithTheExpanderOn() {
        enableExpander(testRootDisposable)
        twice()

        assertContainsElements(offered("Twice.g<caret>"), "g")
    }

    /** `g` once, as after any module, marked `SEVERAL`: Elixir loads one of the copies, and which isn't known. */
    fun testAfterAModuleWrittenTwiceItsFunctionIsMarkedSeveral() {
        twice()
        val call = callIn("Twice.g")

        assertEquals(
            "g/1 line 2 SEVERAL",
            renderVisible(read { ExpanderSource.visible(CompletionPosition.OfCall(call)) }, marked = true),
        )
    }

    fun testAFunctionInBranchesTheExpanderCannotChooseTheWalkOffers() {
        disableExpander(testRootDisposable)
        unchosen()

        assertContainsElements(offered("do: unc<caret>"), "unchosen")
    }

    /** Each clause of `unchosen` is in a branch of an `if` the expander can't choose, so neither may be Elixir's. */
    fun testAFunctionInBranchesTheExpanderCannotChooseIsOfferedWithTheExpanderOn() {
        enableExpander(testRootDisposable)
        unchosen()

        assertContainsElements(offered("do: unc<caret>"), "unchosen")
    }

    /** The walk reads no stop, so past one it offers what is in scope only. */
    fun testPastAStopTheWalkOffersNoFunctionOnlyTheIndexFinds() {
        disableExpander(testRootDisposable)
        pastAStop("def go, do: oth")

        assertDoesntContain(offered("do: oth<caret>"), "other_fun")
    }

    /** Past a stop, an `import` the expander didn't see may bring in any module's function, so the index's are offered. */
    fun testPastAStopAFunctionOnlyTheIndexFindsIsOfferedWithTheExpanderOn() {
        enableExpander(testRootDisposable)
        pastAStop("def go, do: oth")

        assertContainsElements(offered("do: oth<caret>"), "other_fun")
    }

    fun testPastAStopNoModuleInfoIsOfferedWithTheExpanderOn() = assertNotOfferedPastAStop("module_i", "module_info")

    fun testPastAStopNoInfoIsOfferedWithTheExpanderOn() = assertNotOfferedPastAStop("__inf", "__info__")

    fun testPastAStopNoBehaviourInfoIsOfferedWithTheExpanderOn() =
        assertNotOfferedPastAStop("behaviour_i", "behaviour_info")

    /** Past a stop, an `import` of an Erlang behaviour brings in its `behaviour_info` before Elixir 1.15. */
    fun testPastAStopAnImportedErlangBehaviourInfoIsOfferedBefore115WithTheExpanderOn() {
        enableExpander(testRootDisposable)
        pastAStop("import :gen_server\n  def go, do: behaviour_i")

        assertEquals(
            listOf("1.14.5" to true, "1.15.0" to false),
            listOf("1.14.5", "1.15.0").map { version ->
                version to ("behaviour_info" in atLanguageLevel(project, version) { offered("do: behaviour_i<caret>") })
            },
        )
    }

    /** Past a stop, a `behaviour_info` a module's source writes is offered, and no other. */
    fun testPastAStopABehaviourInfoASourceWritesIsOfferedWithTheExpanderOn() {
        enableExpander(testRootDisposable)
        myFixture.addFileToProject("lib/own.ex", "defmodule Own do\n  def behaviour_info(:callbacks), do: []\nend\n")
        pastAStop("def go, do: be")

        assertEquals(listOf("own.ex"), offeredFiles("do: be<caret>", "behaviour_info"))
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
     * Past a stop, the index's definitions of the names typed so far are marked `INDEX`, none of a name the env at the
     * stop sees, such as Kernel's `struct!`s, which are marked as the env is, `OPAQUE` past `M.m()`.
     */
    fun testPastAStopTheIndexsFindsAreMarkedIndexAndTheEnvsAsTheEnvIs() {
        pastAStop("def go, do: stru")

        assertEquals(
            "marks [INDEX, OPAQUE]\nstruct!/1 Elixir.Kernel.beam OPAQUE\nstruct!/2 Elixir.Kernel.beam OPAQUE\nstrut/1 other.ex INDEX",
            marks(read { ExpanderSource.visible(CompletionPosition.OfCall(callIn("stru"), "stru")) }),
        )
    }

    /** Past a stop, a caret with nothing typed offers what the env at the stop sees, Kernel's `struct!`s, and no index's. */
    fun testPastAStopNothingTypedOffersTheEnvsDefinitionsOnly() {
        enableExpander(testRootDisposable)
        pastAStop("def go do\n    \n  end")

        assertEquals(
            listOf("Elixir.Kernel.beam", "Elixir.Kernel.beam"),
            offeredFiles("go do\n    <caret>\n", "struct!"),
        )
        assertDoesntContain(myFixture.lookupElementStrings!!, "run!")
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
    fun testBeforeAStopLaterInItsModuleAFunctionDefinedAfterItIsOfferedWithTheExpanderOn() {
        enableExpander(testRootDisposable)
        stopper()
        caller("defmodule Caller do\n  require M\n  def go, do: hel\n  M.m()\n  def helper(a), do: a\nend")

        assertContainsElements(offered("do: hel<caret>"), "helper")
    }

    /** `stru|` past a stop offers the env's `struct!`s, Kernel's, alone, though `Macro` and `Other` define others. */
    fun testPastAStopAPrefixOffersTheEnvsDefinitionsAloneOfANameItHas() {
        enableExpander(testRootDisposable)
        pastAStop("def go, do: stru")

        assertEquals(
            listOf("Elixir.Kernel.beam", "Elixir.Kernel.beam"),
            offeredFiles("do: stru<caret>", "struct!"),
        )
    }

    /** `struct!|(x)` past a stop, the whole name typed, offers the `struct!`s `stru|` does. */
    fun testPastAStopAWholeNameOffersTheEnvsDefinitionsAloneOfIt() {
        enableExpander(testRootDisposable)
        pastAStop("def go(x), do: struct!(x)")

        assertEquals(
            listOf("Elixir.Kernel.beam", "Elixir.Kernel.beam"),
            offeredFiles("do: struct!<caret>(x)", "struct!"),
        )
    }

    /** `run!|` past a stop, the whole name typed at a line's end, where no reference covers the caret, offers what `ru|` does. */
    fun testPastAStopAWholeNameAtALinesEndOffersWhatItsStartDoes() {
        enableExpander(testRootDisposable)
        pastAStop("def go, do: run!\n  def again, do: ru")

        val whole = offeredFiles("do: run!<caret>\n", "run!")
        myFixture.lookup?.hideLookup(true)
        val start = offeredFiles("do: ru<caret>\n", "run!")

        assertContainsElements(start, "other.ex")
        assertEquals(start, whole)
    }

    /*
     * A name whose own expression doesn't parse past the caret, as with no arity yet after a `/`, stops the expansion
     * at the name, not before it: Elixir reads only what is before the caret, so the name isn't past a stop and no
     * index is read.
     */

    fun testANameWithADanglingOperatorAfterItInsertsTheOneNameInScopeWithTheExpanderOn() =
        assertInserts("uniq<caret>/", "unique_name()/")

    fun testAnArgumentWithADanglingOperatorAfterItInsertsTheOneNameInScopeWithTheExpanderOn() =
        assertInserts("foo(uniq<caret>/)", "foo(unique_name()/)")

    fun testAParenthesisedNameWithADanglingOperatorAfterItInsertsTheOneNameInScopeWithTheExpanderOn() =
        assertInserts("x = (uniq<caret>/)", "x = (unique_name()/)")

    fun testACaptureWithNoArityYetInsertsTheOneNameInScopeWithTheExpanderOn() =
        assertInserts("&uniq<caret>/", "&unique_name/")

    fun testAParenthesisedCaptureWithNoArityYetInsertsTheOneNameInScopeWithTheExpanderOn() =
        assertInserts("&(uniq<caret>/)", "&(unique_name/)")

    /** An `import` before such a name is in the env it is completed in, so the one name it imports is inserted. */
    fun testAfterAnImportANameWithADanglingOperatorAfterItInsertsTheImportedNameWithTheExpanderOn() = assertInserts(
        "import String, only: [capitalize: 1]\n    capi<caret>/",
        "import String, only: [capitalize: 1]\n    capitalize(string)/",
    )

    /**
     * `&(uniq|)` raises on the capture before it expands its operand, so the name is read where the capture is, not
     * past a stop: the module's own `unique_name` is the one name offered, as Elixir offers it.
     */
    fun testACaptureOfABareNameInsertsTheOneNameInScopeWithTheExpanderOn() =
        assertInserts("&(uniq<caret>)", "&(unique_name)")

    /** A clause after one the expander can't run is completed with its own aliases, and not the other's imports. */
    fun testAClauseAfterAStoppedOneIsCompletedWithItsOwnAliasWithTheExpanderOn() =
        assertInsertsInExample(inCase("W.p<caret>"), inCase("W.parse_date(s)"))

    fun testAClauseAfterAStoppedOneIsNotOfferedTheOthersImportWithTheExpanderOn() = assertTrimNotOffered(inCase("tri<caret>"))

    /** `if` expands its `else` before its `do`. */
    fun testAnIfsDoBesideAStoppedElseIsCompletedWithItsOwnAliasWithTheExpanderOn() =
        assertInsertsInExample(inIf("W.p<caret>"), inIf("W.parse_date(s)"))

    fun testAnIfsDoBesideAStoppedElseIsNotOfferedTheElsesImportWithTheExpanderOn() = assertTrimNotOffered(inIf("tri<caret>"))

    private fun assertInsertsInExample(typed: String, completed: String) {
        enableExpander(testRootDisposable)
        myFixture.configureByText("example.ex", typed)

        assertEquals(CompletionAttempt(null, completed), myFixture.completionAttemptAtCaret())
    }

    private fun assertTrimNotOffered(typed: String) {
        enableExpander(testRootDisposable)
        myFixture.configureByText("example.ex", typed)
        val attempt = myFixture.completionAttemptAtCaret()

        assertDoesntContain(attempt.candidates.orEmpty(), "trim")
        assertEquals(typed.replace("<caret>", ""), attempt.text)
    }

    /** The second clause of a `case` whose first stops the expander, ending with [last]. */
    private fun inCase(last: String): String =
        "${EXAMPLE_C}defmodule Caller do\n  def f(x) do\n    case x do\n    1 ->\n$STOPPED    _ ->\n      alias Example.C, as: W\n      $last\n    end\n  end\nend"

    /** The `do` of an `if` whose `else` stops the expander, ending with [last]. */
    private fun inIf(last: String): String =
        "${EXAMPLE_C}defmodule Caller do\n  def f(x) do\n    if x do\n      alias Example.C, as: W\n      $last\n    else\n$STOPPED    end\n  end\nend"

    /**
     * Elixir raises at a call two modules' imports define before it expands its argument, so the name there is read
     * where the call is, not past a stop: the module's own `unique_name` is the one name offered.
     */
    fun testAnArgumentOfACallTwoModulesImportInsertsTheOneNameInScopeWithTheExpanderOn() {
        for (name in listOf("One", "Two")) {
            myFixture.addFileToProject("lib/$name.ex", "defmodule $name do\n  def f(x), do: x\nend\n")
        }

        assertInserts("import One\n    import Two\n    f(uniq<caret>)", "import One\n    import Two\n    f(unique_name())")
    }

    /**
     * A bare `&messag|` in a module defining `message/1`, as an exception does, inserts that `message` alone, as IEx
     * offers it, and none of the other modules' `message` functions.
     */
    fun testABareCaptureOfAnOwnNameInsertsItWithTheExpanderOn() {
        enableExpander(testRootDisposable)
        val module = { capture: String ->
            "defmodule Failure do\n  def message(exception), do: exception\n\n  def go do\n    $capture\n  end\nend"
        }
        myFixture.configureByText("failure.ex", module("&messag<caret>"))

        assertEquals(CompletionAttempt(null, module("&message")), myFixture.completionAttemptAtCaret())
    }

    /**
     * Completing `<caret>` in [line] of `Go.go`, where only `unique_name` starts with `uniq` in scope,
     * leaves [inserted].
     */
    private fun assertInserts(line: String, inserted: String) {
        enableExpander(testRootDisposable)
        myFixture.configureByText("go.ex", inGo(line))

        assertEquals(CompletionAttempt(null, inGo(inserted)), myFixture.completionAttemptAtCaret())
    }

    /** `Go`, defining `unique_name`, with [line] in its `go`. */
    private fun inGo(line: String): String =
        "defmodule Go do\n  def unique_name, do: :ok\n\n  def go do\n    $line\n  end\nend"

    /** `M`, whose macro `m` the expander can't see past, and `Other`, whose functions only the index finds from a caller. */
    private fun stopper() {
        myFixture.addFileToProject("lib/m.ex", STOPS)
        myFixture.addFileToProject(
            "lib/other.ex",
            "defmodule Other do\n  def other_fun(a), do: a\n  def struct!(a), do: a\n  def strut(a), do: a\n" +
                "  def run!(a), do: a\nend\n",
        )
    }

    /** That completion past a stop, with the expander on, at [prefix] offers no [name]. */
    private fun assertNotOfferedPastAStop(prefix: String, name: String) {
        enableExpander(testRootDisposable)
        pastAStop("def go, do: $prefix")

        assertDoesntContain(offered("do: $prefix<caret>"), name)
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

    /**
     * Each mark [visible] holds, then its `struct!`s and `strut`s, each with its arity, the file that declares it and its
     * mark.
     */
    private fun marks(visible: List<Visible>): String =
        read {
            val structs = visible.filter { it.lookupName == "struct!" || it.lookupName == "strut" }
                .map { "${it.lookupName}/${arity(it.declaration!!.arity)} ${it.element.containingFile.name} ${it.uncertain}" }
                .sorted()

            "marks ${visible.map { it.uncertain.toString() }.toSortedSet()}\n${structs.joinToString("\n")}"
        }

    private companion object {
        const val EXAMPLE_C = "defmodule Example.C do\n  def parse_date(s), do: Calendar.ISO.parse_date(s)\nend\n\n"
        const val STOPPED = "      import String\n      ~D[2024-01-01 Example.C]\n"
    }
}
