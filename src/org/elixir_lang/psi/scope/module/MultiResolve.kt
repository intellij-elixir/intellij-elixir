package org.elixir_lang.psi.scope.module

import com.intellij.openapi.project.DumbService
import com.intellij.openapi.util.RecursionManager
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiNamedElement
import com.intellij.psi.ResolveState
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.Module.concat
import org.elixir_lang.Module.split
import org.elixir_lang.psi.*
import org.elixir_lang.psi.__module__.CompiledBy
import org.elixir_lang.psi.__module__.compiledBy
import org.elixir_lang.psi.call.Call
import org.elixir_lang.psi.call.CanonicallyNamed
import org.elixir_lang.psi.call.Named
import org.elixir_lang.psi.impl.ElixirPsiImplUtil.ENTRANCE
import org.elixir_lang.psi.impl.call.body
import org.elixir_lang.psi.impl.moduleName
import org.elixir_lang.psi.scope.Module
import org.elixir_lang.psi.scope.ResolveResultOrderedSet
import org.elixir_lang.psi.scope.VisitedElementSetResolveResult
import org.elixir_lang.psi.scope.maxScope
import org.elixir_lang.reference.module.UnaliasedName
import org.elixir_lang.reference.resolver.Module as ModuleResolver

/** @property resolves whether what an alias gives is looked up, rather than only which alias gives the name ([aliased]) */
class MultiResolve internal constructor(
    private val name: String,
    private val incompleteCode: Boolean,
    private val resolves: Boolean = true,
) : Module() {
    private val namePartList = split(name)

    /**
     * Decides whether `match` matches the criteria being searched for.  All other [.execute] methods
     * eventually end here.
     *
     * @return `true` to keep processing; `false` to stop processing.
     */
    override fun executeOnAliasedName(match: PsiNamedElement,
                                      aliasedName: String,
                                      state: ResolveState): Boolean {
        // An alias nearer the entrance gave the name its module, replacing this one.
        if (aliased) return false

        if (aliasedName == name) {
            // `require Foo, as: M` serves `M` as `alias Foo, as: M` does, as well as the `require` call itself
            state.get(REQUIRE_CALL)?.let {
                resolveResultOrderedSet.add(match, it.text, true, state.visitedElementSet())
            }

            // adds `defmodule Foo.SSH` for `alias Foo.SSH`, and `Foo.SSH` and `defmodule Foo.SSH` for
            // `alias Foo.SSH, as: FSSH`
            addUnaliased(match, state, emptyList())
        } else {
            // alias Foo.SSH, then SSH.Key is name; `require Foo, as: M` serves `M.Key` as `alias Foo, as: M` does
            if (aliasedName == namePartList[0]) {
                addUnaliased(match, state, namePartList.drop(1))
            } else if (aliasedName.startsWith(name)) {
                resolveResultOrderedSet.add(match, "alias ${match.text}", false, state.visitedElementSet())
            }
        }

        // Once an alias gives the name, a farther one adds nothing (the guard above), so the walk ends here
        return !aliased && resolveResultOrderedSet.keepProcessing(incompleteCode)
    }

    override fun executeOnModularName(modular: Named, modularName: String, state: ResolveState): Boolean {
        // An alias nearer the entrance gave the name its module, so a module written with that name is another.
        if (aliased) return false

        // `defmodule Ns.Leaf` in `Outer` aliases `Ns` to `Outer.Ns`, so `Ns` is `Outer.Ns` and `Ns.Other` is
        // `Outer.Ns.Other`; a nested `defmodule Short` aliases `Short` to `Outer.Short`, itself
        val head =
            if (namePartList[0] == modularName.substringBefore('.') && !DumbService.isDumb(modular.project)) {
                nestedAliasHead(modular, modularName)
            } else {
                null
            }

        if (head != null) {
            aliased = true
            aliasHead = head
        }

        if (modularName == name) {
            resolveResultOrderedSet.add(modular, modularName, true, state.visitedElementSet())
        } else {
            if (head != null) {
                addResolved(
                    modular,
                    concat(listOf(head) + namePartList.drop(1)),
                    state.putVisitedElement(modular).visitedElementSet(),
                    inScope = false
                )
            }

            if (modularName.startsWith(name)) {
                resolveResultOrderedSet.add(modular, modularName, false, state.visitedElementSet())
            }
        }

        return !aliased && resolveResultOrderedSet.keepProcessing(incompleteCode)
    }

    fun resolveResults(): List<VisitedElementSetResolveResult> = resolveResultOrderedSet.toList()

    /**
     * Whether an alias in scope stands for the name, or for its first segment, so the name is the module the alias gives,
     * defined or not.
     */
    var aliased: Boolean = false
        private set

    /** The module the alias that gives the name ([aliased]) stands for; `null` where it names no module. */
    var aliasHead: String? = null
        private set

    /** Where that alias's [aliasHead] is written, where it is read through the aliases there ([readInScope]). */
    var aliasTarget: PsiElement? = null
        private set

    private val resolveResultOrderedSet = ResolveResultOrderedSet()

    /**
     * Adds the modules [match] stands for, followed by [tail], the segments written after its name: an `as:` directive's
     * first argument where [state] carries the directive, else `match` itself.
     */
    private fun addUnaliased(match: PsiNamedElement, state: ResolveState, tail: List<String>) {
        if (DumbService.isDumb(match.project)) return

        aliased = true
        // An alias of something that is not a module resolves to nothing
        val head = head(match, state) ?: return
        val unaliased = target(match, state)
        val inScope = readInScope(unaliased)
        aliasHead = head
        aliasTarget = unaliased.takeIf { inScope }

        val visitedElementSet = state.putVisitedElement(match).putVisitedElement(unaliased).visitedElementSet()
        val unaliasedName = concat(listOf(head) + tail)

        // the name looked for holds the segments after the alias's own: `Target.Missing` is not `Target`
        addResolved(unaliased, unaliasedName, visitedElementSet, inScope)
    }

    /** Adds what [unaliasedName] resolves to from [entrance], each reached through [visitedElementSet]. */
    private fun addResolved(
        entrance: PsiElement,
        unaliasedName: String,
        visitedElementSet: Set<PsiElement>,
        inScope: Boolean
    ) {
        if (!resolves) return

        // Keyed on where the lookup starts, not the name: `alias Foo.Bar` under `alias Foo` asks for `Foo.Bar` twice, from
        // two places, and each reads the aliases before it
        RECURSION_GUARD.doPreventingRecursion(entrance, false) {
            for (result in ModuleResolver.resolveAll(entrance, unaliasedName, incompleteCode, inScope)) {
                val resolvedElement = result.element

                resolveResultOrderedSet.add(
                    resolvedElement,
                    (resolvedElement as? NamedElement)?.name ?: unaliasedName,
                    result.isValidResult,
                    visitedElementSet + result.visitedElementSet
                )
            }
        }
    }

    companion object {
        private val RECURSION_GUARD =
                RecursionManager.createGuard<PsiElement>("org.elixir_lang.psi.scope.module.MultiResolve")

        /**
         * The module the alias [match] stands for: an `as:` directive's first argument where [state] carries the
         * directive, else [match]'s own name. Null where it names no module.
         */
        @RequiresReadLock
        private fun head(match: PsiNamedElement, state: ResolveState): String? =
            when (val directive = asDirective(state)) {
                null -> UnaliasedName.unaliasedName(match)
                else -> Alias.aliasTargetName(directive)
            }

        /** Where the module the alias [match] stands for is written: an `as:` directive's first argument, else [match]. */
        @RequiresReadLock
        private fun target(match: PsiNamedElement, state: ResolveState): PsiNamedElement =
            asDirective(state)?.let { Alias.firstArgument(it) as? PsiNamedElement } ?: match

        /**
         * Whether the name [target] writes is read through the aliases before it, as Elixir reads it: `alias NS.Foo` then
         * `require Foo, as: M` gives `NS.Foo`, though a `Foo` is defined too. An `Elixir.`-rooted name is the module it
         * says, as is a `__MODULE__`-headed one ([ModuleResolver.writtenName]), and a first argument that is no alias is
         * not looked up among them.
         */
        @RequiresReadLock
        private fun readInScope(target: PsiElement): Boolean =
            when (target) {
                is QualifiableAlias -> !ModuleResolver.writtenName(target).absolute
                is ElixirAtom -> moduleName(target)?.absolute != true
                else -> false
            }

        /** The `alias` or `require` whose `as:` gave the name [state] is at; only an `as:` directive sets either. */
        private fun asDirective(state: ResolveState): Call? = state.get(ALIAS_CALL) ?: state.get(REQUIRE_CALL)

        /**
         * The module a nested [modular], written [name], aliases its first segment to, as Elixir's `defmodule` does:
         * `Outer.Ns` for `defmodule Ns.Leaf` in `Outer`; `null` where [modular] is not nested, or [name] is `Elixir.`- or
         * `__MODULE__`-headed.
         */
        @RequiresReadLock
        internal fun nestedAliasHead(modular: PsiElement, name: String): String? {
            val canonicalName = (modular as? CanonicallyNamed)?.canonicalName() ?: return null

            return canonicalName
                .takeIf { it.endsWith(".$name") }
                ?.removeSuffix(name.removePrefix(name.substringBefore('.')))
        }

        /**
         * Whether [name], what [modular] is written with, stands for it at [entrance], as Elixir's `defmodule` aliases
         * lexically: a module that is not nested always; a nested one from its `defmodule` on, its own body included,
         * in the scope that [keepsItsAliases] around it.
         */
        @RequiresReadLock
        internal fun holdsAt(modular: PsiElement, name: String, entrance: PsiElement?): Boolean {
            val compiledBy = entrance?.takeIf { it.containingFile != modular.containingFile }?.let(::compiledBy)
            // A template's code is compiled where its sigil is, a template file's at the end of its module's body.
            val place = when (compiledBy) {
                is CompiledBy.Sigil -> return holdsAt(modular, name, compiledBy.sigil)
                is CompiledBy.Modular -> compiledBy.modular.body()
                CompiledBy.Unfound, null -> entrance
            }
            if (place?.containingFile != modular.containingFile) return true
            val offset = place.textRange.run { if (compiledBy is CompiledBy.Modular) endOffset else startOffset }

            // The lexical test first: it is cheaper than the canonical name `nestedAliasHead` builds, and its offset
            // test than the walk to the scope.
            return offset >= modular.textRange.startOffset &&
                PsiTreeUtil.isAncestor(aliasScope(modular), place, false) ||
                nestedAliasHead(modular, name) == null
        }

        /** The element around [modular] that [keepsItsAliases], or its file. */
        private fun aliasScope(modular: PsiElement): PsiElement =
            generateSequence(modular.parent) { it.parent }.first { it is PsiFile || keepsItsAliases(it) }

        /**
         * [name] resolved in the scope at [entrance]: its [resolveResults], where it [resolves], and whether an alias gave
         * it ([aliased]).
         */
        fun inScope(name: String, incompleteCode: Boolean, entrance: PsiElement, resolves: Boolean = true): MultiResolve =
                inScope(name, incompleteCode, entrance, resolves, ResolveState.initial())

        private fun inScope(name: String,
                            incompleteCode: Boolean,
                            entrance: PsiElement,
                            resolves: Boolean,
                            state: ResolveState): MultiResolve {
            val multiResolve = MultiResolve(name, incompleteCode, resolves)
            val maxScope = maxScope(entrance)

            PsiTreeUtil.treeWalkUp(
                    multiResolve,
                    entrance,
                    maxScope,
                    state.put(ENTRANCE, entrance).putInitialVisitedElement(entrance)
            )

            return multiResolve
        }
    }
}
