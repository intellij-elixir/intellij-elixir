package org.elixir_lang.reference.resolver

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.project.DumbService
import com.intellij.openapi.roots.LibraryOrSdkOrderEntry
import com.intellij.openapi.roots.LibraryOrderEntry
import com.intellij.openapi.roots.ModuleRootManager
import com.intellij.openapi.roots.OrderRootType
import com.intellij.openapi.roots.ProjectFileIndex
import com.intellij.openapi.vfs.VfsUtilCore
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.openapi.diagnostic.ControlFlowException
import kotlinx.coroutines.CancellationException
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiElementResolveResult
import com.intellij.psi.ResolveResult
import com.intellij.psi.impl.source.resolve.ResolveCache
import com.intellij.psi.search.GlobalSearchScope
import com.intellij.psi.stubs.StubIndex
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.declaration.Feature
import org.elixir_lang.declaration.routedModules
import org.elixir_lang.declaration.sourceFor
import org.elixir_lang.errorreport.Logger
import org.elixir_lang.facet.FacetModels
import org.elixir_lang.mix.buildEnv
import org.elixir_lang.mix.defaultBuildEnv
import org.elixir_lang.mix.sync.isConsolidatedLibraryName
import org.elixir_lang.model.psi.module.ModuleReference
import org.elixir_lang.navigation.isDecompiled
import org.elixir_lang.psi.Alias
import org.elixir_lang.psi.Modular
import org.elixir_lang.psi.NamedElement
import org.elixir_lang.psi.QualifiableAlias
import org.elixir_lang.psi.Require
import org.elixir_lang.psi.Use
import org.elixir_lang.psi.call.Call
import org.elixir_lang.psi.impl.ModuleName
import org.elixir_lang.psi.impl.call.CanonicallyNamedImpl
import org.elixir_lang.psi.impl.moduleName
import org.elixir_lang.psi.scope.VisitedElementSetResolveResult
import org.elixir_lang.psi.scope.module.MultiResolve
import org.elixir_lang.psi.stub.index.ModularName
import org.elixir_lang.reference.Resolver
import org.elixir_lang.sdk.elixir.ElixirSdkLookup


object Module : ResolveCache.PolyVariantResolver<org.elixir_lang.reference.Module> {
    @RequiresReadLock
    override fun resolve(
        module: org.elixir_lang.reference.Module,
        incompleteCode: Boolean
    ): Array<ResolveResult> {
        ApplicationManager.getApplication().assertReadAccessAllowed()

        return expand(referredNames(module.element).flatMap { resolvePreferred(module.element, it, incompleteCode) }).toTypedArray()
    }

    /** Resolves an alias to the module it names as written ([writtenName]), without the directives that name goes through. */
    object Written : ResolveCache.PolyVariantResolver<org.elixir_lang.reference.Module> {
        @RequiresReadLock
        override fun resolve(module: org.elixir_lang.reference.Module, incompleteCode: Boolean): Array<ResolveResult> =
            resolvePreferred(module.element, writtenName(module.element), incompleteCode).toTypedArray<ResolveResult>()
    }

    /** The modules [alias] refers to: each that a Phoenix route made of it goes to, else its [writtenName]. */
    @RequiresReadLock
    fun referredNames(alias: QualifiableAlias): List<ModuleName> =
        routedNames(alias).ifEmpty { listOf(writtenName(alias)) }

    /** The modules the Phoenix routes made of [alias] go to, by [feature]'s source; none where no route was. */
    @RequiresReadLock
    fun routedNames(alias: QualifiableAlias, feature: Feature = Feature.SYMBOL_REFERENCES): List<ModuleName> =
        sourceFor(feature).routeArguments(alias).routedModules().map(ModuleReference::moduleName)

    /**
     * The module [alias] names as written, [ModuleName.absolute] where no `alias` in scope applies to it: a name rooted at
     * `Elixir` is the module it says, a name headed by `__MODULE__` is under the module itself, which no `alias` rewrites,
     * and any other name goes through the aliases in scope.
     */
    @RequiresReadLock
    fun writtenName(alias: QualifiableAlias): ModuleName =
        moduleName(alias)?.let { writtenName(it, alias.fullyQualifiedName()) }
            ?: ModuleName(alias.fullyQualifiedName(), absolute = false)

    /** [writtenName] of a module [written], its `__MODULE__` head expanded to [expanded]. */
    fun writtenName(written: ModuleName, expanded: String): ModuleName =
        if (written.absolute) written else ModuleName(expanded, CanonicallyNamedImpl.isModuleRelative(written.name))

    /** [resolvePreferred] for [module], through the aliases in scope unless it is absolute. */
    @RequiresReadLock
    fun resolvePreferred(element: PsiElement, module: ModuleName, incompleteCode: Boolean): List<VisitedElementSetResolveResult> =
        resolvePreferred(element, module.name, incompleteCode, inScope = !module.absolute)

    @RequiresReadLock
    fun resolve(
        element: PsiElement,
        name: String,
        incompleteCode: Boolean,
        inScope: Boolean = true
    ): Array<ResolveResult> = expand(resolvePreferred(element, name, incompleteCode, inScope)).toTypedArray()

    private fun expand(visitedElementSetResolveResultList: List<VisitedElementSetResolveResult>): List<PsiElementResolveResult> =
        visitedElementSetResolveResultList
            .flatMap { visitedElementSetResolveResult ->
                val visitedElementSet = visitedElementSetResolveResult.visitedElementSet
                val validResult = visitedElementSetResolveResult.isValidResult

                val pathResolveResultList =
                    visitedElementSet
                        .filter { visitedElement ->
                            visitedElement.let { it as? Call }?.let { visitedCall ->
                                Alias.`is`(visitedCall) || Require.`is`(visitedCall) || Use.`is`(visitedCall)
                            } ?: false
                        }
                        .map { PsiElementResolveResult(it, validResult) }

                val terminalResolveResult = PsiElementResolveResult(
                    visitedElementSetResolveResult.element,
                    visitedElementSetResolveResult.isValidResult
                )

                listOf(terminalResolveResult) + pathResolveResultList
            }
            // deduplicate shared `defdelegate`, `import`, or `use`
            .groupBy { it.element }
            .map { (_, resolveResults) -> resolveResults.first() }

    /**
     * The modulars named [name], preferring valid ones, then, among the modules' declarations, source over a compiled
     * copy, then those under the caller's IDE module. A result that is no module's declaration ([Modular.is]), as
     * `require Count, as: C` gives `C` itself for `C`, is kept beside the declarations and displaces none of them. The
     * one place a name becomes modulars, whichever way the module was written.
     *
     * @param name an index name verbatim: `Mod` for `Mod` and `:"Elixir.Mod"`, `:lists` for `:lists`.
     * @param inScope whether to look at the `alias`es in scope first.
     */
    @RequiresReadLock
    fun resolvePreferred(
        element: PsiElement,
        name: String,
        incompleteCode: Boolean,
        inScope: Boolean,
    ): List<VisitedElementSetResolveResult> =
        preferred(element, resolveAll(element, name, incompleteCode, inScope), incompleteCode)

    /**
     * [resolvePreferred] from [element] for each name a list offers, none of which an alias applies to, the scope of
     * [element] worked out once for them all.
     */
    @RequiresReadLock
    fun resolvePreferredFrom(element: PsiElement): (String) -> List<VisitedElementSetResolveResult> {
        val scope = searchScope(element)

        return { name ->
            preferred(
                element,
                resolveAll(element, name, incompleteCode = false, inScope = false, scope),
                incompleteCode = false
            )
        }
    }

    private fun preferred(
        element: PsiElement,
        all: List<VisitedElementSetResolveResult>,
        incompleteCode: Boolean
    ): List<VisitedElementSetResolveResult> {
        val candidates = if (incompleteCode) all else Resolver.preferIsValidResult(all)
        val declarations = Resolver.preferred(element, incompleteCode, candidates.filter { Modular.`is`(it.element) }).toSet()

        return candidates.filter { !Modular.`is`(it.element) || it in declarations }
    }

    /**
     * The modulars named [name], an index name as [resolvePreferred] takes it, in [element]'s view, and those of them
     * Elixir would load for [element] ([loadedCopies]), with no preference among them.
     */
    @RequiresReadLock
    fun resolveLoadable(element: PsiElement, name: String): Loadable {
        val all = resolveAll(element, name, incompleteCode = false, inScope = false)

        return Loadable(element, loadedCopies(element, all), all)
    }

    /** @property loaded those of [all], the modulars named in [asker]'s view, Elixir would load */
    class Loadable(
        private val asker: PsiElement,
        val loaded: List<VisitedElementSetResolveResult>,
        private val all: List<VisitedElementSetResolveResult>,
    ) {
        /**
         * The CLASSES and SOURCES roots of each library or SDK entry of [asker]'s IDE module and of the Elixir SDK it
         * reads that no entry carries, the roots [narrowedScope] searches.
         */
        private val entries: List<Pair<Set<VirtualFile>, Array<VirtualFile>>> by lazy(LazyThreadSafetyMode.NONE) {
            val module = moduleOf(asker) ?: return@lazy emptyList()

            val roots = ModuleRootManager.getInstance(module).orderEntries.filterIsInstance<LibraryOrSdkOrderEntry>().map {
                it.getRootFiles(OrderRootType.CLASSES) to it.getRootFiles(OrderRootType.SOURCES)
            } + listOfNotNull(FacetModels.getInstance(module.project).roots(module))

            roots.map { (classes, sources) -> classes.toSet() to sources }
        }

        /** The files of [all], every copy [loaded] is ruled from. */
        val files: Set<VirtualFile> by lazy(LazyThreadSafetyMode.NONE) { all.mapNotNullTo(HashSet()) { it.file } }

        /** The files of [all]'s source copies. */
        private val sourceFiles: Set<VirtualFile> by lazy(LazyThreadSafetyMode.NONE) {
            all.filterNot { it.isBeam }.mapNotNullTo(HashSet()) { it.file }
        }

        /**
         * The one file of [all]'s copies the entry of [asker]'s IDE module that holds [beam] attaches as source; `null`
         * when it attaches none or several files. Counted by file, not modular: what this answers is held until a file
         * gains or drops the name, which a file dropping one of two definitions of it doesn't.
         */
        @RequiresReadLock
        fun sourceOf(beam: VirtualFile): VirtualFile? {
            if (sourceFiles.isEmpty()) return null

            val sources = entries.filter { (classes, _) -> VfsUtilCore.isUnder(beam, classes) }
                .flatMapTo(HashSet()) { (_, sources) -> sources.asIterable() }
            if (sources.isEmpty()) return null

            return sourceFiles.singleOrNull { VfsUtilCore.isUnder(it, sources) }
        }
    }

    /**
     * Those of [candidates] Elixir would load for [asker]:
     * - when a library or the SDK holds a `.beam`, no source outside the project's content;
     * - when [asker]'s SDK holds one of several `.beam`s, no copy outside the project's content that the SDK does not
     *   hold: a stale library's copy of the SDK's module;
     * - a module's own `.beam` over its consolidated copy, whose exports are the same;
     * - the `.beam`s built for [asker]'s Mix env ([defaultBuildEnv]), over other envs' builds.
     */
    private fun loadedCopies(
        asker: PsiElement,
        candidates: List<VisitedElementSetResolveResult>,
    ): List<VisitedElementSetResolveResult> {
        val index = ProjectFileIndex.getInstance(asker.project)

        val sourceRuled = if (candidates.any { it.isBeam && it.file?.let(index::isInLibraryClasses) == true }) {
            candidates.filter { it.isBeam || it.file?.let(index::isInContent) == true }
        } else {
            candidates
        }
        val loadable = sdkCopyOverStale(asker, sourceRuled)
        val consolidated = { candidate: VisitedElementSetResolveResult ->
            candidate.isBeam && isConsolidated(index, candidate.file)
        }
        val unconsolidated = if (loadable.any { it.isBeam && !consolidated(it) }) {
            loadable.filterNot(consolidated)
        } else {
            loadable
        }
        val env = defaultBuildEnv(asker.project, effectiveVirtualFile(asker))

        return if (unconsolidated.any { buildEnv(it.file) == env }) {
            unconsolidated.filter { buildEnv(it.file).let { built -> built == null || built == env } }
        } else {
            unconsolidated
        }
    }

    /** [copies] without those [loads] drops, judged by the `.beam`s among them. */
    private fun sdkCopyOverStale(
        asker: PsiElement,
        copies: List<VisitedElementSetResolveResult>,
    ): List<VisitedElementSetResolveResult> {
        val loads = loads(asker, copies.mapNotNull { copy -> copy.file?.takeIf { copy.isBeam } }) ?: return copies

        return copies.filter { it.file?.let(loads) == true }
    }

    /**
     * Which files of [compiled], the copies of one module's `.beam` or one app's `.app` on the code path, Elixir loads
     * for [asker]: where there are several and [asker]'s SDK holds one, those the SDK holds and those in the project's
     * content, a stale library's copy loading after the SDK's. An exclusion is ignored
     * ([ProjectFileIndex.getContentRootForFile]): Mix sync excludes a dependency's build, which loads before the SDK's
     * copy. `null` where it may load any of them.
     */
    @RequiresReadLock
    internal fun loads(asker: PsiElement, compiled: List<VirtualFile>): ((VirtualFile) -> Boolean)? {
        if (compiled.size < 2) return null

        val inSdk = inSdk(asker) ?: return null

        if (compiled.none(inSdk)) return null

        val index = ProjectFileIndex.getInstance(asker.project)

        return { file -> inSdk(file) || index.getContentRootForFile(file, false) != null }
    }

    /** Whether a file is under [asker]'s SDK's CLASSES roots; `null` where [asker] has no SDK. */
    @RequiresReadLock
    internal fun inSdk(asker: PsiElement): ((VirtualFile) -> Boolean)? {
        val roots = ElixirSdkLookup.mostSpecificSdk(asker)?.rootProvider?.getFiles(OrderRootType.CLASSES)?.toSet()
            ?: return null

        return { file -> VfsUtilCore.isUnder(file, roots) }
    }

    /** The file of this copy's modular. */
    private val VisitedElementSetResolveResult.file: VirtualFile? get() = element.containingFile?.originalFile?.virtualFile

    /** Whether this copy is a `.beam`'s. */
    private val VisitedElementSetResolveResult.isBeam: Boolean get() = element.isDecompiled()

    /** Whether [file] is in Mix sync's consolidated-protocols library. */
    private fun isConsolidated(index: ProjectFileIndex, file: VirtualFile?): Boolean =
        file != null && index.getOrderEntriesForFile(file).any { entry ->
            (entry as? LibraryOrderEntry)?.libraryName?.let(::isConsolidatedLibraryName) == true
        }

    /**
     * The modulars named [name]: those the aliases in scope at [element] find, when an alias gives [name] or one of them
     * is valid, else the project's. [inScope] is false for a name no alias applies to. The one place that order is written.
     */
    @RequiresReadLock
    internal fun resolveAll(
        element: PsiElement,
        name: String,
        incompleteCode: Boolean,
        inScope: Boolean
    ): List<VisitedElementSetResolveResult> =
        resolveAll(element, name, incompleteCode, inScope, searchScope(element))

    @RequiresReadLock
    private fun resolveAll(
        element: PsiElement,
        name: String,
        incompleteCode: Boolean,
        inScope: Boolean,
        scope: Lazy<GlobalSearchScope>
    ): List<VisitedElementSetResolveResult> =
        try {
            if (inScope) {
                val resolved = MultiResolve.inScope(name, incompleteCode, element)

                // An alias gives the name its module even where that module is defined nowhere, as Elixir reads it.
                resolved.resolveResults()
                    .takeIf { set -> resolved.aliased || set.any(ResolveResult::isValidResult) }
                    ?: multiResolveProject(element, name, scope)
            } else {
                multiResolveProject(element, name, scope)
            }
        } catch (stackOverflowError: StackOverflowError) {
            Logger.error(Module::class.java, "StackOverflowError when resolving Alias", element, stackOverflowError)

            emptyList()
        } catch (runtimeException: RuntimeException) {
            // `RecursionManager` rewraps anything raised in its own unwinding, so an overflow can
            // arrive with its cause nested. Cancellation is excluded per `tryCatchUtils.kt`.
            if (runtimeException is ControlFlowException ||
                runtimeException is CancellationException ||
                generateSequence<Throwable>(runtimeException) { it.cause }
                    .none { it is StackOverflowError }
            ) {
                throw runtimeException
            }

            Logger.error(
                Module::class.java,
                "StackOverflowError unwinding alias resolution",
                element,
                runtimeException
            )

            emptyList()
        }

    /** Where the project's modulars are looked for from [element]. */
    private fun searchScope(element: PsiElement): Lazy<GlobalSearchScope> =
        lazy(LazyThreadSafetyMode.NONE) { narrowedScope(element, element.project) }

    @RequiresReadLock
    private fun multiResolveProject(
        entrance: PsiElement,
        name: String,
        scope: Lazy<GlobalSearchScope>
    ): List<VisitedElementSetResolveResult> {
        val resolveResultList = mutableListOf<VisitedElementSetResolveResult>()
        val project = entrance.project

        if (!DumbService.isDumb(project)) {
            StubIndex
                .getInstance()
                .processElements(
                    ModularName.KEY,
                    name,
                    project,
                    scope.value,
                    null,
                    NamedElement::class.java
                ) { namedElement ->
                    /**
                     * Don't use `namedElement.navigationElement` as it triggers decompiling of the whole module,
                     * which will parse the whole Module text, which is overkill to get the module's name that is
                     * available in the `BeamModule` alone.
                     */
                    resolveResultList.add(VisitedElementSetResolveResult(namedElement))
                }
        }

        return resolveResultList
    }
}
