package org.elixir_lang.psi.scope.module

import com.intellij.codeInsight.lookup.LookupElement
import com.intellij.psi.*
import com.intellij.psi.stubs.StubIndex
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.psi.util.contextOfType
import org.elixir_lang.psi.*
import org.elixir_lang.psi.call.Call
import org.elixir_lang.psi.call.CanonicallyNamed
import org.elixir_lang.psi.call.Named
import org.elixir_lang.psi.impl.ElixirPsiImplUtil
import org.elixir_lang.psi.impl.QualifiableAliasImpl
import org.elixir_lang.psi.impl.maybeModularNameToModulars
import org.elixir_lang.psi.scope.LookupElementByLookupName
import org.elixir_lang.psi.scope.Module
import org.elixir_lang.psi.stub.index.ModularName
import org.elixir_lang.utils.ElixirModulesUtil
import org.elixir_lang.reference.resolver.Module as ModuleResolver
import org.elixir_lang.structure_view.element.modular.Module as ModuleElement

/** The module names offered at [entrance], with no element [excluded] backing one. */
class Variants(private val entrance: PsiElement, private val excluded: (PsiElement) -> Boolean) : Module() {
    /**
     * Decides whether `match` matches the criteria being searched for.  All other [.execute] methods
     * eventually end here.
     *
     * @param match
     * @param aliasedName
     * @param state
     * @return `true` to keep processing; `false` to stop processing.
     */
    override fun executeOnAliasedName(match: PsiNamedElement, aliasedName: String, state: ResolveState): Boolean {
        // With no qualifier, Elixir offers an alias by its own name, and no module under it
        if ('.' !in aliasedName) {
            put(aliasedName, match)
        }

        return true
    }

    override fun executeOnModularName(modular: Named, modularName: String, state: ResolveState): Boolean {
        // A nested `defmodule Ns.Leaf` aliases its first segment, `Ns`.
        if ('.' in modularName && MultiResolve.nestedAliasHead(modular, modularName) != null) {
            put(modularName.substringBefore('.'), writtenFirstSegment(modular))
        }

        return executeOnAliasedName(modular, modularName, state)
    }

    private val lookupElementByLookupName: LookupElementByLookupName = LookupElementByLookupName()

    private fun put(name: String, element: PsiElement) {
        if (!excluded(element)) lookupElementByLookupName.put(name, element)
    }

    /** Puts all `aliases` in scope from `entrance` in `lookupElementByLookupName`. */
    private fun putAliases(): Variants = apply { walkInScope(this, entrance) }

    /**
     * Puts the first segment of each project module's name, as Elixir offers the next segment of a name: the module of
     * that name, else, for a namespace no module defines, where a module under it writes the segment.
     */
    private fun putProject(): Variants {
        for ((segment, names) in modularNames(entrance).groupBy { it.substringBefore('.') }) {
            if (isAlias(segment) && !lookupElementByLookupName.contains(segment)) {
                segmentElement(entrance, segment, names, excluded)?.let { lookupElementByLookupName.put(segment, it) }
            }
        }

        return this
    }

    private fun lookupElements(): Collection<LookupElement> = lookupElementByLookupName.lookupElements()

    companion object {
        /** The module names offered at [entrance], with no element [excluded] backing one. */
        fun lookupElements(entrance: QualifiableAlias, excluded: (PsiElement) -> Boolean = { false }): Collection<LookupElement> =
                (entrance.contextOfType<ElixirMultipleAliases>()?.let { (it.parent as QualifiedMultipleAliases).qualifier() }
                        ?: entrance.qualifier())
                        // after a qualifier, only the modules under what it names, as written after its `.`
                        ?.let { relativeLookupElements(it, excluded) }
                        // with no qualifier, the aliases in scope and each project module's first segment
                        ?: Variants(entrance, excluded).putAliases().putProject().lookupElements()

        /**
         * Any modules under the namespace `qualifier` names, as Elixir expands it: as written where no alias in scope
         * applies to it ([ModuleResolver.writtenName]), else with its first segment read through the alias in scope that
         * gives it. Where no alias applies, the modules it names come first, with those stripped off the final names, and
         * the namespace only where no module defines it. A call, such as `__MODULE__` or `unquote(__MODULE__)`, names the
         * namespace [QualifiableAliasImpl.callQualifierName] gives.
         */
        private fun relativeLookupElements(qualifier: PsiElement, excluded: (PsiElement) -> Boolean): Collection<LookupElement> {
            if (qualifier is Call) {
                return QualifiableAliasImpl.callQualifierName(qualifier)
                    ?.let { namespacesRelativeLookupElements(qualifier, setOf(it), excluded) }
                    .orEmpty()
            }

            val written = (qualifier as? QualifiableAlias)?.let(ModuleResolver::writtenName)
            val namespace = written?.let { if (it.absolute) it.name else unaliased(it.name, qualifier) }

            val modulars = if (namespace != written?.name) {
                emptySet()
            } else {
                qualifier.maybeModularNameToModulars(qualifier.containingFile, useCall = null, incompleteCode = false)
            }

            return when {
                modulars.isNotEmpty() -> modularsRelativeLookupElements(qualifier, modulars, excluded)
                namespace != null -> namespacesRelativeLookupElements(qualifier, setOf(namespace), excluded)
                else -> emptyList()
            }
        }

        /**
         * [name], written at [entrance], with its first segment read through the alias in scope there that gives it,
         * and what that gives read again where it is written, each alias's target once, as Elixir expands an alias.
         */
        private fun unaliased(name: String, entrance: PsiElement, read: MutableSet<PsiElement> = HashSet()): String {
            val first = name.substringBefore('.')
            val aliasHead = AliasHead(first).also { walkInScope(it, entrance) }
            val unaliased = aliasHead.head?.let { it + name.removePrefix(first) } ?: return name

            return aliasHead.target?.takeIf(read::add)?.let { unaliased(unaliased, it, read) } ?: unaliased
        }

        /**
         * Any modules under `modulars` with each `modular` stripped off the final names for the respective nested one
         */
        private fun modularsRelativeLookupElements(
            entrance: PsiElement,
            modulars: Set<PsiNamedElement>,
            excluded: (PsiElement) -> Boolean
        ): Collection<LookupElement> =
                modulars
                        .asSequence()
                        .filterIsInstance<CanonicallyNamed>()
                        .flatMap { it.canonicalNameSet().asSequence() }
                        .toSet()
                        .let { namespacesRelativeLookupElements(entrance, it, excluded) }

        /**
         * Any modules under the `namespace`, with the namespace stripped of the final names.
         */
        private fun namespacesRelativeLookupElements(
            entrance: PsiElement,
            namespaces: Set<String>,
            excluded: (PsiElement) -> Boolean
        ): Collection<LookupElement> =
            relativeLookupElements(entrance, namespaces.map { namespace -> org.elixir_lang.Module.split(namespace) }, excluded)

        private fun relativeLookupElements(
            entrance: PsiElement,
            splitNamespaces: List<List<String>>,
            excluded: (PsiElement) -> Boolean
        ): Collection<LookupElement> {
            val lookupElementByLookupName = LookupElementByLookupName()

            for (name in modularNames(entrance)) {
                val splitName = org.elixir_lang.Module.split(name)

                for (splitNamespace in splitNamespaces) {
                    val splitRelativeName = org.elixir_lang.Module.relative(
                            ancestors = splitNamespace,
                            descendants = splitName
                    )

                    if (splitRelativeName.isNotEmpty()) {
                        val aliasedNestedName = org.elixir_lang.Module.concat(splitRelativeName)

                        if (isAlias(aliasedNestedName) && !lookupElementByLookupName.contains(aliasedNestedName)) {
                            preferredNamedElement(entrance, name, excluded)?.let { lookupElementByLookupName.put(aliasedNestedName, it) }
                        }
                    }
                }
            }

            return lookupElementByLookupName.lookupElements()
        }

        /**
         * The names of the project's modulars, read out whole because [preferredNamedElement] reads the index for each
         * and a stub index read must not nest under another.
         */
        private fun modularNames(entrance: PsiElement): Collection<String> =
            StubIndex.getInstance().getAllKeys(ModularName.KEY, entrance.project)

        /**
         * The first of the modulars named `name` that [ModuleResolver.resolvePreferred] returns from `entrance`, but one
         * [excluded].
         */
        private fun preferredNamedElement(entrance: PsiElement, name: String, excluded: (PsiElement) -> Boolean): PsiNamedElement? =
            ModuleResolver
                .resolvePreferred(entrance, name, incompleteCode = false, inScope = false)
                .firstNotNullOfOrNull { (it.element as? PsiNamedElement)?.takeUnless(excluded) }

        /**
         * The element of a name's first [segment], [names] being the project's modules whose names start with it: the
         * module named [segment], else where the first of [names] that resolves writes [segment], else that module; none
         * [excluded].
         */
        private fun segmentElement(
            entrance: PsiElement,
            segment: String,
            names: List<String>,
            excluded: (PsiElement) -> Boolean
        ): PsiElement? =
            segment.takeIf { it in names }?.let { preferredNamedElement(entrance, it, excluded) }
                ?: names
                    .asSequence()
                    .filter { it != segment }
                    .firstNotNullOfOrNull { preferredNamedElement(entrance, it, excluded) }
                    ?.let(::writtenFirstSegment)

        /**
         * The alias a module's definition writes its name's first segment with: `Hello` of `defmodule Hello.World`, else
         * [modular] itself.
         */
        private fun writtenFirstSegment(modular: PsiElement): PsiElement =
            (modular as? Call)
                ?.let { ModuleElement.nameIdentifier(it) }
                ?.let { firstSegment(it) as? ElixirAlias }
                ?: modular

        /** Whether IEx offers [name] as a module's name, or the rest of one: each segment an alias, as `world` is not. */
        private fun isAlias(name: String): Boolean = ElixirModulesUtil.elixirAliasSegmentsRegex.matches(name)
    }
}

/**
 * Finds the module the alias [name] in scope stands for, through [MultiResolve.head], and where an alias's [target] is
 * written, to read the name it writes through the aliases before it.
 */
private class AliasHead(private val name: String) : Module() {
    var head: String? = null
        private set

    /** Where the [head] an alias gives is written, where [MultiResolve.readInScope] reads it through the aliases there. */
    var target: PsiElement? = null
        private set

    override fun executeOnAliasedName(match: PsiNamedElement, aliasedName: String, state: ResolveState): Boolean =
        if (aliasedName == name) {
            head = MultiResolve.head(match, state)
            target = MultiResolve.target(match, state).takeIf(MultiResolve::readInScope)
            false
        } else {
            true
        }

    override fun executeOnModularName(modular: Named, modularName: String, state: ResolveState): Boolean {
        if (modularName.substringBefore('.') != name) return true
        head = MultiResolve.nestedAliasHead(modular, modularName) ?: return true

        return false
    }
}

/** Walks [processor] over what is in scope at [entrance], up to its file. */
private fun walkInScope(processor: Module, entrance: PsiElement) {
    PsiTreeUtil.treeWalkUp(
        processor,
        entrance,
        entrance.containingFile,
        ResolveState.initial().put(ElixirPsiImplUtil.ENTRANCE, entrance).putInitialVisitedElement(entrance)
    )
}

/** The first segment of the alias [name], itself where it has no qualifier: `Hello` of `Hello.World`. */
internal fun firstSegment(name: PsiElement): PsiElement =
    generateSequence(name) { (it as? QualifiedAlias)?.qualifier() }.last()
