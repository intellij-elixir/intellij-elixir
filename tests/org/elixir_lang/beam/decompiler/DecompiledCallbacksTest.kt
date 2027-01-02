package org.elixir_lang.beam.decompiler

import com.intellij.openapi.application.WriteAction
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.PsiCompiledFile
import com.intellij.psi.PsiErrorElement
import com.intellij.psi.PsiManager
import com.intellij.psi.util.PsiTreeUtil
import org.elixir_lang.PlatformTestCase
import org.elixir_lang.beam.Decompiler
import org.elixir_lang.expander.ModuleExports
import org.elixir_lang.expander.legBeam
import org.elixir_lang.expander.legExports
import org.elixir_lang.model.psi.callback.BeamOnly

/** The decompiled text of a behaviour writes each callback its `.beam` lists, with its docs, as it writes each type. */
class DecompiledCallbacksTest : PlatformTestCase() {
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
        for (file in listOf(beamFile(BeamOnly.beam("More")), beamFile(legBeam("gen_server")!!.readBytes()))) {
            val text = (PsiManager.getInstance(project).findFile(file) as PsiCompiledFile).decompiledPsiFile

            assertEmpty(PsiTreeUtil.findChildrenOfType(text, PsiErrorElement::class.java).map { it.errorDescription })
        }
    }

    private fun decompiled(content: ByteArray): String = Decompiler().decompile(beamFile(content)).toString()

    private fun beamFile(content: ByteArray): VirtualFile = myFixture.tempDirFixture.createFile("beam${++files}.beam")
        .also { file -> WriteAction.runAndWait<Throwable> { file.setBinaryContent(content) } }

    private var files = 0

    /** The "Callbacks" section of [text], up to the next. */
    private fun callbacks(text: String): String =
        "  # Callbacks\n" + text.substringAfter("  # Callbacks\n", missingDelimiterValue = "").substringBefore("\n  # ")

    private companion object {
        const val QUOTES = "\"\"\""
    }
}
