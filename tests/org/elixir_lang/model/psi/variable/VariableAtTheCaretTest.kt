package org.elixir_lang.model.psi.variable

import com.intellij.model.Symbol
import com.intellij.model.psi.PsiExternalReferenceHost
import com.intellij.model.psi.PsiSymbolReferenceHints
import com.intellij.model.psi.PsiSymbolReferenceService
import com.intellij.openapi.command.WriteCommandAction
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiFileFactory
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.util.IdempotenceChecker
import org.elixir_lang.ElixirFileType
import org.elixir_lang.declaration.ExpanderSettingTestCase
import org.elixir_lang.declaration.eachExpanderSetting
import org.elixir_lang.expander.LegSdk
import org.elixir_lang.psi.call.Call
import org.elixir_lang.psi.scope.WalkProbe
import org.elixir_lang.psi.scope.WalkProbe.Counter
import org.elixir_lang.psi.scope.WalkTestSupport

/**
 * The variable at the caret, asked as the platform asks to highlight it: for each character of its name in turn, and for
 * each element that holds the character.
 */
@Suppress("UnstableApiUsage")
class VariableAtTheCaretTest : ExpanderSettingTestCase() {
    override fun setUp() {
        super.setUp()
        // At the platform's random rate a cached value is recomputed on a read, which a count of walks would include.
        IdempotenceChecker.disableRandomChecksUntil(testRootDisposable)
    }

    override fun tearDown() {
        try {
            WalkProbe.reset()
        } finally {
            super.tearDown()
        }
    }

    /** The first character finds what each read of `value` names, and the others the same with no walk of their own. */
    fun testAVariableIsLookedUpOnce() = WalkTestSupport.withHeexInjection(project, testRootDisposable) {
        LegSdk.heldUntil(module, testRootDisposable)

        eachExpanderSetting(testRootDisposable) { setting ->
            assertEquals(
                "Run the expander $setting",
                READS.joinToString("\n") { (shape, _, found) -> "$shape: $found, walks after the first character: 0" },
                READS.joinToString("\n") { (shape, body, _) -> "$shape: ${lookedUp(body)}" }
            )
        }
    }

    /** An edit that rebinds the name before the read changes what the read names, in a file and in a copy that isn't physical. */
    fun testTheAnswerFollowsAnEdit() {
        LegSdk.heldUntil(module, testRootDisposable)

        eachExpanderSetting(testRootDisposable) { setting ->
            for (physical in listOf(true, false)) {
                myFixture.configureByText("caret.ex", "defmodule A do\n  def f(value) do\n    other = 1\n    value\n  end\nend\n")
                val file = if (physical) myFixture.file else myFixture.file.copy() as PsiFile
                assertEquals(physical, file.isPhysical)
                val offset = file.text.lastIndexOf(NAME)
                val before = named(file, offset)

                WriteCommandAction.runWriteCommandAction(project) {
                    val rebinding = PsiFileFactory.getInstance(project)
                        .createFileFromText("rebinding.ex", ElixirFileType.INSTANCE, "value = 1")
                        .firstChild
                    PsiTreeUtil.findChildrenOfType(file, Call::class.java).single { it.text == "other = 1" }.replace(rebinding)
                }

                assertEquals(
                    "Run the expander $setting, physical: $physical",
                    listOf(listOf("2 PARAMETER"), listOf("3 VARIABLE")),
                    listOf(before, named(file, offset))
                )
            }
        }
    }

    /** What the read at the caret of [body] names, then how often its name is walked for after the first character. */
    private fun lookedUp(body: String): String {
        myFixture.configureByText("caret.ex", "defmodule A do\n${body.prependIndent("  ")}\nend\n")
        val file = myFixture.file
        val start = myFixture.caretOffset
        val first = symbols(file, start)
        WalkProbe.reset()
        val others = WalkProbe.counting { (1..NAME.length).map { symbols(file, start + it) } }
        val walks = WalkProbe.snapshot().getValue(Counter.VARIABLE_WALK)
        val found = lines(first).ifEmpty { listOf("nothing") }.joinToString()

        return "$found, walks after the first character: $walks" +
            others.filter { it != first }.joinToString("") { ", then ${lines(it)}" }
    }

    private fun named(file: PsiFile, offset: Int): List<String> = lines(symbols(file, offset))

    /** What the references at [offset], of each element there, resolve to, of variables. */
    private fun symbols(file: PsiFile, offset: Int): List<VariableSymbol> {
        // The platform takes the end of a name for a place in it.
        val leaf = file.findElementAt(offset).takeIf { it?.text == NAME } ?: file.findElementAt(offset - 1)

        return generateSequence(leaf) { it.parent }
            .takeWhile { it !is PsiFile }
            .filterIsInstance<PsiExternalReferenceHost>()
            .flatMap { host ->
                val hints = PsiSymbolReferenceHints.offsetHint(offset - host.textRange.startOffset)
                PsiSymbolReferenceService.getService().getReferences(host, hints)
            }
            .flatMap<_, Symbol> { it.resolveReference() }
            .filterIsInstance<VariableSymbol>()
            .distinct()
            .toList()
    }

    /** Each of [symbols] as the line its name is written on, and its kind. */
    private fun lines(symbols: List<VariableSymbol>): List<String> =
        symbols.map { symbol -> "${symbol.file.text.take(symbol.range.startOffset).count { it == '\n' } + 1} ${symbol.kind}" }

    private data class Read(val shape: String, val body: String, val found: String)

    private companion object {
        const val NAME = "value"

        val READS = listOf(
            Read("a match's variable", "def f do\n  value = 1\n  <caret>value\nend", "3 VARIABLE"),
            Read("a parameter", "def f(value) do\n  <caret>value\nend", "2 PARAMETER"),
            Read("a bracket operation", "def f(value, k) do\n  <caret>value[k]\nend", "2 PARAMETER"),
            Read("a pin", "def f(value) do\n  ^<caret>value = 1\nend", "2 PARAMETER"),
            Read("the right of a match that rebinds it", "def f(value) do\n  value = <caret>value + 1\nend", "2 PARAMETER"),
            Read("the right of a match that pins it", "def f(value) do\n  {^value, other} = {<caret>value, 1}\nend", "2 PARAMETER"),
            Read("an interpolation", "def f(value) do\n  \"#{<caret>value}\"\nend", "2 PARAMETER"),
            Read("a name nothing binds", "def f do\n  <caret>value\nend", "nothing"),
            Read("a name nothing binds, in a match", "def f do\n  other = <caret>value\nend", "nothing"),
            Read("a template's, bound round it", "def f(value) do\n  ~H\"\"\"\n  {<caret>value}\n  \"\"\"\nend", "2 PARAMETER"),
        )
    }
}
