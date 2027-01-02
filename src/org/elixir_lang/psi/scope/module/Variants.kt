package org.elixir_lang.psi.scope.module

import com.intellij.codeInsight.completion.InsertHandler
import com.intellij.codeInsight.completion.PrefixMatcher
import com.intellij.codeInsight.lookup.LookupElement
import com.intellij.codeInsight.lookup.LookupElementWeigher
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.*
import com.intellij.psi.impl.FakePsiElement
import com.intellij.psi.search.GlobalSearchScope
import com.intellij.psi.search.ProjectScope
import com.intellij.psi.stubs.StubIndex
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.psi.util.contextOfType
import org.elixir_lang.code_insight.completion.insert_handler.StructName
import org.elixir_lang.declaration.DefinedStruct
import org.elixir_lang.declaration.Feature
import org.elixir_lang.declaration.sourceFor
import org.elixir_lang.psi.*
import org.elixir_lang.psi.call.Call
import org.elixir_lang.psi.call.CanonicallyNamed
import org.elixir_lang.psi.call.Named
import org.elixir_lang.psi.impl.ElixirPsiImplUtil
import org.elixir_lang.psi.impl.QualifiableAliasImpl
import org.elixir_lang.psi.impl.maybeModularNameToModulars
import org.elixir_lang.psi.scope.LookupElementByLookupName
import org.elixir_lang.psi.scope.Module
import org.elixir_lang.psi.scope.VisitedElementSetResolveResult
import org.elixir_lang.psi.stub.index.ModularName
import org.elixir_lang.reference.resolver.cutFrom
import org.elixir_lang.utils.ElixirModulesUtil
import org.elixir_lang.Module as ElixirModule
import org.elixir_lang.reference.resolver.Module as ModuleResolver
import org.elixir_lang.structure_view.element.modular.Module as ModuleElement
import java.util.concurrent.ConcurrentHashMap

/**
 * The module names offered at [entrance], with no element [excluded] backing one, and, at a struct's name, only those
 * [structs] lets through.
 */
class Variants private constructor(
    private val entrance: PsiElement,
    private val excluded: (PsiElement) -> Boolean,
    private val structs: Structs?
) : Module() {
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
            put(aliasedName) { match }
        }

        return true
    }

    override fun executeOnModularName(modular: Named, modularName: String, state: ResolveState): Boolean {
        // A nested `defmodule Ns.Leaf` aliases its first segment, `Ns`.
        if ('.' in modularName && MultiResolve.nestedAliasHead(modular, modularName) != null) {
            put(modularName.substringBefore('.')) { writtenFirstSegment(modular) }
        }

        return executeOnAliasedName(modular, modularName, state)
    }

    private val lookupElementByLookupName: LookupElementByLookupName = structs?.items ?: LookupElementByLookupName()

    /** The aliases in scope at a struct's name, whatever is typed, each with the module it names, read once if asked. */
    private val aliases = HashMap<String, Lazy<String?>>()

    /** Puts [element] under the alias [name]; at a struct's name, only where [structs] offers the module [name] names. */
    private fun put(name: String, element: () -> PsiElement) {
        if (structs == null) {
            put(name, element(), null)
        } else {
            val module by aliases.getOrPut(name) { lazy(LazyThreadSafetyMode.NONE) { unaliased(name, entrance) } }
            if (!structs.matches(name)) return
            val target = module ?: return
            if (structs.offers(target)) put(name, element(), structs.insertHandler(target))
        }
    }

    private fun put(name: String, element: PsiElement, insertHandler: InsertHandler<LookupElement>?) {
        if (!excluded(element)) lookupElementByLookupName.put(name, element, insertHandler)
    }

    /** Puts all `aliases` in scope from `entrance` in `lookupElementByLookupName`. */
    private fun putAliases(): Variants = apply { walkInScope(this, entrance) }

    /**
     * Puts the first segment of each project module's name, as Elixir offers the next segment of a name: the module of
     * that name, else, for a namespace no module defines, where a module under it writes the segment.
     */
    private fun putProject(): Variants {
        val resolve = ModuleResolver.resolvePreferredFrom(entrance)

        for ((segment, names) in modularNames(entrance).groupBy { it.substringBefore('.') }) {
            if (isAlias(segment) && !lookupElementByLookupName.contains(segment)) {
                segmentElement(resolve, segment, names, excluded)?.let { lookupElementByLookupName.put(segment, it) }
            }
        }

        return this
    }

    /**
     * Puts each project module's full name that [structs] offers, as Elixir offers a struct's name with no qualifier,
     * but one whose first segment an alias in scope gives another module, as written it would name a module under that.
     */
    private fun putFullNames(structs: Structs): Variants {
        for (name in modularNames(entrance)) {
            val first = name.substringBefore('.')
            val alias = aliases[first]

            if (alias == null || alias.value == first) {
                structs.put(name, name)
            }
        }

        return this
    }

    private fun lookupElements(): Collection<LookupElement> = lookupElementByLookupName.lookupElements()

    /**
     * A module offered at a struct's name by its index [name], with no element, which the lookup's sorter would resolve
     * for every item it weighs; Quick Doc finds the module through [element] when it is asked.
     */
    class OfferedModule(val name: String) {
        /** The module [name] names from [context]. */
        fun element(context: PsiElement): PsiNamedElement? =
            preferredNamedElement(ModuleResolver.resolvePreferredFrom(context), name) { false }
    }

    /**
     * The element of an item for a namespace no module defines: [module], under it, writes the [segment] offered. Its
     * navigation element is that alias, read only when asked for, as reading it parses the module's file.
     */
    class NamespaceSegment(private val segment: String, module: Call) : FakePsiElement() {
        private val module = module.createSmartPointer()

        override fun getName(): String = segment
        override fun getParent(): PsiElement? = module.element?.containingFile
        override fun isValid(): Boolean = module.element != null
        override fun getNavigationElement(): PsiElement = module.element?.let(::writtenFirstSegment) ?: this
    }

    /**
     * Ranks an [OfferedModule], a module's full name, below an alias in scope. Under a qualifier every item is one, so none
     * is ranked.
     */
    object AliasFirst : LookupElementWeigher("elixirAliasFirst") {
        override fun weigh(element: LookupElement): Boolean = element.`object` is OfferedModule
    }

    /**
     * Ranks an [OfferedModule] defined in [project]'s content above one defined only in a library, as proximity ranks an
     * item with an element; every other item is left to proximity. Each module is looked up once, when first weighed,
     * as the index's keys can't be read by scope.
     */
    class ProjectFirst(private val project: Project) : LookupElementWeigher("elixirProjectModuleFirst") {
        private val libraryOnly = ConcurrentHashMap<String, Boolean>()

        override fun weigh(element: LookupElement): Boolean =
            (element.`object` as? OfferedModule)?.name?.let { name ->
                libraryOnly.computeIfAbsent(name) { isLibraryOnly(it, project) }
            } ?: false
    }

    /**
     * At a struct's name, which of the modules offered define a struct, as Elixir offers only those: a module that
     * defines no struct, or an exception's, is left out, and one whose struct can't be read is kept. Only a name
     * [matcher] lets through is asked about, as `expand_structs` loads only the modules under what is typed. Each item is
     * handed to [offer] as its module is answered, as one that waits on an expansion can take seconds.
     */
    private class Structs(
        private val entrance: PsiElement,
        private val matcher: PrefixMatcher,
        offer: (LookupElement) -> Unit
    ) {
        val items = LookupElementByLookupName(offer)
        private val source = sourceFor(Feature.COMPLETION)
        private val answers = HashMap<String, DefinedStruct>()
        private val scope by lazy { GlobalSearchScope.allScope(entrance.project) }
        private val cut by lazy { cutFrom(entrance) }

        /** Whether completion shows [lookupName] for what is typed. */
        fun matches(lookupName: String): Boolean = matcher.prefixMatches(lookupName)

        /**
         * Puts the module whose index name is [name] into [items] under [lookupName], with no element, where completion
         * shows [lookupName] for what is typed, the module is offered, and a file the code isn't cut from
         * ([cutFrom]) defines it.
         */
        fun put(lookupName: String, name: String) {
            if (!matches(lookupName) || !isAlias(lookupName) || items.contains(lookupName)) return

            // none for a deleted module, whose name the index keeps
            val files = indexedIn(name, entrance.project, scope).toList()
            if (files.isNotEmpty() && offers(name) && files.any { !cut(it) }) {
                items.put(lookupName, OfferedModule(name), insertHandler(name))
            }
        }

        /** Whether the module whose index name is [name] is offered. */
        fun offers(name: String): Boolean =
            when (answer(name)) {
                is DefinedStruct.Struct, DefinedStruct.Unknown -> true
                is DefinedStruct.Exception, DefinedStruct.NotStruct -> false
            }

        /** How the module whose index name is [name] is inserted: with its braces where its struct's fields are known. */
        fun insertHandler(name: String): InsertHandler<LookupElement>? = StructName.takeIf { answer(name) is DefinedStruct.Struct }

        private fun answer(name: String): DefinedStruct =
            answers.getOrPut(name) {
                // a name with no value can't be asked about
                ElixirModule.atom(name)?.let { source.definedStruct(it, entrance) } ?: DefinedStruct.Unknown
            }
    }

    companion object {
        /**
         * The module names offered at [entrance], with no element [excluded] backing one; none at a struct's name, where
         * completion asks [structLookupElements] with what is typed.
         */
        fun lookupElements(entrance: QualifiableAlias, excluded: (PsiElement) -> Boolean = { false }): Collection<LookupElement> =
            if (isStructName(entrance)) emptyList() else lookupElements(entrance, excluded, null)

        /**
         * At a struct's name, hands [offer] the names of the modules that define a struct, of those [matcher] lets through,
         * each as it is answered: the aliases in scope, then the full names. Hands it none where [entrance] is no struct's
         * name.
         */
        fun structLookupElements(entrance: QualifiableAlias, matcher: PrefixMatcher, offer: (LookupElement) -> Unit) {
            if (isStructName(entrance)) lookupElements(entrance, { false }, Structs(entrance, matcher, offer))
        }

        private fun lookupElements(
            entrance: QualifiableAlias,
            excluded: (PsiElement) -> Boolean,
            structs: Structs?
        ): Collection<LookupElement> {
            return (entrance.contextOfType<ElixirMultipleAliases>()?.let { (it.parent as QualifiedMultipleAliases).qualifier() }
                ?: entrance.qualifier())
                // after a qualifier, only the modules under what it names, as written after its `.`
                ?.let { relativeLookupElements(it, excluded, structs) }
                ?: Variants(entrance, excluded, structs).putAliases().let { variants ->
                    // with no qualifier, at a struct's name the full names, else each project module's first segment
                    structs?.let(variants::putFullNames) ?: variants.putProject()
                }.lookupElements()
        }

        /** Whether [entrance] is a struct's whole name. */
        private fun isStructName(entrance: QualifiableAlias): Boolean = namedStruct(entrance) != null

        /**
         * Any modules under the namespace `qualifier` names, as Elixir expands it: as written where no alias in scope
         * applies to it ([ModuleResolver.writtenName]), else with its first segment read through the alias in scope that
         * gives it. Where no alias applies, the modules it names come first, with those stripped off the final names, and
         * the namespace only where no module defines it. A call, such as `__MODULE__` or `unquote(__MODULE__)`, names the
         * namespace [QualifiableAliasImpl.callQualifierName] gives.
         */
        private fun relativeLookupElements(
            qualifier: PsiElement,
            excluded: (PsiElement) -> Boolean,
            structs: Structs?
        ): Collection<LookupElement> {
            if (qualifier is Call) {
                return QualifiableAliasImpl.callQualifierName(qualifier)
                    ?.let { namespacesRelativeLookupElements(qualifier, setOf(it), excluded, structs) }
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
                modulars.isNotEmpty() -> modularsRelativeLookupElements(qualifier, modulars, excluded, structs)
                namespace != null -> namespacesRelativeLookupElements(qualifier, setOf(namespace), excluded, structs)
                else -> emptyList()
            }
        }

        /**
         * [name], written at [entrance], with its first segment read through the alias in scope there that gives it,
         * and what that gives read again where it is written, each alias's target once, as Elixir expands an alias;
         * `null` where that alias names no module.
         */
        private fun unaliased(name: String, entrance: PsiElement, read: MutableSet<PsiElement> = HashSet()): String? {
            val first = name.substringBefore('.')
            val inScope = MultiResolve.inScope(first, incompleteCode = false, entrance, resolves = false)
            if (!inScope.aliased) return name

            val unaliased = (inScope.aliasHead ?: return null) + name.removePrefix(first)
            val target = inScope.aliasTarget?.takeIf(read::add) ?: return unaliased

            return unaliased(unaliased, target, read)
        }

        /**
         * Any modules under `modulars` with each `modular` stripped off the final names for the respective nested one
         */
        private fun modularsRelativeLookupElements(
            entrance: PsiElement,
            modulars: Set<PsiNamedElement>,
            excluded: (PsiElement) -> Boolean,
            structs: Structs?
        ): Collection<LookupElement> =
                modulars
                        .asSequence()
                        .filterIsInstance<CanonicallyNamed>()
                        .flatMap { it.canonicalNameSet().asSequence() }
                        .toSet()
                        .let { namespacesRelativeLookupElements(entrance, it, excluded, structs) }

        /**
         * Any modules under the `namespace`, with the namespace stripped of the final names.
         */
        private fun namespacesRelativeLookupElements(
            entrance: PsiElement,
            namespaces: Set<String>,
            excluded: (PsiElement) -> Boolean,
            structs: Structs?
        ): Collection<LookupElement> {
            val splitNamespaces = namespaces.map { namespace -> org.elixir_lang.Module.split(namespace) }
            val lookupElementByLookupName = structs?.items ?: LookupElementByLookupName()
            val resolve = ModuleResolver.resolvePreferredFrom(entrance)

            for (name in modularNames(entrance)) {
                val splitName = org.elixir_lang.Module.split(name)

                for (splitNamespace in splitNamespaces) {
                    val splitRelativeName = org.elixir_lang.Module.relative(
                            ancestors = splitNamespace,
                            descendants = splitName
                    )

                    if (splitRelativeName.isNotEmpty()) {
                        val aliasedNestedName = org.elixir_lang.Module.concat(splitRelativeName)

                        if (structs != null) {
                            structs.put(aliasedNestedName, name)
                        } else if (isAlias(aliasedNestedName) && !lookupElementByLookupName.contains(aliasedNestedName)) {
                            preferredNamedElement(resolve, name, excluded)?.let { lookupElementByLookupName.put(aliasedNestedName, it) }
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

        /** The first of the modulars named `name` that [resolve] returns, but one [excluded]. */
        private fun preferredNamedElement(
            resolve: (String) -> List<VisitedElementSetResolveResult>,
            name: String,
            excluded: (PsiElement) -> Boolean
        ): PsiNamedElement? =
            resolve(name)
                .firstNotNullOfOrNull { (it.element as? PsiNamedElement)?.takeUnless(excluded) }

        /**
         * The element of a name's first [segment], [names] being the project's modules whose names start with it: the
         * module named [segment], else a [NamespaceSegment] of the first of [names] that resolves, or that module where
         * it is decompiled; none [excluded].
         */
        private fun segmentElement(
            resolve: (String) -> List<VisitedElementSetResolveResult>,
            segment: String,
            names: List<String>,
            excluded: (PsiElement) -> Boolean
        ): PsiElement? =
            segment.takeIf { it in names }?.let { preferredNamedElement(resolve, it, excluded) }
                ?: names
                    .asSequence()
                    .filter { it != segment }
                    .firstNotNullOfOrNull { preferredNamedElement(resolve, it, excluded) }
                    ?.let { module -> if (module is Call) NamespaceSegment(segment, module) else module }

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

/** Whether no file in [project]'s content defines a module named [name], so only its libraries may. */
internal fun isLibraryOnly(name: String, project: Project): Boolean =
    indexedIn(name, project, ProjectScope.getContentScope(project)).none()

/** The files in [scope] a module named [name] is indexed in; reads file ids, resolving nothing. */
internal fun indexedIn(name: String, project: Project, scope: GlobalSearchScope): Sequence<VirtualFile> =
    StubIndex.getInstance().getContainingFilesIterator(ModularName.KEY, name, project, scope).asSequence()
