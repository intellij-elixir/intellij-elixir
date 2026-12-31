package org.elixir_lang.model.psi.function

import com.intellij.model.Symbol
import com.intellij.model.psi.PsiSymbolReference
import com.intellij.model.psi.PsiSymbolReferenceService
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import org.elixir_lang.code_insight.gotoDeclarationTargetsAtCaret
import org.elixir_lang.declaration.ExpanderSettingTestCase
import org.elixir_lang.model.psi.protocol.ProtocolFunction

/**
 * The Symbols a call, a capture and a `@spec` head resolve to, each as `Symbol file:line "label"`, and where Go To
 * lands from them, as `file:line: text of that line`.
 */
@Suppress("UnstableApiUsage")
class SymbolRouteTest : ExpanderSettingTestCase() {
    fun testDefIsTheDeclarationsSymbol() =
        assertUseIsTheDeclarationsSymbol("def f(a), do: a", "FunctionSymbol(M.f/1, macro=false)")

    fun testDefmacroIsTheDeclarationsSymbol() =
        assertUseIsTheDeclarationsSymbol("defmacro f(a), do: a", "FunctionSymbol(M.f/1, macro=true)", require = true)

    /** A guard is expanded at compile time, so it is presented as a macro. */
    fun testDefguardIsAMacro() =
        assertUseIsTheDeclarationsSymbol(
            "defguard f(a) when is_integer(a)",
            "FunctionSymbol(M.f/1, macro=true)",
            require = true
        )

    fun testUnresolvedDelegationIsTheDelegationsSymbol() {
        myFixture.addFileToProject("m.ex", "defmodule M do\n  defdelegate f(a), to: Nowhere\nend\n")
        myFixture.configureByText("use.ex", "defmodule U do\n  def run, do: M.<caret>f(1)\nend\n")

        assertEquals(listOf("FunctionSymbol(M.f/1, macro=false) m.ex:2 \"defdelegate f(a)\""), callSymbols())
        assertEquals(listOf("m.ex:2: defdelegate f(a), to: Nowhere"), goToAtCaret())
    }

    /** A delegation's label is its head as written, defaults included. */
    fun testUnresolvedDelegationWithDefaults() {
        myFixture.addFileToProject("m.ex", "defmodule M do\n  defdelegate f(a, b \\\\ 1), to: Nowhere\nend\n")
        myFixture.configureByText("use.ex", "defmodule U do\n  def run, do: M.<caret>f(1)\nend\n")

        assertEquals(listOf("FunctionSymbol(M.f/1, macro=false) m.ex:2 \"defdelegate f(a, b \\\\ 1)\""), callSymbols())
    }

    /** A use of a delegation names the delegation, and its Go To lands on what it delegates to. */
    fun testDelegationWithTarget() {
        myFixture.addFileToProject("t.ex", "defmodule T do\n  def x(a), do: a\nend\n")
        myFixture.addFileToProject("m.ex", "defmodule M do\n  defdelegate x(a), to: T\nend\n")
        myFixture.configureByText("use.ex", "defmodule U do\n  def run, do: M.<caret>x(1)\nend\n")

        assertEquals(listOf("FunctionSymbol(M.x/1, macro=false) m.ex:2 \"defdelegate x(a)\""), callSymbols())
        assertEquals(listOf("t.ex:2: def x(a), do: a"), goToAtCaret())
        assertEquals(listOf("FunctionSymbol(T.x/1, macro=false) t.ex:2 \"def x(a)\""), renamedWith())
    }

    /** A delegation used in its target's module is still the delegation, and Go To still lands on the target. */
    fun testDelegationUsedInItsTargetsModule() {
        myFixture.addFileToProject("m.ex", "defmodule M do\n  defdelegate x(a), to: T\nend\n")
        myFixture.configureByText("t.ex", "defmodule T do\n  def x(a), do: a\n\n  def run, do: M.<caret>x(1)\nend\n")

        assertEquals(listOf("FunctionSymbol(M.x/1, macro=false) m.ex:2 \"defdelegate x(a)\""), callSymbols())
        assertEquals(listOf("t.ex:2: def x(a), do: a"), goToAtCaret())
    }

    fun testDelegationToAProtocolFunction() {
        myFixture.addFileToProject("p.ex", "defprotocol P do\n  def f(a)\nend\n")
        myFixture.addFileToProject("m.ex", "defmodule M do\n  defdelegate f(a), to: P\nend\n")
        myFixture.configureByText("use.ex", "defmodule U do\n  def run, do: M.<caret>f(1)\nend\n")

        assertEquals(listOf("FunctionSymbol(M.f/1, macro=false) m.ex:2 \"defdelegate f(a)\""), callSymbols())
        assertEquals(listOf("p.ex:2: def f(a)"), goToAtCaret())
    }

    /** Go To lands on what the delegation delegates to, even when that is a delegation too, which it does not follow. */
    fun testDelegationToADelegation() {
        myFixture.addFileToProject("t.ex", "defmodule T do\n  def x(a), do: a\nend\n")
        myFixture.addFileToProject("n.ex", "defmodule N do\n  defdelegate x(a), to: T\nend\n")
        myFixture.addFileToProject("m.ex", "defmodule M do\n  defdelegate x(a), to: N\nend\n")
        myFixture.configureByText("use.ex", "defmodule U do\n  def run, do: M.<caret>x(1)\nend\n")

        assertEquals(listOf("n.ex:2: defdelegate x(a), to: T"), goToAtCaret())
    }

    /** Two modules that delegate to each other. */
    fun testDelegationsInALoopWithTheExpanderOn() = withTheExpanderOn {
        myFixture.addFileToProject("n.ex", "defmodule N do\n  defdelegate x(a), to: M\nend\n")
        myFixture.addFileToProject("m.ex", "defmodule M do\n  defdelegate x(a), to: N\nend\n")
        myFixture.configureByText("use.ex", "defmodule U do\n  def run, do: M.<caret>x(1)\nend\n")

        assertEquals(listOf("n.ex:2: defdelegate x(a), to: M"), goToAtCaret())
    }

    /** A `@spec` written in parentheses names the delegation as the bare one does, so Go To lands on its target. */
    fun testSpecInParenthesesOfADelegationGoesToItsTarget() {
        myFixture.addFileToProject("t.ex", "defmodule T do\n  def x(a), do: a\nend\n")
        myFixture.configureByText("s.ex", "defmodule S do\n  @spec(<caret>x(t) :: t)\n  defdelegate x(a), to: T\nend\n")

        assertEquals(listOf("t.ex:2: def x(a), do: a"), goToAtCaret())
    }

    /** `M.x(1)` calls `T.x(1, 1)`. */
    fun testDelegationWithDefaultsCallsTheTargetWithEveryArgument() {
        myFixture.addFileToProject("t.ex", "defmodule T do\n  def x(a, b), do: {a, b}\nend\n")
        myFixture.addFileToProject("m.ex", "defmodule M do\n  defdelegate x(a, b \\\\ 1), to: T\nend\n")
        myFixture.configureByText("use.ex", "defmodule U do\n  def run, do: M.<caret>x(1)\nend\n")

        assertEquals(listOf("FunctionSymbol(M.x/1, macro=false) m.ex:2 \"defdelegate x(a, b \\\\ 1)\""), callSymbols())
        assertEquals(listOf("t.ex:2: def x(a, b), do: {a, b}"), goToAtCaret())
        assertEquals(listOf("FunctionSymbol(T.x/2, macro=false) t.ex:2 \"def x(a, b)\""), renamedWith())
    }

    /** With `as:` the delegation's name is its own, so nothing is renamed with it. */
    fun testDelegationWithAs() {
        myFixture.addFileToProject("t.ex", "defmodule T do\n  def x(a), do: a\nend\n")
        myFixture.addFileToProject("m.ex", "defmodule M do\n  defdelegate y(a), to: T, as: :x\nend\n")
        myFixture.configureByText("use.ex", "defmodule U do\n  def run, do: M.<caret>y(1)\nend\n")

        assertEquals(listOf("FunctionSymbol(M.y/1, macro=false) m.ex:2 \"defdelegate y(a)\""), callSymbols())
        assertEquals(listOf("t.ex:2: def x(a), do: a"), goToAtCaret())
        assertEquals(emptyList<String>(), renamedWith())
    }

    fun testGeneratedException() {
        myFixture.addFileToProject("e.ex", "defmodule E do\n  defexception [:message]\nend\n")
        myFixture.configureByText("use.ex", "defmodule U do\n  def run, do: E.<caret>exception(\"m\")\nend\n")

        assertEquals(listOf("FunctionSymbol(E.exception/1, macro=false) e.ex:2 \"E.exception/1\""), callSymbols())
        assertEquals(listOf("e.ex:2: defexception [:message]"), goToAtCaret())
    }

    fun testUserExceptionOverGenerated() {
        myFixture.addFileToProject(
            "e.ex",
            "defmodule E do\n  defexception [:message]\n\n  def exception(msg), do: %E{message: msg}\nend\n"
        )
        myFixture.configureByText("use.ex", "defmodule U do\n  def run, do: E.<caret>exception(\"m\")\nend\n")

        assertEquals(
            listOf("FunctionSymbol(E.exception/1, macro=false) e.ex:4 \"def exception(msg)\""),
            callSymbols()
        )
        assertEquals(listOf("e.ex:4: def exception(msg), do: %E{message: msg}"), goToAtCaret())
    }

    /** A call is an EEx function's declaration only when it calls `EEx`'s macro. */
    fun testEExFunction() {
        myFixture.addFileToProject("t.ex", eexFunction)
        myFixture.configureByText("use.ex", "defmodule U do\n  def run, do: T.<caret>hello(1)\nend\n")

        assertEquals(emptyList<String>(), callSymbols())
    }

    fun testEExFunctionWithEExModule() {
        myFixture.addEExSource()
        myFixture.addFileToProject("t.ex", eexFunction)
        myFixture.configureByText("use.ex", "defmodule U do\n  def run, do: T.<caret>hello(1)\nend\n")

        assertEquals(listOf("FunctionSymbol(T.hello/1, macro=false) t.ex:3 \"T.hello/1\""), callSymbols())
        assertEquals(listOf("t.ex:3: EEx.function_from_string(:def, :hello, \"<%= a %>\", [:a])"), goToAtCaret())
    }

    /** `embed_template` defines a private function, so its use is a call in its own module. */
    fun testEmbeddedTemplate() {
        addMixGenerator()
        myFixture.configureByText("t.ex", embedded("def run, do: <caret>log_template(a: 1)"))

        assertEquals(listOf("FunctionSymbol(T.log_template/1, macro=false) t.ex:4 \"T.log_template/1\""), callSymbols())
    }

    /** `embed_text` defines a private function, so its use is a call in its own module. */
    fun testEmbeddedText() {
        addMixGenerator()
        myFixture.configureByText("t.ex", embedded("def run, do: <caret>error_text()"))

        assertEquals(listOf("FunctionSymbol(T.error_text/0, macro=false) t.ex:5 \"T.error_text/0\""), callSymbols())
    }

    fun testProtocolFunction() {
        myFixture.addFileToProject("p.ex", "defprotocol P do\n  def f(a)\nend\n")
        myFixture.configureByText("use.ex", "defmodule U do\n  def run, do: P.<caret>f(1)\nend\n")

        assertEquals(listOf("ProtocolFunction(P.f/1) p.ex:2"), callSymbols())
    }

    /** A qualified `unquote` can reach any function of the module, so it names none. */
    fun testQualifiedUnquoteNamesNothing() {
        myFixture.addFileToProject("m.ex", "defmodule M do\n  def f(a), do: a\nend\n")
        myFixture.configureByText(
            "use.ex",
            "defmodule U do\n  defmacro run(name) do\n    quote do: M.<caret>unquote(name)(1)\n  end\nend\n"
        )

        assertEquals(emptyList<String>(), callSymbols())
    }

    fun testANameWithNoAtomValueNamesNothing() {
        myFixture.addFileToProject("m.ex", "defmodule M do\n  def f(a), do: a\nend\n")
        myFixture.configureByText("use.ex", "defmodule U do\n  def run, do: M.<caret>\"f#{1}\"(1)\nend\n")

        assertEquals(emptyList<String>(), callSymbols())
    }

    fun testQualifiedCaptureNamesTheCapturesArity() {
        myFixture.addFileToProject("m.ex", twoArities)
        myFixture.configureByText("capture.ex", "defmodule C do\n  def run, do: &M.<caret>f/2\nend\n")

        assertEquals(listOf("FunctionSymbol(M.f/2, macro=false) m.ex:3 \"def f(a, b)\""), captureSymbols())
        assertEquals(listOf("m.ex:3: def f(a, b), do: a + b"), goToAtCaret())
    }

    fun testLocalCaptureNamesTheCapturesArity() {
        myFixture.configureByText(
            "m.ex",
            "defmodule M do\n  def f(), do: 0\n  def f(a, b), do: a + b\n\n  def run, do: &<caret>f/2\nend\n"
        )

        assertEquals(listOf("FunctionSymbol(M.f/2, macro=false) m.ex:3 \"def f(a, b)\""), captureSymbols())
        assertEquals(listOf("m.ex:3: def f(a, b), do: a + b"), goToAtCaret())
    }

    fun testCaptureOfAnEExFunction() {
        myFixture.addEExSource()
        myFixture.addFileToProject("t.ex", eexFunction)
        myFixture.configureByText("capture.ex", "defmodule C do\n  def run, do: &T.<caret>hello/1\nend\n")

        assertEquals(listOf("FunctionSymbol(T.hello/1, macro=false) t.ex:3 \"T.hello/1\""), captureSymbols())
    }

    fun testCaptureOfADelegationWithDefaultsNamesTheDelegation() {
        myFixture.addFileToProject("t.ex", "defmodule T do\n  def x(a, b), do: {a, b}\nend\n")
        myFixture.addFileToProject("m.ex", "defmodule M do\n  defdelegate x(a, b \\\\ 1), to: T\nend\n")
        myFixture.configureByText("capture.ex", "defmodule C do\n  def run, do: &M.<caret>x/1\nend\n")

        assertEquals(listOf("FunctionSymbol(M.x/1, macro=false) m.ex:2 \"defdelegate x(a, b \\\\ 1)\""), captureSymbols())
        assertEquals(listOf("t.ex:2: def x(a, b), do: {a, b}"), goToAtCaret())
    }

    fun testSpecNamesItsFunction() {
        myFixture.configureByText(
            "s.ex",
            "defmodule S do\n  @spec <caret>map(t) :: t\n  def map(x), do: x\n  def map(x, y), do: {x, y}\nend\n"
        )

        assertEquals(listOf("FunctionSymbol(S.map/1, macro=false) s.ex:3 \"def map(x)\""), specSymbols())
    }

    /** A `@spec` specifies the delegation itself, not what it delegates to. */
    fun testSpecNamesADelegation() {
        myFixture.addFileToProject("t.ex", "defmodule T do\n  def x(a), do: a\nend\n")
        myFixture.configureByText("s.ex", "defmodule S do\n  @spec <caret>x(t) :: t\n  defdelegate x(a), to: T\nend\n")

        assertEquals(listOf("FunctionSymbol(S.x/1, macro=false) s.ex:3 \"defdelegate x(a)\""), specSymbols())
    }

    fun testSpecNamesAnEExFunction() {
        myFixture.addEExSource()
        myFixture.configureByText(
            "s.ex",
            "defmodule S do\n  require EEx\n  @spec <caret>hello(term) :: String.t()\n" +
                "  EEx.function_from_string(:def, :hello, \"<%= a %>\", [:a])\nend\n"
        )

        assertEquals(listOf("FunctionSymbol(S.hello/1, macro=false) s.ex:4 \"S.hello/1\""), specSymbols())
    }

    /** A `@spec` of an embedded template names the one Symbol its head declares. */
    fun testSpecNamesAnEmbeddedFunction() {
        addMixGenerator()
        myFixture.configureByText(
            "s.ex",
            "defmodule S do\n  require Mix.Generator\n  @spec <caret>log_template(keyword) :: String.t()\n" +
                "  Mix.Generator.embed_template(:log, \"Log\")\nend\n"
        )
        val specified = symbolsAtCaret<SpecFunctionReference>()

        assertEquals(1, specified.size)
        assertEquals("the head's Symbol", declaredSymbols(myFixture.file, myFixture.file.text.indexOf(":log") + 1), specified)
        assertEquals(listOf("s.ex:4: Mix.Generator.embed_template(:log, \"Log\")"), goToAtCaret())
    }

    fun testSpecDoesNotNameAnImportedFunction() {
        myFixture.addFileToProject("enum.ex", "defmodule Enum do\n  def map(e, f), do: f.(e)\nend\n")
        myFixture.configureByText(
            "s.ex",
            "defmodule S do\n  import Enum\n\n  @spec <caret>map(t, f) :: t\n  def other(x), do: x\nend\n"
        )

        assertEquals(emptyList<String>(), specSymbols())
    }

    private val eexFunction = "defmodule T do\n  require EEx\n  EEx.function_from_string(:def, :hello, \"<%= a %>\", [:a])\nend\n"

    /** `T`, embedding a template and a text, with [use] after them. */
    private fun embedded(use: String) =
        "defmodule T do\n  require Mix.Generator\n\n  Mix.Generator.embed_template(:log, \"Log\")\n" +
            "  Mix.Generator.embed_text(:error, \"Error\")\n  $use\nend\n"

    private fun addMixGenerator() {
        myFixture.addFileToProject(
            "mix_generator.ex",
            "defmodule Mix.Generator do\n  defmacro embed_template(name, contents), do: {name, contents}\n" +
                "  defmacro embed_text(name, contents), do: {name, contents}\nend\n"
        )
    }

    private val twoArities = "defmodule M do\n  def f(), do: 0\n  def f(a, b), do: a + b\nend\n"

    /** The use's Symbol is the one its declaration declares. */
    private fun assertUseIsTheDeclarationsSymbol(definition: String, expected: String, require: Boolean = false) {
        val declaring = "defmodule M do\n  $definition\nend\n"
        myFixture.addFileToProject("m.ex", declaring)
        val prefix = if (require) "  require M\n\n" else ""
        myFixture.configureByText("use.ex", "defmodule U do\n$prefix  def run, do: M.<caret>f(1)\nend\n")

        val used = symbolsAtCaret<FunctionCallReference>()
        val file = psiManager.findFile(myFixture.findFileInTempDir("m.ex"))!!

        assertEquals(listOf(expected), used.map(Symbol::toString))
        assertEquals("the declaration's Symbol", used, declaredSymbols(file, declaring.indexOf(" f(") + 1))
    }

    private fun declaredSymbols(file: PsiFile, offset: Int): List<Symbol> =
        generateSequence(file.findElementAt(offset)) { it.parent }
            .takeWhile { it !is PsiFile }
            .map { element -> FunctionSymbolDeclarationProvider().getDeclarations(element, offset - element.textRange.startOffset) }
            .first { it.isNotEmpty() }
            .map { it.symbol }
            .distinct()

    private fun callSymbols(): List<String> = symbolsAtCaret<FunctionCallReference>().map(::render)

    private fun captureSymbols(): List<String> = symbolsAtCaret<CaptureFunctionReference>().map(::render)

    private fun specSymbols(): List<String> = symbolsAtCaret<SpecFunctionReference>().map(::render)

    /** What the one [R] on the innermost element at the caret that has one resolves to. */
    private inline fun <reified R : PsiSymbolReference> symbolsAtCaret(): List<Symbol> =
        generateSequence(myFixture.file.findElementAt(myFixture.caretOffset)) { it.parent }
            .map { element -> PsiSymbolReferenceService.getService().getReferences(element).filterIsInstance<R>() }
            .first { it.isNotEmpty() }
            .single()
            .resolveReference()
            .toList()

    /** What a rename of the call's Symbol renames with it. */
    private fun renamedWith(): List<String> =
        symbolsAtCaret<FunctionCallReference>()
            .filterIsInstance<FunctionSymbol>()
            .flatMap { it.renamedWith() }
            .map(::render)

    private fun goToAtCaret(): List<String> =
        myFixture.gotoDeclarationTargetsAtCaret().orEmpty().mapNotNull { it.destination?.let(::describe) }.sorted()

    private fun render(symbol: Symbol): String =
        when (symbol) {
            is FunctionSymbol ->
                "$symbol ${line(symbol.file, symbol.range.startOffset)} \"${symbol.presentation().presentableText}\""
            is ProtocolFunction ->
                "ProtocolFunction(${symbol.protocolName}.${symbol.name}/${symbol.arity}) " +
                    line(symbol.file, symbol.range.startOffset)
            else -> symbol.toString()
        }

    private fun line(file: PsiFile, offset: Int): String =
        "${file.name}:${file.text.substring(0, offset).count { it == '\n' } + 1}"

    /** [element] as `file:line: text of that line`. */
    private fun describe(element: PsiElement): String {
        val file = element.containingFile
        val text = file.text
        val offset = element.textOffset
        val lineStart = text.lastIndexOf('\n', offset - 1) + 1
        val lineEnd = text.indexOf('\n', offset).let { if (it == -1) text.length else it }

        return "${line(file, offset)}: ${text.substring(lineStart, lineEnd).trim()}"
    }
}
