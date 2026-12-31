package org.elixir_lang.psi.scope.call_definition_clause

import com.intellij.openapi.util.Key
import com.intellij.openapi.util.RecursionManager
import com.intellij.psi.PsiElement
import com.intellij.psi.ResolveState
import com.intellij.psi.SyntaxTraverser
import com.intellij.psi.util.CachedValue
import com.intellij.psi.util.CachedValueProvider
import com.intellij.psi.util.CachedValuesManager
import com.intellij.psi.util.PsiModificationTracker
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.util.concurrency.ThreadingAssertions
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.Module as ElixirModule
import org.elixir_lang.Module.indexName
import org.elixir_lang.annotator.Parameter
import org.elixir_lang.beam.psi.CallDefinition as BeamCallDefinition
import org.elixir_lang.beam.psi.Module as BeamModule
import org.elixir_lang.beam.psi.TypeDefinition as BeamTypeDefinition
import org.elixir_lang.code_insight.completion.callDefinitionClauseVisible
import org.elixir_lang.code_insight.completion.captured
import org.elixir_lang.declaration.Answer
import org.elixir_lang.declaration.Applicability
import org.elixir_lang.declaration.ArityKnowledge
import org.elixir_lang.declaration.Candidate
import org.elixir_lang.declaration.CandidateSource
import org.elixir_lang.declaration.CompletionPosition
import org.elixir_lang.declaration.Declaration
import org.elixir_lang.declaration.Declared
import org.elixir_lang.declaration.Form
import org.elixir_lang.declaration.Found
import org.elixir_lang.declaration.Head
import org.elixir_lang.declaration.ModuleTypes
import org.elixir_lang.declaration.QualifiedModule
import org.elixir_lang.declaration.Reach
import org.elixir_lang.declaration.TypeFound
import org.elixir_lang.declaration.Uncertain
import org.elixir_lang.declaration.Use
import org.elixir_lang.declaration.Visible
import org.elixir_lang.declaration.WrittenName
import org.elixir_lang.declaration.declaringModuleName
import org.elixir_lang.declaration.indexName
import org.elixir_lang.declaration.isBodyArgument
import org.elixir_lang.declaration.moduleCopy
import org.elixir_lang.declaration.placedIn
import org.elixir_lang.declaration.withOtherArities
import org.elixir_lang.errorreport.Logger
import org.elixir_lang.expander.LexicalAliases
import org.elixir_lang.language_level.ElixirLanguageLevelResolver
import org.elixir_lang.lowering.textStamp
import org.elixir_lang.model.psi.function.UseSymbols
import org.elixir_lang.model.psi.module.ModuleReference
import org.elixir_lang.model.psi.type.TypeBuiltins
import org.elixir_lang.psi.Alias
import org.elixir_lang.psi.Alias.aliasNameIntroducedBy
import org.elixir_lang.psi.Alias.aliasTargetName
import org.elixir_lang.psi.ArityInterval
import org.elixir_lang.psi.CallDefinitionClause
import org.elixir_lang.psi.Import
import org.elixir_lang.psi.QualifiableAlias
import org.elixir_lang.psi.QuoteMacro
import org.elixir_lang.psi.Unquote
import org.elixir_lang.psi.Use as UseCall
import org.elixir_lang.psi.Using
import org.elixir_lang.psi.__module__.enclosingQuoteOrModular
import org.elixir_lang.psi.call.Call
import org.elixir_lang.psi.call.SyntacticCall
import org.elixir_lang.psi.call.qualification.Qualified
import org.elixir_lang.psi.expanderAnswers
import org.elixir_lang.psi.impl.ElixirPsiImplUtil.ENTRANCE
import org.elixir_lang.psi.impl.ModuleName
import org.elixir_lang.psi.impl.call.CanonicallyNamedImpl
import org.elixir_lang.psi.impl.call.isRootedOnUnknownModule
import org.elixir_lang.psi.impl.call.qualification.qualifiedToModulars
import org.elixir_lang.psi.impl.functionNameAtomValue
import org.elixir_lang.psi.impl.maybeModularNameToModulars
import org.elixir_lang.psi.impl.qualifierModulars
import org.elixir_lang.psi.putAncestorUnquote
import org.elixir_lang.psi.putInitialVisitedElement
import org.elixir_lang.psi.putVisitedElement
import org.elixir_lang.psi.qualification.Unqualified
import org.elixir_lang.psi.scope.CallableTable
import org.elixir_lang.psi.scope.ReachedDeclaration
import org.elixir_lang.psi.scope.VisitedElementSetResolveResult
import org.elixir_lang.psi.scope.maxScope
import org.elixir_lang.psi.scope.module.MultiResolve as ModuleMultiResolve
import org.elixir_lang.psi.scope.type.MultiResolve as TypeMultiResolve
import org.elixir_lang.psi.stub.type.call.Stub
import org.elixir_lang.reference.Resolver
import org.elixir_lang.reference.module.UnaliasedName
import org.elixir_lang.reference.resolver.Callable
import org.elixir_lang.reference.resolver.Module as ModuleResolver
import org.elixir_lang.structure_view.element.Delegation
import org.elixir_lang.structure_view.element.Type as TypeElement
import org.jetbrains.annotations.TestOnly
import java.util.Collections
import java.util.IdentityHashMap
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * The candidates today's call walk finds, read before `Resolver.preferred` narrows them for `multiResolve`. The walk
 * itself is private to this file.
 */
object LegacyWalkSource : CandidateSource {
    @RequiresReadLock
    override fun candidates(use: Use, incompleteCode: Boolean): List<Found> {
        ThreadingAssertions.assertReadAccess()

        val remote = UseSymbols.remote(use)
        val found = when (use) {
            is Use.OfCall -> walk(use, incompleteCode).flatMap { found(it, use, remote) }
            // A `@spec` is read in its module's body, so it names what the module declares wherever it declares it.
            is Use.Specified ->
                walk(use.modular, use.name, use.arity, incompleteCode)
                    .flatMap { found(it, use, remote) }
                    .filter { it.candidate.reach == Reach.OWN }
            // A tag names what is reached from where it is, or from the module its alias names, imported or not.
            is Use.Tag ->
                (use.alias?.let { modulars(use.place, it) } ?: listOf(use.place))
                    .flatMap { entrance -> walk(entrance, use.name, use.arity, incompleteCode) }
                    .flatMap { found(it, use, remote) }
            // A link names what is reached from its entrance.
            is Use.Link ->
                use.entrance?.let { walk(it, use.name, use.arity, incompleteCode) }.orEmpty().flatMap { found(it, use, remote) }
            is Use.Remote ->
                use.module
                    .maybeModularNameToModulars(use.atom.containingFile, useCall = null, incompleteCode = false)
                    .flatMap { modular -> walk(modular, use.name, use.arity, incompleteCode) }
                    .flatMap { found(it, use, remote) }
        }

        return delegatedThrough(onePerHead(found))
    }

    /**
     * [candidates], which may not be all where [use]'s qualifier is rooted on a `__MODULE__` whose name can't be
     * known here ([Uncertain.MODULE]), or where the walk had no name to look for and met a head that an `unquote` names
     * ([Uncertain.UNPLACED]).
     */
    override fun answer(use: Use, incompleteCode: Boolean): Answer {
        val found = candidates(use, incompleteCode)
        // The walk finds nothing through such a qualifier or head, so only an empty answer needs the tests.
        val absence = when {
            found.isNotEmpty() -> null
            rootedOnUnknownModule(use) -> Uncertain.MODULE
            metHeadThatAnUnquoteNames(use, incompleteCode) -> Uncertain.UNPLACED
            else -> null
        }

        return Answer(found, absence)
    }

    /** Whether the walk for `Mod.unquote(f)(...)`, which has no name to look for, met a head that declares no name. */
    private fun metHeadThatAnUnquoteNames(use: Use, incompleteCode: Boolean): Boolean =
        use is Use.AnyName && walk(use, incompleteCode).any { it.reached.isEmpty() }

    /** Whether [use]'s qualifier may name a module the walk can't find: an alias's [module] is unknown, else it is rooted on one. */
    private fun rootedOnUnknownModule(use: Use): Boolean =
        when (val qualifier = ((use as? Use.OfCall)?.entrance as? Qualified)?.qualifier()) {
            is QualifiableAlias -> module(qualifier) == QualifiedModule.Unknown
            else -> qualifier?.isRootedOnUnknownModule() == true
        }

    /**
     * [found] with one find per written head: where routes reach the same head, as an `import` of a module inside it
     * and the module's own body do, the first admitted, else the first. A `use` puts the head in each copy of a module
     * that has it, and each copy keeps a find, as another definition may override it there. A delegation target stays for
     * pairing.
     */
    private fun onePerHead(found: List<Found>): List<Found> {
        if (found.size < 2) return found

        fun first(routes: List<Found>): Found = Resolver.preferValid(routes) { it.candidate.applicability.admitted }.first()

        // By identity: a `Found` is a data class, so routes equal by value would all match an `==` test.
        val kept = Collections.newSetFromMap(IdentityHashMap<Found, Boolean>())
        found.filterNot { it.candidate.reach.delegationTarget }.groupBy(::writtenHead).values.forEach { routes ->
            // Its copy is a walk up the PSI, which one route alone doesn't need.
            if (routes.size == 1) {
                kept += routes.single()
            } else {
                val module = first(routes).declaringModuleName()

                routes.filter { it.declaringModuleName() == module }.groupBy(Found::moduleCopy).values.mapTo(kept, ::first)
            }
        }

        return found.filter { it.candidate.reach.delegationTarget || it in kept }
    }

    /** The head [found] is a find of: its element and the declaration there. */
    private fun writtenHead(found: Found) = found.element to found.candidate.declaration

    /**
     * [found] with each delegation target's [Found.delegatedThrough]: the head of the delegation the use reached it
     * through, the first `defdelegate` in its `via`, as the walk found that delegation. Where a `use` puts it in several
     * copies of a module, it is the find the target's own `via` places.
     */
    private fun delegatedThrough(found: List<Found>): List<Found> {
        val heads = found.filterNot { it.candidate.reach.delegationTarget }.groupBy(Found::element, Found::head)

        return found.map { target ->
            if (target.candidate.reach.delegationTarget) {
                val delegations = target.via.firstOrNull { Delegation.`is`(it) }?.let(heads::get).orEmpty()

                target.copy(delegatedThrough = delegations.firstOrNull { it.placedBy in target.via } ?: delegations.firstOrNull())
            } else {
                target
            }
        }
    }

    private fun walk(modular: PsiElement, name: String, arity: ArityInterval, incompleteCode: Boolean): List<VisitedElementSetResolveResult> =
        resolveResults(name, arity, incompleteCode, modular, atom = true)

    private val WALK =
        Key<CachedValue<ConcurrentMap<ArityInterval, List<VisitedElementSetResolveResult>>>>("${LegacyWalkSource::class.java.name}.WALK")
    private val INCOMPLETE_CODE_WALK =
        Key<CachedValue<ConcurrentMap<ArityInterval, List<VisitedElementSetResolveResult>>>>("${LegacyWalkSource::class.java.name}.INCOMPLETE_CODE_WALK")
    private val ROUTERS_BY_HELPERS_ALIAS =
        Key<CachedValue<Map<String, List<String>>>>("${LegacyWalkSource::class.java.name}.ROUTERS_BY_HELPERS_ALIAS")
    private val OPAQUE_USE_CALLS = Key<CachedValue<Boolean>>("${LegacyWalkSource::class.java.name}.OPAQUE_USE_CALLS")
    private val walks = AtomicInteger()

    /** The calls whose walk is under way on this thread, for complete or incomplete code. */
    private val walking: ThreadLocal<MutableSet<Call>> = ThreadLocal.withInitial { mutableSetOf() }

    /** How many walks [walk] has run, rather than served from its cache. */
    @TestOnly
    fun walkCount(): Int = walks.get()

    /** With neither a name nor one arity the walk finds nothing in complete code. */
    private fun walk(use: Use.OfCall, incompleteCode: Boolean): List<VisitedElementSetResolveResult> =
        walk(use.entrance, use.arity, incompleteCode || use is Use.AnyName && use.arity.singleOrNull() == null)

    /** What the walk finds for [call] used at [arity], as a capture's name is used at the capture's arity. */
    @RequiresReadLock
    private fun walk(call: Call, arity: ArityInterval, incompleteCode: Boolean): List<VisitedElementSetResolveResult> {
        ThreadingAssertions.assertReadAccess()

        val walking = walking.get()
        val started = walking.add(call)

        if (!started) {
            // This call is already being resolved here, so a table built now would record it unresolved.
            CallableTable.abandonBuild()
        }

        try {
            val byArity = CachedValuesManager.getManager(call.project).getCachedValue(
                call,
                if (incompleteCode) INCOMPLETE_CODE_WALK else WALK,
                {
                    // The text as well: a non-physical file's edits do not move MODIFICATION_COUNT.
                    CachedValueProvider.Result.create(
                        ConcurrentHashMap(),
                        expanderAnswers(call),
                        textStamp(call.containingFile)
                    )
                },
                false
            )

            return byArity[arity] ?: run {
                walks.incrementAndGet()
                // The walk runs outside the cached value's provider, so its recursion guard does not see a walk that
                // recursion prevention cut short.
                val stamp = RecursionManager.markStack()
                val walked = resolveAll(call, arity, incompleteCode)

                if (stamp.mayCacheNow()) byArity.putIfAbsent(arity, walked) ?: walked else walked
            }
        } finally {
            if (started) {
                walking.remove(call)
            }
        }
    }

    /** A call the walk passes through on its way to a declaration. */
    private fun isPath(call: Call): Boolean =
        Delegation.`is`(call) || Import.`is`(call) || UseCall.`is`(call)

    private fun resolveAll(element: Call, resolvedPrimaryArity: ArityInterval, incompleteCode: Boolean) =
        /* DO NOT use `getName()` as it will return the NameIdentifier's text, which for `defmodule` is the Alias,
           not `defmodule` */
        element
            .functionName()
            ?.let { name -> resolve(element, name, resolvedPrimaryArity, incompleteCode) }
            ?: emptyList()

    private fun resolve(element: Call, name: String, resolvedPrimaryArity: ArityInterval, incompleteCode: Boolean) =
        resolveInScope(element, name, resolvedPrimaryArity, incompleteCode)

    private fun resolveInScope(
        element: Call,
        name: String,
        resolvedPrimaryArity: ArityInterval,
        incompleteCode: Boolean
    ): List<VisitedElementSetResolveResult> {
        return RecursionManager.doPreventingRecursion(element, true) {
            try {
                if (element is Qualified) {
                    resolveQualified(element, name, resolvedPrimaryArity, incompleteCode)
                } else {
                    resolveUnqualified(element, name, resolvedPrimaryArity, incompleteCode)
                }
            } catch (stackOverflowError: StackOverflowError) {
                Logger.error(
                    Callable::class.java,
                    "StackOverflowError when annotating Call",
                    element,
                    stackOverflowError
                )

                emptyList()
            }
        } ?: emptyList()
    }

    private fun resolveUnqualified(
        element: Call,
        name: String,
        resolvedPrimaryArity: ArityInterval,
        incompleteCode: Boolean
    ): List<VisitedElementSetResolveResult> {
        val atom = (Use.of(element) as? Use.Named)?.name

        return resolveResults(atom ?: name, resolvedPrimaryArity, incompleteCode, element, atom != null)
    }

    private fun resolveQualified(
        element: Qualified,
        name: String,
        arity: ArityInterval,
        incompleteCode: Boolean
    ): List<VisitedElementSetResolveResult> {
        val modulars = element.qualifiedToModulars()

        return if (modulars.isNotEmpty()) {
            val resolvableName = name.takeUnless { Unquote.isQualified(element, it) }
            val atom = resolvableName?.let { functionNameAtomValue(element) }

            modulars.flatMap { modular ->
                resolveResults(atom ?: resolvableName, arity, incompleteCode, modular, atom != null)
            }
        } else {
            emptyList()
        }
    }

    /**
     * What a walk up from [entrance] finds that declares [name], `null` being every name. A delegation starts a walk
     * again at its target's module through this function.
     */
    private fun resolveResults(
        name: String?,
        resolvedFinalArity: ArityInterval,
        incompleteCode: Boolean,
        entrance: PsiElement,
        atom: Boolean
    ): List<VisitedElementSetResolveResult> {
        val multiResolve = MultiResolve(
            name,
            resolvedFinalArity,
            incompleteCode,
            atom && name != null,
            LegacyWalkSource::resolveResults
        )

        val initial = ResolveState.initial().put(ENTRANCE, entrance)

        PsiTreeUtil.treeWalkUp(
            multiResolve,
            entrance,
            maxScope(entrance),
            // A walk enters a `quote` only where it hasn't visited it, so one from a `quote` reads its body, as one from a
            // module does.
            (if (entrance is Call && QuoteMacro.`is`(entrance)) initial else initial.putInitialVisitedElement(entrance))
                .putAncestorUnquote(entrance)
        )

        return multiResolve.resolveResults()
    }

    @RequiresReadLock
    override fun visible(position: CompletionPosition): List<Visible> {
        ThreadingAssertions.assertReadAccess()

        return when (position) {
            // Completion offers the walk's lookups only at an unqualified call; after a qualifier it offers that module's.
            is CompletionPosition.OfCall ->
                when (position.call) {
                    is Unqualified -> visibleByWalk(position.call, entranceCallDefinitionClause(position.call))
                    is Qualified -> visibleAfterQualifier(position)
                    else -> emptyList()
                }
            is CompletionPosition.At -> visibleByWalk(position.element, null)
            is CompletionPosition.Component ->
                position.alias?.let { callDefinitionClauseVisible(modulars(position.element, it), byArity = true) }
                    ?: visibleByWalk(position.element, null, maxScope(position.element))
            is CompletionPosition.AfterDot -> visibleAfterQualifier(position)
            is CompletionPosition.Capture, is CompletionPosition.Mfa -> visibleAfterModule(position)
            // The walk reads no behaviour.
            is CompletionPosition.DefinitionHead -> emptyList()
            is CompletionPosition.ListEntry ->
                if (position.module == null) {
                    visibleInOwnBody(position.element)
                } else {
                    val languageLevel = ElixirLanguageLevelResolver.languageLevelFor(position.element)

                    visibleAfterModule(position)
                        .filter { visible -> (visible.element as? BeamCallDefinition)?.let { Import.imports(it, languageLevel) } != false }
                }
        }
    }

    /** The modules [alias], as a tag at [place] writes it, names. */
    @RequiresReadLock
    private fun modulars(place: PsiElement, alias: String): List<PsiElement> =
        ModuleReference.declared(place, ModuleReference.writtenName(alias))

    @RequiresReadLock
    override fun writtenNames(call: Call): List<WrittenName> = emptyList()

    /**
     * [module] for [call]'s qualifier where that is an alias. Held where the walk finds the module a qualifier that is
     * not an alias names, else unknown, as the walk can't say which module it is.
     */
    @RequiresReadLock
    override fun qualifiedModule(call: Qualified): QualifiedModule {
        ThreadingAssertions.assertReadAccess()

        return when (val qualifier = call.qualifier()) {
            is QualifiableAlias -> module(qualifier)
            else -> held(call.qualifiedToModulars()) ?: QualifiedModule.Unknown
        }
    }

    /**
     * Held where the walk finds the module [alias] names. Unknown where the module may be held all the same: [alias] is
     * rooted on a `__MODULE__` whose name can't be known here, names the `Helpers` of a router the walk finds, which
     * Phoenix generates at compile time, or the file the walk stops at ([maxScope]) has a `use` whose injected aliases
     * the walk can't trace. Else absent.
     */
    @RequiresReadLock
    override fun module(alias: QualifiableAlias): QualifiedModule {
        ThreadingAssertions.assertReadAccess()

        held(alias.maybeModularNameToModulars(alias.containingFile))?.let { return it }
        val scope = maxScope(alias)

        return if (
            alias.isRootedOnUnknownModule() ||
            hasOpaqueUseCalls(scope) ||
            isResolvablePhoenixRouterHelpers(alias, scope)
        ) {
            QualifiedModule.Unknown
        } else {
            QualifiedModule.Absent(if (scope == alias.containingFile && !alias.isBodyArgument()) moduleNamed(alias) else null)
        }
    }

    /**
     * The module [LexicalAliases] reads [alias] as; `null` where it doesn't know every form before [alias] and the walk
     * reads the head through another alias, as one that a `use` injects. The walk's alias is read the same way, each in
     * [read] once.
     */
    @RequiresReadLock
    private fun moduleNamed(alias: QualifiableAlias, read: MutableSet<PsiElement> = HashSet()): String? {
        val named = LexicalAliases.named(alias) ?: return null
        if (named.known) return named.module

        val name = ModuleResolver.writtenName(alias).name
        val head = name.substringBefore('.')
        val walked = ModuleMultiResolve.inScope(head, incompleteCode = false, alias, resolves = false)
        if (!walked.aliased) return named.module

        val aliased = when (val target = walked.aliasTarget) {
            is QualifiableAlias -> target.takeIf(read::add)?.let { moduleNamed(it, read) }?.let(::indexName)
            else -> walked.aliasHead
        } ?: return null

        return named.module.takeIf { indexName(it) == aliased + name.removePrefix(head) }
    }

    /** The modulars the walk found the module at. */
    @RequiresReadLock
    override fun modulars(held: QualifiedModule.Held): Set<PsiElement> =
        requireNotNull(held as? WalkHeld) { "$held is not the walk's" }.modulars

    /**
     * The types the type walk finds from each of [held]'s modulars, which goes on into the modules around a source one. One
     * a `quote` writes, which no module is around, is the modular's that injects it.
     */
    @RequiresReadLock
    override fun types(held: QualifiedModule.Held, name: String, arity: ArityInterval): ModuleTypes = types(modulars(held), name, arity)

    @RequiresReadLock
    override fun typesOf(link: Use.Link): ModuleTypes = types(setOfNotNull(link.entrance), link.name, link.arity)

    private fun types(modulars: Set<PsiElement>, name: String, arity: ArityInterval): ModuleTypes {
        ThreadingAssertions.assertReadAccess()

        val found = modulars.flatMap { modular -> typesFrom(modular, name, arity) { modular } }

        return if (modulars.any { it is BeamModule && !it.typesRead() }) ModuleTypes.Partial(found) else ModuleTypes.Known(found)
    }

    /**
     * The types the type walk finds from [at], which goes on into the modules around [at]'s, and `:erlang`'s of a built-in
     * type at an arity the walk doesn't find. The walk takes `t(unquote_splicing(args))` for `t/0`, whose arity only
     * running it gives.
     */
    @RequiresReadLock
    override fun localTypes(at: PsiElement, name: String, arity: ArityInterval): ModuleTypes {
        ThreadingAssertions.assertReadAccess()

        val inScope = typesFrom(at, name, arity) { UseSymbols.linkModule(at) }
        val settled = arity.singleOrNull() != null && inScope.isNotEmpty()
        val builtin = if (settled || !TypeBuiltins.isBuiltin(name, arity)) null else builtinTypes(at, name, arity)
        val candidates = inScope.withOtherArities(builtin.orEmpty())
        val found = candidates.filter { type -> type.element.let { it !is Call || !TypeElement.`is`(it) || TypeElement.nameArity(it) != null } }

        return if (found.size < candidates.size || builtin?.isEmpty() == true) ModuleTypes.Partial(found) else ModuleTypes.Known(found)
    }

    private fun builtinTypes(at: PsiElement, name: String, arity: ArityInterval): List<TypeFound> =
        ModuleResolver.resolvePreferred(at, indexName("erlang"), incompleteCode = false, inScope = false)
            .flatMap { erlang -> typesFrom(erlang.element, name, arity) { erlang.element } }

    /** The types the type walk finds from [entrance], which is code in [module]. */
    private fun typesFrom(entrance: PsiElement, name: String, arity: ArityInterval, module: () -> PsiElement?): List<TypeFound> =
        TypeMultiResolve.arityByDeclaring(name, arity, entrance)
            .map { (type, declared) -> TypeFound(definingModule(type, module)?.let(ElixirModule::atom), name, declared, type) }

    /** The name of the module that defines [type], which the type walk found from code in [modular]. */
    private fun definingModule(type: PsiElement, modular: () -> PsiElement?): String? =
        when {
            type is BeamTypeDefinition -> indexName(type.parent)
            type !is Call -> null
            TypeElement.`is`(type) ->
                CallDefinitionClause.enclosingModularMacroCall(type)?.let(CanonicallyNamedImpl::identityOrName)
                    ?: (modular() as? Call)?.let(CanonicallyNamedImpl::identityOrName)
            else -> CanonicallyNamedImpl.identityOrName(type)
        }

    /** Held where the walk found [modulars]; `null` where it found none. */
    private fun held(modulars: Set<PsiElement>): QualifiedModule.Held? = modulars.takeIf { it.isNotEmpty() }?.let(::WalkHeld)

    /** The walk reads aliases from the PSI, so no stop leaves it reading a stale env. */
    private class WalkHeld(val modulars: Set<PsiElement>) : QualifiedModule.Held() {
        override val uncertain: Uncertain? get() = null
    }

    /**
     * Whether [qualifier] names `*.Router.Helpers` of a router that resolves, as written or through an `alias` in [scope],
     * its [maxScope].
     */
    private fun isResolvablePhoenixRouterHelpers(qualifier: QualifiableAlias, scope: PsiElement): Boolean {
        fun resolves(router: String) =
            ModuleReference.declarations(qualifier, ModuleName(router, absolute = false)).any { it.isValidResult }

        val unaliasedName = UnaliasedName.unaliasedName(qualifier) ?: qualifier.fullyQualifiedName()
        routerOf(unaliasedName)?.let { return resolves(it) }

        return qualifier.name?.let { routersByHelpersAlias(scope)[it] }?.any(::resolves) == true
    }

    /** The router of each `alias` of a `*.Router.Helpers` in [scope], a [maxScope], by the name the `alias` introduces. */
    private fun routersByHelpersAlias(scope: PsiElement): Map<String, List<String>> =
        CachedValuesManager.getCachedValue(scope, ROUTERS_BY_HELPERS_ALIAS) {
            val routers = SyntaxTraverser.psiTraverser(scope)
                .filter(Call::class.java)
                .filter { Alias.`is`(it) }
                .mapNotNull { aliasCall ->
                    val router = aliasTargetName(aliasCall)?.let(::routerOf) ?: return@mapNotNull null
                    val aliasedName = aliasNameIntroducedBy(aliasCall) ?: return@mapNotNull null
                    aliasedName to router
                }
                .groupBy({ it.first }, { it.second })

            CachedValueProvider.Result.create(routers, PsiModificationTracker.MODIFICATION_COUNT, scope)
        }

    /** The router whose `Helpers` [module] names, as `A.Router` for `A.Router.Helpers`; `null` for any other name. */
    private fun routerOf(module: String): String? =
        module.takeIf { it.endsWith(".Router.Helpers") }?.removeSuffix(".Helpers")

    /**
     * Whether [scope], a [maxScope], has a `use` whose target module can't be resolved or has no `__using__/1` the walk
     * can trace: what it injects is invisible to the walk.
     */
    private fun hasOpaqueUseCalls(scope: PsiElement): Boolean =
        CachedValuesManager.getCachedValue(scope, OPAQUE_USE_CALLS) {
            val opaque = SyntaxTraverser.psiTraverser(scope)
                .filter(Call::class.java)
                .filter { UseCall.`is`(it) }
                .any { useCall ->
                    val modulars = Alias.modularsNamedBy(useCall)
                    modulars.isEmpty() || modulars.any { modular -> Using.definersReadFor(useCall, modular).none() }
                }

            CachedValueProvider.Result.create(opaque, PsiModificationTracker.MODIFICATION_COUNT, scope)
        }

    /** The form [call]'s shape writes, where resolving the call confirms a form whose macro is known only by resolving it. */
    @RequiresReadLock
    override fun declaredForm(call: Call): Form? = DeclaringForm.declaredBy(call)

    /**
     * What the walk up to [boundary] finds visible at [position], whose own clause, if it is a call, is
     * [entranceCallDefinitionClause].
     */
    private fun visibleByWalk(
        position: PsiElement,
        entranceCallDefinitionClause: Call?,
        boundary: PsiElement = position.containingFile,
    ): List<Visible> {
        val variants = Variants()
        val resolveState = ResolveState
            .initial()
            .put(ENTRANCE, position)
            .put(Variants.ENTRANCE_CALL_DEFINITION_CLAUSE, entranceCallDefinitionClause)
            .putInitialVisitedElement(position)

        if (entranceCallDefinitionClause != null) {
            resolveState.putVisitedElement(entranceCallDefinitionClause)
        }

        PsiTreeUtil.treeWalkUp(variants, position, boundary, resolveState)

        return variants.visible()
    }

    private fun entranceCallDefinitionClause(entrance: Call): Call? {
        val parameter = Parameter.putParameterized(Parameter(entrance))

        return if (parameter.isCallDefinitionClauseName) {
            parameter.parameterized as Call?
        } else {
            null
        }
    }

    private fun visibleAfterQualifier(position: CompletionPosition): List<Visible> =
        position.module?.qualifierModulars()?.let { callDefinitionClauseVisible(it, captured(position.element)) }.orEmpty()

    /** The modulars [position]'s module names while being typed. */
    private fun visibleAfterModule(position: CompletionPosition): List<Visible> =
        position.module
            ?.maybeModularNameToModulars(maxScope = position.element.containingFile, useCall = null, incompleteCode = true)
            ?.let { callDefinitionClauseVisible(it, position is CompletionPosition.ListEntry || captured(position.element)) }
            .orEmpty()

    /** Every definition the innermost module or `quote` around [element] writes, at each arity. */
    private fun visibleInOwnBody(element: PsiElement): List<Visible> =
        enclosingQuoteOrModular(element)
            ?.let { callDefinitionClauseVisible(listOf(it), byArity = true, withPrivate = true) }
            .orEmpty()

    /** [result]'s declarations as [use] finds them, from outside their module where [remote]. */
    private fun found(result: VisitedElementSetResolveResult, use: Use, remote: Boolean): List<Found> =
        result.reached.mapNotNull { reached ->
            val reach = reached.reach ?: return@mapNotNull null

            applicability(reached, use, remote || !reach.calledByTheUse)?.let { applicability ->
                val via = paths(reached.visitedElementSet) + reached.via
                val placedBy = placedBy(reached.declaration, reach, result.element) { via }

                Found(
                    Candidate(reached.declaration, reach, applicability),
                    result.element,
                    via,
                    head(reached.declaration, result.element, placedBy),
                    delegatedThrough = null,
                )
            }
        }

    /** The calls the walk passed through on its way to a declaration, of those it [visited], in the order it passed them. */
    internal fun paths(visited: Set<PsiElement>): List<Call> = visited.filterIsInstance<Call>().filter(::isPath)

    /** The head [declaration], declared at [element], is found under, where [placedBy] places it in its module. */
    @RequiresReadLock
    internal fun head(declaration: Declaration, element: PsiElement, placedBy: Call?): Head =
        Head(
            DeclaringForm.written(element, declaration),
            declaringModule(declaration, element, placedBy),
            placedBy,
            declaration.name,
            declaration.arity,
        )

    /**
     * The call that places [declaration] in the module that declares it: for a source one its own [element], or, for
     * what a `use` injects, the first call [via] crossed, the `use`; none for a compiled one. [via] is read only for that.
     */
    internal fun placedBy(declaration: Declaration, reach: Reach, element: PsiElement, via: () -> List<Call>): Call? =
        when (declaration.declared) {
            is Declared.Compiled -> null
            is Declared.Source -> (if (reach == Reach.USE) via().firstOrNull() else null) ?: element as? Call
        }

    /**
     * The name of the module that declares [declaration], declared at [element]: a compiled one's own, and for a
     * source one the module [placedIn] finds for the call [placedBy] that places it, none where that is no module, as a
     * `quote` is not.
     */
    private fun declaringModule(declaration: Declaration, element: PsiElement, placedBy: Call?): String? =
        when (declaration.declared) {
            is Declared.Compiled -> (element.parent as? BeamModule)?.let(::indexName)
            is Declared.Source ->
                placedIn(placedBy, element)
                    ?.takeIf { Stub.isModular(it) }
                    ?.let { SyntacticCall.of(it).canonicalName() }
        }

    /** How [reached] applies at [use], which reaches it from outside its module where [remote]. */
    private fun applicability(reached: ReachedDeclaration, use: Use, remote: Boolean): Applicability? =
        when (use) {
            is Use.AnyName ->
                Applicability.ofAnyName(
                    reached.declaration, reached.searchedAtom, reached.admitted, use.arity, reached.via.map(::headArity)
                )
            is Use.Named -> named(reached, use.arity, remote)
            is Use.Specified -> named(reached, use.arity, remote)
            is Use.Tag -> named(reached, use.arity, remote)
            is Use.Link -> named(reached, use.arity, remote)
            is Use.Remote -> named(reached, use.arity, remote)
        }

    private fun named(reached: ReachedDeclaration, arity: ArityInterval, remote: Boolean): Applicability? =
        if (reached.headNamed) {
            reached.searchedAtom?.let {
                val named = reached.declaration.name == it && reached.admitted

                Applicability.of(reached.declaration, it, named, arity, reached.via.map(::headArity), remote)
            }
        } else {
            null
        }

    /** The arity [delegation]'s head declares. */
    private fun headArity(delegation: Call): ArityKnowledge =
        Delegation.declaration(delegation, ResolveState.initial())?.arity ?: ArityKnowledge.Unknown
}
