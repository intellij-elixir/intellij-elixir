package org.elixir_lang.expander

import com.intellij.openapi.util.TextRange
import com.intellij.openapi.vfs.VfsUtilCore
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiManager
import com.intellij.psi.PsiRecursiveElementWalkingVisitor
import com.intellij.psi.PsiReferenceService
import com.intellij.psi.PsiReferenceService.Hints.NO_HINTS
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.testFramework.LightProjectDescriptor
import com.intellij.util.system.OS
import org.elixir_lang.PlatformTestCase
import org.elixir_lang.declaration.Uncertain
import org.elixir_lang.language_level.ElixirLanguageLevel
import org.elixir_lang.lowering.ElixirAst
import org.elixir_lang.psi.ElixirFile
import org.elixir_lang.psi.call.Call
import org.elixir_lang.psi.impl.call.body
import org.elixir_lang.reference.Callable
import org.elixir_lang.snapshot.LegElixirProjectDescriptor

/** The env [EnvIndex.at] gives at a use: the env a re-expansion of the file gives the use's node. */
class EnvIndexTest : PlatformTestCase() {
    private val holder: ProjectModules get() = ProjectModules.getInstance(project)

    override fun getProjectDescriptor(): LightProjectDescriptor = LegElixirProjectDescriptor

    override fun getTestDataPath(): String = "testData/org/elixir_lang"

    fun testEveryUseHasTheReexpansionsEnv_1_20_4() = assertEveryUseHasTheReexpansionsEnv(inputs("1.20.4"))

    fun testEveryUseHasTheReexpansionsEnv_1_11_4() = assertEveryUseHasTheReexpansionsEnv(inputs("1.11.4"))

    fun testADefmoduleCallGetsTheTopEnv() {
        val inputs = inputs("1.20.4")
        val file = file("top.ex", "defmodule A do\n  def f, do: :ok\nend\n")
        val index = holder.indexed(file, inputs).envs

        assertEquals(Env.empty(inputs.level, inputs.kernel), index.at(call(file, "defmodule A").textRange))
        assertEquals("Elixir.A", index.at(call(file, "def f").textRange).module)
    }

    fun testANodeAfterAnErrorGetsTheTopEnv() {
        val inputs = inputs("1.20.4")
        val file = file("after_error.ex", "defmodule A do\n  u()\nend\n\ndefmodule B do\n  def g, do: :ok\nend\n")
        assertTrue(holder.expansion(file, inputs).modules.single().ended.raises)

        assertEquals(Env.empty(inputs.level, inputs.kernel), holder.indexed(file, inputs).envs.at(call(file, "def g").textRange))
    }

    /** The call `expands` builds and expands itself is reported at the call of `expands`, before `expands` is. */
    fun testACallOfAMacroIsAMacrosWhateverTheMacroExpandsFirst() {
        val inputs = inputs("1.20.4")
        val file = file(
            "macros.ex",
            "defmodule Macros do\n  def given, do: 1\n\n  defmacro expands, do: Macro.expand({:given, [], []}, __CALLER__)\nend\n\n" +
                "defmodule M do\n  import Macros\n  def f, do: expands()\n  def g, do: String.upcase(\"a\")\nend\n",
        )
        val index = holder.indexed(file, inputs).envs

        assertTrue(index.expandedAsMacro(call(file, "expands()").textRange))
        assertFalse(index.expandedAsMacro(call(file, "String.upcase").textRange))
    }

    /**
     * A node after a stop, in the node the stopping statement is in, takes the env as it stood at the stop; one a nested
     * scope made is not in it. A module that raises ends its file, so each stop is in a file of its own.
     */
    fun testANodeAfterAStopTakesTheEnvAtTheStop() {
        val inputs = inputs("1.20.4")
        val byAlias = file(
            "by_alias.ex",
            "defmodule ByAlias do\n  def go(x) do\n    alias T, as: D\n    fn -> alias T, as: F end\n    1.f()\n    D.f(x)\n  end\nend\n",
        )
        val byImport = file(
            "by_import.ex",
            "defmodule T do\n  def h(y), do: y\nend\n\ndefmodule ByImport do\n  def go(x) do\n    import T\n    1.f()\n    h(x)\n  end\nend\n",
        )
        val inBody = file("in_body.ex", "defmodule InBody do\n  alias T, as: E\n  1.f()\n  def late(x), do: E.f(x)\nend\n")
        val inIf = file(
            "in_if.ex",
            "defmodule InIf do\n  def go(x) do\n    alias T, as: D\n    if x do\n      alias T, as: G\n      1.f()\n    end\n\n    D.f(x)\n  end\nend\n",
        )

        assertEquals("aliases [Elixir.D] imports []", directives(byAlias, "D.f(x)", inputs))
        assertEquals("aliases [] imports [Elixir.T]", directives(byImport, "h(x)", inputs))
        assertEquals("aliases [Elixir.E] imports []", directives(inBody, "E.f(x)", inputs))
        assertEquals("aliases [Elixir.D] imports []", directives(inIf, "D.f(x)", inputs))
    }

    fun testAStopInAUsesOutput_1_20_4() = assertAStopInAUsesOutput("1.20.4")

    fun testAStopInAUsesOutput_1_11_4() = assertAStopInAUsesOutput("1.11.4")

    private fun assertAStopInAUsesOutput(version: String) =
        assertFollower("aliases [] imports [Elixir.String]", "import String; import S", version = version)

    fun testARaiseInAUsesOutput() = assertFollower("aliases [] imports [Elixir.String]", "import String; 1.f()")

    fun testAnAliasBeforeAStopInAUsesOutput() = assertFollower(
        "aliases [Elixir.D] imports []",
        "alias T, as: D; import S",
        follower = "def g(x), do: D.f(x)",
        at = "D.f(x)",
    )

    fun testAStopInANestedOutput_1_20_4() = assertAStopInANestedOutput("1.20.4")

    fun testAStopInANestedOutput_1_11_4() = assertAStopInANestedOutput("1.11.4")

    private fun assertAStopInANestedOutput(version: String) = assertFollower(
        "aliases [] imports [Elixir.String, Elixir.Integer]",
        "use V; unquote(helpers())",
        helpers = "import String; import S",
        version = version,
    )

    fun testAStopAfterANestedOutput() = assertFollower("aliases [] imports [Elixir.Integer]", "use V; import S")

    fun testAUnitAfterTheBodyStoppedLeavesItsEnvAlone() = assertFollower(
        "aliases [] imports [Elixir.Integer]",
        "import Integer; def f do import String; import S end; import S",
    )

    fun testADefBodyInAMacrosOutput() =
        assertFollower("aliases [] imports []", "def f do import String; import S end")

    fun testADefBodyInAMacrosOutputThenAStopInTheNextDef() {
        val inputs = inputs("1.20.4")
        val file = using("def f do import String; import S end", "def g do import S; trim(\" \") end; def h, do: upcase(\" \")")

        assertSIsStopped(file, inputs)
        assertEquals("aliases [] imports []", directives(file, "trim(\" \")", inputs))
        assertEquals("aliases [] imports []", directives(file, "upcase(\" \")", inputs))
    }

    fun testAFollowerInABranchAfterAStopKeepsTheBranch() {
        val inputs = inputs("1.20.4")
        val file = source("import Integer; if true do import String; import S; trim(\" \") end")

        assertSIsStopped(file, inputs)
        assertEquals("aliases [] imports [Elixir.String, Elixir.Integer]", directives(file, "trim(\" \")", inputs))
    }

    fun testAFollowerAfterANestedStopInABranch() {
        val inputs = inputs("1.20.4")
        val file = source(
            "import Integer; if true do import String; if true do import Float; import S end; trim(\" \") end; upcase(\" \")",
        )

        assertSIsStopped(file, inputs)
        assertEquals("aliases [] imports [Elixir.String, Elixir.Integer]", directives(file, "trim(\" \")", inputs))
        assertEquals("aliases [] imports [Elixir.Integer]", directives(file, "upcase(\" \")", inputs))
    }

    fun testAnIfInAUsesOutput_1_20_4() = assertAScopeInAUsesOutput("if true do import String; import S end", "1.20.4")

    fun testAnIfInAUsesOutput_1_11_4() = assertAScopeInAUsesOutput("if true do import String; import S end", "1.11.4")

    fun testACaseInAUsesOutput() = assertAScopeInAUsesOutput("case 1 do _ -> import String; import S end")

    fun testACondInAUsesOutput() = assertAScopeInAUsesOutput("cond do true -> import String; import S end")

    fun testAFnInAUsesOutput() = assertAScopeInAUsesOutput("_ = fn -> import String; import S end")

    fun testAForInAUsesOutput() = assertAScopeInAUsesOutput("for _ <- [1] do import String; import S end")

    fun testATryInAUsesOutput() = assertAScopeInAUsesOutput("try do import String; import S after :ok end")

    fun testAWithInAUsesOutput() = assertAScopeInAUsesOutput("with _ <- 1 do import String; import S end")

    fun testAReceiveInAUsesOutput() =
        assertAScopeInAUsesOutput("receive do _ -> import String; import S after 0 -> :ok end")

    private fun assertAScopeInAUsesOutput(construct: String, version: String = "1.20.4") =
        assertFollower("aliases [] imports [Elixir.Integer]", "import Integer; $construct", version = version)

    fun testACaseSubjectInAUsesOutputPassesOn() = assertFollower(
        "aliases [] imports [Elixir.String, Elixir.Integer]",
        "import Integer; case (import String; 1) do _ -> import Float; import S end",
    )

    fun testAStopInACaseSubjectInAUsesOutput() = assertFollower(
        "aliases [] imports [Elixir.String, Elixir.Integer]",
        "import Integer; case (import String; import S) do _ -> :ok end",
    )

    /**
     * A name whose own expression stops the expansion, as one that doesn't parse past it (`&uniq/`), is placed in the env
     * its enclosing node was entered in, after the `import` before it, with nothing uncertain; it isn't finished.
     */
    fun testANameItsOwnExpressionStopsAtIsPlacedWithNothingUncertain() {
        val inputs = inputs("1.20.4")
        val file = file("own_stop.ex", "defmodule A do\n  def go do\n    import String, only: [trim: 1]\n    &uniq/\n  end\nend\n")
        val envs = holder.indexed(file, inputs).envs
        val name = uniqRange(file)
        val placed = envs.placed(name)

        assertNull(placed.uncertain)
        assertEquals(listOf("Elixir.String"), placed.env.functions.map { it.module }.filter { it != "Elixir.Kernel" })
        assertFalse(envs.finished(name))
    }

    /*
     * A capture that raises before it expands any of its operands, as `&(uniq)` does on the capture, leaves what it holds
     * in the env the capture was entered in, after the `import` before it, with nothing uncertain. Once a remote capture's
     * module part is expanded, a raise after it leaves the name past a stop.
     */

    fun testANameInABareCaptureIsPlacedWithNothingUncertain() = assertPlacedInTheCapturesEnv("&(uniq)")

    fun testANameInABlockCaptureIsPlacedWithNothingUncertain() = assertPlacedInTheCapturesEnv("&(uniq; 1)")

    fun testANameBeforeAnArityAbove255IsPlacedWithNothingUncertain() = assertPlacedInTheCapturesEnv("&uniq/256")

    fun testANameInACallWithAGapIsPlacedWithNothingUncertain() = assertPlacedInTheCapturesEnv("&uniq(&2)")

    fun testANameInANestedCaptureInARemoteCapturesModuleIsPlacedWithNothingUncertain() =
        assertPlacedInTheCapturesEnv("&(&Mod.uniq/1).f(&1)")

    fun testANameAfterANestedCaptureIsPlacedWithNothingUncertain() = assertPlacedInTheCapturesEnv("&[&(&1), uniq]")

    fun testANameAfterAnArgumentBelowOneIsPlacedWithNothingUncertain() = assertPlacedInTheCapturesEnv("&[&0, uniq]")

    fun testANameInACaptureOfSuperWithoutAnOverridableIsPlacedWithNothingUncertain() =
        assertPlacedInTheCapturesEnv("&super(uniq)")

    fun testANameInACallOfSuperWithoutAnOverridableIsPlacedWithNothingUncertain() =
        assertPlacedInTheCapturesEnv("super(uniq)")

    fun testANameInACaptureInAGuardIsPlacedWithNothingUncertain() {
        val inputs = inputs("1.20.4")
        val file = file("guard.ex", "defmodule A do\n  def go(x) when &(uniq) do\n    x\n  end\nend\n")

        assertNull(holder.indexed(file, inputs).envs.placed(uniqRange(file)).uncertain)
    }

    fun testANameInACaseInAGuardIsPlacedWithNothingUncertain() {
        val inputs = inputs("1.20.4")
        val file = file("guard_case.ex", "defmodule A do\n  def go(x) when case(uniq, do: (_ -> true)) do\n    x\n  end\nend\n")

        assertNull(holder.indexed(file, inputs).envs.placed(uniqRange(file)).uncertain)
    }

    fun testANameInADirectiveInAPatternIsPlacedWithNothingUncertain() {
        val inputs = inputs("1.20.4")
        val file = file("directive_match.ex", "defmodule A do\n  def go do\n    alias(uniq) = 1\n  end\nend\n")

        assertNull(holder.indexed(file, inputs).envs.placed(uniqRange(file)).uncertain)
    }

    fun testANameInACallWithoutCaptureArgumentsIsPlacedWithNothingUncertain() = assertPlacedInTheCapturesEnv("&uniq(1)")

    fun testANameAfterAnAmbiguousImportIsPlacedWithNothingUncertain() {
        val inputs = inputs("1.20.4")
        val file = file(
            "ambiguous.ex",
            "defmodule M1 do\n  def uniq(x), do: x\nend\n\ndefmodule M2 do\n  def uniq(x), do: x\nend\n\n" +
                "defmodule A do\n  def go do\n    import M1\n    import M2\n    &uniq/1\n  end\nend\n",
        )
        val placed = holder.indexed(file, inputs).envs.placed(lastUniqRange(file))

        assertNull(placed.uncertain)
        assertEquals(listOf("Elixir.M2", "Elixir.M1"), placed.env.functions.map { it.module }.filter { it != "Elixir.Kernel" })
    }

    fun testANameInACaptureOfALocalOutsideAFunctionIsPlacedWithNothingUncertain() {
        val inputs = inputs("1.20.4")
        val file = file("module_body_capture.ex", "defmodule A do\n  import String, only: [trim: 1]\n  _ = &uniq/1\nend\n")
        val placed = holder.indexed(file, inputs).envs.placed(uniqRange(file))

        assertNull(placed.uncertain)
        assertEquals(listOf("Elixir.String"), placed.env.functions.map { it.module }.filter { it != "Elixir.Kernel" })
    }

    fun testANameInARemoteCaptureWithAGapIsPlacedPastAStop() {
        val inputs = inputs("1.20.4")
        val file = file("remote_gap.ex", "defmodule A do\n  def go do\n    &Mod.uniq(&2)\n  end\nend\n")

        assertEquals(Uncertain.STOP, holder.indexed(file, inputs).envs.placed(uniqRange(file)).uncertain)
    }

    /** A statement after a capture that raised before its operands is past a stop, as after any raise. */
    fun testANameAfterACaptureThatRaisedBeforeItsOperandsIsPlacedPastAStop() {
        val inputs = inputs("1.20.4")
        val file = file("after_capture.ex", "defmodule A do\n  def go do\n    &(other)\n    uniq\n  end\nend\n")

        assertEquals(Uncertain.STOP, holder.indexed(file, inputs).envs.placed(uniqRange(file)).uncertain)
    }

    /*
     * A clause after one the expander can't run is expanded from the env before the construct, as Elixir expands it: it
     * sees its own `alias` and not the `import String` of the clause before.
     */

    fun testACaseClauseAfterAStoppedOneReadsItsOwnEnv() = assertALaterClauseReadsItsOwnEnv("case x do\n  1 ->\n    §S\n  _ ->\n    §L\nend")

    fun testACaseClauseBetweenStoppedOnesReadsItsOwnEnv() =
        assertALaterClauseReadsItsOwnEnv("case x do\n  1 ->\n    §S\n  2 ->\n    §L\n  _ ->\n    §S\nend")

    fun testACondClauseAfterAStoppedOneReadsItsOwnEnv() = assertALaterClauseReadsItsOwnEnv("cond do\n  x == 1 ->\n    §S\n  true ->\n    §L\nend")

    fun testAReceiveClauseAfterAStoppedOneReadsItsOwnEnv() =
        assertALaterClauseReadsItsOwnEnv("receive do\n  1 ->\n    §S\n  _ ->\n    §L\nend")

    fun testAReceivesAfterReadsItsOwnEnvAfterAStoppedClause() =
        assertALaterClauseReadsItsOwnEnv("receive do\n  _ ->\n    §S\nafter\n  0 ->\n    §L\nend")

    fun testARescueAfterAStoppedDoReadsItsOwnEnv() =
        assertALaterClauseReadsItsOwnEnv("try do\n  §S\nrescue\n  _e in RuntimeError ->\n    §L\nend")

    fun testACatchAfterAStoppedDoReadsItsOwnEnv() = assertALaterClauseReadsItsOwnEnv("try do\n  §S\ncatch\n  _k, _v ->\n    §L\nend")

    fun testATrysElseAfterAStoppedDoReadsItsOwnEnv() = assertALaterClauseReadsItsOwnEnv("try do\n  §S\nelse\n  _v ->\n    §L\nend")

    fun testATrysAfterReadsItsOwnEnvAfterAStoppedDo() = assertALaterClauseReadsItsOwnEnv("try do\n  §S\nafter\n  §L\nend")

    fun testARescueClauseAfterAStoppedOneReadsItsOwnEnv() = assertALaterClauseReadsItsOwnEnv(
        "try do\n  :ok\nrescue\n  ArgumentError ->\n    §S\n  _e in RuntimeError ->\n    §L\nend",
    )

    fun testAnIfsDoReadsItsOwnEnvAfterAStoppedElse() = assertALaterClauseReadsItsOwnEnv("if x do\n  §L\nelse\n  §S\nend")

    /** `if` expands its `else` first, so a stop in its `do` comes after it. */
    fun testAnIfsElseReadsItsOwnEnvBesideAStoppedDo() = assertALaterClauseReadsItsOwnEnv("if x do\n  §S\nelse\n  §L\nend")

    fun testAnUnlesssElseReadsItsOwnEnvAfterAStoppedDo() = assertALaterClauseReadsItsOwnEnv("unless x do\n  §S\nelse\n  §L\nend")

    fun testAnFnClauseAfterAStoppedOneReadsItsOwnEnv() = assertALaterClauseReadsItsOwnEnv("fn\n  1 ->\n    §S\n  _ ->\n    §L\nend")

    fun testAWithsElseClauseAfterAStoppedOneReadsItsOwnEnv() = assertALaterClauseReadsItsOwnEnv(
        "with {:ok, y} <- x do\n  y\nelse\n  1 ->\n    §S\n  _ ->\n    §L\nend",
    )

    fun testAWithsElseAfterAStoppedDoReadsItsOwnEnv() =
        assertALaterClauseReadsItsOwnEnv("with {:ok, _y} <- x do\n  §S\nelse\n  _ ->\n    §L\nend")

    fun testAWithsElseAfterAStoppedMatchReadsItsOwnEnv() = assertALaterClauseReadsItsOwnEnv(
        "with {:ok, y} <- (\n       §S\n     ) do\n  y\nelse\n  _ ->\n    §L\nend",
    )

    fun testAWithsElseAfterAStoppedExpressionBetweenItsMatchesReadsItsOwnEnv() = assertALaterClauseReadsItsOwnEnv(
        "with z = (\n       §S\n     ),\n     {:ok, y} <- z do\n  y\nelse\n  _ ->\n    §L\nend",
    )

    fun testAForsReduceClauseAfterAStoppedOneReadsItsOwnEnv() = assertALaterClauseReadsItsOwnEnv(
        "for _y <- x, reduce: 0 do\n  1 ->\n    §S\n  _acc ->\n    §L\nend",
    )

    fun testACaseClauseAfterAnUnmodelledMacroReadsItsOwnEnv() =
        assertALaterClauseReadsItsOwnEnv("case x do\n  1 ->\n    §S\n  _ ->\n    §L\nend", OPAQUE)

    fun testARescueAfterAnUnmodelledMacroReadsItsOwnEnv() =
        assertALaterClauseReadsItsOwnEnv("try do\n  §S\nrescue\n  _e in RuntimeError ->\n    §L\nend", OPAQUE)

    fun testAnFnClauseAfterAnUnmodelledMacroReadsItsOwnEnv() =
        assertALaterClauseReadsItsOwnEnv("fn\n  1 ->\n    §S\n  _ ->\n    §L\nend", OPAQUE)

    /** A `with`'s `do` runs after its matches, so a stop in one is before it. */
    fun testAWithsDoAfterAStoppedMatchIsPastTheStop() = assertPlacedInF(
        "STOP aliases [] imports [String] requires [Application, Kernel, String]",
        "with {:ok, _y} <- (\n       §S\n     ) do\n  uniq\nelse\n  _ ->\n    :error\nend",
    )

    /** Elixir expands no clause after one it raises in. */
    fun testACaseClauseAfterOneThatRaisesIsPastTheStop() = assertPlacedInF(
        "STOP aliases [] imports [String] requires [Application, Kernel, String]",
        "case x do\n  1 ->\n    import String\n    %Nope.Missing{}\n  _ ->\n    uniq\nend",
    )

    fun testAStatementAfterACaseWithAStoppedClauseIsPastTheStop() = assertPlacedInF(
        "STOP aliases [] imports [] requires [Application, Kernel]",
        "case x do\n  1 ->\n    §S\n  _ ->\n    :ok\nend\nuniq",
    )

    /*
     * A blank line, which the run enters nothing at: in another clause than the stop's it reads the env the construct was
     * entered in, and in the stop's own the env at the stop.
     */

    fun testABlankLineInATrysAfterIsNotPastAStopInItsDo() =
        assertPlacedInF(CONSTRUCTS_ENV, "try do\n  §S\nafter\n  ‸\n  :ok\nend")

    fun testABlankLineInAnIfsElseIsNotPastAStopInItsDo() =
        assertPlacedInF(CONSTRUCTS_ENV, "if x do\n  §S\nelse\n  ‸\n  :ok\nend")

    fun testABlankLineInAnUnlesssElseIsNotPastAStopInItsDo() =
        assertPlacedInF(CONSTRUCTS_ENV, "unless x do\n  §S\nelse\n  ‸\n  :ok\nend")

    fun testABlankLineInAnUnlesssElseIsNotPastAStopInItsDo_1_19_5() =
        assertPlacedInF(CONSTRUCTS_ENV, "unless x do\n  §S\nelse\n  ‸\n  :ok\nend", "1.19.5")

    fun testABlankLineInAnIfInALaterClauseIsNotPastAStopInTheFirst() =
        assertPlacedInF(CONSTRUCTS_ENV, "case x do\n  1 ->\n    §S\n  _ ->\n    if x do\n      ‸\n      :ok\n    end\nend")

    fun testABlankLineInALaterClauseIsNotPastAStopInAnIfInTheFirst() =
        assertPlacedInF(CONSTRUCTS_ENV, "case x do\n  1 ->\n    if x do\n      §S\n    end\n  _ ->\n    ‸\n    :ok\nend")

    fun testABlankLineAfterAStopInItsCaseClauseReadsTheEnvAtTheStop() = assertPlacedInF(
        "STOP aliases [W: C] imports [] requires [Application, Kernel]",
        "case x do\n  1 ->\n    alias C, as: W\n    ~D[2024-01-01 C]\n    ‸\n  _ ->\n    :ok\nend",
    )

    fun testABlankLineAfterAStopInTheLastCaseClauseReadsTheEnvAtTheStop() = assertPlacedInF(
        "STOP aliases [W: C] imports [] requires [Application, Kernel]",
        "case x do\n  1 ->\n    :ok\n  _ ->\n    alias C, as: W\n    ~D[2024-01-01 C]\n    ‸\nend",
    )

    /** A macro's `case` is written at its call, so its clauses say nothing about where a blank line in an argument is. */
    fun testABlankLineInABlockAMacroPutsInALaterClauseIsPastAStopInTheFirst() = assertPlacedInF(
        "STOP aliases [] imports [String] requires [Application, Gen, Kernel, String]",
        "require Gen\nGen.m (import String; ~D[2024-01-01 C]) do\n  ‸\n  :ok\nend",
    )

    fun testABlockAMacroPutsInALaterClauseReadsItsOwnEnv() =
        assertPlacedInF("null aliases [] imports [] requires [Application, Gen, Kernel]", "require Gen\nGen.m (import String; ~D[2024-01-01 C]) do\n  uniq\nend")

    /*
     * A node that raises before the run enters any of its operands, as Elixir raises there before it expands one, leaves
     * what it holds in the env it was entered in, with nothing uncertain.
     */

    fun testAnArgumentOfAnUndefinedCallReadsTheCallsEnv() = assertPlacedInABody(CALLS_ENV, "missing(uniq)")

    fun testAnArgumentOfACallThatMayBeAnOperatorReadsTheCallsEnv() =
        assertPlacedInF("null aliases [] imports [] requires [Application, Kernel]", "foo = x\nfoo -uniq")

    fun testAnArgumentOfACallTwoModulesImportReadsTheCallsEnv() = assertPlacedIn(
        "null aliases [] imports [Two, One] requires [Application, Kernel, One, Two]",
        "defmodule One do\n  def both(x), do: x\nend\n\ndefmodule Two do\n  def both(x), do: x\nend\n\n" +
            "defmodule A do\n  import One\n  import Two\n  both(uniq)\nend\n",
    )

    fun testAnArgumentOfACallOfAMacroTheModuleAndAnImportDefineReadsTheCallsEnv() = assertPlacedIn(
        "null aliases [] imports [One] requires [Application, Kernel, One]",
        "defmodule One do\n  def both(x), do: x\nend\n\n" +
            "defmodule A do\n  import One\n  defmacro both(x), do: x\n  def go, do: both(uniq)\nend\n",
    )

    fun testTheNameOfADefmoduleAMatchHoldsReadsTheMatchsEnv() = assertPlacedInABody(CALLS_ENV, "defmodule(uniq, do: 1) = 1")

    fun testAnArgumentOfAnAttributeWithTwoReadsTheAttributesEnv() = assertPlacedInABody(CALLS_ENV, "@foo(uniq, 1)")

    fun testAnArgumentOfADefInAFunctionReadsTheDefsEnv() =
        assertPlacedInF("null aliases [] imports [] requires [Application, Kernel]", "def inner(uniq), do: 1")

    fun testTheDoOfATryWithNothingElseReadsTheTrysEnv() =
        assertPlacedInF("null aliases [] imports [] requires [Application, Kernel]", "try do\n  uniq\nend")

    fun testAMapUpdatedInAMatchReadsTheMatchsEnv() =
        assertPlacedInF("null aliases [] imports [] requires [Application, Kernel]", "%{uniq | a: 1} = %{a: 2}")

    fun testADefaultInAnFnClauseReadsTheFnsEnv() = assertPlacedInF(CONSTRUCTS_ENV, "fn x \\\\ uniq -> x end")

    fun testAnFnClauseAfterOneWithADefaultIsPastTheStop() =
        assertPlacedInF("STOP aliases [] imports [] requires [Application, Kernel]", "fn\n  x \\\\ 1 -> x\n  _ -> uniq\nend")

    fun testACaseClauseWithTwoArgumentsReadsTheCasesEnv() = assertPlacedInF(CONSTRUCTS_ENV, "case x do\n  a, b -> uniq\nend")

    fun testACaseClauseAfterOneWithTwoArgumentsIsPastTheStop() = assertPlacedInF(
        "STOP aliases [] imports [] requires [Application, Kernel]",
        "case x do\n  a, b -> a\n  _ -> uniq\nend",
    )

    fun testACondsElseReadsTheCondsEnv() = assertPlacedInF(CONSTRUCTS_ENV, "cond do\n  true -> :ok\nelse\n  uniq\nend")

    fun testAnOptionAfterACondsElseIsPastTheStop() = assertPlacedInF(
        "STOP aliases [] imports [] requires [Application, Kernel]",
        "cond do\n  true -> :ok\nelse\n  :a\nafter\n  uniq\nend",
    )

    /** `case` expands its subject before it reads its options, and `cond` has none. */
    fun testACasesOptionsThatArentAListArePastTheStop() =
        assertPlacedInF("STOP aliases [] imports [] requires [Application, Kernel]", "case 1, uniq")

    fun testACondsOptionsThatArentAListReadTheCondsEnv() = assertPlacedInF(CONSTRUCTS_ENV, "cond(uniq)")

    /** An option that is no pair is one no clause of Elixir's takes. */
    fun testATrysOptionThatIsntAPairReadsTheTrysEnv() = assertPlacedInF(CONSTRUCTS_ENV, "try([uniq, do: 1])")

    /** A map in a match raises at a key written twice once its pairs are expanded. */
    fun testASpaceInAMapThatRepeatsAKeyIsPastTheStop() =
        assertPlacedInABody("STOP aliases [] imports [String] requires [Application, Kernel, String]", "%{a: 1, ‸ a: 2} = %{a: 2}")

    fun testAnInvalidModuleNameReadsItsOwnEnv() =
        assertPlacedIn("null aliases [] imports [] requires [Application, Kernel]", "defmodule \"uniq\" do\nend\n\n:ok\n")

    /** From 1.13 Elixir compiles each module of a file of only modules directly, and expands no `defmodule` call. */
    fun testAnInvalidModuleNameInAFileOfOnlyModulesIsUnreached() =
        assertPlacedIn("UNREACHED aliases [] imports [] requires [Application, Kernel]", "defmodule \"uniq\" do\nend\n")

    fun testAnInvalidModuleNameInAFileOfOnlyModulesReadsItsOwnEnvBefore1_13() =
        assertPlacedIn("null aliases [] imports [] requires [Application, Kernel, Kernel.Typespec]", "defmodule \"uniq\" do\nend\n", "1.11.4")

    fun testAnArgumentOfACapturedUndefinedCallReadsTheCapturesEnv_1_15_7() =
        assertPlacedInABody(OLD_CALLS_ENV, "_ = &missing(uniq, &1)", version = "1.15.7")

    fun testAnArgumentOfACapturedUndefinedCallReadsTheCapturesEnv_1_16_0() =
        assertPlacedInABody(OLD_CALLS_ENV, "_ = &missing(uniq, &1)", version = "1.16.0")

    /** A capture raises at what it can't capture before it expands what it holds, or once it expanded a remote capture's module. */
    fun testWhatACaptureThatRaisesHoldsReadsTheCapturesEnv() {
        val past = "STOP aliases [] imports [String] requires [Application, Kernel, String]"
        val captures = listOf(
            "&(uniq; 2)" to CALLS_ENV,
            "&(1; uniq)" to past,
            "&(uniq)" to CALLS_ENV,
            "&uniq/1" to CALLS_ENV,
            "&uniq/256" to CALLS_ENV,
            "&uniq.reverse/256" to CALLS_ENV,
            "&[&1, &(uniq(&2))]" to CALLS_ENV,
            "&[&0, uniq]" to CALLS_ENV,
            "&foo(uniq)" to CALLS_ENV,
            "&foo(&2, uniq)" to CALLS_ENV,
            "&(&:lists.reverse/1).f(&1, uniq)" to CALLS_ENV,
            "&:lists.reverse(&2, uniq)" to past,
            "m = :lists\n  &m.reverse(&2, uniq)" to past,
        )
        val read = captures.mapIndexed { index, (capture, _) -> capture to placedInABody(capture, fileName = "$name$index.ex") }

        assertEquals(captures.joinToString("\n"), read.joinToString("\n"))
    }

    fun testAnArgumentAMacroPutsAfterACallThatRaisesIsPastTheStop() =
        assertMacrosArgument("STOP $GENS", "(unquote(a); foo(); unquote(b))", "Gen.m(1, uniq)")

    fun testAnArgumentAMacroPutsAfterACallWithAnArgumentThatRaisesIsPastTheStop() =
        assertMacrosArgument("STOP $GENS", "(unquote(a); foo(bar(1)); unquote(b))", "Gen.m(1, uniq)")

    fun testAnArgumentAMacroPutsInACallThatRaisesReadsTheCallsEnv() =
        assertMacrosArgument("null $GENS", "foo(unquote(a), unquote(b))", "Gen.m(1, uniq)")

    fun testAnArgumentAnImportedMacroPutsInACallThatRaisesReadsTheCallsEnv() = assertMacrosArgument(
        "null aliases [] imports [] requires [Application, Gen, Kernel]",
        "foo(unquote(a), unquote(b))",
        "import Gen\n  m(1, uniq)",
    )

    fun testABlockAMacroPutsInACallThatRaisesReadsTheEnvAfterTheMacrosImport() = assertMacrosArgument(
        "null aliases [] imports [String] requires [Application, Gen, Kernel, String]",
        "(import String; missing(unquote(a), unquote(b)))",
        "Gen.m 1 do\n    uniq\n  end",
        "a, do: b",
    )

    fun testWhatIsPipedToCallsThatRaiseReadsThePipesEnv() = assertPlacedInABody(CALLS_ENV, "uniq |> foo() |> bar()")

    /** What is after the first expression of a block may be in another env than the block's. */
    fun testTheSecondExpressionOfAnUndefinedCallsBlockIsPastTheStop() = assertPlacedInABody(
        "STOP aliases [] imports [String] requires [Application, Kernel, String]",
        "missing do\n    alias A.B\n    uniq\n  end",
    )

    /** An alias or import that an argument gives is in scope in the arguments after it. */
    fun testAnArgumentAfterADirectiveInAnUndefinedCallIsPastTheStop() {
        val past = "STOP aliases [] imports [String] requires [Application, Kernel, String]"
        val calls = listOf(
            "missing(alias(A.B), uniq)" to past,
            "missing(import(A.B), uniq)" to past,
            "missing(require(A.B, as: C), uniq)" to past,
            "missing(use(A.B), uniq)" to past,
            "missing([alias(A.B)], %{a: uniq})" to past,
            "missing((alias(A.B); 1), uniq)" to past,
            "missing({alias(A.B), uniq})" to past,
            "missing(uniq = alias(A.B))" to past,
            "for(uniq <- alias(A.B))" to past,
            "missing(defmodule(B, do: 1), uniq)" to past,
            "missing(defprotocol(B, do: 1), uniq)" to past,
            "missing(Kernel.defmodule(B, do: 1), uniq)" to past,
            "missing(Kernel.use(A.B), uniq)" to past,
            "missing(A.B |> alias(), uniq)" to past,
            "missing(A.B |> alias, uniq)" to past,
            "missing(B |> Kernel.defmodule(do: 1), uniq)" to past,
            "missing(uniq, alias(A.B))" to CALLS_ENV,
            "missing([uniq, alias(A.B)])" to CALLS_ENV,
            "missing(alias(A.B) = uniq)" to CALLS_ENV,
            "missing(alias(uniq, as: C), 1)" to CALLS_ENV,
            "missing(foo(1), uniq)" to CALLS_ENV,
            "missing(use(1, 2, 3), uniq)" to CALLS_ENV,
            "missing(A.use(1), uniq)" to CALLS_ENV,
        )
        val read = calls.mapIndexed { index, (call, _) -> call to placedInABody(call, fileName = "$name$index.ex") }

        assertEquals(calls.joinToString("\n"), read.joinToString("\n"))
    }

    /** [construct]'s `§L` clause, with [stop] in its `§S` one, reads as Elixir does before, after and without its `alias`. */
    private fun assertALaterClauseReadsItsOwnEnv(construct: String, stop: String = UNPORTED) {
        val alias = "alias C, as: W"
        val read = listOf("before" to "uniq\n$alias", "after" to "$alias\nuniq", "alone" to "uniq").joinToString("\n") { (name, later) ->
            val file = file("$name.ex", inF(fill(construct, "§L", later), stop))
            val envs = holder.indexed(file, inputs("1.20.4")).envs

            "$name: entered ${envs.entered(uniqRange(file))} ${placed(envs, uniqRange(file))}"
        }

        assertEquals(
            "before: entered true $CONSTRUCTS_ENV\n" +
                "after: entered true null aliases [W: C] imports [] requires [Application, Kernel]\n" +
                "alone: entered true $CONSTRUCTS_ENV",
            read,
        )
    }

    /** What [placed] gives in the module body [body], after an `import String`, at `‸`, an empty range, or else at `uniq`. */
    private fun assertPlacedInABody(expected: String, body: String, version: String = "1.20.4") =
        assertEquals(expected, placedInABody(body, version))

    private fun placedInABody(body: String, version: String = "1.20.4", fileName: String = "$name.ex"): String =
        placedIn("defmodule A do\n  import String, only: [trim: 1]\n  $body\nend\n", version, fileName)

    /** What [placed] gives in the module body [call], a call of `Gen.m`, whose [parameters] its `quote` of [output] unquotes. */
    private fun assertMacrosArgument(expected: String, output: String, call: String, parameters: String = "a, b") = assertPlacedIn(
        expected,
        "defmodule Gen do\n  defmacro m($parameters), do: quote(do: $output)\nend\n\n" +
            "defmodule A do\n  require Gen\n  $call\nend\n",
    )

    /** What [placed] gives in [body], `f/1`'s, with [UNPORTED] at its `§S`, at `‸`, an empty range, or else at `uniq`. */
    private fun assertPlacedInF(expected: String, body: String, version: String = "1.20.4") =
        assertPlacedIn(expected, inF(body, UNPORTED), version)

    /** What [placed] gives in [text] at `‸`, an empty range, or else at `uniq`. */
    private fun assertPlacedIn(expected: String, text: String, version: String = "1.20.4") =
        assertEquals(expected, placedIn(text, version))

    private fun placedIn(text: String, version: String, fileName: String = "$name.ex"): String {
        val caret = text.indexOf('‸')
        val file = file(fileName, text.replace("‸", ""))
        val range = if (caret >= 0) TextRange(caret, caret) else uniqRange(file)

        return placed(holder.indexed(file, inputs(version)).envs, range)
    }

    /** The uncertainty [envs] gives [range], and what its env aliases, imports beside `Kernel`, and requires. */
    private fun placed(envs: EnvIndex, range: TextRange): String {
        val placed = envs.placed(range)
        fun name(module: String) = module.removePrefix("Elixir.")

        return "${placed.uncertain} aliases ${placed.env.aliases.map { "${name(it.alias)}: ${name(it.module)}" }} " +
            "imports ${placed.env.functions.map { name(it.module) }.filter { it != "Kernel" }} " +
            "requires ${placed.env.requires.map(::name).sorted()}"
    }

    /** `f/1`, of [body] with [stop] at its `§S`, in a file with the modules a stop names. */
    private fun inF(body: String, stop: String): String =
        "$C\ndefmodule A do\n  def f(x) do\n${fill(body, "§S", stop).prependIndent("    ")}\n  end\nend\n"

    /** [template] with [statements] at each line that is [marker], indented as it is. */
    private fun fill(template: String, marker: String, statements: String): String =
        template.lines().joinToString("\n") { line ->
            if (line.trim() == marker) statements.prependIndent(line.substringBefore(marker)) else line
        }

    /** `uniq` in [capture], written in `A.go` after `import String`, is placed in that env with nothing uncertain. */
    private fun assertPlacedInTheCapturesEnv(capture: String) {
        val inputs = inputs("1.20.4")
        val file = file(
            "capture.ex",
            "defmodule A do\n  def go do\n    import String, only: [trim: 1]\n    $capture\n  end\nend\n",
        )
        val placed = holder.indexed(file, inputs).envs.placed(uniqRange(file))

        assertNull(placed.uncertain)
        assertEquals(listOf("Elixir.String"), placed.env.functions.map { it.module }.filter { it != "Elixir.Kernel" })
        assertEquals("go" to 0, placed.env.function?.let { it.name to it.arity })
    }

    /** The range of the last `uniq` written in [file]. */
    private fun lastUniqRange(file: ElixirFile): TextRange = TextRange.from(file.text.lastIndexOf("uniq"), "uniq".length)

    /** The range of the first `uniq` written in [file]. */
    private fun uniqRange(file: ElixirFile): TextRange = TextRange.from(file.text.indexOf("uniq"), "uniq".length)

    fun testCertainAtIsNullAfterAStop() {
        val inputs = inputs("1.20.4")
        val file = file("reached_after_stop.ex", "defmodule A do\n  def go(x) do\n    T.h(x)\n    1.f()\n    D.f(x)\n  end\nend\n")
        val index = holder.indexed(file, inputs).envs
        val before = call(file, "T.h(x)").textRange

        assertEquals(index.at(before), index.certainAt(before))
        assertNull(index.certainAt(call(file, "D.f(x)").textRange))
    }

    fun testCertainAtIsNullInsideAStoppedNode() {
        val inputs = inputs("1.20.4")
        val file = file("reached_inside_stopped.ex", "defmodule A do\n  def go do\n    defstruct(a: B.f())\n  end\nend\n")

        assertNull(holder.indexed(file, inputs).envs.certainAt(call(file, "B.f()").textRange))
    }

    fun testCertainAtIsNullAfterAnEnteredNodeInAStoppedOne() {
        val inputs = inputs("1.20.4")
        val file = file(
            "reached_after_entered.ex",
            "defmodule A do\n  @adapter System.get_env(\"A\")\n  def go, do: @adapter.call(B.f())\nend\n",
        )

        assertNull(holder.indexed(file, inputs).envs.certainAt(call(file, "B.f()").textRange))
    }

    fun testARangeAfterAStopHoldsFromTheStop() = assertPast("~D[2024-01-01 C]", "~D[2024-01-01 C]", "$UNPORTED\nlate = [uniq]")

    fun testARangeAfterACallThatCannotBeExpandedHoldsFromTheCall() = assertPast("C.o()", "C.o()", "$OPAQUE\nlate = [uniq]")

    fun testARangeAfterANodeThatStoppedWithNoEnvRecordedHoldsFromThatNode() =
        assertPast("{~D[2024-01-01 C], 1},", "~D[2024-01-01 C], 1},", "[\n  {~D[2024-01-01 C], 1},\n  uniq\n]")

    fun testARangeWithNothingUncertainHoldsFromNowhere() = assertPast(null, null, "x = [uniq]")

    /** In [body], `f/1`'s, [EnvIndex.placed] reads `uniq` in an env that holds from [from], after the stop or call at [at]. */
    private fun assertPast(from: String?, at: String?, body: String) {
        val file = file("$name.ex", inF(body, ""))
        val placed = holder.indexed(file, inputs("1.20.4")).envs.placed(uniqRange(file))
        fun written(offset: Int?) = offset?.let { file.text.substring(it).lineSequence().first() }

        assertEquals(from to at, written(placed.from) to written(placed.at))
    }

    /** The aliases and the imports other than `Kernel`'s in the env at the call in [file] that starts with [prefix]. */
    private fun directives(file: ElixirFile, prefix: String, inputs: ProjectModules.Inputs): String {
        val env = holder.indexed(file, inputs).envs.at(call(file, prefix).textRange)

        return "aliases ${env.aliases.map { it.alias }} imports ${env.functions.map { it.module }.filter { it != "Elixir.Kernel" }}"
    }

    /** Asserts [expected] from [directives] at [at] in [follower], after a `use` whose output is [output]. */
    private fun assertFollower(
        expected: String,
        output: String,
        follower: String = "def g, do: trim(\" \")",
        at: String = "trim(\" \")",
        helpers: String? = null,
        version: String = "1.20.4",
    ) {
        val inputs = inputs(version)
        val file = using(output, follower, helpers)

        if ("import S" in output || "import S" in helpers.orEmpty()) assertSIsStopped(file, inputs)
        assertEquals(expected, directives(file, at, inputs))
    }

    private fun assertSIsStopped(file: ElixirFile, inputs: ProjectModules.Inputs) {
        val s = holder.expansion(file, inputs).modules.single { it.module == "Elixir.S" }

        assertTrue("${s.ended}", s.ended is ExpansionResult.Ended.Stopped)
    }

    private fun using(output: String, follower: String, helpers: String? = null): ElixirFile = file(
        "$name.ex",
        "$S\n$V\ndefmodule U do\n  ${helpers?.let { "defp helpers, do: quote(do: ($it))" }.orEmpty()}\n" +
            "  defmacro __using__(_) do\n    quote do\n      $output\n    end\n  end\nend\n" +
            "defmodule M do\n  use U\n  $follower\nend\n",
    )

    private fun source(body: String): ElixirFile = file("$name.ex", "$S\ndefmodule M do\n  $body\nend\n")

    private fun assertEveryUseHasTheReexpansionsEnv(inputs: ProjectModules.Inputs) {
        val files = listOf("psi/callable_declaration", "snapshot/inputs").flatMap { directory ->
            val root = myFixture.copyDirectoryToProject(directory, directory)
            val files = mutableListOf<ElixirFile>()
            VfsUtilCore.iterateChildrenRecursively(root, null) { virtualFile ->
                (PsiManager.getInstance(project).findFile(virtualFile) as? ElixirFile)?.let(files::add)
                true
            }
            files
        }
        val uses = files.flatMap { file -> uses(file).map { file to it } }
        val differing = uses.filter { (file, use) ->
            holder.indexed(file, inputs).envs.at(use.textRange) != reexpanded(file, use.textRange, inputs)
        }

        assertEquals("", differing.joinToString("\n") { (file, use) -> "${file.name} ${use.textRange} `${use.text}`" })
        assertTrue("${uses.size} uses", uses.size > 200)
    }

    /**
     * The env of the innermost node containing [range] that an expansion of [file] stopping at [range] enters. Where the
     * expansion doesn't reach [range], and the last node it entered before [range] in that one stopped, as at an error
     * that ends the module, the env at that stop, as [testANodeAfterAStopTakesTheEnvAtTheStop] pins; otherwise, where
     * [range] is in a module-defining call's body the run never entered ([inBodyNeverEntered]) and that module wasn't
     * left uncompiled, the top env.
     */
    private fun reexpanded(file: ElixirFile, range: TextRange, inputs: ProjectModules.Inputs): Env {
        var innermost: Pair<TextRange, Env>? = null
        var reached = false
        val entered = LinkedHashMap<TextRange, Env>()
        val stopped = mutableMapOf<TextRange, Expansion.Stop>()
        val stopEnv = mutableMapOf<TextRange, Env?>()
        val uncompiled = mutableSetOf<TextRange>()
        val observer = object : ExpansionObserver {
            override fun entering(node: ElixirAst, state: ExState, env: Env) {
                val origin = node.meta.origin
                entered.putIfAbsent(origin, env)
                if (origin.contains(range)) {
                    val current = innermost?.first
                    if (current == null || (current != origin && current.contains(origin))) innermost = origin to env
                    if (origin == range) throw Reached()
                }
            }

            override fun left(node: ElixirAst, expansion: Expansion) {
                if (expansion !is Expansion.Stop) return
                val origin = node.meta.origin
                if (stopped.getOrPut(origin) { expansion } === expansion) stopEnv[origin] = expansion.envAtStop
            }

            override fun uncompiled(defmodule: ElixirAst, body: ElixirAst) {
                uncompiled += defmodule.meta.origin
            }
        }
        try {
            holder.observe(file, inputs, observer)
        } catch (_: Reached) {
            reached = true
        }

        val container = innermost ?: return Env.empty(inputs.level, inputs.kernel)
        if (reached) return container.second

        var before: TextRange? = null
        entered.keys
            .filter { container.first.contains(it) && it != container.first && it.endOffset <= range.startOffset }
            .sortedWith(compareBy<TextRange> { it.startOffset }.thenByDescending { it.endOffset })
            .forEach { if (before?.contains(it) != true) before = it }

        return before?.takeIf { it in stopped }?.let { stopEnv[it] ?: entered[it] }
            ?: Env.empty(inputs.level, inputs.kernel).takeIf {
                container.first !in uncompiled && inBodyNeverEntered(file, container.first, range)
            }
            ?: container.second
    }

    /**
     * Whether [range] is in the body of the `defmodule`, `defimpl` or `defprotocol` call at [container], the innermost
     * node the run entered, so it never entered that body, as at a `defimpl` the leg's Elixir raises at.
     */
    private fun inBodyNeverEntered(file: ElixirFile, container: TextRange, range: TextRange): Boolean {
        val call = PsiTreeUtil.findElementOfClassAtRange(
            file, container.startOffset, container.endOffset, Call::class.java
        )

        return call?.functionName() in MODULE_DEFINING && call?.body()?.textRange?.contains(range) == true
    }

    private class Reached : RuntimeException(null, null, false, false)

    private fun uses(file: ElixirFile): List<Call> {
        val uses = mutableListOf<Call>()
        file.accept(object : PsiRecursiveElementWalkingVisitor() {
            override fun visitElement(element: PsiElement) {
                super.visitElement(element)

                if (PsiReferenceService.getService().getReferences(element, NO_HINTS).any { it is Callable }) {
                    uses += element as Call
                }
            }
        })

        return uses
    }

    private fun file(name: String, text: String): ElixirFile = myFixture.addFileToProject(name, text) as ElixirFile

    private fun call(file: ElixirFile, prefix: String): Call {
        val offset = file.text.indexOf(prefix)
        var element: PsiElement? = file.findElementAt(offset)
        while (element != null && !(element is Call && element.textRange.startOffset == offset && element.text.startsWith(prefix))) {
            element = element.parent
        }

        return element as Call
    }

    private fun inputs(version: String) = ProjectModules.Inputs(ElixirLanguageLevel.of(version), legKernel, OS.CURRENT)

    private companion object {
        val MODULE_DEFINING = setOf("defmodule", "defimpl", "defprotocol")

        /** Stops in its body, at a sigil in a calendar the expander can't run. */
        const val S = "defmodule S do\n  ~D[2024-01-01 C]\nend"
        const val V = "defmodule V do\n  defmacro __using__(_) do\n    quote do\n      import Integer\n    end\n  end\nend"

        /** `C.o()` is a macro's call whose expansion isn't modelled; `Gen.m` puts its arguments in two clauses of a `case`. */
        const val C = "defmodule C do\n  def parse_date(s), do: Calendar.ISO.parse_date(s)\n\n" +
            "  defmacro o do\n    :erlang.system_info(:process_count)\n    :ok\n  end\nend\n\n" +
            "defmodule Gen do\n  defmacro m(a, do: b) do\n    quote do\n      case 1 do\n        1 -> unquote(a)\n" +
            "        _ -> unquote(b)\n      end\n    end\n  end\nend\n"

        /** A sigil in a calendar the expander can't run, as Elixir can. */
        const val UNPORTED = "import String\n~D[2024-01-01 C]"
        const val OPAQUE = "import String\nrequire C\nC.o()"

        const val CONSTRUCTS_ENV = "null aliases [] imports [] requires [Application, Kernel]"
        const val CALLS_ENV = "null aliases [] imports [String] requires [Application, Kernel, String]"
        const val OLD_CALLS_ENV = "null aliases [] imports [String] requires [Application, Kernel, Kernel.Typespec, String]"
        const val GENS = "aliases [] imports [] requires [Application, Gen, Kernel]"
    }
}
