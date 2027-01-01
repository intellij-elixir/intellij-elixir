package org.elixir_lang.model.psi.config

import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.expander.ImportMatch
import org.elixir_lang.expander.LexicalAliases
import org.elixir_lang.language_level.ElixirLanguageLevelResolver
import org.elixir_lang.psi.Alias
import org.elixir_lang.psi.Import
import org.elixir_lang.psi.Sigil
import org.elixir_lang.psi.call.Call
import org.elixir_lang.psi.call.name.Function.IMPORT
import org.elixir_lang.psi.call.name.Function.USE
import org.elixir_lang.psi.call.name.Module.KERNEL
import org.elixir_lang.psi.call.name.Module.KERNEL_SPECIAL_FORMS
import org.elixir_lang.psi.call.qualification.Qualified
import org.elixir_lang.psi.impl.call.confirms
import org.elixir_lang.psi.impl.moduleName
import org.elixir_lang.psi.impl.stripAccessExpressionAndParentheses
import org.elixir_lang.utils.ElixirModulesUtil

/**
 * How a call names its module, as written, and the [name] and [arity] it calls. Reads, writes of the env and `config`
 * calls each ask [reaches] whether the call reaches a module of theirs.
 */
data class CallModule(val qualifier: Qualifier, val name: String, val arity: Int) {
    sealed interface Qualifier {
        /** An alias or an atom, naming [module] as written; an `alias` can make an alias's first name another module. */
        data class Written(val module: String) : Qualifier

        /** Any other qualifier: a module attribute, a variable, an alias headed by `__MODULE__`. */
        data object Other : Qualifier

        data object Unqualified : Qualifier
    }

    /** Whether a call reaches one of some modules. */
    enum class Answer {
        REACHES,
        ELSEWHERE,

        /** No one module can be named: only expanding a template's own Elixir, or a value not known, could tell. */
        UNDECIDED,
    }

    /**
     * Whether [call], written as this says, calls one of [modules]' [name] and [arity], a [macro] or a function, as
     * [reachesExpanded] says. Where that isn't known, [call] is named by its qualifier, or, unqualified, by an `import`
     * of one at the file's top level or a `use` of `Mix.Config`, read through the aliases in scope at it.
     */
    @RequiresReadLock
    fun reaches(
        call: Call,
        modules: Collection<String>,
        macro: Boolean,
        sigil: Sigil? = KeyAtom.injectedSigil(call)
    ): Answer =
        reachesExpanded(call, modules, sigil) ?: when (qualifier) {
            Qualifier.Unqualified -> answer(importedBy(call.containingFile, modules, macro))
            is Qualifier.Written -> answer(namedBy((call as Qualified).qualifier()) in modules)
            Qualifier.Other -> Answer.UNDECIDED
        }

    /**
     * Whether [call], written as this says, calls one of [modules]' [name] and [arity]: its qualifier names one, or,
     * unqualified, an import of one brings it in, as [KeyAtom] reads them. `null` where that isn't known.
     */
    @RequiresReadLock
    fun reachesExpanded(call: Call, modules: Collection<String>, sigil: Sigil?): Answer? =
        when (qualifier) {
            Qualifier.Unqualified -> {
                val at = KeyAtom.place(call, sigil) ?: return Answer.UNDECIDED

                when (val match = KeyAtom.importOf(call, name, arity, at)) {
                    is ImportMatch.Function -> answer(match.receiver in modules)
                    is ImportMatch.Macro -> answer(match.receiver in modules)
                    is ImportMatch.Quoted -> answer(match.receiver in modules)
                    ImportMatch.None -> Answer.ELSEWHERE
                    is ImportMatch.Ambiguous, ImportMatch.Unreadable -> Answer.UNDECIDED
                    null -> null
                }
            }
            is Qualifier.Written, Qualifier.Other -> {
                val written = (call as Qualified).qualifier()

                when (val named = KeyAtom.receiver(written, KeyAtom.place(written, sigil) ?: return Answer.UNDECIDED)) {
                    is KeyAtom.Named.Module -> answer(named.name in modules)
                    KeyAtom.Named.Unknown -> Answer.UNDECIDED
                    null -> null
                }
            }
        }

    /** The call this names nearest [call]: [call] itself, or a call it is in, outward. */
    @RequiresReadLock
    fun callAt(call: Call): Call? = generateSequence(call) { Keys.call(it) }.firstOrNull { of(it) == this }

    /** Whether [file]'s top level imports [name] and [arity] from one of [modules], each member of `import Foo.{A, B}` included. */
    @RequiresReadLock
    private fun importedBy(file: PsiFile, modules: Collection<String>, macro: Boolean): Boolean =
        file.children.any { child ->
            child is Call && child !is Qualified &&
                when (val directive = child.functionName()) {
                    IMPORT -> namesOneOf(child, modules) && confirms(child, KERNEL_SPECIAL_FORMS, directive) &&
                        Import.Filter.of(child, ElixirLanguageLevelResolver.languageLevelFor(child), prior = null)
                            .admits(name, arity, macro)
                    USE -> MIX_CONFIG in modules && namesOneOf(child, listOf(MIX_CONFIG)) &&
                        confirms(child, KERNEL, directive)
                    else -> false
                }
        }

    private fun answer(reaches: Boolean): Answer = if (reaches) Answer.REACHES else Answer.ELSEWHERE

    companion object {
        /** How [call] names its module and what it calls; `null` for a call with no name. */
        @RequiresReadLock
        fun of(call: Call): CallModule? = call.functionName()?.let { CallModule(qualifier(call), it, call.resolvedFinalArity()) }

        /** [call]'s qualifier as written. */
        @RequiresReadLock
        fun qualifier(call: Call): Qualifier {
            if (call !is Qualified) return Qualifier.Unqualified

            return written(call.qualifier())?.let(Qualifier::Written) ?: Qualifier.Other
        }

        /** The module [element], an alias or an atom, names as written. */
        @RequiresReadLock
        private fun written(element: PsiElement): String? {
            val moduleName = moduleName(element.stripAccessExpressionAndParentheses()) ?: return null
            val name = moduleName.name

            return when {
                name.startsWith(":") -> name.substring(1)
                moduleName.absolute || ElixirModulesUtil.elixirAliasSegmentsRegex.matches(name) -> "Elixir.$name"
                else -> null
            }
        }

        /** Whether the directive [call] names one of [modules], each module it names read as [namedBy] reads it. */
        @RequiresReadLock
        private fun namesOneOf(call: Call, modules: Collection<String>): Boolean =
            Alias.moduleNamesIn(call).orEmpty().any { namedBy(it) in modules }

        /** The module [element], an alias or an atom, names: [LexicalAliases.moduleNamedBy], else [written]. */
        @RequiresReadLock
        private fun namedBy(element: PsiElement): String? =
            LexicalAliases.moduleNamedBy(element.stripAccessExpressionAndParentheses()) ?: written(element)

        internal const val MIX_CONFIG = "Elixir.Mix.Config"
        internal const val ERLANG_APPLICATION = "application"
    }
}
