package org.elixir_lang.model.psi.function

import com.intellij.testFramework.LightProjectDescriptor
import org.elixir_lang.code_insight.destinationLine
import org.elixir_lang.code_insight.gotoDeclarationTargetsAtCaret
import org.elixir_lang.code_insight.lineAt
import org.elixir_lang.code_insight.location
import org.elixir_lang.code_insight.parameterInfoSignaturesAtCaret
import org.elixir_lang.code_insight.renameTargetsAtCaret
import org.elixir_lang.code_insight.searchTargetsAtCaret
import org.elixir_lang.code_insight.singleTargetPsiUsagesAtCaret
import org.elixir_lang.declaration.ExpanderSettingTestCase
import org.elixir_lang.declaration.expanderSwitch
import org.elixir_lang.documentation.quickDocumentationAtCaret
import org.elixir_lang.expander.LegSdk
import org.elixir_lang.snapshot.LegElixirProjectDescriptor

/** What Go To Declaration, Find Usages and Rename give at a caret in a module written through another's macros. */
abstract class WrappedDefinitionTestCase : ExpanderSettingTestCase() {
    override fun getProjectDescriptor(): LightProjectDescriptor = LegElixirProjectDescriptor

    protected fun underTheSwitch(test: () -> Unit) {
        LegSdk.heldUntil(module, testRootDisposable)
        expanderSwitch(true, testRootDisposable)
        test()
    }

    protected fun gestures(code: String, caret: String) =
        "goto ${goTo(code, caret)} | usages ${usages(code, caret)} | rename ${renamed(code, caret)}"

    /** `a.ex` holding [code], the caret at the `|` of [caret], a part of [code] that occurs once. */
    protected fun open(code: String, caret: String) {
        val part = caret.replace("|", "")
        val start = code.indexOf(part)
        check(start >= 0 && code.indexOf(part, start + 1) < 0) { "`$part` does not occur once in\n$code" }

        myFixture.configureByText("a.ex", code)
        myFixture.editor.caretModel.moveToOffset(start + caret.indexOf('|'))
    }

    /** The lines of `a.ex` Go To Declaration offers, and `<file>:<line>` for another file's. */
    protected fun goTo(code: String, caret: String): String {
        open(code, caret)

        return myFixture.gotoDeclarationTargetsAtCaret().orEmpty()
            .map { it.destinationLine() }
            .sortedWith(compareBy({ it.file }, { it.number }))
            .joinToString(",") { if (it.file == "a.ex") "${it.number}" else it.location }
    }

    @Suppress("UnstableApiUsage")
    protected fun usages(code: String, caret: String): String {
        open(code, caret)
        val targets = myFixture.searchTargetsAtCaret(project).size
        if (targets != 1) return "$targets targets"

        return myFixture.singleTargetPsiUsagesAtCaret(project)
            .filterNot { it.declaration }
            .map { usage -> lineAt(usage.file, usage.range.startOffset).number }
            .sorted()
            .joinToString(",")
    }

    /** The lines of `a.ex` that Rename at [caret] writes, or why it is refused. */
    @Suppress("UnstableApiUsage")
    protected fun renamed(code: String, caret: String): String {
        open(code, caret)
        val targets = myFixture.renameTargetsAtCaret()
        val target = targets.singleOrNull() ?: return "${targets.size} targets"

        runCatching { myFixture.renameTarget(target, "renamed") }.exceptionOrNull()?.let { failure ->
            return "refused: " + generateSequence(failure) { it.cause }.joinToString { it.message.orEmpty() }
        }

        return code.lines().zip(myFixture.editor.document.text.lines())
            .mapIndexedNotNull { index, (before, after) -> (index + 1).takeIf { before != after } }
            .joinToString(",")
    }

    protected class Row(val code: String, val caret: String, val goto: String, val usages: String, val rename: String?)
}

/** Functions a module writes through another module's `def`, as a LiveView module does through Phoenix's. */
class WrappedDefinitionTest : WrappedDefinitionTestCase() {
    override fun setUp() {
        super.setUp()
        myFixture.addFileToProject("wrap.ex", PHOENIX_SHAPED_DEF)
        myFixture.addFileToProject("blk.ex", "defmodule Blk do\n  defmacro block(do: body), do: body\nend\n")
    }

    fun testAWrappedFunctionIsDeclaredAtItsDef() = onTheWalk { assertDeclaredAtItsDef(on = false) }

    fun testAWrappedFunctionIsDeclaredAtItsDefWithTheExpanderOn() = withTheExpanderOn { assertDeclaredAtItsDef(on = true) }

    fun testAWrappedFunctionIsDeclaredAtItsDefUnderTheSwitch() = underTheSwitch { assertDeclaredAtItsDef(on = true) }

    fun testAWrappedFunctionsDocumentation() = onTheWalk(::assertDocumentation)

    fun testAWrappedFunctionsDocumentationWithTheExpanderOn() = withTheExpanderOn(::assertDocumentation)

    fun testADefLikeMacro() = onTheWalk { assertADefLikeMacro(goto = "") }

    fun testADefLikeMacroWithTheExpanderOn() = withTheExpanderOn { assertADefLikeMacro(goto = "4") }

    fun testADefLikeMacroUnderTheSwitch() = underTheSwitch { assertADefLikeMacro(goto = "4") }

    fun testAFunctionGeneratedInAFor() = onTheWalk { assertGeneratedInAFor(goto = "") }

    fun testAFunctionGeneratedInAForWithTheExpanderOn() = withTheExpanderOn { assertGeneratedInAFor(goto = "5") }

    fun testAFunctionGeneratedInAForUnderTheSwitch() = underTheSwitch { assertGeneratedInAFor(goto = "5") }

    fun testAUsedModulesOwnDefinition() = onTheWalk(::assertAUsedModulesOwnDefinition)

    fun testAUsedModulesOwnDefinitionWithTheExpanderOn() = withTheExpanderOn {
        assertAUsedModulesOwnDefinition()
        assertAUsedWrappingModulesDefinition()
    }

    fun testAUsedModulesOwnDefinitionUnderTheSwitch() = underTheSwitch {
        assertAUsedModulesOwnDefinition()
        assertAUsedWrappingModulesDefinition()
    }

    private fun assertDeclaredAtItsDef(on: Boolean) {
        val rows = mutableListOf<Row>()

        fun row(body: String, caret: String, goto: String, usages: String, rename: String?) {
            rows += Row(wrapped(body), caret, goto, usages, rename)
        }

        val inc = "  def inc(number, other \\\\ 1), do: number + other\n  def run(b), do: inc(b, 2)\n"
        row(inc, "do: |inc(b", "4", "5", "4,5")
        row(inc, "def |inc(number", "4", "5", "4,5")

        val dft = "  def dft(a, c \\\\ 2), do: {a, c}\n  def one(b), do: dft(b)\n  def two(b), do: dft(b, 1)\n"
        row(dft, "do: |dft(b)", "4", "5,6", "4,5,6")
        row(dft, "do: |dft(b, 1)", "4", "5,6", "4,5,6")
        row(dft, "def |dft(a", "4", "5,6", "4,5,6")

        val prv = "  def run(a, c), do: prv(a, c)\n  defp prv(a, c), do: {a, c}\n"
        row(prv, "do: |prv(a", "5", "4", "4,5")
        row(prv, "defp |prv(a", "5", "4", "4,5")

        val cls = "  def cls(:a), do: :a\n  def cls(%{b: c} = _d) when c > 1, do: c\n  def run(b), do: cls(b)\n"
        row(cls, "do: |cls(b)", "4,5", "6", "4,5,6")
        row(cls, "def |cls(:a)", "4", "6", "4,5,6")
        row(cls, "def |cls(%{", "5", "6", "4,5,6")

        val rec = "  def rec(a) do\n    rec(a)\n  end\n"
        row(rec, "    |rec(a)", "4", "5", "4,5")
        row(rec, "def |rec(a)", "4", "5", "4,5")

        val opf = "  def opf(a, b) when a > b, do: opf(b, a)\n  def opf(a, _b), do: a\n"
        row(opf, "do: |opf(b, a)", if (on) "4,5" else "4", "4", "4,5")
        row(opf, "def |opf(a, b)", "4", "4", "4,5")
        row(opf, "def |opf(a, _b)", "5", "4", "4,5")

        val hdr = "  def hdr(a \\\\ 1)\n  def hdr(1), do: 1\n  def hdr(a), do: a\n  def run(b), do: {hdr(b), hdr()}\n"
        row(hdr, "{|hdr(b)", "4,5,6", "7,7", "4,5,6,7")
        row(hdr, " |hdr()}", if (on) "4,5,6" else "4", "7,7", rename = null)
        row(hdr, "def |hdr(a \\\\ 1)", "4", "7,7", rename = null)
        row(hdr, "def |hdr(1)", "5", "7,7", "4,5,6,7")
        row(hdr, "def |hdr(a), do", "6", "7,7", "4,5,6,7")

        rows += Row(
            "defmodule W do\n  use Wrap\n  import Blk\n\n  block do\n    def blk_f(a), do: a\n  end\n\n" +
                "  def run(b), do: blk_f(b)\nend\n",
            "do: |blk_f(b)", "6", "9", "6,9",
        )
        rows += Row(rows.last().code, "def |blk_f(a)", "6", "9", "6,9")

        val nst = "  defmodule Inner do\n    def nst(a), do: a\n  end\n\n  def run(b), do: Inner.nst(b)\n"
        row(nst, "Inner.|nst(b)", "5", "8", "5,8")
        row(nst, "def |nst(a)", "5", "8", "5,8")

        // A `null` rename is what the same module without the `use` gives.
        val expected = rows.map { row ->
            val rename = row.rename ?: renamed(plain(row.code), row.caret)

            "${row.caret} goto ${row.goto} | usages ${row.usages} | rename $rename"
        }
        val actual = rows.map { row -> "${row.caret} ${gestures(row.code, row.caret)}" }

        assertEquals(expected.joinToString("\n"), actual.joinToString("\n"))
    }

    private fun assertDocumentation() {
        val code = wrapped("  @doc \"Adds.\"\n  def inc(number, other \\\\ 1), do: number + other\n  def run(b), do: inc(b, 2)\n")

        for (caret in listOf("do: |inc(b", "def |inc(number")) {
            open(plain(code), caret)
            val expected = myFixture.quickDocumentationAtCaret(project)
            open(code, caret)
            val actual = myFixture.quickDocumentationAtCaret(project)

            assertTrue("$caret: $expected", expected.orEmpty().let { "Adds." in it && "number, other" in it })
            assertEquals(caret, expected, actual)
        }

        open(code, "inc(b|, 2)")
        assertEquals(listOf("number, other \\\\ 1"), myFixture.parameterInfoSignaturesAtCaret())
    }

    private fun assertADefLikeMacro(goto: String) {
        myFixture.addFileToProject(
            "card.ex",
            "defmodule Card do\n  defmacro defcard(head, do: block) do\n    quote do\n" +
                "      def unquote(head), do: unquote(block)\n    end\n  end\nend\n",
        )
        val code = "defmodule W do\n  import Card\n\n  defcard card(a) do\n    a\n  end\n\n  def run(b), do: card(b)\nend\n"

        assertEquals("goto $goto | usages 0 targets | rename 0 targets", gestures(code, "do: |card(b)"))
    }

    private fun assertGeneratedInAFor(goto: String) {
        val code = wrapped(
            "  for name <- [:a, :b] do\n    def unquote(name)(x), do: {unquote(name), x}\n  end\n\n  def run(y), do: a(y)\n",
        )

        assertEquals("goto $goto | usages 0 targets | rename 0 targets", gestures(code, "do: |a(y)"))
    }

    private fun assertAUsedModulesOwnDefinition() {
        val used = myFixture.addFileToProject("used.ex", used("Used", ""))
        val code = wrapped("  use Used\n\n  def run(y), do: helper(y)\n")

        val caret = "do: |helper(y)"
        val quoted = used.text

        assertEquals("used.ex:4", goTo(code, caret))
        assertEquals("6", usages(code, caret))
        val rename = renamed(code, caret)
        assertTrue(rename, "declared by `quote`" in rename)
        assertEquals(quoted, used.text)
    }

    private fun assertAUsedWrappingModulesDefinition() {
        myFixture.addFileToProject("used_wrapping.ex", used("UsedWrapping", "  use Wrap\n\n"))
        val code = wrapped("  use UsedWrapping\n\n  def run(y), do: helper(y)\n")

        assertEquals("wrap.ex:9", goTo(code, "do: |helper(y)"))
    }

    private fun used(name: String, head: String) =
        "defmodule $name do\n$head  defmacro __using__(_) do\n    quote do\n      def helper(x), do: x\n    end\n  end\nend\n"

    private fun wrapped(body: String) = "defmodule W do\n  use Wrap\n\n${body}end\n"

    private fun plain(code: String) = code.replace("  use Wrap\n", "\n")
}

/** `Phoenix.Component.Declarative`'s `def` and `defp`, under other module names. */
internal val PHOENIX_SHAPED_DEF = """
    defmodule Wrap do
      defmacro __using__(_) do
        quote do
          import Kernel, except: [def: 2, defp: 2]
          import Wrap
        end
      end

      defmacro def(expr, body) do
        quote do
          Kernel.def(unquote(annotate_def(:def, expr)), unquote(body))
        end
      end

      defmacro defp(expr, body) do
        quote do
          Kernel.defp(unquote(annotate_def(:defp, expr)), unquote(body))
        end
      end

      defp annotate_def(kind, expr) do
        case expr do
          {:when, meta, [left, right]} -> {:when, meta, [annotate_call(kind, left), right]}
          left -> annotate_call(kind, left)
        end
      end

      defp annotate_call(kind, {name, meta, [{:\\, default_meta, [left, right]}]}),
        do: {name, meta, [{:\\, default_meta, [annotate_arg(kind, left), right]}]}

      defp annotate_call(kind, {name, meta, [arg]}),
        do: {name, meta, [annotate_arg(kind, arg)]}

      defp annotate_call(_kind, left),
        do: left

      defp annotate_arg(kind, {:=, meta, [{name, _, ctx} = var, arg]})
           when is_atom(name) and is_atom(ctx) do
        {:=, meta, [var, quote(do: unquote(__MODULE__).__pattern__!(unquote(kind), unquote(arg)))]}
      end

      defp annotate_arg(kind, {:=, meta, [arg, {name, _, ctx} = var]})
           when is_atom(name) and is_atom(ctx) do
        {:=, meta, [quote(do: unquote(__MODULE__).__pattern__!(unquote(kind), unquote(arg))), var]}
      end

      defp annotate_arg(kind, {name, meta, ctx} = var) when is_atom(name) and is_atom(ctx) do
        {:=, meta, [quote(do: unquote(__MODULE__).__pattern__!(unquote(kind), _)), var]}
      end

      defp annotate_arg(kind, arg) do
        quote(do: unquote(__MODULE__).__pattern__!(unquote(kind), unquote(arg)))
      end

      defmacro __pattern__!(_kind, arg), do: arg
    end
""".trimIndent() + "\n"
