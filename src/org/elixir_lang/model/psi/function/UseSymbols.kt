package org.elixir_lang.model.psi.function

import com.intellij.model.Pointer
import com.intellij.model.Symbol
import com.intellij.navigation.NavigatableSymbol
import com.intellij.navigation.SymbolNavigationService
import com.intellij.openapi.project.Project
import com.intellij.openapi.roots.ProjectFileIndex
import com.intellij.openapi.util.TextRange
import com.intellij.platform.backend.navigation.NavigationTarget
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiManager
import com.intellij.psi.ResolveState
import com.intellij.psi.SmartPointerManager
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.beam.psi.CallDefinition as BeamCallDefinition
import org.elixir_lang.beam.psi.Module as BeamModule
import org.elixir_lang.beam.psi.impl.ModuleElementImpl
import org.elixir_lang.code.InspectAtom
import org.elixir_lang.declaration.ArityKnowledge
import org.elixir_lang.declaration.Declaration
import org.elixir_lang.declaration.Declared
import org.elixir_lang.declaration.Feature
import org.elixir_lang.declaration.Form
import org.elixir_lang.declaration.Found
import org.elixir_lang.declaration.Head
import org.elixir_lang.declaration.Preferred
import org.elixir_lang.declaration.RejectedCall
import org.elixir_lang.declaration.Resolved
import org.elixir_lang.declaration.admits
import org.elixir_lang.declaration.atItsHead
import org.elixir_lang.declaration.decompiledHeads
import org.elixir_lang.declaration.identity
import org.elixir_lang.declaration.Use
import org.elixir_lang.declaration.passed
import org.elixir_lang.declaration.placedBesideWritten
import org.elixir_lang.declaration.sourceFor
import org.elixir_lang.language_level.ElixirLanguageLevelResolver
import org.elixir_lang.model.psi.atom.contentTextRange
import org.elixir_lang.model.psi.protocol.ProtocolFunction
import org.elixir_lang.model.psi.fragmentPointer
import org.elixir_lang.psi.ArityInterval
import org.elixir_lang.psi.CallDefinitionClause
import org.elixir_lang.psi.ElixirAtom
import org.elixir_lang.psi.ElixirAtomKeyword
import org.elixir_lang.psi.Import
import org.elixir_lang.psi.Protocol
import org.elixir_lang.psi.arityInterval
import org.elixir_lang.psi.call.Call
import org.elixir_lang.psi.call.qualification.Qualified
import org.elixir_lang.psi.impl.stripAccessExpression
import org.elixir_lang.psi.scope.call_definition_clause.DeclaringForm
import org.elixir_lang.psi.scope.call_definition_clause.Declarations
import org.elixir_lang.psi.stub.type.call.Stub.isModular
import org.elixir_lang.structure_view.element.CallDefinitionHead
import org.elixir_lang.structure_view.element.Delegation

/**
 * The Symbols a use names, from the preference step: each admitted candidate's; or, with none admitted, a [NearMiss] of
 * each head [RejectedCall.named] gives, at the lowest arity it accepts. A use of a delegation names the delegation, whose
 * Go To lands on what it delegates to.
 */
@Suppress("UnstableApiUsage")
internal object UseSymbols {
    /**
     * A qualified `unquote` can reach any function of its module, and a name with no atom value none: neither names one.
     * [bound] is whether a variable binds the name, as [Resolved.step] takes it.
     */
    @RequiresReadLock
    fun of(use: Use.OfCall?, bound: Boolean = false): List<Symbol> =
        when (use) {
            is Use.Named -> of(use, remote(use), use.entrance, use.name, use.arity, bound) { namedArity(it, use.arity) }
            is Use.AnyName, null -> emptyList()
        }

    /** A `@spec` names what its definition's head declares, so a head with defaults gives it the head's one Symbol. */
    @RequiresReadLock
    fun of(use: Use.Specified?): List<Symbol> =
        use?.let { specified ->
            of(specified, remote(specified), specified.head, specified.name, specified.arity) { found ->
                headArity(found.candidate.declaration, found.element) ?: specified.arity.singleOrNull()
            }
        }.orEmpty()

    @RequiresReadLock
    fun of(use: Use.Tag?): List<Symbol> =
        use?.let { tag -> admitted(step(tag).map { it.found }, bound = false) { namedArity(it, tag.arity) } }.orEmpty()

    /**
     * An MFA atom names one Symbol of each definition the step gives it, at the arity [namedArity] picks, navigable only
     * where rename and Find Usages don't take it.
     */
    @RequiresReadLock
    fun of(use: Use.Remote?): List<Symbol> =
        use?.let { mfa -> markedSymbols(step(mfa).map { it.found to namedArity(it.found, mfa.arity) }, false) }.orEmpty()

    /**
     * [links] name one Symbol of each definition the step gives them, at the arity [namedArity] picks: one for a definition
     * two of them reach, as at two arities its defaults give. Clauses of one function have equal Symbols, so none is dropped
     * by its Symbol. Each is navigable only, so Find Usages and Rename don't start from it, unless the usage search lists
     * the atom that makes its link, as it does a route's action where its source knows the route.
     */
    @RequiresReadLock
    fun of(links: List<Use.Link>): List<Symbol> {
        val (listed, unlisted) = links.partition { link ->
            listsAtomOf(link) && sourceFor(Feature.FIND_USAGES_AND_RENAME).routeArguments(link.context).isNotEmpty()
        }

        return navigable(linked(unlisted)) + markedSymbols(linked(listed), false)
    }

    /** The Symbols of each of [found] at the arity beside it, navigable only. */
    @RequiresReadLock
    fun navigable(found: List<Pair<Found, Int?>>): List<Symbol> = symbols(found) { _, symbol -> NavigationOnlySymbol(symbol) }

    /** Whether the usage search lists the atom that writes [use]: an MFA's, or a route's, whose function is [applied][Use.Link.applied]. */
    fun listsAtomOf(use: Use): Boolean = use is Use.Remote || use is Use.Link && use.applied

    /** Each definition [links] reach, at the arity its link names it at: one for each place Go To lands. */
    @RequiresReadLock
    private fun linked(links: List<Use.Link>): List<Pair<Found, Int?>> =
        links.flatMap { link -> step(link).map { it.found to namedArity(it.found, link.arity) } }
            // One clause of a macro may define functions of several modules, each named by an atom of its own.
            .distinctBy { (each, _) -> each.element to each.head.namedBy }

    /**
     * The arity a use at [arity] names [found]'s definition at: [arity] where the definition takes it, as at a call, and
     * its least where the definition's arity isn't known; otherwise the head's, as at an MFA atom whose arity isn't literal.
     */
    private fun namedArity(found: Found, arity: ArityInterval): Int? {
        val declaration = found.candidate.declaration
        val interval = declaration.arity.arityInterval() ?: return arity.minimum

        return arity.singleOrNull()?.takeIf { it in interval } ?: headArity(declaration, found.element)
    }

    /**
     * What [use], written as [call] naming [name] at [useArity], names: each admitted candidate's Symbol at [arity], or
     * near misses sharing one [WrongArityUse]; each from a find rename and Find Usages don't take, navigable only.
     */
    @RequiresReadLock
    private fun of(
        use: Use,
        remote: Boolean,
        call: Call,
        name: String,
        useArity: ArityInterval,
        bound: Boolean = false,
        arity: (Found) -> Int?
    ): List<Symbol> {
        val found = step(use, bound).map { it.found }

        return RejectedCall.named(found, Found::candidate, remote, ::admits)
            ?.let { named ->
                val renameTarget = WrongArityUse.of(
                    call.containingFile,
                    call.functionNameElement()?.textRange ?: call.textRange,
                    name,
                    useArity.minimum,
                    named.flatMap { it.arities },
                    named.mapNotNull { it.from }
                )

                markedSymbols(
                    named.map { (candidate, arities, from) -> candidate to (arities.minOrNull() ?: from) },
                    bound
                ) { NearMiss(it, renameTarget) }
            }
            ?: admitted(found, bound, arity)
    }

    /**
     * The [symbols] of [found]: each [taken], by default itself, where rename and Find Usages take its definition, else
     * navigable only. They don't take a definition an argument names: neither finds the atoms that name it.
     */
    @RequiresReadLock
    private inline fun markedSymbols(
        found: List<Pair<Found, Int?>>,
        bound: Boolean,
        taken: (Symbol) -> Symbol = { it }
    ): List<Symbol> =
        symbols(found) { each, symbol ->
            if (each.head.namedBy == null && Resolved.takes(Feature.FIND_USAGES_AND_RENAME, each.uncertain, bound)) {
                taken(symbol)
            } else {
                NavigationOnlySymbol(symbol)
            }
        }

    /**
     * The Symbols of each of [found] at the arity beside it, none where that is `null`, as [mark] gives them; or, with none,
     * its [placed] Symbol. An atom that names definitions gives one, however many clauses its macro writes, as Go To lands
     * on the atom, and a head gives one, however many copies of a module a `use` puts it in and arities it declares. A
     * head a macro placed gives none where the same definition has a written one.
     */
    @RequiresReadLock
    private inline fun symbols(found: List<Pair<Found, Int?>>, mark: (Found, Symbol) -> Symbol): List<Symbol> =
        placedBesideWritten(found.map { it.first })
            .let { stoodFor -> found.filterNot { (each, _) -> each in stoodFor } }
            .distinctBy { (each, arity) -> each.head.namedBy ?: listOf(each.element, each.head.written, arity) }
            .flatMap { (each, arity) ->
                arity?.let { symbols(each, it).map { symbol -> mark(each, symbol) }.ifEmpty { placed(each) } }.orEmpty()
            }

    /**
     * The Symbol of [found], which has none of its own, where it is placed: Go To lands on the atom that names it, else on
     * the file it is made from, else on where it is placed, navigable only.
     */
    @RequiresReadLock
    private fun placed(found: Found): List<Symbol> =
        if (found.head.placed) listOf(Placed(found.head.namedBy ?: madeFrom(found) ?: found.element)) else emptyList()

    /** The file of the project or of a library that the `@file` of [found]'s definition names. */
    @RequiresReadLock
    private fun madeFrom(found: Found): PsiFile? {
        val path = (found.candidate.declaration.declared as? Declared.Source)?.file ?: return null
        val project = found.element.project

        return found.element.containingFile.originalFile.virtualFile?.fileSystem
            ?.findFileByPath(path)
            ?.takeIf(ProjectFileIndex.getInstance(project)::isInProject)
            ?.let(PsiManager.getInstance(project)::findFile)
    }

    /**
     * Whether [use] reaches a module from outside it, as a qualified call, an MFA atom or a link to another module
     * does: it then reaches only what the module exports, where a local call or a `@spec` reaches every function it
     * holds.
     */
    fun remote(use: Use): Boolean =
        when (use) {
            is Use.OfCall -> use.entrance is Qualified
            is Use.Remote -> true
            is Use.Link -> !writtenIn(use)
            is Use.Tag -> use.alias != null
            is Use.Specified -> false
        }

    /** Whether [use] is written in the module it names, so it reaches that module's definitions as a local call does. */
    private fun writtenIn(use: Use.Link): Boolean =
        use.entrance != null && (use.entrance == use.context || use.entrance == linkModule(use.context))

    /**
     * The module a link in [context]'s documentation is written in: [context] itself where it is a module, as for a
     * `@moduledoc`, else the module that holds it. A nested module's documentation is its own module's, not its parent's.
     * In a `.beam`, its definitions and its decompiled mirror alike, it is the `.beam`'s module.
     */
    @RequiresReadLock
    fun linkModule(context: PsiElement): PsiElement? =
        if (context is Call) {
            (context.takeIf(::isModular) ?: CallDefinitionClause.enclosingModularMacroCall(context))
                ?.let { modular -> modular.getUserData(ModuleElementImpl.COMPILED_ELEMENT) ?: modular }
        } else {
            context as? BeamModule ?: context.parent as? BeamModule
        }

    @RequiresReadLock
    private fun admitted(found: List<Found>, bound: Boolean, arity: (Found) -> Int?): List<Symbol> =
        markedSymbols(found.filter(::admitted).map { it to arity(it) }, bound)

    /**
     * The arity of the one Symbol the head of [declaration], which [declaring] makes, declares: its lowest, as a head with
     * defaults declares one Symbol for its name, or its function's ([Head.identity]) where a call may have any number of
     * arguments, as `for/1`.
     */
    @RequiresReadLock
    fun headArity(declaration: Declaration, declaring: PsiElement): Int? {
        val arities = declaration.arity.arityInterval() ?: return null
        if (arities.maximum != null) return arities.minimum

        val head = Head(DeclaringForm.written(declaring, declaration), null, null, declaration.name, declaration.arity)

        return head.identity(declaration, declaring)?.arity ?: arities.minimum
    }

    @RequiresReadLock
    private fun step(use: Use, bound: Boolean = false): List<Preferred> =
        Resolved.step(use, false, bound)

    /**
     * Whether the `import` [found] was reached through brings it in at [arity]: as [Found.imported] says where its
     * source records the arities, which an `import` a `use` injects needs, else as each `import` call in its `via` says.
     */
    @RequiresReadLock
    internal fun admits(found: Found, arity: Int): Boolean {
        found.imported?.let { return arity in it }

        val declaration = found.candidate.declaration

        return found.via.filter { Import.`is`(it) }.all { importCall ->
            Import.filter(importCall, listOf(found.element) + found.via, ElixirLanguageLevelResolver.languageLevelFor(importCall))
                .admits(declaration.name, arity, declaration.capabilities.compileTime)
        }
    }

    private fun admitted(found: Found): Boolean = found.candidate.applicability.admitted

    /**
     * The Symbols of what [delegation] delegates to, read from [feature]'s step's `directlyDelegatedTo` at the use its
     * head is, at what the head passes on, each [placed] one's included.
     */
    @RequiresReadLock
    fun delegatedTo(delegation: Call, feature: Feature): List<Symbol> =
        delegated(delegation, feature)?.let { (found, passed) ->
            symbols(found.map { it to (passed.singleOrNull() ?: namedArity(it, passed)) }) { _, symbol -> symbol }
        }.orEmpty()

    /** The Symbols [delegation]'s head names besides its own: with no `as:`, it calls each target by the head's name. */
    @RequiresReadLock
    fun namedByHead(delegation: Call): List<Symbol> =
        if (Delegation.headKeepsTargetName(delegation)) delegatedTo(delegation, Feature.FIND_USAGES_AND_RENAME) else emptyList()

    /**
     * The delegation whose name [leaf] is, when its head names [symbol], directly or down a chain of delegations without
     * `as:`: [namedByHead] read the other way, at one occurrence of [symbol]'s name.
     */
    @RequiresReadLock
    fun namingByHead(
        leaf: PsiElement,
        symbol: Symbol,
        calledThrough: (Call) -> List<PsiElement> = ::definitionsCalledThrough
    ): Call? {
        val delegation = DeclaringForm.named(leaf)?.takeIf { it.form == Form.DELEGATION }?.call ?: return null

        return delegation.takeIf { calledThrough(it).any { definition -> names(definition, symbol, leaf) } }
    }

    /** Whether [definition] is one of [symbol]'s, for a use at [at]. */
    @RequiresReadLock
    private fun names(definition: PsiElement, symbol: Symbol, at: PsiElement): Boolean =
        when (symbol) {
            is FunctionSymbol -> FunctionSymbol.matches(definition, symbol, at)
            is ProtocolFunction -> symbol.matches(definition)
            else -> false
        }

    /** The definitions [namedByHead]'s Symbols are made from. */
    @RequiresReadLock
    fun definitionsNamedByHead(delegation: Call): List<PsiElement> =
        if (Delegation.headKeepsTargetName(delegation)) {
            delegated(delegation, Feature.FIND_USAGES_AND_RENAME)?.first.orEmpty().map { it.element }
        } else {
            emptyList()
        }

    /**
     * The definitions a call of [delegation] calls by the same name: [definitionsNamedByHead], and theirs in turn along a
     * chain of delegations without `as:`.
     */
    @RequiresReadLock
    fun definitionsCalledThrough(
        delegation: Call,
        namedByHead: (Call) -> List<PsiElement> = ::definitionsNamedByHead
    ): List<PsiElement> =
        (reachable<PsiElement>(delegation) { (it as? Call)?.let(namedByHead).orEmpty() } - delegation).toList()

    /**
     * What [feature]'s step finds [delegation] delegating to at the use its head is, with the arities the head passes on.
     */
    @RequiresReadLock
    private fun delegated(delegation: Call, feature: Feature): Pair<List<Found>, ArityInterval>? {
        val (head, use) = headUse(Delegation.head(delegation)) ?: return null
        val paired = atItsHead(head, use, feature) ?: return null

        return paired.directlyDelegatedTo to (passed(paired, use)?.let(ArityInterval::exactly) ?: use.arity)
    }

    /** [head], a delegation's written head, with the use it is, `null` where it names nothing. */
    @RequiresReadLock
    internal fun headUse(head: PsiElement?): Pair<Call, Use.Named>? =
        (head as? Call)?.let { call -> (Use.of(call) as? Use.Named)?.let { call to it } }

    /** The arity [use], a delegation's head, calls its target at, `null` where that isn't known. */
    internal fun passed(paired: Preferred, use: Use.Named): Int? =
        paired.found.candidate.declaration.arity.passed() ?: use.arity.singleOrNull()

    @RequiresReadLock
    internal fun symbols(found: Found, arity: Int): List<Symbol> {
        val head = found.head
        val declaration = found.candidate.declaration

        return head.namedBy?.let { symbols(head.placedBy!!, it, declaration, arity) }
            ?: head.written?.let { writtenSymbols(found.element, it, declaration, arity) }.orEmpty()
    }

    /**
     * The Symbols [definition] has for [name] at [arity], built as a use's are: a definition is a use of a target that
     * is one of them. A `.beam`'s definition is at the heads its decompiled source writes.
     */
    @RequiresReadLock
    fun symbols(definition: PsiElement, name: String, arity: Int): List<Symbol> =
        declarations(definition, name, arity).flatMap { declaration ->
            DeclaringForm.namedHead(definition, declaration)?.let { writtenSymbols(definition, it, declaration, arity) }.orEmpty()
        }

    /** The declarations [definition], a declaring call or a compiled definition, makes for [name] at an arity that admits [arity]. */
    @RequiresReadLock
    fun declarations(definition: PsiElement, name: String, arity: Int): List<Declaration> =
        declarations(definition).filter { it.name == name && it.arity.admits(arity) }

    /** The declarations [definition], a declaring call or a compiled definition, makes. */
    @RequiresReadLock
    fun declarations(definition: PsiElement): List<Declaration> =
        when (definition) {
            is BeamCallDefinition -> listOf(definition.declaration())
            is Call ->
                sourceFor(Feature.SYMBOL_REFERENCES).declaredForm(definition)
                    ?.let { form -> Declarations.of(form, definition, ResolveState.initial()).mapNotNull { it.declaration } }
                    .orEmpty()
            else -> emptyList()
        }

    /** The Symbols of [declaration], which [definition] makes under its [written] head, at [arity]. */
    @RequiresReadLock
    private fun writtenSymbols(
        definition: PsiElement,
        written: PsiElement,
        declaration: Declaration,
        arity: Int,
    ): List<Symbol> =
        when (val declared = declaration.declared) {
            is Declared.Source -> {
                val call = definition as? Call

                when (declared.form) {
                    Form.CLAUSE, Form.DELEGATION ->
                        call?.let { symbols(it, CallDefinitionHead.nameElement(written), declaration, arity) }
                    Form.EEX_FUNCTION_FROM, Form.GENERATOR_EMBED ->
                        call?.let { symbols(it, DeclaringForm.names(it, declared.form).singleOrNull(), declaration, arity) }
                    Form.EXCEPTION -> call?.let { symbols(it, it.functionNameElement(), declaration, arity) }
                    Form.CALLBACK -> null
                }
            }
            is Declared.Compiled ->
                decompiledHeads(definition, declaration)
                    ?.flatMap { clause -> clause.written?.let { writtenSymbols(clause.call, it, clause.declaration, arity) }.orEmpty() }
                    ?: ((definition as? BeamCallDefinition)?.navigationElement as? Call)
                        ?.let { symbols(it, CallDefinitionClause.nameIdentifier(it), declaration, arity) }
        }.orEmpty()

    /** The text a rename replaces: an atom's content, without its `:` or quotes, or the whole name. */
    @RequiresReadLock
    fun nameRange(nameIdentifier: PsiElement): TextRange =
        when (val name = nameIdentifier.stripAccessExpression()) {
            is ElixirAtom -> contentTextRange(name).shiftRight(name.textRange.startOffset)
            else -> nameIdentifier.textRange
        }

    /**
     * What a rename writes over [nameRange] at a declared name [nameElement] when it is not the new name as given:
     * `true`, `false` and `nil` are atoms written without `:`, so where one is unquoted as a name the new name is written
     * as an atom.
     */
    @RequiresReadLock
    fun nameText(nameElement: PsiElement?): ((String) -> String)? =
        if (nameElement?.stripAccessExpression() is ElixirAtomKeyword) { newName -> InspectAtom.literal(newName) } else null

    /** [nameText] at the declared name over [range] in [file]. */
    @RequiresReadLock
    fun nameTextAt(file: PsiFile, range: TextRange): ((String) -> String)? =
        nameText(PsiTreeUtil.findElementOfClassAtRange(file, range.startOffset, range.endOffset, ElixirAtomKeyword::class.java))

    /**
     * The ranges a caret is on a declared name in: [nameRange], and for an atom also the whole atom, with its `:` and
     * quotes. The platform keeps the narrowest range at the caret, so inside the content the declaration still ties
     * with a reference the atom has, as a module's.
     */
    @RequiresReadLock
    fun declarationRanges(nameElement: PsiElement): List<TextRange> =
        listOfNotNull(nameRange(nameElement), (nameElement.stripAccessExpression() as? ElixirAtom)?.textRange).distinct()

    /** The Symbol of [declaration], which [call] makes under [nameIdentifier], at [arity]: what a use and a declaration share. */
    @RequiresReadLock
    fun symbols(call: Call, nameIdentifier: PsiElement?, declaration: Declaration, arity: Int): List<Symbol> {
        val range = nameIdentifier?.let(::nameRange) ?: return emptyList()
        val modular = CallDefinitionClause.enclosingModularMacroCall(call) ?: return emptyList()
        val owner = FunctionSymbol.owner(modular) ?: return emptyList()
        val macro = FunctionSymbol.isMacro(declaration.capabilities)

        return listOf(
            if (Protocol.`is`(modular)) {
                ProtocolFunction(call.containingFile, range, owner, declaration.name, arity, macro)
            } else {
                // A decompiled clause's `originalFile` is the compiled file the decompiled editor opens.
                FunctionSymbol(
                    call.containingFile.originalFile,
                    range,
                    owner,
                    declaration.name,
                    arity,
                    macro,
                    declaration.arity == ArityKnowledge.Unknown
                )
            }
        )
    }
}

/**
 * [element], as Go To lands on a PSI element. It is no search target and no rename target, so it is navigable only.
 */
@Suppress("UnstableApiUsage")
internal data class Placed(private val element: PsiElement) : NavigatableSymbol {
    override fun createPointer(): Pointer<out Placed> {
        if (element is PsiFile) return Pointer.delegatingPointer(SmartPointerManager.createPointer(element), ::Placed)

        val elementClass = element.javaClass

        return fragmentPointer(element.containingFile, element.textRange) { restoredFile, restoredRange ->
            PsiTreeUtil.findElementOfClassAtRange(restoredFile, restoredRange.startOffset, restoredRange.endOffset, elementClass)
                ?.let(::Placed)
        } ?: Pointer.delegatingPointer(SmartPointerManager.createPointer(element), ::Placed)
    }

    override fun getNavigationTargets(project: Project): Collection<NavigationTarget> =
        listOf(SymbolNavigationService.getInstance().psiElementNavigationTarget(element))
}
