package org.elixir_lang.model.psi.callback

import com.intellij.psi.util.PsiTreeUtil
import org.elixir_lang.code_insight.gotoDeclarationTargetsAtCaret
import org.elixir_lang.declaration.eachExpanderSetting
import org.elixir_lang.documentation.LIBRARY_SOURCE
import org.elixir_lang.documentation.addCompiledCopies
import org.elixir_lang.expander.ExpanderSourceRows.read
import org.elixir_lang.expander.LegSdkFixtureTestCase
import org.elixir_lang.expander.ProjectModules
import org.elixir_lang.expander.attachSdkSources
import org.elixir_lang.expander.locate
import org.elixir_lang.intellij_elixir.Quoter
import org.elixir_lang.model.psi.config.caret
import org.elixir_lang.psi.CallDefinitionClause
import org.elixir_lang.psi.call.Call
import kotlin.time.Duration.Companion.seconds

class BehaviourCallbacksTest : LegSdkFixtureTestCase() {
    override fun setUp() {
        // Before the platform counts the threads a test leaves, so the quoter's connection is already open.
        Quoter.compile(":ok", 60.seconds)
        super.setUp()
    }

    /** The `.beam`'s module is asked for only where a callback has no other element. */
    fun testABehaviourWhoseSourceWritesEachCallbackIsReadWithoutItsCompiledModule() {
        attachSdkSources(module)
        val asker = myFixture.configureByText("asker.ex", "")
        val located = locate(ProjectModules.getInstance(project), asker, "Elixir.GenServer") as ProjectModules.Located.Compiled
        val callbacks = read { BehaviourCallbacks.of(located, "Elixir.GenServer", null) { error("GenServer's compiled module was asked for") } }

        assertContainsElements(callbacks!!.map { it.declaration.name }, "init", "handle_call", "handle_cast", "handle_info", "terminate")
        assertTrue(callbacks.all { it.attribute != null })
    }

    /** `BeamOnly.Chosen` writes `gone/1` in the arm of an `if` its build didn't compile, and `kept/1` in the other. */
    fun testAWrittenCallbackTheBeamDoesNotListIsNone() =
        assertImplemented("BeamOnly.Chosen", listOf("gone", "kept"), "Callback(BeamOnly.Chosen.kept/1, macro=false) in written.ex")

    /** Macros write both callbacks of `BeamOnly.Made`. */
    fun testAListedCallbackTheSourceDoesNotWriteIsTheBeams() =
        assertImplemented(
            "BeamOnly.Made",
            listOf("run", "walk"),
            "Callback(BeamOnly.Made.run/1, macro=false) in Elixir.BeamOnly.Made.beam",
            "Callback(BeamOnly.Made.walk/1, macro=false) in Elixir.BeamOnly.Made.beam",
        )

    /** Two builds of a library, either of which Elixir may load, each with one of the callbacks their one source writes. */
    fun testACallbackThatAnyOfABehavioursCopiesListsIsOne() {
        myFixture.addCompiledCopies(
            listOf("first", "second").map { "defmodule Twin do\n  @callback $it(term) :: term\nend" },
            "defmodule Twin do\n  @callback first(term) :: term\n  @callback second(term) :: term\n  @callback neither(term) :: term\nend",
        )

        assertImplements(
            "Twin",
            listOf("first", "second", "neither"),
            "Callback(Twin.first/1, macro=false) in $LIBRARY_SOURCE",
            "Callback(Twin.second/1, macro=false) in $LIBRARY_SOURCE",
        )
    }

    /** A macro writes the callback, so each copy's decompiled text is a place for it, as where no source is attached. */
    fun testEachCopyIsAPlaceOfACallbackItsSourceDoesNotWrite() = assertEachCopyIsAPlace("defmodule Twin do\n  Macros.declare(:made)\nend")

    fun testEachCopyIsAPlaceOfACallbackWithNoSource() = assertEachCopyIsAPlace("defmodule Other do\nend")

    private fun assertEachCopyIsAPlace(source: String) {
        val copy = "defmodule Twin do\n  @callback made(term) :: term\nend"
        myFixture.addCompiledCopies(listOf(copy, copy), source)
        caller("defmodule Caller do\n  @behaviour Twin\n\n  def made(x), do: x\nend")

        eachExpanderSetting(myFixture.testRootDisposable) { setting ->
            myFixture.caret(CALLER, "def <caret>made(x)")

            assertEquals("expander $setting", 2, myFixture.gotoDeclarationTargetsAtCaret()?.size)
        }
    }

    /**
     * The functions [names] of a module of [behaviour], whose `.beam` has its source attached, implement [callbacks], each
     * with the file that declares it.
     */
    private fun assertImplemented(behaviour: String, names: List<String>, vararg callbacks: String) {
        BeamOnly.addTo(myFixture, sources = true)
        assertImplements(behaviour, names, *callbacks)
    }

    /** The same, of a library that is there already. */
    private fun assertImplements(behaviour: String, names: List<String>, vararg callbacks: String) {
        val file = caller("defmodule Caller do\n  @behaviour $behaviour\n${names.joinToString("") { "\n  def $it(x), do: x\n" }}end")

        eachExpanderSetting(myFixture.testRootDisposable) { setting ->
            val implemented = read {
                PsiTreeUtil.findChildrenOfType(file, Call::class.java)
                    .filter { CallDefinitionClause.`is`(it) }
                    .flatMap(CallbackImplementation::implementedCallbacks)
                    .map { "$it in ${it.file.name}" }
            }

            assertEquals("expander $setting", callbacks.toList(), implemented)
        }
    }
}
