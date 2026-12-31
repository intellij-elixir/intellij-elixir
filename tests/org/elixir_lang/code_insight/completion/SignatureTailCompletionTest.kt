package org.elixir_lang.code_insight.completion

import com.intellij.codeInsight.lookup.Lookup
import com.intellij.openapi.application.ReadAction
import com.intellij.openapi.application.impl.NonBlockingReadActionImpl
import com.intellij.openapi.command.WriteCommandAction
import com.intellij.openapi.editor.EditorModificationUtil
import com.intellij.openapi.vfs.newvfs.impl.VfsRootAccess
import com.intellij.testFramework.PlatformTestUtil
import org.elixir_lang.beam.ReadResult
import org.elixir_lang.declaration.ExpanderSettingTestCase
import org.elixir_lang.declaration.underTheAssertionKey
import org.elixir_lang.language_level.ElixirLanguageFeature.STEP_OPERATOR
import org.elixir_lang.expander.legLevel
import org.elixir_lang.junit.logs.expectErrors
import org.elixir_lang.psi.scope.WalkTestSupport
import java.io.File

/**
 * What basic completion shows after a function's name and inserts when it is chosen: the signature Elixir records for
 * the definition, the one Parameter Info and Quick Documentation show, not the text of its first clause. Without the
 * function's module, each definition is its own item; after it, each name is one item, the definition its preferred
 * clause belongs to. The walk, with the setting off, and the expander, with it on, show and insert the same. A module's
 * own `@callback` is not offered as a call, as Elixir defines no function for it; the expander offers a callback only
 * at a definition's head (`DefinitionHeadCompletionTest`). The walk, with the setting off, still offers it as a call.
 */
class SignatureTailCompletionTest : ExpanderSettingTestCase() {
    fun testWithoutTheModuleEachDefinitionShowsItsRecordedSignature() =
        assertEquals(listOf("(a, b, c)", "(list, acc)"), tails("$SUMS\n  def go, do: su<caret>\nend\n", "sum"))

    fun testWithoutTheModuleEachDefinitionShowsItsRecordedSignatureWithTheExpanderOn() =
        withTheExpanderOn { testWithoutTheModuleEachDefinitionShowsItsRecordedSignature() }

    fun testWithoutTheModuleADefinitionInsertsItsRecordedSignature() =
        assertEquals(
            "  def go, do: sum(list, acc)",
            inserted("$SUMS\n  def go, do: su<caret>\nend\n", "sum", "(list, acc)"),
        )

    fun testWithoutTheModuleADefinitionInsertsItsRecordedSignatureWithTheExpanderOn() =
        withTheExpanderOn { testWithoutTheModuleADefinitionInsertsItsRecordedSignature() }

    fun testAfterTheModuleANameShowsItsPreferredDefinitionsRecordedSignature() =
        assertEquals(listOf("(list, acc)"), tails("$SUMS\nend\n\n$USER", "sum"))

    fun testAfterTheModuleANameShowsItsPreferredDefinitionsRecordedSignatureWithTheExpanderOn() =
        withTheExpanderOn { testAfterTheModuleANameShowsItsPreferredDefinitionsRecordedSignature() }

    /**
     * `Kernel`'s `defmacro first..last//step` (Elixir v1.20.4 `kernel.ex:4282`), offered after `Kernel.` as in
     * `code_fragment/cases/calls.ex` at 229, shows the three parameters of `..//`/3.
     */
    fun testARangeStepMacroShowsItsThreeParameters() =
        assertEquals(listOf("(first, last, step)"), tails(RANGE_STEP, "..//"))

    /** "Run the expander" reads the leg's Elixir, which parses `first..last//step` only from 1.12, so before it no `..//`. */
    fun testARangeStepMacroShowsItsThreeParametersWithTheExpanderOn() = withTheExpanderOn {
        assertEquals(
            if (STEP_OPERATOR.isSufficient(legLevel())) listOf("(first, last, step)") else emptyList(),
            tails(RANGE_STEP, "..//")
        )
    }

    /** The same head typed as far as `first..last//`, before its step, still leaves `..//` offered after `Kernel.`. */
    fun testARangeStepMacroTypedBeforeItsStepIsOffered() =
        assertEquals(1, tails(RANGE_STEP.replace("last//step", "last//"), "..//").size)

    fun testAfterTheModuleANameInsertsItsPreferredDefinitionsRecordedSignature() =
        assertEquals("  def go, do: Sums.sum(list, acc)", inserted("$SUMS\nend\n\n$USER", "sum", "(list, acc)"))

    fun testAfterTheModuleANameInsertsItsPreferredDefinitionsRecordedSignatureWithTheExpanderOn() =
        withTheExpanderOn { testAfterTheModuleANameInsertsItsPreferredDefinitionsRecordedSignature() }

    /**
     * `walk/1`, imported alone, inserts the parameter its one argument binds: `list`, as the head that declares the default
     * binds it, though the signature Elixir records, `walk(list, acc)`, writes no default.
     */
    fun testAnArityImportedAloneInsertsTheParametersItsArgumentsBind() =
        assertEquals("  def go, do: walk(list)", inserted(IMPORTED_WALK, "walk", null))

    fun testAnArityImportedAloneInsertsTheParametersItsArgumentsBindWithTheExpanderOn() =
        withTheExpanderOn { testAnArityImportedAloneInsertsTheParametersItsArgumentsBind() }

    /** Chosen on the EDT before its row is drawn, as a lone item completion inserts at once is, the walk's insert is whole. */
    fun testChosenBeforeItIsShownANameInsertsItsRecordedSignatureAtOnce() {
        chooseSumBeforeItIsShown()

        assertEquals("  def go, do: Sums.sum(list, acc)", caretLine())
    }

    /**
     * Chosen on the EDT before its row is drawn, where the expander may not run, an item inserts `()`, then its recorded
     * signature once it is read off the EDT.
     */
    fun testChosenBeforeItIsShownANameInsertsItsRecordedSignatureWithTheExpanderOn() =
        withTheExpanderOn {
            chooseSumBeforeItIsShown()
            awaitTheSignaturesRead()

            assertEquals("  def go, do: Sums.sum(list, acc)", caretLine())
        }

    /** What is typed between the `()` and the signature's read stands, and the signature is not inserted over it. */
    fun testTypedBeforeTheSignatureIsReadStandsWithTheExpanderOn() =
        withTheExpanderOn {
            chooseSumBeforeItIsShown()
            typeBeforeTheSignatureIsRead("xs")
            awaitTheSignaturesRead()

            assertEquals("  def go, do: Sums.sum(xs)", caretLine())
        }

    /** Without the module, the item is chosen from the file it is written in, before its row is drawn. */
    fun testWithoutTheModuleChosenBeforeItIsShownADefinitionInsertsItsRecordedSignatureAtOnce() {
        chooseBeforeItIsShown(TOTALS, "total")

        assertEquals("  def go, do: total(list, acc)", caretLine())
    }

    fun testWithoutTheModuleChosenBeforeItIsShownADefinitionInsertsItsRecordedSignatureWithTheExpanderOn() =
        withTheExpanderOn {
            chooseBeforeItIsShown(TOTALS, "total")
            awaitTheSignaturesRead()

            assertEquals("  def go, do: total(list, acc)", caretLine())
        }

    fun testAPipedCallChosenBeforeItIsShownInsertsItsSignatureWithoutThePipedParameterAtOnce() {
        chooseBeforeItIsShown(PIPED_TOTALS, "total")

        assertEquals("  def go, do: [1] |> total(acc)", caretLine())
    }

    fun testAPipedCallChosenBeforeItIsShownInsertsItsSignatureWithoutThePipedParameterWithTheExpanderOn() =
        withTheExpanderOn {
            chooseBeforeItIsShown(PIPED_TOTALS, "total")
            awaitTheSignaturesRead()

            assertEquals("  def go, do: [1] |> total(acc)", caretLine())
        }

    private fun chooseSumBeforeItIsShown() = chooseBeforeItIsShown("$SUMS_PAST_THE_FIRST_ROWS\nend\n\n$USER", "sum")

    /** Chooses the item named [name] at `<caret>` in [text] on the EDT before its row is drawn, as a lone item is. */
    private fun chooseBeforeItIsShown(text: String, name: String) {
        myFixture.configureByText("completion.ex", text)
        myFixture.shownLookup()
        underTheAssertionKey(testRootDisposable) { myFixture.chooseItem(null, name) }
    }

    /** Types [text] at the caret in this EDT event, before the read the insert left for later can come back to it. */
    private fun typeBeforeTheSignatureIsRead(text: String) =
        WriteCommandAction.runWriteCommandAction(myFixture.project) {
            EditorModificationUtil.insertStringAtCaret(myFixture.editor, text)
        }

    /** Waits for the read of a signature an insert left for later, and for what it then does on the EDT. */
    private fun awaitTheSignaturesRead() {
        NonBlockingReadActionImpl.waitForAsyncTaskCompletion()
        PlatformTestUtil.dispatchAllEventsInIdeEventQueue()
    }

    /** `Code.get_docs(_module, _kind)`'s `Docs` chunk records `get_docs(module, kind)`. */
    fun testACompiledDefinitionShowsTheSignatureItsDocsRecord() {
        addCodeBeam()

        assertEquals(listOf("(module, kind)"), tails("defmodule Usage do\n  def go, do: Code.get_d<caret>\nend\n", "get_docs"))
    }

    fun testACompiledDefinitionShowsTheSignatureItsDocsRecordWithTheExpanderOn() =
        withTheExpanderOn { testACompiledDefinitionShowsTheSignatureItsDocsRecord() }

    fun testACompiledDefinitionInsertsTheSignatureItsDocsRecord() {
        addCodeBeam()

        assertEquals(
            "  def go, do: Code.get_docs(module, kind)",
            inserted("defmodule Usage do\n  def go, do: Code.get_d<caret>\nend\n", "get_docs", "(module, kind)"),
        )
    }

    fun testACompiledDefinitionInsertsTheSignatureItsDocsRecordWithTheExpanderOn() =
        withTheExpanderOn { testACompiledDefinitionInsertsTheSignatureItsDocsRecord() }

    /** Two `.beam`s define `Twin`, each with its own names: `pair(alpha, beta)` in `first`, `pair(gamma, delta)` in `second`. */
    fun testEachCopyOfACompiledModuleShowsItsOwnSignature() {
        addTwinBeams()

        assertEquals(listOf("(alpha, beta)", "(gamma, delta)"), tails(TWIN_USAGE, "pair"))
    }

    fun testEachCopyOfACompiledModuleShowsItsOwnSignatureWithTheExpanderOn() =
        withTheExpanderOn { testEachCopyOfACompiledModuleShowsItsOwnSignature() }

    fun testEachCopyOfACompiledModuleInsertsItsOwnSignature() {
        addTwinBeams()

        assertEquals(
            listOf("  def go, do: Twin.pair(alpha, beta)", "  def go, do: Twin.pair(gamma, delta)"),
            listOf("first", "second").map { copy -> insertedFrom(TWIN_USAGE, "pair", copy) },
        )
    }

    fun testEachCopyOfACompiledModuleInsertsItsOwnSignatureWithTheExpanderOn() =
        withTheExpanderOn { testEachCopyOfACompiledModuleInsertsItsOwnSignature() }

    /** Elixir defines no function for a module's own `@callback`, so it is not offered as a call. */
    fun testACallbackIsNotOfferedAsACallWithTheExpanderOn() =
        withTheExpanderOn {
            val offered = myFixture.shownLookupStrings("completion.ex", CALLBACK)

            assertContainsElements(offered, "handler")
            assertDoesntContain(offered, "handle")
        }

    /**
     * The walk's answer, with the setting off: it offers a module's own `@callback` as a call, shown by its arity, as it
     * records no signature.
     */
    fun testTheWalkShowsACallbackByItsArity() = assertEquals(listOf(CALLBACK_TAIL), tails(CALLBACK, "handle"))

    /** The walk's answer, with the setting off: choosing a module's own `@callback` inserts its spec head's names. */
    fun testTheWalkInsertsACallbacksSpecHeadsNames() =
        assertEquals("  def go, do: handle(request, from)", inserted(CALLBACK, "handle", CALLBACK_TAIL))

    /**
     * A function `EEx.function_from_string` defines shows the argument names it is given. With the expander on, the
     * SDK's `EEx` defines it; the walk reads the call by its name, here from a stand-in.
     */
    fun testAnEExFunctionShowsItsArgumentNames() = assertEquals(listOf("(a, b)"), tails(STAND_INS + EEX, "sample"))

    fun testAnEExFunctionShowsItsArgumentNamesWithTheExpanderOn() =
        withTheExpanderOn { assertEquals(listOf("(a, b)"), tails(EEX, "sample")) }

    /** With the expander on, the SDK's `Mix.Generator` embeds it; the walk reads the call by its name. */
    fun testAnEmbeddedTemplateShowsAssigns() = assertEmbeddedTemplateShowsAssigns(STAND_INS)

    fun testAnEmbeddedTemplateShowsAssignsWithTheExpanderOn() =
        withTheExpanderOn { assertEmbeddedTemplateShowsAssigns("") }

    fun testAnEmbeddedTextShowsNoParameters() = assertEmbeddedTextShowsNoParameters(STAND_INS)

    fun testAnEmbeddedTextShowsNoParametersWithTheExpanderOn() =
        withTheExpanderOn { assertEmbeddedTextShowsNoParameters("") }

    private fun assertEmbeddedTemplateShowsAssigns(standIns: String) =
        assertEquals(
            listOf("(assigns)"),
            tails(standIns + embedded("embed_template(:log, \"Log\")", "log_templ"), "log_template"),
        )

    private fun assertEmbeddedTextShowsNoParameters(standIns: String) =
        assertEquals(listOf("()"), tails(standIns + embedded("embed_text(:error, \"Error\")", "error_te"), "error_text"))

    /** `defexception`'s `exception/1` takes a message where the struct has a `:message` field. */
    fun testAnExceptionsExceptionShowsAMessageWithTheExpanderOn() =
        withTheExpanderOn { assertEquals(listOf("(msg)"), tails(exception("E.excep"), "exception")) }

    fun testAnExceptionsMessageShowsTheExceptionWithTheExpanderOn() =
        withTheExpanderOn { assertEquals(listOf("(exception)"), tails(exception("E.messa"), "message")) }

    /** A clause a module writes and one its `use` places, of one name and arity, are one function, offered once. */
    fun testAWrittenAndAPlacedClauseOfOneFunctionAreOneItemWithTheExpanderOn() =
        withTheExpanderOn { assertEquals(1, tails(PLACED, "f").size) }

    /** The walk's answer, with the setting off: each is its own item. */
    fun testTheWalkOffersAWrittenAndAPlacedClauseOfOneFunctionAsTwoItems() = assertEquals(2, tails(PLACED, "f").size)

    /**
     * A function a `use` in a block of the module's body places inserts the parameters its clause writes, as one a `use`
     * places directly does.
     */
    fun testAFunctionAUseInABlockPlacesInsertsItsParameters() = assertInsertsAPlacedSnoc(USE_IN_CATCH)

    fun testAFunctionAUseInABlockPlacesInsertsItsParametersWithTheExpanderOn() =
        withTheExpanderOn { assertInsertsAPlacedSnoc(USE_IN_CATCH) }

    fun testAFunctionAUsePlacesInsertsItsParameters() = assertInsertsAPlacedSnoc(USE)

    fun testAFunctionAUsePlacesInsertsItsParametersWithTheExpanderOn() =
        withTheExpanderOn { assertInsertsAPlacedSnoc(USE) }

    /**
     * A function of two clauses a `use` places shows and inserts the signature Elixir records for it, as one its module
     * writes does, not its first clause's text.
     */
    fun testAFunctionOfTwoClausesAUsePlacesShowsItsRecordedSignature() =
        assertEquals(listOf("(list, acc)"), tails(PLACED_SUMS, "sum"))

    fun testAFunctionOfTwoClausesAUsePlacesShowsItsRecordedSignatureWithTheExpanderOn() =
        withTheExpanderOn { testAFunctionOfTwoClausesAUsePlacesShowsItsRecordedSignature() }

    fun testAFunctionOfTwoClausesAUsePlacesInsertsItsRecordedSignature() =
        assertEquals("  def go, do: sum(list, acc)", inserted(PLACED_SUMS, "sum", "(list, acc)"))

    fun testAFunctionOfTwoClausesAUsePlacesInsertsItsRecordedSignatureWithTheExpanderOn() =
        withTheExpanderOn { testAFunctionOfTwoClausesAUsePlacesInsertsItsRecordedSignature() }

    /** Choosing each `snoc` item at `sno<caret>` in [text] inserts the parameters of the clause it is offered for. */
    private fun assertInsertsAPlacedSnoc(text: String) {
        for ((clause, inserted) in listOf("def snoc(q)," to "snoc(q)", "def snoc(q, x)," to "snoc(q, x)")) {
            myFixture.configureByText("completion.ex", text)
            val lookup = myFixture.shownLookup()
            lookup.currentItem = lookup.items.single { item ->
                item.lookupString == "snoc" &&
                    ReadAction.computeBlocking<Boolean, Throwable> { item.psiElement?.text?.startsWith(clause) == true }
            }
            myFixture.finishLookup(Lookup.NORMAL_SELECT_CHAR)
            awaitTheSignaturesRead()

            assertEquals("  def go, do: $inserted", caretLine())
        }
    }

    /** A `.beam` with neither `Dbgi` nor `Docs` shows each arity's tail, with the names its decompiler generates. */
    fun testACompiledDefinitionWithoutDocsOrDebugInfoShowsATailPerArity() {
        WalkTestSupport.addLibrary(project, myFixture.module, testRootDisposable, "stripped", File("testData/org/elixir_lang/goto_decompiled/ebin"))

        assertEquals(
            listOf("(arg1)", "(arg1, arg2)"),
            tails("defmodule User do\n  def go, do: GotoRelated.Stripped.Defaults.sn<caret>\nend\n", "snoc"),
        )
    }

    fun testACompiledDefinitionWithoutDocsOrDebugInfoShowsATailPerArityWithTheExpanderOn() =
        withTheExpanderOn { testACompiledDefinitionWithoutDocsOrDebugInfoShowsATailPerArity() }

    /**
     * An Erlang module whose `.beam` holds no `Docs` chunk shows each arity's tail, with the names its spec gives as Elixir
     * variables.
     */
    fun testAnErlangDefinitionWithoutDocsShowsATailPerArityWithTheExpanderOn() = withTheExpanderOn {
        addErlangLibrary("external-chunks", ERLANG_EXTERNAL_DOCS)

        assertEquals(listOf("(data)", "(data, options)"), tails(ERLANG_USAGE, "encode"))
    }

    /**
     * An Erlang function whose `.beam` embeds a `Docs` chunk shows the parameters as OTP records them, and inserts them
     * as Elixir variables.
     */
    fun testAnErlangDefinitionWithEmbeddedDocsInsertsItsParametersAsVariablesWithTheExpanderOn() = withTheExpanderOn {
        addErlangLibrary("embedded-docs", ERLANG_EMBEDDED_DOCS)

        assertEquals(listOf("(Data)", "(Data, Options)"), tails(ERLANG_USAGE, "encode"))
        assertEquals("  def go, do: :erlang_encode.encode(data, options)", inserted(ERLANG_USAGE, "encode", "(Data, Options)"))
    }

    /** An Erlang function whose docs are in a chunk beside its `.beam` inserts its parameters as Elixir variables too. */
    fun testAnErlangDefinitionWithExternalDocsInsertsItsParametersAsVariablesWithTheExpanderOn() = withTheExpanderOn {
        addErlangLibrary("external-chunks", ERLANG_EXTERNAL_DOCS)

        assertEquals("  def go, do: :erlang_encode.encode(data, options)", inserted(ERLANG_USAGE, "encode", "(data, options)"))
    }

    /** With its abstract code beside its docs, an Erlang function shows its `Docs` signature with the expander off too. */
    fun testAnErlangDefinitionWithDocsAndDebugInfoInsertsItsParametersAsVariables() {
        addErlangLibrary("erlang-docs", ERLANG_DOCS)

        assertEquals(listOf("(Q, X)"), tails(ERLANG_DOCS_USAGE, "snoc"))
        assertEquals("  def go, do: :erlang_docs.snoc(q, x)", inserted(ERLANG_DOCS_USAGE, "snoc", "(Q, X)"))
    }

    fun testAnErlangDefinitionWithDocsAndDebugInfoInsertsItsParametersAsVariablesWithTheExpanderOn() = withTheExpanderOn {
        addErlangLibrary("erlang-docs", ERLANG_DOCS)

        assertEquals(listOf("(Q, X)"), tails(ERLANG_DOCS_USAGE, "snoc"))
        assertEquals("  def go, do: :erlang_docs.snoc(q, x)", inserted(ERLANG_DOCS_USAGE, "snoc", "(Q, X)"))
    }

    /** The `Docs` chunk, not the module's name, says Erlang wrote the names: `-module('Elixir.ErlangWritten').` */
    fun testAnErlangModuleWithAnElixirModulesNameInsertsItsParametersAsVariables() {
        addErlangLibrary("erlang-docs", ERLANG_DOCS)

        assertEquals("  def go, do: ErlangWritten.f(data)", inserted(ERLANG_WRITTEN_USAGE, "f", "(Data)"))
    }

    fun testAnErlangModuleWithAnElixirModulesNameInsertsItsParametersAsVariablesWithTheExpanderOn() = withTheExpanderOn {
        addErlangLibrary("erlang-docs", ERLANG_DOCS)

        assertEquals("  def go, do: ErlangWritten.f(data)", inserted(ERLANG_WRITTEN_USAGE, "f", "(Data)"))
    }

    /** A `Docs` signature's `_Opts` inserts as the abstract code's name for it, `opts`, as without docs. */
    fun testAnUnderscoredErlangParameterInsertsAsItsAbstractCodeNamesIt() {
        addErlangLibrary("erlang-docs", ERLANG_DOCS)

        assertEquals("  def go, do: :erlang_docs.ignore(opts)", inserted(IGNORE_USAGE, "ignore", null))
    }

    fun testAnUnderscoredErlangParameterInsertsAsItsAbstractCodeNamesItWithTheExpanderOn() = withTheExpanderOn {
        addErlangLibrary("erlang-docs", ERLANG_DOCS)

        assertEquals("  def go, do: :erlang_docs.ignore(opts)", inserted(IGNORE_USAGE, "ignore", null))
    }

    /** With no `Docs` chunk, a spec's `_Opts` inserts as the `Docs` signature's `_Opts` does: `opts`. */
    fun testAnUnderscoredErlangSpecVariableWithoutDocsInsertsAsAVariable() {
        addErlangLibrary("erlang-docs", ERLANG_DOCS)

        assertEquals("  def go, do: :erlang_spec.ignore(opts)", inserted(SPEC_USAGE, "ignore", null))
    }

    fun testAnUnderscoredErlangSpecVariableWithoutDocsInsertsAsAVariableWithTheExpanderOn() = withTheExpanderOn {
        addErlangLibrary("erlang-docs", ERLANG_DOCS)

        assertEquals("  def go, do: :erlang_spec.ignore(opts)", inserted(SPEC_USAGE, "ignore", null))
    }

    /** A spec variable of `_`s alone, `__`, inserts as itself: trimming its `_`s would leave the wildcard. */
    fun testAnErlangSpecVariableOfUnderscoresAloneInsertsAsItself() {
        addErlangLibrary("erlang-docs", ERLANG_DOCS)

        assertEquals("  def go, do: :erlang_spec.blank(__)", inserted(BLANK_USAGE, "blank", null))
    }

    fun testAnErlangSpecVariableOfUnderscoresAloneInsertsAsItselfWithTheExpanderOn() = withTheExpanderOn {
        addErlangLibrary("erlang-docs", ERLANG_DOCS)

        assertEquals("  def go, do: :erlang_spec.blank(__)", inserted(BLANK_USAGE, "blank", null))
    }

    /** A spec variable of `_` before a digit, `_1`, inserts as itself: trimming its `_` would leave no variable. */
    fun testAnErlangSpecVariableOfAnUnderscoreBeforeADigitInsertsAsItself() {
        addErlangLibrary("erlang-docs", ERLANG_DOCS)

        assertEquals("  def go, do: :erlang_spec.digit(_1)", inserted(DIGIT_USAGE, "digit", null))
    }

    fun testAnErlangSpecVariableOfAnUnderscoreBeforeADigitInsertsAsItselfWithTheExpanderOn() = withTheExpanderOn {
        addErlangLibrary("erlang-docs", ERLANG_DOCS)

        assertEquals("  def go, do: :erlang_spec.digit(_1)", inserted(DIGIT_USAGE, "digit", null))
    }

    /**
     * A `.beam` whose `Docs` entry doesn't decode, `erlang_bad_docs`, inserts the parameters its abstract code names, as
     * one with no `Docs` chunk does, and the reader reports the chunk.
     */
    fun testAnErlangDefinitionWhoseDocsDoNotDecodeInsertsAsWithoutDocs() {
        addErlangLibrary("erlang-docs", ERLANG_DOCS)

        expectErrors(ReadResult::class.java, Regex("erlang_bad_docs\\.beam: reading:")) {
            assertEquals("  def go, do: :erlang_bad_docs.ignore(opts)", inserted(BAD_DOCS_USAGE, "ignore", null))
        }
    }

    private fun addErlangLibrary(name: String, ebin: String) {
        // Docs chunks beside a `.beam` are outside the library's root
        VfsRootAccess.allowRootAccess(testRootDisposable, File(ebin).absoluteFile.resolveSibling("doc").path)
        WalkTestSupport.addLibrary(project, myFixture.module, testRootDisposable, name, File(ebin))
    }

    /** The parameter tails of the items named [name] completion shows at `<caret>` in [text], sorted. */
    private fun tails(text: String, name: String): List<String> {
        myFixture.configureByText("completion.ex", text)

        return myFixture.shownLookup().items.filter { it.lookupString == name }.map(::parameterTail).sorted()
    }

    /**
     * The line holding the caret after choosing the item named [name] whose parameter tail is [tail], any where it is
     * `null`, at `<caret>` in [text].
     */
    private fun inserted(text: String, name: String, tail: String?): String {
        myFixture.configureByText("completion.ex", text)
        val lookup = myFixture.shownLookup()
        lookup.currentItem = lookup.items.firstOrNull { it.lookupString == name && (tail == null || parameterTail(it) == tail) }
            ?: error("no $name$tail in ${lookup.items.map { it.lookupString + parameterTail(it) }}")
        myFixture.finishLookup(Lookup.NORMAL_SELECT_CHAR)

        return caretLine()
    }

    /** The line holding the caret after choosing the item named [name] from the `.beam` in [copy]'s directory, at `<caret>` in [text]. */
    private fun insertedFrom(text: String, name: String, copy: String): String {
        myFixture.configureByText("completion.ex", text)
        val lookup = myFixture.shownLookup()
        lookup.currentItem = lookup.items.single { it.lookupString == name && "/$copy/" in it.psiElement!!.containingFile.virtualFile.path }
        myFixture.finishLookup(Lookup.NORMAL_SELECT_CHAR)

        return caretLine()
    }

    /** The line holding the caret. */
    private fun caretLine(): String {
        val document = myFixture.editor.document

        return document.getLineNumber(myFixture.caretOffset).let { line ->
            document.text.substring(document.getLineStartOffset(line), document.getLineEndOffset(line))
        }
    }

    /** The `Elixir.Code.beam` fixture, whose `Docs` chunk records a signature for each function, as a library. */
    private fun addCodeBeam() {
        WalkTestSupport.addLibrary(project, myFixture.module, testRootDisposable, "beam-$name", File(CODE_BEAM))
    }

    /** [TWO_COPIES]' two `Elixir.Twin.beam`s, each as its own library. */
    private fun addTwinBeams() {
        for (copy in listOf("first", "second")) {
            WalkTestSupport.addLibrary(project, myFixture.module, testRootDisposable, "twin-$copy-$name", File("$TWO_COPIES/$copy/ebin"))
        }
    }

    private companion object {
        // Not a module OTP ships, whose own `.beam` the SDK would offer in its place
        const val ERLANG_EXTERNAL_DOCS = "testData/org/elixir_lang/code_insight/completion/erlang_encode/external/ebin"
        const val ERLANG_EMBEDDED_DOCS = "testData/org/elixir_lang/code_insight/completion/erlang_encode/embedded/ebin"
        const val ERLANG_USAGE = "defmodule User do\n  def go, do: :erlang_encode.en<caret>\nend\n"
        const val ERLANG_DOCS = "testData/org/elixir_lang/code_insight/completion/erlang_docs/ebin"
        const val ERLANG_DOCS_USAGE = "defmodule User do\n  def go, do: :erlang_docs.sn<caret>\nend\n"
        const val ERLANG_WRITTEN_USAGE = "defmodule User do\n  def go, do: ErlangWritten.f<caret>\nend\n"
        const val IGNORE_USAGE = "defmodule User do\n  def go, do: :erlang_docs.ig<caret>\nend\n"
        const val SPEC_USAGE = "defmodule User do\n  def go, do: :erlang_spec.ig<caret>\nend\n"
        const val BLANK_USAGE = "defmodule User do\n  def go, do: :erlang_spec.bl<caret>\nend\n"
        const val DIGIT_USAGE = "defmodule User do\n  def go, do: :erlang_spec.dig<caret>\nend\n"
        const val BAD_DOCS_USAGE = "defmodule User do\n  def go, do: :erlang_bad_docs.ig<caret>\nend\n"
        const val CODE_BEAM = "testData/org/elixir_lang/code_insight/completion/contributor/call_definition_clause/beam_function/ebin"
        const val TWO_COPIES = "testData/org/elixir_lang/code_insight/completion/contributor/call_definition_clause/beam_function/two_copies"
        const val TWIN_USAGE = "defmodule Usage do\n  def go, do: Twin.pa<caret>\nend\n"

        /** `sum/2`, whose first clause matches `[]`, then `sum/3`, left open for a caller to close. */
        const val SUMS = "defmodule Sums do\n" +
            "  def sum([], acc), do: acc\n" +
            "  def sum([h | t], acc), do: sum(t, acc + h)\n" +
            "  def sum(a, b, c), do: a + b + c\n"

        const val USER = "defmodule User do\n  def go, do: Sums.su<caret>\nend\n"

        /** `Kernel`'s `..//`/3, completed after `Kernel.`. */
        const val RANGE_STEP = "defmodule Kernel do\n  defmacro first..last//step do\n  end\nend\n\n" +
            "defmodule User do\n  def go, do: Kernel.<caret>\nend\n"

        /**
         * [SUMS] with 20 functions before `sum`, in the module and by name, so `sum` is past the rows the lookup draws as
         * it opens, which read its signature.
         */
        val SUMS_PAST_THE_FIRST_ROWS =
            SUMS.replaceFirst("do\n", "do\n" + (1..20).joinToString("") { "  def su$it(x), do: x\n" })

        /** `walk/2`, whose later clause declares a default, imported only at the arity the default makes. */
        const val IMPORTED_WALK = "defmodule Walks do\n" +
            "  def walk([x | xs], acc), do: walk(xs, [x | acc])\n" +
            "  def walk([], acc \\\\ []), do: acc\nend\n\n" +
            "defmodule User do\n  import Walks, only: [walk: 1]\n\n  def go, do: wal<caret>\nend\n"

        /** `total/2` and `totals/1`, two items for the name typed, chosen unqualified in their own module. */
        const val TOTALS = "defmodule Totals do\n" +
            "  def total(list, acc), do: list ++ acc\n" +
            "  def totals(x), do: x\n" +
            "  def go, do: tot<caret>\nend\n"

        val PIPED_TOTALS = TOTALS.replace("tot<caret>", "[1] |> tot<caret>")

        /** A module's own `@callback handle/2`, beside its function `handler/1`. */
        const val CALLBACK = "defmodule Handler do\n  @callback handle(request :: term(), from) :: term()\n\n" +
            "  def handler(x), do: x\n  def go, do: han<caret>\nend\n"

        const val CALLBACK_TAIL = "/2 (completion.ex defmodule Handler)"

        /** `snoc/1` and `snoc/2`, which `use SnocInjector` places. */
        const val SNOC_INJECTOR = "defmodule SnocInjector do\n" +
            "  defmacro __using__(_) do\n    quote do\n" +
            "      def snoc(q), do: {q}\n      def snoc(q, x), do: {q, x}\n" +
            "    end\n  end\nend\n\n"

        /** `use SnocInjector` directly in the module's body. */
        const val USE = SNOC_INJECTOR + "defmodule Host do\n  use SnocInjector\n\n  def go, do: sno<caret>\nend\n"

        /** `use SnocInjector` in a `catch` clause of a `try` in the module's body. */
        const val USE_IN_CATCH = SNOC_INJECTOR + "defmodule Host do\n" +
            "  try do\n    throw :matrix\n  catch\n    _ ->\n    use SnocInjector\n  end\n\n" +
            "  def go, do: sno<caret>\nend\n"

        /** `sum/2` of two clauses, whose first matches `[]`, which `use Summer` places in `Host`. */
        const val PLACED_SUMS = "defmodule Summer do\n" +
            "  defmacro __using__(_) do\n    quote do\n" +
            "      def sum([], acc), do: acc\n      def sum([h | t], acc), do: sum(t, acc + h)\n" +
            "    end\n  end\nend\n\n" +
            "defmodule Host do\n  use Summer\n\n  def go, do: su<caret>\nend\n"

        /** `Host`'s `f/1`, a clause `use Injector` places and one it writes. */
        const val PLACED = "defmodule Injector do\n" +
            "  defmacro __using__(_) do\n    quote do\n      def f(a), do: a\n    end\n  end\nend\n\n" +
            "defmodule Host do\n  use Injector\n\n  def f(x), do: x\n  def go, do: f<caret>\nend\n"

        /** Stand-ins for `EEx` and `Mix.Generator`, whose calls the walk reads by name; they define nothing. */
        const val STAND_INS = "defmodule EEx do\n" +
            "  defmacro function_from_string(kind, name, source, args \\\\ [], options \\\\ []), do: {kind, name}\nend\n\n" +
            "defmodule Mix.Generator do\n" +
            "  defmacro embed_template(name, contents), do: {name, contents}\n" +
            "  defmacro embed_text(name, contents), do: {name, contents}\nend\n\n"

        /** `sample/2`, which `EEx.function_from_string` defines with the arguments `a` and `b`. */
        const val EEX = "defmodule Templates do\n  require EEx\n" +
            "  EEx.function_from_string(:def, :sample, \"<%= a %><%= b %>\", [:a, :b])\n\n" +
            "  def run, do: sampl<caret>\nend\n"

        /** A module that writes `Mix.Generator`'s [embed], with [typed] before the caret. */
        fun embedded(embed: String, typed: String) =
            "defmodule Embedded do\n  require Mix.Generator\n\n  Mix.Generator.$embed\n\n" +
                "  def run, do: $typed<caret>\nend\n"

        /** `defexception [:message]`'s module, and a caller with [typed] before the caret. */
        fun exception(typed: String) =
            "defmodule E do\n  defexception [:message]\nend\n\ndefmodule Caller do\n  def run, do: $typed<caret>\nend\n"
    }
}
