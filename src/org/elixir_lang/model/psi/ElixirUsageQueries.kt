package org.elixir_lang.model.psi

import com.intellij.find.usages.api.PsiUsage
import com.intellij.find.usages.api.Usage
import com.intellij.injected.editor.VirtualFileWindow
import com.intellij.lang.html.HTMLLanguage
import com.intellij.lang.injection.InjectedLanguageManager
import com.intellij.model.Pointer
import com.intellij.model.Symbol
import com.intellij.model.psi.PsiSymbolReferenceService
import com.intellij.model.search.SearchContext
import com.intellij.model.search.SearchService
import com.intellij.openapi.application.ReadAction
import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.TextRange
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.ResolveResult
import com.intellij.psi.search.GlobalSearchScope
import com.intellij.psi.search.LocalSearchScope
import com.intellij.psi.search.SearchScope
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.psi.xml.XmlTag
import com.intellij.psi.xml.XmlToken
import com.intellij.usages.impl.rules.UsageType
import com.intellij.util.AbstractQuery
import com.intellij.util.EmptyQuery
import com.intellij.util.MergeQuery
import com.intellij.util.Processor
import com.intellij.util.Query
import com.intellij.util.UniqueResultsQuery
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.ElixirLanguage
import org.elixir_lang.declaration.ComponentAttribute
import org.elixir_lang.declaration.ComponentSlot
import org.elixir_lang.declaration.Feature
import org.elixir_lang.declaration.Form
import org.elixir_lang.declaration.Resolved
import org.elixir_lang.declaration.RouteArgument
import org.elixir_lang.declaration.Use
import org.elixir_lang.declaration.sourceFor
import org.elixir_lang.expander.LexicalAliases
import org.elixir_lang.heex.HeexLanguage
import org.elixir_lang.language_level.ElixirLanguageLevelResolver
import org.elixir_lang.lowering.identifierAtomName
import org.elixir_lang.heex.xml.ComponentTagName
import org.elixir_lang.heex.xml.HeexComponentResolver
import org.elixir_lang.injection.PsiLanguageInjectionHost
import org.elixir_lang.model.psi.alias.AliasSymbol
import org.elixir_lang.model.psi.atom.contentTextRange
import org.elixir_lang.model.psi.callback.Callback
import org.elixir_lang.model.psi.callback.CallbackImplementation
import org.elixir_lang.model.psi.component.ComponentPartSymbol
import org.elixir_lang.model.psi.function.FunctionArityKeywordPairReference
import org.elixir_lang.model.psi.function.FunctionSymbol
import org.elixir_lang.model.psi.function.UseSymbols
import org.elixir_lang.model.psi.module.ModuleReference
import org.elixir_lang.model.psi.module.ModuleSymbol
import org.elixir_lang.model.psi.module.NameHead
import org.elixir_lang.model.psi.module.RenamedModules
import org.elixir_lang.model.psi.module.RenamedModulesByFile
import org.elixir_lang.model.psi.module.currentModuleAt
import org.elixir_lang.model.psi.module.moduleNameAt
import org.elixir_lang.model.psi.module.outermostAlias
import org.elixir_lang.model.psi.module.writtenName
import org.elixir_lang.model.psi.module_attribute.ModuleAttributeReference
import org.elixir_lang.model.psi.module_attribute.ModuleAttributeSymbol
import org.elixir_lang.model.psi.protocol.ProtocolFunction
import org.elixir_lang.model.psi.protocol.ProtocolImplementation
import org.elixir_lang.model.psi.route.routePrefix
import org.elixir_lang.model.psi.route.routedNames
import org.elixir_lang.model.psi.type.TypeReference
import org.elixir_lang.model.psi.type.TypeSymbol
import org.elixir_lang.model.psi.type.TypeVariableSymbol
import org.elixir_lang.model.psi.variable.VariableReference
import org.elixir_lang.model.psi.variable.VariableSymbol
import org.elixir_lang.model.psi.words.DecodedWordQuery
import org.elixir_lang.model.psi.words.WordOccurrenceMapper
import org.elixir_lang.model.psi.words.buildQueryFromLeaves
import org.elixir_lang.module.RegisterAttribute
import org.elixir_lang.psi.*
import org.elixir_lang.psi.__module__.compiledBy
import org.elixir_lang.psi.__module__.enclosingQuoteOrModular
import org.elixir_lang.psi.call.Call
import org.elixir_lang.psi.call.name.Function
import org.elixir_lang.psi.call.name.Module.ELIXIR_PREFIX
import org.elixir_lang.psi.impl.call.isCallSite
import org.elixir_lang.psi.impl.identifierTextRange
import org.elixir_lang.psi.impl.qualifiedMultipleAliases
import org.elixir_lang.psi.scope.ancestorTypeSpec
import org.elixir_lang.psi.scope.call_definition_clause.DeclaringForm
import org.elixir_lang.reference.Callable
import org.elixir_lang.reference.CaptureNameArity
import org.elixir_lang.reference.resolver.Callable as CallableResolver
import org.elixir_lang.reference.resolver.Module as ModuleResolver
import org.elixir_lang.psi.operation.capture.NonNumeric as CaptureNonNumeric
import org.elixir_lang.structure_view.element.CallDefinitionHead
import org.elixir_lang.structure_view.element.CallDefinitionSpecification
import org.elixir_lang.structure_view.element.Delegation
import org.elixir_lang.Module as ModuleName
import java.text.Normalizer
import java.util.concurrent.Callable as JCallable

/**
 * Builds the usage queries for an [ElixirSymbolWithUsages] target; dispatches on the target type.
 * Free-standing (not part of any `Searcher`) so that [ElixirSymbolUsageSearcher] and
 * [ElixirRenameUsageSearcher] can share it: `Searcher` is `@ApiStatus.OverrideOnly`, so neither
 * searcher may invoke the other's interface methods - only the platform may call a `Searcher`.
 *
 * - Every searchable symbol contributes its self-declaration usage.
 * - A [ProtocolFunction] additionally contributes each **call site** that dispatches to it, each atom and import key
 *   naming it, and each implementing `def`/`defmacro` clause inside a `defimpl` of the same protocol, and every use
 *   of those definitions (so rename keeps every implementation in sync, and Find Usages
 *   lists what rename touches).
 * - A [FunctionSymbol] that implements a callback or a protocol function also contributes everything that member does.
 * - A [FunctionSymbol] additionally contributes each **call site** that dispatches to it.
 *
 * Candidates are found by a name-anchored text search (efficient, only visits files containing the
 * name).
 */
@Suppress("UnstableApiUsage")
internal object ElixirUsageQueries {
    /** The queries for [target]'s usages and those of each symbol Find Usages lists with it. */
    @RequiresReadLock
    fun searchRequests(
        project: Project,
        target: ElixirSymbolWithUsages,
        searchScope: SearchScope
    ): Collection<Query<out Usage>> =
        searchRequests(project, target, (target as? ElixirRenameTarget)?.renamedWith().orEmpty(), searchScope)

    /**
     * The delegations without `as:` in the project that a rename of a symbol renames, for one rename: a chain renames
     * every member under one name, so each name is searched once, and what each delegation calls is worked out once.
     */
    class DelegationsRenamedWith {
        private val occurrences = HashMap<String, Collection<PsiElement>>()
        private val namedByHead = HashMap<Call, List<PsiElement>>()
        private val calledThrough = HashMap<Call, List<PsiElement>>()

        /** Each whose head names [symbol] ([UseSymbols.namingByHead]) and each that implements it. */
        @RequiresReadLock
        fun of(symbol: ElixirSymbolWithUsages): Collection<Call> =
            occurrences.getOrPut(symbol.searchText) { occurrences(symbol.file.project, symbol.searchText) }
                .mapNotNull { leaf ->
                    UseSymbols.namingByHead(leaf, symbol, ::calledThrough)
                        ?: implementer(leaf, symbol)?.definition?.takeIf(Delegation::headKeepsTargetName)
                }
                .distinct()

        @RequiresReadLock
        private fun calledThrough(delegation: Call): List<PsiElement> =
            calledThrough.getOrPut(delegation) {
                UseSymbols.definitionsCalledThrough(delegation) { call ->
                    namedByHead.getOrPut(call) { UseSymbols.definitionsNamedByHead(call) }
                }
            }

        @RequiresReadLock
        private fun occurrences(project: Project, name: String): Collection<PsiElement> =
            wordQuery(project, name, GlobalSearchScope.projectScope(project), { leaf, _ -> listOf(leaf) }).findAll()
    }

    /** The definition implementing [symbol] whose head's name [leaf] is, when [symbol] is a callback or protocol function. */
    @RequiresReadLock
    private fun implementer(leaf: PsiElement, symbol: ElixirSymbolWithUsages): Implementer? =
        when (symbol) {
            is Callback -> callbackImplementer(leaf, symbol)
            is ProtocolFunction -> protocolImplementer(leaf, symbol)
            else -> null
        }

    /** The queries for [target]'s usages and those of each of [with], merged. */
    @RequiresReadLock
    fun searchRequests(
        project: Project,
        target: ElixirSymbolWithUsages,
        with: List<ElixirSymbolWithUsages>,
        searchScope: SearchScope
    ): Collection<Query<out Usage>> {
        val queries = ownSearchRequests(project, target, searchScope)
        if (with.isEmpty()) return queries

        val all = queries + with.flatMap { ownSearchRequests(project, it, searchScope) }

        return listOf(ImplementationOverDeclaration(all.reduce { merged, next -> MergeQuery(merged, next) }))
    }

    /**
     * [query]'s usages, one per file and range: where an implementation and a declaration share one, the
     * implementation, so that a head implementing one symbol of the search is listed though another declares it;
     * elsewhere the first found.
     */
    private class ImplementationOverDeclaration(private val query: Query<out Usage>) : AbstractQuery<Usage>() {
        override fun processResults(consumer: Processor<in Usage>): Boolean {
            val lock = Any()
            val emitted = HashSet<Any>()
            val held = LinkedHashMap<Any, Usage>()

            val completed = delegateProcessResults(query, Processor { usage: Usage ->
                ProgressManager.checkCanceled()
                val key = (usage as? PsiUsage)?.let { it.file to it.range } ?: usage
                val shown = synchronized(lock) {
                    when {
                        key in emitted -> null
                        usage.declaration -> {
                            held.putIfAbsent(key, usage)
                            null
                        }
                        else -> {
                            emitted += key
                            held.remove(key)?.takeUnless { (usage as? ElixirPsiUsage)?.usageType == IMPLEMENTATION } ?: usage
                        }
                    }
                }

                shown == null || consumer.process(shown)
            })
            if (!completed) return false

            val declarations = synchronized(lock) { held.values.toList().also { held.clear() } }

            return declarations.all { ReadAction.nonBlocking(JCallable { consumer.process(it) }).executeSynchronously() }
        }
    }

    @RequiresReadLock
    private fun ownSearchRequests(
        project: Project,
        target: ElixirSymbolWithUsages,
        searchScope: SearchScope
    ): List<Query<out Usage>> {
        val compiledFile = target.compiledFile
        // A search that leaves out the `.beam` reads nothing of its decompiled text, which the EDT may not build.
        if (compiledFile != null && !UsageScope.holds(searchScope, compiledFile)) return usageQueries(project, target, searchScope)

        val queries = mutableListOf<Query<out Usage>>()
        queries += ElixirDirectUsageQuery(
            ElixirPsiUsage.create(
                target.file,
                target.range,
                declaration = true,
                usageTextByName = target.declarationTextByName
            )
        )

        queries += usageQueries(project, target, searchScope)

        // A symbol declared inside a decompiled file (e.g. a `.beam`) has usages that live in the SAME
        // decompiled file - for a BEAM type, every `@spec`/`@type` reference to it, plus the right-hand
        // side of its own `@type`. Those are invisible to the queries above: Find Usages is driven by
        // SearchService.searchWord over a GlobalSearchScope, which only visits word-indexed files, and a
        // `.beam` file's indexed content is its binary bytes - the decompiled text is never scanned. Re-run
        // the same per-symbol queries against a LocalSearchScope over the decompiled mirror: a
        // LocalSearchScope makes searchWord scan the given PSI text directly (no index), so the in-memory
        // mirror's occurrences are found.
        if (compiledFile == null) return queries
        // The decompiled mirror to scan (the same cached instance whether `target.file` arrived as the
        // compiled file or as the mirror restored through the pointer - `getMirror()` caches it).
        val mirror = compiledFile.decompiledPsiFile
        // An element of a documentation example is in the mirror too, through the file it is injected in.
        val injectedLanguageManager = InjectedLanguageManager.getInstance(project)
        val liesInMirror = { element: PsiElement -> injectedLanguageManager.getTopLevelFile(element) === mirror }
        // A scope over the mirror's own elements, as a type variable's is, has the queries above search it already.
        if (searchScope !is LocalSearchScope || searchScope.scope.none(liesInMirror)) {
            queries += usageQueries(project, target, LocalSearchScope(mirror))
        }

        // The per-symbol mappers anchor each usage to the in-memory mirror `ElixirFile`, which has no editor
        // document/VirtualFile. The usage view cannot map such usages to real lines, so they all collapse onto a
        // single line. Re-anchor them to the navigable compiled BEAM file (the mirror's `originalFile`): the mirror
        // text is byte-for-byte the decompiled editor's document text, so the absolute offsets are identical and now
        // resolve to the correct decompiled-editor lines - exactly like Go To Declaration.
        return queries.map { query ->
            query.mapping { usage: Usage ->
                if (usage is ElixirPsiUsage && usage.file === mirror) {
                    ElixirPsiUsage(
                        compiledFile,
                        usage.range,
                        usage.declaration,
                        usage.usageType,
                        usage.usageTextByName,
                        usage.keptByRename
                    )
                } else {
                    usage
                }
            }
        }
    }

    /**
     * A [Callback] or [ProtocolFunction] also finds the other clauses of each function its implementing definitions
     * define, and every use of them, so a rename of the implementing heads leaves no call to the old name.
     */
    private fun usageQueries(
        project: Project,
        target: ElixirSymbolWithUsages,
        searchScope: SearchScope
    ): List<Query<out Usage>> {
        val queries = mutableListOf<Query<out Usage>>()
        when (target) {
            is Callback -> {
                queries += implementationQuery(project, target, searchScope)
                queries += eachRangeOnce(callbackImplementedQuery(project, target, searchScope))
            }

            is ProtocolFunction -> {
                val callSites = protocolCallSiteQuery(project, target, searchScope)
                val implemented = protocolImplementedQuery(project, target, searchScope)
                queries += protocolImplementationQuery(project, target, searchScope)
                // `Size.size(x)` is a dispatching call and, by its module, a call of an implementation.
                queries += eachRangeOnce(MergeQuery(callSites, implemented))
            }

            is FunctionSymbol -> {
                queries += functionDeclarationFamilyQuery(project, target, searchScope)
                queries += functionCallSiteQuery(project, target, searchScope)
            }

            is ModuleSymbol -> {
                queries += moduleQuery(project, target, searchScope, ModuleUsageMapper(target.createPointer()))
                queries += currentModuleQuery(project, target, searchScope, CurrentModuleUsageMapper(target.createPointer()))
            }

            is TypeSymbol -> {
                queries += typeUsageQuery(project, target, searchScope)
            }

            is TypeVariableSymbol -> {
                queries += typeVariableUsageQuery(project, target, searchScope)
            }

            is ModuleAttributeSymbol -> {
                queries += moduleAttributeReadUsageQuery(project, target, searchScope)
                queries += moduleAttributeWriteUsageQuery(target)
            }

            is VariableSymbol -> {
                queries += variableUsageQuery(project, target, searchScope)
            }

            is AliasSymbol -> {
                queries += asNameQuery(project, target, searchScope, AliasUsageMapper(target.createPointer()))
            }

            is ComponentPartSymbol -> {
                queries += componentPartQuery(project, target, searchScope)
            }
        }
        return queries
    }

    /** Each name of a slot's tag, and of an attribute on a component's or a slot's, that [part]'s `slot` or `attr` declares. */
    private fun componentPartQuery(project: Project, part: ComponentPartSymbol, searchScope: SearchScope): Query<out PsiUsage> {
        val pointer = part.createPointer()

        return wordQuery(project, part.name, searchScope, { leaf, offsetInLeaf ->
            val name = markupAt(leaf, offsetInLeaf)
            val named = name?.let { HeexComponentResolver.partNamedBy(it, Feature.FIND_USAGES_AND_RENAME) }

            if (named != null && ComponentPartSymbol.of(named) == pointer.dereference()) {
                listOf(
                    ElixirPsiUsage.create(
                        name,
                        ComponentPartSymbol.rangeInUse(named, name),
                        declaration = false,
                        usageType = when (named) {
                            is ComponentAttribute -> COMPONENT_ATTRIBUTE
                            is ComponentSlot -> SLOT
                        }
                    )
                )
            } else {
                emptyList()
            }
        }, injections = true)
    }

    private fun implementationQuery(
        project: Project,
        callback: Callback,
        searchScope: SearchScope
    ): Query<out PsiUsage> =
        wordQuery(project, callback.name, searchScope, ImplementationMapper(callback.createPointer()))

    /** What each definition that implements [callback] defines, through [implementedQuery]. */
    private fun callbackImplementedQuery(
        project: Project,
        callback: Callback,
        searchScope: SearchScope
    ): Query<out PsiUsage> {
        val pointer = callback.createPointer()

        return implementedQuery(project, callback.name, searchScope) { leaf ->
            pointer.dereference()?.let { callbackImplementer(leaf, it) }
        }
    }

    /** What each definition that implements [pf] defines, through [implementedQuery]. */
    private fun protocolImplementedQuery(
        project: Project,
        pf: ProtocolFunction,
        searchScope: SearchScope
    ): Query<out PsiUsage> {
        val pointer = pf.createPointer()

        return implementedQuery(project, pf.name, searchScope) { leaf ->
            pointer.dereference()?.let { protocolImplementer(leaf, it) }
        }
    }

    /**
     * For each implementing definition [implementerAt] finds at an occurrence of [name]: the other clauses of the
     * function it defines, and its uses. One search per definition, however many clauses of one function there are. The
     * implementing definitions are found everywhere, so that a search limited to a client lists its calls of an
     * implementation defined outside it; only the uses are limited to [searchScope].
     */
    private fun implementedQuery(
        project: Project,
        name: String,
        searchScope: SearchScope,
        implementerAt: (PsiElement) -> Implementer?
    ): Query<out PsiUsage> {
        val implemented = wordQuery(project, name, GlobalSearchScope.allScope(project), { leaf, _ ->
            listOfNotNull(
                implementerAt(leaf)?.let {
                    val declaring = FunctionSymbol.arityClauses(it.definition)

                    ImplementedFunctions(
                        declaring.map(FunctionSymbol::definitionKey),
                        declaring.flatMap(FunctionSymbol::fromDefinition).distinct()
                    )
                }
            )
        })

        return UniqueResultsQuery(implemented) { it.key }
            .flatMapping { implemented ->
                implemented.functions
                    .flatMap { function ->
                        // The implementing heads are listed by the implementation query, and a protocol's own
                        // declaration is the target.
                        val siblings = functionDeclarationFamilyQuery(project, function, searchScope)
                            .filtering { usage ->
                                val leaf = usage.file.findElementAt(usage.range.startOffset)

                                leaf != null && implementerAt(leaf) == null && !isProtocolDeclaration(leaf)
                            }

                        listOf(siblings, functionCallSiteQuery(project, function, searchScope))
                    }
                    .reduceOrNull { merged, next -> MergeQuery(merged, next) }
                    ?: EmptyQuery.getEmptyQuery()
            }
    }

    /** Whether the definition clause [leaf] is in sits directly in a `defprotocol`, which is the target's own declaration. */
    @RequiresReadLock
    private fun isProtocolDeclaration(leaf: PsiElement): Boolean =
        CallDefinitionClause.namedAt(leaf)?.let { ProtocolFunction.fromClause(it).isNotEmpty() } == true

    /** The functions one implementing definition defines, and what tells it from the other definitions. */
    private class ImplementedFunctions(val key: List<Any?>, val functions: List<FunctionSymbol>)

    /** [query] without the second of two usages of one file and range. */
    private fun <T : PsiUsage> eachRangeOnce(query: Query<out T>): Query<out T> =
        UniqueResultsQuery<T, Pair<PsiFile, TextRange>>(query) { usage -> usage.file to usage.range }

    private fun protocolCallSiteQuery(
        project: Project,
        pf: ProtocolFunction,
        searchScope: SearchScope
    ): Query<out PsiUsage> {
        val calls = MergeQuery(
            wordQuery(project, pf.name, searchScope, ProtocolCallSiteMapper(pf.createPointer()), injections = true),
            wordQuery(project, pf.name, searchScope, DelegationHeadMapper(pf.createPointer()))
        )

        return withOtherSpellings(calls, project, pf.name, searchScope, ProtocolCallSiteMapper(pf.createPointer(), unreachedOnly = true))
    }

    private fun protocolImplementationQuery(
        project: Project,
        pf: ProtocolFunction,
        searchScope: SearchScope
    ): Query<out PsiUsage> =
        wordQuery(project, pf.name, searchScope, ProtocolImplementationMapper(pf.createPointer()), injections = true)

    /**
     * Maps each occurrence of the callback name to an implementing definition clause, if any.
     */
    private class ImplementationMapper(
        private val callbackPointer: Pointer<out Callback>
    ) : WordOccurrenceMapper<PsiUsage> {
        @RequiresReadLock
        override fun map(leaf: PsiElement, offsetInLeaf: Int): Collection<PsiUsage> {
            val callback = callbackPointer.dereference() ?: return emptyList()

            // A `defoverridable name: arity` entry that names this callback - keeps the overridable entry
            // renaming with the callback.
            defoverridableKeyUsage(leaf, callback)?.let { return listOf(it) }

            return callbackImplementer(leaf, callback)?.let { listOf(it.usage()) }.orEmpty()
        }

        /**
         * If [leaf] is inside the key of a `defoverridable name: arity` entry that resolves to
         * [callback], the keyword-key occurrence, else `null`. Resolution reuses the shared
         * [FunctionArityKeywordPairReference] attached to the `defoverridable` host so behaviour-scope
         * logic stays in one place.
         */
        @RequiresReadLock
        private fun defoverridableKeyUsage(leaf: PsiElement, callback: Callback): PsiUsage? {
            val occurrence = FunctionArityKeywordPair.at(leaf) ?: return null
            if (occurrence.host != FunctionArityKeywordPair.Host.DEFOVERRIDABLE) return null
            if (occurrence.name != callback.name || occurrence.arity != callback.arity) return null

            val matches = PsiSymbolReferenceService.getService()
                .getReferences(occurrence.hostCall)
                .asSequence()
                .filterIsInstance<FunctionArityKeywordPairReference>()
                .filter { it.absoluteRange.containsOffset(leaf.textRange.startOffset) }
                .flatMap { it.resolveReference() }
                .filterIsInstance<Callback>()
                .any { it == callback }
            if (!matches) return null

            val key = occurrence.pair.keywordKey
            return ElixirPsiUsage.create(
                key,
                TextRange(0, key.textLength),
                declaration = false,
                usageType = IMPLEMENTATION
            )
        }
    }

    /**
     * Maps each occurrence of a protocol function name to a **call site** that dispatches to it, if any.
     * A call site is a call or a component's tag whose definitions include the protocol function, and an import key or an
     * atom is one that names it. [unreachedOnly] is as [FunctionCallSiteMapper]'s.
     */
    private class ProtocolCallSiteMapper(
        private val protocolFunctionPointer: Pointer<out ProtocolFunction>,
        private val unreachedOnly: Boolean = false
    ) : WordOccurrenceMapper<PsiUsage> {
        @RequiresReadLock
        override fun map(leaf: PsiElement, offsetInLeaf: Int): Collection<PsiUsage> {
            val protocolFunction = protocolFunctionPointer.dereference() ?: return emptyList()

            if (unreachedOnly && !isInDocumentation(leaf)) {
                return listOfNotNull(componentTagUsage(leaf, offsetInLeaf) { definition, _ -> protocolFunction.matches(definition) })
            }

            val name = embeddedElixir(leaf, offsetInLeaf) ?: leaf

            atomUsage(name) { definition, _ -> protocolFunction.matches(definition) }?.let { return listOf(it) }

            keywordKeyUsage(name) { definition, _ -> protocolFunction.matches(definition) }
                ?.let { return listOf(it) }

            captureUsage(name) { definition, _ -> protocolFunction.matches(definition) }?.let { return listOf(it) }

            componentTagUsage(leaf, offsetInLeaf) { definition, _ -> protocolFunction.matches(definition) }
                ?.let { return listOf(it) }

            val call = name.enclosingCalls().firstOrNull() ?: return emptyList()
            // The head of a `@spec` names the function, and is in a typespec.
            if (call.enclosingSpecAttributeIfHead() == null && !call.isCallSite()) return emptyList()

            // The occurrence must be the call's own function name, not one of its arguments.
            val nameElement = call.functionNameElement() ?: return emptyList()
            if (!PsiTreeUtil.isAncestor(nameElement, name, false)) return emptyList()

            if (definitions(Use.of(call), CallableResolver.bound(call, false)).none(protocolFunction::matches)) return emptyList()

            return listOf(
                ElixirPsiUsage.create(
                    nameElement,
                    TextRange(0, nameElement.textLength),
                    declaration = false,
                    usageType = CALL
                )
            )
        }
    }

    /**
     * Maps each occurrence of a protocol function name to an implementing definition
     * inside a `defimpl` of the same protocol, if any, so the protocol member and all its
     * concrete implementations stay in sync under rename.
     */
    private class ProtocolImplementationMapper(
        private val protocolFunctionPointer: Pointer<out ProtocolFunction>
    ) : WordOccurrenceMapper<PsiUsage> {
        @RequiresReadLock
        override fun map(leaf: PsiElement, offsetInLeaf: Int): Collection<PsiUsage> {
            val protocolFunction = protocolFunctionPointer.dereference() ?: return emptyList()

            return protocolImplementer(leaf, protocolFunction)?.let { listOf(it.usage()) }.orEmpty()
        }
    }

    /** A definition that implements a callback or a protocol function, its [nameIdentifier] being the head's name. */
    private class Implementer(val definition: Call, val nameIdentifier: PsiElement) {
        /**
         * An implementation, but a declaration of the function for a clause behind the head that declares its
         * defaults: that head is the listed implementation, as a function's own other clauses are declarations.
         */
        @RequiresReadLock
        fun usage(): PsiUsage {
            val behindDefaultsHead = isBehindDefaultsHead(definition)

            return ElixirPsiUsage.create(
                nameIdentifier,
                nameRangeIn(nameIdentifier),
                declaration = behindDefaultsHead,
                usageType = IMPLEMENTATION.takeUnless { behindDefaultsHead },
                usageTextByName = UseSymbols.nameText(nameIdentifier)
            )
        }
    }

    /**
     * The atom [leaf] is in, when [matches] accepts one of the definitions the step gives an MFA or a route's action it
     * writes, at that atom. A rename leaves an atom that also names something else.
     */
    @RequiresReadLock
    private fun atomUsage(leaf: PsiElement, matches: (definition: PsiElement, atom: PsiElement) -> Boolean): PsiUsage? {
        val atom = PsiTreeUtil.getParentOfType(leaf, ElixirAtom::class.java, false) ?: return null
        // An atom at an arity its definition doesn't take still names it, so an invalid result counts too.
        val names: (Use) -> Boolean = { use -> results(use).mapNotNull { it.element }.any { matches(it, atom) } }
        val uses = Use.atom(atom, Feature.FIND_USAGES_AND_RENAME)
        if (uses.none { UseSymbols.listsAtomOf(it) && names(it) }) return null

        return ElixirPsiUsage.create(
            atom,
            // The name between the colon and any quotes, however many tokens an escape splits it into, so a rename
            // replaces the name and not the leaf that happened to be handed on.
            contentTextRange(atom),
            declaration = false,
            usageType = CALL,
            keptByRename = !uses.all(names) ||
                sourceFor(Feature.FIND_USAGES_AND_RENAME).routeArguments(atom).any(RouteArgument::live)
        )
    }

    /** The definition `leaf` is the head name of, when it implements [callback]. */
    @RequiresReadLock
    private fun callbackImplementer(leaf: PsiElement, callback: Callback): Implementer? =
        namedDefinition(leaf)?.takeIf { CallbackImplementation.implements(it.definition, callback) }

    /**
     * The definition `leaf` is the head name of, when it implements, in a `defimpl` of its protocol, a `def` that
     * declares [protocolFunction].
     */
    @RequiresReadLock
    private fun protocolImplementer(leaf: PsiElement, protocolFunction: ProtocolFunction): Implementer? =
        // Directly inside a `defimpl` for this protocol, as every other test of "implements" says.
        namedDefinition(leaf)?.takeIf { ProtocolImplementation.implementsDefOf(it.definition, protocolFunction) }

    /** The clause or `defdelegate` whose head's name [leaf] is, not a call in its body. */
    @RequiresReadLock
    private fun namedDefinition(leaf: PsiElement): Implementer? {
        val (definition, form) = DeclaringForm.named(leaf)?.takeIf { it.form == Form.CLAUSE || it.form == Form.DELEGATION }
            ?: return null
        val nameIdentifier = DeclaringForm.names(definition, form).singleOrNull() ?: return null

        return Implementer(definition, nameIdentifier)
    }

    /**
     * Whether [definition] is a clause after one that declares its default arguments, as a bodiless head does for the
     * clauses below it.
     */
    @RequiresReadLock
    private fun isBehindDefaultsHead(definition: Call): Boolean {
        val declaringDefaults = FunctionSymbol.defaultsClauses(definition)

        return definition !in declaringDefaults && declaringDefaults.any { it.textOffset < definition.textOffset }
    }

    /**
     * Builds a word-index query that finds every source token whose text matches the function name,
     * then hands each occurrence to [FunctionCallSiteMapper]. `includeInjections()` is required for
     * [componentTagUsage] to see a `~H` sigil's injected HTML PSI - an
     * injected fragment is a separate file from its host `.ex`, invisible to a plain word search.
     */
    private fun functionCallSiteQuery(
        project: Project,
        symbol: FunctionSymbol,
        searchScope: SearchScope
    ): Query<out PsiUsage> {
        val mapper = FunctionCallSiteMapper(symbol.createPointer())
        val calls = MergeQuery(
            wordQuery(project, symbol.name, searchScope, mapper, injections = true),
            wordQuery(project, symbol.name, searchScope, DelegationHeadMapper(symbol.createPointer()))
        )

        return withOtherSpellings(calls, project, symbol.name, searchScope, FunctionCallSiteMapper(symbol.createPointer(), unreachedOnly = true))
    }

    /**
     * [calls] of [name], and what [unreached] maps of each other spelling of it: the decoded search can't reach `<.src_µ>`,
     * which is markup and not an atom, or a call in a documentation code block, and lists every other use itself.
     */
    private fun withOtherSpellings(
        calls: Query<out PsiUsage>,
        project: Project,
        name: String,
        searchScope: SearchScope,
        unreached: WordOccurrenceMapper<PsiUsage>
    ): Query<out PsiUsage> =
        (spellings(name) - name)
            .map { spelling -> literalWordQuery(project, spelling, searchScope, unreached, injections = true) }
            .fold(calls) { merged, next -> MergeQuery(merged, next) }

    private fun typeUsageQuery(
        project: Project,
        symbol: TypeSymbol,
        searchScope: SearchScope
    ): Query<out PsiUsage> =
        wordQuery(project, symbol.searchText, searchScope, TypeUsageMapper(symbol.createPointer()))

    private fun typeVariableUsageQuery(
        project: Project,
        symbol: TypeVariableSymbol,
        searchScope: SearchScope
    ): Query<out PsiUsage> =
        wordQuery(
            project,
            symbol.searchText,
            symbol.maximalSearchScope?.intersectWith(searchScope) ?: searchScope,
            TypeVariableUsageMapper(symbol.createPointer())
        )

    private fun variableUsageQuery(
        project: Project,
        symbol: VariableSymbol,
        searchScope: SearchScope
    ): Query<out PsiUsage> =
        wordQuery(
            project,
            symbol.searchText,
            symbol.maximalSearchScope?.intersectWith(searchScope) ?: searchScope,
            VariableUsageMapper(symbol.createPointer()),
            injections = true
        )

    /** Each place the name [symbol] declares may be written, mapped by [mapper]. */
    private fun <T : Any> asNameQuery(
        project: Project,
        symbol: AliasSymbol,
        searchScope: SearchScope,
        mapper: WordOccurrenceMapper<T>
    ): Query<out T> =
        wordQuery(
            project,
            symbol.searchText,
            symbol.maximalSearchScope.intersectWith(searchScope),
            mapper,
            injections = true
        )

    private fun moduleAttributeReadUsageQuery(
        project: Project,
        symbol: ModuleAttributeSymbol,
        searchScope: SearchScope
    ): Query<out PsiUsage> =
        wordQuery(
            project,
            symbol.searchText,
            symbol.maximalSearchScope?.intersectWith(searchScope) ?: searchScope,
            ModuleAttributeReadUsageMapper(symbol.createPointer())
        )

    private fun moduleAttributeWriteUsageQuery(symbol: ModuleAttributeSymbol): Query<out PsiUsage> =
        ModuleAttributeWriteUsageQuery(symbol.createPointer())

    /**
     * Each place [symbol]'s module may be written by its name, found by the word index and mapped by [mapper]:
     * - `alias MyApp.Module` / `use MyApp.Module` / `import MyApp.Module`
     * - `alias MyApp.{Module, AnotherModule}` (multi-alias)
     * - Bare references in code: `Supervisor.init(\[MyApp.Module])`
     * - Aliased short-name references: `Module.function()` where `alias MyApp.Module` is in scope
     * - Component tags: `<Module.component>` and `<MyApp.Module.component>`
     */
    private fun <T : Any> moduleQuery(
        project: Project,
        symbol: ModuleSymbol,
        searchScope: SearchScope,
        mapper: WordOccurrenceMapper<T>
    ): Query<out T> =
        bySpelling(symbol.searchText) { word -> literalWordQuery(project, word, searchScope, mapper, injections = true) }

    /** Each `__MODULE__` that may name [symbol]'s module, in the file declaring it, mapped by [mapper]. */
    private fun <T : Any> currentModuleQuery(
        project: Project,
        symbol: ModuleSymbol,
        searchScope: SearchScope,
        mapper: WordOccurrenceMapper<T>
    ): Query<out T> =
        literalWordQuery(
            project,
            Function.__MODULE__,
            LocalSearchScope(symbol.file).intersectWith(searchScope),
            mapper,
            injections = false
        )

    /**
     * A `__MODULE__` whose reference resolves to the module. It names the module it is written in, not that module by
     * name, so a rename leaves it ([ElixirPsiUsage.keptByRename]).
     */
    private class CurrentModuleUsageMapper(
        private val symbolPointer: Pointer<out ModuleSymbol>
    ) : WordOccurrenceMapper<PsiUsage> {
        @RequiresReadLock
        override fun map(leaf: PsiElement, offsetInLeaf: Int): Collection<PsiUsage> {
            val symbol = symbolPointer.dereference() ?: return emptyList()
            val site = currentModuleAt(leaf) ?: return emptyList()

            return if (PsiSymbolReferenceService.getService().getReferences(site).any { it.resolvesTo(symbol) }) {
                listOf(
                    ElixirPsiUsage.create(
                        site,
                        TextRange(0, site.textLength),
                        usageType = MODULE_REFERENCE,
                        keptByRename = true
                    )
                )
            } else {
                emptyList()
            }
        }
    }

    private class ModuleUsageMapper(
        private val symbolPointer: Pointer<out ModuleSymbol>
    ) : WordOccurrenceMapper<PsiUsage> {
        @RequiresReadLock
        override fun map(leaf: PsiElement, offsetInLeaf: Int): Collection<PsiUsage> {
            val symbol = symbolPointer.dereference() ?: return emptyList()

            componentTag(leaf, offsetInLeaf)?.let { return listOfNotNull(tagUsage(it, symbol)) }

            val alias = outermostAlias(embeddedElixir(leaf, offsetInLeaf) ?: leaf) ?: return emptyList()

            if (alias.reference == null) return emptyList()

            val boundHead = AliasSymbol.usedAt(alias)?.first
            // A name an `as:` binds is that `as:`'s ([AliasSymbol]), whatever module it names.
            if (boundHead === alias) return emptyList()

            // An alias Phoenix routes are made of names what they go to, whatever its text says.
            val routed = routedNames(alias)
            if (routed.isEmpty()) return listOfNotNull(writtenUsage(alias, symbol, boundHead))
            if (symbol.moduleName !in routed) return emptyList()
            // One text can't name what each route goes to once one of the modules has another name.
            if (routed.size > 1) return listOf(keptUsage(alias))

            return listOf(writtenUsage(alias, symbol, boundHead) ?: prefixedUsage(alias, symbol))
        }

        /**
         * [alias] naming [symbol] as it is written, through the aliases in scope at it or [boundHead], an `as:` name;
         * `null` where it names another module.
         */
        @RequiresReadLock
        private fun writtenUsage(alias: QualifiableAlias, symbol: ModuleSymbol, boundHead: PsiElement?): PsiUsage? {
            val fqn = alias.fullyQualifiedName().removePrefix(ELIXIR_PREFIX)

            // A name whose head an `as:` binds, `R.Sub` after `alias Foo.Bar, as: R`, names its module through that
            // `as:`, whatever it spells. Any other alias in scope only adds a qualifier, so the name ends the module's.
            if (boundHead == null && fqn != symbol.moduleName && !symbol.moduleName.endsWith(".$fqn")) return null

            // A name no alias in scope applies to is the module it says ([ModuleResolver.writtenName]).
            if (ModuleResolver.writtenName(alias).absolute) {
                return if (fqn == symbol.moduleName) moduleNameUsage(alias, symbol, aliased = false) else null
            }

            val named = LexicalAliases.named(alias)

            // A name the aliases in lexical scope at it make the module, `Module` after `alias MyApp.Module`, or
            // `Inner.Sub` after `alias A.Inner`. A form before it that may store any alias still leaves the alias it
            // follows.
            val namesIt = isNamed(symbol, named)

            // Where they name no module for it, or name another after a form that may store any alias, such as a `use`
            // whose `__using__` aliases it, which module it names is the resolver's answer.
            if (!namesIt && (named?.known == true || symbol !in ModuleReference.resolve(alias, fqn))) return null

            return moduleNameUsage(alias, symbol, aliased = namesIt && named?.aliased == true)
        }

        /**
         * [alias] naming [symbol] once Phoenix has put a scope's alias in front of what the aliases in scope make of it,
         * `PageController` in `scope "/", DemoWeb`. A new name under the scope's alias is written without it. No text there
         * names a module outside it, so any other new name leaves [alias] as written.
         */
        @RequiresReadLock
        private fun prefixedUsage(alias: QualifiableAlias, symbol: ModuleSymbol): PsiUsage {
            val prefix = routePrefix(alias) ?: return keptUsage(alias)
            val aliased = LexicalAliases.named(alias)?.aliased == true
            val head = NameHead.of(alias, symbol.moduleName.removePrefix(prefix), aliased) ?: return keptUsage(alias)
            val newText = newText(head, symbol) { it.removePrefix(prefix) }
            val nameByNewName = symbol.shownNameByNewName()
            val written = writtenName(alias)

            return ElixirPsiUsage.create(
                alias,
                TextRange(0, alias.textLength),
                usageType = MODULE_REFERENCE,
                usageTextByName = { newName -> if (nameByNewName(newName).startsWith(prefix)) newText(newName) else written }
            )
        }

        private fun keptUsage(alias: QualifiableAlias): PsiUsage =
            ElixirPsiUsage.create(
                alias,
                TextRange(0, alias.textLength),
                usageType = MODULE_REFERENCE,
                keptByRename = true
            )

        /** Whether [named], what the aliases in lexical scope make a name, is [symbol]'s module. */
        private fun isNamed(symbol: ModuleSymbol, named: LexicalAliases.Named?): Boolean =
            named?.module?.removePrefix(ELIXIR_PREFIX) == symbol.moduleName

        /**
         * The alias chain of [tag], a remote component tag whose chain names [symbol]'s module at the occurrence, its last
         * segment, else `null`. A chain an `as:` binds whole is a use of that `as:` name.
         */
        @RequiresReadLock
        private fun tagUsage(tag: ComponentTag, symbol: ModuleSymbol): PsiUsage? {
            val chain = tag.component.alias ?: return null
            val part = tag.component.parts.first { it.alias == chain }
            if (tag.offsetInName !in part.range || symbol !in HeexComponentResolver.resolveSymbols(tag.tag, part)) return null
            val place = HeexComponentResolver.place(tag.tag) ?: return null
            val named = LexicalAliases.named(place, chain)
            val head = NameHead.of(place, chain, symbol.shownName, isNamed(symbol, named) && named?.aliased == true)

            return ElixirPsiUsage.create(
                tag.name,
                TextRange(0, chain.length),
                usageType = MODULE_REFERENCE,
                usageTextByName = newTextOf(head, symbol)
            )
        }

        /**
         * [alias] naming [symbol], through a written alias in scope where it is [aliased]. A rename leaves the base of a
         * group whose members keep their names, or writes it as one of [namesUnderQuery]'s.
         */
        @RequiresReadLock
        private fun moduleNameUsage(alias: QualifiableAlias, symbol: ModuleSymbol, aliased: Boolean): PsiUsage =
            ElixirPsiUsage.create(
                alias,
                TextRange(0, alias.textLength),
                declaration = false,
                usageType = MODULE_REFERENCE,
                usageTextByName = newTextOf(NameHead.ofUse(alias, symbol.shownName, aliased), symbol),
                keptByRename = keepsItsName(alias, symbol)
            )

        /** Whether [alias], a name of [symbol]'s module, is the base of a group that still names it once it is renamed. */
        @RequiresReadLock
        private fun keepsItsName(alias: QualifiableAlias, symbol: ModuleSymbol): Boolean {
            val group = alias.qualifiedMultipleAliases() ?: return false
            val renamed = ModuleName.atom(symbol.moduleName) ?: return false

            return RenamedModules.of(renamed, group).baseMoves(group, renamed) == false
        }

        /**
         * What a rename writes for its new name at a name of [symbol]'s module that starts with [head]. Only the last
         * segment of a new name belongs where an alias binds one: the `alias` line it rides on is renamed in the same
         * pass. A new name typed from `Elixir.` goes in as typed anywhere else.
         */
        private fun newTextOf(head: NameHead, symbol: ModuleSymbol): ((String) -> String)? {
            val newText = newText(head, symbol) { it }
            val asTyped = head.text.isEmpty() && head.module == symbol.declaredPrefix.removeSuffix(".")

            return if (head.isBoundTo(symbol.shownName)) newText else head.textAt(newText.takeUnless { asTyped })
        }
    }

    /**
     * A [usage] that a rename of a module writes, as [textByName] makes it of the new name, and Find Usages of it doesn't
     * list: [written], as [modules] has it.
     */
    class NameUnder(
        val usage: ElixirPsiUsage,
        val textByName: (String) -> String,
        val written: RenamedModules.Written,
        val modules: RenamedModules
    )

    /**
     * The names a rename of [symbol]'s module writes that aren't uses of it: each name under it that would no longer reach
     * its module, and each group's base or Phoenix route's alias that would not. Every such name has the module's last
     * segment, `__MODULE__` or an `as:` name of the module's in it.
     */
    @RequiresReadLock
    fun namesUnderQuery(
        project: Project,
        symbol: ModuleSymbol,
        modules: RenamedModulesByFile,
        searchScope: SearchScope
    ): Query<out NameUnder> {
        val names = NameUnderMapper(symbol.createPointer(), modules)
        // One search finds the names and the `as:` names, whose own uses are then searched for.
        val mapper = WordOccurrenceMapper { leaf, offsetInLeaf ->
            names.map(leaf, offsetInLeaf).map { ElixirDirectUsageQuery(it) } +
                listOfNotNull(asNameOf(embeddedElixir(leaf, offsetInLeaf) ?: leaf, modules.renamed))
                    .map { asNameQuery(project, it, searchScope, names) }
        }
        val found = MergeQuery(
            moduleQuery(project, symbol, searchScope, mapper),
            currentModuleQuery(project, symbol, searchScope, mapper)
        ).flatMapping { it }

        return UniqueResultsQuery(found) { it.usage.file to it.usage.range }
    }

    /** The Symbol of the `as:` of the `alias` or `require` whose first argument is the name [leaf] is in, of [module]. */
    @RequiresReadLock
    private fun asNameOf(leaf: PsiElement, module: String): AliasSymbol? {
        val name = moduleNameAt(leaf) ?: return null
        val position = Alias.positionIn(name) { true } as? Alias.Position.InFirstArgument ?: return null
        if (position.firstArgument !== name) return null

        return AliasSymbol.named(position.call)?.takeIf { LexicalAliases.named(name)?.module == module }
    }

    /** Maps an occurrence in a name to that name where [RenamedModules.written] has it. */
    private class NameUnderMapper(
        private val symbolPointer: Pointer<out ModuleSymbol>,
        private val modules: RenamedModulesByFile
    ) : WordOccurrenceMapper<NameUnder> {
        @RequiresReadLock
        override fun map(leaf: PsiElement, offsetInLeaf: Int): Collection<NameUnder> {
            val symbol = symbolPointer.dereference() ?: return emptyList()

            val tag = componentTag(leaf, offsetInLeaf)

            return listOfNotNull(if (tag == null) name(embeddedElixir(leaf, offsetInLeaf) ?: leaf, symbol) else tag(tag, symbol))
        }

        @RequiresReadLock
        private fun name(leaf: PsiElement, symbol: ModuleSymbol): NameUnder? {
            val name = moduleNameAt(leaf) ?: return null
            // Most files with the word name no such module.
            if (LexicalAliases.named(name)?.module?.let { RenamedModules.concerns(modules.renamed, it) } != true) return null
            val inFile = modules.at(name.containingFile as? ElixirFile ?: return null)

            return inFile.written(name)?.let { nameUnder(name, name.textLength, it, inFile, symbol) }
        }

        @RequiresReadLock
        private fun tag(tag: ComponentTag, symbol: ModuleSymbol): NameUnder? {
            val chain = tag.component.alias ?: return null
            if (tag.offsetInName >= chain.length) return null
            val place = HeexComponentResolver.place(tag.tag) ?: return null
            val module = LexicalAliases.named(place, chain)?.module ?: return null
            if (!RenamedModules.concerns(modules.renamed, module)) return null
            val inFile = modules.at(place.containingFile as? ElixirFile ?: return null).with(module, place)

            return inFile.written(place, chain)?.let { nameUnder(tag.name, chain.length, it, inFile, symbol) }
        }

        /** The usage of the name that is the first [length] characters of [element], which is [written]. */
        private fun nameUnder(
            element: PsiElement,
            length: Int,
            written: RenamedModules.Written,
            inFile: RenamedModules,
            symbol: ModuleSymbol
        ): NameUnder {
            val name = ModuleName.indexName(written.module)
            val newText = newText(written.head, symbol) { renamed ->
                if (written.moves) LexicalAliases.Rename.moved(written.module, inFile.renamed, renamed) else name
            }
            val usage = ElixirPsiUsage.create(
                element,
                TextRange(0, length),
                usageType = if (written.moves) MODULE_REFERENCE else KEPT_MODULE
            )
            val textByName = written.head.textAt(null)?.let { rooted -> { newName -> rooted(newText(newName)) } } ?: newText

            return NameUnder(usage, textByName, written, inFile)
        }
    }

    /**
     * What a rename of [symbol]'s module writes for its new name where a module's name starts with [head], in code or in a
     * component tag. [module] gives the name that module then has, from the renamed module's.
     *
     * [head] stays written before the rest of the new name where that is still under what [head] then stands for:
     * `Inner.Sub` after `alias A.Inner` becomes `Inner.Other` for `A.Inner.Other`, and `R.Sub` after `alias Foo.Bar, as: R`
     * becomes `R.Other` for `Foo.Bar.Other`. A member of a group, `Renamee` in `alias Grouped.{Renamee, Sibling}`, leaves
     * the same qualifier out, or it would become `Grouped.Grouped.Fresh`. Any other new name is written in full.
     */
    private fun newText(head: NameHead, symbol: ModuleSymbol, module: (String) -> String): (String) -> String {
        val follows = head.isBoundTo(symbol.shownName)
        val nameByNewName = symbol.shownNameByNewName()
        val aliasByNewName = symbol.aliasByNewName()

        return { newName ->
            val renamed = nameByNewName(newName)
            val headModule = if (follows) renamed else head.module
            val headText = if (follows) head.textFor(aliasByNewName(newName) ?: renamed) else head.text
            val name = module(renamed)

            when {
                follows && name == headModule -> headText
                headModule.isNotEmpty() && name.startsWith("$headModule.") ->
                    (if (headText.isEmpty()) "" else "$headText.") + name.removePrefix("$headModule.")
                else -> name
            }
        }
    }

    /**
     * Finds additional declaration clauses for the same logical function family as [symbol].
     */
    private fun functionDeclarationFamilyQuery(
        project: Project,
        symbol: FunctionSymbol,
        searchScope: SearchScope
    ): Query<out PsiUsage> =
        wordQuery(project, symbol.name, searchScope, FunctionDeclarationFamilyMapper(symbol.createPointer()))

    /**
     * The literal word search for the atom [atom] over [scope], merged with the search for the occurrences it misses:
     * a name written with an escape, an operator, or decomposed. Elixir names are case-sensitive. [injections] says the
     * literal search maps occurrences into injected PSI, which the other search then does too.
     */
    private fun <T : Any> wordQuery(
        project: Project,
        atom: String,
        scope: SearchScope,
        mapper: WordOccurrenceMapper<T>,
        injections: Boolean = false
    ): Query<out T> {
        val literal = literalWordQuery(project, atom, scope, mapper, injections)

        return MergeQuery(literal, DecodedWordQuery(project, atom, scope, mapper, injections))
    }

    /** The platform's case-sensitive word search for [word] in code over [scope], mapped by [mapper]. */
    private fun <T : Any> literalWordQuery(
        project: Project,
        word: String,
        scope: SearchScope,
        mapper: WordOccurrenceMapper<T>,
        injections: Boolean
    ): Query<out T> =
        SearchService.getInstance()
            .searchWord(project, word)
            .caseSensitive(true)
            .inContexts(SearchContext.inCode())
            .inScope(scope)
            .let { if (injections) it.includeInjections() else it }
            .buildQueryFromLeaves(mapper)

    /**
     * A [tag] that names a [component], and an occurrence at [offsetInName] of [name], the name one of its ends writes.
     */
    private class ComponentTag(
        val tag: XmlTag,
        val component: ComponentTagName.Component,
        val name: XmlToken,
        val offsetInName: Int,
    )

    /** The component tag whose name [offsetInLeaf] of [leaf] is in, else `null`. */
    @RequiresReadLock
    private fun componentTag(leaf: PsiElement, offsetInLeaf: Int): ComponentTag? {
        val name = markupAt(leaf, offsetInLeaf) ?: return null
        val tag = HeexComponentResolver.tagNamedBy(name) ?: return null

        return (ComponentTagName.parse(tag.name) as? ComponentTagName.Component)
            ?.let { ComponentTag(tag, it, name, leaf.textRange.startOffset + offsetInLeaf - name.textRange.startOffset) }
    }

    /**
     * The token of the HTML root at [offsetInLeaf] of [leaf], where [leaf] is the HEEx root's, else `null`.
     *
     * Only the HEEx root's occurrence is accepted: it is the one root every host delivers (an
     * injected `~H` fragment yields nothing from its nested template data root), and accepting
     * other roots' occurrences would report the same tag once per root.
     */
    @RequiresReadLock
    private fun markupAt(leaf: PsiElement, offsetInLeaf: Int): XmlToken? =
        leaf.takeIf { it.language.isKindOf(HeexLanguage.INSTANCE) }
            ?.containingFile?.viewProvider?.findElementAt(leaf.textRange.startOffset + offsetInLeaf, HTMLLanguage.INSTANCE) as? XmlToken

    /**
     * The name of the component tag at [offsetInLeaf] of [leaf] (`<.button>`, `<MyAppWeb.CoreComponents.button>`), when
     * [matches] accepts one of the definitions it names, at that tag. A tag has no enclosing [Call];
     * [HeexComponentResolver] says which call it stands for. A `<:slot>` tag is never a usage.
     */
    @RequiresReadLock
    private fun componentTagUsage(
        leaf: PsiElement,
        offsetInLeaf: Int,
        matches: (definition: PsiElement, tag: PsiElement) -> Boolean
    ): PsiUsage? {
        val componentTag = componentTag(leaf, offsetInLeaf) ?: return null
        if (definitions(HeexComponentResolver.useAt(componentTag.name)).none { matches(it, componentTag.tag) }) return null

        // The `.` is part of a local name's token.
        val prefix = if (componentTag.component.alias == null) "." else ""

        return ElixirPsiUsage.create(
            componentTag.name,
            componentTag.component.parts.last().range,
            declaration = false,
            usageType = CALL,
            usageTextByName = { newName -> "$prefix$newName" }
        )
    }

    /**
     * The Elixir leaf at [offsetInLeaf] of [leaf], where [leaf] is in the markup of a template a sigil holds: the word
     * search gives such a template's names as markup alone, except where its scope is that template, as it is for an
     * `as:` name written there. `null` anywhere else, a template file included, whose Elixir the search gives as well as
     * its markup.
     */
    @RequiresReadLock
    private fun embeddedElixir(leaf: PsiElement, offsetInLeaf: Int): PsiElement? {
        val file = leaf.containingFile?.takeIf { it.virtualFile is VirtualFileWindow } ?: return null
        if (leaf.language.isKindOf(ElixirLanguage)) return null

        return file.viewProvider.findElementAt(leaf.textRange.startOffset + offsetInLeaf, ElixirLanguage)
    }

    /**
     * One query per spelling the quoter reads as [word]'s atom, so a use written decomposed, or with a micro sign for
     * a mu, is found.
     */
    private fun <T> bySpelling(word: String, query: (String) -> Query<out T>): Query<out T> =
        spellings(word).map(query).reduce { merged, next -> MergeQuery(merged, next) }

    /**
     * The strings completion matches the prefix typed to reach [word] against: the name, and each spelling Elixir reads
     * as its atom at [element]'s language level. Before 1.14 each spelling is a name of its own, so only [word] itself.
     */
    @RequiresReadLock
    fun lookupStrings(word: String, element: PsiElement): Set<String> {
        val level = { ElixirLanguageLevelResolver.languageLevelFor(element) }
        val atom = identifierAtomName(word, level)

        return spellings(word).filterTo(linkedSetOf()) { identifierAtomName(it, level) == atom }
    }

    /**
     * Every way to write [word] that Elixir reads as its atom: each character as it is or decomposed, and a mu as the
     * micro sign, in every combination. A name with more combinations than [MAX_SPELLINGS] gets only the whole name
     * composed, decomposed, and with every mu a micro sign.
     */
    private fun spellings(word: String): Set<String> {
        val composed = Normalizer.normalize(word, Normalizer.Form.NFC)
        val alternatives = composed.codePoints().toArray().map { alternatives(it) }
        val combinations = alternatives.fold(1) { count, each -> minOf(count * each.size, MAX_SPELLINGS + 1) }

        if (combinations > MAX_SPELLINGS) {
            val micro = composed.replace(GREEK_MU, MICRO_SIGN)

            return linkedSetOf(word, composed, micro).also { whole ->
                whole += whole.map { Normalizer.normalize(it, Normalizer.Form.NFD) }
            }
        }

        return alternatives.fold(listOf("")) { prefixes, each -> prefixes.flatMap { prefix -> each.map { prefix + it } } }
            .toCollection(linkedSetOf(word))
    }

    private fun alternatives(codePoint: Int): List<String> {
        val character = String(Character.toChars(codePoint))

        return if (character == GREEK_MU || character == MICRO_SIGN) {
            listOf(GREEK_MU, MICRO_SIGN)
        } else {
            listOf(character, Normalizer.normalize(character, Normalizer.Form.NFD)).distinct()
        }
    }

    private const val GREEK_MU = "\u03BC"
    private const val MICRO_SIGN = "\u00B5"
    private const val MAX_SPELLINGS = 256

    /**
     * Maps each occurrence of a function name to a matching declaration clause in the same
     * logical function family.
     */
    private class FunctionDeclarationFamilyMapper(
        private val symbolPointer: Pointer<out FunctionSymbol>
    ) : WordOccurrenceMapper<PsiUsage> {
        @RequiresReadLock
        override fun map(leaf: PsiElement, offsetInLeaf: Int): Collection<PsiUsage> {
            val symbol = symbolPointer.dereference() ?: return emptyList()

            val defClause = CallDefinitionClause.namedAt(leaf) ?: return emptyList()
            val head = CallDefinitionClause.head(defClause) ?: return emptyList()
            val nameIdentifier = CallDefinitionHead.nameElement(head) ?: return emptyList()
            if (!FunctionSymbol.isFamilyMember(defClause, symbol)) return emptyList()

            // Direct usage query already contributes the symbol's own declaration.
            if (FunctionSymbol.isMadeFrom(symbol, defClause, nameIdentifier)) return emptyList()

            return listOf(
                ElixirPsiUsage.create(
                    nameIdentifier,
                    nameRangeIn(nameIdentifier),
                    declaration = true,
                    usageTextByName = UseSymbols.nameText(nameIdentifier)
                )
            )
        }
    }

    /** Maps a name a delegation writes to a call of the Symbol searched for, when its head names it: [UseSymbols.namingByHead]. */
    private class DelegationHeadMapper(private val symbolPointer: Pointer<out Symbol>) : WordOccurrenceMapper<PsiUsage> {
        @RequiresReadLock
        override fun map(leaf: PsiElement, offsetInLeaf: Int): Collection<PsiUsage> {
            val symbol = symbolPointer.dereference() ?: return emptyList()
            val delegation = UseSymbols.namingByHead(leaf, symbol) ?: return emptyList()
            val nameIdentifier = DeclaringForm.names(delegation, Form.DELEGATION).singleOrNull() ?: return emptyList()

            return listOf(
                ElixirPsiUsage.create(
                    nameIdentifier,
                    nameRangeIn(nameIdentifier),
                    declaration = false,
                    usageType = CALL,
                    usageTextByName = UseSymbols.nameText(nameIdentifier)
                )
            )
        }
    }

    /** The range in [nameElement] that a rename of the name it writes replaces: an atom's content, or all of it. */
    @RequiresReadLock
    private fun nameRangeIn(nameElement: PsiElement): TextRange =
        UseSymbols.nameRange(nameElement).shiftLeft(nameElement.textRange.startOffset)

    /**
     * Maps each occurrence of a function name to a **call site** for the given [FunctionSymbol].
     *
     * With [unreachedOnly] it maps component tags and calls in documentation code blocks alone, which
     * [DecodedWordQuery] does not walk.
     */
    private class FunctionCallSiteMapper(
        private val symbolPointer: Pointer<out FunctionSymbol>,
        private val unreachedOnly: Boolean = false
    ) : WordOccurrenceMapper<PsiUsage> {
        @RequiresReadLock
        override fun map(leaf: PsiElement, offsetInLeaf: Int): Collection<PsiUsage> {
            val symbol = symbolPointer.dereference() ?: return emptyList()

            if (unreachedOnly && !isInDocumentation(leaf)) {
                return componentTagUsage(leaf, offsetInLeaf) { definition, tag -> FunctionSymbol.matches(definition, symbol, tag) }
                    ?.let { listOf(it) }
                    .orEmpty()
            }

            val name = embeddedElixir(leaf, offsetInLeaf) ?: leaf

            atomUsage(name) { definition, atom -> FunctionSymbol.matches(definition, symbol, atom) }?.let { return listOf(it) }

            keywordKeyUsage(name) { definition, key -> FunctionSymbol.matches(definition, symbol, key) }
                ?.let { return listOf(it) }

            captureUsage(name) { definition, capture -> FunctionSymbol.matches(definition, symbol, capture) }
                ?.let { return listOf(it) }

            componentTagUsage(leaf, offsetInLeaf) { definition, tag -> FunctionSymbol.matches(definition, symbol, tag) }
                ?.let { return listOf(it) }

            val call = name.enclosingCalls().firstOrNull() ?: return emptyList()

            specUsage(call, name, symbol)?.let { return listOf(it) }

            if (!call.isCallSite()) return emptyList()

            val nameElement = call.functionNameElement() ?: return emptyList()
            if (!PsiTreeUtil.isAncestor(nameElement, name, false)) return emptyList()

            if (!matchesCallSite(call, symbol)) return emptyList()

            return listOf(
                ElixirPsiUsage.create(
                    nameElement,
                    TextRange(0, nameElement.textLength),
                    declaration = false,
                    usageType = CALL
                )
            )
        }

        /** Whether [call] is a call site for [symbol]: one of whose definitions [FunctionSymbol.matches] it. */
        @RequiresReadLock
        private fun matchesCallSite(call: Call, symbol: FunctionSymbol): Boolean =
            definitions(Use.of(call), CallableResolver.bound(call, false)).any { FunctionSymbol.matches(it, symbol, call) }

        @RequiresReadLock
        private fun specUsage(call: Call, leaf: PsiElement, symbol: FunctionSymbol): PsiUsage? {
            val moduleAttribute = call.enclosingSpecAttributeIfHead() ?: return null
            if (!CallDefinitionHead.isOnName(call, leaf)) return null
            val nameElement = CallDefinitionHead.nameElement(call) ?: return null

            val matches = definitions(Use.specification(call, moduleAttribute))
                .any { FunctionSymbol.matches(it, symbol, call) }
            if (!matches) return null

            return ElixirPsiUsage.create(
                nameElement,
                nameRangeIn(nameElement),
                declaration = false,
                usageType = SPECIFICATION,
                usageTextByName = UseSymbols.nameText(nameElement)
            )
        }
    }

    /** Whether [leaf] is in the Elixir injected into a documentation code block. */
    private fun isInDocumentation(leaf: PsiElement): Boolean {
        val file = leaf.containingFile ?: return false
        val host = InjectedLanguageManager.getInstance(file.project).getInjectionHost(file) ?: return false

        return PsiLanguageInjectionHost.isDocumentation(host)
    }

    /**
     * The key at [leaf] when [matches] accepts one of the definitions it names, or one a delegation among them calls by
     * the same name, at that key. A `defoverridable` key names a callback, which the callback's search finds.
     */
    @RequiresReadLock
    private fun keywordKeyUsage(leaf: PsiElement, matches: (definition: PsiElement, key: PsiElement) -> Boolean): PsiUsage? {
        val occurrence = FunctionArityKeywordPair.at(leaf) ?: return null
        if (occurrence.host == FunctionArityKeywordPair.Host.DEFOVERRIDABLE) return null

        val key = occurrence.pair.keywordKey
        val named = FunctionArityKeywordPairReference.named(occurrence)
        val called = named + named.filterIsInstance<Call>().flatMap(UseSymbols::definitionsCalledThrough)
        if (called.none { matches(it, key) }) return null

        return ElixirPsiUsage.create(
            key,
            TextRange(0, key.textLength),
            declaration = false,
            usageType = CALL
        )
    }

    /**
     * If [leaf] is the captured name of a `&name/arity` or `&Mod.name/arity` capture whose definitions include one
     * [matches] accepts at that capture, the name occurrence, else `null`. The bare name inside a capture classifies as a
     * variable to the [Callable] scope-walker, so the generic call-site path cannot resolve it.
     */
    @RequiresReadLock
    private fun captureUsage(leaf: PsiElement, matches: (definition: PsiElement, capture: PsiElement) -> Boolean): PsiUsage? {
        val capture = generateSequence(leaf) { it.parent }
            .takeWhile { it !is PsiFile }
            .filterIsInstance<CaptureNonNumeric>()
            .firstOrNull() ?: return null
        val reference = capture.reference as? CaptureNameArity ?: return null

        // Only the captured name is a usage - not the `/arity` digits, and for a qualified
        // capture not the `Mod.` qualifier (CaptureNameArity's range is the name alone).
        val absoluteNameRange = reference.rangeInElement.shiftRight(capture.textRange.startOffset)
        if (!absoluteNameRange.contains(leaf.textRange)) return null

        if (definitions(Use.capture(reference.nameElement, reference.arity)).none { matches(it, capture) }) return null

        return ElixirPsiUsage.create(
            capture,
            reference.rangeInElement,
            declaration = false,
            usageType = CALL
        )
    }

    private class TypeUsageMapper(
        private val symbolPointer: Pointer<out TypeSymbol>
    ) : WordOccurrenceMapper<PsiUsage> {
        @RequiresReadLock
        override fun map(leaf: PsiElement, offsetInLeaf: Int): Collection<PsiUsage> {
            val symbol = symbolPointer.dereference() ?: return emptyList()
            val call = leaf.enclosingCalls().firstOrNull() ?: return emptyList()
            // Type usages are only valid inside type/spec syntax, never in executable code
            // (for example, variable bindings in function heads).
            if (call.ancestorTypeSpec() == null) return emptyList()
            val nameElement = call.functionNameElement() ?: return emptyList()
            if (!PsiTreeUtil.isAncestor(nameElement, leaf, false)) return emptyList()
            if (CallDefinitionSpecification.attributeOfHead(call) != null) return emptyList()

            val resolved = TypeReference.resolveSymbols(call, sourceFor(Feature.FIND_USAGES_AND_RENAME))
            if (resolved.none { it == symbol }) return emptyList()

            return listOf(
                ElixirPsiUsage.create(
                    nameElement,
                    TextRange(0, nameElement.textLength),
                    declaration = false,
                    usageType = SPECIFICATION
                )
            )
        }
    }

    private class TypeVariableUsageMapper(
        private val symbolPointer: Pointer<out TypeVariableSymbol>
    ) : WordOccurrenceMapper<PsiUsage> {
        @RequiresReadLock
        override fun map(leaf: PsiElement, offsetInLeaf: Int): Collection<PsiUsage> {
            val symbol = symbolPointer.dereference() ?: return emptyList()
            // The search scope is the single enclosing `@type`/`@spec` attribute, so any same-named
            // occurrence here is either this variable's declaration or one of its usages.
            val call = generateSequence(leaf) { it.parent }
                .takeWhile { it !is PsiFile }
                .filterIsInstance<Call>()
                .firstOrNull { candidate ->
                    val nameElement = candidate.functionNameElement()
                    nameElement != null &&
                        PsiTreeUtil.isAncestor(nameElement, leaf, false) &&
                        candidate.functionName() == symbol.name
                }
                ?: return emptyList()
            val nameElement = call.functionNameElement() ?: return emptyList()
            // Skip the declaration's own occurrence; it is contributed separately as declaration = true.
            if (nameElement.containingFile.virtualFile == symbol.file.virtualFile &&
                nameElement.textRange == symbol.range
            ) {
                return emptyList()
            }
            if (TypeReference.resolveTypeVariableSymbols(call).none { it == symbol }) return emptyList()

            return listOf(
                ElixirPsiUsage.create(
                    nameElement,
                    TextRange(0, nameElement.textLength),
                    declaration = false,
                    usageType = SPECIFICATION
                )
            )
        }
    }

    /**
     * A use of the name [AliasSymbol] declares: the head of a name that [AliasSymbol.usedAt] says that `as:` binds, or of a
     * component tag's that [HeexComponentResolver.resolveSymbols] does.
     */
    private class AliasUsageMapper(
        private val symbolPointer: Pointer<out AliasSymbol>
    ) : WordOccurrenceMapper<PsiUsage> {
        @RequiresReadLock
        override fun map(leaf: PsiElement, offsetInLeaf: Int): Collection<PsiUsage> {
            val symbol = symbolPointer.dereference() ?: return emptyList()
            componentTag(leaf, offsetInLeaf)?.let { tag ->
                val head = tag.component.parts.first()

                return if (tag.offsetInName in head.range && symbol in HeexComponentResolver.resolveSymbols(tag.tag, head)) {
                    listOf(ElixirPsiUsage.create(tag.name, head.range, usageType = MODULE_REFERENCE))
                } else {
                    emptyList()
                }
            }

            // A name bound in a fragment is searched for in the fragment's Elixir as well as its markup.
            val name = embeddedElixir(leaf, offsetInLeaf)?.takeIf { it.containingFile != symbol.file } ?: leaf
            val alias = outermostAlias(name) ?: return emptyList()
            val (head, bound) = AliasSymbol.usedAt(alias) ?: return emptyList()

            return if (bound == symbol && PsiTreeUtil.isAncestor(head, name, false)) {
                listOf(ElixirPsiUsage.create(head, TextRange(0, head.textLength), usageType = MODULE_REFERENCE))
            } else {
                emptyList()
            }
        }
    }

    private class VariableUsageMapper(
        private val symbolPointer: Pointer<out VariableSymbol>
    ) : WordOccurrenceMapper<PsiUsage> {
        @RequiresReadLock
        override fun map(leaf: PsiElement, offsetInLeaf: Int): Collection<PsiUsage> {
            val symbol = symbolPointer.dereference() ?: return emptyList()
            val symbolChainRoot = symbol.chainRootSymbol() ?: return emptyList()
            val name = embeddedElixir(leaf, offsetInLeaf) ?: leaf
            for (candidate in generateSequence(name) { it.parent }.takeWhile { it !is PsiFile }) {
                ProgressManager.checkCanceled()
                if (VariableSymbol.variableName(candidate) != symbol.name || !VariableSymbol.isOccurrence(candidate)) continue
                val nameElement = VariableSymbol.nameIdentifierElement(candidate) ?: continue
                if (!PsiTreeUtil.isAncestor(nameElement, name, false)) continue
                if (nameElement.containingFile.virtualFile == symbol.file.virtualFile &&
                    nameElement.textRange == symbol.range
                ) {
                    continue
                }
                // A search scope is a text range, so it cannot tell a binding that SHADOWS this
                // variable (an `fn` parameter, a `case` clause pattern, a `for` generator) from
                // the outer one it hides - the inner binding sits inside the outer's scope.
                // Resolution can, so the occurrence is kept only when it is this same variable.
                if (!isOccurrenceOf(candidate, symbolChainRoot)) return emptyList()
                // NOTE: the right-hand read of a rebinding (`x` in `x = x + 1`) semantically reads
                // the PREVIOUS binding, but a rebinding chain is one user-facing variable, so it
                // is a usage regardless of which binding anchors the symbol. That is why the
                // comparison above is by chain root rather than by symbol.
                return listOf(
                    ElixirPsiUsage.create(
                        nameElement,
                        TextRange(0, nameElement.textLength),
                        declaration = false,
                        usageType = if (VariableSymbol.isDeclaration(candidate)) VALUE_WRITE else VALUE_READ
                    )
                )
            }
            return emptyList()
        }

        /**
         * True when [candidate] is an occurrence of the variable rooted at [symbolChainRoot].
         *
         * A binding is compared by its own chain root; a read is resolved first, because a read
         * belongs to whichever binding resolution reaches from where it stands. A read that
         * resolution cannot place at all falls back to the search scope, so that a gap in
         * resolution over-reports a usage rather than dropping one - Rename shares this search,
         * and a dropped usage leaves a dangling reference behind. A read in a template, or in code injected
         * into the variable's file, is another name where it resolves to nothing.
         */
        @RequiresReadLock
        private fun isOccurrenceOf(candidate: PsiElement, symbolChainRoot: VariableSymbol): Boolean {
            if (VariableSymbol.isDeclaration(candidate)) {
                return VariableSymbol.fromDeclaration(candidate)?.chainRootSymbol() == symbolChainRoot
            }
            val resolved = VariableReference.resolveSymbols(candidate)
            return resolved.any { it.chainRootSymbol() == symbolChainRoot } ||
                resolved.isEmpty() && candidate.containingFile == symbolChainRoot.file && compiledBy(candidate) == null
        }
    }

    private class ModuleAttributeReadUsageMapper(
        private val symbolPointer: Pointer<out ModuleAttributeSymbol>
    ) : WordOccurrenceMapper<PsiUsage> {
        @RequiresReadLock
        override fun map(leaf: PsiElement, offsetInLeaf: Int): Collection<PsiUsage> {
            val symbol = symbolPointer.dereference() ?: return emptyList()

            setAtom(leaf, symbol)?.let { return listOf(it) }

            for (candidate in generateSequence(leaf) { it.parent }.takeWhile { it !is PsiFile }) {
                ProgressManager.checkCanceled()
                if (candidate !is Call) continue
                if (!candidate.isModuleAttributeNameElement()) continue
                if (candidate.functionName() != symbol.name) continue
                val nameElement = candidate.functionNameElement() ?: continue
                if (!PsiTreeUtil.isAncestor(nameElement, leaf, false)) continue
                val body = symbol.body() ?: return emptyList()
                val write = ModuleAttributeReference.resolveDeclaration(candidate)
                if (ModuleAttributeSymbol.body(candidate, symbol.name, write) != body) continue
                // A `use` can give the read its value, from a `quote` that a rename from here does not write.
                if (write != null && ModuleAttributeSymbol.body(write, symbol.name) != body) continue
                return listOf(
                    ElixirPsiUsage.create(
                        nameElement,
                        TextRange(0, nameElement.textLength),
                        declaration = false,
                        usageType = MODULE_ATTRIBUTE_READ
                    )
                )
            }

            return emptyList()
        }
    }

    /**
     * The atom [leaf] is in, where a `Module.register_attribute/3` or `Module.put_attribute/3` names [symbol]'s
     * attribute by it, for the module or `quote` that is its body.
     */
    @RequiresReadLock
    private fun setAtom(leaf: PsiElement, symbol: ModuleAttributeSymbol): PsiUsage? {
        val atom = PsiTreeUtil.getParentOfType(leaf, ElixirAtom::class.java) ?: return null
        val call = PsiTreeUtil.getParentOfType(atom, Call::class.java) ?: return null
        val sets = ModuleAttributeSymbol.sets(call, symbol.name) &&
            RegisterAttribute.nameIdentifier(call) == atom &&
            symbol.body()?.let { it == enclosingQuoteOrModular(call) } == true

        return if (sets) {
            ElixirPsiUsage.create(atom, contentTextRange(atom), declaration = false, usageType = MODULE_ATTRIBUTE_WRITE)
        } else {
            null
        }
    }

    private class ModuleAttributeWriteUsageQuery(
        private val symbolPointer: Pointer<out ModuleAttributeSymbol>
    ) : AbstractQuery<PsiUsage>() {
        override fun processResults(consumer: Processor<in PsiUsage>): Boolean =
            ReadAction.nonBlocking(JCallable {
                val symbol = symbolPointer.dereference() ?: return@JCallable true
                val declaration = ModuleAttributeSymbol.declaration(symbol.file, symbol.range) ?: return@JCallable true
                val body = ModuleAttributeSymbol.body(declaration, symbol.name) ?: return@JCallable true

                // Every declaration in the body, not just the following ones: the rename can start from any of a
                // re-declared attribute's declaration sites, or from a read, which resolves to only one of them.
                for (write in ModuleAttributeSymbol.writes(body, symbol.name)) {
                    ProgressManager.checkCanceled()
                    if (write == declaration) continue

                    val atIdentifier = write.atIdentifier
                    val usage = ElixirPsiUsage.create(
                        atIdentifier,
                        atIdentifier.identifierTextRange().shiftLeft(atIdentifier.textRange.startOffset),
                        declaration = false,
                        usageType = MODULE_ATTRIBUTE_WRITE
                    )
                    if (!consumer.process(usage)) return@JCallable false
                }

                true
            }).executeSynchronously()
    }
}

private val IMPLEMENTATION = UsageType { "Implementation" }

private val CALL = UsageType { "Function call" }

private val SLOT = UsageType { "Slot" }

private val COMPONENT_ATTRIBUTE = UsageType { "Component attribute" }

private val MODULE_REFERENCE = UsageType { "Module reference" }

private val KEPT_MODULE = UsageType { "Module that keeps its name" }

private val SPECIFICATION = UsageType { "Specification" }

private val MODULE_ATTRIBUTE_READ = UsageType { "Module attribute read" }

private val MODULE_ATTRIBUTE_WRITE = UsageType { "Module attribute accumulate or override" }

private val VALUE_READ = UsageType { "Value read" }

private val VALUE_WRITE = UsageType { "Value write" }

/**
 * The step's results at [use], each where it is written as the caret's Symbol reads it, so a use matches the Symbol it
 * names; [bound] is whether a valid variable binds its name.
 */
@RequiresReadLock
private fun results(use: Use, bound: Boolean = false): List<ResolveResult> =
    Resolved.results(
        Resolved.projection(use, false, bound, Feature.FIND_USAGES_AND_RENAME, locates = Feature.SYMBOL_REFERENCES.readsLocation)
    )

/** The elements of [results]' valid ones at [use]. */
@RequiresReadLock
private fun definitions(use: Use?, bound: Boolean = false): Sequence<PsiElement> =
    use?.let { results(it, bound) }
        .orEmpty()
        .asSequence()
        .filter { it.isValidResult }
        .mapNotNull { it.element }

private fun PsiElement.enclosingCalls(): Sequence<Call> =
        generateSequence(parent) { it.parent }.takeWhile { it !is PsiFile }.filterIsInstance<Call>()

@RequiresReadLock
internal fun Call.enclosingSpecAttributeIfHead(): AtUnqualifiedNoParenthesesCall<*>? =
    CallDefinitionSpecification.attributeOfHead(this)?.takeIf { CallDefinitionSpecification.`is`(it) }
