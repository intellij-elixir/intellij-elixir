package org.elixir_lang.documentation

import com.ericsson.otp.erlang.OtpErlangAtom
import com.ericsson.otp.erlang.OtpErlangList
import com.ericsson.otp.erlang.OtpErlangTuple
import com.intellij.psi.PsiManager
import com.intellij.testFramework.IndexingTestUtil
import org.elixir_lang.beam.BeamBytes
import org.elixir_lang.beam.psi.impl.ModuleImpl
import org.elixir_lang.model.psi.callback.BeamOnly

/** A function present only in a `.beam` names the callbacks it implements, as one in source does. */
class CompiledImplementationQuickDocumentationTest : QuickDocumentationTestCase() {
    fun testAnImplementationShowsItsCallbacksDocs() {
        BeamOnly.addTo(myFixture)

        assertPerformShowsItsCallbacksDocs("@callback perform(term()) :: term()")
    }

    fun testAnImplementationShowsItsCallbacksDocsWithTheExpanderOn() = withTheExpanderOn(::testAnImplementationShowsItsCallbacksDocs)

    fun testAnImplementationShowsItsCallbacksDocsWhereItsSourceIsAttached() {
        BeamOnly.addTo(myFixture, sources = true)

        assertPerformShowsItsCallbacksDocs("@callback perform(term) :: term")
    }

    fun testAnImplementationShowsItsCallbacksDocsWhereItsSourceIsAttachedWithTheExpanderOn() =
        withTheExpanderOn(::testAnImplementationShowsItsCallbacksDocsWhereItsSourceIsAttached)

    private fun assertPerformShowsItsCallbacksDocs(head: String) {
        val documentation = documentationOf("CompiledImpl.perform(a)")

        assertCallbacksListed(documentation, linkedCallback("BeamOnly.Beh.perform/1"))
        val line = "<code>BeamOnly.CompiledImpl.perform/1</code> has no docs but is a callback for behaviour <code>BeamOnly.Beh</code>. Showing callback docs instead."
        val shown = documentation.substringAfter(line, missingDelimiterValue = "")
        assertTrue("Expected the callback's head and doc after its line, got: $documentation", head in shown && "Performs." in shown)
        assertFalse("Expected no hiding line, got: $documentation", NOT_PUBLIC in documentation)
    }

    fun testAnImplementationOfABehaviourWithNoDocsChunkShowsItsCallbacksHead() {
        BeamOnly.addTo(myFixture, changed = mapOf("Beh" to BeamBytes.withoutChunk(BeamOnly.beam("Beh"), "Docs")))

        assertNamed("CompiledImpl.perform(a)", "Beh.perform/1")
        val documentation = documentationOf("CompiledImpl.perform(a)")
        assertTrue("Expected the callback's head, got: $documentation", "@callback perform(term()) :: term()" in documentation)
        assertFalse("Expected no doc, got: $documentation", "Performs." in documentation)
    }

    fun testAnImplementationOfABehaviourWithNoDocsChunkShowsItsCallbacksHeadWithTheExpanderOn() =
        withTheExpanderOn(::testAnImplementationOfABehaviourWithNoDocsChunkShowsItsCallbacksHead)

    /** Macros write both of the behaviour's callbacks, so its source has a `@callback` for neither. */
    fun testAnImplementationOfACallbackAMacroWroteShowsItsDocs() {
        BeamOnly.addTo(myFixture, sources = true)

        assertNamed("CompiledMade.walk(a)", "Made.walk/1")
        assertNamed("CompiledMade.run(a)", "Made.run/1")
        val documentation = documentationOf("CompiledMade.run(a)")
        assertTrue("Expected the callback's docs, got: $documentation", "Runs." in documentation)
    }

    fun testAnImplementationOfACallbackAMacroWroteShowsItsDocsWithTheExpanderOn() =
        withTheExpanderOn(::testAnImplementationOfACallbackAMacroWroteShowsItsDocs)

    fun testAGuardNamesItsMacroCallback() {
        BeamOnly.addTo(myFixture)

        assertNamed("CompiledGuards.is_small(a)", "Guards.is_small/1")
        val documentation = documentationOf("CompiledGuards.is_small(a)")
        assertTrue("Expected the callback's docs, got: $documentation", "Says whether it is small." in documentation)
    }

    fun testAGuardNamesItsMacroCallbackWithTheExpanderOn() = withTheExpanderOn(::testAGuardNamesItsMacroCallback)

    fun testAnImplementationKeepsItsOwnDoc() {
        BeamOnly.addTo(myFixture, sources = true)
        val documentation = documentationOf("CompiledImpl.documented(a)")

        assertTrue("Expected its own doc, got: $documentation", "Its own doc." in documentation)
        assertFalse("Expected no callback docs, got: $documentation", "Documents itself." in documentation)
        assertCallbacksListed(documentation, linkedCallback("BeamOnly.Beh.documented/1"))
    }

    fun testAnImplementationKeepsItsOwnDocWithTheExpanderOn() = withTheExpanderOn(::testAnImplementationKeepsItsOwnDoc)

    fun testAHiddenFunctionThatImplementsNothingKeepsTheLine() {
        BeamOnly.addTo(myFixture)

        assertHidden("CompiledImpl.hidden(a)")
    }

    fun testAHiddenFunctionThatImplementsNothingKeepsTheLineWithTheExpanderOn() =
        withTheExpanderOn(::testAHiddenFunctionThatImplementsNothingKeepsTheLine)

    /** `lower/2`'s default gives it `lower/1`, which is the callback's. */
    fun testAnImplementationWithADefaultNamesItsCallbackAtEachArity() {
        BeamOnly.addTo(myFixture)

        assertNamed("CompiledMore.lower(a)", "More.lower/1")
        assertNamed("CompiledMore.lower(a, a)", "More.lower/1")
    }

    fun testAnImplementationWithADefaultNamesItsCallbackAtEachArityWithTheExpanderOn() =
        withTheExpanderOn(::testAnImplementationWithADefaultNamesItsCallbackAtEachArity)

    fun testAnImplementationWithNoImplNamesItsCallback() {
        BeamOnly.addTo(myFixture)

        assertNamed("CompiledMore.same(a)", "More.same/1")
    }

    fun testAnImplementationWithNoImplNamesItsCallbackWithTheExpanderOn() = withTheExpanderOn(::testAnImplementationWithNoImplNamesItsCallback)

    /** Elixir 1.12 records an empty map for a function with no doc. */
    fun testAnImplementationWhoseDocIsAnEmptyMapNamesItsCallback() {
        BeamOnly.addTo(myFixture, changed = mapOf("CompiledMore" to BeamOnly.withEmptyDocOfSame(BeamOnly.beam("CompiledMore"))))

        assertNamed("CompiledMore.same(a)", "More.same/1")
    }

    fun testAnImplementationWhoseDocIsAnEmptyMapNamesItsCallbackWithTheExpanderOn() =
        withTheExpanderOn(::testAnImplementationWhoseDocIsAnEmptyMapNamesItsCallback)

    fun testAnImplementationWithADefaultAndNoImplNamesItsCallbackAtEachArity() {
        BeamOnly.addTo(myFixture)

        assertNamed("CompiledMore.loose(a)", "More.loose/1")
        assertNamed("CompiledMore.loose(a, a)", "More.loose/1")
    }

    fun testAnImplementationWithADefaultAndNoImplNamesItsCallbackAtEachArityWithTheExpanderOn() =
        withTheExpanderOn(::testAnImplementationWithADefaultAndNoImplNamesItsCallbackAtEachArity)

    /** Of its behaviours, the first lists `both/1`, a default's arity, and the second `both/2`, the function's own. */
    fun testTheCallbackOfTheFullArityIsNamedBeforeADefaults() {
        BeamOnly.addTo(myFixture)

        assertNamed("CompiledMore.both(a)", "Also.both/2", "More.both/1")
        assertNamed("CompiledMore.both(a, a)", "Also.both/2", "More.both/1")
    }

    fun testTheCallbackOfTheFullArityIsNamedBeforeADefaultsWithTheExpanderOn() =
        withTheExpanderOn(::testTheCallbackOfTheFullArityIsNamedBeforeADefaults)

    fun testASecondBehavioursCallbackIsNamed() {
        BeamOnly.addTo(myFixture)

        assertNamed("CompiledMore.also(a)", "Also.also/1")
    }

    fun testASecondBehavioursCallbackIsNamedWithTheExpanderOn() = withTheExpanderOn(::testASecondBehavioursCallbackIsNamed)

    fun testEachCallbackIsNamedAndTheFirstWithDocsStandsIn() {
        val behaviours =
            """
            defmodule EachCallback.Hides do
              @doc false
              @callback f(term) :: term
            end

            defmodule EachCallback.Shows do
              @doc "Shows."
              @callback f(term) :: term
            end
            """.trimIndent()
        myFixture.addCompiledSource(
            """
            $behaviours

            defmodule EachCallback do
              @behaviour EachCallback.Hides
              @behaviour EachCallback.Shows
              @behaviour EachCallback.Shows

              def f(x), do: x
            end
            """.trimIndent(),
            sources = listOf(behaviours),
        )
        val documentation = quickDocumentationIn("caller.ex", "defmodule Caller do\n  def calls(a), do: EachCallback.f<caret>(a)\nend\n")

        assertCallbacksListed(documentation, unlinkedCallback("EachCallback.Hides.f/1"), linkedCallback("EachCallback.Shows.f/1"))
        assertTrue("Expected the docs of the callback that has them, got: $documentation", "behaviour <code>EachCallback.Shows</code>" in documentation && "Shows." in documentation)
    }

    fun testEachCallbackIsNamedAndTheFirstWithDocsStandsInWithTheExpanderOn() =
        withTheExpanderOn(::testEachCallbackIsNamedAndTheFirstWithDocsStandsIn)

    fun testAMacroNamesItsMacroCallback() {
        BeamOnly.addTo(myFixture)

        assertNamed("CompiledMore.plain(a)", "More.plain/1")
    }

    fun testAMacroNamesItsMacroCallbackWithTheExpanderOn() = withTheExpanderOn(::testAMacroNamesItsMacroCallback)

    fun testAnImplementationOfAHiddenCallbackKeepsTheLine() {
        BeamOnly.addTo(myFixture)

        assertHiddenAs(IMPL, documentationOf("CompiledMore.internal(a)"), unlinkedCallback("BeamOnly.More.internal/1"))
    }

    fun testAnImplementationOfAHiddenCallbackKeepsTheLineWithTheExpanderOn() =
        withTheExpanderOn(::testAnImplementationOfAHiddenCallbackKeepsTheLine)

    fun testAnImplementationOfAHiddenCallbackKeepsTheLineWhereItsSourceIsAttached() {
        BeamOnly.addTo(myFixture, sources = true)

        assertHiddenAs(IMPL, documentationOf("CompiledMore.internal(a)"), unlinkedCallback("BeamOnly.More.internal/1"))
    }

    fun testAnImplementationOfAHiddenCallbackKeepsTheLineWhereItsSourceIsAttachedWithTheExpanderOn() =
        withTheExpanderOn(::testAnImplementationOfAHiddenCallbackKeepsTheLineWhereItsSourceIsAttached)

    fun testImplFalseNamesNoCallback() {
        BeamOnly.addTo(myFixture, sources = true)
        val documentation = documentationOf("Refusing.perform(a)")

        assertTrue("Expected the head, got: $documentation", "perform(x)" in documentation)
        assertFalse("Expected no callback docs, got: $documentation", "Performs." in documentation)
        assertCallbacksListed(documentation)
    }

    fun testImplFalseNamesNoCallbackWithTheExpanderOn() = withTheExpanderOn(::testImplFalseNamesNoCallback)

    /** The `@impl true` of the definition it replaces is recorded too, and hides the function still. */
    fun testImplFalseOverAnImplementationItReplacesNamesNoCallback() {
        BeamOnly.addTo(myFixture, sources = true)

        assertHiddenAs(IMPL, documentationOf("Refusing.documented(a)"))
    }

    fun testImplFalseOverAnImplementationItReplacesNamesNoCallbackWithTheExpanderOn() =
        withTheExpanderOn(::testImplFalseOverAnImplementationItReplacesNamesNoCallback)

    fun testImplFalseOnAFunctionHiddenForItsNameKeepsTheLine() {
        BeamOnly.addTo(myFixture)

        assertHiddenAs(UNDERSCORE, documentationOf("Refusing._go(a)"))
    }

    fun testImplFalseOnAFunctionHiddenForItsNameKeepsTheLineWithTheExpanderOn() =
        withTheExpanderOn(::testImplFalseOnAFunctionHiddenForItsNameKeepsTheLine)

    fun testAnImplFalseUnderADocFalseKeepsTheLine() {
        BeamOnly.addTo(myFixture)

        assertHidden("CompiledMore.quiet(a)")
    }

    fun testAnImplFalseUnderADocFalseKeepsTheLineWithTheExpanderOn() = withTheExpanderOn(::testAnImplFalseUnderADocFalseKeepsTheLine)

    /** The `@impl` hides `o/2`, whose default covers `o/1`; the `@doc false` written on `o/1` is what hides that one. */
    fun testAHiddenFunctionAtTheArityOfAnImplementationsDefaultKeepsTheLine() {
        myFixture.addCompiledSource(
            """
            defmodule HiddenBesideDefault.Beh do
              @callback o(term) :: term
            end

            defmodule HiddenBesideDefault do
              @behaviour HiddenBesideDefault.Beh

              @impl true
              def o(a, b \\ 1), do: {a, b}

              defoverridable o: 2

              @doc false
              def o(a), do: a
            end
            """.trimIndent(),
            sources = emptyList(),
        )

        assertHiddenIn(
            quickDocumentationIn("caller.ex", "defmodule Caller do\n  def calls(a), do: HiddenBesideDefault.o<caret>(a)\nend\n"),
            linkedCallback("HiddenBesideDefault.Beh.o/1"),
        )
    }

    fun testAHiddenFunctionAtTheArityOfAnImplementationsDefaultKeepsTheLineWithTheExpanderOn() =
        withTheExpanderOn(::testAHiddenFunctionAtTheArityOfAnImplementationsDefaultKeepsTheLine)

    /** Debug info says which definitions an `@impl` marks from Elixir 1.15 on, and a `.beam` with none never does. */
    fun testAnImplementationWhoseImplIsNotRecordedKeepsTheLine() {
        BeamOnly.addTo(myFixture, sources = true)

        for (module in listOf("Before115", "NoDebugInfo")) {
            val documentation = documentationOf("$module.perform(a)")

            assertHiddenIn(documentation, linkedCallback("BeamOnly.Beh.perform/1"))
            assertFalse("Expected no callback docs, got: $documentation", "Performs." in documentation)
        }
    }

    fun testAnImplementationWhoseImplIsNotRecordedKeepsTheLineWithTheExpanderOn() =
        withTheExpanderOn(::testAnImplementationWhoseImplIsNotRecordedKeepsTheLine)

    /** Elixir hides a function with no doc for its name, and the decompiled source writes no `@doc false` for `__info__/1`. */
    fun testAFunctionHiddenForItsNameSaysSo() {
        BeamOnly.addTo(myFixture)

        assertHiddenAs(UNDERSCORE, documentationOf("CompiledImpl.__info__(:functions)"))
    }

    fun testAFunctionHiddenForItsNameSaysSoWithTheExpanderOn() = withTheExpanderOn(::testAFunctionHiddenForItsNameSaysSo)

    fun testAnImplementationHiddenForItsNameShowsItsCallbacksDocs() {
        val behaviour = "defmodule HiddenForItsName.Beh do\n  @doc \"Goes.\"\n  @callback _go(term) :: term\nend"
        myFixture.addCompiledSource(
            "$behaviour\n\ndefmodule HiddenForItsName do\n  @behaviour HiddenForItsName.Beh\n\n  def _go(x), do: x\n  def _other(x), do: x\nend",
            sources = listOf(behaviour),
        )
        fun documentationOf(name: String) =
            quickDocumentationIn("caller.ex", "defmodule Caller do\n  def calls(a), do: HiddenForItsName.$name<caret>(a)\nend\n")

        val documentation = documentationOf("_go")
        assertCallbacksListed(documentation, linkedCallback("HiddenForItsName.Beh._go/1"))
        assertTrue("Expected the callback's docs, got: $documentation", "Goes." in documentation)
        assertFalse("Expected no hiding line, got: $documentation", NOT_PUBLIC in documentation)
        assertHiddenAs(UNDERSCORE, documentationOf("_other"))
    }

    fun testAnImplementationHiddenForItsNameShowsItsCallbacksDocsWithTheExpanderOn() =
        withTheExpanderOn(::testAnImplementationHiddenForItsNameShowsItsCallbacksDocs)

    /** Erlang's compiler keeps the spelling a module writes, `-behavior` or `-behaviour`. */
    fun testABehaviourSpelledAsBehaviorNamesItsCallback() {
        BeamOnly.addTo(myFixture, changed = mapOf("CompiledImpl" to spellingBehavior(BeamOnly.beam("CompiledImpl"))))

        assertNamed("CompiledImpl.perform(a)", "Beh.perform/1")
    }

    fun testABehaviourSpelledAsBehaviorNamesItsCallbackWithTheExpanderOn() = withTheExpanderOn(::testABehaviourSpelledAsBehaviorNamesItsCallback)

    /** A `defimpl`'s protocol is no behaviour to its docs, as in source. */
    fun testAProtocolsImplementationNamesNoCallback() {
        BeamOnly.addTo(myFixture)

        assertShowNamesNone()
    }

    fun testAProtocolsImplementationNamesNoCallbackWithTheExpanderOn() = withTheExpanderOn(::testAProtocolsImplementationNamesNoCallback)

    fun testAProtocolsImplementationCompiledBefore112NamesNoCallback() {
        BeamOnly.addTo(myFixture, changed = mapOf("Shown.Atom" to BeamOnly.shownAtomBefore112()))

        assertShowNamesNone()
    }

    fun testAProtocolsImplementationCompiledBefore112NamesNoCallbackWithTheExpanderOn() =
        withTheExpanderOn(::testAProtocolsImplementationCompiledBefore112NamesNoCallback)

    private fun assertShowNamesNone() {
        val documentation = documentationOf("Shown.Atom.show(a)")

        assertTrue("Expected the function's head, got: $documentation", "show(atom)" in documentation)
        assertCallbacksListed(documentation)
    }

    /** What the `Docs` chunk gives alone, as where the decompiled source has none. */
    fun testTheDocsChunkNamesTheCallbackToo() {
        val beam = BeamOnly.addTo(myFixture).findChild("Elixir.BeamOnly.CompiledMore.beam")!!
        IndexingTestUtil.waitUntilIndexesAreReady(project)
        val module = PsiManager.getInstance(project).findFile(beam)!!.children.single() as ModuleImpl<*>

        for ((name, callbacks) in listOf(
            "lower" to listOf("BeamOnly.More.lower/1"),
            "same" to listOf("BeamOnly.More.same/1"),
            "both" to listOf("BeamOnly.Also.both/2", "BeamOnly.More.both/1"),
        )) {
            val definition = module.callDefinitions().first { it.nameArityInterval.name == name }
            val entry = (BeamDocsHelper.fetchDocs(definition) as FetchedDocs.Arities).entries.single()

            assertEquals(callbacks, entry.documentation.callbacks.map { it.name })
            assertNull(entry.documentation.hiding)
        }
    }

    /** `same/1` is both a function of the behaviour and a callback it declares. */
    fun testALinkToAFunctionNeverShowsTheCallbackOfItsName() {
        BeamOnly.addTo(myFixture)
        myFixture.configureByText("caller.ex", "defmodule Caller do\n  def calls(a), do: BeamOnly.More.sa<caret>me(a)\nend\n")

        for (shown in listOf(quickDocumentationAtCaret(), myFixture.followedLinkAtCaret(project, "psi_element://BeamOnly.More.same/1"))) {
            assertTrue("Expected the function's doc, got: $shown", "The function." in shown.orEmpty())
            assertFalse("Expected no doc of the callback, got: $shown", "The callback." in shown.orEmpty())
        }
    }

    fun testALinkToAFunctionNeverShowsTheCallbackOfItsNameWithTheExpanderOn() =
        withTheExpanderOn(::testALinkToAFunctionNeverShowsTheCallbackOfItsName)

    fun testALinkToACallbackOpensIt() {
        BeamOnly.addTo(myFixture)
        myFixture.configureByText(
            "caller.ex",
            "defmodule Caller do\n  @doc \"See `c:BeamOnly.Beh.perform/1`.\"\n  def sees, do: 1\n\n  def calls, do: se<caret>es()\nend\n",
        )

        val documentation = quickDocumentationAtCaret().orEmpty()
        assertTrue("Expected a link, got: $documentation", "href=\"psi_element://c:BeamOnly.Beh.perform/1\"" in documentation)
        val opened = myFixture.followedLinkAtCaret(project, "psi_element://c:BeamOnly.Beh.perform/1").orEmpty()
        assertTrue("Expected the callback and its doc, got: $opened", "@callback perform(term()) :: term()" in opened && "Performs." in opened)
        // `same/1` is a function too, with a doc of its own.
        val same = myFixture.followedLinkAtCaret(project, "psi_element://c:BeamOnly.More.same/1").orEmpty()
        assertTrue("Expected the callback's doc, got: $same", "The callback." in same)
        assertFalse("Expected no doc of the function, got: $same", "The function." in same)
    }

    fun testALinkToACallbackOpensItWithTheExpanderOn() = withTheExpanderOn(::testALinkToACallbackOpensIt)

    /** [call], of a function under `BeamOnly`, names [callbacks] alone, each linked to its docs, and isn't said to be hidden. */
    private fun assertNamed(call: String, vararg callbacks: String) {
        val documentation = documentationOf(call)

        assertCallbacksListed(documentation, *callbacks.map { linkedCallback("BeamOnly.$it") }.toTypedArray())
        assertFalse("Expected no hiding line, got: $documentation", NOT_PUBLIC in documentation)
    }

    /** [call], of a function under `BeamOnly`, is said to be hidden by `@doc false`, and names no callback. */
    private fun assertHidden(call: String) = assertHiddenIn(documentationOf(call))

    private fun assertHiddenIn(documentation: String, vararg callbacks: String) = assertHiddenAs("<code>@doc false</code>", documentation, *callbacks)

    private fun assertHiddenAs(because: String, documentation: String, vararg callbacks: String) {
        assertTrue("Expected the hiding line, got: $documentation", "$NOT_PUBLIC: $because." in documentation)
        assertCallbacksListed(documentation, *callbacks)
    }

    /** The documentation at the name of the function [call] calls, one under `BeamOnly`, from another module. */
    private fun documentationOf(call: String): String {
        val module = call.substringBefore('(').substringBeforeLast('.')

        return quickDocumentationIn(
            "caller.ex",
            "defmodule Caller do\n  require BeamOnly.$module\n\n  def calls(a), do: BeamOnly.${call.replace("(", "<caret>(")}\nend\n",
        )
    }

    /** [content] with its `behaviour` attributes named `behavior`. */
    private fun spellingBehavior(content: ByteArray): ByteArray =
        BeamOnly.withTerm(content, "Attr") { attributes ->
            OtpErlangList(
                (attributes as OtpErlangList).elements()
                    .map { attribute ->
                        BeamOnly.replacing(attribute as OtpErlangTuple, 0) { if (it == OtpErlangAtom("behaviour")) OtpErlangAtom("behavior") else it }
                    }
                    .toTypedArray()
            )
        }

    private companion object {
        const val NOT_PUBLIC = "Not part of the public API"
        const val IMPL = "a callback implementation (<code>@impl</code>) with no <code>@doc</code>"
        const val UNDERSCORE = "its name starts with an underscore and it has no <code>@doc</code>"
    }
}
