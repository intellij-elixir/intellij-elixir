package org.elixir_lang.model.psi.config

import com.intellij.openapi.roots.ModuleRootModificationUtil
import com.intellij.psi.PsiElement
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.testFramework.DumbModeTestUtils
import org.elixir_lang.PlatformTestCase
import org.elixir_lang.declaration.enableExpander
import org.elixir_lang.expander.LegSdk
import org.elixir_lang.expander.legLevel
import org.elixir_lang.language_level.ElixirLanguageFeature.DEFMODULE_FAST_PATH
import org.elixir_lang.psi.QualifiableAlias
import org.elixir_lang.psi.call.Call

/** The atom an alias or `__MODULE__` key names. */
class EnvAtomTest : PlatformTestCase() {
    override fun setUp() {
        super.setUp()
        LegSdk.setUp(module, testRootDisposable)
        enableExpander(testRootDisposable)
    }

    override fun tearDown() {
        try {
            LegSdk.tearDown(module)
        } finally {
            super.tearDown()
        }
    }

    fun testAliasIsItsElixirAtom() {
        val key = key("defmodule MyApp.Worker do\n  def repo, do: Application.get_env(:my_app, MyApp.Repo)\nend\n")

        assertEquals("Elixir.MyApp.Repo", KeyAtom.of(key))
    }

    fun testAliasedAliasExpands() {
        val key = key(
            "defmodule MyApp.Worker do\n  alias MyApp.Repo\n\n  def repo, do: Application.get_env(:my_app, Repo)\nend\n",
        )

        assertEquals("Elixir.MyApp.Repo", KeyAtom.of(key))
    }

    fun testModuleIsTheEnclosingModule() {
        val key = key("defmodule MyApp.Worker do\n  def own, do: Application.get_env(:my_app, __MODULE__)\nend\n")

        assertEquals("Elixir.MyApp.Worker", KeyAtom.of(key))
    }

    fun testAliasOfErlangModuleIsThatAtom() {
        val key = key(
            "defmodule MyApp.Worker do\n  alias :lists, as: L\n\n  def lists, do: Application.get_env(:my_app, L)\nend\n",
        )

        assertEquals("lists", KeyAtom.of(key))
    }

    fun testKeyAfterAStopIsItsAtom() {
        val key = key(
            "defmodule MyApp.Worker do\n  def repo do\n    alias MyApp.Repo, as: R\n    1.f()\n    Application.get_env(:my_app, R)\n  end\nend\n",
        )

        assertEquals("Elixir.MyApp.Repo", KeyAtom.of(key))
    }

    fun testKeyInsideAnUnportedFormIsItsAtom() {
        val key = key(
            "defmodule MyApp.Worker do\n  def repo do\n    defstruct(env: Application.get_env(:my_app, MyApp.Repo))\n  end\nend\n",
        )

        assertEquals("Elixir.MyApp.Repo", KeyAtom.of(key))
    }

    fun testKeyInAMacroCallBeforeAStopInTheModuleBodyIsItsAtom() {
        val key = key(
            "defmodule MyApp.Worker do\n  require Logger\n\n" +
                "  def repo, do: Logger.info(inspect(Application.get_env(:my_app, __MODULE__)))\n\n" +
                "  ~D[2024-01-01 C]\nend\n",
        )

        assertEquals("Elixir.MyApp.Worker", KeyAtom.of(key))
    }

    fun testKeyInAModuleAfterAnUnportedModuleNameIsItsAtomWhereTheWholeFileIsExpandedFirst() {
        val key = key(
            "defmodule String.to_atom(\"A\") do\nend\n\n" +
                "defmodule MyApp.Worker do\n  alias MyApp.Repo, as: R\n\n  def repo, do: Application.get_env(:my_app, R)\nend\n",
        )

        assertEquals(inAModuleTheRunNeverEnters(), KeyAtom.of(key))
    }

    fun testKeyInAModuleAfterARaisingModuleIsItsAtomWhereTheWholeFileIsExpandedFirst() {
        val key = key(
            "defmodule MyApp.Broken do\n  def broken, do: undefined_function()\nend\n\n" +
                "defmodule MyApp.Worker do\n  alias MyApp.Repo, as: R\n\n  def repo, do: Application.get_env(:my_app, R)\nend\n",
        )

        assertEquals(inAModuleTheRunNeverEnters(), KeyAtom.of(key))
    }

    fun testKeyInANestedModuleAfterARaiseInTheBodyAroundItIsItsAtom() {
        val key = key(
            "defmodule MyApp.Outer do\n  :erlang.error(:boom)\n\n" +
                "  defmodule Worker do\n    alias MyApp.Repo, as: R\n\n    def repo, do: Application.get_env(:my_app, R)\n  end\nend\n",
        )

        assertEquals("Elixir.MyApp.Repo", KeyAtom.of(key))
    }

    fun testANameInAnUnquoteAfterACallThatCannotBeExpandedIsItsAtom() {
        val name = written(
            "defmodule X do\n  require Late\n\n  def f do\n    alias Second.Repo\n    Late.late()\n" +
                "    quote(do: Application.get_env(:demo, unquote(Repo)))\n  end\nend\n",
            "unquote(",
        )

        assertEquals("Elixir.Second.Repo", KeyAtom.of(name))
    }

    fun testTheProtocolADefimplNamesAfterACallThatCannotBeExpandedReadsAnAliasAfterIt() =
        assertEquals("Elixir.First", protocolAfter("Late.late()\n  alias First, as: Q"))

    fun testTheProtocolADefimplNamesAfterACallThatCannotBeExpandedReadsAnAliasBeforeIt() =
        assertEquals("Elixir.First", protocolAfter("alias First, as: Q\n\n  Late.late()"))

    fun testModuleInAModuleAfterACallThatCannotBeExpandedIsThatModule() =
        assertEquals("Elixir.X.Inner", moduleIn("defmodule Inner"))

    fun testModuleInADefimplAfterACallThatCannotBeExpandedIsTheImplementation() =
        assertEquals("Elixir.First.Atom", moduleIn("defimpl First, for: Atom"))

    fun testDumbModeGivesNull() {
        val key = key("defmodule MyApp.Worker do\n  def repo, do: Application.get_env(:my_app, MyApp.Repo)\nend\n")

        assertNull(DumbModeTestUtils.computeInDumbModeSynchronously(project) { KeyAtom.of(key) })
    }

    fun testNoSdkInputsGivesNull() {
        val key = key("defmodule MyApp.Worker do\n  def repo, do: Application.get_env(:my_app, MyApp.Repo)\nend\n")
        ModuleRootModificationUtil.setModuleSdk(module, null)

        assertNull(KeyAtom.of(key))
    }

    /** What a key in a module after one that ended the run names: from 1.13 nothing after that module is expanded. */
    private fun inAModuleTheRunNeverEnters(): String? =
        if (DEFMODULE_FAST_PATH.isSufficient(legLevel())) null else "Elixir.MyApp.Repo"

    /** The atom of the protocol `Q` a `defimpl` names after [before]. */
    private fun protocolAfter(before: String): String? =
        KeyAtom.of(written("defmodule X do\n  require Late\n\n  $before\n\n  defimpl Q, for: Atom do\n    def p(x), do: x\n  end\nend\n", "defimpl "))

    /** The atom of the `__MODULE__` read in [definition], after a call that can't be expanded. */
    private fun moduleIn(definition: String): String? {
        late()

        return KeyAtom.of(
            key("defmodule X do\n  require Late\n\n  Late.late()\n\n  $definition do\n    def p(_), do: Application.get_env(:demo, __MODULE__)\n  end\nend\n"),
        )
    }

    /** The module name written after [before] in `lib/worker.ex` holding [text]. */
    private fun written(text: String, before: String): PsiElement {
        late()
        val file = myFixture.addFileToProject("lib/worker.ex", text)

        return PsiTreeUtil.getParentOfType(file.findElementAt(text.indexOf(before) + before.length), QualifiableAlias::class.java)!!
    }

    private fun late() {
        myFixture.addFileToProject("lib/late.ex", LATE)
        myFixture.addFileToProject("lib/first.ex", "defprotocol First do\n  def p(x)\nend\n")
    }

    /** The key of the one read in `lib/worker.ex` holding [text]. */
    private fun key(text: String): PsiElement =
        PsiTreeUtil.findChildrenOfType(myFixture.addFileToProject("lib/worker.ex", text), Call::class.java)
            .mapNotNull(Read::of)
            .single()
            .element
}
