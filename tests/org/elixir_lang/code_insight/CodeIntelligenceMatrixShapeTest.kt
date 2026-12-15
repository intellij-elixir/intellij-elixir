package org.elixir_lang.code_insight

import com.intellij.codeInsight.lookup.LookupElementPresentation
import com.intellij.openapi.vfs.LocalFileSystem
import org.elixir_lang.beam.BeamLibraryFixture
import org.elixir_lang.code_insight.completion.shownLookupStrings
import org.elixir_lang.code_insight.completion.shownLookupStringsOnce
import org.elixir_lang.expander.LegSdkFixtureTestCase
import org.elixir_lang.model.psi.config.caret
import java.io.File

/**
 * Single shapes the matrix's axes do not spell, each a cell per side of the run: what completion offers where a
 * `quote`, a sigil or a body that writes its own definitions is, as Elixir has it. In a `quote` and at a sigil, no name is
 * offered twice.
 */
class CodeIntelligenceMatrixShapeTest : LegSdkFixtureTestCase() {
    fun testCompletionInAQuoteOffersWhatItsOwnImportBringsIn() =
        assertImported(inProvider("import Lib, only: [trim_it: 1]\n      def run(x), do: tri<caret>(x)"))

    fun testCompletionInAQuoteOffersWhatTheModuleItIsInjectedIntoImports() =
        assertImported(inProvider("def run(x), do: tri<caret>(x)", user = "import Lib, only: [trim_it: 1]\n  "))

    fun testCompletionInAQuoteOffersWhatIsImportedWhereItIsWritten() =
        assertImported(inProvider("def run(x), do: tri<caret>(x)", provider = "import Lib, only: [trim_it: 1]\n    "))

    fun testCompletionInAQuoteOffersThroughItsOwnAlias() =
        assertOffered(inProvider("alias Lib, as: L\n      def run(x), do: L.tri<caret>(x)"), "trim_it", "trim_too")

    fun testCompletionInAQuoteOffersWhatTheQuoteDefines() =
        assertOffered(inProvider("def helper(value), do: value\n      def run, do: hel<caret>"), "helper")

    fun testCompletionInsertsTheParameterOfAFunctionTheSameQuoteDefines() {
        configure(inProvider("def helper(value), do: value\n      def run, do: hel<caret>"))
        val offered = myFixture.completeBasic()
        if (offered != null) {
            myFixture.lookup.currentItem = offered.single { it.lookupString == "helper" }
            myFixture.finishLookup('\n')
        }

        val text = myFixture.editor.document.text
        assertTrue(text, "def run, do: helper(value)" in text)
    }

    fun testCompletionInAQuoteOffersEveryNameAfterADotOnItsOwnAlias() =
        assertAmong(inProvider("alias Lib, as: L\n      def run(x), do: L.<caret>(x)"), "trim_it", "trim_too")

    fun testCompletionInAQuoteOffersAnInlinedFunctionThroughItsOwnAlias() =
        assertAmong(inProvider("alias List, as: L\n      def run(xs), do: L.to_<caret>tuple(xs)"), "to_tuple")

    fun testCompletionInAQuoteOffersEachFunctionOfAnImportedException() = assertAmong(
        "defmodule Failure do\n  defexception [:message]\nend\n\n" +
            inProvider("import Failure, only: [exception: 1, message: 1]\n      def run(x), do: e<caret>(x)"),
        "exception", "message",
    )

    fun testCompletionInAQuoteOffersEachFunctionOfItsOwnException() =
        assertAmong(inProvider("defexception [:message]\n      def run(x), do: e<caret>(x)"), "exception", "message")

    fun testCompletionInAQuoteOffersAfterADotRightBeforeEnd() = assertAmong(
        inProvider("alias Lib, as: L\n      def run(x) do\n        L.<caret>\n      end"),
        "trim_it", "trim_too",
    )

    fun testCompletionOffersANameWrittenWithAnotherSpellingAfterADot() =
        assertOffered("defmodule Q do\n  def μb, do: :ok\nend\ndefmodule A do\n  def run, do: Q.µb<caret>\nend\n", "μb")

    fun testCompletionOffersASigilOfTwoClausesOnce() = assertOffered(
        "defmodule S do\n  def sigil_z(s, []), do: s\n  def sigil_z(s, _), do: s\n  def run, do: ~<caret>\nend\n",
        "z",
    )

    fun testCompletionOffersWhatABodyReadFromItsDirectoryWrites() {
        names()
        assertWritten("String.split(File.read!(Path.join(__DIR__, \"names.txt\")))", "alp", "alpha_one")
    }

    fun testCompletionOffersWhatABodyReadFromTheProjectWrites() {
        names()
        mix()
        assertWritten("String.split(File.read!(\"lib/names.txt\"))", "alp", "alpha_one")
    }

    fun testCompletionOffersWhatABodyWritesFromItsOwnFileName() =
        assertWritten("[Path.basename(__ENV__.file, \".ex\") <> \"_one\"]", "gen_", "gen_one")

    fun testCompletionOffersWhatABodyWritesFromTheConfig() {
        myFixture.addFileToProject("config/config.exs", "import Config\n\nconfig :app, names: [\"alpha_one\"]\n")
        mix()
        assertWritten("Application.compile_env(:app, :names, [])", "alp", "alpha_one")
    }

    fun testCompletionInAQuoteOffersAfterADotInACaptureWithAnArity() = assertAmong(
        inProvider("alias Lib, as: L\n      def run, do: &L.tri<caret>/1"),
        "trim_it", "trim_too",
    )

    fun testCompletionInAQuoteOffersAfterADotInACaptureCallingItsArgument() = assertAmong(
        inProvider("alias Lib, as: L\n      def run, do: &L.tri<caret>(&1)"),
        "trim_it", "trim_too",
    )

    fun testCompletionPastAStopLeavesOutModuleInfo() =
        assertLeftOut("defmodule M do\n  x = undefined\n\n  def f, do: module_<caret>\nend\n", "module_info")

    fun testCompletionThroughACompiledImportLeavesOutModuleInfo() =
        assertLeftOut("defmodule M do\n  import :queue\n\n  def f, do: module_<caret>\nend\n", "module_info")

    fun testCompletionPastAStopOffersALocalNameOfAnotherSpelling() = assertOffered(
        "defmodule A do\n  x = undefined\n\n  def \u03bcb, do: :ok\n  def run, do: \u00b5<caret>\nend\n",
        "\u03bcb",
    )

    /** `Provider`, whose `__using__` quotes [quoted], used by `User`, beside `Lib`'s `trim_it/1` and `trim_too/1`. */
    fun testCompletionShowsAndInsertsEachArityOfACompiledFunctionWhoseLaterClauseDeclaresTheDefault() {
        val ebin = File("testData/org/elixir_lang/code_insight/completion/contributor/call_definition_clause/beam_function/later_default/ebin")
        val root = LocalFileSystem.getInstance().refreshAndFindFileByIoFile(ebin.absoluteFile)!!
        BeamLibraryFixture.addLibrary(project, myFixture.module, "later_default-$name", listOf(root))
        configure("defmodule Usage do\n  def run, do: Walker.wa<caret>\nend\n")
        val walks = myFixture.completeBasic().filter { it.lookupString == "walk" }
        val tails = walks.map { item -> LookupElementPresentation().also(item::renderElement).tailText }

        assertSameElements(tails, "(list)", "(list, acc)")

        myFixture.lookup.currentItem = walks[tails.indexOf("(list)")]
        myFixture.finishLookup('\n')

        val text = myFixture.editor.document.text
        assertTrue(text, "Walker.walk(list)\n" in text)
    }

    private fun inProvider(quoted: String, provider: String = "", user: String = ""): String =
        "defmodule Lib do\n  def trim_it(x), do: x\n  def trim_too(x), do: x\nend\n\n" +
            "defmodule Provider do\n  defmacro __using__(_) do\n    ${provider}quote do\n      $quoted\n    end\n  end\nend\n\n" +
            "defmodule User do\n  ${user}use Provider\nend\n"

    private fun configure(text: String) {
        myFixture.configureByText("shape.ex", text)
    }

    private fun assertImported(text: String) {
        configure(text)
        val offered = myFixture.shownLookupStringsOnce()

        assertContainsElements(offered, "trim_it")
        assertDoesntContain(offered, "trim_too")
    }

    private fun assertOffered(text: String, vararg names: String) {
        configure(text)
        assertContainsElements(myFixture.shownLookupStringsOnce(), *names)
    }

    private fun assertLeftOut(text: String, name: String) {
        configure(text)
        val offered = myFixture.completeBasic()?.map { it.lookupString }
        // A single match is inserted without a lookup.
        if (offered != null) assertDoesntContain(offered, name)
        else assertFalse(myFixture.editor.document.text, name in myFixture.editor.document.text)
    }

    /** As [assertOffered], where a `Kernel` name of two arities is offered twice. */
    private fun assertAmong(text: String, vararg names: String) {
        configure(text)
        assertContainsElements(myFixture.shownLookupStrings(), *names)
    }

    private fun names() {
        myFixture.addFileToProject("lib/names.txt", "alpha_one beta_two\n")
    }

    private fun mix() {
        addTemplate("lib/unused.eex", "")
    }

    /** `Gen`, defining a function for each name [names] evaluates to, asked for [name] at [typed] in its own file. */
    private fun assertWritten(names: String, typed: String, name: String) {
        caller(
            "defmodule Gen do\n  for name <- $names do\n    def unquote(String.to_atom(name))(), do: :ok\n  end\n\n" +
                "  def go, do: $typed\nend",
            "lib/gen.ex",
        )
        myFixture.caret("lib/gen.ex", "do: $typed<caret>")

        // A `Kernel` name of two arities is also offered at a prefix, and twice.
        assertContainsElements(myFixture.shownLookupStrings(), name)
    }
}
