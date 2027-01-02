package org.elixir_lang.beam.decompiler

import com.intellij.openapi.application.WriteAction
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.PsiCompiledFile
import com.intellij.psi.PsiErrorElement
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiManager
import com.intellij.psi.util.PsiTreeUtil
import org.elixir_lang.PlatformTestCase
import org.elixir_lang.beam.Decompiler
import org.elixir_lang.documentation.compiledModules
import org.elixir_lang.documentation.documentationMarkdownText
import org.elixir_lang.documentation.moduleAttributeValue
import org.elixir_lang.documentation.readByElixir
import org.elixir_lang.expander.ModuleExports
import org.elixir_lang.expander.elixirString
import org.elixir_lang.expander.legBeam
import org.elixir_lang.expander.legExports
import org.elixir_lang.intellij_elixir.Quoter
import org.elixir_lang.model.psi.callback.BeamOnly
import org.elixir_lang.psi.AtUnqualifiedNoParenthesesCall
import org.elixir_lang.psi.impl.identifierName
import kotlin.time.Duration.Companion.seconds

/** The decompiled text of a behaviour writes each callback its `.beam` lists, with its docs, as it writes each type. */
class DecompiledCallbacksTest : PlatformTestCase() {
    override fun setUp() {
        // Before the platform counts the threads a test leaves, so the quoter's connection is already open.
        Quoter.compile(":ok", 60.seconds)
        super.setUp()
    }

    fun testEachCallbackIsWrittenWithItsDocs() {
        assertEquals(
            """
            |  # Callbacks
            |
            |  @callback both(term()) :: term()
            |
            |  @callback bounded(a) :: a when a: term()
            |
            |  @macrocallback guarded(a) :: Macro.t() when a: term()
            |
            |  @doc false
            |  @callback internal(term()) :: term()
            |
            |  @callback loose(term()) :: term()
            |
            |  @doc ~S$QUOTES
            |  Lowers.
            |  $QUOTES
            |  @callback lower(term()) :: term()
            |
            |  @callback unquote(:"odd name")(term()) :: term()
            |
            |  @macrocallback plain(term()) :: Macro.t()
            |
            |  @doc ~S$QUOTES
            |  The callback.
            |  $QUOTES
            |  @callback same(term()) :: term()
            |
            |  @callback several(atom()) :: atom()
            |  @callback several(integer()) :: integer()
            |
            """.trimMargin(),
            callbacks(decompiled(BeamOnly.beam("More"))),
        )
    }

    /** `same/1` is a callback and a function, each with its own doc. */
    fun testAFunctionOfACallbacksNameKeepsItsOwnDoc() {
        val functions = decompiled(BeamOnly.beam("More")).substringAfter("  # Functions\n")

        assertTrue(functions, "The function.\n  $QUOTES\n  def same(x)" in functions)
        assertFalse(functions, "The callback." in functions)
    }

    /** Elixir 1.12 records an empty map for a callback with no doc. */
    fun testACallbackWhoseDocIsAnEmptyMapHasNone() {
        val written = callbacks(decompiled(BeamOnly.beam("More")))
        val emptied = callbacks(decompiled(BeamOnly.withEmptyDocOfSame(BeamOnly.beam("More"))))

        assertEquals(written.replace("  @doc ~S$QUOTES\n  The callback.\n  $QUOTES\n", ""), emptied)
        assertFalse(written == emptied)
    }

    /** Erlang's abstract code holds a `-callback` as Elixir's debug info holds a `@callback`. */
    fun testAnErlangBehavioursCallbacksAreWritten() {
        val exports = legExports.of("gen_server") as ModuleExports.Present
        val listed = (exports.behaviour as ModuleExports.Behaviour.Callbacks).declared.map { it.nameArity.name }.distinct().sorted()
        val text = decompiled(legBeam("gen_server")!!.readBytes())
        val written = Regex("^ {2}@callback (\\w+)\\(", RegexOption.MULTILINE).findAll(text).map { it.groupValues[1] }.distinct().toList()

        assertContainsElements(listed, "handle_call", "init", "terminate")
        assertEquals(listed, written)
    }

    fun testAModuleWithNoCallbackHasNoSection() {
        assertFalse("# Callbacks" in decompiled(BeamOnly.beam("CompiledMore")))
    }

    fun testTheTextParses() {
        assertParses(BeamOnly.beam("More"))
        assertParses(legBeam("gen_server")!!.readBytes())
    }

    /** Whichever terminator its heredoc has, the doc holds it at the start of a line. */
    fun testADocThatHoldsBothHeredocTerminatorsParses() {
        val beam = compiled("@doc ${elixirString(BOTH_TERMINATORS)}\n  @callback called(term) :: term")

        assertTrue(decompiled(beam), "  \\$QUOTES\n  code\n  \\$QUOTES\n  '''\n" in callbacks(decompiled(beam)))
        assertParses(beam)
    }

    fun testElixirReadsADeprecationAsTheMessageTheBeamHolds() {
        val beam = compiled(deprecatedFunctions())
        val heredocs = Regex("@deprecated ($QUOTES\n.*?\n {2}$QUOTES)\n\n {2}def ", RegexOption.DOT_MATCHES_ALL)
            .findAll(decompiled(beam)).map { it.groupValues[1] }

        assertEquals(DEPRECATIONS.map { "$it\n" }, readByElixir(heredocs.toList()))
        assertParses(beam)
    }

    /** Quick Documentation reads a compiled module's docs from its decompiled text. */
    fun testADocAndADeprecationAreReadBackAsTheBeamHoldsThem() {
        val beam = compiled("@doc ${elixirString(BOTH_TERMINATORS)}\n  @callback called(term) :: term\n\n  ${deprecatedFunctions()}")

        assertEquals((DEPRECATIONS + BOTH_TERMINATORS).map { "$it\n" }, attributeTexts(beam, "deprecated") + attributeTexts(beam, "doc"))
    }

    fun testADeprecationWithWindowsLineEndsIsWrittenWithout() {
        val text = decompiled(compiled("@deprecated \"One.\\r\\nTwo.\"\n  def old(x), do: x"))

        assertTrue(text, "  One.\n  Two.\n" in text)
    }

    private fun deprecatedFunctions(): String =
        DEPRECATIONS.withIndex().joinToString("\n  ") { (i, message) -> "@deprecated ${elixirString(message)}\n  def old$i(x), do: x" }

    /** What each `@`[name] of [content]'s decompiled text holds, as the documentation reads it. */
    private fun attributeTexts(content: ByteArray, name: String): List<String?> =
        PsiTreeUtil.findChildrenOfType(decompiledFile(content), AtUnqualifiedNoParenthesesCall::class.java)
            .filter { it.atIdentifier.identifierName() == name }
            .map { it.moduleAttributeValue()?.documentationMarkdownText() }

    private fun compiled(body: String): ByteArray = compiledModules("defmodule Heredocs do\n  $body\nend").values.single()

    private fun assertParses(content: ByteArray) {
        val text = decompiledFile(content)

        assertEmpty(text.text, PsiTreeUtil.findChildrenOfType(text, PsiErrorElement::class.java).map { it.errorDescription })
    }

    private fun decompiledFile(content: ByteArray): PsiFile =
        (PsiManager.getInstance(project).findFile(beamFile(content)) as PsiCompiledFile).decompiledPsiFile

    private fun decompiled(content: ByteArray): String = Decompiler().decompile(beamFile(content)).toString()

    private fun beamFile(content: ByteArray): VirtualFile = myFixture.tempDirFixture.createFile("beam${++files}.beam")
        .also { file -> WriteAction.runAndWait<Throwable> { file.setBinaryContent(content) } }

    private var files = 0

    /** The "Callbacks" section of [text], up to the next. */
    private fun callbacks(text: String): String =
        "  # Callbacks\n" + text.substringAfter("  # Callbacks\n", missingDelimiterValue = "").substringBefore("\n  # ")

    private companion object {
        const val QUOTES = "\"\"\""

        /** A text whose lines hold the terminators of both heredocs. */
        const val BOTH_TERMINATORS = "Before.\n$QUOTES\ncode\n$QUOTES\n'''\nmore\n'''\nAfter."

        /** Messages that a heredoc reads differently, or ends at, where they are written into it as they are. */
        val DEPRECATIONS = listOf(
            "Before.\n$QUOTES\nAfter.",
            "Before.\n\\$QUOTES\nAfter.",
            "Use #{new} instead.",
            "Use \\#{new} instead.",
            "Use \u001b[1mnew/1\u001b[0m instead.",
            "Use \"#{\" instead.",
            "Use \\x zz and \\n instead.",
            "Use C:\\",
            "Use one of:\n\n  new/1\n  newer/1",
        )
    }
}
