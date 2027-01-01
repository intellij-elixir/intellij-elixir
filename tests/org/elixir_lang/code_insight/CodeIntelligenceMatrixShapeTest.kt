package org.elixir_lang.code_insight

import com.intellij.codeInsight.lookup.LookupElement
import com.intellij.codeInsight.lookup.LookupElementPresentation
import com.intellij.codeInsight.lookup.LookupElementRenderer
import com.intellij.openapi.vfs.LocalFileSystem
import org.elixir_lang.beam.BeamLibraryFixture
import org.elixir_lang.code_insight.completion.shownLookup
import org.elixir_lang.code_insight.completion.shownLookupStrings
import org.elixir_lang.code_insight.completion.shownLookupStringsOnce
import org.elixir_lang.documentation.quickDocumentationAtCaret
import org.elixir_lang.expander.LegSdkFixtureTestCase
import org.elixir_lang.model.psi.config.caret
import com.intellij.ide.impl.HeadlessDataManager
import com.intellij.lang.injection.InjectedLanguageManager
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.util.Disposer
import org.elixir_lang.injection.ElixirSigilInjector
import org.elixir_lang.settings.ElixirExperimentalSettings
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
        val tails = walks.map { item -> shownTail(item) }

        assertSameElements(tails, "(list)", "(list, acc)")

        myFixture.lookup.currentItem = walks[tails.indexOf("(list)")]
        myFixture.finishLookup('\n')

        val text = myFixture.editor.document.text
        assertTrue(text, "Walker.walk(list)\n" in text)
    }

    fun testCompletionInsertsTheParametersOfACompiledFunctionImportedAtOneArity() {
        addWalker()
        configure("defmodule Usage do\n  import Walker, only: [walk: 1]\n\n  def run, do: wal<caret>\nend\n")
        val offered = myFixture.completeBasic()
        if (offered != null) {
            myFixture.lookup.currentItem = offered.first { it.lookupString == "walk" }
            myFixture.finishLookup('\n')
        }

        val text = myFixture.editor.document.text
        assertTrue(text, "def run, do: walk(list)\n" in text)
    }

    fun testCompletionInsertsTheParametersOfASourceFunctionImportedAtOneArity() {
        configure(
            "defmodule Walks do\n  def walk([x | xs], acc), do: walk(xs, [x | acc])\n  def walk([], acc \\\\ []), do: acc\nend\n\n" +
                "defmodule Usage do\n  import Walks, only: [walk: 1]\n\n  def run, do: wal<caret>\nend\n",
        )
        val offered = myFixture.completeBasic()
        if (offered != null) {
            myFixture.lookup.currentItem = offered.first { it.lookupString == "walk" }
            myFixture.finishLookup('\n')
        }

        val text = myFixture.editor.document.text
        assertTrue(text, "def run, do: walk(list)\n" in text)
    }

    fun testCompletionShowsTheMessageAnExceptionsExceptionTakes() = assertTail(
        "defmodule E do\n  defexception [:message]\nend\n\ndefmodule Caller do\n  def run, do: E.excep<caret>\nend\n",
        "exception", "(msg)",
    )

    fun testCompletionShowsTheExceptionAnExceptionsMessageTakes() = assertTail(
        "defmodule E do\n  defexception [:message]\nend\n\ndefmodule Caller do\n  def run, do: E.messa<caret>\nend\n",
        "message", "(exception)",
    )

    fun testCompletionShowsTheArgumentsAnEExFunctionIsGiven() = assertTail(
        "defmodule Templates do\n  require EEx\n  EEx.function_from_string(:def, :sample, \"<%= a %><%= b %>\", [:a, :b])\n\n" +
            "  def run, do: sampl<caret>\nend\n",
        "sample", "(a, b)",
    )

    fun testCompletionShowsAssignsForAnEmbeddedTemplate() = assertTail(
        "defmodule Embedded do\n  require Mix.Generator\n\n  Mix.Generator.embed_template(:log, \"Log\")\n\n" +
            "  def run, do: log_templ<caret>\nend\n",
        "log_template", "(assigns)",
    )

    fun testCompletionShowsNoParametersForAnEmbeddedText() = assertTail(
        "defmodule Embedded do\n  require Mix.Generator\n\n  Mix.Generator.embed_text(:error, \"Error\")\n\n" +
            "  def run, do: error_te<caret>\nend\n",
        "error_text", "()",
    )

    fun testCompletionInsertsTheParametersOfAPlacedFunctionWhoseLaterClauseDeclaresTheDefault() {
        configure(PLACED_HELLO)
        val offered = myFixture.completeBasic()
        if (offered != null) {
            myFixture.lookup.currentItem = offered.first { it.lookupString == "hello" }
            myFixture.finishLookup('\n')
        }

        val text = myFixture.editor.document.text
        assertTrue(text, "def run, do: hello(a)\n" in text)
    }

    fun testCompletionOffersAPlacedFunctionOfTwoClausesOnce() {
        configure(PLACED_HELLO)

        assertEquals(1, myFixture.shownLookup().items.count { it.lookupString == "hello" })
    }

    fun testCompletionInsertsTheParametersOfAFunctionOfARelativelyNamedModuleAQuoteWrites() = assertWriterInserts(RELATIVE_MODULE)

    fun testCompletionInsertsTheParametersOfAFunctionOfAnImplementationAQuoteWrites() = assertWriterInserts(IMPLEMENTATION, PROTO)

    fun testCompletionInsertsTheParametersOfAFunctionOfAnImplementationOfAMissingProtocolAQuoteWrites() = assertWriterInserts(IMPLEMENTATION)

    fun testCompletionInsertsTheParametersOfAFunctionOfAProtocolAQuoteWrites() = assertWriterInserts(PROTOCOL)

    fun testQuickDocumentationNamesTheParametersOfAFunctionOfARelativelyNamedModuleAQuoteWrites() = assertWriterDocumented(RELATIVE_MODULE)

    fun testQuickDocumentationNamesTheParametersOfAFunctionOfAnImplementationAQuoteWrites() = assertWriterDocumented(IMPLEMENTATION, PROTO)

    fun testQuickDocumentationNamesTheParametersOfAFunctionOfAnImplementationOfAMissingProtocolAQuoteWrites() = assertWriterDocumented(IMPLEMENTATION)

    fun testQuickDocumentationNamesTheParametersOfAFunctionOfAProtocolAQuoteWrites() = assertWriterDocumented(PROTOCOL)

    private fun writer(quoted: String, beforeWriter: String = "") =
        beforeWriter + "defmodule Writer do\n  defmacro write() do\n    quote do\n      $quoted\n    end\n  end\nend\n\n" +
            "defmodule Writes do\n  require Writer\n  Writer.write()\nend\n"

    private fun assertWriterInserts(quoted: String, beforeWriter: String = "") {
        configure(writer(quoted.replace("<call>", "__MODULE__.own_sn<caret>"), beforeWriter))
        val offered = myFixture.completeBasic()
        if (offered != null) {
            myFixture.lookup.currentItem = offered.first { it.lookupString == "own_snoc" }
            myFixture.finishLookup('\n')
        }

        val text = myFixture.editor.document.text
        assertTrue(text, "own_snoc(q, x)" in text.substringAfter("__MODULE__."))
    }

    private fun assertWriterDocumented(quoted: String, beforeWriter: String = "") {
        configure(writer(quoted.replace("<call>", "__MODULE__.own_<caret>snoc(1, 2)"), beforeWriter))
        val html = myFixture.quickDocumentationAtCaret(project)?.replace('\n', ' ')

        assertNotNull("Quick Documentation showed nothing", html)
        assertTrue(html, "own_snoc" in html!! && "q, x" in html)
    }

    private companion object {
        val ITEM = HeexName("item", "for={")
        val TITLE = HeexName("title", "    ")
        val FMT = HeexName("fmt", "def ")

        private val MARKUP = "<h1>{title}</h1>\n<li :for={item <- @items}>{fmt(item)}</li>\n"

        val SIGIL = mapOf(
            "lib/page.ex" to "defmodule Page do\n  use Phoenix.Component\n\n  def render(assigns) do\n" +
                "    title = \"t\"\n\n    ~H\"\"\"\n" + MARKUP.prependIndent("    ") + "\"\"\"\n  end\n\n  def fmt(x), do: x\nend\n",
        )

        val TEMPLATE = mapOf(
            "lib/page.ex" to "defmodule Page do\n  use Phoenix.Component\n\n  embed_templates \"page/*\"\n\n  def fmt(x), do: x\nend\n",
            "lib/page/index.html.heex" to "<li :for={item <- @items}>{fmt(item)}</li>\n",
        )

        const val PROTO = "defprotocol Proto do\n  def own_snoc(q, x)\n  def own_snox(q)\nend\n\n"
        const val RELATIVE_MODULE = "defmodule Written do\n        def own_snoc(q, x), do: {q, x}\n        def own_snox(q), do: q\n        def at_self(a, b), do: <call>\n      end"
        const val IMPLEMENTATION = "defimpl Elixir.Proto, for: Elixir.Written do\n        def own_snoc(q, x), do: {q, x}\n        def own_snox(q), do: q\n        def at_self(a, b), do: <call>\n      end"
        const val PROTOCOL = "defprotocol Elixir.Proto do\n        def own_snoc(q, x)\n        def own_snox(q)\n        @self <call>\n      end"
        const val PLACED_HELLO = "defmodule Fragment do\n  for name <- [:hello] do\n" +
            "    def unquote(name)(a, b) when is_nil(a), do: b\n    def unquote(name)(a, b \\\\ 1), do: {a, b}\n  end\nend\n\n" +
            "defmodule Usage do\n  import Fragment, only: [hello: 1]\n\n  def run, do: hel<caret>\nend\n"
    }

    private fun addWalker() {
        val ebin = File("testData/org/elixir_lang/code_insight/completion/contributor/call_definition_clause/beam_function/later_default/ebin")
        val root = LocalFileSystem.getInstance().refreshAndFindFileByIoFile(ebin.absoluteFile)!!
        BeamLibraryFixture.addLibrary(project, myFixture.module, "later_default-$name", listOf(root))
    }

    /** The tail a shown row carries: the cheap renderer's, then the expensive one a shown row also runs. */
    private fun shownTail(item: LookupElement): String? {
        val presentation = LookupElementPresentation().also(item::renderElement)
        @Suppress("UNCHECKED_CAST")
        (item.expensiveRenderer as LookupElementRenderer<LookupElement>?)?.renderElement(item, presentation)
        return presentation.tailText
    }

    /** The one item named [name] completion shows at `<caret>` in [text] has the parameter tail [tail]. */
    private fun assertTail(text: String, name: String, tail: String) {
        configure(text)
        val tails = myFixture.shownLookup().items.filter { it.lookupString == name }
            .map { item -> shownTail(item) }

        assertEquals(listOf(tail), tails)
    }

    fun testHeexSigilRenameFromUseOfForVariable() =
        assertHeexRename(SIGIL, ITEM, fromUse = true)

    fun testHeexSigilRenameFromDeclarationOfForVariable() =
        assertHeexRename(SIGIL, ITEM, fromUse = false)

    fun testHeexSigilFindUsagesFromUseOfForVariable() =
        assertHeexUsages(SIGIL, ITEM, fromUse = true)

    fun testHeexSigilFindUsagesFromDeclarationOfForVariable() =
        assertHeexUsages(SIGIL, ITEM, fromUse = false)

    fun testHeexSigilGoToDeclarationFromUseOfForVariable() =
        assertHeexGoToDeclaration(SIGIL, ITEM)

    fun testHeexSigilRenameFromUseOfHostVariable() =
        assertHeexRename(SIGIL, TITLE, fromUse = true)

    fun testHeexSigilRenameFromDeclarationOfHostVariable() =
        assertHeexRename(SIGIL, TITLE, fromUse = false)

    fun testHeexSigilFindUsagesFromUseOfHostVariable() =
        assertHeexUsages(SIGIL, TITLE, fromUse = true)

    fun testHeexSigilFindUsagesFromDeclarationOfHostVariable() =
        assertHeexUsages(SIGIL, TITLE, fromUse = false)

    fun testHeexSigilGoToDeclarationFromUseOfHostVariable() =
        assertHeexGoToDeclaration(SIGIL, TITLE)

    fun testHeexSigilRenameFromUseOfFunction() =
        assertHeexRename(SIGIL, FMT, fromUse = true)

    fun testHeexSigilRenameFromDeclarationOfFunction() =
        assertHeexRename(SIGIL, FMT, fromUse = false)

    fun testHeexSigilFindUsagesFromUseOfFunction() =
        assertHeexUsages(SIGIL, FMT, fromUse = true)

    fun testHeexSigilFindUsagesFromDeclarationOfFunction() =
        assertHeexUsages(SIGIL, FMT, fromUse = false)

    fun testHeexSigilGoToDeclarationFromUseOfFunction() =
        assertHeexGoToDeclaration(SIGIL, FMT)

    fun testHeexTemplateRenameFromUseOfForVariable() =
        assertHeexRename(TEMPLATE, ITEM, fromUse = true)

    fun testHeexTemplateRenameFromDeclarationOfForVariable() =
        assertHeexRename(TEMPLATE, ITEM, fromUse = false)

    fun testHeexTemplateFindUsagesFromUseOfForVariable() =
        assertHeexUsages(TEMPLATE, ITEM, fromUse = true)

    fun testHeexTemplateFindUsagesFromDeclarationOfForVariable() =
        assertHeexUsages(TEMPLATE, ITEM, fromUse = false)

    fun testHeexTemplateGoToDeclarationFromUseOfForVariable() =
        assertHeexGoToDeclaration(TEMPLATE, ITEM)

    fun testHeexTemplateRenameFromUseOfFunction() =
        assertHeexRename(TEMPLATE, FMT, fromUse = true)

    fun testHeexTemplateRenameFromDeclarationOfFunction() =
        assertHeexRename(TEMPLATE, FMT, fromUse = false)

    fun testHeexTemplateFindUsagesFromUseOfFunction() =
        assertHeexUsages(TEMPLATE, FMT, fromUse = true)

    fun testHeexTemplateFindUsagesFromDeclarationOfFunction() =
        assertHeexUsages(TEMPLATE, FMT, fromUse = false)

    fun testHeexTemplateGoToDeclarationFromUseOfFunction() =
        assertHeexGoToDeclaration(TEMPLATE, FMT)

    /** A name in a HEEx place, found by what is written just before its declaration. */
    private data class HeexName(val name: String, val declaredAfter: String)

    /** Opens the file holding the caret; each occurrence of [name] is a `file to offset`, the declaration first. */
    private fun heexAt(files: Map<String, String>, name: HeexName, fromUse: Boolean): List<Pair<String, Int>> {
        val settings = ElixirExperimentalSettings.instance
        val injection = settings.state.enableHtmlInjection
        settings.state.enableHtmlInjection = true
        Disposer.register(testRootDisposable) { settings.state.enableHtmlInjection = injection }
        HeadlessDataManager.fallbackToProductionDataManager(testRootDisposable)
        InjectedLanguageManager.getInstance(project).registerMultiHostInjector(ElixirSigilInjector(), testRootDisposable)
        // `use Phoenix.Component` must bring a `sigil_H` macro in, as a project that depends on Phoenix has
        myFixture.addFileToProject(
            "deps/phoenix_live_view/lib/phoenix_component.ex",
            """
            defmodule Phoenix.Component do
              defmacro __using__(_) do
                quote do
                  import Phoenix.Component
                end
              end

              defmacro sigil_H(_, _), do: nil
              defmacro embed_templates(_), do: nil
            end
            """.trimIndent()
        )
        files.forEach { (path, text) -> addTemplate(path, text) }

        val occurrences = files.flatMap { (path, _) ->
            val text = myFixture.findFileInTempDir(path).let { String(it.contentsToByteArray()) }
            Regex("\\b${name.name}\\b").findAll(text).map { match ->
                val declaration = text.take(match.range.first).endsWith(name.declaredAfter)
                Triple(path, match.range.first, declaration)
            }.toList()
        }.sortedByDescending { it.third }.map { it.first to it.second }
        val (path, offset) = occurrences[if (fromUse) 1 else 0]
        myFixture.openFileInEditor(myFixture.findFileInTempDir(path))
        myFixture.editor.caretModel.moveToOffset(offset + 1)

        return occurrences
    }

    private fun assertHeexRename(files: Map<String, String>, name: HeexName, fromUse: Boolean) {
        heexAt(files, name, fromUse)
        val before = files.keys.associateWith { documentText(it) }

        val targets = myFixture.renameTargetsAtCaret()
        assertEquals("one rename target", 1, targets.size)
        myFixture.renameTargetDirectly(targets.single(), "renamed")

        val word = Regex("\\b${name.name}\\b")
        assertEquals(before.mapValues { word.replace(it.value, "renamed") }, files.keys.associateWith { documentText(it) })
    }

    private fun assertHeexUsages(files: Map<String, String>, name: HeexName, fromUse: Boolean) {
        val uses = heexAt(files, name, fromUse).drop(1)
        val injected = InjectedLanguageManager.getInstance(project)

        val found = myFixture.everyTargetPsiUsagesAtCaret(project).filterNot { it.declaration }.map { usage ->
            val host = injected.getTopLevelFile(usage.file)
            val path = files.keys.single { host.virtualFile.path.endsWith("/$it") }
            path to injected.injectedToHost(usage.file, usage.range).startOffset
        }

        assertSameElements(found, uses)
    }

    private fun assertHeexGoToDeclaration(files: Map<String, String>, name: HeexName) {
        val (path, offset) = heexAt(files, name, fromUse = true).first()
        val injected = InjectedLanguageManager.getInstance(project)

        val landed = myFixture.gotoDeclarationTargetsAtCaret().orEmpty().map { target ->
            val element = target.destination!!
            val host = injected.getTopLevelFile(element.containingFile)
            val at = injected.injectedToHost(element, element.textRange).startOffset
            val line = host.text.take(at).count { it == '\n' } + 1
            "${files.keys.single { host.virtualFile.path.endsWith("/$it") }}:$line" to at
        }

        val line = documentText(path).take(offset).count { it == '\n' } + 1
        assertEquals(listOf("$path:$line"), landed.map { it.first })
        assertFalse("landed on the use itself", landed.single().second == myFixture.caretOffset - 1)
    }

    private fun documentText(path: String): String =
        FileDocumentManager.getInstance().getDocument(myFixture.findFileInTempDir(path))!!.text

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
