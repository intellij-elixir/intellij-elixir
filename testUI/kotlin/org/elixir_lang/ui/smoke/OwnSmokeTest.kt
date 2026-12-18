package org.elixir_lang.ui.smoke

import org.elixir_lang.ui.code_intelligence.Answer
import org.elixir_lang.ui.code_intelligence.FeatureProbes
import org.elixir_lang.ui.code_intelligence.SmokeRow
import org.elixir_lang.ui.code_intelligence.Subject
import org.elixir_lang.ui.code_intelligence.addSdks
import org.elixir_lang.ui.code_intelligence.check
import org.elixir_lang.ui.code_intelligence.openSubject
import org.elixir_lang.ui.code_intelligence.verdict
import org.elixir_lang.ui.framework.core.IdeTestContext
import org.elixir_lang.ui.framework.core.NoScreen
import org.elixir_lang.ui.sdk_choice.stubMise
import org.elixir_lang.ui.sdk_choice.stubbedPath
import org.elixir_lang.ui.sdk_settings.Homes
import org.elixir_lang.ui.sdk_settings.Rows
import org.elixir_lang.ui.sdk_settings.launchIdea
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.condition.EnabledOnOs
import org.junit.jupiter.api.condition.OS
import java.nio.file.Path
import kotlin.io.path.deleteIfExists
import kotlin.io.path.isDirectory
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.name
import kotlin.io.path.writeText
import kotlin.time.Duration.Companion.minutes

/**
 * The editor's features on a copy of the generated subject, each reached the user's way and judged by [verdict]. Every
 * row runs; the test then fails naming each that failed.
 *
 * The copy keeps the subject's `_build` and `deps`, which the `.beam` and Go to Related rows read, and the rows' writes
 * stay out of the subject [org.elixir_lang.ui.code_intelligence.CodeIntelligenceTest] opens. A `mise` stub answering no
 * pins is first on the IDE's PATH; it is a shell script, so the test runs on Linux.
 */
class OwnSmokeTest {
    @Test
    @EnabledOnOs(OS.LINUX)
    fun `each editor feature answers as the user should see it`() {
        val rows = Rows()
        IdeTestContext.installHexInPrivateHome()
        launchIdea("OwnSmokeTest", { withEnv("PATH", stubbedPath()) }) {
            val beams = erlangBeams(Subject.root)
            val own = Homes.copy(Subject.root, NoScreen.projects.resolve("own"))
            // Mix names each beam it compiles from Erlang source by its absolute path, in the subject, so a recompile in
            // the copy would delete the subject's.
            own.libs().forEach { it.resolve(".mix/compile.erlang").deleteIfExists() }
            stubMise(own, "echo '{}'", emptyList())
            own.resolve(FORMAT_ME).writeText(UNFORMATTED)
            val elixir = addSdks()
            openSubject(own)
            val probes = FeatureProbes(this)
            smokeRows(elixir).forEach { row -> rows.check(row.name, verdict(row.answer, row.known, probes.(row.gesture)())) }
            val missing = beams - erlangBeams(Subject.root)
            rows.check(SUBJECT_BEAMS, "the subject still has its beams compiled from Erlang source, missing $missing", missing.isEmpty())
        }
        rows.assertAllHeld()
    }

    private companion object {
        const val SUBJECT_BEAMS = "the subject's Erlang beams"

        const val WORDS = "lib/own/text/words.ex"
        const val MEASURE = "lib/own/text/measure.ex"
        const val CATALOG = "lib/own/catalog.ex"
        const val WORDS_BEAM = "_build/dev/lib/own/ebin/Elixir.Own.Text.Words.beam"
        const val LIVE_VIEW = "deps/phoenix_live_view/lib/phoenix_live_view.ex"
        const val ITEM_INDEX = "lib/own_web/live/item_live/index.ex"
        const val FORMAT_ME = "lib/own/text/format_me.ex"

        /** What the Reformat row formats, and `mix format`'s output for it. */
        const val UNFORMATTED = "defmodule Own.Text.FormatMe do\ndef  shout( text ),do: String.upcase( text )\nend\n"
        const val FORMATTED = "defmodule Own.Text.FormatMe do\n  def shout(text), do: String.upcase(text)\nend\n"

        /** A cold Dialyzer run builds its PLTs first. */
        val DIALYZER = 10.minutes

        /** The `defimpl`'s `size`, whose line carries the module attribute and parameter name hints. */
        const val SIZE = "def size(text), do: {"

        /** The line before the empty line in `Own.Text.Report` the typing rows write on. */
        const val EMPTY_LINE = "# TODO: name the unit.\n"

        const val REFRESHED_TITLE = "Elixir SDK paths refreshed"
        const val REFRESHED = "$REFRESHED_TITLE: Successfully refreshed 1 Elixir SDK and 1 Erlang SDK."

        /** Each compiled application under the project's `_build`. */
        fun Path.libs(): List<Path> = resolve("_build").listDirectoryEntries().flatMap { it.resolve("lib").listDirectoryEntries() }

        /** [project]'s beams compiled from Erlang source. A dependency Mix doesn't compile has no `ebin`. */
        fun erlangBeams(project: Path): Set<Path> =
            project.libs().map { it.resolve("ebin") }.filter { it.isDirectory() }.flatMap { it.listDirectoryEntries("*.beam") }
                .filterNot { it.name.startsWith("Elixir.") }.toSet()

        /** The rows, on the project's Elixir SDK, named [elixir]. */
        fun smokeRows(elixir: String) = listOf(
            SmokeRow("structure popup", Answer.Includes("defmodule Own.Text.Words", "words/1", "count/1", "count/2")) { structurePopup(WORDS) },
            SmokeRow(
                "structure tool window",
                Answer.Includes(
                    "defmodule Own.Text.Words lib/own/text/words.ex",
                    "words/1 lib/own/text/words.ex defmodule Own.Text.Words",
                    "count/2 lib/own/text/words.ex defmodule Own.Text.Words",
                ),
            ) { structureToolWindow(WORDS) },
            SmokeRow("open a .beam", Answer.Includes("defmodule Own.Text.Words do", "def words(text) do")) { openedFromProjectView(WORDS_BEAM) },
            SmokeRow(
                ".beam structure",
                Answer.Includes(
                    "defmodule Own.Text.Words $WORDS_BEAM.decompiled.ex",
                    "words/1 $WORDS_BEAM.decompiled.ex defmodule Own.Text.Words",
                    "count/2 $WORDS_BEAM.decompiled.ex defmodule Own.Text.Words",
                ),
            ) { structureOfShowing(WORDS_BEAM) },
            SmokeRow("Go to Class", Answer.Is("lib/own/text/words.ex: defmodule Own.Text.Words do")) {
                goToByName(MEASURE, "GotoClass", "Words")
            },
            SmokeRow("Go to Symbol", Answer.Is("lib/own/text/summary.ex: def summary(text) do")) {
                goToByName(MEASURE, "GotoSymbol", "summary")
            },
            SmokeRow("Go to Super", Answer.Is("lib/own/text/measure.ex: def size(text)")) {
                navigation(MEASURE, "def size(text), do:", "def ".length, "GotoSuperMethod")
            },
            SmokeRow(
                "Go to Implementation",
                Answer.Is("chooser:  Choose Implementation of size (2 found)own)List (def size(list)own)BitString (def size(text)"),
            ) {
                navigation(MEASURE, "def size(text)\n", "def ".length, "GotoImplementation")
            },
            SmokeRow("Go to Related", Answer.Is("_build/dev/lib/phoenix_live_view/ebin/Elixir.Phoenix.LiveView.beam: def connected?(%Phoenix.LiveView.Socket{transport_pid: transport_pid}) do")) {
                chosen(LIVE_VIEW, "def connected?(", "def ".length, "GotoRelated")
            },
            SmokeRow("Go to Test", Answer.Is("test/own/catalog_test.exs: defmodule Own.CatalogTest do")) {
                navigation(CATALOG, "defmodule Own.Catalog do", "defmodule ".length, "GotoTest")
            },
            SmokeRow(
                "protocol marker",
                Answer.Is(
                    "chooser:  Choose Implementation of defprotocol (2 found)" +
                        "ownOwn.Text.Measure.BitString (lib/own/text/measure.ex)ownOwn.Text.Measure.List (lib/own/text/measure.ex)",
                ),
            ) {
                gutterClicked(MEASURE, "defprotocol Own.Text.Measure do")
            },
            SmokeRow("protocol marker, first taken", Answer.Is("lib/own/text/measure.ex: defimpl Own.Text.Measure, for: BitString do")) {
                gutterClicked(MEASURE, "defprotocol Own.Text.Measure do", firstTaken = true)
            },
            SmokeRow(
                "protocol function marker",
                Answer.Is("chooser:  Choose Implementation of size(text).def (2 found)owndef size(list) (List)owndef size(text) (BitString)"),
            ) {
                gutterClicked(MEASURE, "def size(text)\n")
            },
            SmokeRow("implementation marker", Answer.Is("lib/own/text/measure.ex: defprotocol Own.Text.Measure do")) {
                gutterClicked(MEASURE, "defimpl Own.Text.Measure, for: BitString do")
            },
            SmokeRow("folding", Answer.Includes("\"...\"", "do: ...")) { collapsed(CATALOG, "CollapseAllRegions") },
            SmokeRow("module attribute hint", Answer.Includes(":words", "Own.Text.Measure")) { hints(MEASURE, SIZE) },
            SmokeRow("parameter name hint", Answer.Includes("factor:")) { hints(MEASURE, SIZE) },
            SmokeRow("hint click", Answer.Is("lib/own/text/measure.ex: defprotocol Own.Text.Measure do")) {
                hintClicked(MEASURE, SIZE, "Own.Text.Measure")
            },
            SmokeRow("breadcrumbs", Answer.Is("Own.Text.Words › count/1..2")) { breadcrumbs(WORDS, "max(length(", 0) },
            SmokeRow("@doc injection", Answer.Is("ElixirDocumentationMarkdown")) {
                languageAt(CATALOG, "Returns the list of items.", "Returns".length)
            },
            SmokeRow("commenter", Answer.Is("#    Logger.debug(\"splitting\")")) {
                lineAfter(WORDS, "Logger.debug(\"splitting\")", 0, "CommentByLineComment")
            },
            SmokeRow("brace matcher", Answer.Is("lib/own/text/words.ex:9: end")) {
                caretMovedBy(WORDS, "def words(text) do", "def words(text) ".length, "EditorMatchBrace")
            },
            SmokeRow("quote handler", Answer.Is("\"<caret>\"")) { typedLine(MEASURE, EMPTY_LINE, "\"") },
            SmokeRow("quick fix", Answer.Is("foo<caret>(1, 2)")) {
                quickFixed(MEASURE, EMPTY_LINE, "foo (1, 2)", "Remove space between function name and parentheses")
            },
            SmokeRow("live template", Answer.Is("def smoke do\n\nend")) { liveTemplate(MEASURE, EMPTY_LINE, "def", "smoke") },
            SmokeRow("New > Elixir File", Answer.Is("lib/own/text/smoke.ex: defmodule Own.Text.Smoke do")) {
                newFile("lib", "New Elixir Module", "Own.Text.Smoke")
            },
            SmokeRow("method separators", Answer.Is("@doc \"The words of `text`.\"\n@doc \"How many words `text` has.\"")) {
                methodSeparators(listOf("Editor", "General", "Appearance"), "Show method separators", WORDS)
            },
            SmokeRow("current module hint", Answer.Includes("Own.Text.Report")) {
                tickedHints(listOf("Values", "Elixir", "Current module"), MEASURE, "IO.inspect({__MODULE__")
            },
            SmokeRow("HEEx component", Answer.Is("lib/own_web/components/core_components.ex: def header(assigns) do")) {
                tickedNavigation(
                    listOf("Languages & Frameworks", "Elixir", "Experimental Settings"),
                    "Enable ~H Sigil HEEx language injection",
                    ITEM_INDEX,
                    "<.header>",
                    "<.".length,
                )
            },
            SmokeRow("Code Folding page", Answer.Is("...")) {
                collapsedOnReopening(
                    listOf("Editor", "General", "Code Folding"),
                    "Elixir Module directive (`alias`, `import`, `require` or `use`) groups",
                    MEASURE,
                )
            },
            SmokeRow("mix format", Answer.Is(FORMATTED)) { reformatted(FORMAT_ME) },
            SmokeRow(
                "Credo",
                Answer.Includes(
                    "measure.ex  3 warnings / There should be no calls to `IO.inspect/1`.",
                    "measure.ex  3 warnings / Found a TODO tag in a comment: # TODO: name the unit.",
                ),
            ) {
                inspected(MEASURE, "Credo", RUN)
            },
            SmokeRow(
                "Dialyzer",
                Answer.Includes(
                    "measure.ex  1 error / 12:1: The @spec for the function does not match the success typing of the function.  Function: Own.Text.Measure.BitString.size/1  Success typing: (binary()) :: {:words, non_neg_integer(), Own.Text.Measure}  But the spec is: (String.t()) :: integer()",
                ),
            ) {
                inspected(MEASURE, "Dialyzer based inspections (Elixir)", DIALYZER)
            },
            SmokeRow("Credo page", Answer.Is("+sbwt none")) {
                fieldReopened(listOf("Languages & Frameworks", "Elixir", "Credo"), "erl arguments:", "+sbwt none")
            },
            SmokeRow("Dialyzer page", Answer.Is("+sbwt none")) {
                fieldReopened(listOf("Languages & Frameworks", "Elixir", "Dialyzer"), "erl arguments", "+sbwt none")
            },
            SmokeRow("Code Style page", Answer.Is("unticked")) {
                optionReopened(listOf("Editor", "Code Style", "Elixir"), "mix format", listOf("General", "Format files with `mix format`"))
            },
            SmokeRow("Experimental Settings page", Answer.Is(elixir)) { sdkWidgetShown(MEASURE) },
            SmokeRow("Tool Managers page", Answer.Is("mise selected")) { miseChosen() },
            SmokeRow("Elixir Compiler page", Answer.Is("unticked")) {
                boxReopened(listOf("Build, Execution, Deployment", "Compiler", "Elixir Compiler"), "Attach docs")
            },
            SmokeRow("Choose Elixir SDK", Answer.Is(elixir)) { sdkChosen("own", elixir) },
            SmokeRow("Refresh Active Elixir SDK", Answer.Is(REFRESHED)) {
                toolsElixirNoticed("Refresh Active Elixir SDK", REFRESHED_TITLE)
            },
            SmokeRow("Refresh All Elixir SDKs", Answer.Is(REFRESHED)) { toolsElixirNoticed("Refresh All Elixir SDKs", REFRESHED_TITLE) },
            SmokeRow("Install Mix Deps", Answer.Is("Mix deps installed (own): Successfully installed hex, rebar, fetched deps, and compiled")) {
                depsInstalledFromMenu("Mix deps installed (own)")
            },
            SmokeRow(
                "Sync Dependency Libraries",
                Answer.Is("Syncing Elixir dependency libraries: Rescanning every content root's deps and _build\nphoenix listed"),
            ) { librarySynced("phoenix [.]", "phoenix") },
            SmokeRow("Reconfigure Elixir Module Setup", Answer.Is("Elixir Module setup: All modules are configured correctly.")) {
                toolsElixirNoticed("Reconfigure Elixir Module Setup", "Elixir Module setup")
            },
            SmokeRow("Configure Elixir SDKs", Answer.Is("Platform Settings SDKs")) { foundAction(MEASURE, "Configure Elixir SDKs") },
            // Last: the rows before it need the SDKs it deletes.
            SmokeRow(
                "Delete All Elixir/Erlang SDKs",
                Answer.Is(
                    "Elixir SDKs removed successfully: Successfully removed 2 SDKs (1 Elixir, 1 Erlang) from the IDE.\n" +
                        "Choose Elixir SDK... own's Elixir SDK '$elixir' doesn't exist.",
                ),
            ) {
                sdksDeleted("Elixir SDKs removed successfully", MEASURE)
            },
        )
    }
}
