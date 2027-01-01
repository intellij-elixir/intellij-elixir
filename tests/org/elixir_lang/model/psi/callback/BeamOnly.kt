package org.elixir_lang.model.psi.callback

import com.intellij.openapi.vfs.VirtualFile
import com.intellij.testFramework.fixtures.CodeInsightTestFixture
import org.elixir_lang.documentation.attachLibrary
import java.io.File

/**
 * The library of `testData/org/elixir_lang/model/psi/callback/beam_only`: behaviours, and modules implementing them, that
 * are only `.beam`s. Its `build.exs` rebuilds them.
 */
internal object BeamOnly {
    private val ROOT = File("testData/org/elixir_lang/model/psi/callback/beam_only")

    /** `BeamOnly.Shown.Atom`, a `defimpl`, as Elixir before 1.12 compiled it. */
    fun shownAtomBefore112(): ByteArray = File(ROOT, "ebin_protocol_impl/${atom("Shown.Atom")}.beam").readBytes()

    /** The `.beam` of the module [name] under `BeamOnly`. */
    fun beam(name: String): ByteArray = File(ROOT, "ebin/${atom(name)}.beam").readBytes()

    /**
     * Adds the library to [fixture]'s project, each module under `BeamOnly` that [changed] names with those bytes, and
     * with the source of `BeamOnly.Beh` and `BeamOnly.More` where [sources], and returns the folder that holds them.
     */
    fun addTo(fixture: CodeInsightTestFixture, sources: Boolean = false, changed: Map<String, ByteArray> = emptyMap()): VirtualFile {
        val committed = File(ROOT, "ebin").listFiles()!!.associate { it.nameWithoutExtension to it.readBytes() }
        val source = File(ROOT, "source/behaviour.ex")

        return fixture.attachLibrary(
            committed + changed.mapKeys { (name, _) -> atom(name) },
            if (sources) listOf(mapOf(source.name to source.readText())) else emptyList(),
        )
    }

    private fun atom(name: String): String = "Elixir.BeamOnly.$name"
}
