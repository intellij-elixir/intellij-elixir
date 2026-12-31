package org.elixir_lang.expander

import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.PsiManager
import com.intellij.psi.util.PsiTreeUtil
import org.elixir_lang.expander.ExpanderSourceRows.read
import org.elixir_lang.model.psi.atom.NamedAtomTestCase
import org.elixir_lang.model.psi.config.caret
import org.elixir_lang.psi.ElixirAtom
import org.elixir_lang.psi.ElixirFile

/** The functions an expansion calls or applies by a name made from an atom its file writes. */
class NameTiesTest : NamedAtomTestCase() {
    fun testAPlugsAtomNamesTheFunctionItCalls() = assertTied(
        demo(DEMO_ROUTER),
        """
        plug :<caret>accepts, ["html"]: Phoenix.Controller.accepts/2
        plug :<caret>fetch_session: Plug.Conn.fetch_session/2
        plug :<caret>fetch_live_flash: Phoenix.LiveView.Router.fetch_live_flash/2
        plug :<caret>put_root_layout, html: Phoenix.Controller.put_root_layout/2
        {DemoWeb.Layouts, :<caret>root}: none
        plug :<caret>fetch_current_scope_for_user: DemoWeb.UserAuth.fetch_current_scope_for_user/2
        """,
    )

    fun testAPipelinesAtomNamesItsFunctionWhereItIsPipedThrough() = assertTied(
        demo(DEMO_ROUTER),
        """
        pipe_through :<caret>browser\n\n    get "/", PageController, :home: DemoWeb.Router.browser/2
        pipe_through [:<caret>browser, :require_authenticated_user]: DemoWeb.Router.browser/2
        pipe_through [:browser, :<caret>require_authenticated_user]: DemoWeb.UserAuth.require_authenticated_user/2
        pipeline :<caret>browser do: none
        """,
    )

    fun testAUsesOptionNamesTheFunctionItsMacroApplies() {
        assertTied(demo(DEMO_ROUTER), "use DemoWeb, :<caret>router: DemoWeb.router/0")
        assertTied(demo(PAGE_CONTROLLER), "use DemoWeb, :<caret>controller: DemoWeb.controller/0")
    }

    fun testAControllersAtomsNameItsOwnFunctions() = assertTied(
        laid(BOOK_CONTROLLER),
        """
        plug :<caret>load_book when action in [:show]: Laid.BookController.load_book/2
        plug :load_book when action in [:<caret>show]: none
        action_fallback :<caret>fallback: Laid.BookController.fallback/2
        """,
    )

    fun testASetupsAtomNamesTheCallbackItRuns() = assertTied(
        laid(CALLBACKS),
        """
        setup_all :<caret>once: Laid.CallbacksTest.once/1
        setup :<caret>register_and_log_in_user: Laid.ConnCase.register_and_log_in_user/1
        setup :<caret>one: Laid.CallbacksTest.one/1
        setup [:<caret>two, :three]: Laid.CallbacksTest.two/1
        setup [:two, :<caret>three]: Laid.CallbacksTest.three/1
        setup {Laid.Callbacks, :<caret>remote}: Laid.Callbacks.remote/1
        setup :<caret>create_book: Laid.CallbacksTest.create_book/1
        """,
    )

    /** A definition is no call: its head holds where its name was written. */
    fun testAnAtomNoCallIsNamedByNamesNone() = assertTied(
        laid(NAMES),
        """
        Laid.Paths.defpaths(:<caret>book): none
        Record.defrecord :<caret>user, name: nil: none
        use Laid.Option, name: :<caret>foo: none
        plug :<caret>from_quote: none
        send(self(), :<caret>from_quote): none
        """,
    )

    fun testAnAtomNamesTheFunctionsAMacrosDefinitionsCallOnAModule() =
        assertTied(laid(SHELVES), "Laid.Shelves.defcare(:<caret>dust): Laid.Shelves.dust/1, Laid.Shelves.fetch_dust/1")

    fun testAnAtomNamesTheFunctionAnUnquotedNameCalls() =
        assertTied(laid(SHELVES), "for name <- [:<caret>lend]: Laid.Library.lend/2, Laid.Library.lend/1")

    /** The macro's definition holds the `apply/3`, which nothing runs. */
    fun testAnAtomNamesTheFunctionAMacrosDefinitionApplies() = assertTied(
        laid(SHELVES),
        """
        Laid.Keeping.defapplied(:<caret>dust): Laid.Shelves.dust/1
        Laid.Keeping.defheaped(:<caret>polish, [:soft]): Laid.Shelves.polish/2
        Laid.Keeping.defpiled(:<caret>polish): none
        apply(Laid.Shelves, :<caret>dust, [shelf]): none
        """,
    )

    fun testAnAtomNamesAMacroAndTheFunctionItsBodyApplies() =
        assertTied(laid(SHELVES), "Laid.Casting.defcast(:<caret>mould): Laid.Casting.mould/1, Laid.Moulds.mould/0")

    /** A macro that waits for a message is one the expander doesn't follow. */
    fun testAnAtomNamesAMacroTheExpanderDoesNotFollow() =
        assertTied(laid(SHELVES), "Laid.Casting.defcast(:<caret>temper): Laid.Casting.temper/1")

    /** Elixir compiles `Map.keys/1` to `:maps.keys/1`, and `Port.demonitor/1` as it does `Process.demonitor/1`. */
    fun testAnAtomNamesTheFunctionAsItIsCalledNotAsItCompiles() = assertTied(
        laid(SHELVES),
        """
        Laid.Keeping.defread(:<caret>keys): Map.keys/1
        Laid.Keeping.defshown(:<caret>to_string): Integer.to_string/1
        Laid.Keeping.defraw(:<caret>keys): maps.keys/1
        Laid.Keeping.defrawapplied(:<caret>keys): maps.keys/1
        Laid.Keeping.defended(:<caret>demonitor): Process.demonitor/1
        Laid.Keeping.defcounted(:<caret>length): Kernel.length/1
        Laid.Keeping.defcaptured(:<caret>values): Map.values/1
        """,
    )

    fun testAPlugRoutersAtomNamesTheFunctionUseDefines() =
        assertTied(laid(PLUG_ROUTER), "plug :<caret>match: Laid.PlugRouter.match/2")

    /** What ran before the run stopped stays tied; the pipeline it stopped in called nothing yet. */
    fun testARunThatStopsKeepsWhatRanBeforeIt() = assertTied(
        stoppedRouter(),
        """
        use DemoWeb, :<caret>router: DemoWeb.router/0
        plug :<caret>fetch_session: none
        plug :<caret>fetch_live_flash: none
        pipe_through [:<caret>browser, :require_authenticated_user]: none
        """,
    )

    private fun assertTied(file: VirtualFile?, expected: String) {
        if (file == null) return

        val expansion = read {
            val psi = PsiManager.getInstance(project).findFile(file) as ElixirFile

            ProjectModules.getInstance(project).indexed(psi, inputs(psi)).expansion
        }
        assertRows(expected) { marked ->
            myFixture.caret(file, marked.replace("\\n", "\n"))
            val atom = read { PsiTreeUtil.getParentOfType(myFixture.file.findElementAt(myFixture.caretOffset), ElixirAtom::class.java)!!.textRange }

            expansion.calledAt(atom).joinToString(", ") { "${it.module.removePrefix("Elixir.")}.${it.name}/${it.arity}" }.ifEmpty { "none" }
        }
    }
}
