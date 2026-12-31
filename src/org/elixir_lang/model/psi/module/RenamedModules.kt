package org.elixir_lang.model.psi.module

import com.intellij.openapi.util.TextRange
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.ResolveResult
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.ElixirLanguage
import org.elixir_lang.expander.LexicalAliases
import org.elixir_lang.model.psi.fragmentRange
import org.elixir_lang.model.psi.route.isRoutedElsewhere
import org.elixir_lang.psi.Alias
import org.elixir_lang.psi.ElixirFile
import org.elixir_lang.psi.ElixirVariable
import org.elixir_lang.psi.QualifiableAlias
import org.elixir_lang.psi.QualifiedMultipleAliases
import org.elixir_lang.psi.__MODULE__
import org.elixir_lang.psi.__module__.CompiledBy
import org.elixir_lang.psi.__module__.compiledBy
import org.elixir_lang.psi.__module__.enclosingQuoteOrModular
import org.elixir_lang.psi.call.Call
import org.elixir_lang.psi.impl.call.CanonicallyNamedImpl
import org.elixir_lang.psi.impl.call.isRootedOnUnknownModule
import org.elixir_lang.psi.impl.declaringModuleCall
import org.elixir_lang.psi.impl.isOutermostQualifiableAlias
import org.elixir_lang.psi.impl.namesAModule
import org.elixir_lang.psi.impl.qualifiedMultipleAliases
import org.elixir_lang.psi.outerMostQualifiableAlias
import java.util.concurrent.ConcurrentHashMap
import org.elixir_lang.Module as ModuleName

/**
 * What a rename of the module [renamed], an atom, does to the modules named under it, those one file names: each of [moves]
 * is renamed with it or keeps its name, and one the plugin finds no declaration of is not in [moves]. A usage and its
 * pointer keep it, so that asking it reads no index.
 */
internal class RenamedModules(val renamed: String, private val moves: Map<String, Boolean>) {
    /** The modules renamed with it. */
    val moving: Set<String> get() = moves.filterValues { it }.keys

    private val renamedName = ModuleName.indexName(renamed)

    /** A name of [module] that starts with [head], and whether a rename changes what it names, as a group's members decide. */
    class Written(val head: NameHead, val module: String, val moves: Boolean)

    /**
     * [name], an alias or a `__MODULE__`, where a rename writes it as a name under the module, or as the base of a group or
     * the alias of a Phoenix route that keeps what it names; `null` for a use of the module, for a name that still reaches
     * its module, and for one read through a `quote`'s `__MODULE__`, the module of the macro's caller.
     */
    @RequiresReadLock
    fun written(name: PsiElement): Written? {
        if (name is QualifiableAlias && !name.namesAModule()) return null
        val named = LexicalAliases.named(name)?.takeIf { concerns(renamed, it.module) } ?: return null
        if (name.isRootedOnUnknownModule()) return null
        val module = ModuleName.indexName(named.module)
        val group = name.qualifiedMultipleAliases()
        val moves = when {
            // A scope has put another module in front of it for a Phoenix route, which goes there still.
            name is QualifiableAlias && isRoutedElsewhere(name, module) -> false
            group == null -> moves[named.module]
            else -> baseMoves(group, named.module)
        } ?: return null
        if (named.module == renamed && moves) return null

        val head = when (name) {
            is QualifiableAlias -> NameHead.of(name, module, named.aliased)
            else -> NameHead.of(name.text, name.text, module, NameHead.Binding.KEPT)
        }

        return head?.takeIf { isWritten(it, moves) }?.let { Written(it, named.module, moves) }
    }

    /** [written] of the name [chain] in the markup of [template]. */
    @RequiresReadLock
    fun written(template: ElixirFile, chain: String): Written? {
        val named = LexicalAliases.named(template, chain) ?: return null
        val moves = moves[named.module] ?: return null
        val head = NameHead.of(template, chain, ModuleName.indexName(named.module), named.aliased)

        return head.takeIf { isWritten(it, moves) }?.let { Written(it, named.module, moves) }
    }

    /** Whether a name that starts with [head], of a module that [moves], no longer reaches its module as written. */
    private fun isWritten(head: NameHead, moves: Boolean): Boolean = when {
        head.module.startsWith("$renamedName.") -> false
        moves -> head.module != renamedName || !head.isKept
        else -> head.isBoundTo(renamedName)
    }

    /**
     * Whether a rename changes what [base], the base of [group], names, which its members decide, or `null` where nothing
     * says.
     */
    @RequiresReadLock
    fun baseMoves(group: QualifiedMultipleAliases, base: String): Boolean? {
        val members = modulesOf(group).mapNotNull(moves::get).toList()

        return when {
            true in members -> true
            members.isNotEmpty() -> false
            base == renamed -> true
            else -> true.takeIf { moves[base] == true }
        }
    }

    /** These and [module], named at [entrance]. */
    @RequiresReadLock
    fun with(module: String, entrance: PsiElement): RenamedModules =
        if (module in moves) this else RenamedModules(renamed, moves + of(renamed, sequenceOf(module), entrance).moves)

    companion object {
        /** Whether [module] is [renamed] or named under it. */
        fun concerns(renamed: String, module: String): Boolean = module == renamed || module.startsWith("$renamed.")

        /** What a rename of [renamed] does to those of [modules], named at [entrance], that are under it. */
        @RequiresReadLock
        fun of(renamed: String, modules: Sequence<String>, entrance: PsiElement): RenamedModules =
            RenamedModules(
                renamed,
                modules.filter { it.startsWith("$renamed.") }
                    .distinct()
                    .mapNotNull { module -> moves(renamed, module, entrance)?.let { module to it } }
                    .toMap(),
            )

        /** What a rename of [renamed] does to the members of [group]. */
        @RequiresReadLock
        fun of(renamed: String, group: QualifiedMultipleAliases): RenamedModules = of(renamed, modulesOf(group), group)

        private fun modulesOf(group: QualifiedMultipleAliases): Sequence<String> =
            Alias.members(group).orEmpty().asSequence().mapNotNull { LexicalAliases.named(it)?.module }

        /**
         * Whether [module] is renamed with [renamed]: every declaration of it is written inside that module and gets its
         * name from it. `null` where there is none.
         */
        @RequiresReadLock
        private fun moves(renamed: String, module: String, entrance: PsiElement): Boolean? =
            ModuleReference.declarations(entrance, ModuleReference.moduleName(module))
                .filter(ResolveResult::isValidResult)
                .takeIf { it.isNotEmpty() }
                ?.all { isNamedFrom(renamed, it.element) }

        @RequiresReadLock
        private fun isNamedFrom(renamed: String, declaration: PsiElement?): Boolean {
            val call = (declaration as? Call)?.takeIf(CanonicallyNamedImpl::isNamedFromAround) ?: return false
            val around = enclosingQuoteOrModular(call) ?: return false

            return CanonicallyNamedImpl.identity(around)?.let(ModuleName::atom) == renamed || isNamedFrom(renamed, around)
        }
    }
}

/** The [RenamedModules] of a rename of the module [renamed], an atom, in each file that names them, for one search. */
internal class RenamedModulesByFile(val renamed: String) {
    private val byFile = ConcurrentHashMap<ElixirFile, RenamedModules>()

    /** Those [file] names, or the code that compiles it where it is a template. */
    @RequiresReadLock
    fun at(file: ElixirFile): RenamedModules =
        byFile.getOrPut(file) {
            val files = generateSequence(file) { template ->
                when (val compiledBy = compiledBy(template)) {
                    is CompiledBy.Sigil -> compiledBy.sigil
                    is CompiledBy.Modular -> compiledBy.modular
                    CompiledBy.Unfound, null -> null
                }?.containingFile as? ElixirFile
            }

            RenamedModules.of(renamed, files.flatMap(::modulesNamed), file)
        }

    /** The module each name of [file] names, or declares. */
    @RequiresReadLock
    private fun modulesNamed(file: ElixirFile): Sequence<String> =
        PsiTreeUtil.collectElementsOfType(file, QualifiableAlias::class.java)
            .asSequence()
            .filter { it.isOutermostQualifiableAlias() }
            .mapNotNull { name ->
                declaringModuleCall(name)?.let(CanonicallyNamedImpl::identity)?.let(ModuleName::atom)
                    ?: LexicalAliases.named(name)?.module
            }
}

/** The name of a module [leaf] is in: its outermost alias, else a `__MODULE__` that heads none. */
@RequiresReadLock
internal fun moduleNameAt(leaf: PsiElement): PsiElement? =
    outermostAlias(leaf) ?: currentModuleAt(leaf)

/** The outermost node of the alias [leaf] is in. */
@RequiresReadLock
internal fun outermostAlias(leaf: PsiElement): QualifiableAlias? =
    PsiTreeUtil.getParentOfType(leaf, QualifiableAlias::class.java, false)?.outerMostQualifiableAlias()

/** The `__MODULE__` [leaf] is in. */
@RequiresReadLock
internal fun currentModuleAt(leaf: PsiElement): PsiElement? =
    generateSequence(leaf) { it.parent }.firstOrNull { it is Call || it is ElixirVariable }?.takeIf(__MODULE__::isUse)

/** The Elixir file that has [range] of [host], which may be a fragment's, and where in it that is. */
@RequiresReadLock
internal fun codeAt(host: PsiFile, range: TextRange): Pair<ElixirFile, TextRange>? {
    val (file, place) = fragmentRange(host, range) ?: (host to range)

    return (file.viewProvider.getPsi(ElixirLanguage) as? ElixirFile)?.let { it to place }
}
