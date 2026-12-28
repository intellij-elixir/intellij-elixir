package org.elixir_lang.model.psi.atom

import com.intellij.ide.impl.HeadlessDataManager
import com.intellij.openapi.vfs.VirtualFile
import org.elixir_lang.code_insight.parameterInfoSignaturesAtCaret
import org.elixir_lang.code_insight.renameTargetAtCaret
import org.elixir_lang.code_insight.renameTargetsAtCaret
import org.elixir_lang.code_insight.searchTargetCountAtCaret
import org.elixir_lang.declaration.eachExpanderSetting
import org.elixir_lang.declaration.enableExpander
import org.elixir_lang.declaration.expanderSwitch
import org.elixir_lang.expander.ExpanderSourceRows.locationOf
import org.elixir_lang.model.psi.config.caret

/** Where a call of a function an atom named leads. */
class NamedAtomReferenceTest : NamedAtomTestCase() {
    fun testACallOfAFunctionAnAtomNamedLeadsToTheAtom() = assertLeads(
        laid(NAMES),
        """
        do: <caret>user(name: "a"): names.ex:36
        do: <caret>foo(): names.ex:30
        """,
        off = "none",
    )

    /** `book_path/0`'s and `fetch_book/0`'s names are built from the atom, and `shelf/0`'s is written in the macro of a module of that name. */
    fun testACallOfAFunctionNoAtomNamedLeadsToWhereTheMacroWritesIt() {
        assertLeads(laid(NAMES), "do: <caret>fetch_book(): names.ex:5", off = "none")
        assertLeads(laid(SHELVES), "do: <caret>book_path(): shelves.ex:7", off = "none")
        assertLeads(laid(SHELF), "do: <caret>shelf(): shelves.ex:24", off = "none")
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

    /** No usage search lists the atom, so a rename of the function would leave it as it was. */
    fun testACallOfAFunctionAnAtomNamedStartsNeitherFindUsagesNorRename() {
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
    ) {
        if (file == null) return

        eachExpanderSetting(myFixture.testRootDisposable) { setting ->
            val rows = expected.trimIndent().lines().joinToString("\n") { if (setting == "on") it else "${it.substringBeforeLast(": ")}: $off" }

            assertRows(rows) { marked ->
                myFixture.caret(file, marked.replace("\\n", "\n"))

                destinationsAtCaret(::locationOf).replace("\n", ", ")
            }
        }
    }
}
