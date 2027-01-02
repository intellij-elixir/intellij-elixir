package org.elixir_lang.expander

import com.intellij.openapi.util.text.StringUtil
import com.intellij.psi.PsiFile
import org.elixir_lang.beam.psi.impl.ModuleImpl
import org.elixir_lang.code_insight.FileLine
import org.elixir_lang.code_insight.completion.parameterTail
import org.elixir_lang.code_insight.completion.shownLookup
import org.elixir_lang.code_insight.completion.shownPresentation
import org.elixir_lang.code_insight.destinationLine
import org.elixir_lang.code_insight.gotoDeclarationTargetsAtCaret
import org.elixir_lang.code_insight.lineAt
import org.elixir_lang.code_insight.location
import org.elixir_lang.code_insight.parameterInfoSignaturesAtCaret
import org.elixir_lang.code_insight.renameTargetAtCaret
import org.elixir_lang.code_insight.usageViewUsagesAtCaret
import org.elixir_lang.declaration.enableExpander
import org.elixir_lang.documentation.BeamDocsHelper
import org.elixir_lang.documentation.CompiledBuild
import org.elixir_lang.documentation.FetchedDocs
import org.elixir_lang.documentation.LIBRARY_SOURCE
import org.elixir_lang.documentation.addCompiledCopies
import org.elixir_lang.documentation.addCompiledLibrary
import org.elixir_lang.documentation.addCompiledSource
import org.elixir_lang.documentation.quickDocumentationAtCaret
import org.elixir_lang.expander.ExpanderSourceRows.read
import org.elixir_lang.expander.ExpanderSourceRows.rows
import org.elixir_lang.intellij_elixir.Quoter
import org.elixir_lang.model.psi.config.caret
import kotlin.time.Duration.Companion.seconds

/**
 * With "Run the expander" on, a function a compiled library's `use` writes is found at the `def` its macro's `quote`
 * writes, in the source the library attaches, and has the argument names Elixir gives it, with that source or without.
 */
class CompiledUseSourceTest : LegSdkFixtureTestCase() {
    override fun setUp() {
        // Before the platform counts the threads a test leaves, so the quoter's connection is already open.
        Quoter.compile(":ok", 60.seconds)
        super.setUp()
        enableExpander(myFixture.testRootDisposable)
    }

    fun testAFunctionAUseWritesIsFoundAtItsDefWithItsNamesAndDoc() {
        shop("Shop.insert(1)")

        assertEquals(
            rows(
                "go to" to source("def insert(struct, opts \\\\ []), do: {struct, opts}"),
                "parameters" to "struct, opts \\\\ []",
                "documentation" to "module Shop insert(struct, opts \\\\ []) def insert(struct, opts \\\\ []) Inserts.",
            ),
            rows(
                "go to" to goTo("Shop.<caret>insert(1)"),
                "parameters" to parameters("Shop.insert(<caret>1)"),
                "documentation" to documentation("Shop.<caret>insert(1)"),
            ),
        )
    }

    /** A call isn't matched to one clause by its arguments, as it isn't with the library as source in the project. */
    fun testEachClauseOfAFunctionAUseWritesIsOfferedOnce() {
        shop("Shop.run(:a)", "Shop.run(:b)")

        val clauses = source("def run(:a), do: :a") + "\n" + source("def run(other) when is_atom(other), do: other")
        assertEquals(
            rows("run(:a)" to clauses, "run(:b)" to clauses),
            rows("run(:a)" to goTo("Shop.<caret>run(:a)"), "run(:b)" to goTo("Shop.<caret>run(:b)")),
        )
    }

    /** `quote location: :keep` records which `def` ran. With no such line, which arm of an `if` ran isn't known. */
    fun testOneOfTwoArmsIsFoundOnlyWhereTheQuoteKeepsItsLocation() {
        shop("Shop.speed(1)", "ShopKept.speed(1)")

        assertEquals(
            rows(
                "kept" to source("def speed(kept_fast), do: {:fast, kept_fast}"),
                "kept parameters" to "kept_fast",
                "not kept" to "$MIRROR defmacro __using__(opts) do",
                "not kept parameters" to "slow",
            ),
            rows(
                "kept" to goTo("ShopKept.<caret>speed(1)"),
                "kept parameters" to parameters("ShopKept.speed(<caret>1)"),
                "not kept" to goTo("Shop.<caret>speed(1)"),
                "not kept parameters" to parameters("Shop.speed(<caret>1)"),
            ),
        )
    }

    /** `helper/0` is private to the module of `__using__`, and `quoted/0` is another module's. */
    fun testAFunctionWhoseQuoteAFunctionTheMacroCallsWritesIsFoundAtItsDef() {
        shop("Shop.helped(1)", "Shop.deep(1)")

        assertFound(
            "Shop.<caret>helped(1)" to source("def helped(by), do: by"),
            "Shop.<caret>deep(1)" to source("def deep(down), do: down"),
        )
    }

    /** The clause of the macro that ran writes the function, not the clause beside it. */
    fun testAFunctionTwoClausesOfAMacroWriteIsFoundInTheClauseThatRan() {
        shop("Shop.picked(1)")

        assertFound("Shop.<caret>picked(1)" to source("def picked(from_two), do: {:two, from_two}"))
    }

    /** Which arm the library was compiled with isn't known, so neither arm's names are taken. */
    fun testAFunctionAMacroInOneOfTwoArmsWritesIsAtTheDecompiledMacro() {
        myFixture.addCompiledSource(ARMS)
        caller("defmodule Armed do\n  use Arms\nend", "lib/armed.ex")
        call("Armed.armed(1)")

        assertEquals(
            rows("go to" to "Elixir.Arms.beam.decompiled.ex defmacro __using__(_) do", "parameters" to "ran"),
            rows("go to" to goTo("Armed.<caret>armed(1)"), "parameters" to parameters("Armed.armed(<caret>1)")),
        )
    }

    fun testAFunctionANestedUseOrBeforeCompileWritesIsFoundAtItsDef() {
        shop("ShopNested.nested(1)", "ShopNested.speed(1)", "Shop.finished(1)")

        assertFound(
            "ShopNested.<caret>nested(1)" to source("def nested(inside), do: inside"),
            "ShopNested.<caret>speed(1)" to source("def speed(kept_slow), do: {:slow, kept_slow}"),
            "Shop.<caret>finished(1)" to source("def finished(when_done), do: when_done"),
        )
    }

    /** The `@callback` a `use` writes beside a `def` of its name and arity. */
    fun testCompletionOffersACallbackAUseWritesAtItsCallback() {
        addShop()

        assertEquals(listOf("insert at " + source("@callback insert(term, term) :: term")), completed("Shop", "ins", "insert"))
    }

    fun testCompletionOffersACallbackInOneOfTwoArmsWhereTheQuoteKeepsItsLocation() {
        addShop()

        assertEquals(listOf("timed at " + source("@callback timed(atom) :: :fast")), completed("ShopKept", "tim", "timed"))
    }

    /** The clause `Server` writes over GenServer's default is where the function is, and the default names its arguments. */
    fun testAFunctionOverADefaultTakesTheDefaultsNamesAndItsCallbacksDocsWithTheSource() {
        attachSdkSources(module)
        server()

        assertEquals(SERVER_NAMES, parameters("Server.handle_call(<caret>:get"))
        val documentation = documentation("Server.<caret>handle_call(:get")
        assertTrue("Expected the callback's docs, got: $documentation", "Invoked to handle synchronous" in documentation)
    }

    fun testAFunctionOverADefaultTakesTheDefaultsNamesWithNoSource() {
        server()

        assertEquals(SERVER_NAMES, parameters("Server.handle_call(<caret>:get"))
    }

    fun testAFunctionOverAHiddenDefaultShowsItsCallbacksDocsWithNoSource() {
        server()

        val documentation = documentation("Server.<caret>handle_call(:get")
        assertTrue("Expected the callback's docs, got: $documentation", "Invoked to handle synchronous" in documentation)
        assertFalse("Expected no hiding line, got: $documentation", "Not part of the public API" in documentation)
    }

    fun testAFunctionAUseWritesIsAtTheDecompiledMacroWithNoSource() = assertDecompiled(emptyList())

    fun testAFunctionAUseWritesIsAtTheDecompiledMacroWithTwoSources() = assertDecompiled(listOf(STOCK, STOCK))

    /** An `insert/2` elsewhere in the module, in another macro's `quote` or the module's own, isn't the one injected. */
    fun testAFunctionAUseWritesIsAtTheDecompiledMacroWhereItsSourceMacroWritesNone() =
        assertDecompiled(listOf(STOCK.lines().filterNot { "def insert(struct" in it }.joinToString("\n")))

    private fun assertDecompiled(sources: List<String>) {
        shop("Shop.insert(1)", sources = sources)

        assertEquals(
            rows("go to" to "$MIRROR defmacro __using__(opts) do", "parameters" to "struct, opts \\\\ []"),
            rows("go to" to goTo("Shop.<caret>insert(1)"), "parameters" to parameters("Shop.insert(<caret>1)")),
        )
    }

    fun testAFunctionWhoseNameIsUnquotedIsAtTheAtomThatNamesItWithItsOwnParameters() {
        shop("Shop.named(1)", "Shop.kept_named(1)")

        assertEquals(
            rows(
                "named" to "shop.ex written(:named)",
                "named parameters" to "spliced",
                "kept" to "shop.ex kept(:kept_named)",
                "kept parameters" to "kept_spliced",
            ),
            rows(
                "named" to goTo("Shop.<caret>named(1)"),
                "named parameters" to parameters("Shop.named(<caret>1)"),
                "kept" to goTo("Shop.<caret>kept_named(1)"),
                "kept parameters" to parameters("Shop.kept_named(<caret>1)"),
            ),
        )
    }

    fun testRenameOfAFunctionAUseWritesIsRefused() {
        shop("Shop.insert(1)")
        myFixture.caret(CALLER, "Shop.<caret>insert(1)")

        assertThrows(
            IllegalArgumentException::class.java,
            "insert cannot be renamed: it is declared outside the project, in a library or SDK",
        ) { myFixture.renameTargetAtCaret("renamed") }
    }

    fun testFindUsagesFromACallOfAFunctionAUseWritesListsItsCalls() {
        shop("Shop.insert(1)", "Shop.insert(1, [])")
        myFixture.caret(CALLER, "Shop.<caret>insert(1)")

        assertEquals(listOf("Shop.insert(1)", "Shop.insert(1, [])"), usages())
    }

    fun testFindUsagesFromACallOfAHeadWithBothAritiesOverridableListsItsCalls() {
        myFixture.addCompiledSource(MAIL)
        caller("defmodule Mailer do\n  use Mail\nend", "lib/mailer.ex")
        call("Mailer.deliver(1)", "Mailer.deliver(1, [])")
        myFixture.caret(CALLER, "Mailer.<caret>deliver(1)")

        assertEquals(listOf("Mailer.deliver(1)", "Mailer.deliver(1, [])"), usages())
    }

    /** The line of each usage Find Usages lists at the caret. */
    private fun usages(): List<String> =
        myFixture.usageViewUsagesAtCaret(project).map { (file, range) -> lineAt(file, range.startOffset).text }.sorted()

    /** The bodiless head is one place to go to, though each arity it declares can be overridden. */
    fun testAHeadWithADefaultAndItsClauseAreFoundBothOverridable() {
        myFixture.addCompiledSource(MAIL)
        caller("defmodule Mailer do\n  use Mail\n  def go(one), do: deliver(one)\nend")

        val head = "def deliver(email, config \\\\ [])"
        assertEquals(
            rows(
                "go to" to listOf(source(head, MAIL), source("def deliver(email, config), do: {email, config}", MAIL)).joinToString("\n"),
                "parameters" to "email, config \\\\ []",
            ),
            rows("go to" to goTo("<caret>deliver(one)"), "parameters" to parameters("deliver(<caret>one)")),
        )
    }

    /** One arity of a head with a default, overridable on its own, is offered with the names of the whole head. */
    fun testCompletionShowsTheParametersOfAFunctionAUseWritesWithNoSource() {
        myFixture.addCompiledSource(MAIL, sources = emptyList())
        caller("defmodule Mailer do\n  use Mail\n  def go, do: deliv\nend")
        myFixture.caret(CALLER, "do: deliv<caret>")

        assertEquals("(email, config \\\\ [])", tails("deliver"))
    }

    /** While the text being typed raises, the module's last complete run says what its `use` wrote. */
    fun testAFunctionAUseWritesIsFoundAtItsDefsWhileTheModuleIsEdited() {
        myFixture.addCompiledSource(STOCK)
        raise(caller(SHOP, "lib/shop.ex"), "  use Stock, pick")
        call("Shop.run(:a)")

        assertFound("Shop.<caret>run(:a)" to source("def run(:a), do: :a") + "\n" + source("def run(other) when is_atom(other), do: other"))
    }

    fun testAnArityADefaultAddsIsFoundAtItsHeadAndClauseWhileTheModuleIsEdited() {
        myFixture.addCompiledSource(MAIL)
        raise(caller("defmodule Mailer do\n  use Mail\nend", "lib/mailer.ex"), "  use Mail")
        call("Mailer.deliver(1)")

        val head = source("def deliver(email, config \\\\ [])", MAIL)
        assertFound("Mailer.<caret>deliver(1)" to listOf(head, source("def deliver(email, config), do: {email, config}", MAIL)).joinToString("\n"))
    }

    /** Runs [file], then types a call that raises before [text]. */
    private fun raise(file: PsiFile, text: String) {
        held(file)
        edit(project, file, file.text.replaceFirst(text, "  1.f()\n$text"))
    }

    /** Elixir names a parameter written with an `unquote` by what it stored. */
    fun testAnUnquotedParameterIsNamed() {
        shop("Shop.greeted(1)")

        assertEquals("who", parameters("Shop.greeted(<caret>1)"))
    }

    fun testAnUnquotedParameterIsNamedWithNoSource() {
        shop("Shop.greeted(1)", sources = emptyList())

        assertEquals("who", parameters("Shop.greeted(<caret>1)"))
    }

    fun testAFunctionOfAModuleAUseWritesIsFoundAtItsDef() {
        myFixture.addCompiledSource(SHELVES)
        caller("defmodule Shelf do\n  use Shelves, named: Made\n  def go do\n    Made.unnamed(1)\n    Shelf.Plain.named(1)\n  end\nend")

        assertFound(
            "Made.<caret>unnamed(1)" to source("def unnamed(one), do: one", SHELVES),
            "Shelf.Plain.<caret>named(1)" to source("def named(one), do: one", SHELVES),
        )
    }

    fun testAFunctionBeforeCompileWritesInANestedModuleIsFoundAtItsDef() {
        myFixture.addCompiledSource(STOCK)
        caller("defmodule Outer do\n  defmodule Shop do\n    use Stock\n  end\nend", "lib/outer.ex")
        call("Outer.Shop.finished(1)")

        assertFound("Outer.Shop.<caret>finished(1)" to source("def finished(when_done), do: when_done"))
    }

    fun testCompletionShowsTheParametersOfAFunctionBeforeCompileWrites() {
        myFixture.addCompiledSource(STOCK)
        caller("defmodule Shop do\n  use Stock\nend\n\ndefmodule Outer do\n  defmodule Shop do\n    use Stock\n  end\nend", "lib/shop.ex")

        assertEquals(
            rows("top" to "(when_done)", "nested" to "(when_done)"),
            rows("top" to finishedAt("Shop.finish"), "nested" to finishedAt("Outer.Shop.finish")),
        )
    }

    /** `__before_compile__` runs after the module's body, and Elixir names a parameter by the first clause that does. */
    fun testAFunctionBeforeCompileAddsAClauseToTakesTheModulesOwnNames() {
        myFixture.addCompiledSource(STOCK)
        caller("defmodule Shop do\n  use Stock\n  def finished(own) when is_atom(own), do: own\nend", "lib/shop.ex")
        call("Shop.finished(1)")

        assertEquals("own", parameters("Shop.finished(<caret>1)"))
    }

    fun testAFunctionBeforeCompileWritesShowsTheDocsOfItsModulesCallback() {
        myFixture.addCompiledSource(HOOKS)
        caller("defmodule Outer do\n  defmodule Hooked do\n    @behaviour Worker\n    @before_compile Hooks\n  end\nend", "lib/hooked.ex")
        call("Outer.Hooked.perform(1)")

        val documentation = documentation("Outer.Hooked.<caret>perform(1)")
        assertTrue("Expected the callback's docs, got: $documentation", "Performs." in documentation)
    }

    fun testAFunctionOfAModuleAUseWritesShowsTheDocsOfThatModulesCallback() {
        myFixture.addCompiledSource(HOOKS)
        caller("defmodule Outer do\n  use Hooks\nend", "lib/outer.ex")
        call("Outer.Inner.perform(1)")

        val documentation = documentation("Outer.Inner.<caret>perform(1)")
        assertTrue("Expected the callback's docs, got: $documentation", "Performs." in documentation)
    }

    fun testAFunctionOfAModuleAMacroWritesAtTheTopOfAFileIsFoundAtItsDef() {
        myFixture.addCompiledSource(GENERATED)
        caller("defmodule Outer do\nend\n\nrequire Generated\nGenerated.make(Outer.Made)", "lib/outer.ex")
        call("Outer.Made.made(1)")

        assertFound("Outer.Made.<caret>made(1)" to source("def made(top), do: top", GENERATED))
    }

    /** The default is the one the `use` writes, not a function of its name the library has for itself. */
    fun testAFunctionOverADefaultTakesNothingFromTheLibrarysOwnFunctionOfItsNameWithNoSource() {
        myFixture.addCompiledSource(GENERATED, sources = emptyList())
        caller("defmodule Over do\n  use Generated\n  def own(mine, mine2), do: super(mine, mine2)\nend", "lib/over.ex")
        call("Over.own(1, 2)")

        assertEquals("struct, opts", parameters("Over.own(<caret>1, 2)"))
    }

    /** Elixir names a struct parameter by its module, not by the alias the library has for it. */
    fun testAStructParameterIsNamedByItsModuleWithNoSource() {
        myFixture.addCompiledSource(GENERATED, sources = emptyList())
        caller("defmodule Putter do\n  use Generated\nend", "lib/putter.ex")
        call("Putter.put(1)")

        assertEquals("item", parameters("Putter.put(<caret>1)"))
    }

    /** An `alias` in the `quote` itself, and one in the caller's module, name the struct as well. */
    fun testAStructParameterIsNamedByTheModuleAnAliasNearItGives() = assertStructsNamed(listOf(GENERATED))

    fun testAStructParameterIsNamedByTheModuleAnAliasNearItGivesWithNoSource() = assertStructsNamed(emptyList())

    private fun assertStructsNamed(sources: List<String>) {
        myFixture.addCompiledSource(GENERATED, sources)
        caller(
            "defmodule Putter do\n  use Generated\n  alias Generated.Item, as: Mine\n  Generated.given(Mine)\nend",
            "lib/putter.ex",
        )
        call("Putter.kept(1)", "Putter.given(1)")

        assertEquals(
            rows("in the quote" to "item", "in the caller" to "item"),
            rows("in the quote" to parameters("Putter.kept(<caret>1)"), "in the caller" to parameters("Putter.given(<caret>1)")),
        )
    }

    fun testAStructsNameInADefaultIsShownAsWrittenWithNoSource() {
        shop("Shop.show(1)", sources = emptyList())

        assertEquals("js \\\\ %JS{}, selector", parameters("Shop.show(<caret>1)"))
    }

    /** The user's `def` and the default it replaces are one function, named by the default, as Elixir names it. */
    fun testAFunctionOverADefaultWithADefaultArgumentHasOneSignatureWithNoSource() {
        myFixture.addCompiledSource(STOCK, sources = emptyList())
        caller("defmodule ShopOver do\n  use Stock\n  defoverridable insert: 2\n  def insert(mine, mine2), do: super(mine, mine2)\nend", "lib/shop.ex")
        call("ShopOver.insert(1)")

        assertEquals("struct, opts \\\\ []", parameters("ShopOver.insert(<caret>1)"))
    }

    fun testADefaultIsShownAsWrittenWithNoSource() {
        val defaults = listOf(
            "~s(sample)", "~r/a\\/b/i", "~w(a b)a", "__MODULE__.Name", "&Map.get/2", "&</2", "\"a#{1}\\n\"", "(1 + 2) * 3", "-1",
            "1..9", "@conf.timeout", "[1, 2]", "{1, 2, 3}", "<<1, 2>>", "Map.get(%{}, 1)",
        )
        val definitions = defaults.withIndex().joinToString("\n") { (index, default) -> "      def f$index(value \\\\ $default), do: value" }
        myFixture.addCompiledSource("defmodule Defaults do\n  defmacro __using__(_) do\n    quote do\n$definitions\n    end\n  end\nend", sources = emptyList())
        caller("defmodule Defaulted do\n  use Defaults\nend", "lib/defaulted.ex")
        call(*Array(defaults.size) { "Defaulted.f$it(1)" })

        assertEquals(
            defaults.joinToString("\n") { "value \\\\ $it" },
            defaults.indices.joinToString("\n") { parameters("Defaulted.f$it(<caret>1)") },
        )
    }

    fun testAClauseBetweenTwoCallsOfAMacroNamesTheFunctionBeforeTheSecond() = assertNamedInOrder(sources = 1)

    fun testAClauseBetweenTwoCallsOfAMacroNamesTheFunctionBeforeTheSecondWithNoSource() = assertNamedInOrder(sources = 0)

    /** Elixir names a parameter by the first clause that names it without an underscore. */
    private fun assertNamedInOrder(sources: Int) {
        val source = "defmodule Clauses do\n  defmacro clause(parameter) do\n    quote do\n      def f(unquote(parameter)), do: :ok\n    end\n  end\nend"
        myFixture.addCompiledSource(source, sources = List(sources) { source })
        caller("defmodule Ordered do\n  import Clauses\n  clause(_early)\n  def f(middle), do: middle\n  clause(late)\nend", "lib/ordered.ex")
        call("Ordered.f(1)")

        assertEquals("middle", parameters("Ordered.f(<caret>1)"))
    }

    /** The compiled `Gaps.f/3` keeps the arity 1 its defaults add, and the undocumented `Gaps.f/2` is between the two. */
    fun testADelegationToACompiledFunctionWithNoDebugInfoBetweenTheAritiesOfADocumentedOneShowsItsCallbacksDocs() {
        myFixture.addCompiledLibrary(GAPS, CompiledBuild("Gaps", debugInfo = false))
        caller(
            "defmodule Contract do\n  @doc \"Contracted.\"\n  @callback f(term, term) :: term\nend\n\n" +
                "defmodule Delegating do\n  @behaviour Contract\n\n  @impl true\n  defdelegate f(x, y), to: Gaps\nend",
            "lib/delegating.ex",
        )
        call("Delegating.f(1, 2)")

        val documentation = documentation("Delegating.<caret>f(1, 2)")

        assertTrue("Expected the callback's docs, got: $documentation", "Contracted." in documentation)
    }

    /** Two builds of one library, of which one is older and lacks `f/2`: each `def` of the source is in one place. */
    fun testAFunctionTwoBuildsHoldAtOtherAritiesIsOfferedOnce() {
        val source = "defmodule Twin do\n  @doc \"Of one.\"\n  def f(a), do: a\n\n  @doc \"Of two.\"\n  def f(a, b), do: {a, b}\nend"
        myFixture.addCompiledCopies(listOf(source, "defmodule Twin do\n  def f(a), do: a\nend"), source)
        call("Twin.f(1)")

        assertEquals(
            rows(
                "go to" to source("def f(a), do: a", source),
                "parameters" to "a\na, b",
                "documentation" to "The expander could not confirm that this is the definition used here. " +
                    "module Twin f(a) def f(a) f(a, b) def f(a, b) f(a) Of one. f(a, b) Of two.",
                "completion" to "(a)",
            ),
            rows(
                "go to" to goTo("Twin.<caret>f(1)"),
                "parameters" to parameters("Twin.f(<caret>1)"),
                "documentation" to documentation("Twin.<caret>f(1)"),
                "completion" to offeredTails(),
            ),
        )
    }

    /** The `Docs` chunk's own answer, which Quick Documentation reads after the decompiled source. */
    fun testTheDocsChunkGivesAFunctionNoArityOfAnother() {
        val root = myFixture.addCompiledLibrary(GAPS, CompiledBuild("Gaps", debugInfo = false))
        val module = myFixture.psiManager.findFile(root.findChild("Elixir.Gaps.beam")!!)!!.children.single() as ModuleImpl<*>
        val docs = BeamDocsHelper.fetchDocs(module.callDefinitions().first { it.nameArityInterval.name == "f" }) as FetchedDocs.Arities

        assertEquals(listOf(listOf(2), listOf(1, 3)), docs.entries.map { entry -> (0..3).filter(entry::covers) })
    }

    fun testAnEExFunctionAUseDefinesIsTitledByItsArguments() {
        myFixture.addCompiledSource(PAGES)
        caller("defmodule Page do\n  use Pages\nend", "lib/page.ex")
        call("Page.render(1, 2)")

        val documentation = documentation("Page.<caret>render(1, 2)")
        assertTrue("Expected `render(q, x)`, got: $documentation", "render(q, x)" in documentation)
    }

    /** [STOCK] compiled, with [sources] attached, the modules that use it, and [calls] in the caller. */
    private fun shop(vararg calls: String, sources: List<String> = listOf(STOCK)) {
        addShop(sources)
        call(*calls)
    }

    private fun addShop(sources: List<String> = listOf(STOCK)) {
        myFixture.addCompiledSource(STOCK, sources)
        caller(SHOP, "lib/shop.ex")
    }

    private fun server() {
        caller(
            "defmodule Server do\n  use GenServer\n  def init(state), do: {:ok, state}\n" +
                "  def handle_call(:get, _from, state), do: {:reply, state, state}\nend",
            "lib/server.ex",
        )
        call("Server.handle_call(:get, self(), 1)")
    }

    /** The caller, whose `go` makes [calls], each on a line of its own. */
    private fun call(vararg calls: String) {
        caller("defmodule Caller do\n  def go do\n${calls.joinToString("") { "    $it\n" }}  end\nend")
    }

    /** What completion offers for [name] at `def` [typed] in an implementation of [behaviour], and where each is. */
    private fun completed(behaviour: String, typed: String, name: String): List<String> {
        caller("defmodule Counting do\n  @behaviour $behaviour\n  def $typed\nend")
        myFixture.caret(CALLER, "def $typed<caret>")

        return myFixture.shownLookup().items.filter { name in it.lookupString }.map { item ->
            shownPresentation(item).itemText + " at " + read { item.psiElement?.let { placed(lineAt(it.containingFile, it.textOffset)) } }
        }
    }

    /** The parameters completion shows for `finished` where a call of it is [typed] so far. */
    private fun finishedAt(typed: String): String {
        call(typed)
        myFixture.caret(CALLER, "$typed<caret>")

        return tails("finished")
    }

    /** The parameters of each `f` completion offers after `Twin.`. */
    private fun offeredTails(): String {
        call("Twin.f")
        myFixture.caret(CALLER, "Twin.f<caret>")

        return myFixture.shownLookup().items.filter { it.lookupString == "f" }.joinToString("\n", transform = ::parameterTail)
    }

    /** The parameters completion shows for [name], each once. */
    private fun tails(name: String): String =
        myFixture.shownLookup().items.filter { it.lookupString == name }.map(::parameterTail).distinct().joinToString("\n")

    private fun assertFound(vararg calls: Pair<String, String>) =
        assertEquals(rows(*calls), rows(*calls.map { (marked, _) -> marked to goTo(marked) }.toTypedArray()))

    /** Where Go to Declaration at [marked] lands, as [placed] gives each target, sorted. */
    private fun goTo(marked: String): String {
        myFixture.caret(CALLER, marked)

        return myFixture.gotoDeclarationTargetsAtCaret().orEmpty().map { read { placed(it.destinationLine()) } }.sorted().joinToString("\n")
    }

    /** [line] with its number in the library's source, and without in a decompiled `.beam`, whose lines move with the Elixir. */
    private fun placed(line: FileLine): String =
        (if (line.file == LIBRARY_SOURCE) line.location else line.file) + " " + line.text

    /** [placed]'s rendering of [line], which [text] writes once. */
    private fun source(line: String, text: String = STOCK): String =
        "$LIBRARY_SOURCE:${text.lines().map(String::trim).withIndex().single { it.value == line }.index + 1} $line"

    /** The signatures Parameter Info shows at [marked]. */
    private fun parameters(marked: String): String {
        myFixture.caret(CALLER, marked)

        return myFixture.parameterInfoSignaturesAtCaret().joinToString("\n")
    }

    /** Quick Documentation's text at [marked]. */
    private fun documentation(marked: String): String {
        myFixture.caret(CALLER, marked)
        val html = myFixture.quickDocumentationAtCaret(project).orEmpty()

        return StringUtil.unescapeXmlEntities(html.replace(Regex("<[^>]+>"), " ")).replace(Regex("\\s+"), " ").replace(" .", ".").trim()
    }

    private companion object {
        val GAPS = """
            defmodule Compiled do
              @doc "Of three."
              def f(a, b \\ 1, c \\ 2), do: {a, b, c}

              defoverridable f: 2, f: 3

              def f(x, y), do: {x, y}
              def f(x, y, z), do: {x, y, z}
            end
        """.trimIndent()

        const val MIRROR = "Elixir.Stock.beam.decompiled.ex"

        const val SERVER_NAMES = "msg, from, state"

        /** `Stock`, whose `use` writes a function in each way a library does, and the modules beside it that also do. */
        val STOCK = """
            defprotocol Stock.Proto do
              def insert(value, opts)
            end

            defmodule Stock.JS do
              defstruct ops: []
            end

            defmodule Stock do
              alias Stock.JS

              defmacro __using__(opts) do
                quote do
                  import Stock, only: [written: 1, kept: 1]
                  require Stock
                  @before_compile Stock

                  @doc "Inserts."
                  def insert(struct, opts \\ []), do: {struct, opts}

                  def run(:a), do: :a
                  def run(other) when is_atom(other), do: other

                  if Keyword.get(unquote(opts), :fast, false) do
                    def speed(fast), do: {:fast, fast}
                  else
                    def speed(slow), do: {:slow, slow}
                  end

                  def show(js \\ %JS{}, selector), do: {js, selector}

                  def greeted(unquote(Macro.var(:who, nil))), do: :ok

                  unquote(helper())
                  unquote(Stock.Deeper.quoted())

                  @callback insert(term, term) :: term

                  Stock.picked(unquote(Keyword.get(opts, :pick, :one)))

                  defimpl Stock.Proto, for: Atom do
                    def insert(proto_own, proto_opts), do: {:proto, proto_own, proto_opts}
                  end
                end
              end

              defmacro __before_compile__(_env) do
                quote do
                  def finished(when_done), do: when_done
                end
              end

              defmacro written(name) do
                quote do
                  def unquote(name)(spliced), do: spliced
                  def run(first, second), do: {first, second}
                end
              end

              defmacro kept(name) do
                quote location: :keep do
                  def unquote(name)(kept_spliced), do: kept_spliced
                end
              end

              defmacro other(name) do
                quote do
                  def insert(wrong, wrong2), do: {unquote(name), wrong, wrong2}
                end
              end

              defmacro picked(:one) do
                quote do
                  def picked(from_one), do: {:one, from_one}
                end
              end

              defmacro picked(:two) do
                quote do
                  def picked(from_two), do: {:two, from_two}
                end
              end

              def insert(own, own2), do: {own, own2}

              defp helper do
                quote do
                  def helped(by), do: by
                end
              end
            end

            defmodule Stock.Deeper do
              def quoted do
                quote do
                  def deep(down), do: down
                end
              end
            end

            defmodule Stock.Kept do
              defmacro __using__(opts) do
                quote location: :keep do
                  if Keyword.get(unquote(opts), :fast, false) do
                    def speed(kept_fast), do: {:fast, kept_fast}
                    @callback timed(atom) :: :fast
                  else
                    def speed(kept_slow), do: {:slow, kept_slow}
                    @callback timed(atom) :: :slow
                  end
                end
              end
            end

            defmodule Stock.Nested do
              defmacro __using__(_) do
                quote do
                  use Stock.Kept
                  def nested(inside), do: inside
                end
              end
            end
        """.trimIndent()

        /** What uses [STOCK]. */
        val SHOP = """
            defmodule Shop do
              use Stock, pick: :two
              written(:named)
              kept(:kept_named)
            end

            defmodule ShopKept do
              use Stock.Kept, fast: true
            end

            defmodule ShopNested do
              use Stock.Nested
            end
        """.trimIndent()

        /** A bodiless head with a default, its clause, and both arities overridable. */
        val MAIL = """
            defmodule Mail do
              defmacro __using__(_) do
                quote do
                  def deliver(email, config \\ [])
                  def deliver(email, config), do: {email, config}
                  defoverridable deliver: 1, deliver: 2
                end
              end
            end
        """.trimIndent()

        /** A macro in each arm of an `if` that runs as the library compiles, the second of which it is compiled with. */
        val ARMS = """
            defmodule Arms do
              if System.version() == "0.0.0" do
                defmacro __using__(_) do
                  quote do
                    def armed(never), do: never
                  end
                end
              else
                defmacro __using__(_) do
                  quote do
                    def armed(ran), do: ran
                  end
                end
              end
            end
        """.trimIndent()

        /** A behaviour, and macros that write the function it asks for: in the module itself, and in one nested in it. */
        val HOOKS = """
            defmodule Worker do
              @doc "Performs."
              @callback perform(term) :: term
            end

            defmodule Hooks do
              defmacro __using__(_) do
                quote do
                  defmodule Inner do
                    @behaviour Worker
                    def perform(job), do: job
                  end
                end
              end

              defmacro __before_compile__(_env) do
                quote do
                  def perform(job), do: job
                end
              end
            end
        """.trimIndent()

        /** Modules a `quote` writes, one with its name unquoted. */
        val SHELVES = """
            defmodule Shelves do
              defmacro __using__(opts) do
                quote do
                  defmodule unquote(opts[:named]) do
                    def unnamed(one), do: one
                  end

                  defmodule Plain do
                    def named(one), do: one
                  end
                end
              end
            end
        """.trimIndent()

        val GENERATED = """
            defmodule Generated.Item do
              defstruct [:id]
            end

            defmodule Generated do
              alias Generated.Item, as: Thing

              defmacro make(name) do
                quote do
                  defmodule unquote(name) do
                    def made(top), do: top
                  end
                end
              end

              defmacro given(struct) do
                quote do
                  def given(%unquote(struct){}), do: :ok
                end
              end

              defmacro __using__(_) do
                quote do
                  alias Generated.Item, as: Kept
                  def kept(%Kept{}), do: :ok
                  def put(%Thing{}), do: :ok
                  def own(struct, opts), do: {struct, opts}
                  defoverridable own: 2
                end
              end

              def own(own, own_opts \\ []), do: {own, own_opts}
            end
        """.trimIndent()

        val PAGES = """
            defmodule Pages do
              defmacro __using__(_) do
                quote do
                  require EEx
                  EEx.function_from_string(:def, :render, "<%= q %>", [:q, :x])
                end
              end
            end
        """.trimIndent()
    }
}
