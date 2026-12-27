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

    fun testAtReachedIsNullAfterAStop() {
        val inputs = inputs("1.20.4")
        val file = file("reached_after_stop.ex", "defmodule A do\n  def go(x) do\n    T.h(x)\n    1.f()\n    D.f(x)\n  end\nend\n")
        val index = holder.indexed(file, inputs).envs
        val before = call(file, "T.h(x)").textRange

        assertEquals(index.at(before), index.atReached(before))
        assertNull(index.atReached(call(file, "D.f(x)").textRange))
    }

    fun testAtReachedIsNullInsideAStoppedNode() {
        val inputs = inputs("1.20.4")
        val file = file("reached_inside_stopped.ex", "defmodule A do\n  def go do\n    quote(location: :other, do: B.f())\n  end\nend\n")

        assertNull(holder.indexed(file, inputs).envs.atReached(call(file, "B.f()").textRange))
    }

    fun testAtReachedIsNullAfterAnEnteredNodeInAStoppedOne() {
        val inputs = inputs("1.20.4")
        val file = file(
            "reached_after_entered.ex",
            "defmodule A do\n  @adapter System.get_env(\"A\")\n  def go, do: @adapter.call(B.f())\nend\n",
        )

        assertNull(holder.indexed(file, inputs).envs.atReached(call(file, "B.f()").textRange))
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

        /** Stops in its body: Elixir raises there, so nothing will port it as a success. */
        const val S = "defmodule S do\n  quote(location: :other, do: 1)\nend"
        const val V = "defmodule V do\n  defmacro __using__(_) do\n    quote do\n      import Integer\n    end\n  end\nend"
    }
}
