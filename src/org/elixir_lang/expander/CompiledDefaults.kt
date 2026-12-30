package org.elixir_lang.expander

import com.intellij.openapi.util.Key
import com.intellij.openapi.vfs.VirtualFile
import org.elixir_lang.NameArity
import org.elixir_lang.beam.BeamReader
import org.elixir_lang.beam.chunk.debug_info.v1.elixir_erl.V1
import org.elixir_lang.beam.keptUntilChanged
import org.elixir_lang.psi.call.name.Function.DEF
import org.elixir_lang.psi.call.name.Function.DEFMACRO

/**
 * The defaults Elixir's definition table stored for each definition of a compiled module: how many of the arities below
 * its own it answers to. An override of a `defoverridable` function stores none, while `Docs` merges the overridden
 * one's defaults into the entry IEx shows, so which function an export is one of is
 * [org.elixir_lang.beam.CompiledIdentity]'s question.
 */
internal object CompiledDefaults {
    /** Whether the definition the `.beam` [file] stores at [function] answers to [arity], its own or one its defaults give. */
    fun cover(file: VirtualFile, function: NameArity, arity: Int): Boolean =
        arity == function.arity ||
            file.keptUntilChanged(KEPT) { BeamReader.read(file, ::of) }
                ?.get(function)
                ?.let { defaults -> arity in DefinitionTable.defaultArities(function.arity, defaults) } == true

    /**
     * From the debug info's definitions, or from `Docs` for a module compiled without them; null for a module with
     * neither, as an Erlang module has.
     */
    fun of(reader: BeamReader): Map<NameArity, Int>? = fromDebugInfo(reader) ?: fromDocs(reader)

    /** Each definition's, private ones included. */
    fun fromDebugInfo(reader: BeamReader): Map<NameArity, Int>? =
        (reader.debugInfoResult.valueOrNull as? V1)?.definitions?.definitionList?.mapNotNull { definition ->
            val name = definition.name ?: return@mapNotNull null
            val arity = definition.arity ?: return@mapNotNull null

            NameArity(name, arity) to definition.defaults
        }?.toMap()

    /** Each exported definition's that `Docs` has an entry for: an arity a default covers has none of its own. */
    fun fromDocs(reader: BeamReader): Map<NameArity, Int>? = documented(reader)?.mapValues { it.value.second }

    /** Each exported definition `Docs` has an entry for, with its `def` or `defmacro` and its defaults. */
    fun documented(reader: BeamReader): Map<NameArity, Pair<String, Int>>? {
        val docs = reader.documentationResult.valueOrNull?.elixirDocs ?: return null
        val exports = reader.exportsResult.valueOrNull?.macroNameAritySortedSetByMacro() ?: return null

        return KINDS.flatMap { (macro, kind) ->
            exports[macro].orEmpty().mapNotNull { export ->
                docs.documented(kind, export.name, export.arity)
                    ?.let { NameArity(export.name, export.arity) to (macro to it.defaults()) }
            }
        }.toMap()
    }

    private val KEPT = Key.create<Pair<Long, Map<NameArity, Int>>>("org.elixir_lang.expander.CompiledDefaults")

    /** `Docs`' kind for each kind of exported definition. */
    private val KINDS = listOf(DEF to "function", DEFMACRO to "macro")
}
