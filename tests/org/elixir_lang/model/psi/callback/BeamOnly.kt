package org.elixir_lang.model.psi.callback

import com.ericsson.otp.erlang.OtpErlangAtom
import com.ericsson.otp.erlang.OtpErlangList
import com.ericsson.otp.erlang.OtpErlangMap
import com.ericsson.otp.erlang.OtpErlangObject
import com.ericsson.otp.erlang.OtpErlangTuple
import com.ericsson.otp.erlang.OtpInputStream
import com.ericsson.otp.erlang.OtpOutputStream
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.testFramework.fixtures.CodeInsightTestFixture
import org.elixir_lang.beam.BeamBytes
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
     * with the sources of the behaviours that have one where [sources], and returns the folder that holds them.
     */
    fun addTo(fixture: CodeInsightTestFixture, sources: Boolean = false, changed: Map<String, ByteArray> = emptyMap()): VirtualFile {
        val committed = File(ROOT, "ebin").listFiles()!!.associate { it.nameWithoutExtension to it.readBytes() }
        val written = File(ROOT, "source").listFiles()!!.associate { it.name to it.readText() }

        return fixture.attachLibrary(
            committed + changed.mapKeys { (name, _) -> atom(name) },
            if (sources) listOf(written) else emptyList(),
        )
    }

    /** [content] with an empty map for each doc of `same/1`. */
    fun withEmptyDocOfSame(content: ByteArray): ByteArray =
        withTerm(content, "Docs") { docs ->
            replacing(docs as OtpErlangTuple, 6) { entries ->
                OtpErlangList(
                    (entries as OtpErlangList).elements().map { entry ->
                        val name = ((entry as OtpErlangTuple).elementAt(0) as OtpErlangTuple).elementAt(1)

                        if (name == OtpErlangAtom("same")) replacing(entry, 3) { OtpErlangMap() } else entry
                    }.toTypedArray()
                )
            }
        }

    /** [content] with [change] made to the term its chunk [id] holds. */
    fun withTerm(content: ByteArray, id: String, change: (OtpErlangObject) -> OtpErlangObject): ByteArray =
        BeamBytes.beam(
            *BeamBytes.chunks(content)
                .map { chunk ->
                    val data = content.copyOfRange(chunk.data, chunk.data + chunk.size)

                    chunk.id to if (chunk.id == id) stored(change(OtpInputStream(data).read_any())) else data
                }
                .toTypedArray()
        )

    /** [term] as `:erlang.term_to_binary/1` writes it, after its version byte. */
    private fun stored(term: OtpErlangObject): ByteArray = BeamBytes.bytesOf(131, OtpOutputStream(term).toByteArray())

    /** [tuple] with [change] made to its element at [index]. */
    fun replacing(tuple: OtpErlangTuple, index: Int, change: (OtpErlangObject) -> OtpErlangObject): OtpErlangTuple =
        OtpErlangTuple(tuple.elements().also { it[index] = change(it[index]) })

    private fun atom(name: String): String = "Elixir.BeamOnly.$name"
}
