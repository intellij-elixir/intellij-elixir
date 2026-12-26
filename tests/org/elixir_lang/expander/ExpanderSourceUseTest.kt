package org.elixir_lang.expander

import com.intellij.psi.PsiFile
import com.intellij.testFramework.LightProjectDescriptor
import org.elixir_lang.PlatformTestCase
import org.elixir_lang.code_insight.Signature
import org.elixir_lang.code_insight.completion.shownLookupStrings
import org.elixir_lang.declaration.Definer
import org.elixir_lang.declaration.Found
import org.elixir_lang.declaration.Use
import org.elixir_lang.declaration.declaringModuleName
import org.elixir_lang.declaration.enableExpander
import org.elixir_lang.declaration.preferred
import org.elixir_lang.expander.ExpanderSourceRows.arity
import org.elixir_lang.expander.ExpanderSourceRows.lineOf
import org.elixir_lang.expander.ExpanderSourceRows.withBeamLibrary
import org.elixir_lang.model.psi.config.caret
import org.elixir_lang.model.psi.function.UseSymbols
import org.elixir_lang.psi.call.Call
import org.elixir_lang.snapshot.LegElixirProjectDescriptor
import java.io.File

/** What [ExpanderSource] answers a use of a definition a macro's output injected with, as the walk answers it. */
class ExpanderSourceUseTest : PlatformTestCase() {
    override fun getProjectDescriptor(): LightProjectDescriptor = LegElixirProjectDescriptor

    /** A definition a `use` injects is reached through the `use`, at its `def` in the `quote`. */
    fun testAnInjectedDefinitionIsReachedThroughTheUse() {
        using("      def f, do: 1\n")
        val file = add("a.ex", "defmodule A do\n  use U\n  def g, do: f()\nend\n")

        assertEquals("A.f/0 USE VALID via [use U] b.ex line 4 `def f, do: 1`", candidates(file, "f()"))
    }

    /** A remote call reaches it through the `use` too, which is in the module's file, not the caller's. */
    fun testARemoteCallReachesAnInjectedDefinitionThroughTheUse() {
        using("      def f, do: 1\n")
        add("a.ex", "defmodule A do\n  use U\nend\n")
        val file = add("c.ex", "defmodule C do\n  def g, do: A.f()\nend\n")

        assertEquals("A.f/0 USE VALID via [use U] b.ex line 4 `def f, do: 1`", candidates(file, "A.f()"))
    }

    /**
     * An `import` the `use` in `Outer` injects reaches `Inner`'s call as `IMPORT`, through the `use`, and is declared by
     * the imported module.
     */
    fun testAnImportAUseInjectedIsReachedThroughTheUse() {
        add("y.ex", "defmodule Y do\n  def f, do: 1\nend\n")
        using("      import Y\n")
        val file = add("a.ex", "defmodule Outer do\n  use U\n\n  defmodule Inner do\n    def g, do: f()\n  end\nend\n")

        assertEquals("Y.f/0 IMPORT VALID via [use U] y.ex line 2 `def f, do: 1`", candidates(file, "f()"))
    }

    /** Each head of an injected definition is answered at its own `def`: a bodiless head and each clause. */
    fun testEveryHeadOfAnInjectedDefinitionIsAnswered() {
        using("      def pad(a, b \\\\ 1)\n      def pad(a, 0), do: a\n      def pad(a, b), do: {a, b}\n")
        val file = add("a.ex", "defmodule A do\n  use U\n  def g, do: pad(1)\nend\n")

        assertEquals(
            "A.pad/1..2 USE VALID via [use U] b.ex line 4 `def pad(a, b \\\\ 1)`\n" +
                "A.pad/1..2 USE VALID via [use U] b.ex line 5 `def pad(a, 0), do: a`\n" +
                "A.pad/1..2 USE VALID via [use U] b.ex line 6 `def pad(a, b), do: {a, b}`",
            candidates(file, "pad(1)"),
        )
    }

    /** A definition a `.beam`'s macro injects is answered at the `def` its `quote` writes in the source the library attaches. */
    fun testADebugInfoMacrosDefinitionIsAnsweredInItsSource() {
        val file = add("a.ex", "defmodule A do\n  use Application\n  def g, do: stop(1)\nend\n")

        assertEquals(
            "A.stop/1 USE VALID via [use Application] application.ex line N `def stop(_state) do`",
            candidates(file, "stop(1)").replace(Regex(" line \\d+ "), " line N "),
        )
    }

    /** The function a `.beam`'s macro injects is a function, though it is answered at the macro's clause. */
    fun testADebugInfoMacrosFunctionIsAFunction() {
        val file = add("a.ex", "defmodule A do\n  use InjectingUse\n  def g, do: foo()\nend\n")

        withInjectingUse {
            assertEquals(Definer.DEF.capabilities, found(file, "foo()").single().candidate.declaration.capabilities)
        }
    }

    /** Each name a `.beam`'s macro injects is offered after the module's name, though all are at one macro clause. */
    fun testEveryNameADebugInfoMacroInjectsIsVisible() {
        add("a.ex", "defmodule A do\n  use InjectingUse\nend\n")
        val file = add("c.ex", "defmodule C do\n  def g, do: A.foo()\nend\n")

        withInjectingUse {
            assertEquals(listOf("bar", "foo"), ExpanderSource.visible(call(file, "A.foo()"), legInputs).map { it.lookupName }.sorted())
        }
    }

    /** `&fo|/0` is offered `foo`, which a `.beam`'s macro injects at its own arity, not at the macro clause's. */
    fun testACaptureIsOfferedWhatACompiledUseInjects() {
        enableExpander(myFixture.module, testRootDisposable)
        add("a.ex", "defmodule A do\n  use InjectingUse\n  def g, do: &fo/0\nend\n")

        val offered = withInjectingUse {
            myFixture.caret("a.ex", "&fo<caret>/0")
            myFixture.shownLookupStrings()
        }

        assertContainsElements(offered, "foo")
    }

    /** The module's own `def` overriding an injected one is `OWN`. */
    fun testAnOverridingDefinitionIsOwn() {
        using("      def f, do: 1\n      defoverridable f: 0\n")
        val file = add("a.ex", "defmodule A do\n  use U\n  def f, do: 2\n  def g, do: f()\nend\n")

        assertEquals("A.f/0 OWN VALID via [] a.ex line 3 `def f, do: 2`", candidates(file, "f()"))
    }

    /** A definition with an injected clause and the module's own is answered `USE` at the one and `OWN` at the other. */
    fun testMixedClausesAreAnsweredEachByItsOwnReach() {
        using("      def f(0), do: 0\n")
        val file = add("a.ex", "defmodule A do\n  use U\n  def f(n), do: n\n  def g, do: f(1)\nend\n")

        assertEquals(
            "A.f/1 USE VALID via [use U] b.ex line 4 `def f(0), do: 0`\n" +
                "A.f/1 OWN VALID via [] a.ex line 3 `def f(n), do: n`",
            candidates(file, "f(1)"),
        )
    }

    /** The module's own definition, and one the caller passes through a macro's output, stay `OWN` where written. */
    fun testTheWalksOwnAnswersStay() {
        add(
            "b.ex",
            "defmodule U do\n  defmacro wrap(do: block) do\n    quote do\n      def f, do: 1\n      unquote(block)\n" +
                "    end\n  end\nend\n",
        )
        val file = add(
            "a.ex",
            "defmodule A do\n  require U\n\n  U.wrap do\n    def h, do: 2\n  end\n\n  def g, do: {h(), k()}\n" +
                "  def k, do: 3\nend\n",
        )

        assertEquals("A.h/0 OWN VALID via [] a.ex line 5 `def h, do: 2`", candidates(file, "h()"))
        assertEquals("A.k/0 OWN VALID via [] a.ex line 9 `def k, do: 3`", candidates(file, "k()"))
    }

    /**
     * A chain of delegations the same macro injects into each module is followed to its end: `A`'s and `B`'s
     * `defdelegate` are both placed at `U`'s, but they are each module's own.
     */
    fun testADelegationChainOneMacroInjectsIsFollowedToItsEnd() {
        add(
            "b.ex",
            "defmodule U do\n  defmacro __using__(opts) do\n    quote do\n" +
                "      defdelegate f, to: unquote(Keyword.get(opts, :to))\n    end\n  end\nend\n",
        )
        add("a.ex", "defmodule A do\n  use U, to: B\nend\n")
        add("c.ex", "defmodule B do\n  use U, to: C\nend\n")
        add("d.ex", "defmodule C do\n  def f, do: 1\nend\n")
        val file = add("e.ex", "defmodule E do\n  def g, do: A.f()\nend\n")

        val delegate = "defdelegate f, to: unquote(Keyword.get(opts, :to))"

        assertEquals(
            "A.f/0 USE VALID via [use U, to: B] b.ex line 4 `$delegate`\n" +
                "B.f/0 DELEGATION_TARGET VALID via [use U, to: B | use U, to: C | $delegate] b.ex line 4 `$delegate`\n" +
                "C.f/0 DELEGATION_TARGET VALID via [use U, to: B | use U, to: C | $delegate | $delegate] d.ex line 2 " +
                "`def f, do: 1`",
            candidates(file, "A.f()"),
        )
    }

    /** A definition answered in the source its library attaches has the Symbol and the parameters of the `def` there. */
    fun testADebugInfoMacrosDefinitionHasTheSymbolAndParametersOfItsSource() {
        val file = add("a.ex", "defmodule A do\n  use Application\n  def g, do: stop(1)\nend\n")
        val found = found(file, "stop(1)").single()

        assertEquals("FunctionSymbol(Application.stop/1, macro=false, injected)", UseSymbols.symbols(found, 1).joinToString())
        assertEquals(listOf("_state"), Signature.of(found)?.parameters)
    }

    /**
     * A head debug info places at its macro's clause, with no source attached, borrows nothing from that clause: not the
     * Symbol of the function the clause's module would define there, nor the clause's parameters.
     */
    fun testADebugInfoMacrosDefinitionBorrowsNothingFromItsMacrosClause() {
        val file = add("a.ex", "defmodule A do\n  use InjectingUse\n  def g, do: foo()\nend\n")

        withInjectingUse {
            val found = found(file, "foo()").single()

            assertEmpty(UseSymbols.symbols(found, 0))
            assertEquals(emptyList<String>(), Signature.of(found)?.parameters)
        }
    }

    /**
     * The delegates one `defdelegate` injects at two arities each go with the target of their own arity, so `A.f(1, 2)`
     * keeps `T.f/2`.
     */
    fun testEachDelegateOneDefdelegateInjectsIsPairedWithItsOwnTarget() {
        add("t.ex", "defmodule T do\n  def f(x), do: {:one, x}\n  def f(x, y), do: {:two, x, y}\nend\n")
        add(
            "b.ex",
            "defmodule U do\n  defmacro __using__(arity) do\n" +
                "    args = if arity == 1, do: [quote(do: x)], else: [quote(do: x), quote(do: y)]\n\n" +
                "    quote do\n      defdelegate f(unquote_splicing(args)), to: T\n    end\n  end\nend\n",
        )
        add("a.ex", "defmodule A do\n  use U, 1\n  use U, 2\nend\n")
        val file = add("c.ex", "defmodule B do\n  def k, do: A.f(1, 2)\nend\n")
        val use = Use.of(call(file, "A.f(1, 2)"))!!
        val delegate = "defdelegate f(unquote_splicing(args)), to: T"

        assertEquals(
            "A.f/2 USE VALID via [use U, 2] b.ex line 6 `$delegate`\n" +
                "  T.f/2 DELEGATION_TARGET VALID via [use U, 2 | $delegate] t.ex line 3 `def f(x, y), do: {:two, x, y}`",
            preferred(use, found(file, "A.f(1, 2)"), incompleteCode = false).joinToString("\n") { preferred ->
                (listOf(render(listOf(preferred.found))) + preferred.delegatedTo.map { "  " + render(listOf(it)) })
                    .joinToString("\n")
            },
        )
    }

    /** A `def` the caller wrote, which a macro walks with `Macro.prewalk/2`, is declared where the caller wrote it. */
    fun testACallersDefAMacroWalksIsDeclaredWhereTheCallerWroteIt() {
        add("deco.ex", "defmodule Deco do\n  defmacro deco(do: block), do: Macro.prewalk(block, & &1)\nend\n")
        add("a.ex", "defmodule A do\n  require Deco\n\n  Deco.deco do\n    def f, do: raise(\"x\")\n  end\nend\n")
        val file = add("c.ex", "defmodule C do\n  def g, do: A.f()\nend\n")

        assertEquals("A.f/0", "a.ex line 5 `def f, do: raise(\"x\")`", render(found(file, "A.f()")).substringAfter("] "))
    }

    /**
     * A `def` the caller wrote, which a macro rebuilds keeping its metadata and gives `Module.create/3`, is declared
     * where the caller wrote it, as Elixir's compiled `Walked.Made` declares `f/0` at line 5.
     */
    fun testACallersDefAMacroRebuildsIntoACreatedModuleIsDeclaredWhereTheCallerWroteIt() {
        add(
            "deco.ex",
            "defmodule Deco do\n  defmacro make(name, do: block) do\n" +
                "    body = Macro.prewalk(block, &Macro.update_meta(&1, fn meta -> Keyword.put(meta, :walked, true) end))\n" +
                "    Module.create(Macro.expand(name, __CALLER__), body, Macro.Env.location(__CALLER__))\n    :ok\n  end\nend\n",
        )
        add("walked.ex", "defmodule Walked do\n  require Deco\n\n  Deco.make Walked.Made do\n    def f, do: 1\n  end\nend\n")
        val file = add("c.ex", "defmodule C do\n  def g, do: Walked.Made.f()\nend\n")

        assertEquals("Walked.Made.f/0", "walked.ex line 5 `def f, do: 1`", render(found(file, "Walked.Made.f()")).substringAfter("] "))
    }

    /**
     * A `quote` the user wrote for `Module.create/3` is declared at the `Module.create` call, line 2. Elixir's compiled
     * `Quoted.Made` declares `f/0` at line 8, the env's line, which a `quote` with no line of its own takes.
     */
    fun testAUsersQuoteForACreatedModuleIsDeclaredAtTheCreatingCall() {
        add(
            "quoted.ex",
            "defmodule Quoted do\n  Module.create(\n    Quoted.Made,\n    quote do\n      def f, do: 1\n    end,\n" +
                "    Macro.Env.location(\n      __ENV__\n    )\n  )\nend\n",
        )
        val file = add("c.ex", "defmodule C do\n  def g, do: Quoted.Made.f()\nend\n")

        assertEquals("Quoted.Made.f/0", "quoted.ex line 2 `Module.create(`", render(found(file, "Quoted.Made.f()")).substringAfter("] "))
    }

    /**
     * A module a dependency's function creates with its own env is declared at the project's call that ran it: Elixir's
     * compiled `DepCaller.Made` declares `f/0` in the dependency, `lib.ex:4`, where `Macro.Env.location(__ENV__)` is
     * written, as `Mox.defmock/2`'s mocks are declared in `mox.ex`, but the call is the code the user can go to.
     */
    fun testAModuleALibraryFunctionCreatesWithItsOwnEnvIsDeclaredAtTheProjectsCall() {
        add("dep_caller.ex", "defmodule DepCaller do\n\n  Lib.make(DepCaller.Made)\nend\n")
        val file = add("c.ex", "defmodule C do\n  def g, do: DepCaller.Made.f()\nend\n")

        withBeamLibrary(project, myFixture.module, testRootDisposable, "creating_library", File(CREATING_LIBRARY, "Elixir.Lib.beam")) {
            assertEquals("DepCaller.Made.f/0", "dep_caller.ex line 3 `Lib.make(DepCaller.Made)`", render(found(file, "DepCaller.Made.f()")).substringAfter("] "))
        }
    }

    /** The heads of the many definitions a `use` injects are cancelled as each is declared. */
    fun testTheHeadsAUseInjectsAreCancelledAsTheyAreDeclared() {
        add(
            "b.ex",
            "defmodule U do\n  defmacro __using__(_) do\n" +
                "    {:__block__, [], for(n <- [${(1..INJECTED).joinToString()}], do: quote(do: def(unquote(:\"f#{n}\")(), do: 1)))}\n  end\nend\n",
        )
        add("a.ex", "defmodule A do\n  use U\nend\n")
        val call = call(add("c.ex", "defmodule C do\n  def g, do: A.f1()\nend\n"), "A.f1()")

        assertCancelledIn("org.elixir_lang.expander.ExpanderSource", "defined", INJECTED / 2) { ExpanderSource.visible(call, legInputs) }
    }

    /** `b.ex`, `U`, whose `__using__` quotes [body]. */
    private fun using(body: String) {
        add("b.ex", "defmodule U do\n  defmacro __using__(_) do\n    quote do\n$body    end\n  end\nend\n")
    }

    private fun add(name: String, code: String): PsiFile = myFixture.addFileToProject(name, code)

    /** [block] with `InjectingUse`'s `.beam` as a library. */
    private fun <T> withInjectingUse(block: () -> T): T =
        withBeamLibrary(project, myFixture.module, testRootDisposable, "injecting_use", File(INJECTING_USE, "Elixir.InjectingUse.beam")) {
            block()
        }

    /** The candidates of the use that is the only call [call] in [file], one a line. */
    private fun candidates(file: PsiFile, call: String): String = render(found(file, call))

    /** The candidates of the use that is the only call [call] in [file]. */
    private fun found(file: PsiFile, call: String): List<Found> = ExpanderSource.candidates(Use.of(call(file, call))!!, legInputs)

    /** The only call [call] in [file]. */
    private fun call(file: PsiFile, call: String): Call = ExpanderSourceRows.call(file, call, call)

    /**
     * [found] as `<declaring module>.<name>/<arity> <reach> <applicability> via [<calls>] <file> line <n> `<first
     * line>``, one a line.
     */
    private fun render(found: List<Found>): String =
        found.joinToString("\n") { found ->
            val declaration = found.candidate.declaration
            val via = found.via.joinToString(" | ") { it.text.lines().first() }

            "${found.declaringModuleName()}.${declaration.name}/${arity(declaration.arity)} ${found.candidate.reach} " +
                "${found.candidate.applicability} via [$via] ${found.element.containingFile.name} line " +
                "${lineOf(found.element)} `${found.element.text.lines().first()}`"
        }

    private companion object {
        /** `InjectingUse`, whose `__using__` injects `foo/0` and `bar/0`, and its `.beam`. */
        val INJECTING_USE = File("testData/org/elixir_lang/expander/injecting_use")

        /** `Lib`, whose `make/1` creates a module with its own env, and its `.beam`. */
        val CREATING_LIBRARY = File("testData/org/elixir_lang/expander/creating_library")

        /** How many definitions a `use` injects, more than are written in one module. */
        const val INJECTED = 2_000
    }
}
