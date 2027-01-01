package org.elixir_lang.declaration

import com.intellij.openapi.util.TextRange
import com.intellij.openapi.vfs.VirtualFile
import org.elixir_lang.NameArity
import org.elixir_lang.NameArityInterval
import org.elixir_lang.beam.CompiledIdentity
import org.elixir_lang.psi.arityInterval

/** A callable declaration, source or compiled. */
data class Declaration(
    val name: String,
    val arity: ArityKnowledge,
    val capabilities: Capabilities,
    val declared: Declared
) {
    /** [name] at the arities this declaration takes; null where they are not known. */
    fun nameArityInterval(): NameArityInterval? = arity.arityInterval()?.let { NameArityInterval(name, it) }

    /**
     * Whether this declaration and [name]`/`[arity] can be one function: the same name at an arity both take.
     * Another name is another function whatever the arities; with the same name, an [ArityKnowledge.Unknown] arity
     * is [SameFunction.UNKNOWN], which each caller decides for itself.
     */
    fun sameFunction(name: String, arity: ArityKnowledge): SameFunction {
        if (this.name != name) return SameFunction.NO

        val interval = this.arity.arityInterval() ?: return SameFunction.UNKNOWN
        val otherInterval = arity.arityInterval() ?: return SameFunction.UNKNOWN

        return if (interval.overlaps(otherInterval)) SameFunction.YES else SameFunction.NO
    }

    fun sameFunction(other: Declaration): SameFunction = sameFunction(other.name, other.arity)

    /**
     * The function this declaration is one of, as Elixir's definition table keys it: its name and its full arity, each
     * default counted; null where the arity is not known.
     */
    fun identity(): NameArity? = when (val declared = declared) {
        is Declared.Source -> arity.passed()?.let { NameArity(name, it) }
        is Declared.Compiled ->
            declared.origin.let { if (declared.contract) NameArity(it.name, it.arity) else CompiledIdentity.of(it.file, it.name, it.arity) }
    }
}

enum class SameFunction { YES, NO, UNKNOWN }

/** The syntactic form a source declaration takes. */
enum class Form { CLAUSE, CALLBACK, DELEGATION, EXCEPTION, EEX_FUNCTION_FROM, GENERATOR_EMBED }

/** Where a declaration came from. */
sealed class Declared {
    /** [file] is the path of the file its `@file` names, where the source reads one and it isn't the one it is defined in. */
    data class Source(val form: Form, val origin: SourceOrigin, val file: String? = null) : Declared()

    /** @property contract whether it is a callback `behaviour_info(:callbacks)` lists, not an export */
    data class Compiled(val origin: CompiledOrigin, val contract: Boolean = false) : Declared()
}

/**
 * The declaring call's [range] in [file] as it was at [modificationStamp]. The stamp is the view provider's: a
 * `PsiFile`'s restarts at 0 when its PSI is rebuilt from a changed file. [file] may be a compiled file, with
 * [range] in its current decompiled text.
 */
data class SourceOrigin(val file: VirtualFile, val modificationStamp: Long, val range: TextRange)

/**
 * An export of [module], or a callback it declares, named as `defmodule` names it (`Kernel`, `:lists`), in the `.beam`
 * [file]. Whether it is a `MACRO-` export is the declaration's `compileTime`.
 */
data class CompiledOrigin(val file: VirtualFile, val module: String, val name: String, val arity: Int)
