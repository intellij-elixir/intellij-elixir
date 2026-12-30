package org.elixir_lang.model.psi.atom

import com.intellij.ide.impl.HeadlessDataManager
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import org.elixir_lang.code_insight.parameterInfoSignaturesAtCaret
import org.elixir_lang.code_insight.renameTargetAtCaret
import org.elixir_lang.code_insight.renameTargetsAtCaret
import org.elixir_lang.code_insight.searchTargetCountAtCaret
import org.elixir_lang.declaration.eachExpanderSetting
import org.elixir_lang.declaration.enableExpander
import org.elixir_lang.declaration.expanderSwitch
import org.elixir_lang.expander.ExpanderSourceRows.lineOf
import org.elixir_lang.expander.ExpanderSourceRows.locationOf
import org.elixir_lang.expander.ExpanderSourceRows.read
import org.elixir_lang.expander.ProjectModules
import org.elixir_lang.model.psi.config.caret

/** Where an atom that names a function leads, and where a call of a function an atom named does. */
class NamedAtomReferenceTest : NamedAtomTestCase() {
    fun testAPlugsAtomLeadsToItsFunction() = assertLeads(
        demo(DEMO_ROUTER),
        """
        plug :<caret>accepts, ["html"]: controller.ex:1516
        plug :<caret>fetch_session: conn.ex:1745, conn.ex:1747
        plug :<caret>fetch_live_flash: router.ex:347
        plug :<caret>put_root_layout, html: controller.ex:787
        plug :<caret>fetch_current_scope_for_user: user_auth.ex:68
        """,
    )

    fun testAPipeThroughsAtomLeadsToItsPipelineOrPlug() = assertLeads(
        demo(DEMO_ROUTER),
        """
        pipe_through :<caret>browser\n\n    get "/", PageController, :home: router.ex:6
        pipe_through [:<caret>browser, :require_authenticated_user]: router.ex:6
        pipe_through [:browser, :<caret>require_authenticated_user]: user_auth.ex:271
        """,
    )

    /** Phoenix makes one function of equal lists, from the first. */
    fun testAPipeThroughEqualToAnEarlierOneLeadsWhereThatDoes() {
        assertLeads(
            demo(DEMO_ROUTER),
            """
            pipe_through :<caret>browser\n\n      live_dashboard: router.ex:6
            pipe_through [:<caret>browser]: router.ex:6
            """,
        )
        assertLeads(
            laid(SCOPES),
            """
            pipe_through [:<caret>open, :knock]\n    get "/first": scopes.ex:6
            pipe_through [:open, :<caret>knock]\n    get "/first": scopes.ex:37
            pipe_through [:<caret>open, :knock]\n    get "/second": scopes.ex:6
            pipe_through [:open, :<caret>knock]\n    get "/second": scopes.ex:37
            pipe_through :<caret>open\n\n    scope "/inner": scopes.ex:6
            pipe_through :<caret>knock\n      get "/third": scopes.ex:37
            pipe_through [:<caret>open, :knock]\n    get "/fourth": scopes.ex:43
            pipe_through [:open, :<caret>knock]\n    get "/fourth": scopes.ex:52
            """,
        )
    }

    fun testAPipeThroughOfAScopeWithNoRouteKeepsItsOwnUsages() =
        assertLeads(laid(SCOPES), "pipe_through :<caret>shut: show usages")

    fun testAUsesOptionLeadsToTheFunctionItsMacroApplies() {
        assertLeads(demo(DEMO_ROUTER), "use DemoWeb, :<caret>router: demo_web.ex:22")
        assertLeads(demo(PAGE_CONTROLLER), "use DemoWeb, :<caret>controller: demo_web.ex:39")
    }

    fun testAControllersAtomsLeadToItsOwnFunctions() = assertLeads(
        laid(BOOK_CONTROLLER),
        """
        plug :<caret>load_book when action in [:show]: book_controller.ex:12
        plug :load_book when action in [:<caret>show]: show usages
        action_fallback :<caret>fallback: book_controller.ex:10
        """,
    )

    fun testASetupsAtomLeadsToTheCallbackItRuns() = assertLeads(
        laid(CALLBACKS),
        """
        setup_all :<caret>once: callbacks_test.exs:34
        setup :<caret>register_and_log_in_user: callbacks_test.exs:10
        setup :<caret>one: callbacks_test.exs:35
        setup [:<caret>two, :three]: callbacks_test.exs:36
        setup [:two, :<caret>three]: callbacks_test.exs:37
        setup {Laid.Callbacks, :<caret>remote}: callbacks_test.exs:14
        setup :<caret>create_book: callbacks_test.exs:38
        """,
    )

    fun testAnAtomThatNamesNoFunctionKeepsItsOwnUsages() {
        assertLeads(
            demo(DEMO_ROUTER),
            """
            pipeline :<caret>browser do: show usages
            {DemoWeb.Layouts, :<caret>root}: show usages
            """,
        )
        assertLeads(demo("lib/demo_web/components/layouts.ex"), """attr :<caret>flash, :map, required: true, doc: "the map of flash messages"\n\n  attr :current_scope: show usages""")
        assertLeads(
            laid(NAMES),
            """
            Laid.Paths.defpaths(:<caret>book): show usages
            plug :<caret>from_quote: show usages
            send(self(), :<caret>from_quote): show usages
            """,
        )
    }

    fun testACallOfAFunctionAnAtomNamedLeadsToTheAtom() = assertLeads(
        laid(NAMES),
        """
        do: <caret>user(name: "a"): names.ex:36
        do: <caret>foo(): names.ex:30
        """,
        off = "none",
    )

    /** The macro calls `dust/1` and `fetch_dust/1`, both named from the atom. */
    fun testAnAtomLeadsOnlyToTheFunctionOfItsOwnName() =
        assertLeads(laid(SHELVES), "Laid.Shelves.defcare(:<caret>dust): shelves.ex:3")

    fun testAnAtomLeadsToTheFunctionAMacrosDefinitionApplies() =
        assertLeads(laid(SHELVES), "Laid.Keeping.defapplied(:<caret>dust): shelves.ex:3")

    fun testAnAtomLeadsToTheFunctionAsItIsCalledNotAsItCompiles() = assertLeads(
        laid(SHELVES),
        """
        Laid.Keeping.defread(:<caret>keys): Elixir.Map.beam.decompiled.ex
        Laid.Keeping.defshown(:<caret>to_string): Elixir.Integer.beam.decompiled.ex
        Laid.Keeping.defraw(:<caret>keys): maps.beam.decompiled.ex
        Laid.Keeping.defrawapplied(:<caret>keys): maps.beam.decompiled.ex
        Laid.Keeping.defended(:<caret>demonitor): Elixir.Process.beam.decompiled.ex
        """,
        render = { it.containingFile.name },
    )

    /** `book_path/0`'s and `fetch_book/0`'s names are built from the atom, and `shelf/0`'s is written in the macro of a module of that name. */
    fun testACallOfAFunctionNoAtomNamedLeadsToWhereTheMacroWritesIt() {
        assertLeads(laid(NAMES), "do: <caret>fetch_book(): names.ex:5", off = "none")
        assertLeads(laid(SHELVES), "do: <caret>book_path(): shelves.ex:7", off = "none")
        assertLeads(laid(SHELF), "do: <caret>shelf(): shelves.ex:24", off = "none")
    }

    fun testAPlugRoutersAtomLeadsToWhatUsePlugRouterWrites() = assertLeads(
        laid(PLUG_ROUTER),
        "plug :<caret>match: router.ex `def match(conn, _opts) do`, " +
            """router.ex `defmacro match(path, options, contents \\ []) do`""",
        render = { "${it.containingFile.name} `${lineTextOf(it)}`" },
    )

    fun testAfterARunThatStopsTheAtomsItReadStillLead() = assertLeads(
        stoppedRouter(),
        """
        use DemoWeb, :<caret>router: demo_web.ex:22
        plug :<caret>fetch_session: show usages
        plug :<caret>fetch_live_flash: show usages
        pipe_through [:<caret>browser, :require_authenticated_user]: show usages
        """,
    )

    fun testAnAtomInAModuleWrittenTwiceLeadsToEachClauseOnce() {
        demo(DEMO_ROUTER) ?: return
        val twice = listOf("one", "two").map {
            caller(
                """
                defmodule Laid.Twice do
                  use Plug.Builder

                  plug :admit

                  defp admit(conn, _opts), do: conn
                end
                """,
                "lib/laid/twice_$it.ex",
            ).virtualFile
        }

        for (file in twice) assertLeads(file, "plug :<caret>admit: twice_one.ex:6, twice_two.ex:6")
    }

    /** Each module that `use`s the quote names its own `greet/1`, by an atom of its own, through one clause of one macro. */
    fun testACallInAQuoteLeadsToTheAtomOfEachModuleItIsExpandedIn() =
        assertLeads(laid(GREETERS), "do: <caret>greet(:guest): greeters.ex:19, greeters.ex:26", off = "none")

    /** Parameter Info at such a call shows the one signature the modules' functions share once. */
    fun testACallInAQuoteShowsTheParametersItsModulesShareOnce() {
        val file = laid(GREETERS) ?: return
        enableExpander(myFixture.testRootDisposable)
        myFixture.caret(file, "do: greet(<caret>:guest)")

        assertEquals(listOf("person"), myFixture.parameterInfoSignaturesAtCaret())
    }

    fun testACallIntoAModuleWrittenTwiceLeadsToTheAtomOfEach() {
        val file = laid(GREETERS) ?: return
        writeBellTwice()

        assertLeads(file, "Laid.Bell.<caret>greet(:guest): bell_one.ex:4, bell_two.ex:4", off = "none")
    }

    fun testACallIntoAModuleWrittenTwiceShowsTheParametersItsCopiesShareOnce() {
        val file = laid(GREETERS) ?: return
        writeBellTwice()
        enableExpander(myFixture.testRootDisposable)
        myFixture.caret(file, "Laid.Bell.greet(<caret>:guest)")

        assertEquals(listOf("person"), myFixture.parameterInfoSignaturesAtCaret())
    }

    /** A macro called outside a module writes the module and, in it, a function named by the call's atom. */
    fun testACallIntoAModuleAMacroWritesAtTheTopOfAFileLeadsToTheAtom() =
        assertLeads(towersBell(), "Laid.Tower.Bell.<caret>greet(:guest): tower.ex:6", off = "none")

    fun testACallOfADelegationIntoAModuleAMacroWritesAtTheTopOfAFileLeadsToTheAtom() =
        assertLeads(towersBell(), "do: <caret>greet(:host): tower.ex:6", off = "porch.ex:2")

    /** One `quote`, called for two modules, writes each, and each uses another module's function of the atom's name. */
    fun testAnAtomThatNamesAFunctionOfAModuleAQuoteWritesLeadsToThatModules() {
        demo(DEMO_ROUTER) ?: return
        for (name in listOf("A", "B")) {
            caller(
                "defmodule ${name}Actions do\n  defmacro __using__(_) do\n    quote do\n      def ring(), do: $name\n    end\n  end\nend",
                "lib/laid/${name.lowercase()}_actions.ex",
            )
        }
        caller(
            "defmodule Gen do\n  defmacro gen(name, actions) do\n    quote do\n      defmodule unquote(name) do\n        use unquote(actions)\n      end\n    end\n  end\nend",
            "lib/laid/gen.ex",
        )
        caller(
            """
            defmodule Calls do
              defmacro defrung(name) do
                quote do
                  def unquote(name)(), do: apply(Top.B, unquote(name), [])
                end
              end
            end

            defmodule Top do
            end

            require Gen
            Gen.gen(Top.A, AActions)
            Gen.gen(Top.B, BActions)
            """,
            "lib/laid/top.ex",
        )
        val rings = caller("defmodule Rings do\n  require Calls\n\n  Calls.defrung(:ring)\nend", "lib/laid/rings.ex").virtualFile

        assertLeads(rings, "Calls.defrung(:<caret>ring): b_actions.ex:4")
    }

    /** A file that calls `Laid.Tower.Bell`, which a macro writes at the top of `tower.ex`, by itself and by a delegation. */
    private fun towersBell(): VirtualFile? {
        demo(DEMO_ROUTER) ?: return null
        val foundry = """
            defmodule Laid.Foundry do
              defmacro cast(module, name) do
                quote do
                  defmodule unquote(module) do
                    def unquote(name)(person), do: person
                  end
                end
              end
            end
        """
        val porch = """
            defmodule Laid.Porch do
              defdelegate greet(person), to: Laid.Tower.Bell

              def arrive, do: greet(:host)
              def ring, do: Laid.Tower.Bell.greet(:guest)
            end
        """
        caller(foundry, "lib/laid/foundry.ex")
        caller("defmodule Laid.Tower do\nend\n\nrequire Laid.Foundry\n\nLaid.Foundry.cast(Laid.Tower.Bell, :greet)", "lib/laid/tower.ex")

        return caller(porch, "lib/laid/porch.ex").virtualFile
    }

    fun testAnAtomThatNamesAFunctionOfTwoClausesLeadsToTheAtomThatWritesThemOnce() =
        assertLeads(pair(), "asked(:<caret>greet): pair.ex:19")

    fun testACallOfAFunctionOfTwoClausesLeadsToTheAtomThatNamesThemOnce() =
        assertLeads(pair(), "arrive, do: <caret>greet(:guest): pair.ex:19", off = "none")

    fun testACallAtTheWrongArityOfAFunctionOfTwoClausesLeadsToTheAtomThatNamesThemOnce() =
        assertLeads(pair(), "Laid.Pair.<caret>greet(:guest, :host): pair.ex:19", off = "none")

    fun testACallOfADelegationToAFunctionOfTwoClausesLeadsToTheAtomThatNamesThemOnce() =
        assertLeads(pair(), "do: <caret>greet(:host): pair.ex:19", off = "pair.ex:26")

    fun testAnMfasAtomOfAFunctionOfTwoClausesLeadsToTheAtomThatNamesThemOnce() =
        assertLeads(pair(), "apply(Laid.Pair, :<caret>greet, [:guest]): pair.ex:19", off = "none")

    /** A file whose `Laid.Pair` has a `greet/1` of two clauses, both named by the one atom given to the macro that writes them. */
    private fun pair(): VirtualFile? {
        demo(DEMO_ROUTER) ?: return null
        val pair = """
            defmodule Laid.Twofold do
              defmacro paired(name) do
                quote do
                  def unquote(name)(nil), do: nil
                  def unquote(name)(person), do: person
                end
              end

              defmacro asked(name) do
                quote do
                  def ask(person), do: unquote(name)(person)
                end
              end
            end

            defmodule Laid.Pair do
              require Laid.Twofold

              Laid.Twofold.paired(:greet)
              Laid.Twofold.asked(:greet)

              def arrive, do: greet(:guest)
            end

            defmodule Laid.PairPorch do
              defdelegate greet(person), to: Laid.Pair

              def ring, do: greet(:host)
              def crowd, do: Laid.Pair.greet(:guest, :host)
              def knock, do: apply(Laid.Pair, :greet, [:guest])
            end
        """

        return caller(pair, "lib/laid/pair.ex").virtualFile
    }

    private fun writeBellTwice() = listOf("one", "two").forEach {
        caller("defmodule Laid.Bell do\n  require Laid.Greets\n\n  Laid.Greets.named(:greet)\nend", "lib/laid/bell_$it.ex")
    }

    /** A rename of a delegation leaves its target, which an atom names, and says so with `as:`. */
    fun testARenameOfADelegationToAFunctionAnAtomNamedAddsAs() {
        val file = laid(GREETERS) ?: return
        HeadlessDataManager.fallbackToProductionDataManager(myFixture.testRootDisposable)
        expanderSwitch(true, myFixture.testRootDisposable)
        myFixture.caret(file, "defdelegate <caret>greet(person)")
        val before = myFixture.file.text

        myFixture.renameTargetAtCaret("fresh")

        assertEquals(before.replace("greet(person), to: Laid.Host", "fresh(person), to: Laid.Host, as: :greet"), myFixture.file.text)
    }

    /** Completion asks the atom at the caret for its references in a copy of the file it fills a list for. */
    fun testAnAtomInACopyOfItsFileHasNoReferenceAndRunsNothing() {
        val router = demo(DEMO_ROUTER) ?: return
        enableExpander(myFixture.testRootDisposable)
        myFixture.caret(router, "plug :<caret>fetch_session")
        val file = myFixture.file
        val offset = myFixture.caretOffset

        assertEquals(1, read { references(file, offset) }.size)
        val (found, runs) = ProjectModules.getInstance(project).runs { read { references(file.copy() as PsiFile, offset) } }

        assertEquals("found 0, expanded []", "found ${found.size}, expanded $runs")
    }

    fun testANamedAtomStartsNeitherFindUsagesNorRename() {
        assertStartsNothing(
            demo(DEMO_ROUTER),
            "plug :<caret>fetch_current_scope_for_user",
            "pipe_through [:<caret>browser, :require_authenticated_user]",
            "pipeline :<caret>browser do",
        )
        assertStartsNothing(laid(NAMES), """do: <caret>user(name: "a")""")
    }

    private fun assertStartsNothing(file: VirtualFile?, vararg places: String) {
        if (file == null) return

        eachExpanderSetting(myFixture.testRootDisposable) { setting ->
            for (place in places) {
                myFixture.caret(file, place)

                assertEquals("$place, $setting", 0, myFixture.searchTargetCountAtCaret())
                assertEquals("$place, $setting", "[]", "${myFixture.renameTargetsAtCaret()}")
            }
        }
    }

    /** Go to Declaration at each place of [expected], a row, with the setting on; with it off, [off] at each. */
    private fun assertLeads(
        file: VirtualFile?,
        expected: String,
        off: String = "show usages",
        render: (PsiElement) -> String = ::locationOf,
    ) {
        if (file == null) return

        eachExpanderSetting(myFixture.testRootDisposable) { setting ->
            val rows = expected.trimIndent().lines().joinToString("\n") { if (setting == "on") it else "${it.substringBeforeLast(": ")}: $off" }

            assertRows(rows) { marked ->
                myFixture.caret(file, marked.replace("\\n", "\n"))

                destinationsAtCaret(render).replace("\n", ", ")
            }
        }
    }

    private fun lineTextOf(element: PsiElement): String = element.containingFile.text.lines()[lineOf(element) - 1].trim()
}
