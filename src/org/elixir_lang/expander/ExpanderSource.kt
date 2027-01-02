package org.elixir_lang.expander

import com.ericsson.otp.erlang.OtpErlangObject
import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.project.DumbService
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Key
import com.intellij.openapi.util.TextRange
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.PsiCompiledElement
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiManager
import com.intellij.psi.ResolveState
import com.intellij.psi.StubBasedPsiElement
import com.intellij.psi.SyntaxTraverser
import com.intellij.psi.search.GlobalSearchScope
import com.intellij.psi.stubs.StubIndex
import com.intellij.psi.util.CachedValue
import com.intellij.psi.util.CachedValueProvider
import com.intellij.psi.util.CachedValuesManager
import com.intellij.psi.util.PsiModificationTracker
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.util.Processor
import com.intellij.util.concurrency.ThreadingAssertions
import com.intellij.util.concurrency.annotations.RequiresBackgroundThread
import com.intellij.util.concurrency.annotations.RequiresReadLock
import com.intellij.util.system.OS
import org.elixir_lang.beam.psi.CallDefinition
import org.elixir_lang.code_insight.Beside
import org.elixir_lang.code_insight.completion.captured
import org.elixir_lang.code_insight.completion.inOriginalFile
import org.elixir_lang.code_insight.completion.startsWithTyped
import org.elixir_lang.code_insight.eachNameOnce
import org.elixir_lang.declaration.Answer
import org.elixir_lang.declaration.Applicability
import org.elixir_lang.declaration.ArityKnowledge
import org.elixir_lang.declaration.Behaviour
import org.elixir_lang.declaration.Candidate
import org.elixir_lang.declaration.CandidateSource
import org.elixir_lang.declaration.CompiledOrigin
import org.elixir_lang.declaration.CompletionPosition
import org.elixir_lang.declaration.ComponentAttributes
import org.elixir_lang.declaration.Declaration
import org.elixir_lang.declaration.Declared
import org.elixir_lang.declaration.DefinedStruct
import org.elixir_lang.declaration.Definer
import org.elixir_lang.declaration.ExUnitPart
import org.elixir_lang.declaration.Form
import org.elixir_lang.declaration.QualifiedExports
import org.elixir_lang.declaration.QualifiedModule
import org.elixir_lang.declaration.Found
import org.elixir_lang.declaration.Head
import org.elixir_lang.declaration.IndexOnly
import org.elixir_lang.declaration.Location
import org.elixir_lang.declaration.ModuleTypes
import org.elixir_lang.declaration.Reach
import org.elixir_lang.declaration.RecordedDoc
import org.elixir_lang.declaration.RouteArgument
import org.elixir_lang.declaration.SameFunction
import org.elixir_lang.declaration.StoredHead
import org.elixir_lang.declaration.StructField
import org.elixir_lang.declaration.TypeFound
import org.elixir_lang.declaration.Uncertain
import org.elixir_lang.declaration.Use
import org.elixir_lang.declaration.Visible
import org.elixir_lang.declaration.WrittenName
import org.elixir_lang.declaration.importedArities
import org.elixir_lang.declaration.admits
import org.elixir_lang.declaration.atWritten
import org.elixir_lang.declaration.atHeldArities
import org.elixir_lang.declaration.heldArities
import org.elixir_lang.declaration.writesEntry
import org.elixir_lang.declaration.writtenBy
import org.elixir_lang.declaration.implementationsNamed
import org.elixir_lang.declaration.indexName
import org.elixir_lang.declaration.canHaveRunMarker
import org.elixir_lang.declaration.modularPlacedIn
import org.elixir_lang.declaration.passed
import org.elixir_lang.declaration.startLine
import org.elixir_lang.declaration.testModule
import org.elixir_lang.declaration.InvalidImport
import org.elixir_lang.declaration.NamedFunction
import org.elixir_lang.declaration.isBodyArgument
import org.elixir_lang.declaration.routedModules
import org.elixir_lang.declaration.withOtherArities
import org.elixir_lang.expander.interpreter.oneKnownTerm
import org.elixir_lang.Module
import org.elixir_lang.NameArity
import org.elixir_lang.language_level.ElixirLanguageLevel
import org.elixir_lang.language_level.ElixirLanguageLevelResolver
import org.elixir_lang.lowering.ElementLowering
import org.elixir_lang.lowering.ElixirAst
import org.elixir_lang.lowering.Lowering
import org.elixir_lang.mix.TestFinder
import org.elixir_lang.model.psi.config.KeyAtom
import org.elixir_lang.model.psi.config.Keys
import org.elixir_lang.model.psi.callback.BehaviourCallbacks
import org.elixir_lang.model.psi.callback.CallbackImplementation
import org.elixir_lang.model.psi.function.UseSymbols
import org.elixir_lang.model.psi.module.ModuleReference
import org.elixir_lang.model.psi.type.TypeBuiltins
import org.elixir_lang.psi.Alias
import org.elixir_lang.psi.ArityInterval
import org.elixir_lang.psi.AtOperation
import org.elixir_lang.psi.CallDefinitionClause
import org.elixir_lang.psi.ElixirAnonymousFunction
import org.elixir_lang.psi.ElixirAtom
import org.elixir_lang.psi.ElixirDoBlock
import org.elixir_lang.psi.ElixirFile
import org.elixir_lang.psi.Implementation
import org.elixir_lang.psi.Import
import org.elixir_lang.psi.Import.Term
import org.elixir_lang.psi.NamedElement
import org.elixir_lang.psi.QualifiableAlias
import org.elixir_lang.psi.QuoteMacro
import org.elixir_lang.psi.Unquote
import org.elixir_lang.psi.Protocol
import org.elixir_lang.psi.UnqualifiedNoArgumentsCall
import org.elixir_lang.psi.__MODULE__
import org.elixir_lang.psi.__module__.CompiledBy
import org.elixir_lang.psi.__module__.compiledBy
import org.elixir_lang.psi.__module__.currentModularAt
import org.elixir_lang.psi.__module__.enclosingQuote
import org.elixir_lang.psi.__module__.enclosingQuoteOrModular
import org.elixir_lang.psi.__module__.outermostQuote
import org.elixir_lang.psi.arityInterval
import org.elixir_lang.psi.call.Call
import org.elixir_lang.psi.call.StubBased
import org.elixir_lang.psi.call.SyntacticCall
import org.elixir_lang.psi.call.name.Function
import org.elixir_lang.psi.call.qualification.Qualified
import org.elixir_lang.psi.definition
import org.elixir_lang.psi.impl.ModuleName
import org.elixir_lang.psi.isCalled
import org.elixir_lang.psi.impl.MultipleAliasesMember
import org.elixir_lang.psi.impl.call.CallImpl
import org.elixir_lang.psi.impl.indexName
import org.elixir_lang.psi.impl.multipleAliasesMember
import org.elixir_lang.psi.impl.nameQualifier
import org.elixir_lang.psi.impl.quotedAtomValue
import org.elixir_lang.psi.impl.call.CanonicallyNamedImpl
import org.elixir_lang.psi.impl.call.moduleRoot
import org.elixir_lang.psi.impl.call.rootward
import org.elixir_lang.psi.impl.stripAccessExpressionAndParentheses
import org.elixir_lang.psi.operation.In
import org.elixir_lang.psi.operation.Operation
import org.elixir_lang.psi.scope.variable.BindingPattern
import org.elixir_lang.psi.scope.call_definition_clause.DeclaringForm
import org.elixir_lang.psi.scope.call_definition_clause.Declarations
import org.elixir_lang.psi.stub.call.Stubbic
import org.elixir_lang.psi.stub.index.AllName
import org.elixir_lang.psi.stub.index.ImplementedProtocolName
import org.elixir_lang.psi.stub.index.NO_SETTLED_PROTOCOL
import org.elixir_lang.psi.stub.index.SETTLED_PROTOCOL_NAME
import org.elixir_lang.psi.stub.type.Named
import org.elixir_lang.psi.stub.type.call.Stub
import org.elixir_lang.reference.resolver.effectiveVirtualFile
import org.elixir_lang.reference.resolver.narrowedScope
import org.elixir_lang.structure_view.element.CallDefinitionHead
import org.elixir_lang.structure_view.element.Delegation
import org.elixir_lang.structure_view.element.Type as TypeElement
import org.jetbrains.annotations.TestOnly
import java.util.EnumMap
import java.util.concurrent.ConcurrentHashMap
import org.elixir_lang.beam.psi.Module as BeamModule
import org.elixir_lang.beam.psi.TypeDefinition as BeamTypeDefinition
import org.elixir_lang.reference.resolver.Module as ModuleResolver

private const val ECTO_QUERY = "Elixir.Ecto.Query"
private const val ECTO_API = "Elixir.Ecto.Query.API"
private const val ECTO_WINDOW_API = "Elixir.Ecto.Query.WindowAPI"

/**
 * Candidates from the expansion: the env each use was expanded in, the definition table of the module it is in, and
 * each module's copy as Elixir loads it. Two values answer: the computing value, [ExpanderSource] itself, and
 * [Navigation]. Neither holds state of its own; both read and fill [ProjectModules]' holder.
 */
internal sealed class ExpanderSource private constructor(private val reads: Reads) : CandidateSource {
    @RequiresReadLock
    override fun candidates(use: Use, incompleteCode: Boolean): List<Found> = answer(use, incompleteCode).found

    /** The absence is the first gap the lookups met: the use's env mark, then each lookup's, in the order met. */
    @RequiresReadLock
    override fun answer(use: Use, incompleteCode: Boolean): Answer {
        ThreadingAssertions.assertReadAccess()

        val readAt = readAt(use)

        return when (use) {
            is Use.OfCall -> answerAt(use, readAt, withoutInputs = { indexFound(use) }) { at -> called(at, use) }
            is Use.Specified -> answerAt(use, readAt, withoutInputs = { indexFound(use) }) { at -> specified(at, use) }
            is Use.Remote ->
                answerAt(use, readAt, withoutInputs = { indexFound(use) }) { at ->
                    if (isOpenQuoted(at, use.module)) {
                        inModuleWhereQuoted(at, use.module, Reached::defined, Reached::usedName, Reached::marked) { injector, module ->
                            inModule(injector, module, use.name, use.arity, imports = false, emptySet())
                        }.orEmpty()
                    } else {
                        qualified(at, use.module, use.name, use.arity, use = null)
                    }
                }
            is Use.Link ->
                answerAt(use, readAt, readsEnv = false, withoutInputs = { indexFound(use, readAt) }) { at -> linked(at, use) }
            is Use.Tag -> answerAt(use, readAt, withoutInputs = { indexFound(use) }) { at -> tagged(at, use) }
        }
    }

    /** Where [use] is read: where it is written, but a link in the module [Reads.linkedFrom] gives, where it gives one. */
    private fun readAt(use: Use): PsiElement =
        when (use) {
            is Use.OfCall -> use.entrance
            is Use.Specified -> use.head
            is Use.Remote -> use.atom
            is Use.Link -> reads.linkedFrom(use) ?: sourceAt(use.context)
            is Use.Tag -> use.place
        }

    /** Where code or docs at [element] are written: in a `.beam`, its decompiled source. */
    private fun sourceAt(element: PsiElement): PsiElement = (element as? PsiCompiledElement)?.mirror ?: element

    /**
     * [use]'s answer: what [reach] reaches where [element] is, its file expanded with its SDK's inputs; marked by the env
     * there only where the use [readsEnv].
     */
    private fun answerAt(
        use: Use,
        element: PsiElement,
        readsEnv: Boolean = true,
        withoutInputs: () -> List<Found>,
        reach: (At) -> List<Reached>,
    ): Answer {
        val basis = when (use) {
            is Use.Remote -> basis(element, use.module)
            is Use.Tag -> basis(element, name = null, inTag = use.alias != null)
            is Use.OfCall, is Use.Specified, is Use.Link -> basis(element, element)
        }

        return basis?.let { answerAt(use, element, it, readsEnv, reach) } ?: Answer(withoutInputs(), Uncertain.NO_EXPANSION)
    }

    /**
     * [use]'s answer: what [reach] reaches where [element] is, read on [basis]; marked by the env there only where the use
     * [readsEnv].
     */
    private fun answerAt(
        use: Use,
        element: PsiElement,
        basis: Basis,
        readsEnv: Boolean = true,
        reach: (At) -> List<Reached>,
    ): Answer {
        val at = at(element, basis, readsEnv) ?: return Answer(emptyList(), Uncertain.NO_EXPANSION)
        val found = reach(at).mapNotNull { found(it, use, at.uncertain) }

        return Answer(found, at.gaps.firstOrNull())
    }

    /**
     * What the module a `@spec` is in holds of the name it specifies, not what its delegations reach, with the index's
     * ([withIndexed]); where a `quote` returns it, the union's ([unionWhereQuoted]).
     */
    private fun specified(at: At, use: Use.Specified): List<Reached> {
        if (isQuoted(at, use.head)) return unionWhereQuoted(at, use.head, use.name, use.arity)
        val remote = UseSymbols.remote(use)
        val found = ownDefined(at, use.name).map { heldOnly(it, use.name, use.arity, remote) }
        val module = at.env.module ?: return found

        return withIndexed(at, module, found, use.name, use.arity, remote)
    }

    /**
     * What a link reaches: as a remote call of the module it names; in the module it is written in, as a local call
     * there, with what that imports; each with the index's definitions as a qualified call gets them ([withIndexed]).
     * Beside them, the module's callbacks of the name, which only a link names.
     */
    private fun linked(at: At, use: Use.Link): List<Reached> {
        val remote = UseSymbols.remote(use)
        val located = modules(use, at).associateWith(at::locate)
        val read = located.flatMap { (module, located) ->
            val found = inModule(at, module, use.name, use.arity, imports = !remote, emptySet(), remote, located)

            withIndexed(at, module, found, use.name, use.arity, remote, located = located, ownModule = { !remote }, everyClause = true) +
                linkedCallbacks(at, located, module, use.name, found.map(Reached::defined)).map { heldOnly(it, use.name, use.arity, remote) }
        }
        // A last complete run answers for a body this run never entered.
        if (located.values.any { (it as? ProjectModules.Located.Source)?.lastComplete == true }) return read

        return read + unfinishedBody(at, use, remote)
    }

    /**
     * The [callbacks] of [name] that a `@callback` declares, with an [Uncertain.MODULE] gap for one only a `.beam` lists,
     * unless one of [found], what the link names beside them, is written for it, as a protocol's `def` is.
     */
    private fun linkedCallbacks(at: At, located: ProjectModules.Located, module: String, name: String, found: List<Defined>): List<Defined> {
        val (listed, written) = callbacks(at, located, module, name).partition { it.declaration.declared is Declared.Compiled }
        val inSource = found.map(Defined::declaration).filter { it.declared is Declared.Source }
        val placed = listed.map(Defined::declaration).all { callback ->
            val entry = callback.identity()

            entry != null && inSource.any { it.writesEntry(entry, callback.capabilities.compileTime, public = true) }
        }
        if (!placed) at.gap(Uncertain.MODULE)

        return written
    }

    /**
     * What the body of the modular [use] links from writes of the name ([bodyDefined]) where the expansion never ran that
     * body: where the run ended at the modular, as at a `defimpl` of a protocol that isn't available; for a `quote`'s
     * modular, where no module expands it or a run ended where one injected it. A body the expansion entered is read
     * through its module ([withIndexed]). None for a modular in a `.beam`.
     */
    private fun unfinishedBody(at: At, use: Use.Link, remote: Boolean): List<Reached> {
        val modular = (use.entrance as? Call)?.takeIf { it.containingFile == at.file } ?: return emptyList()
        val unrun =
            if (enclosingQuote(modular) != null) {
                val placed = placements(at, modular.textRange)

                placesNothing(at, quoted = true, placed) || placed.any { endedBefore(it.injector, it.entry.injectedAt) }
            } else {
                endedBefore(at, modular.textRange)
            }
        if (!unrun) return emptyList()

        return bodyDefined(modular) { it == use.name }.map { reached(it, Reach.INDEXED, emptyList(), use.name, use.arity, remote) }
    }

    /**
     * Whether [at]'s file's run ended where Elixir raises at the node written at [range], with no module compiled
     * from it: the modular there raised before its body ran.
     */
    private fun endedBefore(at: At, range: TextRange): Boolean =
        at.expansion.endsRun &&
            (at.expansion.top as? Expansion.Stop)?.takeIf { it.raised }?.at?.meta?.origin == range &&
            ProjectModules.results(at.expansion).none { it.origin == range }

    /**
     * The `@callback`s and `@macrocallback`s of [name], or of every name where it is `null`, in [module], [located], in
     * each copy where it has several ([eachLocated]).
     */
    private fun callbacks(at: At, located: ProjectModules.Located, module: String, name: String?): List<Defined> =
        eachLocated(at, located, module, { source -> callbacks(at, source, name) }) { compiled ->
            callbacks(at, compiled, module, name)
        }

    /**
     * The callbacks [BehaviourCallbacks] gives of [name], or of every name where it is `null`, for [module], which
     * [located]'s `.beam` holds; an [Uncertain.MODULE] gap where they aren't known.
     */
    private fun callbacks(at: At, located: ProjectModules.Located.Compiled, module: String, name: String?): List<Defined> {
        val indexName = Module.indexName(module)

        return BehaviourCallbacks.of(located, module, name) { compiledModule(at, located, module) }
            ?.map { Defined(it.declaration, it.element, it.element, indexName, null) }
            ?: at.gap(Uncertain.MODULE)
    }

    /**
     * The `@callback`s and `@macrocallback`s of [name], or of every name where it is `null`, in [located]'s bag when its
     * body ends. Each is declared at the `@callback` written in the module's own body, or for one a macro's output
     * injected, where the macro writes it, else at the call of the macro.
     */
    private fun callbacks(at: At, located: ProjectModules.Located.Source, name: String?): List<Defined> {
        val result = located.result ?: return at.gap(Uncertain.MODULE)
        val attributes = result.attributes
        val heads = (attributes.callbacks ?: return at.gap(Uncertain.MODULE)).map { it to Definer.DEF } +
            (attributes.macrocallbacks ?: return at.gap(Uncertain.MODULE)).map { it to Definer.DEFMACRO }

        val defined = heads.filter { (head, _) -> name == null || head.nameArity.name == name }.mapNotNull { (head, definer) ->
            val sought = sought(head, QuotedHead.Kind.of(definer.capabilities.compileTime, callback = true), result.module)
            val placement = placement(at.reads, located.file, head.at, head.injected, sought) ?: return@mapNotNull unplaced(at)
            val call = placement.call
            val declared = Declared.Source(Form.CALLBACK, CallDefinitionClause.sourceOrigin(call))
            val declaration = Declaration(head.nameArity.name, ArityKnowledge.Exact(head.nameArity.arity), definer.capabilities, declared)

            placement.defined(declaration, call.takeIf { placement.form == Form.CALLBACK }, Module.indexName(result.module))
        }

        return asItEnded(at, located, defined, fromItself = false)
    }

    /** The modules, as atoms, [use] links to: the one it names, else those its entrance is. */
    private fun modules(use: Use.Link, at: At?): List<String> = modules(use.entrance, use.module, at)

    /**
     * The modules, as atoms, [entrance] is asked about as: the one [named], an index name; else those that [at] knows
     * inject it, where a `quote` in its file writes it; else a source module's names, or a `.beam`'s.
     */
    private fun modules(entrance: PsiElement?, named: String?, at: At?): List<String> {
        named?.let(Module::atom)?.let { return listOf(it) }

        return when (entrance) {
            is Call -> at?.let { injectedAs(it, entrance) }.orEmpty().ifEmpty { indexNames(entrance).mapNotNull(Module::atom) }
            is BeamModule -> listOfNotNull(indexName(entrance)?.let(Module::atom))
            else -> emptyList()
        }
    }

    /** The modules, as atoms, [modular], which a `quote` in [at]'s file writes, defines where that is injected. */
    private fun injectedAs(at: At, modular: Call): List<String> {
        if (modular.containingFile != at.file || enclosingQuote(modular) == null) return emptyList()
        // The call itself is in the module that injects it, and each call of its body in the one it defines.
        val inBody = CallDefinitionClause.modularChildCalls(modular).firstOrNull() ?: return emptyList()

        return placements(at, inBody.textRange).mapNotNull { it.entry.module }.distinct()
    }

    /**
     * With no SDK inputs no env is reached, so [use]'s finds are what the name index defines its name as: after a
     * qualifier, in the module it names as written; else in any module, a private one only in the module the use is in.
     * None for a use with no name, after a qualifier that is neither an alias nor an atom, and in dumb mode.
     */
    private fun indexFound(use: Use.OfCall): List<Found> {
        val name = (use as? Use.Named)?.name ?: return emptyList()
        val call = use.entrance
        val wanted: (String) -> Boolean =
            if (call is Qualified) writtenModule(call.qualifier()) ?: return emptyList() else { _ -> true }

        return indexFound(use, call, name, use.arity, UseSymbols.remote(use), inModuleOf(call), wanted)
    }

    /** Whether a module, by its index name, is the one [element] is in, read the first time it is asked. */
    private fun inModuleOf(element: PsiElement): (String) -> Boolean {
        val own by lazy { currentModularAt(element)?.let(::indexNames).orEmpty() }

        return { module -> module in own }
    }

    /** [element]'s file, where its name index may be read: an Elixir file, outside dumb mode. */
    private fun indexReadIn(element: PsiElement): ElixirFile? =
        (element.containingFile as? ElixirFile)?.takeUnless { DumbService.isDumb(it.project) }

    /**
     * With no SDK inputs, a `@spec` head's finds are what the name index defines its name as in the module it is in, a
     * private one too, as [specified] reads what that module holds.
     */
    private fun indexFound(use: Use.Specified): List<Found> {
        val own = indexNames(use.modular)

        return indexFound(use, use.head, use.name, use.arity, UseSymbols.remote(use), own::contains, own::contains)
    }

    /**
     * With no SDK inputs, an MFA atom's finds are what the name index defines its name as in the module it names as
     * written, a public one only, as [qualified] reads a module from outside it.
     */
    private fun indexFound(use: Use.Remote): List<Found> {
        val wanted = writtenModule(use.module) ?: return emptyList()

        return indexFound(use, use.atom, use.name, use.arity, UseSymbols.remote(use), { false }, wanted)
    }

    /**
     * With no SDK inputs, a tag's finds are what the name index defines its name as: after an alias, in the module that
     * names as written; else as a component in any module, a private one only in the module the tag is in.
     */
    private fun indexFound(use: Use.Tag): List<Found> {
        val alias = use.alias
        val remote = UseSymbols.remote(use)
        val isOwn = inModuleOf(use.place)
        if (alias != null) {
            return indexFound(use, use.place, use.name, use.arity, remote, isOwn, writtenModule(use.place, alias))
        }

        return indexFound(use, use.place, use.name, use.arity, remote, isOwn) { true }
            .filter { ComponentAttributes.isComponent(it.element, it.candidate.declaration, it.stored) }
    }

    /** Whether [defined] is written as a component, which is all a local tag takes from the name index. */
    private fun isComponent(defined: Defined): Boolean =
        ComponentAttributes.isComponent(defined.element, defined.declaration, defined.stored)

    /**
     * With no SDK inputs, a link's finds are what the name index defines its name as in each module it names
     * ([modules]), a private one only where the link is written in that module ([UseSymbols.remote]), as [linked]
     * reads them.
     */
    private fun indexFound(use: Use.Link, readAt: PsiElement): List<Found> {
        val named = modules(use, at = null).mapTo(HashSet(), Module::indexName)
        val remote = UseSymbols.remote(use)

        return indexFound(use, readAt, use.name, use.arity, remote, { !remote }, named::contains)
    }

    /**
     * [use]'s finds of [name] in the name index of [element]'s file ([indexed]), each [Reach.INDEXED], those of the
     * module [isOwn] takes first; none in dumb mode.
     */
    private fun indexFound(
        use: Use,
        element: PsiElement,
        name: String,
        arity: ArityInterval,
        remote: Boolean,
        isOwn: (String) -> Boolean,
        wanted: (String) -> Boolean,
    ): List<Found> {
        val file = indexReadIn(element) ?: return emptyList()
        val indexed = indexed(file, name, remote, isOwn, wanted)

        val reached = beside(null, emptyList(), indexed, name, arity, remote, everyClause = use is Use.Link).let {
            // A `@spec` and a link name a definition, and call nothing.
            if (remote || use !is Use.OfCall && use !is Use.Tag) it
            else specialFormLeaves(it, element, name, arity, ElixirLanguageLevelResolver.languageLevelFor(file))
        }

        return ownFirst(reached, isOwn).mapNotNull { found(it, use, null) }
    }

    /** [use]'s candidates, its file expanded with [inputs] in place of its SDK's. */
    @TestOnly
    @RequiresReadLock
    internal fun candidates(use: Use.OfCall, inputs: ProjectModules.Inputs): List<Found> = answer(use, inputs).found

    /** [use]'s answer, its file expanded with [inputs] in place of its SDK's. */
    @TestOnly
    @RequiresReadLock
    internal fun answer(use: Use.OfCall, inputs: ProjectModules.Inputs): Answer {
        ThreadingAssertions.assertReadAccess()

        return answerAt(use, use.entrance, Basis(inputs)) { at -> called(at, use) }
    }

    /**
     * What a call [use] reaches at [at]: a name an Ecto query takes, what the query's modules ([queryModules]) define it
     * as, alone where that takes the call's arguments; any other, what Elixir calls ([calledInEnv]).
     */
    private fun called(at: At, use: Use.OfCall): List<Reached> {
        val call = use.entrance
        val name = (use as? Use.Named)?.name
        // In a query, a bare name that isn't called is a variable.
        val variable = call is UnqualifiedNoArgumentsCall<*> && !call.isCalled()
        if (ectoName(call) == null || name == null || variable) return calledInEnv(at, use)

        val reached = queryDefined(at, call, name, use.arity)
            .flatMap { held(at, it, name, use.arity, remote = true, emptySet()) }
            .map { it.copy(reach = Reach.IMPORT) }
            .ifEmpty { return calledInEnv(at, use) }
        if (reached.any { it.takes(use.arity) }) return reached

        val inEnv = calledInEnv(at, use, readsIndex = false)
        // Ecto, not a definition, says how many arguments a query's name takes, as for `fragment` and `over`.
        val undecided = inEnv.none { it.takes(use.arity) }

        return (if (undecided) reached.map { it.copy(countUndecided = true) } else reached) + inEnv
    }

    /**
     * What the modules of the Ecto query [element] is written in ([queryModules]) define [name] as, or every name when it
     * is `null`: each name's public definitions in the first module that has one. [arity] is as [definedIn] takes it.
     */
    private fun queryDefined(at: At, element: PsiElement, name: String?, arity: ArityInterval?): List<Defined> {
        val defined = ArrayList<Defined>()
        for (module in queryModules(at, element)) {
            if (name != null && defined.isNotEmpty()) break
            val names = defined.mapTo(HashSet()) { it.declaration.name }
            definedIn(at, at.locate(module), module, name, arity).filterTo(defined) {
                it.declaration.name !in names && Applicability.remotelyCallable(it.declaration.capabilities)
            }
        }

        return defined
    }

    /**
     * The modules that define the names of the Ecto query [element] is written in, the one that answers a name both
     * define first: `WindowAPI` as `over`'s first argument, else `API`. None where [element] is the module's own code:
     * where the expansion entered its own node; else where no call around it, outward to what [endsQuery] or a function
     * of `Ecto.Query`, is a macro of `Ecto.Query`, or the nearest that is takes it in its source ([isInSource]).
     */
    private fun queryModules(at: At, element: PsiElement): List<String> {
        // One lookup settles most names; it holds none a `quote` returns.
        if (at.entered?.envs?.entered(element.textRange) == true) return emptyList()

        val copies by lazy(LazyThreadSafetyMode.NONE) { queryCopies(at) }
        fun defines(name: String, macro: Boolean) = copies.any { definesPublicly(it, name, macro) }
        val around = ArrayList<Call>()
        for (node in generateSequence(element.parent) { it.parent }) {
            ProgressManager.checkCanceled()
            if (node is PsiFile || endsQuery(node, element)) break
            if (node !is Call || node is Operation) continue
            val name = node.functionName() ?: continue
            if (name == Function.UNQUOTE || defines(name, macro = true)) around.add(node)
            // A function of `Ecto.Query`, as `subquery`, is called with its arguments.
            else if (ectoName(node) != null && defines(name, macro = false)) break
        }
        if (around.isEmpty() || isQuoted(at, element) && enteredWhereInjected(at, element)) return emptyList()

        val query = around.firstOrNull { isQueryMacro(at, it) }

        return when {
            query == null || isInSource(query, element) -> emptyList()
            isOversFirstArgument(element) -> listOf(ECTO_WINDOW_API, ECTO_API)
            else -> listOf(ECTO_API, ECTO_WINDOW_API)
        }
    }

    /** Each copy of `Ecto.Query` that [at]'s file may load. */
    private fun queryCopies(at: At): List<ProjectModules.Located> =
        when (val located = at.locate(ECTO_QUERY)) {
            is ProjectModules.Located.Several -> at.locateEach(located, ECTO_QUERY)
            else -> listOf(located)
        }

    /** Whether the module [copy] holds defines a public macro, or with no [macro] a public function, named [name]. */
    private fun definesPublicly(copy: ProjectModules.Located, name: String, macro: Boolean): Boolean =
        when (copy) {
            is ProjectModules.Located.Source ->
                copy.result?.let { NameIndex.of(it.table).named(name) }.orEmpty()
                    .any { it.value.kind.public && it.value.kind.macro == macro }
            is ProjectModules.Located.Compiled ->
                (copy.exports as? ModuleExports.Present)?.let { if (macro) it.macros else it.functions }.orEmpty()
                    .any { it.name == name }
            else -> false
        }

    /**
     * Whether no query outside [around] takes [element], in it: a `^`, a `fn`, a `do` block, an `unquote` of it, or a
     * `values`, whose arguments Ecto runs.
     */
    private fun endsQuery(around: PsiElement, element: PsiElement): Boolean =
        around is ElixirDoBlock || around is ElixirAnonymousFunction || BindingPattern.isPin(around) ||
            around is Call && (Unquote.isInUnquotedArgument(around, element) || ectoName(around) == "values")

    /** Whether the expansion of a file injecting [element], which a `quote` returns, entered it. */
    private fun enteredWhereInjected(at: At, element: PsiElement): Boolean {
        val module = at.env.module ?: return false
        val quoteFile = ProjectModules.fileOf(at.file) ?: return false

        return injectors(at, module).any { (_, indexed) -> indexed?.quoted?.entered(quoteFile, element.textRange) == true }
    }

    /**
     * Each file [QuoteInjectors] finds injecting [module]'s quotes, with what its pass holds, `null` where [Reads] doesn't
     * hold it yet; each pass is read as it is asked for.
     */
    private fun injectors(at: At, module: String): Sequence<Pair<ElixirFile, ProjectModules.Indexed?>> =
        at.injectorFiles(module).asSequence()
            .map { it to at.reads.indexed(it, at.inputs) }

    /** Whether [call], around a place in [at]'s file, reaches a macro of `Ecto.Query`, without the name index. */
    private fun isQueryMacro(at: At, call: Call): Boolean {
        val use = Use.of(call) ?: return false

        return calledInEnv(at.at(call.textRange), use, readsIndex = false).any {
            it.defined.module == Module.indexName(ECTO_QUERY) && it.reach != Reach.INDEXED &&
                it.defined.declaration.capabilities.compileTime && it.takes(use.arity)
        }
    }

    /**
     * Whether [query], a macro of `Ecto.Query` around [element], takes it as ordinary code: in its first argument, the
     * query, which runs as code. `from` alone reads that argument as syntax: there it is what is right of an `in`, or
     * all of it, but for Ecto's `fragment` or `values`.
     */
    private fun isInSource(query: Call, element: PsiElement): Boolean {
        val macro = query.functionName()
        // The one macro whose first argument is no query.
        if (macro == "dynamic") return false
        val argument = SyntacticCall.firstPrimaryArgument(query)?.stripAccessExpressionAndParentheses() ?: return false
        if (macro != "from") return PsiTreeUtil.isAncestor(argument, element, false)
        val source = (if (argument is In) argument.rightOperand() else argument) ?: return false
        if (!PsiTreeUtil.isAncestor(source, element, false)) return false
        val outermost = generateSequence(element) { it.parent }
            .takeWhile { it != source.parent }
            .filterIsInstance<Call>()
            .lastOrNull()

        val read = outermost?.let(::ectoName)

        return read != "fragment" && read != "values"
    }

    /** The name Ecto reads [call] as in a query: its own syntax and functions are written without a qualifier. */
    private fun ectoName(call: Call): String? = if (call is Qualified) null else call.functionName()

    /** Whether [element] is in the first argument of a call of `over`, written in its brackets or piped into it. */
    private fun isOversFirstArgument(element: PsiElement): Boolean {
        // A call piped into takes its pipe's place as an argument, as `count` in `b.id |> count() |> over()`.
        val argument = if (element is Call && CallImpl.isPipedInto(element)) element.parent else element
        val over = Keys.call(argument)?.takeIf { ectoName(it) == "over" } ?: return false

        return SyntacticCall.firstPrimaryArgument(over)?.let { PsiTreeUtil.isAncestor(it, argument, false) } == true
    }

    /**
     * What a call [use] reaches at [at] as Elixir calls it: after a qualifier, what the module that names defines, or
     * where nothing places its body, what that body writes for one on `__MODULE__`; else what [unqualified] reaches.
     */
    private fun calledInEnv(at: At, use: Use.OfCall, readsIndex: Boolean = true): List<Reached> {
        val call = use.entrance
        val name = (use as? Use.Named)?.name

        val quoted = isQuoted(at, call)
        val placed = if (quoted) placements(at, call.textRange) else emptyList()

        return if (call is Qualified) {
            when {
                placesNothing(at, quoted, placed) && isModuleItself(call.qualifier()) -> inBody(call, name, use.arity, remote = true)
                quoted -> unionWhereQuoted(at, call, name, use.arity, placed)
                else -> qualified(at, call.qualifier(), name, use.arity, use)
            }
        } else {
            unqualified(at, call, name, use.arity, quoted, placed, readsIndex)
        }
    }

    /**
     * What a local call [use] of [name] with [arity] arguments reaches: its own module's, or where it is [quoted], those of
     * each module it is [placed] in; what the env there imports; the special forms; where nothing places its body, what
     * that body writes; and where it [readsIndex], what [indexWanted] adds to those, of which it [takes] each. Of these,
     * only what [specialFormLeaves].
     */
    private fun unqualified(
        at: At,
        use: PsiElement,
        name: String?,
        arity: ArityInterval,
        quoted: Boolean,
        placed: List<QuotePlacement>,
        readsIndex: Boolean = true,
        takes: (Defined) -> Boolean = { true },
    ): List<Reached> {
        val isOwn = isOwn(at)
        val reachesOwn = reachesOwn(at)
        val reached = buildList {
            if (quoted) {
                addAll(unionWhereQuoted(at, use, name, arity, placed))
            } else if (reachesOwn) {
                addAll(ownDefined(at, name).flatMap { held(at, it, name, arity, remote = false, emptySet()) })
            }
            if (placesNothing(at, quoted, placed)) addAll(inBody(use, name, arity, remote = false))
            val wanted = if (readsIndex) indexWanted(at, isOwn, reachesOwn, quoted) else null
            addAll(imported(at, at.file, at.env.imports, name, arity, emptySet()))
            addAll(specialForms(at, name, arity))
            if (name != null && wanted != null) {
                val indexed = indexed(at.file, name, remote = false, isOwn, wanted).filter(takes)
                addAll(beside(at, this, indexed, name, arity, remote = false))
            }
        }

        return ownFirst(specialFormLeaves(reached, use, name, arity, at.inputs.level), isOwn)
    }

    /**
     * [reached] by [use], a local call of [name] with [arity] arguments, less what takes them only where the call is a
     * special form: Elixir reads that before anything a module defines or imports. What takes another count stays, for a
     * call still being typed. A definition's own head is no call, so nothing leaves there.
     */
    private fun specialFormLeaves(
        reached: List<Reached>,
        use: PsiElement,
        name: String?,
        arity: ArityInterval,
        level: ElixirLanguageLevel,
    ): List<Reached> {
        // A head is written with its guard, and its use is without.
        if (name == null || reached.any { it.defined.written?.let(CallDefinitionHead::strip) == use }) return reached

        return reached.filterNot {
            val shared = it.calledArity.arityInterval()?.intersect(arity) ?: arity

            it.takes(arity) && hiddenBySpecialForm(it.defined, name, shared, level)
        }
    }

    /** Whether no local call of [name] with [arity] arguments runs [defined], as each is a special form instead. */
    private fun hiddenBySpecialForm(defined: Defined, name: String, arity: ArityInterval, level: ElixirLanguageLevel): Boolean =
        specialForm(name, arity, level) && defined.module != Module.indexName(SPECIAL_FORMS)

    /** [defined] less each that no local call runs, whatever it is given ([hiddenBySpecialForm]). */
    private fun calledLocally(defined: List<Defined>, level: ElixirLanguageLevel): List<Defined> =
        defined.filterNot {
            val arity = it.declaration.arity.arityInterval()

            arity != null && hiddenBySpecialForm(it, it.declaration.name, arity, level)
        }

    /** What the body around [use] writes of [name] ([ownBodyDefined]); a definition's own head is no call of it. */
    private fun inBody(use: PsiElement, name: String?, arity: ArityInterval, remote: Boolean): List<Reached> =
        ownBodyDefined(use) { name == null || it == name }
            .filter { it.written != use }
            .map { reached(it, Reach.INDEXED, emptyList(), name, arity, remote) }

    /**
     * What a component's tag [use] reaches: with no alias, what a local call written where the tag is does, of the
     * index's only a component; else what a remote call of the module the alias names there does.
     */
    private fun tagged(at: At, use: Use.Tag): List<Reached> {
        val alias = use.alias
        if (alias == null) {
            val quoted = isQuoted(at, use.place)
            val placed = if (quoted) placementsAt(at, use.place) else emptyList()

            return unqualified(at, use.place, use.name, use.arity, quoted, placed, takes = ::isComponent)
        }

        val module = namedInTag(at, alias) ?: return at.gap(Uncertain.MODULE)

        return remotely(at, module, at.locate(module), use.name, use.arity) { aliasNames(ModuleReference.writtenName(alias)) }
            // Phoenix compiles the tag to a capture.
            .markUnrequired { requires(at, module, null, Use.OfCall.Kind.CAPTURE, use.place) }
    }

    /** The module the [alias] of a component's tag names at [at]. */
    private fun namedInTag(at: At, alias: String): String? =
        moduleOf(LexicalAliases.spelled(alias), at.env.aliasTable, at.inputs.level, at.env.module)

    /**
     * What [use], code a `quote` returns ([isQuoted]), reaches in each module the quote's code is expanded in, read
     * from the [QuotedIndex] of each file [QuoteInjectors] finds injecting the quote's module; never the quote's own
     * module. A file whose pass [Reads] doesn't hold yet is a [Uncertain.MODULE] gap. Injectors that reach the same
     * definitions give them plainly, and ones that differ each [Uncertain.OPAQUE]; none placing [use] is no known absence,
     * an [Uncertain.OPAQUE] gap.
     */
    private fun unionWhereQuoted(
        at: At,
        use: PsiElement,
        name: String?,
        arity: ArityInterval,
        placed: List<QuotePlacement> = placements(at, use.textRange),
    ): List<Reached> {
        // What [target]'s body, as [injector]'s file holds it, defines, where the use as [entry] places it reaches that.
        fun inBody(injector: At, entry: QuotedIndex.Entry, target: String?): List<Reached>? =
            target?.takeIf { reachesOwn(entry) }
                ?.let { injectedIn(injector, it, name) }
                ?.flatMap { held(injector, it, name, arity, remote = false, emptySet()) }

        val qualifier by lazy(LazyThreadSafetyMode.NONE) { (use as? Qualified)?.let { quotedQualifier(at, it.qualifier()) } }

        return whereQuoted(at, placed, Reached::defined, Reached::usedName, Reached::marked) { injector, file, entry ->
            val dispatch = entry.dispatch
            // A remote dispatch of a local call is an import `quote` recorded where it is written, which [called]
            // reads as the quote's own; one dispatched to an import is the injector's, which the quote's env doesn't hold.
            when (dispatch?.kind) {
                null ->
                    if (use is Qualified) {
                        qualifier?.moduleAt(entry)?.let { inModule(injector, it, name, arity, imports = false, emptySet()) }
                            ?: at.gap(Uncertain.MODULE)
                    } else {
                        inBody(injector, entry, entry.module)
                    }
                Dispatch.Kind.LOCAL_FUNCTION, Dispatch.Kind.LOCAL_MACRO -> inBody(injector, entry, dispatch.receiver)
                Dispatch.Kind.REMOTE_FUNCTION, Dispatch.Kind.REMOTE_MACRO ->
                    if (use is Qualified) {
                        entry.called?.let { inModule(injector, it.module, name, arity, imports = false, emptySet()) }
                    } else {
                        null
                    }
                Dispatch.Kind.IMPORTED_FUNCTION, Dispatch.Kind.IMPORTED_MACRO ->
                    imported(injector, file, entry.imports, name, arity, emptySet())
            }
        }
    }

    /** Whether nothing places the code at [at]: where it is [quoted], none of [placed]; else, no module holds it. */
    private fun placesNothing(at: At, quoted: Boolean, placed: List<QuotePlacement>): Boolean =
        if (quoted) placed.isEmpty() else at.env.module == null

    /** Whether [qualifier] is `__MODULE__` itself. */
    private fun isModuleItself(qualifier: PsiElement): Boolean =
        (qualifier.stripAccessExpressionAndParentheses() as? Call)?.let(__MODULE__::`is`) == true

    /** One entry of a [QuotedIndex] placing code a `quote` returns, read as [injector] in [file], which injects it. */
    private class QuotePlacement(val injector: At, val file: ElixirFile, val entry: QuotedIndex.Entry)

    /**
     * Where each module the code at [range] in [at]'s file, which a `quote` returns, is expanded in places it: each entry
     * of the [QuotedIndex] of each file [QuoteInjectors] finds injecting the quote's module. A file whose pass [Reads]
     * doesn't hold yet is a [Uncertain.MODULE] gap, and none placing [range] an [Uncertain.OPAQUE] one.
     */
    private fun placements(at: At, range: TextRange): List<QuotePlacement> {
        val module = at.env.module ?: return at.gap(Uncertain.OPAQUE)
        val quoteFile = ProjectModules.fileOf(at.file) ?: return at.gap(Uncertain.OPAQUE)

        val placements = ArrayList<QuotePlacement>()
        for ((file, indexed) in injectors(at, module)) {
            if (indexed == null) {
                at.gap(Uncertain.MODULE)
                continue
            }
            val index = lazyOf(indexed)
            indexed.quoted.placing(quoteFile, range).mapTo(placements) { entry ->
                QuotePlacement(At(file, entry.injectedAt, at.inputs, at.holder, index, readsEnv = false, at.reads), file, entry)
            }
        }

        return placements.ifEmpty { at.gap(Uncertain.OPAQUE) }
    }

    /**
     * What code a `quote` returns reaches in each module it is expanded in, as [reach] reads it at each of [placements],
     * `null` where it reads nothing. Injectors that reach the same definitions give them plainly, and ones that differ
     * each [Uncertain.OPAQUE].
     */
    private fun <T> whereQuoted(
        at: At,
        placements: List<QuotePlacement>,
        defined: (T) -> Defined,
        named: (T) -> String,
        marked: (T, Uncertain) -> T,
        reach: (injector: At, file: ElixirFile, entry: QuotedIndex.Entry) -> List<T>?,
    ): List<T> {
        val perEntry = placements.mapNotNull { placement ->
            reach(placement.injector, placement.file, placement.entry)?.also { at.gaps.addAll(placement.injector.gaps) }
        }
        // Injectors agree where each reaches the same written definitions, as the one head a quote writes for them all.
        val agree = perEntry.map { reached -> reached.mapTo(HashSet()) { defined(it).declaredAt } }.distinct().size <= 1
        val places = eachOnce(perEntry, defined, named)

        return if (agree) places else opaque(at, places, marked)
    }

    /**
     * What each of [answers], one module's or one copy's each, holds, those that hold the same definitions of a name,
     * as [named] gives the name each was looked up by, giving them once. Ones that differ each keep theirs whole, as an
     * override in one replaces nothing in another.
     */
    private fun <T> eachOnce(answers: List<List<T>>, defined: (T) -> Defined, named: (T) -> String): List<T> =
        answers
            .flatMap { answer -> answer.groupBy(named).values }
            .distinctBy { sameName -> sameName.mapTo(HashSet()) { defined(it).foundAt } }
            .flatMap { sameName -> sameName.distinctBy { defined(it).foundAt } }

    /**
     * What each module code a `quote` returns is expanded in defines where [placements] place it, every name, as
     * [unionWhereQuoted] reads one call's; where they are [called], only where a call there reaches them ([reachesOwn]).
     */
    private fun definedWhereQuoted(at: At, placements: List<QuotePlacement>, called: Boolean): List<Defined> =
        whereQuoted(at, placements, { it }, { it.declaration.name }, Defined::marked) { injector, _, entry ->
            entry.module?.takeIf { !called || reachesOwn(entry) }?.let { injectedIn(injector, it, null) }
        }

    /**
     * What the imports bring in, every name, of the env code a `quote` returns is expanded in where [placements] place
     * it, as [definedWhereQuoted] reads what that module defines.
     */
    private fun importedWhereQuoted(at: At, placements: List<QuotePlacement>): List<Imported> =
        whereQuoted(at, placements, Imported::defined, { it.defined.declaration.name }, Imported::marked) { injector, file, entry ->
            importedDefined(injector, file, entry.imports, null)
        }

    /**
     * What the module [qualifier], code a `quote` returns that names a module the env here can't ([isOpenQuoted]), names
     * defines, every name, where each module it is injected into expands it: through the aliases there, the `quote`'s
     * own among them, and `__MODULE__` as that module. Completion's copy of the qualifier is read where the file it
     * copies writes it. Where nothing places it, what [unplacedRemote] reads.
     */
    private fun remoteWhereQuoted(at: At, qualifier: PsiElement, member: MultipleAliasesMember?): List<Defined> =
        inModuleWhereQuoted(at, member?.qualifier ?: qualifier, { it }, { it.declaration.name }, Defined::marked) { injector, module ->
            memberOf(module, qualifier, member)?.let { ofModule(injector, it, null) }.orEmpty()
        } ?: unplacedRemote(at, qualifier)

    /**
     * What [reach] reads in the module [qualifier], code a `quote` returns that names a module the env here can't
     * ([isOpenQuoted]), names where each module it is injected into expands it ([whereQuoted]); `null` where nothing
     * places it.
     */
    private fun <T> inModuleWhereQuoted(
        at: At,
        qualifier: PsiElement,
        defined: (T) -> Defined,
        named: (T) -> String,
        marked: (T, Uncertain) -> T,
        reach: (injector: At, module: String) -> List<T>,
    ): List<T>? {
        val quoted = quotedQualifier(at, qualifier)?.takeUnless { placesNothing(at, quoted = true, it.placements) } ?: return null

        return whereQuoted(at, quoted.placements, defined, named, marked) { injector, _, entry ->
            quoted.moduleAt(entry)?.let { reach(injector, it) }
        }
    }

    /**
     * What [qualifier] names where nothing places its code, each [Uncertain.INDEX], with an [Uncertain.OPAQUE] gap:
     * `__MODULE__`, what its own body writes ([ownBodyDefined]); an alias the aliases in its lexical scope name a module
     * by ([LexicalAliases.moduleNamedBy]), that module's definitions.
     */
    private fun unplacedRemote(at: At, qualifier: PsiElement): List<Defined> {
        at.gap(Uncertain.OPAQUE)

        return if (isModuleItself(qualifier)) {
            ownBodyDefined(qualifier) { true }
        } else {
            LexicalAliases.moduleNamedBy(qualifier, at.inputs.level)?.let { ofModule(at, it, null) }.orEmpty()
                .map { it.marked(Uncertain.INDEX) }
        }
    }

    /**
     * A module qualifier, code a `quote` returns that names a module the env here can't ([isOpenQuoted]), and where each
     * module it is injected into expands it.
     */
    private class QuotedQualifier(
        placements: () -> List<QuotePlacement>,
        private val lowered: ElixirAst,
        private val level: ElixirLanguageLevel,
    ) {
        val placements: List<QuotePlacement> by lazy(LazyThreadSafetyMode.NONE, placements)

        /**
         * The module the qualifier names where [entry] places it: through the aliases there, the `quote`'s own among
         * them, and `__MODULE__` as the module it is injected into.
         */
        fun moduleAt(entry: QuotedIndex.Entry): String? =
            moduleOf(quotedAlias(lowered, entry.counter), entry.aliases, level, entry.module)
    }

    /**
     * The [QuotedQualifier] [qualifier] is, completion's copy read where the file it copies writes it; `null` where that
     * file is none.
     */
    private fun quotedQualifier(at: At, qualifier: PsiElement): QuotedQualifier? {
        val written = qualifier.inOriginalFile().takeIf { it.containingFile.isPhysical } ?: return null

        return QuotedQualifier({ placements(at, written.textRange) }, at.lowering.lower(written), at.inputs.level)
    }

    /**
     * Where each module code a `quote` returns is expanded in places [position] in it. At the caret's
     * offset alone, the innermost node holding it is read without the dispatch of the name typed.
     */
    private fun placementsAt(at: At, position: PsiElement): List<QuotePlacement> =
        placements(at, TextRange.from(position.textOffset, 0))

    /** [reached], each [Uncertain.OPAQUE], with that gap in [at]: what may or may not be what the code runs. */
    private fun <T> opaque(at: At, reached: List<T>, marked: (T, Uncertain) -> T): List<T> {
        at.gap(Uncertain.OPAQUE)

        return reached.map { marked(it, Uncertain.OPAQUE) }
    }

    /** The definitions of [name] in [module]'s body as [at]'s file's expansion holds it at [at]. */
    private fun injectedIn(at: At, module: String, name: String?): List<Defined> =
        definedIn(at, module, resultIn(at, module), name)

    /** The result of [module], which [at] places injected code in, as [at]'s file's expansion holds it. */
    private fun resultIn(at: At, module: String): ExpansionResult? =
        // `@before_compile`'s output is placed at no node of the module's body.
        at.expansion.resultAt(module, at.range) ?: at.indexed.resultOf(module)

    /**
     * Whether [element], a local call or one on a module [isOpenQuoted] says, a `@spec`'s head, or a position,
     * is code a `quote` returns: it then runs in, or under, the module that code is injected into, which may
     * define its name itself.
     */
    private fun isQuoted(at: At, element: PsiElement): Boolean =
        if (element is Qualified) isOpenQuoted(at, element.qualifier()) else enclosingQuote(element) != null

    /**
     * Whether [qualifier] is code a `quote` returns that names a module the `quote` doesn't say. Elixir expands an alias
     * in the env outside its [outermostQuote]: where that env aliases its head, every injection reads that expansion, and an
     * `Elixir.`-rooted name is literal. Any other alias is looked up in the aliases the macro's output writes, so it is
     * the literal module unless an `alias`, a `require` with `as:`, a `defmodule` or a `defprotocol` in the `quote` names
     * its head first in a scope that reaches it, a call there may store an alias ([aliasStore]), or a name there can't be
     * read. Anything rooted on a quoted `__MODULE__` names a module the env here can't: the one the code is injected
     * into, or one the `quote` writes.
     */
    private fun isOpenQuoted(at: At, qualifier: PsiElement): Boolean {
        val quote = outermostQuote(qualifier) ?: return false

        return when (val head = head(qualifier)) {
            is QualifiableAlias -> {
                val expansion =
                    (at.lowering.lower(head) as? ElixirAst.Alias)?.let { aliasExpansion(it, at.env.aliasTable, at.inputs.level) }

                when (expansion) {
                    is AliasExpansion.Aliased -> false
                    is AliasExpansion.Unaliased -> expansion.names.first() != "Elixir" && aliasedEarlierIn(at, quote, head)
                    null -> true
                }
            }
            else -> head.moduleRoot()?.let { QuoteMacro.encloses(it) } == true
        }
    }

    /**
     * Whether a directive in [quote] before [head] names it, or names a name that can't be read, where its scope holds
     * [head]: one of [head]'s ancestors or one of their previous siblings, so an `alias` inside a function, or another
     * `do` block, is not one.
     */
    private fun aliasedEarlierIn(at: At, quote: Call, head: QualifiableAlias): Boolean =
        aliasingForms(head, at.inputs.level, until = quote)
            .any { directive -> Unquote.isQuotedBy(quote, directive) && namesHead(at, directive, head) }

    /**
     * Whether [directive], a definition holding [head] or a call written before it, names [head]'s text, or a name that
     * can't be read, or is a call that may store any alias, as [aliasStore] says.
     */
    private fun namesHead(at: At, directive: Call, head: QualifiableAlias): Boolean =
        when (aliasStore(directive, at.inputs.level)) {
            AliasStore.DEFINES -> Alias.firstArgument(directive)?.let { defmoduleAliasHead(at.lowering.lower(it)) } == head.text
            // A removal only undoes an alias a directive before it in the `quote` stored, which names the head itself.
            AliasStore.NONE, AliasStore.REMOVES -> false
            AliasStore.MAY_STORE -> true
            AliasStore.STORES -> Alias.aliasNamesIntroducedBy(directive).let { it == null || head.text in it }
        }

    /** The leftmost segment of [qualifier]: `Foo` of `Foo.Bar`, `Foo.{Bar}` and its `Bar`, and `__MODULE__` of `__MODULE__.Sub`. */
    private fun head(qualifier: PsiElement): PsiElement =
        qualifier.rootward().first { (it as? QualifiableAlias)?.nameQualifier() == null }

    /** [reached], what the module [isOwn] takes defines first, as a local call of an arity it defines calls its own. */
    private fun ownFirst(reached: List<Reached>, isOwn: (String) -> Boolean): List<Reached> =
        reached.sortedBy { it.defined.module?.let(isOwn) != true }

    /**
     * The definitions of [name] in the [knownModule] [qualifier] names, else a [Uncertain.MODULE] gap, as a remote call
     * reaches them ([remotely]). Each macro the use [calls itself][Reach.calledByTheUse] is
     * [unrequired][Reached.unrequired] where [use] doesn't [require][requires] the module, which is asked only where one
     * is reached.
     */
    private fun qualified(at: At, qualifier: PsiElement, name: String?, arity: ArityInterval, use: Use.OfCall?): List<Reached> {
        val (module, located) = located(at, qualifier) ?: return at.gap(Uncertain.MODULE)
        val reached = remotely(at, module, located, name, arity) { aliasNames(qualifier) }

        return reached.markUnrequired { use == null || requires(at, module, qualifier, use.kind, use.entrance) }
    }

    /** Each macro among them the use [calls itself][Reach.calledByTheUse] marked, where its module isn't [required]. */
    private fun List<Reached>.markUnrequired(required: () -> Boolean): List<Reached> {
        val isRequired by lazy(LazyThreadSafetyMode.NONE, required)

        return map {
            val macro = Applicability.needsRequire(it.defined.declaration.capabilities)

            if (it.reach.calledByTheUse && macro && !isRequired) it.copy(unrequired = true) else it
        }
    }

    /**
     * The definitions of [name] in [module], [located], as a remote call reaches them, with the index's ([withIndexed]):
     * past where the env is known, also in each module [asWritten] takes, those the call's alias may name as written, as an
     * `alias` written after that point is missing from the env.
     */
    private fun remotely(
        at: At,
        module: String,
        located: ProjectModules.Located,
        name: String?,
        arity: ArityInterval,
        asWritten: () -> ((String) -> Boolean)?,
    ): List<Reached> {
        val found = inModule(at, module, name, arity, imports = false, emptySet(), located = located)
        val aliased = if (at.uncertain == null) null else asWritten()

        return withIndexed(at, module, found, name, arity, remote = true, located = located, aliased = aliased)
    }

    /**
     * Whether a use of [kind] at [place] may call the macros of the module [qualifier] expanded to, by the rule the
     * expansion applies to that kind ([requiresIn]), in the env its dispatch read, the one [qualifier] left in the
     * file's expansion, so a `require` written in [qualifier] counts too. Past where the env is known a `require` may
     * be missing from it, code a `quote` returns is decided where it is injected, and where the expansion didn't
     * dispatch the use that env isn't known, so it may. In a template, whose nodes the expansion doesn't tell apart, it
     * may call [module]'s where the expansion of the template [may require][TemplateRun.mayRequire] it anywhere. A
     * `null` [qualifier] is a component's tag's, which no element of the file's Elixir writes.
     */
    private fun requires(at: At, module: String, qualifier: PsiElement?, kind: Use.OfCall.Kind, place: PsiElement): Boolean {
        if (at.uncertain != null || enclosingQuote(place) != null || at.template?.run?.mayRequire(module) == true) return true
        if (at.template != null || qualifier == null) return requiresIn(module, kind, at.env)

        return (at.indexed.receivers.at(qualifier) as? ReceiverIndex.Receiver.Module)
            ?.let { requiresIn(it.name, kind, it.env) } ?: true
    }

    /** Whether a use of [kind] may call [module]'s macros in [env], by the rule the expansion applies to that kind. */
    private fun requiresIn(module: String, kind: Use.OfCall.Kind, env: Env): Boolean =
        when (kind) {
            Use.OfCall.Kind.CALL -> callRequires(module, env, requiredMeta = false)
            Use.OfCall.Kind.CAPTURE -> captureRequires(module, env)
        }

    /**
     * [found], [module]'s definitions of [name], and where the use names [every clause][everyClause] or none of them
     * takes [arity] arguments, the index's: in [module] when what it defines isn't known to its end, or past where the
     * env is known when no module is that one ([located]); and in each module [aliased] takes. Of the index's, a
     * private one only in a module [ownModule] takes, by default the one [at] is in.
     */
    private fun withIndexed(
        at: At,
        module: String,
        found: List<Reached>,
        name: String?,
        arity: ArityInterval,
        remote: Boolean,
        located: ProjectModules.Located? = null,
        aliased: ((String) -> Boolean)? = null,
        ownModule: (String) -> Boolean = isOwn(at),
        everyClause: Boolean = false,
    ): List<Reached> {
        if (name == null || (!everyClause && found.any { it.defined.declaration.name == name && it.takes(arity) })) {
            return found
        }
        // At a call this lookup is the use's first, so a MODULE gap is one it met; a link through several modules may
        // have met it at an earlier one, which only adds finds marked uncertain.
        val key = Module.indexName(module).takeIf { isUnknown(at, module, located) }
        if (key == null && aliased == null) return found

        val indexed = indexed(at.file, name, remote, ownModule, wanted = { it == key || aliased?.invoke(it) == true })

        return found + beside(at, found, indexed, name, arity, remote, everyClause)
    }

    /**
     * Whether what [module], [located] where given, holds isn't known at [at]: a lookup met a [Uncertain.MODULE] gap,
     * or, past where the env is known, no copy holds it, as an `alias` written after that point is missing from the env.
     */
    private fun isUnknown(at: At, module: String, located: ProjectModules.Located?): Boolean =
        Uncertain.MODULE in at.gaps || (at.uncertain != null && (located ?: at.locate(module)).holdsNone)

    /** The [knownModule] [qualifier] names at [at], and where [at]'s file loads it from. */
    private fun located(at: At, qualifier: PsiElement): Pair<String, ProjectModules.Located>? =
        knownModule(at, qualifier)?.let { module -> module to at.locate(module) }

    /** The module [qualifier] names at [at]; `null` where it names none, or one the env here can't ([isOpenQuoted]). */
    private fun knownModule(at: At, qualifier: PsiElement): String? =
        qualifier.takeUnless { isOpenQuoted(at, it) }?.let { receiver(at, it) }

    /**
     * Whether a module is the one [qualifier] names as written: an atom's; the one [LexicalAliases] reads an alias or
     * `__MODULE__` as, where the forms before it are known or a written `alias` binds its head; else any an alias may name
     * ([aliasNames]); `null` for any other qualifier.
     */
    private fun writtenModule(qualifier: PsiElement): ((String) -> Boolean)? =
        when (val written = qualifier.stripAccessExpressionAndParentheses()) {
            is ElixirAtom -> written.indexName()?.let { atom -> { module -> module == atom } }
            // Asked first: reading the aliases in scope folds every form before the qualifier.
            else -> written.takeIf { it is QualifiableAlias || isModuleItself(it) }
                ?.let(LexicalAliases::named)
                ?.let(::namedModule)
                ?: aliasNames(qualifier)
        }

    /** [writtenModule] of the [alias] a component's tag at [place] writes. */
    private fun writtenModule(place: PsiElement, alias: String): (String) -> Boolean =
        LexicalAliases.named(place, alias)?.let(::namedModule) ?: aliasNames(ModuleReference.writtenName(alias))

    /** Whether a module is the one [named] gives, `null` where neither the forms before it nor a written `alias` say so. */
    private fun namedModule(named: LexicalAliases.Named): ((String) -> Boolean)? =
        if (named.known || named.aliased) Module.indexName(named.module).let { name -> { module -> module == name } } else null

    /** [aliasNames] of the alias [qualifier] is; `null` where it isn't one. */
    private fun aliasNames(qualifier: PsiElement): ((String) -> Boolean)? =
        (qualifier.stripAccessExpressionAndParentheses() as? QualifiableAlias)?.let { aliasNames(ModuleResolver.writtenName(it)) }

    /**
     * Whether a module may be the one the alias [written] names, as an `alias` may name it: the alias itself, or
     * one whose name ends in `.` and the alias; only the module it names where no `alias` applies to it.
     */
    private fun aliasNames(written: ModuleName): (String) -> Boolean {
        val (name, absolute) = written
        val suffix = ".$name"

        return if (absolute) { module -> module == name } else { module -> module == name || module.endsWith(suffix) }
    }

    /**
     * The modules whose definitions in the name index an unqualified lookup at [at] reads beside what it finds, `null`
     * for none: none in code a `quote` returns ([quoted]), which runs where neither the env nor its module is read; past
     * where the env is known, what the code after it brings in may be any module's; on reached code in a module not known
     * to its end, the module's own ([isOwn]), where the lookup [reachesOwn]. Asked after the lookup's own module, so a
     * [Uncertain.MODULE] gap is one that lookup met.
     */
    private fun indexWanted(at: At, isOwn: (String) -> Boolean, reachesOwn: Boolean, quoted: Boolean): ((String) -> Boolean)? =
        when {
            quoted -> null
            at.uncertain != null -> { _ -> true }
            reachesOwn && Uncertain.MODULE in at.gaps -> isOwn
            else -> null
        }

    /** Whether an unqualified call at [at], or the call a capture there captures, can reach what its own module defines. */
    private fun reachesOwn(at: At): Boolean =
        reachesOwn(at.env.function != null, at.uncertain == null && at.entered?.envs?.ran(at.range) == true)

    /** Whether an unqualified call a `quote` returns can reach what the module [entry] places it in defines. */
    private fun reachesOwn(entry: QuotedIndex.Entry): Boolean = reachesOwn(entry.inFunction, entry.entered)

    /**
     * Whether an unqualified call, [inFunction] or not, can reach what its own module defines: not one the module's body
     * runs, as the module's functions don't exist yet. A node the run never [entered], as in a `def` of a module that
     * raised or its head, isn't one the body is known to run.
     */
    private fun reachesOwn(inFunction: Boolean, entered: Boolean): Boolean = inFunction || !entered

    /** Whether a module is the one [at] is in, by its index name. */
    private fun isOwn(at: At): (String) -> Boolean {
        val own = at.env.module?.let(Module::indexName)

        return { it == own }
    }

    /**
     * At an unqualified call or an element that is not a call, the definitions of the module it is in, what its env
     * imports and `Kernel.SpecialForms`; after a qualifier, the public definitions of the module it names, as completion
     * offers them ([eachNameOnce]); at a definition's head, [visibleAtDefinitionHead]; at an entry of a `name: arity` list,
     * those of each arity that an `import` of the module it names brings in, else [visibleInOwnList].
     */
    @RequiresReadLock
    override fun visible(position: CompletionPosition): List<Visible> {
        ThreadingAssertions.assertReadAccess()

        return basis(position.element, name = position.module, inTag = (position as? CompletionPosition.Component)?.alias != null)
            ?.let { visibleWith(position, it) }
            ?: visibleWithoutInputs(position)
    }

    /**
     * With no SDK inputs no env is reached, so at an unqualified call or a component's tag with a prefix typed, what the
     * name index defines under it, a private one only in the module the use is in, as [indexFound] reads its name, each
     * [offeredOnce] beside what every module has in scope; elsewhere, and in dumb mode, nothing.
     */
    private fun visibleWithoutInputs(position: CompletionPosition): List<Visible> =
        when (position) {
            is CompletionPosition.OfCall ->
                if (position.call is Qualified) emptyList() else indexVisible(position.call, position.prefix) { true }
            is CompletionPosition.Component ->
                if (position.alias == null) indexVisible(position.element, position.prefix, ::isComponent) else emptyList()
            is CompletionPosition.AfterDot, is CompletionPosition.At, is CompletionPosition.Capture,
            is CompletionPosition.DefinitionHead, is CompletionPosition.ListEntry, is CompletionPosition.Mfa -> emptyList()
        }

    private fun indexVisible(use: PsiElement, prefix: String, takes: (Defined) -> Boolean): List<Visible> {
        val file = indexReadIn(use) ?: return emptyList()
        val isOwn = inModuleOf(use)
        val unqualified = UNQUALIFIED_MODULES.map(Module::indexName)
        val indexed = indexedByPrefix(file, prefix, isOwn, { true }, emptyList()).filter(takes)
        val (inScope, others) = calledLocally(indexed, ElixirLanguageLevelResolver.languageLevelFor(file))
            .partition { it.module in unqualified }

        return inScope.map { visible(it, null) } + offeredOnce(others, inScope, isOwn)
    }

    /** What is visible at the call [position], its file expanded with [inputs] in place of its SDK's. */
    @TestOnly
    @RequiresReadLock
    internal fun visible(position: Call, inputs: ProjectModules.Inputs): List<Visible> {
        ThreadingAssertions.assertReadAccess()

        return visibleWith(CompletionPosition.OfCall(position), Basis(inputs))
    }

    private fun visibleWith(position: CompletionPosition, basis: Basis): List<Visible> =
        when (position) {
            is CompletionPosition.OfCall ->
                if (position.call is Qualified) {
                    visibleAfterQualifier(position, basis)
                } else {
                    visibleAt(position.call, basis, position.prefix)
                }
            is CompletionPosition.At -> visibleAt(position.element, basis)
            is CompletionPosition.Component ->
                position.alias?.let { visibleInTag(position.element, it, basis) }
                    ?: visibleAt(position.element, basis, position.prefix, ::isComponent)
            is CompletionPosition.AfterDot, is CompletionPosition.Capture, is CompletionPosition.Mfa ->
                visibleAfterQualifier(position, basis)
            is CompletionPosition.DefinitionHead -> visibleAtDefinitionHead(position.call, basis)
            is CompletionPosition.ListEntry ->
                if (position.module == null) visibleInOwnList(position.element, basis) else visibleAfterQualifier(position, basis)
        }

    /**
     * At [element], an entry of a list of the module's own definitions: those of its module, or, in quoted code, of each
     * module it is injected into, else those its own body writes ([eachFunctionOnce]). An entry is no call, so it
     * names them in the module's body too.
     */
    private fun visibleInOwnList(element: PsiElement, basis: Basis): List<Visible> {
        val at = at(element, basis, readsEnv = true) ?: return emptyList()
        val quoted = isQuoted(at, element)
        val placed = if (quoted) placementsAt(at, element) else emptyList()

        return eachFunctionOnce(ownVisible(at, element, quoted, placed, called = false) { true }).map { visible(it, null) }
    }

    /**
     * The definitions of the module [at] is in that [position] sees: in quoted code ([quoted]), those of each module it
     * is injected into where [placed]; where nothing places its body, those that body writes ([ownBodyDefined]) of the
     * names [named] takes. Where they are [called], none that a call there can't reach ([reachesOwn]).
     */
    private fun ownVisible(
        at: At,
        position: PsiElement,
        quoted: Boolean,
        placed: List<QuotePlacement>,
        called: Boolean,
        named: (String) -> Boolean,
    ): List<Defined> {
        val defined = when {
            quoted -> definedWhereQuoted(at, placed, called)
            !called || reachesOwn(at) -> ownDefined(at, null)
            else -> emptyList()
        }

        return defined + if (placesNothing(at, quoted, placed)) ownBodyDefined(position, named) else emptyList()
    }

    /**
     * At the name of [call], a `def`-form clause being written: the definitions of its module of the form [call] is
     * written with, and those of its `@behaviour`s' callbacks, or macro callbacks, that are of that form and that no
     * clause written in the module defines, an injected default not counting; [call]'s own name left out; each name once
     * ([eachNameOnce]), as written, else an injected default, else a callback.
     */
    private fun visibleAtDefinitionHead(call: Call, basis: Basis): List<Visible> {
        val capabilities = CallDefinitionClause.capabilities(call) ?: return emptyList()
        val at = at(call, basis, readsEnv = true) ?: return emptyList()
        val ofForm = { defined: Defined -> defined.declaration.capabilities == capabilities }
        val (injected, written) = ownDefined(at, null).filter { it.element != call }.partition(Defined::injected)
        val macros = CallbackImplementation.implementsMacros(capabilities)
        // A private form implements none, and locating a behaviour may expand its file.
        val callbacks = (if (macros == null) emptyList() else behaviours(at))
            .flatMap { behaviour -> callbacks(at, at.locate(behaviour), behaviour, null) }
            .filter { it.declaration.capabilities.compileTime == macros }
            .filter { callback ->
                val arity = (callback.declaration.arity as? ArityKnowledge.Exact)?.arity

                written.none {
                    it.declaration.name == callback.declaration.name && (arity == null || it.declaration.arity.admits(arity))
                }
            }

        return eachNameOnce(written.filter(ofForm), injected.filter(ofForm) + callbacks).map { visible(it, null) }
    }

    /**
     * The modules the `@behaviour`s of the module [at] is in name when its body ends, as atoms; none where they aren't
     * known, with a [Uncertain.MODULE] gap.
     */
    private fun behaviours(at: At): List<String> =
        at.ownResult?.let { behaviours(it) ?: at.gap(Uncertain.MODULE) }.orEmpty()

    /** The modules [result]'s `@behaviour`s name when its body ends, as atoms, newest first; `null` where they aren't known. */
    private fun behaviours(result: ExpansionResult): List<String>? =
        when (val value = result.attributes.behaviours) {
            null -> emptyList()
            is AttributeValue.Known -> when (val term = value.term) {
                is Term.Atom -> listOf(term.name)
                is Term.List -> term.elements.filterIsInstance<Term.Atom>().map(Term.Atom::name)
                else -> emptyList()
            }
            is AttributeValue.Held, AttributeValue.Unknown -> null
        }

    /**
     * The public definitions of the module [position]'s qualifier names: in quoted code that names a module the env here
     * can't, the module each module the code is injected into dispatches the call to.
     */
    private fun visibleAfterQualifier(position: CompletionPosition, basis: Basis): List<Visible> {
        val at = at(position.element, basis, readsEnv = true) ?: return emptyList()
        val qualifier = position.module ?: return emptyList()
        val member = multipleAliasesMember(qualifier)
        val defined = when {
            isOpenQuoted(at, member?.qualifier ?: qualifier) -> remoteWhereQuoted(at, qualifier, member)
            isModuleItself(qualifier) && placesNothing(at, quoted = false, emptyList()) -> unplacedRemote(at, qualifier)
            else -> qualifierModule(at, qualifier, member)?.let { ofModule(at, it, null) } ?: return emptyList()
        }

        return visibleRemotely(defined) { callable ->
            if (position is CompletionPosition.ListEntry) {
                val level = ElixirLanguageLevelResolver.languageLevelFor(position.element)

                eachFunctionOnce(callable.filterNot { importLeavesOut(it, at.file.project, level) })
            } else {
                eachNameOnce(callable, byArity = captured(position.element))
            }
        }
    }

    /** What completion offers of a module's [defined] after that module's name, [once] choosing among its definitions. */
    private fun visibleRemotely(defined: List<Defined>, once: (List<Defined>) -> List<Defined>): List<Visible> =
        once(defined.filter { Applicability.remotelyCallable(it.declaration.capabilities) }).map { visible(it, null) }

    /** The public definitions of the module the [alias] of a component's tag at [place] names there. */
    private fun visibleInTag(place: PsiElement, alias: String, basis: Basis): List<Visible> {
        val at = at(place, basis, readsEnv = true) ?: return emptyList()
        val module = namedInTag(at, alias) ?: return emptyList()

        return visibleRemotely(ofModule(at, module, null)) { eachNameOnce(it, byArity = true) }
    }

    /**
     * What the env at [position] sees, each marked as the env is, the module's own definitions being, in quoted code,
     * those of each module it is injected into, and its imports those there as well as the `quote`'s; where nothing
     * places [position]'s body, what that body writes ([ownBodyDefined]); and, where [prefix] is typed and [indexWanted]
     * reads the index, those it [takes] of its definitions of each name starting with [prefix], as [called] reads one
     * name, each [offeredOnce]. In an Ecto query, what its modules ([queryModules]) define comes first, and the index isn't read.
     */
    private fun visibleAt(
        position: PsiElement,
        basis: Basis,
        prefix: String = "",
        takes: (Defined) -> Boolean = { true },
    ): List<Visible> {
        val at = at(position, basis, readsEnv = true) ?: return emptyList()
        // Quoted code sees what each module it is injected into defines, as [called] reads it, and no index.
        val quoted = isQuoted(at, position)
        val placed = if (quoted) placementsAt(at, position) else emptyList()
        val own = calledLocally(
            ownVisible(at, position, quoted, placed, called = true) { startsWithTyped(it, prefix, at.file) },
            at.inputs.level,
        )
        val isOwn = isOwn(at)
        val query = queryDefined(at, position, name = null, arity = null)
        val wanted = if (query.isEmpty()) indexWanted(at, isOwn, reachesOwn(at), quoted) else null
        // Quoted code calls what an import where the `quote` is written brings in, else one where it is injected.
        val imported = importedDefined(at, at.file, at.env.imports, null).let { here ->
            if (quoted) here + importedWhereQuoted(at, placed) else here
        }
        val specialForms = specialFormsDefined(at, null)
        val indexed = if (wanted != null) {
            val known = buildList {
                addAll(own)
                imported.mapTo(this, Imported::defined)
                addAll(specialForms)
            }
            val byPrefix = indexedByPrefix(at.file, prefix, isOwn, wanted, known).filter(takes)
            offeredOnce(calledLocally(byPrefix, at.inputs.level), known, isOwn)
        } else {
            emptyList()
        }

        return buildList {
            query.mapTo(this) { visible(it, null) }
            own.mapTo(this) { visible(it, null, at.uncertain) }
            imported.mapTo(this) { (defined, _, _, arities) ->
                visible(defined, importedArities(defined.declaration.arity) { it in arities }, at.uncertain)
            }
            specialForms.mapTo(this) { visible(it, null, at.uncertain) }
            addAll(indexed)
        }
    }

    /**
     * The name index's definitions of each name starting with [prefix] in [file]'s scope that [wanted] and [own] take,
     * as [indexed] reads one name, each function once beside [known]; of another module's, only one an `import` may
     * bring in ([importableIn]).
     */
    private fun indexedByPrefix(
        file: PsiFile,
        prefix: String,
        own: (String) -> Boolean,
        wanted: (String) -> Boolean,
        known: List<Defined>,
    ): List<Defined> {
        if (prefix.isEmpty()) return emptyList()
        Probe.count(Probe.Counter.INDEX_READS_BY_PREFIX, 1)
        val names = ArrayList<String>()
        StubIndex.getInstance().processAllKeys(
            AllName.KEY,
            { name ->
                ProgressManager.checkCanceled()
                // A completion item matches by every spelling of its name, so a key is read the same way.
                if (startsWithTyped(name, prefix, file)) names.add(name)
                true
            },
            namesReached(file).scope,
        )

        val importable = importableIn(file)
        val offers = { module: String -> wanted(module) && (own(module) || importable(module)) }

        // A key may name nothing in scope, so each is read for what it defines.
        return unknown(known, names.flatMap { name -> ProgressManager.checkCanceled(); indexed(file, name, remote = false, own, offers) })
    }

    /**
     * Whether an `import` the expansion of [file] didn't reach may bring in a module's functions, by its index name: an
     * alias-named module's, as a `use` can import it; an atom-named one's only where [file], or the file that compiles
     * it ([compiledBy]), writes an `import` of it.
     */
    private fun importableIn(file: PsiFile): (String) -> Boolean {
        val imported by lazy {
            val compiledIn = when (val compiledBy = compiledBy(file)) {
                is CompiledBy.Sigil -> compiledBy.sigil.containingFile
                is CompiledBy.Modular -> compiledBy.modular.containingFile
                CompiledBy.Unfound, null -> null
            }

            setOfNotNull(file, compiledIn)
                .asSequence()
                .flatMap { SyntaxTraverser.psiTraverser(it).asSequence() }
                .onEach { ProgressManager.checkCanceled() }
                .filterIsInstance<Call>()
                .filter { Import.`is`(SyntacticCall.of(it)) }
                .flatMap { Alias.moduleNamesIn(it).orEmpty() }
                .mapNotNull(::writtenModule)
                .toList()
        }

        return { module -> Module.nonElixirAtom(module) == null || imported.any { names -> names(module) } }
    }

    private fun visible(defined: Defined, importedArities: Set<Int>?, envUncertain: Uncertain? = null): Visible =
        Visible(
            defined.declaration.name,
            defined.declaration.name,
            defined.declaration,
            defined.element,
            importedArities,
            defined.head,
            (envUncertain?.let(defined::marked) ?: defined).uncertain,
            stored = defined.stored,
        )

    /**
     * [indexed], definitions only the name index gives, as completion offers them: each of the module's own ([isOwn]);
     * of other modules', none of a name [known] or the module's own offers, one for a name several of them define, and
     * each of a name one of them defines.
     */
    private fun offeredOnce(indexed: List<Defined>, known: List<Defined>, isOwn: (String) -> Boolean): List<Visible> {
        val (own, others) = indexed.partition { defined -> defined.module?.let(isOwn) == true }
        val offered = (known + own).mapTo(HashSet()) { it.declaration.name }
        val otherModules = others.filterNot { it.declaration.name in offered }
            .groupBy { it.declaration.name }
            .values
            .flatMap { named ->
                if (named.distinctBy(Defined::module).size > 1) {
                    listOf(visible(named.first(), null).copy(indexOnly = IndexOnly.SEVERAL_MODULES))
                } else {
                    named.map { visible(it, null).copy(indexOnly = IndexOnly.ONE_MODULE) }
                }
            }

        return own.map { visible(it, null) } + otherModules
    }

    /**
     * [defined] as completion offers a module's functions: of a source module's, the preferred head of each name its
     * own clauses define, then for each other name one `defdelegate`, else a head placed at its macro's clause, else of
     * [others]; each of a `.beam`'s. With [byArity], each name and definition once, as at a capture.
     */
    private fun eachNameOnce(
        defined: List<Defined>,
        others: List<Defined> = emptyList(),
        byArity: Boolean = false
    ): List<Defined> {
        val (source, compiled) = sourceAndCompiled(defined)
        val (delegations, clauses) = source.partition { (it.declaration.declared as Declared.Source).form == Form.DELEGATION }
        val (own, placed) = clauses.partition {
            declaringDefiner(it.element, it.declaration.name, it.declaration.arity, it.declaration.capabilities.compileTime) != null
        }
        val byElement = own.associateBy { it.element }
        val calls = own.map { it.element as Call }

        val rest = listOf(delegations, placed, others).flatten()
            .map { Beside(it.declaration.name, it.declaration.arity.arityInterval(), it) }

        return eachNameOnce(calls, rest, byArity) { _, clause ->
            byElement.getValue(clause)
        } + compiled
    }

    /**
     * [defined] as a list of `name: arity` takes them: each [Defined.function] once. A `quote`'s list is read in each
     * module it is injected into, and one may define an arity, or a function, that another doesn't; and a definition that
     * an override replaces at its own arity keeps those its defaults give.
     */
    private fun eachFunctionOnce(defined: List<Defined>): List<Defined> =
        defined.groupBy(Defined::function).values.flatMap { eachNameOnce(it, byArity = true) }

    /** [defined]'s source definitions and its compiled ones, each in [defined]'s order. */
    private fun sourceAndCompiled(defined: List<Defined>): Pair<List<Defined>, List<Defined>> =
        defined.partition { it.declaration.declared is Declared.Source }

    /** The names [call] writes whose heads are known ([written]). */
    @RequiresReadLock
    override fun writtenNames(call: Call): List<WrittenName> {
        ThreadingAssertions.assertReadAccess()

        val form = DeclaringForm.shapedForm(call) ?: return emptyList()

        return written(call, form).map { (element, defined) ->
            WrittenName(element, defined.declaration.capabilities.presentation, defined.uncertain)
        }
    }

    /**
     * The form [call]'s shape writes; for a form whose macro is known only by its module ([DeclaringForm.macroModule]),
     * the form of what the call writes or injects, whatever name it writes them under, else none.
     */
    @RequiresReadLock
    override fun declaredForm(call: Call): Form? {
        val form = DeclaringForm.shapedForm(call) ?: return null
        if (DeclaringForm.macroModule(form) == null) return form
        // A name the call computes spells nothing, so where the names it spells find nothing, every name is read.
        val defined = written(call, form).map { (_, defined) -> defined }.ifEmpty {
            atOwnNode(call, readsEnv = true)?.let { ownDefined(it, null) }.orEmpty().filter { writes(call, it, head = null) }
        }

        return defined.firstNotNullOfOrNull { (it.declaration.declared as? Declared.Source)?.form }
    }

    /**
     * The exports of the copy of [call]'s module that [visible] reads after its qualifier; `null` where that copy is not
     * one module whose exports are known, or no [knownModule].
     */
    @RequiresReadLock
    override fun qualifiedExports(call: Call): QualifiedExports? {
        ThreadingAssertions.assertReadAccess()

        if (call !is Qualified) return null
        val at = at(call, readsEnv = false) ?: return null
        val exports =
            loadedCopy<ModuleExports?>(at, call.qualifier(), { it.exports }, LoadedModules::exports)

        return (exports as? ModuleExports.Present)?.let(::qualifiedExports)
    }

    /**
     * The fields of the struct the module [struct] names in its env has, as Elixir loads that module for its file; for a
     * [QuotedQualifier], those of each module it names where it is injected.
     */
    @RequiresReadLock
    override fun structFields(struct: QualifiableAlias): List<StructField>? {
        ThreadingAssertions.assertReadAccess()

        val at = at(struct, readsEnv = false) ?: return null
        if (!isOpenQuoted(at, struct)) return receiver(at, struct)?.let { definedStruct(at, it).fields }

        val quoted = quotedQualifier(at, struct) ?: return null

        return union(at, placedStructs(quoted.placements, quoted::moduleAt)).fields
    }

    /** What the module [moduleAt] reads at each of [placements] defines there. */
    private fun placedStructs(placements: List<QuotePlacement>, moduleAt: (QuotedIndex.Entry) -> String?): List<DefinedStruct> =
        placements.map { placement -> moduleAt(placement.entry)?.let { definedStruct(placement.injector, it) } ?: DefinedStruct.Unknown }

    /**
     * [structs] as one answer: each module the code is injected into may name another struct, so its fields are those of
     * any, each once, [merged], in the order they are first met. [DefinedStruct.NotStruct] only where each says so and
     * [at]'s read left no gap, and [DefinedStruct.Unknown] where none is known.
     */
    private fun union(at: At, structs: List<DefinedStruct>): DefinedStruct {
        val fields = structs.mapNotNull { it.fields }

        return when {
            fields.isNotEmpty() -> {
                val allRead = DefinedStruct.Unknown !in structs

                DefinedStruct.of(fields.flatten().groupBy { it.name }.values.map { merged(it, allRead) })
            }
            structs.isNotEmpty() && at.gaps.isEmpty() && structs.all { it == DefinedStruct.NotStruct } -> DefinedStruct.NotStruct
            else -> DefinedStruct.Unknown
        }
    }

    /**
     * The one field [same], fields of one name in several structs, are together: with neither a default nor whether it is
     * enforced where they differ in either, or where not [allRead], as a struct that can't be read may differ.
     */
    private fun merged(same: List<StructField>, allRead: Boolean): StructField {
        val first = same.first()
        val defaults = same.mapNotNull { it.default }
        val agree = allRead && same.all { it.enforced == first.enforced } &&
            (defaults.isEmpty() || defaults.size == same.size && oneKnownTerm(defaults))

        return if (agree) first else StructField(first.name, default = null, enforced = null)
    }

    override fun definedStruct(module: String, position: PsiElement): DefinedStruct {
        ThreadingAssertions.assertReadAccess()

        return at(sourceAt(position), readsEnv = false)?.let { definedStruct(it, module) } ?: DefinedStruct.Unknown
    }

    /**
     * In code a `quote` returns, `__MODULE__` is each module that expands it, so the answer is theirs together, as
     * [structFields] reads them, and [DefinedStruct.Unknown] where completion's unfinished struct at [position] stops the
     * run that would place it. A module body whose env has no module is one the
     * run never entered, as one after a call that stops it or a module that raises, so there the module is
     * [DefinedStruct.Unknown]. Where the run reached [position], or stopped before it, in code outside any module,
     * `__MODULE__` is `nil`, which defines no struct.
     */
    override fun definedStruct(position: PsiElement): DefinedStruct {
        ThreadingAssertions.assertReadAccess()

        if (enclosingQuote(position) != null) {
            val at = at(position, readsEnv = false) ?: return DefinedStruct.Unknown

            return union(at, placedStructs(placementsAt(at, position), QuotedIndex.Entry::module))
        }
        val at = at(position) ?: return DefinedStruct.Unknown

        val module = at.env.module ?: return when {
            currentModularAt(position) != null -> DefinedStruct.Unknown
            at.uncertain == null || at.uncertain == Uncertain.STOP -> DefinedStruct.NotStruct
            else -> DefinedStruct.Unknown
        }

        return definedStruct(at, module)
    }

    /**
     * Whether [module] defines a struct, as Elixir loads [module] for [at]'s file; for a source module that isn't
     * loaded, the struct [heldStruct] gives.
     */
    private fun definedStruct(at: At, module: String): DefinedStruct {
        val located = at.locateKept(module)
        val loaded = loadedCopy<ModuleStruct?>(
            at,
            located,
            { at.holder.struct(at.file, module, at.inputs) },
            LoadedModules::struct,
            ExpansionResult::structKnown,
            ExpansionResult::assumedBeyondBuild,
        )

        return definedStruct(
            loaded as? ModuleStruct.Present ?: (located as? ProjectModules.Located.Source)?.let { heldStruct(at, it) } ?: loaded
        )
    }

    /**
     * [struct] as [DefinedStruct]: one that can't be read is [DefinedStruct.Unknown], as [ModuleStruct.Unreadable] also
     * stands for a module that is not placed once or is still being read.
     */
    private fun definedStruct(struct: ModuleStruct?): DefinedStruct =
        when (struct) {
            is ModuleStruct.Present -> {
                val enforced = (struct.enforced as? Enforced.Known)?.keys

                DefinedStruct.of(struct.fields.map { StructField(it, struct.defaults[it], enforced?.contains(it)) })
            }
            ModuleStruct.Absent -> DefinedStruct.NotStruct
            ModuleStruct.Unreadable, null -> DefinedStruct.Unknown
        }

    /**
     * The struct [source]'s module held, as code at [at] reads it. Where it is that code's own module and its run stopped
     * at [at] itself, as at a struct's name with no `{` yet, or entered [at] before it stopped, as where the name's field
     * has no value yet, all it held there; where its run ended, the struct its `defstruct` recorded, as [endedRead] reads
     * it.
     */
    private fun heldStruct(at: At, source: ProjectModules.Located.Source): ModuleStruct? {
        val result = source.result ?: return null
        val stop = (result.ended as? ExpansionResult.Ended.Stopped)?.at
        if (stop != null && !result.assumedBeyondBuild && result.structRecorded &&
            isOwn(at, source, result, fromItself = false) && at.entered != null &&
            (stop.meta.origin.contains(at.range.startOffset) || at.indexed.envs.entered(at.range))
        ) {
            return LoadedModules.recorded(result.struct, result.table)
        }
        if (endedRead(at, source, fromItself = false) == EndedRead.LOADS) return null

        return result.struct as? ModuleStruct.Present
    }

    /**
     * What is read of the copy of the module [qualifier] names in [at]'s env that Elixir loads for its file, as
     * [loadedCopy] of that module reads it; `null` where it names no [knownModule].
     */
    private fun <T> loadedCopy(
        at: At,
        qualifier: PsiElement,
        compiled: (ProjectModules.Located.Compiled) -> T,
        source: (ExpansionResult) -> T,
    ): T? = knownModule(at, qualifier)?.let { loadedCopy(at, at.locate(it), compiled, source) }

    /**
     * What is read of the copy of a module, [located] as [At.locate] finds it, that Elixir loads for [at]'s file: a
     * `.beam`'s by [compiled], a source module's by [source] from its expansion where that is known, as [sourceKnown]
     * reads it, it is not [assumed], and [at] has no gap; `null` where that copy is not one module.
     */
    private fun <T> loadedCopy(
        at: At,
        located: ProjectModules.Located,
        compiled: (ProjectModules.Located.Compiled) -> T,
        source: (ExpansionResult) -> T,
        sourceKnown: (ExpansionResult) -> Boolean = ExpansionResult::definitionsKnown,
        assumed: (ExpansionResult) -> Boolean = ExpansionResult::assumed,
    ): T? = when (located) {
        is ProjectModules.Located.Compiled -> compiled(located)
        is ProjectModules.Located.Source -> known(at, located.result, sourceKnown, assumed)?.takeIf { at.gaps.isEmpty() }?.let(source)
        ProjectModules.Located.None,
        ProjectModules.Located.Assumed,
        ProjectModules.Located.Unknown,
        is ProjectModules.Located.Several -> null
    }

    /**
     * What the `import` [importCall] recorded of its `only:` keys where it ran in its module in this file: the key its
     * `invalid_import` raised for, or each key it warned of. `null` where it was not entered itself, it is in no module,
     * the expansion stopped in it, it may have run any number of times, or never, or it raised for anything else having
     * warned of no key, as it may have raised before checking them.
     */
    @RequiresReadLock
    override fun invalidImports(importCall: Call): List<InvalidImport>? {
        ThreadingAssertions.assertReadAccess()

        val at = atOwnNode(importCall) ?: return null
        if (!at.indexed.envs.entered(at.range)) return null
        val result = at.ownResult ?: return null
        val raised = (result.ended as? ExpansionResult.Ended.Raised)?.error?.takeIf { it.at.meta.origin == at.range }

        raised?.invalidImport?.let { return listOf(it.key) }

        val warned = result.warnings.filter { (warning) -> warning is Warning.InvalidImport && warning.at.meta.origin == at.range }

        return when {
            warned.any(Recorded::joinsOnly) -> null
            raised == null && !at.finished(importCall) -> null
            raised != null && warned.isEmpty() -> null
            else -> warned.map { (warning) -> (warning as Warning.InvalidImport).key }.distinct()
        }
    }

    /** [module] for [call]'s qualifier, an alias or not, read in the env [call] is entered in. */
    @RequiresReadLock
    override fun qualifiedModule(call: Qualified): QualifiedModule {
        ThreadingAssertions.assertReadAccess()

        return at(call, name = call.qualifier())?.let { module(it, call.qualifier(), member = null) } ?: QualifiedModule.Unknown
    }

    /**
     * Held where a copy of the module [alias] names loads, absent only where none does and the env it was read in is
     * known; unknown where it can't say, as where a `quote` returns [alias] and the env outside the `quote` doesn't alias
     * its head ([isOpenQuoted]), the module's expansion compiled nothing, or no expansion is read.
     * An alias a Phoenix route's module was made from names the module routed to, unknown where its routes differ in it.
     * Any other [isBodyArgument] that is absent has no name.
     * A call's qualifier is read in the env the call is entered in, as Elixir expands it, and any other alias in its own;
     * a member of `Foo.{A}` names the module `Foo` names, with `A` nested in it, read in the env `Foo` is read in, which
     * no earlier member's alias has changed.
     */
    @RequiresReadLock
    override fun module(alias: QualifiableAlias): QualifiedModule {
        ThreadingAssertions.assertReadAccess()

        val member = alias.multipleAliasesMember()
        val at = at(qualifiedCallOf(alias) ?: member?.qualifier ?: alias, name = alias) ?: return QualifiedModule.Unknown
        val routed = routeArguments(at, alias).routedModules()

        return when (routed.size) {
            0 -> module(at, alias, member).let {
                if (it is QualifiedModule.Absent && alias.isBodyArgument()) QualifiedModule.Absent(null) else it
            }
            1 -> at(alias, readsEnv = false)?.let { held(it, routed.single()) } ?: QualifiedModule.Unknown
            else -> QualifiedModule.Unknown
        }
    }

    /**
     * [module] for [qualifier], an alias or any other, read in the env at [at], where [member] is [qualifier] as a member
     * of `Foo.{A}`.
     */
    private fun module(at: At, qualifier: PsiElement, member: MultipleAliasesMember?): QualifiedModule =
        qualifierModule(at, qualifier, member)?.let { held(at, it) } ?: QualifiedModule.Unknown

    /** The call [alias] qualifies, `null` for an alias that is not a call's qualifier. */
    private fun qualifiedCallOf(alias: QualifiableAlias): Qualified? =
        (PsiTreeUtil.getParentOfType(alias, Call::class.java) as? Qualified)?.takeIf { it.qualifier() === alias }

    /** The [knownModule] [qualifier], or the [member] it is, names at [at]. */
    private fun qualifierModule(at: At, qualifier: PsiElement, member: MultipleAliasesMember?): String? =
        knownModule(at, member?.qualifier ?: qualifier)?.let { memberOf(it, qualifier, member) }

    /** The module [name] names as the [member] of `Foo.{A}` it is, [base] being `Foo`'s; [base] where it is none. */
    private fun memberOf(base: String, name: PsiElement, member: MultipleAliasesMember?): String? {
        if (member == null) return base
        val segments = multiAliasSegments(ElementLowering.lower(name)) { return null } ?: return null

        return multiAliasMember(base, segments)
    }

    /** What [at] holds of [module]. */
    private fun held(at: At, module: String): QualifiedModule =
        when (val located = at.locate(module)) {
            is ProjectModules.Located.Compiled, is ProjectModules.Located.Several -> HeldAt(at, module, located)
            is ProjectModules.Located.Source ->
                if (located.result == null) QualifiedModule.Unknown else HeldAt(at, module, located)
            ProjectModules.Located.None -> if (isUnknown(at, module, located)) QualifiedModule.Unknown else QualifiedModule.Absent(module)
            ProjectModules.Located.Assumed, ProjectModules.Located.Unknown -> QualifiedModule.Unknown
        }

    /** Where [held]'s [At] found its module. */
    @RequiresReadLock
    override fun modulars(held: QualifiedModule.Held): Set<PsiElement> {
        ThreadingAssertions.assertReadAccess()
        val heldAt = ownHeld(held)

        return modulars(heldAt.at, heldAt.module, heldAt.located)
    }

    private fun ownHeld(held: QualifiedModule.Held): HeldAt = requireNotNull(held as? HeldAt) { "$held is not the expander's" }

    /** The types [held]'s module defines where its [At] found it, in every copy where it has several. */
    @RequiresReadLock
    override fun types(held: QualifiedModule.Held, name: String, arity: ArityInterval): ModuleTypes {
        ThreadingAssertions.assertReadAccess()
        val heldAt = ownHeld(held)

        return types(heldAt.at, heldAt.module, heldAt.located, SoughtType(name, arity))
    }

    /** The type [name] at each arity [arity] holds. */
    private class SoughtType(val name: String, private val arity: ArityInterval) {
        val isBuiltin: Boolean get() = TypeBuiltins.isBuiltin(name, arity)

        operator fun contains(type: NameArity): Boolean = type.name == name && type.arity in arity

        /** Whether another source has nothing to add to [found]: it has the one arity sought. */
        fun isMetBy(found: List<TypeFound>): Boolean = arity.singleOrNull() != null && found.isNotEmpty()
    }

    @RequiresReadLock
    override fun typesOf(link: Use.Link): ModuleTypes {
        ThreadingAssertions.assertReadAccess()
        val entrance = link.entrance ?: return ModuleTypes.Partial(emptyList())
        val type = SoughtType(link.name, link.arity)

        return at(readAt(link), readsEnv = false)?.let { types(it, entrance, type) } ?: typesWithoutInputs(entrance, type)
    }

    /**
     * The module [at] is in has only the types it defines itself, none of the modules around it, as in Elixir. Where a
     * `quote` returns [at], that is each module the `quote` is injected into, which are never known to be all of them.
     */
    @RequiresReadLock
    override fun localTypes(at: PsiElement, name: String, arity: ArityInterval): ModuleTypes {
        ThreadingAssertions.assertReadAccess()
        val type = SoughtType(name, arity)
        // What a link is written in: a whole module, or anything in a `.beam`.
        val linking = UseSymbols.linkModule(at)?.takeIf { it == at || it is BeamModule }
        val source = sourceAt(at)
        val basis = basis(source, source)
        val placed = basis?.let { at(source, it, readsEnv = linking == null) }
        if (placed == null) {
            val inScope = typesWithoutInputs(linking ?: currentModularAt(at), type)

            return if (basis == null) orBuiltin(type, inScope) { indexedErlangTypes(source, type) } else inScope
        }
        val inScope = when {
            linking != null -> types(placed, linking, type)
            enclosingQuote(at) != null -> typesWhereQuoted(placed, type)
            else -> ownTypes(placed, at, type)
        }

        return orBuiltin(type, inScope) { types(placed, ERLANG, placed.locate(ERLANG), type).found }
    }

    /** [inScope], with `:erlang`'s ([ofErlang]), which always has a built-in [type], at each arity it doesn't settle. */
    private inline fun orBuiltin(type: SoughtType, inScope: ModuleTypes, ofErlang: () -> List<TypeFound>): ModuleTypes {
        if (type.isMetBy(inScope.found) || !type.isBuiltin) return inScope
        val builtin = ofErlang()
        val found = inScope.found.withOtherArities(builtin)

        return if (inScope is ModuleTypes.Known && builtin.isNotEmpty()) ModuleTypes.Known(found) else ModuleTypes.Partial(found)
    }

    /** The [type]s of each module [entrance] is asked about as ([modules]), else those it writes. */
    private fun types(at: At, entrance: PsiElement, type: SoughtType): ModuleTypes {
        val modules = modules(entrance, named = null, at).ifEmpty { return writtenIn(entrance as? Call, type) }

        return joined(modules.map { module -> types(at, module, at.locate(module), type) })
    }

    /** The [type]s of the module the code at [element], which [at] places, is in. */
    private fun ownTypes(at: At, element: PsiElement, type: SoughtType): ModuleTypes {
        val module = at.env.module
        if (at.uncertain != null) {
            // The run may never have entered the body [element] is in, whose env is then that of the code around it.
            val modular = currentModularAt(element)
            if (modular != null && module !in indexNames(modular).map(Module::atom)) return writtenIn(modular, type)
        }

        return module?.let { typesInBody(at, it, at.ownResult, type) } ?: ModuleTypes.Partial(emptyList())
    }

    /** The [type]s of each module the code a `quote` returns, which [at] is in, is expanded in. */
    private fun typesWhereQuoted(at: At, type: SoughtType): ModuleTypes =
        ModuleTypes.Partial(
            joined(
                placements(at, at.range).mapNotNull { placement ->
                    placement.entry.module?.let { module ->
                        typesInBody(placement.injector, module, resultIn(placement.injector, module), type)
                    }
                },
            ).found,
        )

    /** The [type]s of [module], which [at]'s file writes, as its own code finds them: in the run [definedIn] reads. */
    private fun typesInBody(at: At, module: String, current: ExpansionResult?, type: SoughtType): ModuleTypes =
        types(at, module, lastComplete(at, module, current) ?: ProjectModules.Located.Source(at.file, current), type)

    /** The [type]s a `.beam`'s [modular] defines, or a source one's file writes. */
    private fun typesWithoutInputs(modular: PsiElement?, type: SoughtType): ModuleTypes {
        if (modular !is BeamModule) return writtenIn(modular as? Call, type)

        return ModuleTypes.Partial(
            modules(modular, named = null, at = null).flatMap { module ->
                defined(modular, type).map { TypeFound(module, it.name, it.arity, it) }
            },
        )
    }

    /** With no SDK inputs, the [type]s of each `:erlang` `.beam` that loads for [element]'s file; none in dumb mode. */
    private fun indexedErlangTypes(element: PsiElement, type: SoughtType): List<TypeFound> {
        val file = indexReadIn(element) ?: return emptyList()
        val loaded = GlobalSearchScope.filesScope(file.project, ProjectModules.getInstance(file.project).loadedFrom(file, ERLANG))

        return NameIndex.modulars(file.project, loaded, Module.indexName(ERLANG))
            .filterIsInstance<BeamModule>()
            .flatMap { typesWithoutInputs(it, type).found }
    }

    /** The [type]s [modular] writes in its file, where no run says what it defines. */
    private fun writtenIn(modular: Call?, type: SoughtType): ModuleTypes {
        val file = modular?.let(::indexReadIn) ?: return ModuleTypes.Partial(emptyList())

        val modules = indexNames(modular).mapNotNull(Module::atom)
        // No index has a module whose name has no value.
        if (modules.isEmpty()) return written(null, NameIndex.types(modular).filter { it.nameArity in type }, type) { listOf(modular) }

        return joined(modules.map { module -> written(module, file, type) })
    }

    /** What each of [types] found, once each; known where each of them is. */
    private fun joined(types: List<ModuleTypes>): ModuleTypes {
        val found = types.flatMap(ModuleTypes::found).distinctBy { it.element to it.arity }

        return if (types.isNotEmpty() && types.all { it is ModuleTypes.Known }) ModuleTypes.Known(found) else ModuleTypes.Partial(found)
    }

    private fun types(at: At, module: String, located: ProjectModules.Located, type: SoughtType): ModuleTypes =
        when (located) {
            is ProjectModules.Located.Compiled -> types(at, module, located, type)
            is ProjectModules.Located.Source -> types(at, module, located, type)
            is ProjectModules.Located.Several ->
                joined(
                    at.reads.locateEach(at.file, located, module, at.inputs)
                        .map { copy -> if (copy == null) ModuleTypes.Partial(emptyList()) else types(at, module, copy, type) },
                )
            ProjectModules.Located.None, ProjectModules.Located.Assumed, ProjectModules.Located.Unknown ->
                ModuleTypes.Partial(emptyList())
        }

    private fun defined(beam: BeamModule, type: SoughtType): List<BeamTypeDefinition> =
        beam.typeDefinitions().filter { NameArity(it.name, it.arity) in type }

    /** The [type]s the `.beam` defines, each declared at the attached source's typespec, else at the `.beam`'s definition. */
    private fun types(at: At, module: String, located: ProjectModules.Located.Compiled, type: SoughtType): ModuleTypes {
        val beam = compiledModule(at, located, module)?.takeIf(BeamModule::typesRead)
            ?: return located.source?.let { written(module, it, type) } ?: ModuleTypes.Partial(emptyList())
        val defined = defined(beam, type).ifEmpty { return ModuleTypes.Known(emptyList()) }
        val written = located.source?.let { typesWritten(it, module, type) }.orEmpty().map { found(module, it) }.groupBy(TypeFound::arity)

        return ModuleTypes.Known(defined.flatMap { written[it.arity] ?: listOf(TypeFound(module, it.name, it.arity, it)) })
    }

    /**
     * The [type]s in [located]'s bag when its body ends, each declared at the typespec that writes it, else at the call
     * whose output injects it.
     */
    private fun types(at: At, module: String, located: ProjectModules.Located.Source, type: SoughtType): ModuleTypes {
        val result = located.result ?: return written(module, located.file, type)
        val declaring = result.attributes.types.filter { it.nameArity in type }.map { head ->
            val sought = sought(head, QuotedHead.Kind.TYPE, result.module)

            placement(at.reads, located.file, head.at, head.injected, sought, declares = TypeElement::`is`)
                ?.let { TypeFound(result.module, head.nameArity.name, head.nameArity.arity, it.call) }
        }
        val found = declaring.filterNotNull().distinct()
        val known = result.definitionsKnown && !result.assumed && result.attributes.typesKnown && null !in declaring

        return when {
            known -> ModuleTypes.Known(found)
            type.isMetBy(found) -> ModuleTypes.Partial(found)
            else -> ModuleTypes.Partial(found.withOtherArities(written(module, located.file, type).found))
        }
    }

    /** The [type]s [file] writes for [module], as where the expander stops above them, which may not be all of them. */
    private fun written(module: String, file: ElixirFile, type: SoughtType): ModuleTypes =
        written(module, typesWritten(file, module, type), type) {
            NameIndex.modulars(file.project, GlobalSearchScope.fileScope(file), Module.indexName(module)).filterIsInstance<Call>()
        }

    /** The [type]s [module], which [modulars] write, has by [types], and with no `t/0` there, the `defprotocol`s of them that define it. */
    private fun written(module: String?, types: List<WrittenType>, type: SoughtType, modulars: () -> List<Call>): ModuleTypes {
        val written = types.map { found(module, it) }
        val (name, arity) = Protocol.DEFAULT_TYPE
        if (Protocol.DEFAULT_TYPE !in type || written.any { it.arity == arity }) return ModuleTypes.Partial(written)
        val protocols = modulars().filter(Protocol::`is`).map { TypeFound(module, name, arity, it) }

        return ModuleTypes.Partial(written + protocols)
    }

    private fun typesWritten(file: ElixirFile, module: String, type: SoughtType): List<WrittenType> =
        NameIndex.types(file, Module.indexName(module)).named(type.name).filter { it.nameArity in type }

    private fun found(module: String?, type: WrittenType): TypeFound =
        TypeFound(module, type.nameArity.name, type.nameArity.arity, type.call)

    private fun modulars(at: At, module: String, located: ProjectModules.Located): Set<PsiElement> =
        when (located) {
            is ProjectModules.Located.Compiled ->
                located.source?.let { modulars(at, module, GlobalSearchScope.fileScope(it)) }
                    ?: setOfNotNull(compiledModule(at, located, module))
            is ProjectModules.Located.Source -> modulars(at, module, GlobalSearchScope.fileScope(located.file))
            is ProjectModules.Located.Several ->
                at.locateEach(located, module).flatMapTo(LinkedHashSet()) { modulars(at, module, it) }
            ProjectModules.Located.None, ProjectModules.Located.Assumed, ProjectModules.Located.Unknown ->
                error("$module is not held: $located")
        }

    /** The modulars, nested ones included, that [scope], one file, defines of [module], from its stubs. */
    private fun modulars(at: At, module: String, scope: GlobalSearchScope): Set<PsiElement> =
        NameIndex.modulars(at.file.project, scope, Module.indexName(module)).toCollection(LinkedHashSet<PsiElement>())

    /**
     * The module [located]'s `.beam` compiles of [module], from its stub as the index reads it, as the walk does, held on
     * the `.beam`'s file until the `.beam` changes.
     */
    private fun compiledModule(at: At, located: ProjectModules.Located.Compiled, module: String): BeamModule? {
        val beam = PsiManager.getInstance(at.file.project).findFile(located.beam)
        val modulars = if (beam == null) {
            compiledModulars(at, located, module)
        } else {
            // A `.beam` rewritten in place keeps its `PsiFile`, reloading only its stubs.
            CachedValuesManager.getCachedValue(beam, modularsByModule) {
                CachedValueProvider.Result.create(ConcurrentHashMap<String, Set<PsiElement>>(), beam.virtualFile)
            }.getOrPut(module) { compiledModulars(at, located, module) }
        }

        return modulars.singleOrNull() as? BeamModule
    }

    private fun compiledModulars(at: At, located: ProjectModules.Located.Compiled, module: String): Set<PsiElement> {
        Probe.count(Probe.Counter.MODULE_LOOKUPS, 1)

        return modulars(at, module, GlobalSearchScope.fileScope(at.file.project, located.beam))
    }

    /** A copy of [module] held where [at] [located] it. */
    private class HeldAt(val at: At, val module: String, val located: ProjectModules.Located) : QualifiedModule.Held() {
        override val uncertain: Uncertain? get() = at.uncertain
    }

    private fun qualifiedExports(present: ModuleExports.Present): QualifiedExports {
        val deprecated = (present.deprecated as? Deprecations.Known)?.reasons.orEmpty()
        fun export(nameArity: NameArity, macro: Boolean) = QualifiedExports.Export(nameArity, macro, nameArity in deprecated)

        return QualifiedExports(
            present.macros.map { export(it, macro = true) } + present.functions.map { export(it, macro = false) },
            present.hasInfo,
            present.hasInfo && ModuleExports.adds(ModuleExports.BEHAVIOUR_INFO) { present.behaviour },
        )
    }

    @RequiresReadLock
    override fun routeArguments(node: PsiElement): Set<RouteArgument> {
        ThreadingAssertions.assertReadAccess()

        return at(node, readsEnv = false)?.let { routeArguments(it, node) }.orEmpty()
    }

    @RequiresReadLock
    override fun calledByName(atom: ElixirAtom): List<NamedFunction> {
        ThreadingAssertions.assertReadAccess()

        val name = quotedAtomValue(atom) ?: return emptyList()

        // A name computed from the atom, as `Enum.join(["fetch", name], "_")` is, is tied to it too, but isn't what it says.
        return atOwnNode(atom)?.expansion?.calledAt(atom.textRange).orEmpty().filter { it.name == name }
    }

    @RequiresReadLock
    override fun capturedBeside(atom: ElixirAtom): List<NamedFunction> {
        ThreadingAssertions.assertReadAccess()

        val name = quotedAtomValue(atom) ?: return emptyList()

        return atOwnNode(atom)?.expansion?.capturedBeside(atom.textRange, name).orEmpty().toList()
    }

    /** What [node] is to each route made of it, in every module the file's expansion compiled. */
    private fun routeArguments(at: At, node: PsiElement): Set<RouteArgument> =
        if (at.entered == null) emptySet()
        else ProjectModules.results(at.expansion).flatMapTo(HashSet()) { it.routeArguments[node.textRange].orEmpty() }

    /**
     * The value [read] takes where its file's expansion logged it: the reads whose `@` has [read]'s range as its origin,
     * in every module the expansion compiled, as one body such as a `defimpl` for several types compiles to several.
     * Code a macro or an `unquote` injects has the origin of that call, so its reads land on no `@` of its own. One value
     * where every such read holds the same term, `null` where they differ, one is unknown, or none was logged.
     */
    @RequiresReadLock
    override fun attributeValue(read: AtOperation): OtpErlangObject? {
        ThreadingAssertions.assertReadAccess()

        val at = atOwnNode(read) ?: return null

        val values = ProjectModules.results(at.expansion)
            .flatMap { it.attributes.reads }
            .filter { it.at.meta.origin == at.range }
            .toList()
            .map { it.value.otp() ?: return null }

        return values.firstOrNull()?.takeIf { oneKnownTerm(values) }
    }

    /**
     * The heads of [name] that [modular]'s table logged and that a later definition replaced
     * ([DefinitionTable.replaced]), each declared where [defined] declares a head, in the copy of each module [modular]
     * is, asked as [module], that its file loads, where that is source. `null` where it can't answer: [modular] is no
     * call, nothing is expanded, the copy names no module, or one of its modules isn't located as source or its
     * expansion didn't compile it.
     */
    @RequiresReadLock
    override fun replaced(modular: PsiElement, module: String?, name: String): List<Found>? {
        ThreadingAssertions.assertReadAccess()

        val call = modular as? Call ?: return null
        val at = atOwnNode(call) ?: return null
        val modules = modules(call, module, at).ifEmpty { return null }

        return modules.flatMap { atom ->
            val source = at.locate(atom) as? ProjectModules.Located.Source ?: return null
            val result = source.result ?: return null

            result.table.replaced(name).flatMap { (nameArity, heads) ->
                val use = Use.link(call, call, name, nameArity.arity)

                heads.mapNotNull { (kind, defaults, head) ->
                    defined(at, source.file, result, nameArity, kind, defaults, head, heads.map { it.head })
                        ?.let { found(heldOnly(it, name, use.arity, remote = false), use, envUncertain = null) }
                }
            }
        }
    }

    /** Whether [call] writes or injects [defined]: as [head] where one is given, else under any name. */
    private fun writes(call: Call, defined: Defined, head: PsiElement?): Boolean =
        defined.injectedBy == call || defined.element == call && (head == null || defined.written == head)

    /**
     * For each name [call] writes with [form] ([DeclaringForm.writtenName]), the name and the head its module's table
     * holds of it, matched by the call that writes or injects it, a stopped module's as its table stood at the stop; for
     * one the table doesn't hold, as past a stop or with no env reached, the name index's head at the call, marked
     * [Uncertain.INDEX], where a module holds it: not a `quote`'s.
     */
    private fun written(call: Call, form: Form): List<Pair<PsiElement, Defined>> {
        if (call.containingFile !is ElixirFile) return emptyList()
        val at by lazy(LazyThreadSafetyMode.NONE) { atOwnNode(call, readsEnv = true) }
        val indexFile = indexReadIn(call)

        return Declarations.of(form, call, ResolveState.initial()).mapNotNull { spelled ->
            val declaration = spelled.declaration ?: return@mapNotNull null
            val head = DeclaringForm.head(call, form, declaration.name, declaration.arity) ?: return@mapNotNull null
            val element = DeclaringForm.writtenName(call, form, head) ?: return@mapNotNull null
            val writes = { defined: Defined -> writes(call, defined, head) }
            val defined = at?.let { ownDefined(it, declaration.name) }.orEmpty().firstOrNull(writes)
                ?: indexFile?.let { file -> ownIndexed(file, declaration.name).firstOrNull { it.module != null && writes(it) } }

            defined?.let { element to it }
        }
    }

    /**
     * Where a use is, as its file's expansion saw it, what each receiver it reached expanded to, the [lowering] of the
     * use's file, and why [env] may not be the env Elixir expands the use in, [uncertain], `null` where it is
     * or the use doesn't read it ([readsEnv]). The file is expanded ([expansion]) only once one of these is read.
     *
     * A use in a template is where [file] compiles the template: [range] is there, [template] is how the use is read,
     * and [templateLowering] the lowering of the template's own file, which no expansion enters.
     *
     * @property reads how it reads other modules' copies and `.beam`s' mirrors
     * @property gaps why a lookup from here could not say a name is missing, [uncertain] first, then in the order met
     */
    private class At(
        val file: ElixirFile,
        val range: TextRange,
        val inputs: ProjectModules.Inputs,
        val holder: ProjectModules,
        index: Lazy<ProjectModules.Indexed>,
        readsEnv: Boolean,
        val reads: Reads,
        val template: TemplateRun.Reading.In? = null,
        private val templateLowering: Lazy<Lowering>? = null,
        private val injectorFiles: MutableMap<String, Set<ElixirFile>> = HashMap(),
    ) {
        val indexed: ProjectModules.Indexed by index

        /** What the expansion recorded of the nodes of the use's file; `null` in a template. */
        val entered: ProjectModules.Indexed? get() = if (template == null) indexed else null
        private val placed by lazy(LazyThreadSafetyMode.NONE) { template?.placed ?: indexed.envs.placed(range) }
        val expansion: FileExpansion get() = indexed.expansion
        val env: Env get() = placed.env
        val lowering: Lowering get() = templateLowering?.value ?: indexed.lowering
        val uncertain: Uncertain? = if (readsEnv) placed.uncertain else null
        val gaps: MutableSet<Uncertain> = LinkedHashSet<Uncertain>().apply { uncertain?.let(::add) }

        /** The result of the module [env] is in; `null` outside a module. */
        val ownResult: ExpansionResult?
            get() = if (template != null) template.run.result else indexed.resultAt(range, env)

        /** This reading for the node at [range] of the use's file; a template's keeps its own range, whichever node. */
        fun at(range: TextRange): At =
            At(
                file,
                if (template == null) range else this.range,
                inputs,
                holder,
                lazyOf(indexed),
                readsEnv = true,
                reads,
                template,
                templateLowering,
                injectorFiles,
            )

        /** The files [QuoteInjectors] finds for [module], searched for once in a lookup, whichever nodes it reads [at]. */
        fun injectorFiles(module: String): Set<ElixirFile> =
            injectorFiles.getOrPut(module) { QuoteInjectors.files(file.project, Module.indexName(module)) }

        /** Records [uncertain] as a gap, and finds nothing. */
        fun gap(uncertain: Uncertain): List<Nothing> {
            gaps.add(uncertain)

            return emptyList()
        }

        /**
         * Whether [file]'s expansion [finished][EnvIndex.finished] [element], so it knows whether [element]'s module defines
         * what it declares: never for one in another file.
         */
        fun finished(element: PsiElement): Boolean =
            element.containingFile == file && indexed.envs.finished(element.textRange)

        /**
         * Where [module] is, as [file]'s expansion sees it; where [reads] finds it not held yet, unknown, with a
         * [Uncertain.MODULE] gap.
         */
        @RequiresReadLock
        fun locate(module: String): ProjectModules.Located = located(reads.locate(file, module, inputs))

        /** [locate], a computed expansion kept for later asks. */
        @RequiresReadLock
        fun locateKept(module: String): ProjectModules.Located = located(reads.locateKept(file, module, inputs))

        private fun located(held: ProjectModules.Located?): ProjectModules.Located =
            held ?: ProjectModules.Located.Unknown.also { gap(Uncertain.MODULE) }

        /** Each of [several]'s copies of [module], as [locate] finds one; one [reads] finds not held yet is a [Uncertain.MODULE] gap. */
        @RequiresReadLock
        fun locateEach(several: ProjectModules.Located.Several, module: String): List<ProjectModules.Located> =
            reads.locateEach(file, several, module, inputs).also { if (null in it) gap(Uncertain.MODULE) }.filterNotNull()
    }

    /**
     * What an element is read on: its file expanded with [inputs], or, in a template, how [template] reads it; neither
     * where what compiles the template isn't held yet, so that nothing is known there.
     */
    private class Basis(val inputs: ProjectModules.Inputs?, val template: TemplateRun.Reading.In? = null)

    /**
     * What [element] is read on, where [name] is what is read there, [inTag] or not, as [TemplateRun.reading] takes them;
     * `null` where its file's SDK gives no inputs, and in a template no run compiles, or whose own Elixir may change what
     * is read there.
     */
    private fun basis(element: PsiElement, name: PsiElement?, inTag: Boolean = false): Basis? {
        val file = element.containingFile as? ElixirFile ?: return null

        return when (val answer = SdkInputs.getInstance(file.project).inputsFor(file)) {
            is SdkInputs.Answer.Ready -> Basis(answer.inputs)
            SdkInputs.Answer.Template ->
                when (val reading = TemplateRun.reading(element, KeyAtom.injectedSigil(element), name, inTag)) {
                    is TemplateRun.Reading.In -> Basis(reading.run.inputs, reading)
                    TemplateRun.Reading.NotHeld -> Basis(inputs = null)
                    TemplateRun.Reading.NotCompiled, TemplateRun.Reading.ChangedByTemplate -> null
                }
            else -> null
        }
    }

    private fun at(element: PsiElement, basis: Basis, readsEnv: Boolean): At? {
        val file = element.containingFile as? ElixirFile ?: return null
        if (DumbService.isDumb(file.project)) return null
        val holder = ProjectModules.getInstance(file.project)
        val inputs = basis.inputs ?: return null
        val mayExpand = ExpanderThreads.mayExpand()
        val through = if (mayExpand && reads === Computing) reads else HeldOnly(ExpanderWarmUp.askedIn(element))

        basis.template?.let { reading ->
            val run = reading.run
            val lowering = lazy(LazyThreadSafetyMode.NONE) { Lowering.held(file, inputs.level) }

            return At(run.file, run.range, inputs, holder, lazyOf(run.indexed), readsEnv, through, reading, lowering)
        }

        val index =
            if (mayExpand) lazy(LazyThreadSafetyMode.NONE) { Computing.indexed(file, inputs) }
            else lazyOf(through.indexed(file, inputs) ?: return null)

        return At(file, element.textRange, inputs, holder, index, readsEnv, through)
    }

    /** [element]'s [At] on its [basis], where [name] is what is read there; `null` where there is none or no [At]. */
    private fun at(element: PsiElement, readsEnv: Boolean = true, name: PsiElement = element): At? =
        basis(element, name)?.let { at(element, it, readsEnv) }

    /** [at], for what the expansion recorded of [element]'s own node; `null` also in a template. */
    private fun atOwnNode(element: PsiElement, readsEnv: Boolean = false): At? =
        at(element, readsEnv)?.takeIf { it.entered != null }

    /**
     * A declaration, the PSI that declares it, the module whose definitions it is, and the delegation its head makes.
     *
     * @property written the head written for it, as [Head.written] is, `null` where nothing written declares it
     * @property module the module's index name (`Module.indexName`), as [Head.module] has it, `null` for a `quote`'s, whose
     *   module is the one its code is injected into
     * @property injectedBy the call whose evaluated output injected it into [module], as written in [module]'s file
     * @property uncertain why it may not be a definition Elixir has, `null` where it is
     * @property injected whether a macro's output injected it, rather than its module's own body writing it, though
     *   [injectedBy] may not be found
     * @property recordedDoc the doc its expansion recorded for it, `null` where none is known
     * @property stored each head Elixir stored for it at [element], where a macro's output injected it
     */
    private data class Defined(
        val declaration: Declaration,
        val element: PsiElement,
        val written: PsiElement?,
        val module: String?,
        val injectedBy: Call?,
        val delegation: DefinitionTable.Delegation? = null,
        val uncertain: Uncertain? = null,
        val injected: Boolean = false,
        val recordedDoc: RecordedDoc? = null,
        val stored: List<StoredHead> = emptyList(),
        val namedBy: ElixirAtom? = null,
    ) {
        /** The call that places it in [module], as [Head.placedBy] is: itself where its module's own body writes it. */
        val placedBy: Call? get() = if (injected) injectedBy else element as? Call

        /** Its head, which tells apart the heads of a list of `defdelegate` heads, and the modules one macro's output declares it in. */
        val head: Head
            get() = Head(written, module, placedBy, declaration.name, declaration.arity, stored.maxOfOrNull { it.head.arguments.orEmpty().size }, namedBy)

        fun marked(uncertain: Uncertain): Defined = copy(uncertain = this.uncertain ?: uncertain)

        /** Its module, name and declared arity. */
        val function: Triple<String?, String, ArityKnowledge> get() = Triple(module, declaration.name, declaration.arity)

        /** Whether [other] is a definition of the same name in the same module that takes one of the arities it does. */
        fun overlaps(other: Defined): Boolean =
            module == other.module && declaration.sameFunction(other.declaration) == SameFunction.YES

        /** Its declaration and the PSI declaring it, which the exports or copies answered by one written head share. */
        val declaredAt: Pair<PsiElement, Declaration> get() = element to declaration

        /**
         * [declaredAt], the atom that names it, as one clause of a macro defines a function for each atom it is given,
         * and what it delegates to, as one `defdelegate` in a `quote` may delegate to another module in each that
         * injects it.
         */
        val foundAt: List<Any?> get() = listOf(element, declaration, namedBy, delegation)
    }

    /**
     * A declaration reached for a use.
     *
     * @property paths the `import` calls crossed, outermost first
     * @property delegations the `defdelegate` calls crossed, from the use outward
     * @property heads the arity each of [delegations] declares in its head
     * @property through the head of the first of [delegations], the one the use reached itself
     * @property searched the name looked up where it was found
     * @property named whether everything but the arity fits through every head crossed: each name, and [imported]
     * @property imported whether each `import` crossed that leaves out some of a definition's arities brings it in at
     *   the arity reaching it, which a use with no name needs as well
     * @property remote whether a remote call reaches it, which a private definition refuses
     * @property arities the arities of [defined] that the `import` crossed brings in, `null` where none was crossed
     * @property unrequired whether a remote call reaches it from where its module isn't required, which a macro refuses
     * @property countUndecided whether its declared arities don't say which argument counts it takes
     */
    private data class Reached(
        val defined: Defined,
        val reach: Reach,
        val paths: List<Call>,
        val delegations: List<Call>,
        private val heads: List<ArityKnowledge>,
        val through: Head?,
        private val searched: String?,
        private val named: Boolean,
        private val imported: Boolean,
        private val remote: Boolean,
        val arities: Set<Int>? = null,
        private val unrequired: Boolean = false,
        private val countUndecided: Boolean = false,
    ) {
        /** The name the use reached it by: that of the delegation [through] which it did, else its own. */
        val usedName: String get() = through?.name ?: defined.declaration.name

        /** The arity the use reached it at: that of the first delegation crossed, else its own. */
        val calledArity: ArityKnowledge get() = heads.firstOrNull() ?: defined.declaration.arity

        /** A copy with its definition marked [uncertain] unless it already is. */
        fun marked(uncertain: Uncertain): Reached = copy(defined = defined.marked(uncertain))

        /**
         * Whether it takes [arity] arguments, one count of them where it may be several, through each `import` and
         * `defdelegate` head crossed, whether or not Elixir lets the caller make the call.
         */
        fun takes(arity: ArityInterval): Boolean =
            Applicability.of(defined.declaration, defined.declaration.name, imported, arity, heads, remote = false)
                ?.admitted == true

        /** As the walk decides it, where behind a delegation the name it calls is the name looked up. */
        fun applicability(use: Use): Applicability? =
            when (use) {
                is Use.Named -> applicability(use.name, use.arity)
                is Use.AnyName -> Applicability.ofAnyName(defined.declaration, searched, imported, use.arity, heads)
                is Use.Specified -> applicability(use.name, use.arity)
                is Use.Remote -> applicability(use.name, use.arity)
                is Use.Tag -> applicability(use.name, use.arity)
                is Use.Link -> applicability(use.name, use.arity)
            }

        /**
         * How it applies at a use of [name]. It is reached remotely where the use is remote or the step to it is, as to
         * what a delegation calls.
         */
        private fun applicability(name: String, arity: ArityInterval): Applicability? =
            Applicability.of(defined.declaration, searched ?: name, named, arity, heads, remote, unrequired)
                .let { if (it == Applicability.WRONG_ARITY && countUndecided) Applicability.OPAQUE else it }

        /** [target], which this delegation [head], written by [element] with [headArity], calls. */
        fun to(target: Reached, element: Call, head: Head, headArity: ArityKnowledge): Reached =
            Reached(
                defined.uncertain?.let(target.defined::marked) ?: target.defined,
                if (reach.held && target.reach.remote) Reach.DELEGATION_TARGET else Reach.UNHELD_DELEGATION_TARGET,
                paths + target.paths,
                listOf(element) + target.delegations,
                listOf(headArity) + target.heads,
                through ?: head,
                target.searched,
                named && target.named,
                imported && target.imported,
                target.remote,
            )
    }

    /** [heldOnly], and what it reaches when it delegates. */
    private fun held(at: At, defined: Defined, name: String?, arity: ArityInterval, remote: Boolean, crossed: Set<Head>): List<Reached> =
        andDelegated(at, heldOnly(defined, name, arity, remote), arity, crossed)

    /**
     * [defined], which its module holds, looked up there as [name] at [arity]: through the call whose output injected
     * it, as [Reach.USE], or else as [Reach.OWN].
     */
    private fun heldOnly(defined: Defined, name: String?, arity: ArityInterval, remote: Boolean): Reached {
        val reach = if (defined.injected) Reach.USE else Reach.OWN

        return reached(defined, reach, listOfNotNull(defined.injectedBy), name, arity, remote)
    }

    /** The definitions of [name], or of every name when it is `null`, in the module body [at] is in. */
    private fun ownDefined(at: At, name: String?): List<Defined> {
        val module = at.env.module ?: return emptyList()

        return definedIn(at, module, at.ownResult, name)
    }

    /**
     * The definitions of [name], or of every name when it is `null`, that the code of [module], which [at]'s file writes,
     * reaches in it: [current]'s, its run's, but where a raise left them unknown, its last complete run's, where one is kept.
     */
    private fun definedIn(at: At, module: String, current: ExpansionResult?, name: String?): List<Defined> =
        lastComplete(at, module, current)?.let { definedInSource(at, it, name, arity = null, fromItself = true) }
            ?: definedInBody(at, current, name)

    /** [module]'s last complete run, where a raise left what [current], its run in [at]'s file, defines unknown and one is kept. */
    private fun lastComplete(at: At, module: String, current: ExpansionResult?): ProjectModules.Located.Source? =
        if (current == null || current.cutShort) {
            (at.locate(module) as? ProjectModules.Located.Source)?.takeIf { it.lastComplete }
        } else {
            null
        }

    /**
     * The definitions written in [element]'s own body, the innermost `quote` or modular holding it, of each name [named]
     * takes, as the name index holds them, each [Uncertain.INDEX]: what that body writes where nothing places it, as
     * where its file doesn't parse, no module uses its `quote`, or its module raised at its head. The names are those the
     * body's statements declare.
     */
    private fun ownBodyDefined(element: PsiElement, named: (String) -> Boolean): List<Defined> =
        enclosingQuoteOrModular(element)?.let { bodyDefined(it, named) }.orEmpty()

    /**
     * The definitions written in [body]'s own body, a `quote`'s or a modular's, of each name [named] takes, as
     * [ownBodyDefined] reads them.
     */
    private fun bodyDefined(body: Call, named: (String) -> Boolean): List<Defined> {
        val file = indexReadIn(body) ?: return emptyList()
        val written = body.inOriginalFile()
        val names = NameIndex.of(body).named(null).mapNotNullTo(LinkedHashSet()) { it.declaration.name.takeIf(named) }

        return names.flatMap { name ->
            ProgressManager.checkCanceled()

            ownIndexed(file, name).filter { enclosingQuoteOrModular(it.element) == written }
        }
    }

    /** The definitions of [name] in [body], a module's, where what it defines is known. */
    private fun definedInBody(at: At, body: ExpansionResult?, name: String?): List<Defined> =
        known(at, body, ExpansionResult::ownDefinitionsKnown)?.let { defined(at, at.file, it, name) }.orEmpty()

    /** What [imports] of [name] reach, each through its `import` call in [file]. */
    private fun imported(
        at: At,
        file: ElixirFile,
        imports: List<Env.Imports>,
        name: String?,
        arity: ArityInterval,
        crossed: Set<Head>,
    ): List<Reached> =
        importedDefined(at, file, imports, name).flatMap { (defined, reach, call, arities) ->
            val reached = reached(defined, reach, listOfNotNull(call), name, arity, remote = false, arities)

            andDelegated(at, reached, arity, crossed)
        }

    /**
     * A definition an import brings in, how, the `import` call that brings it in, if any, and the [arities] of it that
     * the import brings in.
     */
    private data class Imported(val defined: Defined, val reach: Reach, val call: Call?, val arities: Set<Int>) {
        fun marked(uncertain: Uncertain): Imported = copy(defined = defined.marked(uncertain))
    }

    /** The definitions [imports] bring in of [name], or of every name when it is `null`. */
    private fun importedDefined(at: At, file: ElixirFile, imports: List<Env.Imports>, name: String?): List<Imported> =
        imports.flatMap { entry ->
            val aritiesByName = NameIndex.of(entry).named(name).groupBy({ it.name }, { it.arity })
            if (aritiesByName.isEmpty()) return@flatMap emptyList()
            // An `import` a macro's output added is reached through the call that injected it.
            val call = entry.injectedBy?.let { injectingCall(file, it) } ?: entry.origin?.let { importCall(file, it) }
            // The `Kernel` import a `defprotocol` builds has the `defprotocol`'s origin, and no `import` call names it.
            val reach = if (call == null && entry.module == KERNEL) Reach.IMPLICIT_IMPORT else Reach.IMPORT

            aritiesByName.flatMap { (imported, arities) ->
                ofModule(at, entry.module, imported)
                    .filter { bringsIn(it, arities) }
                    .map { Imported(it, reach, call, arities.toSet()) }
            }
        }

    /** `Kernel.SpecialForms`, which no env lists, as Elixir imports it everywhere. */
    private fun specialForms(at: At, name: String?, arity: ArityInterval): List<Reached> =
        specialFormsDefined(at, name).flatMap {
            andDelegated(at, reached(it, Reach.IMPLICIT_IMPORT, emptyList(), name, arity, remote = false), arity, emptySet())
        }

    /**
     * `Kernel.SpecialForms`' macros named [name], or of every name when it is `null`, at the arities Elixir takes each
     * at, which its declared arities leave out. Its `__info__/1` and `module_info/0,1` are the compilers' functions,
     * called only as a remote.
     */
    private fun specialFormsDefined(at: At, name: String?): List<Defined> =
        ofModule(at, SPECIAL_FORMS, name).filter { it.declaration.capabilities.compileTime }.map { defined ->
            val arity = specialFormCallArity(defined.declaration.name) { at.inputs.level } ?: return@map defined

            defined.copy(declaration = defined.declaration.copy(arity = arity))
        }

    /**
     * [module]'s definitions of [name], as a remote call reaches them, and with [imports] what the env at the end of
     * its body imports, which a delegation's target module also looks up.
     */
    private fun inModule(
        at: At,
        module: String,
        name: String?,
        arity: ArityInterval,
        imports: Boolean,
        crossed: Set<Head>,
        remote: Boolean = true,
        located: ProjectModules.Located = at.locate(module),
    ): List<Reached> {
        ProgressManager.checkCanceled()

        val own = definedIn(at, located, module, name, arity.takeIf { remote }, fromItself = !remote)
            .flatMap { held(at, it, name, arity, remote, crossed) }
        val source = located as? ProjectModules.Located.Source ?: return own
        val result = source.result?.takeIf { imports } ?: return own
        val body = bodyEnv(result) ?: return own.also { at.gap(Uncertain.MODULE) }

        return own + imported(at, source.file, body.imports, name, arity, crossed)
    }

    /**
     * [reached], looked up at [arity], and what it reaches when it delegates ([throughDelegation]), where it admits that
     * arity through the path it was reached by.
     */
    private fun andDelegated(at: At, reached: Reached, arity: ArityInterval, crossed: Set<Head>): List<Reached> {
        ProgressManager.checkCanceled()

        return listOf(reached) + throughDelegation(at, reached, reached.takes(arity), crossed)
    }

    /**
     * [defined], looked up as [name] at [arity], which is any past a head with no largest arity. An `import` that
     * brings in only the arities [imported] of it names it at no other.
     */
    private fun reached(
        defined: Defined,
        reach: Reach,
        paths: List<Call>,
        name: String?,
        arity: ArityInterval,
        remote: Boolean,
        imported: Set<Int>? = null,
    ): Reached {
        val admitted = imported == null || bringsIn(defined, imported.filter(arity::contains))
        val named = name != null && defined.declaration.name == name && admitted

        return Reached(defined, reach, paths, emptyList(), emptyList(), null, name, named, admitted, remote, imported)
    }

    /**
     * What [delegation] reaches: its target module's lookup of the function it calls, at its head's largest arity,
     * named only where [delegation] is. A `defdelegate` head already crossed is not crossed again. A head the use reaches
     * itself, with nothing [crossed], is followed whatever its validity; one reached through a delegation only where
     * it [admits] the arity that delegation calls it at, as no other head runs. A target keeps the mark of a head
     * that may not be the one Elixir loads.
     */
    private fun throughDelegation(at: At, delegation: Reached, admits: Boolean, crossed: Set<Head>): List<Reached> {
        val target = delegation.defined.delegation ?: return emptyList()
        if (crossed.isNotEmpty() && !admits) return emptyList()
        val element = delegation.defined.element as? Call ?: return emptyList()
        val head = delegation.defined.head
        if (head in crossed) return emptyList()
        val within = crossed + head
        val headArity = delegation.defined.declaration.arity
        val arity = headArity.passed()?.let(ArityInterval::exactly) ?: ArityInterval.ANY

        return inModule(at, target.module, target.function, arity, imports = true, within)
            .filter { it.defined.head !in within }
            .map { delegation.to(it, element, head, headArity) }
    }

    /** The env at the end of [result]'s module body, where the body was expanded to its end. */
    private fun bodyEnv(result: ExpansionResult): Env? =
        (result.units.firstOrNull { it.owner == ExpansionResult.Owner.ModuleBody }?.expansion as? Expansion.Expanded)?.env

    /** [module]'s declarations of [name], or of every name when it is `null`, from its copy that [at]'s file loads. */
    private fun ofModule(at: At, module: String, name: String?): List<Defined> =
        definedIn(at, at.locate(module), module, name)

    /**
     * [module]'s declarations of [name], or of every name when it is `null`, in [located], with the gap it meets, asked
     * [fromItself] or from where [at] is. A remote call at [arity] to a name the compilers add to a source module
     * ([ModuleExports.adds]) meets an [Uncertain.UNPLACED] gap.
     */
    private fun definedIn(
        at: At,
        located: ProjectModules.Located,
        module: String,
        name: String?,
        arity: ArityInterval? = null,
        fromItself: Boolean = false,
    ): List<Defined> =
        eachLocated(
            at,
            located,
            module,
            { source -> definedInSource(at, source, name, arity, fromItself) },
        ) { compiled -> compiled(at, compiled, module, name) }

    /** [definedIn] where [source] is the module's source. */
    private fun definedInSource(
        at: At,
        source: ProjectModules.Located.Source,
        name: String?,
        arity: ArityInterval?,
        fromItself: Boolean,
    ): List<Defined> {
        // A module whose run ended loads nowhere, so it is read as it held itself where it ended.
        val result = known(at, source.result, if (source.ended) ExpansionResult::ownDefinitionsKnown else ExpansionResult::definitionsKnown)
            ?: return emptyList()
        val defined = defined(at, source.file, result, name)
        if (compilerAdds(result, name, arity)) at.gap(Uncertain.UNPLACED)

        return asItEnded(at, source, defined, fromItself)
    }

    /** [defined], read from [source], as code at [at] sees it ([endedRead]). */
    private fun asItEnded(at: At, source: ProjectModules.Located.Source, defined: List<Defined>, fromItself: Boolean): List<Defined> =
        when (endedRead(at, source, fromItself)) {
            EndedRead.LOADS, EndedRead.OWN -> defined
            EndedRead.PAST_STOP -> defined.map { it.marked(Uncertain.STOP) }
        }

    /**
     * How code at [at] reads what [source]'s module held. A module whose run ended, as where its
     * [last complete run][ProjectModules.Located.Source.lastComplete] is read, loads nowhere: its own code, read
     * [fromItself] or from its env's module in its file, sees all it held, and anything else waits on it compiling, which
     * may define more, as past a stop, which gaps [at] where read from elsewhere.
     */
    private fun endedRead(at: At, source: ProjectModules.Located.Source, fromItself: Boolean): EndedRead {
        val result = source.result?.takeIf { source.ended } ?: return EndedRead.LOADS
        val own = isOwn(at, source, result, fromItself)
        if (own && result.ownDefinitionsKnown) return EndedRead.OWN
        if (!own) at.gap(Uncertain.STOP)

        return EndedRead.PAST_STOP
    }

    /** Whether code at [at] is [source]'s module's own: in its file, read [fromItself] or from its env's module there. */
    private fun isOwn(at: At, source: ProjectModules.Located.Source, result: ExpansionResult, fromItself: Boolean): Boolean =
        source.file == at.file && (fromItself || at.env.module == result.module)

    /** How [endedRead] reads a source module: as it loads, its run not having ended; as its own code; or past a stop. */
    private enum class EndedRead { LOADS, OWN, PAST_STOP }

    /** Whether the compilers add [name] at [arity] to [result]'s module, as [ModuleExports.adds] has it. */
    private fun compilerAdds(result: ExpansionResult, name: String?, arity: ArityInterval?): Boolean =
        arity != null && ModuleExports.NOT_IN_INFO.any {
            it.name == name && it.arity in arity && ModuleExports.adds(it) { LoadedModules.behaviour(result) }
        }

    /**
     * What [source] reads of [located] where it is in source, and [compiled] where it is a `.beam`; where it has several
     * copies, what each copy gives, each [Uncertain.SEVERAL], as which copy loads is unknown. Copies that answer alike
     * give their answer once ([eachOnce]).
     */
    private fun eachLocated(
        at: At,
        located: ProjectModules.Located,
        module: String,
        source: (ProjectModules.Located.Source) -> List<Defined>,
        compiled: (ProjectModules.Located.Compiled) -> List<Defined>,
    ): List<Defined> =
        when (located) {
            ProjectModules.Located.Unknown -> at.gap(Uncertain.NO_EXPANSION)
            ProjectModules.Located.None -> emptyList()
            ProjectModules.Located.Assumed -> at.gap(Uncertain.ASSUMED)
            is ProjectModules.Located.Several -> {
                at.gap(Uncertain.SEVERAL)
                val copies = at.locateEach(located, module).map { copy -> eachLocated(at, copy, module, source, compiled) }
                eachOnce(copies, { it }, { it.declaration.name }).map { it.marked(Uncertain.SEVERAL) }
            }
            is ProjectModules.Located.Source -> source(located)
            is ProjectModules.Located.Compiled -> compiled(located)
        }

    /**
     * The name index's definitions of [name] at every arity in [file]'s scope that count for it ([counts]), in each module
     * [wanted] takes, each [Uncertain.INDEX], for the use's applicability to judge: the public ones, and the private ones
     * of each module [own] takes, the modules the use is in; none a `quote` writes, which no module holds. Where the use
     * isn't [remote], none an `import` in [file] leaves out.
     */
    private fun indexed(
        file: PsiFile,
        name: String,
        remote: Boolean,
        own: (String) -> Boolean,
        wanted: (String) -> Boolean,
    ): List<Defined> {
        val level = ElixirLanguageLevelResolver.languageLevelFor(file)

        return indexed(file, name).filter { defined ->
            val module = defined.module

            module != null &&
                defined.declaration.name == name &&
                wanted(module) &&
                (remote || !importLeavesOut(defined, file.project, level)) &&
                (Applicability.remotelyCallable(defined.declaration.capabilities) || own(module))
        }
    }

    /**
     * Whether an `import` at [level] of [defined]'s module leaves it out: a source definition is written, so only a name
     * Elixir reserves, as [compilerAdded] has it.
     */
    private fun importLeavesOut(defined: Defined, project: Project, level: ElixirLanguageLevel): Boolean {
        val declaration = defined.declaration
        val declared = declaration.declared

        return declaration.arity.listing().arities.any { arity ->
            val nameArity = NameArity(declaration.name, arity)

            when (declared) {
                is Declared.Source -> compilerAdded(nameArity) { setOf(nameArity) }
                is Declared.Compiled -> importLeavesOut(nameArity, declared.origin.file, project, level)
            }
        }
    }

    /**
     * The names a file reaches in the name index: in [scope], the one its modules' copies are chosen in. [own] is the file
     * itself on disk, as a diff's copy of a file is that file.
     */
    private class NamesReached(val scope: GlobalSearchScope, val own: VirtualFile?) {
        /** What each name asked for so far is defined as, in the copies of its modules that count ([counts]). */
        val definedByName = ConcurrentHashMap<String, List<Defined>>()

        /** What the file itself defines each name asked for so far as. */
        val ownByName = ConcurrentHashMap<String, List<Defined>>()

        /** The files each module, by its atom, asked for so far is loaded from. */
        val loadedFrom = ConcurrentHashMap<String, Set<VirtualFile>>()
    }

    /** Held on [file] until a tracker of [ProjectModules.copyTrackers] or any PSI change moves. */
    private fun namesReached(file: PsiFile): NamesReached {
        val project = file.project

        return CachedValuesManager.getManager(project).getCachedValue(
            file,
            namesReached,
            {
                CachedValueProvider.Result.create(
                    NamesReached(narrowedScope(file, project), effectiveVirtualFile(file)),
                    *ProjectModules.getInstance(project).copyTrackers(),
                    PsiModificationTracker.MODIFICATION_COUNT,
                )
            },
            false,
        )
    }

    /** What the name index defines [name] as where [file] reaches it ([NamesReached]), in the copies that count ([counts]). */
    private fun indexed(file: PsiFile, name: String): List<Defined> {
        val reached = namesReached(file)

        return reached.definedByName.getOrPut(name) {
            // Reading what a source element defines loads its file's tree.
            queried(reached.scope, file.project, name) { mayCount(file, it) }
                .filter { defined -> defined.module?.let { counts(file, defined.element, it) } == true }
        }
    }

    /**
     * Whether what [element] defines may count for [file] ([counts]), as the stubs of the modules it is written in say;
     * `true` where its file's tree is loaded.
     */
    private fun mayCount(file: PsiFile, element: NamedElement): Boolean {
        val stub = (element as? StubBasedPsiElement<*>)?.stub ?: return true

        // `getParent` loads the tree, as a definition in a `do` block isn't its module's child there.
        return generateSequence(stub.parentStub) { it.parentStub }
            .filterIsInstance<Stubbic>()
            .flatMap { modular -> Named.modularNames(modular.definition) { modular.canonicalNameSet() } }
            .any { module -> counts(file, element, module) }
    }

    /** What the name index defines [name] as in [file] itself, so that no other file's tree is loaded. */
    private fun ownIndexed(file: PsiFile, name: String): List<Defined> {
        val reached = namesReached(file)

        return reached.ownByName.getOrPut(name) {
            queried(GlobalSearchScope.fileScope(file.project, reached.own), file.project, name)
        }
    }

    /** What each element the name index holds for [name] in [scope] that [reads] takes defines. */
    private fun queried(scope: GlobalSearchScope, project: Project, name: String, reads: (NamedElement) -> Boolean = { true }): List<Defined> {
        Probe.count(Probe.Counter.INDEX_QUERIES, 1)

        return StubIndex.getElements(AllName.KEY, name, project, scope, NamedElement::class.java).flatMap { element ->
            ProgressManager.checkCanceled()

            if (reads(element)) indexedDefined(element) else emptyList()
        }
    }

    /**
     * Whether what [element] defines in [module] counts for [file]: another file's only where that file is a copy of the
     * module Elixir loads, as a library's source beside its `.beam`, or its `.beam` beside the project's source, may define
     * what the copy doesn't.
     */
    private fun counts(file: PsiFile, element: PsiElement, module: String): Boolean {
        val reached = namesReached(file)
        val definedIn = ProjectModules.fileOf(element.containingFile)
        if (definedIn == reached.own) return true
        val atom = Module.atom(module) ?: return true

        return definedIn in reached.loadedFrom.getOrPut(atom) { ProjectModules.getInstance(file.project).loadedFrom(file, atom) }
    }

    /**
     * What [element] defines, in each module the module index keys its module under: a source definition's nearest
     * `defmodule`, `defimpl` or `defprotocol`, whose names it is indexed by; in a `quote`, under no module, as its code's
     * module is the one it is injected into; and none in any other. A `defdelegate` is indexed by each of its heads.
     */
    private fun indexedDefined(element: NamedElement): List<Defined> =
        when (element) {
            is CallDefinition -> {
                val module = indexName(element.parent) ?: return emptyList()

                listOf(Defined(element.declaration(), element, element, module, null, uncertain = Uncertain.INDEX))
            }
            is Call if CallDefinitionClause.`is`(element) -> {
                val declaration = CallDefinitionClause.declaration(element, ResolveState.initial()) ?: return emptyList()

                indexedIn(element, Form.CLAUSE, declaration)
            }
            is Call -> {
                val delegation = CallDefinitionHead.enclosingDelegationCall(element) ?: return emptyList()
                val declaration = Delegation.declaration(delegation, element, ResolveState.initial()) ?: return emptyList()

                indexedIn(delegation, Form.DELEGATION, declaration)
            }
            else -> emptyList()
        }

    /**
     * [declaration], which [declaring] makes as [form], in each module [declaring]'s nearest modular call is indexed
     * under, or under no module where that call is a `quote`.
     */
    private fun indexedIn(declaring: Call, form: Form, declaration: Declaration): List<Defined> {
        val modular = CallDefinitionClause.enclosingModularMacroCall(declaring) ?: return emptyList()
        val modules = if (QuoteMacro.`is`(modular)) listOf(null) else indexNames(modular)
        if (modules.isEmpty()) return emptyList()
        val written = DeclaringForm.head(declaring, form, declaration.name, declaration.arity)

        return modules.map { module -> Defined(declaration, declaring, written, module, null, uncertain = Uncertain.INDEX) }
    }

    /** The names the module index keys [modular] under, where it is a `defmodule`, `defimpl` or `defprotocol`. */
    internal fun indexNames(modular: Call): Collection<String> {
        val view = SyntacticCall.stubBuild(modular)

        return Named.modularNames(definition(view)) { view.canonicalNameSet() }
    }

    /**
     * [indexed]'s definitions that [found] doesn't answer already, each [Reach.INDEXED], reached by a [remote] call or a
     * local one at [arity]: for a use that names [every clause][everyClause], as a link does, each none of [found] is
     * that the expansion at [at] didn't [finish][At.finished], as of one it finished it knows whether the module defines
     * it; for any other, one for each function none of [found] is a definition of.
     */
    private fun beside(
        at: At?,
        found: List<Reached>,
        indexed: List<Defined>,
        name: String,
        arity: ArityInterval,
        remote: Boolean,
        everyClause: Boolean = false,
    ): List<Reached> {
        val added = if (everyClause) {
            val held = found.mapTo(HashSet()) { it.defined.element }
            indexed.filterNot { it.element in held || at?.finished(it.element) == true }
        } else {
            unknown(found.map(Reached::defined), indexed)
        }

        return added.map { reached(it, Reach.INDEXED, emptyList(), name, arity, remote) }
    }

    /** One of [indexed] for each function none of [known] is a definition of, in [indexed]'s order. */
    private fun unknown(known: List<Defined>, indexed: List<Defined>): List<Defined> {
        val functions = known.mapTo(HashSet()) { it.function }
        val (source, compiled) = sourceAndCompiled(indexed)
        val surviving = source.filterTo(HashSet()) { functions.add(it.function) }
        // Only a definition of the same name in the same module overlaps one.
        val written = (known.filter { it.declaration.declared is Declared.Source } + surviving)
            .groupBy { it.module to it.declaration.name }
        // A function written once with defaults is several in a `.beam`, one for each arity it takes.
        compiled.filterTo(surviving) { defined ->
            functions.add(defined.function) &&
                written[defined.module to defined.declaration.name].orEmpty().none { own -> own.overlaps(defined) }
        }

        return indexed.filter { it in surviving }
    }

    /**
     * [result], which is a gap where there is none, what it defines isn't known as [definitionsKnown] reads it
     * ([ExpansionResult.definitionsKnown] unless named), or it ran after an assumption, as [assumed] reads it.
     */
    private fun known(
        at: At,
        result: ExpansionResult?,
        definitionsKnown: (ExpansionResult) -> Boolean = ExpansionResult::definitionsKnown,
        assumed: (ExpansionResult) -> Boolean = ExpansionResult::assumed,
    ): ExpansionResult? {
        if (result == null) {
            at.gap(Uncertain.MODULE)

            return null
        }
        if (!definitionsKnown(result)) at.gap(Uncertain.MODULE)
        if (assumed(result)) at.gap(Uncertain.ASSUMED)

        return result
    }

    /**
     * [result]'s module's definitions of [name], or of every name when it is `null`, in [file]: one for each head that
     * declares it ([DefinitionTable.declaring]), each with its arities. A head a macro's output injected is declared
     * where the macro writes it, or, where the macro is one that declares with a [Form] of its own, at the call of it.
     */
    private fun defined(at: At, file: ElixirFile, result: ExpansionResult, name: String?): List<Defined> =
        NameIndex.of(result.table).named(name).flatMap { (nameArity, entry) ->
            val recordedDoc = recordedDoc(result, nameArity)
            val declaring = result.table.declaring(nameArity)!!
            val heads = declaring.heads.mapNotNull { head ->
                defined(at, file, result, nameArity, entry.kind, declaring.defaults, head, declaring.heads, recordedDoc) ?: unplaced(at)
            }.withAllStored()

            if (entry.position == DefinitionTable.Position.UNCHOSEN) heads.map { it.marked(Uncertain.UNCHOSEN) } else heads
        }

    /** [this], each with what is stored at its place, since one of them stands for every head there. */
    private fun List<Defined>.withAllStored(): List<Defined> {
        val stored = groupBy { it.declaredAt }.mapValues { (_, there) -> there.flatMap { it.stored } }

        return map { it.copy(stored = stored.getValue(it.declaredAt)) }
    }

    /**
     * The doc [result]'s expansion recorded for [nameArity], as Elixir's `compile_doc` took it, `null` where none is
     * known: `Code.fetch_docs` gives `:hidden` for a doc written `false`, and for none under an `@impl` or a name that
     * starts with an underscore.
     */
    private fun recordedDoc(result: ExpansionResult, nameArity: NameArity): RecordedDoc? {
        val attributes = result.attributes.definitions[nameArity] ?: return null

        return when (val doc = (attributes.doc as? AttributeValue.Known)?.term) {
            is Term.Binary -> doc.bytes?.let { RecordedDoc.Text(String(it, Charsets.UTF_8)) }
            FALSE -> if (attributes.hiddenByImpl) RecordedDoc.HiddenByImpl else RecordedDoc.Hidden
            NIL -> if (nameArity.name.startsWith("_")) {
                RecordedDoc.HiddenByName(implFalse = attributes.impls.any { (it.value as? AttributeValue.Known)?.term == FALSE })
            } else {
                null
            }
            else -> null
        }
    }

    /** No definition, for one Elixir's table holds that has no element: an [Uncertain.UNPLACED] gap. */
    private fun unplaced(at: At): Defined? {
        at.gap(Uncertain.UNPLACED)

        return null
    }

    /**
     * [head], one of the [heads] stored at [nameArity] as [kind] with [defaults], declared in [file] as a definition of
     * [result]'s module, placed as [at] reads.
     */
    private fun defined(
        at: At,
        file: ElixirFile,
        result: ExpansionResult,
        nameArity: NameArity,
        kind: DefinitionTable.Kind,
        defaults: Int,
        head: DefinitionTable.Head,
        heads: List<DefinitionTable.Head>,
        recordedDoc: RecordedDoc? = null,
    ): Defined? {
        ProgressManager.checkCanceled()

        val arity = if (defaults == 0) {
            ArityKnowledge.Exact(nameArity.arity)
        } else {
            ArityKnowledge.Range(nameArity.arity - defaults, nameArity.arity)
        }
        val sought = { call: Call?, clause: CompiledClause ->
            sought(nameArity, kind, head, asWritten(result.table, nameArity, head) ?: heads, nested(call, result.module), clause)
        }
        val injectedBy = head.injected?.call?.let { injectingCall(file, it) }
        val atItsCall = injectedBy
            ?.takeIf { callsItsFormsMacro(it, head.injected.call, at.inputs) }
            ?.let { Placement(it, injected = true, it) }
        // This source's own [reads]: on the EDT [at] reads only what is held, whichever source asks.
        val namedBy = injectedBy?.takeIf { reads.landsOnNames && atItsCall == null }?.let { namingArgument(file, it, nameArity.name, head) }
        val placement = atItsCall
            ?: placement(at.reads, file, head.at, head.injected, sought, injectedBy)
            ?: namedBy?.let { Placement(injectedBy, injected = true, injectedBy, form = null) }
            ?: return null
        val call = placement.call
        val stored = definer(kind).capabilities
        // `super` saves an overridden public definition as a private one, with the head it was written with, so
        // the table gives the visibility and the written head the rest. A head placed at its macro's clause
        // has only the table's.
        val definer = declaringDefiner(call, nameArity.name, arity, stored.compileTime)
        val capabilities = (definer?.capabilities ?: stored).copy(visibility = stored.visibility)
        val form = placement.form ?: Form.CLAUSE
        val declared = Declared.Source(form, CallDefinitionClause.sourceOrigin(call), head.file)
        // A head placed at its macro's clause, or at the call that injected it, is written by neither.
        val written = call.takeIf { form != Form.CLAUSE || definer != null }
            ?.let { DeclaringForm.head(it, form, nameArity.name, arity) }

        return placement.defined(Declaration(nameArity.name, arity, capabilities, declared), written, Module.indexName(result.module), head.delegation, recordedDoc)
            .copy(stored = listOfNotNull(head.call?.let { StoredHead(it, placement.injectedBy) }), namedBy = namedBy)
    }

    /** The atom of [macroCall]'s arguments that gives [head], which its output injected, its [name]; `null` where the name is made otherwise. */
    private fun namingArgument(file: ElixirFile, macroCall: Call, name: String, head: DefinitionTable.Head): ElixirAtom? {
        val origin = head.call?.callee?.meta?.origin?.takeIf { it in macroCall.textRange } ?: return null

        return PsiTreeUtil.findElementOfClassAtRange(file, origin.startOffset, origin.endOffset, ElixirAtom::class.java)
            ?.takeIf { it.textRange == origin && quotedAtomValue(it) == name }
    }

    /**
     * [head], one of [heads], stored at [nameArity] as [kind], as the source of the macro whose [clause] injected it has to
     * write it: in a module of its own where [nested].
     */
    private fun sought(
        nameArity: NameArity,
        kind: DefinitionTable.Kind,
        head: DefinitionTable.Head,
        heads: List<DefinitionTable.Head>,
        nested: String?,
        clause: CompiledClause,
    ): SoughtHead {
        val siblings = heads.filter { it.injected?.call === head.injected?.call && (it.injected?.place as? Place.Compiled)?.clause == clause }
        val shapes = siblings.map { sibling ->
            val name = (sibling.call?.callee as? ElixirAst.Literal.Atom)?.name ?: nameArity.name
            val arity = sibling.call?.arguments.orEmpty().size

            QuotedShape(name, arity, QuotedHead.Kind.of(kind.macro, callback = false), nested, sibling.call?.let(::keptLine))
        }

        return SoughtHead(shapes, siblings.indexOfFirst { it.at === head.at }, clause)
    }

    /** What [placement] asks for [head], a typespec's of [kind] in [module]'s bag. */
    private fun sought(head: TypespecHead, kind: QuotedHead.Kind, module: String): (Call?, CompiledClause) -> SoughtHead =
        { injectedBy, clause ->
            val shape = QuotedShape(head.nameArity.name, head.nameArity.arity, kind, nested(injectedBy, module), keptLine(head.at))

            SoughtHead(listOf(shape), 0, clause)
        }

    /** The line `quote location: :keep` stored for [node]. */
    private fun keptLine(node: ElixirAst): Int? = kept(node.meta)?.second?.toInt()

    /**
     * The heads of the definition [head] was written in, where it is one that definition's defaults added, which
     * `defoverridable` stores on its own at [nameArity]; `null` where it is none.
     */
    private fun asWritten(table: DefinitionTable, nameArity: NameArity, head: DefinitionTable.Head): List<DefinitionTable.Head>? {
        val arity = head.call?.arguments?.size?.takeIf { it > nameArity.arity } ?: return null
        val written = NameArity(nameArity.name, arity)

        return sequenceOf(table.entries[written]?.heads, table.taken(written).map { it.head })
            .firstOrNull { heads -> heads.orEmpty().any { it.at === head.at } }
    }

    /** The index name of [module], where [injecting], the call whose output injected code of it, isn't in its body. */
    private fun nested(injecting: Call?, module: String): String? {
        val name = Module.indexName(module)
        val modular = modularPlacedIn(injecting ?: return null) ?: return name

        return name.takeIf { it !in indexNames(modular) }
    }

    /**
     * Where a head is declared, [call], and the [form] its shape writes there, if any; whether a macro's output
     * [injected] it, and the call whose output did.
     */
    private class Placement(
        val call: Call,
        val injected: Boolean,
        val injectedBy: Call?,
        val form: Form? = DeclaringForm.shapedForm(call),
    ) {
        /** [declaration] declared here, written by [written], as a definition of [module] with the [delegation] its head makes. */
        fun defined(
            declaration: Declaration,
            written: PsiElement?,
            module: String,
            delegation: DefinitionTable.Delegation? = null,
            recordedDoc: RecordedDoc? = null,
        ): Defined = Defined(declaration, call, written, module, injectedBy, delegation, injected = injected, recordedDoc = recordedDoc)
    }

    /**
     * Where the expansion's [head] is declared in [file]: for one [injected] by the output of [injectedBy], where the
     * macro writes it; else at the declaring call at its origin. A head written in the module's own body places itself.
     * `null` where it is placed nowhere, as where the `.beam` whose macro writes it has a mirror that [reads] finds not
     * built yet, so not where a node of its macro's output is, the macro's call. For one a `.beam`'s clause injected,
     * [sought] says what its source has to write, given the macro's call. [declares] tells a call that declares such a head.
     */
    private fun placement(
        reads: Reads,
        file: ElixirFile,
        head: ElixirAst,
        injected: DefinitionTable.Injected?,
        sought: (Call?, CompiledClause) -> SoughtHead,
        injectedBy: Call? = injected?.call?.let { injectingCall(file, it) },
        declares: (Call) -> Boolean = ::hasDeclaringForm,
    ): Placement? {
        val call = injected?.place?.let { place -> placed(reads, file, place, { sought(injectedBy, it) }, declares) { return null } }
            ?: declaringCall(file, head.meta.origin, declares)
            ?: return null

        return Placement(call, injected != null, injectedBy)
    }

    /**
     * The exports and the private definitions of [name], or of every name when it is `null`, of [located], the copy of
     * [atom]: each declared by the heads its attached source writes for it, or else by its decompiled definition.
     */
    private fun compiled(at: At, located: ProjectModules.Located.Compiled, atom: String, name: String?): List<Defined> {
        val exports = located.exports as? ModuleExports.Present ?: return at.gap(Uncertain.MODULE)
        val module = compiledModule(at, located, atom) ?: return at.gap(Uncertain.MODULE)
        val indexName = Module.indexName(atom)
        val definitions = NameIndex.of(module)
        // The source's heads are read only once an entry is named, so a name the module doesn't hold parses no source.
        val heads by lazy(LazyThreadSafetyMode.NONE) { located.source?.let { NameIndex.of(it, indexName) } }

        fun decompiled(nameArity: NameArity): Defined? {
            val definition = definitions.named(nameArity.name)
                .firstOrNull { nameArity.arity in it.nameArityInterval.arityInterval }
                ?: return null
            val origin = CompiledOrigin(located.beam, module.name, nameArity.name, nameArity.arity)

            return Defined(
                Declaration(nameArity.name, ArityKnowledge.Exact(nameArity.arity), definition.capabilities, Declared.Compiled(origin)),
                definition,
                definition,
                indexName,
                null,
            )
        }

        val exported = NameIndex.of(exports)
        val entries = exported.named(name).map { Entry(it, it in exports.macros, public = true) } +
            definitions.named(name).filterNot { it.isExported }.flatMap { definition ->
                val interval = definition.nameArityInterval

                interval.arityInterval.closed().map { Entry(NameArity(interval.name, it), definition.capabilities.compileTime, public = false) }
            }

        return entries.flatMap { entry ->
            val written = heads?.named(entry.nameArity.name).orEmpty()
                .filter { it.declaration.writesEntry(entry.nameArity, entry.macro, entry.public) }

            if (written.isEmpty()) {
                listOfNotNull(decompiled(entry.nameArity) ?: unplaced(at))
            } else {
                val held = definitions.heldArities(entry.nameArity.name, entry.macro, entry.public)

                written.map { Defined(it.declaration.atHeldArities(entry.nameArity.arity, held), it.call, it.written, indexName, null) }
            }
        }.distinctBy { it.declaredAt }
    }

    /** A function or macro a `.beam` holds, public where it exports it. */
    private class Entry(val nameArity: NameArity, val macro: Boolean, val public: Boolean)

    /**
     * [found] where it is written: an index find of a `.beam`'s definition at the heads the source its library or SDK
     * attaches writes for it, else as every source reads it.
     */
    @RequiresReadLock
    override fun located(use: Use, found: Found, place: Location): List<Found> =
        atAttachedSource(use, found) ?: super.located(use, found, place)

    /**
     * Each `defimpl` [Implementation.processProtocols] pairs with [protocol], of those whose text settles its name, those
     * whose text settles none, and those that write it, as one in a file nothing expands is paired by what it writes.
     */
    @RequiresReadLock
    override fun implementations(protocol: PsiElement, consumer: Processor<in PsiElement>) {
        val project = protocol.project

        val names = when (protocol) {
            is BeamModule -> setOfNotNull(indexName(protocol))
            is Call -> (protocol as? StubBased<*>)?.canonicalNameSet().orEmpty() + setOfNotNull(CanonicallyNamedImpl.identityOrName(protocol))
            else -> emptySet()
        }
        val keys = names.map { SETTLED_PROTOCOL_NAME to it } + (SETTLED_PROTOCOL_NAME to NO_SETTLED_PROTOCOL) +
            names.map { ImplementedProtocolName.KEY to it }
        val seen = HashSet<PsiElement>()

        keys.all { (index, name) ->
            ProgressManager.checkCanceled()

            implementationsNamed(project, index, name) { defimpl ->
                ProgressManager.checkCanceled()

                defimpl !is Call || !seen.add(defimpl) || !implements(defimpl, protocol) || consumer.process(defimpl)
            }
        }
    }

    /** [Implementation.processProtocols]'s protocols. */
    @RequiresReadLock
    override fun protocols(defimpl: Call, consumer: Processor<in PsiElement>): Boolean =
        Implementation.processProtocols(defimpl, consumer)

    /**
     * Whether [protocols] gives [protocol] for [defimpl]: [protocol] itself, or, for a compiled [protocol], a source
     * declaration of its module, which [protocols] prefers to the `.beam`.
     */
    @RequiresReadLock
    private fun implements(defimpl: Call, protocol: PsiElement): Boolean =
        !protocols(defimpl) { declared ->
            declared != protocol &&
                (protocol !is BeamModule || declared !is Call ||
                    CanonicallyNamedImpl.identity(declared)?.let { it != indexName(protocol) } ?: true)
        }

    /** The `@behaviour`s of each module [definition] is compiled into, else those written around [definition]. */
    @RequiresReadLock
    override fun behaviours(definition: PsiElement): List<Behaviour> =
        (definition as? Call)?.let(::compiledBehaviours) ?: super.behaviours(definition)

    /**
     * [implementedBehaviours] of the module [definition] is in, of each module it defines where it is a module's own call,
     * or, where a `quote` returns [definition], of each module it is expanded in, each looked up from the file that module
     * is in. `null` where the expansion can't say for one of them, or places [definition] in none.
     */
    @RequiresReadLock
    private fun compiledBehaviours(definition: Call): List<Behaviour>? {
        if (Stub.isModular(definition)) {
            val at = atOwnNode(definition) ?: return null

            return definedAt(at).ifEmpty { return null }
                .flatMap { implementedBehaviours(it, at.inputs.level, from = definition) ?: return null }
        }
        if (enclosingQuote(definition) == null) {
            val at = at(definition)?.takeIf { it.uncertain == null } ?: return null

            return at.ownResult?.let { implementedBehaviours(it, at.inputs.level, from = definition) }
        }

        val at = at(definition, readsEnv = false) ?: return null
        val placements = placements(at, definition.textRange)
        if (at.gaps.isNotEmpty()) return null

        return placements.flatMap { placement ->
            ProgressManager.checkCanceled()
            val result = placement.entry.module?.let { resultIn(placement.injector, it) }

            result?.let { implementedBehaviours(it, at.inputs.level, from = placement.file) } ?: return null
        }
    }

    /**
     * [result]'s `@behaviour`s when its body ends, in the order written, each looked up [from], but for the protocol a
     * `defimpl` names as one, which [protocols] gives; `null` where they aren't known, or the body didn't reach its end.
     */
    private fun implementedBehaviours(result: ExpansionResult, level: ElixirLanguageLevel, from: PsiElement): List<Behaviour>? {
        if (!ranToItsEnd(result)) return null
        val behaviours = behaviours(result) ?: return null
        val implemented = result.attributes.final[implementationAttribute(level)]
        val protocol = implemented?.let { it.otp()?.let(::implementedProtocol) ?: return null }

        return behaviours.filter { it != protocol }.map { Behaviour(Module.indexName(it), from) }.asReversed()
    }

    /** Whether [result]'s body ran to its end, so an attribute holds all the body gave it. */
    private fun ranToItsEnd(result: ExpansionResult): Boolean =
        when (result.ended) {
            ExpansionResult.Ended.Compiled, ExpansionResult.Ended.Tainted -> true
            is ExpansionResult.Ended.Raised, is ExpansionResult.Ended.Crashed, is ExpansionResult.Ended.Stopped -> false
        }

    @RequiresReadLock
    override fun exUnitPart(call: Call): ExUnitPart = registeredPart(call) ?: super.exUnitPart(call)

    /** [call]'s part by the tests its file registers in `@ex_unit_tests`; `null` where the expansion can't say. */
    @RequiresReadLock
    private fun registeredPart(call: Call): ExUnitPart? {
        val at = atOwnNode(call) ?: return null
        val modular = TestFinder.isModular(call)
        val results =
            if (modular) definedAt(at)
            else listOfNotNull(at.ownResult)

        if (results.isEmpty()) return null

        for (result in results) {
            ProgressManager.checkCanceled()

            if (!ranToItsEnd(result)) return null
        }

        val (registering, other) = results.partition { EX_UNIT_TESTS_ATTRIBUTE in it.attributes.final }
        val tests = registering.flatMap { it.exUnitTests ?: return null }

        if (other.isNotEmpty()) return ExUnitPart.None
        val path = ProjectModules.runPath(ProjectModules.writtenIn(at.file), at.inputs.os, OS.CURRENT) ?: return null

        if (modular) return testModule(tests.filter { it.file == path }.lines(), results.map { it.module })

        val line = startLine(call)
        // This runs for each call asked: the line is compared first, as it rules out most tests and costs least.
        val described = tests.filter { it.describeLine == line && it.file == path }
        val part = when {
            described.isNotEmpty() -> ExUnitPart.Describe(described.lines())
            tests.any { it.line == line && it.file == path } -> ExUnitPart.Test(line)
            else -> return ExUnitPart.None
        }

        return if (isFirstMarkableCallOnLine(call, line)) part else ExUnitPart.None
    }

    /** The modules the modular call at [at] defines. */
    private fun definedAt(at: At): List<ExpansionResult> {
        val atCall = ProjectModules.results(at.expansion).filter { it.origin == at.range }.toList()

        // A module that `@before_compile` output defines has the origin of the module it is nested in.
        return atCall.filter { result -> atCall.none { outer -> outer.nested.any { it === result } } }
    }

    /**
     * Whether [call] is the first to start on its [line] of the calls in its module that can have the line's test marker,
     * which a modular call's own marker isn't.
     */
    @RequiresReadLock
    private fun isFirstMarkableCallOnLine(call: Call, line: Int): Boolean {
        val module = TestFinder.sourceElement(call)
        val file = call.containingFile
        val lineStart = file.fileDocument.getLineStartOffset(line - 1)
        val first = generateSequence(file.findElementAt(lineStart), PsiTreeUtil::nextLeaf)
            .onEach { ProgressManager.checkCanceled() }
            .takeWhile { it.textRange.startOffset <= call.textRange.startOffset }
            .dropWhile { it.textRange.startOffset < lineStart }
            .flatMap(::callsStartingAt)
            .firstOrNull { canHaveRunMarker(it) && !TestFinder.isModular(it) && TestFinder.sourceElement(it) == module }

        return first == call
    }

    /** The calls that start where [leaf] does, the outermost first. */
    @RequiresReadLock
    private fun callsStartingAt(leaf: PsiElement): List<Call> =
        generateSequence(leaf) { it.parent }
            .takeWhile { it !is PsiFile && it.textRange.startOffset == leaf.textRange.startOffset }
            .filterIsInstance<Call>()
            .toList()
            .asReversed()

    /**
     * [found], an index find of a `.beam`'s definition, at its [attachedHeads]; `null` where it is no such find or has
     * none. A find past where the env is known is the index's, so is never mapped where the expander found it.
     */
    @RequiresReadLock
    private fun atAttachedSource(use: Use, found: Found): List<Found>? {
        if (found.candidate.reach != Reach.INDEXED) return null
        val definition = found.element as? CallDefinition ?: return null
        if (found.candidate.declaration.declared !is Declared.Compiled) return null
        Probe.count(Probe.Counter.LOCATED, 1)
        val asker = readAt(use).containingFile ?: return null

        return attachedHeads(asker, definition, found.candidate.declaration)?.let(found::atWritten)
    }

    /**
     * Each head that writes [definition], a `.beam`'s definition declared as [declaration], in the one source its
     * library or SDK attaches, as [asker]'s copies of its module pair it; `null` where no one source is attached, or it
     * writes no head of [definition].
     */
    @RequiresReadLock
    private fun attachedHeads(asker: PsiFile, definition: CallDefinition, declaration: Declaration): List<WrittenHead>? {
        val origin = (declaration.declared as? Declared.Compiled)?.origin ?: return null
        val indexName = indexName(definition.parent) ?: return null
        val atom = Module.atom(indexName) ?: return null
        val modules = ProjectModules.getInstance(asker.project)
        val source = modules.sourceOf(asker, atom, origin.file) ?: return null
        val heads = modules.read(source)?.let { NameIndex.of(it, indexName) } ?: return null

        return declaration.writtenBy(heads)
    }

    /** Whether an `import` of [arities] brings in [defined] at any of its arities. */
    private fun bringsIn(defined: Defined, arities: List<Int>): Boolean = arities.any(defined.declaration.arity::admits)

    /** The module [qualifier] names, in the env at [at] where the expansion didn't reach it. */
    private fun receiver(at: At, qualifier: PsiElement): String? =
        EnvAtom.receiver(qualifier, at.entered, at.env, at.lowering, at.inputs, at.holder, at.file)

    private fun found(reached: Reached, use: Use, envUncertain: Uncertain?): Found? =
        reached.applicability(use)?.let { applicability ->
            Found(
                Candidate(reached.defined.declaration, reached.reach, applicability),
                reached.defined.element,
                reached.paths + reached.delegations,
                reached.defined.head,
                reached.through,
                (envUncertain?.let(reached.defined::marked) ?: reached.defined).uncertain,
                reached.arities,
                reached.defined.recordedDoc,
                reached.defined.stored,
            )
        }

    /**
     * [element]'s `def*` where it is a call of [name] at [arity], a macro where [macro] is: not the macro clause that
     * debug info, which places nothing more finely, places an injected head at, though it has the name the head does.
     */
    private fun declaringDefiner(element: PsiElement, name: String, arity: ArityKnowledge, macro: Boolean): Definer? {
        val call = element as? Call ?: return null
        val definer = CallDefinitionClause.definer(call)?.takeIf { it.capabilities.compileTime == macro } ?: return null
        val (written, interval) = CallDefinitionClause.nameArityInterval(call, ResolveState.initial()) ?: return null

        return definer.takeIf { written == name && arity.arityInterval()?.let(interval::overlaps) == true }
    }

    private fun definer(kind: DefinitionTable.Kind): Definer =
        when (kind) {
            DefinitionTable.Kind.DEF -> Definer.DEF
            DefinitionTable.Kind.DEFP -> Definer.DEFP
            DefinitionTable.Kind.DEFMACRO -> Definer.DEFMACRO
            DefinitionTable.Kind.DEFMACROP -> Definer.DEFMACROP
        }

    /**
     * Whether [call], as [node] in the expansion, shaped like a form whose macro only its module tells, dispatches to
     * that module ([DeclaringForm.macroModule]): through the receiver the expansion gave its qualifier, or the imports
     * of the env it was expanded in.
     */
    private fun callsItsFormsMacro(call: Call, node: ElixirAst.Call, inputs: ProjectModules.Inputs): Boolean {
        val module = DeclaringForm.shapedForm(call)?.let(DeclaringForm::macroModule) ?: return false
        val at = at(call, Basis(inputs), readsEnv = true) ?: return false
        val receiver = if (call is Qualified) {
            receiver(at, call.qualifier())
        } else {
            val name = call.functionName() ?: return false
            val match = findImportByNameArity(node.meta, name, call.resolvedFinalArity(), emptyList(), at.env, inputs.level)

            (match as? ImportMatch.Macro)?.receiver
        }

        return receiver?.let(Module::indexName) == module
    }

    /** The call written in [file] whose evaluated output [call] is, at its origin. */
    private fun injectingCall(file: PsiFile, call: ElixirAst.Call): Call? =
        call.meta.origin.let { origin -> enclosing(file, origin).firstOrNull { it.textRange == origin } }

    /** [placed], `null` also where [place] is in a `.beam` whose mirror [reads] finds not built yet. */
    @TestOnly
    @RequiresBackgroundThread(generateAssertion = false)
    @RequiresReadLock
    internal fun placed(expanded: PsiFile, place: Place): Call? = placed(reads, expanded, place, { null }) { return null }

    /**
     * The declaring call at [place]: in its macro's file, as [ProjectModules] reads that file, `null` where it is gone, or
     * in [expanded]. For a [place] in a `.beam`, the call that writes [sought] in the source attached for it, else the one
     * at the clause in its mirror; [notHeld] where the source's heads aren't held yet, or [reads] finds the mirror not
     * built yet.
     */
    private inline fun placed(
        reads: Reads,
        expanded: PsiFile,
        place: Place,
        sought: (CompiledClause) -> SoughtHead?,
        noinline declares: (Call) -> Boolean = ::hasDeclaringForm,
        notHeld: () -> Nothing,
    ): Call? =
        when (place) {
            is Place.Written ->
                (if (place.file == null) expanded else ProjectModules.getInstance(expanded.project).read(place.file))
                    ?.let { declaringCall(it, place.origin, declares) }
            is Place.Compiled ->
                ProjectModules.getInstance(expanded.project).placed(
                    place.clause,
                    inSource = { sourced(expanded, place.clause, sought) { notHeld() } },
                    mirror = { reads.mirror(expanded.project, place.clause) ?: notHeld() },
                    inMirror = { mirror, origin -> declaringCall(mirror, origin, declares) },
                )
        }

    /**
     * The call that writes what [sought] gives for [clause] in the source attached for its `.beam`; `null` where no one
     * source is attached or it writes none, [notHeld] where what it writes isn't held yet.
     */
    private inline fun sourced(
        expanded: PsiFile,
        clause: CompiledClause,
        sought: (CompiledClause) -> SoughtHead?,
        notHeld: () -> Nothing,
    ): Call? {
        val modules = ProjectModules.getInstance(expanded.project)
        val atom = clause.beam.nameWithoutExtension
        val source = modules.sourceOf(expanded, atom, clause.beam)?.let(modules::read) ?: return null
        // Reads every head the clause injected, so only where there is a source to look in.
        val head = sought(clause) ?: return null
        val quoted = ExpanderWarmUp.getInstance(expanded.project).quoted(source, Module.indexName(atom), head) ?: notHeld()

        return head.writtenIn(quoted)
    }

    /** The `import` call whose origin is [origin]: the innermost call covering it named `import`. */
    private fun importCall(file: PsiFile, origin: TextRange): Call? =
        enclosing(file, origin).firstOrNull { it.functionName() == "import" }

    /** The call whose head or whole the expander's node at [origin] is: the innermost covering it that [declares], else the innermost. */
    private fun declaringCall(file: PsiFile, origin: TextRange, declares: (Call) -> Boolean): Call? {
        val calls = enclosing(file, origin)

        return calls.firstOrNull(declares) ?: calls.firstOrNull()
    }

    private fun hasDeclaringForm(call: Call): Boolean = DeclaringForm.shapedForm(call) != null

    /** The calls covering [origin] in [file], innermost first. */
    internal fun enclosing(file: PsiFile, origin: TextRange): Sequence<Call> =
        generateSequence(file.findElementAt(origin.startOffset)) { element -> element.parent.takeIf { element !is PsiFile } }
            .filterIsInstance<Call>()
            .filter { it.textRange.contains(origin) }

    /**
     * Counts of the reads one answer makes through a name index or the env index, for the tests that pin them as
     * independent of a module's size.
     */
    object Probe {
        enum class Counter {
            /** Entries read into a name index. */
            INDEXED,

            /** Entries a lookup examines. */
            EXAMINED,

            /** Queries of the name index. */
            INDEX_QUERIES,

            /** Index finds of a `.beam`'s definition looked up at the source attached for it. */
            LOCATED,

            /** Lookups of a module in its `.beam`'s stubs. */
            MODULE_LOOKUPS,

            /** Reads of the name index for the names a prefix starts. */
            INDEX_READS_BY_PREFIX,
        }

        @Volatile
        private var counting = false

        private val counts = EnumMap<Counter, Long>(Counter::class.java)

        fun count(counter: Counter, n: Int) {
            if (counting) {
                synchronized(counts) { counts.merge(counter, n.toLong(), Long::plus) }
            }
        }

        @TestOnly
        fun <T> counting(block: () -> T): T {
            counting = true

            return try {
                block()
            } finally {
                counting = false
            }
        }

        @TestOnly
        fun snapshot(): Map<Counter, Long> = synchronized(counts) { Counter.entries.associateWith { counts[it] ?: 0L } }

        @TestOnly
        fun reset() = synchronized(counts) { counts.clear() }

        /** Empties what [file] holds of the name index's finds by name, as completion's copy of a file holds none. */
        @TestOnly
        fun forgetIndexed(file: PsiFile) = file.putUserData(namesReached, null)
    }

    /** How a value reads another module's copies and a `.beam`'s mirror, which the use's own file's expansion doesn't hold. */
    private interface Reads {
        /** Where [atom] is for [asker]; `null` where it isn't held yet. */
        fun locate(asker: ElixirFile, atom: String, inputs: ProjectModules.Inputs): ProjectModules.Located?

        /** [locate], each expansion it computes kept apart from its file's PSI, which the IDE lets go between two lists. */
        fun locateKept(asker: ElixirFile, atom: String, inputs: ProjectModules.Inputs): ProjectModules.Located? =
            locate(asker, atom, inputs)

        /** Each of [several]'s copies of [atom] for [asker], `null` for one not held yet. */
        fun locateEach(
            asker: ElixirFile,
            several: ProjectModules.Located.Several,
            atom: String,
            inputs: ProjectModules.Inputs,
        ): List<ProjectModules.Located?>

        /** The mirror of [clause]'s `.beam`; `null` where it isn't built yet. */
        fun mirror(project: Project, clause: CompiledClause): ElixirFile?

        /** [file]'s expansion's indexes; `null` where it isn't held yet. */
        fun indexed(file: ElixirFile, inputs: ProjectModules.Inputs): ProjectModules.Indexed?

        /** The module [link] names, where it is read from there, its file expanded as a use's own is; else `null`. */
        fun linkedFrom(link: Use.Link): PsiElement?

        /**
         * Whether a definition an atom names is found by that atom, which is all Go to Declaration reads of it. Its
         * parameters and docs are in the macro's text, which one clause may write for several atoms.
         */
        val landsOnNames: Boolean
    }

    /** Every copy computed where it isn't held, and every mirror built where it isn't. */
    private object Computing : Reads {
        override fun locate(asker: ElixirFile, atom: String, inputs: ProjectModules.Inputs): ProjectModules.Located =
            ProjectModules.getInstance(asker.project).locate(asker, atom, inputs)

        override fun locateKept(asker: ElixirFile, atom: String, inputs: ProjectModules.Inputs): ProjectModules.Located =
            ProjectModules.getInstance(asker.project).locateKept(asker, atom, inputs)

        override fun locateEach(
            asker: ElixirFile,
            several: ProjectModules.Located.Several,
            atom: String,
            inputs: ProjectModules.Inputs,
        ): List<ProjectModules.Located> = ProjectModules.getInstance(asker.project).locateEach(asker, several, atom, inputs)

        override fun mirror(project: Project, clause: CompiledClause): ElixirFile? =
            ProjectModules.getInstance(project).mirror(clause.beam)

        override fun indexed(file: ElixirFile, inputs: ProjectModules.Inputs): ProjectModules.Indexed =
            ProjectModules.getInstance(file.project).indexed(file, inputs)

        override fun linkedFrom(link: Use.Link): PsiElement? = link.entrance?.takeIf { it.containingFile is ElixirFile }

        override val landsOnNames get() = false
    }

    /** Only what is held, and only mirrors already built; the rest is warmed by [ExpanderWarmUp] for the ask after. */
    private class HeldOnly(private val askedIn: VirtualFile?) : Reads {
        override fun locate(asker: ElixirFile, atom: String, inputs: ProjectModules.Inputs): ProjectModules.Located? =
            ExpanderWarmUp.getInstance(asker.project).locateHeld(asker, atom, inputs, askedIn)

        override fun locateEach(
            asker: ElixirFile,
            several: ProjectModules.Located.Several,
            atom: String,
            inputs: ProjectModules.Inputs,
        ): List<ProjectModules.Located?> = ExpanderWarmUp.getInstance(asker.project).locateEachHeld(asker, several, atom, inputs, askedIn)

        override fun mirror(project: Project, clause: CompiledClause): ElixirFile? =
            ExpanderWarmUp.getInstance(project).builtMirror(clause)

        override fun indexed(file: ElixirFile, inputs: ProjectModules.Inputs): ProjectModules.Indexed? =
            ExpanderWarmUp.getInstance(file.project).indexedHeld(file, inputs, askedIn)

        // Read from there, a link would expand the module it names while the user waits.
        override fun linkedFrom(link: Use.Link): PsiElement? = null

        override val landsOnNames get() = true
    }

    /** The computing value, which every feature but navigation reads: it expands each copy and builds each mirror it reaches. */
    companion object : ExpanderSource(Computing) {
        /** Per file, its [NamesReached], shared by both values. */
        private val namesReached = Key.create<CachedValue<NamesReached>>("org.elixir_lang.expander.ExpanderSource.namesReached")

        /** Per `.beam` file, the [compiledModule] lookup of each module name, shared by both values. */
        private val modularsByModule = Key.create<CachedValue<ConcurrentHashMap<String, Set<PsiElement>>>>(
            "org.elixir_lang.expander.ExpanderSource.compiledModule",
        )
    }

    /**
     * The value navigation reads: another module's copy, and each of several, only where its expansion is held, and a
     * head a `.beam`'s macro injected, where the source attached for it doesn't place it, only where its mirror is built;
     * until then it is found by the atom that names it, else an [Uncertain.UNPLACED] gap. An ask that finds less starts
     * [ExpanderWarmUp]'s warm-up, so the ask after it finds it. The use's own file is expanded as the computing value
     * expands it.
     */
    object Navigation : ExpanderSource(HeldOnly(askedIn = null))
}
