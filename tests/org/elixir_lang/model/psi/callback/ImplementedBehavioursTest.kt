package org.elixir_lang.model.psi.callback

import com.intellij.openapi.util.TextRange
import com.intellij.psi.PsiFile
import org.elixir_lang.code_insight.gotoDeclarationLinesAtCaret
import org.elixir_lang.code_insight.lineAt
import org.elixir_lang.code_insight.renameUsageRangesAtCaret
import org.elixir_lang.code_insight.searchTargetsAtCaret
import org.elixir_lang.code_insight.usageViewUsagesAtCaret
import org.elixir_lang.declaration.eachExpanderSetting
import org.elixir_lang.documentation.quickDocumentationAtCaret
import org.elixir_lang.expander.LegSdkFixtureTestCase
import org.elixir_lang.expander.attachSdkSources
import org.elixir_lang.model.psi.config.caret

/**
 * Which behaviours a definition implements the callbacks of, by where Go to Declaration from its head lands: with "Run
 * the expander" on, those of each module it is compiled into, as Elixir compiles it; off, those written around it.
 */
class ImplementedBehavioursTest : LegSdkFixtureTestCase() {
    /** `__using__` calls a function that returns the quote with the `@behaviour`. */
    fun testABehaviourAHelperOfUsingWrites() {
        caller(
            """
            defmodule Helped do
              $FIRST_GO

              defmacro __using__(_), do: Helped.behaviour_quote()

              def behaviour_quote, do: quote(do: @behaviour(Helped))
            end

            defmodule User do
              use Helped

              $GO
            end
            """
        )

        assertGoesTo(off = listOf(GO), on = listOf(FIRST_GO))
        assertUsages(FIRST_NAME, off = emptyList(), on = listOf(GO))
        assertDocuments(off = emptyList(), on = listOf("Helped.go/1"))
        assertRenames(off = listOf(GO), on = listOf(FIRST_GO, GO))
    }

    fun testTwoBehavioursInTheOrderWritten() {
        caller("$FIRST\n$SECOND\ndefmodule User do\n  @behaviour First\n  @behaviour Second\n\n  $GO\nend")

        assertGoesTo(off = listOf(FIRST_GO, SECOND_GO), on = listOf(FIRST_GO, SECOND_GO))
    }

    /** What the body would name after its raise isn't known, so the behaviours written are read. */
    fun testABodyThatRaisesAfterItsBehaviour() {
        caller("$FIRST\n$SECOND\ndefmodule User do\n  @behaviour First\n  $GO\n  raise \"stopped\"\n  @behaviour Second\nend")

        assertGoesTo(off = listOf(FIRST_GO, SECOND_GO), on = listOf(FIRST_GO, SECOND_GO))
    }

    /** A write to an attribute whose name isn't known may be to `@behaviour`. */
    fun testABehaviourThatIsNotKnown() {
        caller(
            "$FIRST\ndefmodule User do\n  @behaviour First\n" +
                "  Module.put_attribute(__MODULE__, String.to_atom(System.get_env(\"NAME\")), First)\n\n  $GO\nend"
        )

        assertGoesTo(off = listOf(FIRST_GO), on = listOf(FIRST_GO))
    }

    // A `defimpl`, whose protocol is reached as a protocol. `Proto` writes a `@callback`, which would be a second target
    // were the protocol read as a behaviour too.

    fun testADefimpl() {
        caller("$PROTOCOL\ndefimpl Proto, for: Atom do\n  $GO\nend")

        assertSearchTargets(PROTOCOL_TARGET)
    }

    fun testADefimplOfAnSdkProtocolWithItsSourceAttached() {
        attachSdkSources(module)
        caller("defimpl String.Chars, for: Tuple do\n  def to_string(x), do: x\nend")
        myFixture.caret(CALLER, "def <caret>to_string(x)")

        assertEach(off = SDK_PROTOCOL_TARGETS, on = SDK_PROTOCOL_TARGETS, ::searchTargets)
    }

    fun testADefimplKeepsABehaviourItNames() {
        caller("$FIRST\n$PROTOCOL\ndefimpl Proto, for: Atom do\n  @behaviour First\n\n  $GO\nend")

        assertSearchTargets("Callback(First.go/1, macro=false)", PROTOCOL_TARGET)
    }

    /** The lines Go to Declaration from the head of [GO] in the [CALLER] lands on. */
    private fun assertGoesTo(off: List<String>, on: List<String>) =
        assertEach(off, on) {
            myFixture.caret(CALLER, GO_HEAD)
            myFixture.gotoDeclarationLinesAtCaret()
        }

    /** The lines Find Usages at [marked] in the [CALLER] lists. */
    private fun assertUsages(marked: String, off: List<String>, on: List<String>) =
        assertEach(off, on) {
            myFixture.caret(CALLER, marked)
            usages()
        }

    /** The callbacks Quick Documentation at the head of [GO] in the [CALLER] links. */
    private fun assertDocuments(off: List<String>, on: List<String>) =
        assertEach(off, on) {
            myFixture.caret(CALLER, GO_HEAD)
            CALLBACK_LINK.findAll(myFixture.quickDocumentationAtCaret(project)!!).map { it.groupValues[1] }.distinct().toList()
        }

    /** The lines Rename at the head of [GO] in the [CALLER] changes. */
    private fun assertRenames(off: List<String>, on: List<String>) =
        assertEach(off, on) {
            myFixture.caret(CALLER, GO_HEAD)
            lines(myFixture.renameUsageRangesAtCaret().sortedBy { (_, range) -> range.startOffset })
        }

    /** What the head of [GO] in the [CALLER] is to Find Usages, whichever way the expander is set. */
    private fun assertSearchTargets(vararg targets: String) {
        myFixture.caret(CALLER, GO_HEAD)

        assertEach(off = targets.toList(), on = targets.toList(), ::searchTargets)
    }

    private fun searchTargets(): List<String> = myFixture.searchTargetsAtCaret(project).map { it.toString() }.sorted()

    private fun usages(): List<String> = lines(myFixture.usageViewUsagesAtCaret(project))

    private fun lines(ranges: List<Pair<PsiFile, TextRange>>): List<String> =
        ranges.map { (file, range) -> lineAt(file, range.startOffset).text }

    private fun assertEach(off: List<String>, on: List<String>, answer: () -> List<String>) {
        val answers = LinkedHashMap<String, List<String>>()
        eachExpanderSetting(myFixture.testRootDisposable) { setting -> answers[setting] = answer() }

        assertEquals(rows(mapOf("off" to off, "on" to on)), rows(answers))
    }

    private fun rows(answers: Map<String, List<String>>): String =
        answers.entries.joinToString("\n") { (setting, lines) -> "$setting: ${lines.joinToString(" | ")}" }

    private companion object {
        const val GO = "def go(x), do: x"
        const val GO_HEAD = "def <caret>go(x), do: x"
        const val FIRST_GO = "@callback go(first :: term) :: term"
        const val FIRST_NAME = "@callback <caret>go(first"
        const val SECOND_GO = "@callback go(second :: term) :: term"
        const val FIRST = "defmodule First do\n  $FIRST_GO\nend"
        const val SECOND = "defmodule Second do\n  $SECOND_GO\nend"
        const val PROTOCOL = "defprotocol Proto do\n  @callback go(proto :: term) :: term\n  def go(proto)\nend"
        const val PROTOCOL_TARGET = "ProtocolFunction(Proto.go/1, macro=false)"
        val CALLBACK_LINK = Regex("\"psi_element://c:([^\"]+)\"")
        val SDK_PROTOCOL_TARGETS = listOf("ProtocolFunction(String.Chars.to_string/1, macro=false)")
    }
}
