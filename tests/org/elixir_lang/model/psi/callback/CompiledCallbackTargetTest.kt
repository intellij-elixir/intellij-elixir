package org.elixir_lang.model.psi.callback

import org.elixir_lang.code_insight.GtduNavigation
import org.elixir_lang.code_insight.destinationLine
import org.elixir_lang.code_insight.gotoDeclarationTargetsAtCaret
import org.elixir_lang.code_insight.gtduNavigationAtCaret
import org.elixir_lang.code_insight.lineAt
import org.elixir_lang.code_insight.renameTargetsAtCaret
import org.elixir_lang.code_insight.searchTargetsAtCaret
import org.elixir_lang.code_insight.usageViewUsagesAtCaret
import org.elixir_lang.declaration.eachExpanderSetting
import org.elixir_lang.documentation.addCompiledSource
import org.elixir_lang.documentation.assertCallbacksListed
import org.elixir_lang.documentation.followedLinkAtCaret
import org.elixir_lang.documentation.linkedCallback
import org.elixir_lang.documentation.quickDocumentationAtCaret
import org.elixir_lang.expander.ExpanderSourceRows.read
import org.elixir_lang.expander.ExpanderSourceRows.rows
import org.elixir_lang.expander.LegSdkFixtureTestCase
import org.elixir_lang.expander.attachSdkSources
import org.elixir_lang.expander.elixirString
import org.elixir_lang.intellij_elixir.Quoter
import org.elixir_lang.model.psi.ElixirRenameTarget
import org.elixir_lang.model.psi.config.caret
import kotlin.time.Duration.Companion.seconds

/** An implementation of a callback whose behaviour has only its `.beam`: the callback is the decompiled text's `@callback`. */
@Suppress("UnstableApiUsage")
class CompiledCallbackTargetTest : LegSdkFixtureTestCase() {
    override fun setUp() {
        // Before the platform counts the threads a test leaves, so the quoter's connection is already open.
        Quoter.compile(":ok", 60.seconds)
        super.setUp()
    }

    fun testAnImplementationOfAnElixirBehaviour() {
        server("@behaviour GenServer")

        eachExpanderSetting(myFixture.testRootDisposable) { assertHandleCallIs("GenServer", "Elixir.GenServer", it) }
    }

    fun testAnImplementationOfAnErlangBehaviour() {
        server("@behaviour :gen_server")

        eachExpanderSetting(myFixture.testRootDisposable) { assertHandleCallIs(":gen_server", "gen_server", it) }
    }

    /** The walk follows a `use` only into source, so with the expander off it reads no behaviour. */
    fun testAnImplementationOfABehaviourAUseWrites() {
        server("use GenServer")

        eachExpanderSetting(myFixture.testRootDisposable) { if (it == "on") assertHandleCallIs("GenServer", "Elixir.GenServer", it) }
    }

    fun testAnImplementationOfALibrarysBehaviour() {
        BeamOnly.addTo(myFixture)
        caller(IMPLEMENTS_PERFORM)

        eachExpanderSetting(myFixture.testRootDisposable) { assertIs(it, "BeamOnly.Beh", "perform", 1, "Elixir.BeamOnly.Beh.beam.decompiled.ex: @callback perform(") }
    }

    /** At the decompiled text's own `@callback`, the same callback. */
    fun testTheDecompiledCallbackIsTheImplementationsTarget() {
        val library = BeamOnly.addTo(myFixture)
        caller(IMPLEMENTS_PERFORM)

        eachExpanderSetting(myFixture.testRootDisposable) { setting ->
            myFixture.caret(library.findChild("Elixir.BeamOnly.Beh.beam")!!, "@callback <caret>perform(")

            assertEquals("expander $setting", PERFORM_USAGES, usages())
            assertEquals("expander $setting", listOf("perform cannot be renamed: it is declared in compiled code"), refusals())
        }
    }

    fun testRenameOfAnImplementationNamesItsCallback() {
        server("@behaviour GenServer")

        assertHandleCallRefused("handle_call/3 cannot be renamed: it implements GenServer.handle_call/3, which is declared in a library")
    }

    fun testRenameOfAnImplementationNamesItsCallbackWhereItsSourceIsAttached() {
        attachSdkSources(module)
        server("@behaviour GenServer")

        assertHandleCallRefused("handle_call/3 cannot be renamed: it implements GenServer.handle_call/3, which is declared in a library")
    }

    fun testRenameOfAnImplementationOfAnErlangBehaviourNamesItsCallback() {
        server("@behaviour :gen_server")

        assertHandleCallRefused("handle_call/3 cannot be renamed: it implements :gen_server.handle_call/3, which is declared in a library")
    }

    fun testRenameFromTheSourcesCallbackSaysWhereItIsDeclared() {
        BeamOnly.addTo(myFixture, sources = true)
        caller(IMPLEMENTS_PERFORM)

        eachExpanderSetting(myFixture.testRootDisposable) { setting ->
            myFixture.caret(CALLER, "def <caret>perform(x)")
            val target = myFixture.gotoDeclarationTargetsAtCaret()!!.single()
            val source = read { target.destination!!.containingFile.virtualFile }
            myFixture.caret(source, "@callback <caret>perform(")

            assertEquals("expander $setting", listOf("perform cannot be renamed: it is declared outside the project, in a library or SDK"), refusals())
        }
    }

    /** `Supervisor` has a function `init/2` beside its callback `init/1`, and neither behaviour has an `init/3`. */
    fun testALinkWithoutAPrefixNamesACallbackWhereNoFunctionFits() {
        caller(
            """
            defmodule Caller do
              @doc "See `GenServer.init/1`, `Supervisor.init/1`, `Supervisor.init/2`, `Supervisor.init/3` and `GenServer.init/3`."
              def sees, do: 1
            end
            """.trimIndent()
        )

        eachExpanderSetting(myFixture.testRootDisposable) { setting ->
            myFixture.caret(CALLER, "def <caret>sees")
            val linked = Regex("psi_element://([^\"]+)").findAll(myFixture.quickDocumentationAtCaret(project).orEmpty()).map { it.groupValues[1] }.toList()

            assertEquals("expander $setting", listOf("GenServer.init/1", "Supervisor.init/1", "Supervisor.init/2"), linked)
            assertEquals(
                "expander $setting",
                listOf("@callback", "@callback", "def"),
                linked.map { link ->
                    val opened = myFixture.followedLinkAtCaret(project, "psi_element://$link").orEmpty()

                    Regex("(@callback|def) init\\(").find(opened.replace(Regex("<[^>]+>"), ""))?.groupValues?.get(1) ?: opened
                }
            )
        }
    }

    /** The decompiled text escapes a heredoc terminator that the doc holds, and the page doesn't show the escape. */
    fun testTheDocsOfACallbackThatHoldBothHeredocTerminatorsAreShownAsWritten() {
        val doc = elixirString("Before.\n\"\"\"\ncode\n\"\"\"\n'''\nmore\n'''\nAfter.")
        myFixture.addCompiledSource("defmodule Twin do\n  @doc $doc\n  @callback made(term) :: term\nend", sources = emptyList())
        caller("defmodule Caller do\n  @behaviour Twin\n\n  def made(x), do: x\nend")

        eachExpanderSetting(myFixture.testRootDisposable) { setting ->
            myFixture.caret(CALLER, "def <caret>made(x)")
            val documentation = myFixture.quickDocumentationAtCaret(project).orEmpty()

            assertTrue("expander $setting: $documentation", "After." in documentation)
            assertFalse("expander $setting: $documentation", "\\" in documentation)
        }
    }

    /** `handle_call/3`, from its head and from `defoverridable`'s key, is the callback of [behaviour], whose `.beam` is [beam]'s. */
    private fun assertHandleCallIs(behaviour: String, beam: String, setting: String) =
        assertIs(setting, behaviour, "handle_call", 3, "$beam.beam.decompiled.ex: @callback handle_call(", key = true)

    /** [name]`/`[arity], in [CALLER], is the callback of [behaviour], declared on the line that starts [declared]. */
    private fun assertIs(setting: String, behaviour: String, name: String, arity: Int, declared: String, key: Boolean = false) {
        val heads = listOfNotNull("def <caret>$name(", "defoverridable <caret>$name: $arity".takeIf { key })

        for (marked in heads) {
            myFixture.caret(CALLER, marked)
            val ctrlClick = (myFixture.gtduNavigationAtCaret() as? GtduNavigation.GotoDeclaration)?.targets.orEmpty().map { it.destinationLine() }
            val goTo = myFixture.gotoDeclarationTargetsAtCaret().orEmpty().map { it.destinationLine() }

            assertEquals(
                rows("expander" to setting, "at" to marked, "go to" to declared, "ctrl+click" to declared, "target" to "[Callback($behaviour.$name/$arity, macro=false)]"),
                rows(
                    "expander" to setting,
                    "at" to marked,
                    "go to" to goTo.joinToString { "${it.file}: ${it.text}".take(declared.length) },
                    "ctrl+click" to ctrlClick.joinToString { "${it.file}: ${it.text}".take(declared.length) },
                    "target" to myFixture.searchTargetsAtCaret(project).toString(),
                ),
            )
        }

        myFixture.caret(CALLER, heads.first())
        val usages = usages()
        for (line in listOf("def $name(", "def run, do: $name(")) assertTrue("Expected $line, got: $usages", usages.any { it.startsWith(line) })
        val documentation = myFixture.quickDocumentationAtCaret(project).orEmpty()
        assertCallbacksListed(documentation, linkedCallback("$behaviour.$name/$arity"))
        assertTrue("Expected the callback's head, got: $documentation", "@callback $name(" in documentation)
        assertFalse("Expected no hiding line, got: $documentation", "Not part of the public API" in documentation)
    }

    /** The text of each line Find Usages at the caret lists. */
    private fun usages(): List<String> =
        myFixture.usageViewUsagesAtCaret(project).map { (file, range) -> read { lineAt(file, range.startOffset).text } }.sorted()

    private fun assertHandleCallRefused(message: String) =
        eachExpanderSetting(myFixture.testRootDisposable) { setting ->
            for (marked in listOf("def <caret>handle_call(", "defoverridable <caret>handle_call: 3")) {
                myFixture.caret(CALLER, marked)

                assertEquals("expander $setting, $marked", listOf(message), refusals())
            }
        }

    /** Why each rename target at the caret, as the rename's pointer restores it, can't be renamed. */
    private fun refusals(): List<String?> =
        myFixture.renameTargetsAtCaret().map { target ->
            val restored = read { (target as ElixirRenameTarget).createPointer().dereference()!! }

            runCatching { myFixture.renameTarget(restored, "fresh") }.exceptionOrNull()?.message
        }

    private fun server(behaviour: String) {
        caller(
            """
            defmodule Caller do
              $behaviour

              def handle_call(request, from, state), do: {:reply, {request, from}, state}
              defoverridable handle_call: 3

              def run, do: handle_call(:a, :b, :c)
            end
            """
        )
    }

    private companion object {
        const val IMPLEMENTS_PERFORM =
            "defmodule Caller do\n  @behaviour BeamOnly.Beh\n\n  @impl true\n  def perform(x), do: x\n\n  def run, do: perform(1)\nend"
        val PERFORM_USAGES = listOf("def perform(x), do: x", "def run, do: perform(1)")
    }
}
