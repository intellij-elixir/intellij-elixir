package org.elixir_lang.code_insight.completion.code_fragment

import com.intellij.codeInsight.CodeInsightSettings
import com.intellij.codeInsight.completion.CompletionType
import com.intellij.codeInsight.lookup.LookupManager
import com.intellij.openapi.application.ReadAction
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.testFramework.LightProjectDescriptor
import com.intellij.testFramework.common.runAll
import org.elixir_lang.PlatformTestCase
import org.elixir_lang.psi.DefinitionDeclaration
import org.elixir_lang.psi.call.Call
import org.elixir_lang.psi.stub.type.call.Stub

/** How the plugin's side of a point is observed: what [kind] reads an item as, and the [heads] at the dummy. */
class ObservationTest : PlatformTestCase() {
    private var autocompleteOnCodeCompletion = true

    override fun getProjectDescriptor(): LightProjectDescriptor = CodeFragmentProjectDescriptor

    override fun setUp() {
        super.setUp()

        val settings = CodeInsightSettings.getInstance()
        autocompleteOnCodeCompletion = settings.AUTOCOMPLETE_ON_CODE_COMPLETION
        settings.AUTOCOMPLETE_ON_CODE_COMPLETION = false
    }

    override fun tearDown() {
        runAll(
            { CodeInsightSettings.getInstance().AUTOCOMPLETE_ON_CODE_COMPLETION = autocompleteOnCodeCompletion },
            { super.tearDown() },
        )
    }

    fun testKindNamesANestedModuleInFull() {
        myFixture.configureByText("nested.ex", "defmodule Outer do\n  defmodule Inner do\n    def f, do: 1\n  end\nend\n")
        val calls = PsiTreeUtil.collectElementsOfType(myFixture.file, Call::class.java)
        val inner = calls.single { Stub.isModular(it) && it.text.startsWith("defmodule Inner") }
        val f = calls.single { DefinitionDeclaration.`is`(it) }

        assertEquals(Kind.MODULE to "Outer.Inner", kind(inner))
        assertEquals(Kind.CALL to "Outer.Inner", kind(f))
    }

    fun testKindNamesAnErlangModule() {
        myFixture.configureByText("erlang.ex", ":lis<caret>")
        myFixture.complete(CompletionType.BASIC)
        val kinds = ReadAction.computeBlocking<List<Pair<Kind, String?>>, Throwable> {
            myFixture.lookupElements.orEmpty().map { kind(it.psiElement) }
        }

        assertTrue("$kinds", Kind.MODULE to ":lists" in kinds)
    }

    /** After an expression and a space, an item without an element reads as the oracle's IEx gives its name. */
    fun testKindReadsAnElementlessItemAsIExExpandsIt() {
        if (!CodeFragmentOracleTestCase.baseline) return

        val answer = ask("defmodule Outer do\nend\n").points.map { it.decode() }.single { it.offset == 16 }
        val kinds = listOf("do", "when", "not in", "\\\\", "/", "intellij").associateWith {
            kind(null, answer.expanded[it]).first
        }

        assertEquals(
            mapOf(
                "do" to Kind.KEYWORD,
                "when" to Kind.CALL,
                "not in" to Kind.CALL,
                "\\\\" to Kind.CALL,
                "/" to Kind.CALL,
                "intellij" to Kind.OTHER,
            ),
            kinds,
        )
    }

    /**
     * Where IEx offers a loaded struct's fields, as the next key, a typed one or the first after an update's `|`, an
     * item without an element reads as a field where IEx gives its name as one, and as other where it doesn't.
     */
    fun testKindReadsAnElementlessItemAsAFieldWhereIExGivesItAsOne() {
        if (!CodeFragmentOracleTestCase.baseline) return

        val kinds = kindsAt(
            listOf("%URI{" to "%URI{}", "%URI{ho" to "%URI{ho}", "%URI{x | " to "%URI{x | }"),
            listOf("host", "intellij"),
        )

        assertEquals(
            mapOf(
                "%URI{" to listOf(Kind.FIELD, Kind.OTHER),
                "%URI{ho" to listOf(Kind.FIELD, Kind.OTHER),
                "%URI{x | " to listOf(Kind.FIELD, Kind.OTHER),
            ),
            kinds,
        )
    }

    /**
     * At a module attribute, bare or a struct's name, an item without an element reads as an attribute where
     * `Module.reserved_attributes/0` on the oracle's Elixir names it, and as other where it doesn't.
     */
    fun testKindReadsAnElementlessItemAsAnAttributeWhereElixirReservesIt() {
        if (!CodeFragmentOracleTestCase.baseline) return

        val kinds = kindsAt(listOf("@" to "@", "@mo" to "@mo", "%@mo" to "%@mo{}"), listOf("moduledoc", "protocol", "intellij"))

        assertEquals(
            mapOf(
                "@" to listOf(Kind.ATTRIBUTE, Kind.ATTRIBUTE, Kind.OTHER),
                "@mo" to listOf(Kind.ATTRIBUTE, Kind.ATTRIBUTE, Kind.OTHER),
                "%@mo" to listOf(Kind.ATTRIBUTE, Kind.ATTRIBUTE, Kind.OTHER),
            ),
            kinds,
        )
    }

    /**
     * For each prefix and the text asked with it, the kind of each of [names] as an item without an element, at the
     * point the oracle reads where the prefix ends.
     */
    private fun kindsAt(cases: List<Pair<String, String>>, names: List<String>): Map<String, List<Kind>> =
        cases.associate { (prefix, text) ->
            val answer = ask(text).points.map { it.decode() }.single { it.offset == prefix.length }

            prefix to names.map { kind(null, answer.expanded[it]).first }
        }

    /** One completion copy per form the dummy lands in, each in a function body. */
    fun testHeadsAtTheDummy() {
        CompletionRecorder.register(testRootDisposable)
        val body = listOf("def/2@1", "[]@0", "{}/2@1")
        val interpolation = body + listOf("=/2@1", "<<>>/2@1", "::/2@0", ".to_string/1@0")

        val expected = mapOf(
            "x = \"a#{x<caret>}\"" to interpolation,
            "lo<caret>cal(1)" to body,
            "Hello.World.wo<caret>r(1)" to body,
            "Hello.Wo<caret>rld" to body,
            ":fo<caret>o" to body,
            "x = \"string #{1 + 2<caret>}\"" to interpolation + "+/2@1",
            "[~s(a)<caret>]" to body + "[]@0",
            "{x}<caret> = {1}" to body,
        )
        val actual = expected.keys.withIndex().associate { (index, form) -> form to headsAt(index, form) }

        assertEquals(expected, actual)
    }

    /** A form the text after the caret makes has no head in Elixir's prefix: `->`, `=>` and the `.` of an alias. */
    fun testHeadsOmitWhatTheTextAfterTheCaretMakes() {
        CompletionRecorder.register(testRootDisposable)
        val body = listOf("def/2@1", "[]@0", "{}/2@1")
        val clause = body + listOf("case/2@1", "[]@0", "{}/2@1")

        val expected = mapOf(
            "case :ok do _<caret> -> 1 end" to clause,
            "case :ok do _ <caret>-> 1 end" to clause + "_/1@0",
            "case :ok do\n    a -> 1\n    b <caret>-> 2\n  end" to clause + listOf("[]@1", "b/1@0"),
            "case :ok do _ -> <caret>1 end" to clause + listOf("[]@0", "->/2@1"),
            "fn x<caret> -> 1 end" to body + "fn/1@0",
            "fn x <caret>-> 1 end" to body + listOf("fn/1@0", "x/1@0"),
            "%{b<caret> => 6}" to body + "%{}/1@0",
            "%{b <caret>=> 6}" to body + listOf("%{}/1@0", "b/1@0"),
            "%{b => x<caret>}" to body + listOf("%{}/1@0", "{}/2@1"),
            "@mod<caret>.Sub" to body + "@/1@0",
            "(foo(x<caret>)).Sub" to body + "foo/1@0",
        )
        val actual = expected.keys.withIndex().associate { (index, form) -> form to headsAt(index, form) }

        assertEquals(expected, actual)
    }

    private fun headsAt(index: Int, form: String): List<String> {
        myFixture.configureByText("form$index.ex", "def f do\n  $form\nend\n")
        val caret = myFixture.caretOffset
        val recorded = CompletionRecorder.record(form) { myFixture.complete(CompletionType.BASIC) }
        LookupManager.getInstance(project).hideActiveLookup()

        return heads(recorded.copy, caret, recorded.dummyIdentifier, recorded.copyText).map(Step::shown)
    }
}
