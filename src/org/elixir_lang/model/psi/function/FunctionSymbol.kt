package org.elixir_lang.model.psi.function

import com.intellij.find.usages.api.SearchTarget
import com.intellij.find.usages.api.UsageHandler
import com.intellij.icons.AllIcons
import com.intellij.model.Pointer
import com.intellij.navigation.NavigatableSymbol
import com.intellij.navigation.SymbolNavigationService
import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.TextRange
import com.intellij.platform.backend.navigation.NavigationRequest
import com.intellij.platform.backend.navigation.NavigationTarget
import com.intellij.platform.backend.presentation.TargetPresentation
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.ResolveState
import com.intellij.psi.search.SearchScope
import com.intellij.psi.util.CachedValueProvider
import com.intellij.psi.util.CachedValuesManager
import com.intellij.psi.util.PsiModificationTracker
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.Module
import org.elixir_lang.NameArityInterval
import org.elixir_lang.beam.CompiledIdentity
import org.elixir_lang.call.Visibility
import org.elixir_lang.code.InspectAtom
import org.elixir_lang.code_insight.defaults
import org.elixir_lang.code_insight.haveOneKey
import org.elixir_lang.declaration.Capabilities
import org.elixir_lang.declaration.Feature
import org.elixir_lang.declaration.Form
import org.elixir_lang.declaration.Presentation
import org.elixir_lang.declaration.compiledIn
import org.elixir_lang.declaration.keyedIdentity
import org.elixir_lang.expander.CompiledDefaults
import org.elixir_lang.model.psi.AsReason
import org.elixir_lang.model.psi.ElixirRenameTarget
import org.elixir_lang.model.psi.ElixirSymbolWithUsages
import org.elixir_lang.model.psi.ElixirUsageQueries
import org.elixir_lang.model.psi.GainingAs
import org.elixir_lang.model.psi.RenameClosure
import org.elixir_lang.model.psi.callback.CallbackImplementation
import org.elixir_lang.model.psi.declarationRefusal
import org.elixir_lang.model.psi.module.ModuleReference
import org.elixir_lang.model.psi.protocol.ProtocolImplementation
import org.elixir_lang.model.psi.anchoredPlace
import org.elixir_lang.model.psi.placePointer
import org.elixir_lang.navigation.DeclarationHead
import org.elixir_lang.psi.CallDefinitionClause
import org.elixir_lang.psi.Implementation
import org.elixir_lang.psi.Modular
import org.elixir_lang.psi.Protocol
import org.elixir_lang.psi.arityInterval
import org.elixir_lang.psi.call.Call
import org.elixir_lang.psi.impl.call.CanonicallyNamedImpl
import org.elixir_lang.psi.impl.call.OwnIdentity
import org.elixir_lang.psi.isDefaultArgument
import org.elixir_lang.psi.scope.call_definition_clause.DeclaringForm
import org.elixir_lang.psi.scope.call_definition_clause.Declarations
import org.elixir_lang.psi.stub.type.call.Stub
import org.elixir_lang.structure_view.element.CallDefinitionHead
import org.elixir_lang.structure_view.element.Delegation
import java.util.*

/**
 * Symbol representing a single `def`/`defp`/`defmacro`/`defmacrop`/`defguard`/`defguardp` clause
 * in a regular module (not inside a `defprotocol` - those are `ProtocolFunction`).
 *
 * "Usages" are the call sites that invoke it, computed by `ElixirSymbolUsageSearcher`.
 *
 * NOTE: intentionally a regular class, not a `data class` - [equals]/[hashCode] are by semantic
 * identity and must NOT include [file]/[range].
 */
@Suppress("UnstableApiUsage")
class FunctionSymbol(
    override val file: PsiFile,
    override val range: TextRange,
    /** The module it is defined in, as [owner] keys it. */
    val owner: Owner,
    val name: String,
    val arity: Int,
    val macro: Boolean,
    /** Made from a definition whose arity can't be known yet, so at [arity] as at any other. */
    val ofUnknownArity: Boolean = false
) : ElixirRenameTarget, NavigatableSymbol, SearchTarget {
    /** The [Owner.moduleName] of the module it is defined in, which the Symbol is equal by. */
    val moduleName: String get() = owner.moduleName

    /** What [moduleName]'s module is shown as: [Owner.shownName]. */
    val shownModuleName: String get() = owner.shownName

    /** Written in a `quote` that [moduleName] injects, so it is no definition of [moduleName]'s own. */
    val injected: Boolean get() = owner.injected

    override val searchText: String get() = name
    override val targetName: String get() = name

    override val declarationTextByName: ((String) -> String)?
        get() = UseSymbols.nameTextAt(file, range)

    override fun createPointer(): Pointer<out FunctionSymbol> {
        val owner = this.owner
        val name = this.name
        val arity = this.arity
        val macro = this.macro
        val ofUnknownArity = this.ofUnknownArity
        return placePointer(file, range, anchored = { declaringCallPlace(file, range) }) { restoredFile, restoredRange ->
            restoredOwner(owner, restoredFile, restoredRange)?.let { restoredOwner ->
                FunctionSymbol(restoredFile, restoredRange, restoredOwner, name, arity, macro, ofUnknownArity)
            }
        }
    }

    // --- NavigatableSymbol ---
    /** A delegation's Go To lands on every declaration of what it delegates to, or on the delegation when that is nothing. */
    @RequiresReadLock
    override fun getNavigationTargets(project: Project): Collection<NavigationTarget> =
        anchor()
            ?.takeIf { it.form == Form.DELEGATION }
            ?.let { UseSymbols.delegatedTo(it.call, Feature.SYMBOL_REFERENCES) }
            // A target that is a delegation too is landed on, not followed.
            ?.flatMap { target ->
                (target as? FunctionSymbol)?.let { listOf(Place(it)) } ?: SymbolNavigationService.getInstance().getNavigationTargets(project, target)
            }
            ?.ifEmpty { null }
            ?: listOf(Place(this))

    /** Where [symbol] is declared, as a row of Go To. */
    private class Place(private val symbol: FunctionSymbol) : NavigationTarget {
        override fun createPointer(): Pointer<out NavigationTarget> = Pointer.delegatingPointer(symbol.createPointer(), ::Place)

        override fun computePresentation(): TargetPresentation = symbol.presentation()

        override fun navigationRequest(): NavigationRequest? = NavigationRequest.sourceNavigationRequest(symbol.file, symbol.range)
    }

    // --- SearchTarget ---
    override val maximalSearchScope: SearchScope? get() = null

    override val usageHandler: UsageHandler
        get() = UsageHandler.createEmptyUsageHandler("$name/$arity")

    override fun presentation(): TargetPresentation =
        TargetPresentation.builder(headText() ?: owner.functionName(name, arity))
            .containerText(shownModuleName)
            .icon(if (macro) AllIcons.Nodes.AbstractMethod else AllIcons.Nodes.Method)
            .presentation()

    /** The declaring call whose name this Symbol's range is. */
    @RequiresReadLock
    private fun anchor(): DeclaringForm.Declaring? = declaringAt(file, range)

    /** The `defdelegate` this Symbol is declared by, `null` for any other declaring form. */
    @RequiresReadLock
    fun delegation(): Call? = anchor()?.takeIf { it.form == Form.DELEGATION }?.call

    @RequiresReadLock
    private fun headText(): String? {
        val (call, form) = anchor() ?: return null
        val declaration = Declarations.named(form, call, name) ?: return null

        return DeclarationHead.text(declaration, call)
    }

    /**
     * The callbacks the definition this symbol is made from, a clause or a `defdelegate`, implements, and the protocol
     * functions each protocol `def` it implements declares. A clause implements them at the arities the clause that
     * declares its defaults covers.
     */
    @RequiresReadLock
    fun implementedMembers(): List<ElixirSymbolWithUsages> =
        anchor()
            ?.takeIf { it.form == Form.CLAUSE || it.form == Form.DELEGATION }
            ?.call
            ?.let { CallbackImplementation.implementedCallbacks(it) + ProtocolImplementation.membersOfImplementedDefs(it) }
            .orEmpty()

    @RequiresReadLock
    override fun renamedWith(): List<ElixirSymbolWithUsages> =
        (reachable<ElixirSymbolWithUsages>(this) { (it as? FunctionSymbol)?.renamedDirectlyWith().orEmpty() } - this).toList()

    @RequiresReadLock
    private fun renamedDirectlyWith(): List<ElixirSymbolWithUsages> = implementedMembers() + namedByHead()

    @RequiresReadLock
    override fun renameClosure(): RenameClosure = renameClosure(this)

    /** The Symbols the head this Symbol is declared by names besides it: [UseSymbols.namedByHead]. */
    @RequiresReadLock
    fun namedByHead(): List<ElixirSymbolWithUsages> =
        anchor()?.call?.let(UseSymbols::namedByHead).orEmpty().filterIsInstance<ElixirSymbolWithUsages>()

    /** `as:` can only be added to options that are a keyword list. */
    @RequiresReadLock
    override fun delegationRefusal(): String? =
        delegation()
            ?.takeIf { Delegation.asOffset(it) == null }
            ?.let { "its options are not a keyword list, so `as:` cannot be added" }

    override fun newNameRefusal(newName: String): String? = nameRefusal(newName)

    /**
     * An embed's or `defexception`'s call does not write the function's name, an EEx function's calls through an
     * `import` and its `only:` keys are not found as its uses, and a function a `quote` injects is called in modules
     * not known until it is used, so a rename of what they declare would not rewrite it whole.
     */
    @get:RequiresReadLock
    override val declaringMacro: String?
        get() = if (injected) "quote" else file.findElementAt(range.startOffset)
            ?.let(DeclaringForm::enclosing)
            ?.takeIf { (_, form) ->
                when (form) {
                    Form.EEX_FUNCTION_FROM, Form.GENERATOR_EMBED, Form.EXCEPTION -> true
                    Form.CLAUSE, Form.DELEGATION, Form.CALLBACK -> false
                }
            }
            ?.call
            ?.functionName()

    override fun equals(other: Any?): Boolean =
        other is FunctionSymbol && sameApartFromArity(other) && other.arity == arity && other.ofUnknownArity == ofUnknownArity

    private fun sameApartFromArity(other: FunctionSymbol): Boolean =
        other.owner == owner && other.name == name && other.macro == macro

    override fun hashCode(): Int = Objects.hash(owner, name, arity, macro, ofUnknownArity)

    override fun toString(): String =
        "FunctionSymbol($moduleName.$name/$arity, macro=$macro${if (injected) ", injected" else ""}" +
            "${if (ofUnknownArity) ", of unknown arity" else ""})"

    /**
     * The module a definition keys to, [injected] when the definition is written in a `quote` inside it, and what that
     * module is shown as.
     */
    data class Owner(val moduleName: String, val injected: Boolean, val shownName: String) {
        /** Equal by what a definition keys to, [moduleName] and [injected]: [shownName] is only what is shown. */
        override fun equals(other: Any?): Boolean =
            other is Owner && other.moduleName == moduleName && other.injected == injected

        override fun hashCode(): Int = Objects.hash(moduleName, injected)

        /** The function [name]/[arity] of this module as `Module.name/arity`, with a module shown as written left as it is. */
        fun functionName(name: String, arity: Int): String =
            InspectAtom.functionName(if (shownName == moduleName) Module.inspect(moduleName) else shownName, name, arity)
    }

    companion object {
        /** The declaring call whose name [range] of [file] is. */
        @RequiresReadLock
        private fun declaringAt(file: PsiFile, range: TextRange): DeclaringForm.Declaring? =
            file.findElementAt(range.startOffset)
                ?.let(DeclaringForm::named)
                ?.takeIf { (call, form) -> declaredNameRange(call, form) == range }

        @RequiresReadLock
        private fun declaredNameRange(call: Call, form: Form): TextRange? =
            DeclaringForm.names(call, form).singleOrNull()?.let(UseSymbols::nameRange)

        /** A pointer to the name at [range] in [file] through its declaring call, which it holds; null where it names none. */
        @RequiresReadLock
        internal fun declaringCallPlace(file: PsiFile, range: TextRange): Pointer<Pair<PsiFile, TextRange>>? {
            // Anchor to the declaring call (a stable ancestor) rather than to the name element or a bare file range: an
            // in-place (Shift+F6) rename fully replaces the name's text, which swaps out the name leaf (collapsing a
            // pointer anchored to it) and collapses a plain range marker to an empty range - either way the subsequent
            // programmatic commit edits the wrong range and applies nothing. The declaring call survives the name's
            // replacement, so its name's range is recomputed correctly on restore.
            val (call, form) = declaringAt(file, range) ?: return null

            return anchoredPlace(call, file) { declaredNameRange(it, form) }
        }

        /**
         * What a rename from [start] renames besides it, the same from every member: what each renames with directly
         * (only its implemented members, for a delegation without `as:` that gains one instead, as its targets are not
         * found or their own rename would be refused) and each delegation without `as:` a member's rename renames
         * ([ElixirUsageQueries.DelegationsRenamedWith]), to a fixed point.
         */
        @RequiresReadLock
        fun renameClosure(start: ElixirSymbolWithUsages): RenameClosure {
            val walk = RenameWalk()
            val own = Node(start)
            val nodes = walk.closure(own)

            return RenameClosure(
                (nodes.map(Node::symbol).toSet() - start).toList(),
                walk.gainingAs(own),
                (nodes - own).mapNotNull(walk::gainingAs)
            )
        }

        /**
         * A symbol a rename's walk reaches, a delegation by its declaration: the implementations of a protocol function
         * are one Symbol, and each delegation among them calls its own targets, is named by its own delegations' heads and
         * gains its own `as:`.
         */
        private class Node(val symbol: ElixirSymbolWithUsages) {
            private val key: Any = (symbol as? FunctionSymbol)?.delegation() ?: symbol

            override fun equals(other: Any?): Boolean = other is Node && other.key == key

            override fun hashCode(): Int = key.hashCode()
        }

        /** One rename's walk, which keeps what it reads of each symbol, and each delegation's `as:` answer, for the rename. */
        private class RenameWalk {
            private val direct = HashMap<Node, List<ElixirSymbolWithUsages>>()
            private val implemented = HashMap<Node, List<ElixirSymbolWithUsages>>()
            private val incoming = HashMap<Node, List<FunctionSymbol>>()
            private val delegations = ElixirUsageQueries.DelegationsRenamedWith()

            /** Each delegation's answer, in the order each was first asked. */
            private val gains = LinkedHashMap<Node, Answer>()

            private sealed interface Answer {
                /** The delegation's answer is being worked out. */
                data object Pending : Answer

                data object RenamesWithTargets : Answer

                data class GainsAs(val reason: AsReason) : Answer
            }

            /** [start] and what renames with it, to a fixed point. */
            @RequiresReadLock
            fun closure(start: Node): Set<Node> = reachable(start, ::step)

            @RequiresReadLock
            private fun step(node: Node): List<Node> {
                val symbol = node.symbol
                val own = when {
                    symbol !is FunctionSymbol -> emptyList()
                    asReason(node) != null -> implemented.getOrPut(node) { symbol.implementedMembers() }
                    else -> direct.getOrPut(node) { symbol.renamedDirectlyWith() }
                }

                return (own + incoming.getOrPut(node) { delegations.of(symbol).flatMap(::fromDelegation) })
                    .map(::Node)
            }

            /**
             * Why [node], a delegation without `as:`, calls its targets by the head's name where the rename cannot
             * take them with it, or `null` when it renames with them: none is found, or the rename of one would be
             * refused for what renames with it, the first of them in the order the targets and their closures are
             * read. A delegation met again while its own answer is being worked out is taken as renaming with its
             * targets, so when its answer is that it gains `as:`, the answers worked out meanwhile are worked out again.
             */
            @RequiresReadLock
            private fun asReason(node: Node): AsReason? {
                val symbol = node.symbol as? FunctionSymbol ?: return null
                if (symbol.delegation()?.let(Delegation::headKeepsTargetName) != true) return null
                gains[node]?.let { return (it as? Answer.GainsAs)?.reason }

                val asked = gains.size
                gains[node] = Answer.Pending
                val targets = symbol.namedByHead()
                val reason = if (targets.isEmpty()) AsReason.TargetNotFound else targets.firstNotNullOfOrNull(::refusalReason)

                if (reason != null) gains.keys.drop(asked + 1).forEach(gains::remove)
                gains[node] = reason?.let(Answer::GainsAs) ?: Answer.RenamesWithTargets

                return reason
            }

            /** The first refusal in [target]'s closure, as the reason the delegation to it gains `as:`. */
            @RequiresReadLock
            private fun refusalReason(target: ElixirSymbolWithUsages): AsReason? {
                val start = Node(target)

                return closure(start).firstNotNullOfOrNull { member ->
                    declarationRefusal(member.symbol)?.let { refusal ->
                        val shown = shownName(target)

                        if (member == start) AsReason.TargetRefused(shown, refusal) else AsReason.RenamedWithTargetRefused(shown, refusal)
                    }
                }
            }

            /** [node] with why it gains `as:`, or `null` when it renames with its targets. */
            @RequiresReadLock
            fun gainingAs(node: Node): GainingAs? =
                (node.symbol as? FunctionSymbol)?.let { delegation -> asReason(node)?.let { GainingAs(delegation, it) } }

            /** A [FunctionSymbol]'s presentation can be its head's text, which can hold `{`. */
            @RequiresReadLock
            private fun shownName(symbol: ElixirSymbolWithUsages): String =
                if (symbol is FunctionSymbol) {
                    symbol.owner.functionName(symbol.name, symbol.arity)
                } else {
                    (symbol as? ElixirRenameTarget)?.presentation()?.presentableText ?: symbol.searchText
                }
        }

        /** Why `def name(...)` cannot take [newName] unquoted, or `null` when it can. */
        fun nameRefusal(newName: String): String? =
            when {
                newName.isEmpty() -> "A function name can't be empty"
                InspectAtom.localCall(newName) == newName -> null
                else -> "$newName is not a function name"
            }

        /** Whether a declaration with [capabilities] is presented as a macro: a guard is, as it is expanded at compile time. */
        fun isMacro(capabilities: Capabilities): Boolean =
            when (capabilities.presentation) {
                Presentation.FUNCTION -> false
                Presentation.MACRO, Presentation.GUARD -> true
            }

        /**
         * The module a function defined directly in [modular] keys to: a `defmodule`'s or `defprotocol`'s
         * [CanonicallyNamedImpl.identity], and a `defimpl`'s protocol, so every implementation of a function is one. In
         * a `quote`, the module around it, marked injected: the modules the `quote` lands in are not known here.
         */
        @RequiresReadLock
        fun owner(modular: Call): Owner? {
            val keyed = generateSequence(modular) { CallDefinitionClause.enclosingModularMacroCall(it) }
                .firstOrNull { Stub.isModular(it) }
                ?: return null
            val injected = keyed != modular

            return if (Implementation.`is`(keyed)) {
                protocolOwner(keyed)?.copy(injected = injected)
            } else {
                val moduleName = CanonicallyNamedImpl.identity(keyed) ?: return null

                Owner(moduleName, injected, CanonicallyNamedImpl.shownName(keyed, moduleName))
            }
        }

        /**
         * The protocol [defimpl]'s functions key to: the one [Implementation.protocols] gives, as its own functions key,
         * else the protocol as written, where nothing [defimpl] defines implements a protocol function, so
         * [helperImplementation] keeps each to [defimpl].
         */
        @RequiresReadLock
        private fun protocolOwner(defimpl: Call): Owner? =
            Implementation.protocols(defimpl).firstNotNullOfOrNull { protocol ->
                ModuleReference.declaration(protocol)?.let(::owner)
            } ?: Implementation.protocolName(defimpl)?.let { Owner(it, injected = false, shownName = it) }

        /** [owner] once its Symbol is restored at [range] in [file], as [OwnIdentity.restored] gives it. */
        @RequiresReadLock
        internal fun restoredOwner(owner: Owner, file: PsiFile, range: TextRange): Owner? =
            OwnIdentity.restored(owner.moduleName, owner) { ownerAt(file, range) }

        /** The [owner] of the definition whose name is at [range] in [file]. */
        @RequiresReadLock
        private fun ownerAt(file: PsiFile, range: TextRange): Owner? =
            file.findElementAt(range.startOffset)
                ?.let(DeclaringForm::enclosing)
                ?.call
                ?.let(CallDefinitionClause::enclosingModularMacroCall)
                ?.let(::owner)

        /**
         * Build the [FunctionSymbol] symbol(s) for a `def`/`defp`/`defmacro`/`defmacrop` clause in a regular
         * module (not inside a `defprotocol` - those are `ProtocolFunction`).
         *
         * Returns empty list if:
         * - [clause] is not a call-definition clause, or
         * - the clause is directly inside a `defprotocol` (use `ProtocolFunction.fromClause` instead), or
         * - the module name or name/arity cannot be determined.
         */
        @RequiresReadLock
        fun fromClause(clause: Call): List<FunctionSymbol> {
            if (!CallDefinitionClause.`is`(clause)) return emptyList()
            val enclosingModular = CallDefinitionClause.enclosingModularMacroCall(clause) ?: return emptyList()
            // Protocol function declarations are owned by ProtocolFunction, not FunctionSymbol.
            if (Protocol.`is`(enclosingModular)) return emptyList()
            val owner = owner(enclosingModular) ?: return emptyList()
            val declaration = Declarations.first(Form.CLAUSE, clause, ResolveState.initial()) ?: return emptyList()
            val arities = declaration.arity.arityInterval() ?: return emptyList()
            val nameId = CallDefinitionClause.nameIdentifier(clause) ?: return emptyList()
            val macro = isMacro(declaration.capabilities)
            // For a decompiled beam function, this clause lives in an in-memory mirror file built from the `.beam`'s
            // decompiled text; its `originalFile` is the navigable compiled file whose virtual file opens the
            // decompiled editor at these offsets. For a source function `originalFile` is the file itself (no-op).
            val declarationFile = clause.containingFile.originalFile
            val declared = if (arities.maximum != null) arities.closed() else listOfNotNull(UseSymbols.headArity(declaration, clause))

            return declared.map { arity ->
                FunctionSymbol(declarationFile, UseSymbols.nameRange(nameId), owner, declaration.name, arity, macro)
            }
        }

        /**
         * The functions [definition] defines: a clause, a `.beam` definition through its decompiled clause, or a
         * `defdelegate`. Empty for anything else.
         */
        @RequiresReadLock
        fun fromDefinition(definition: PsiElement): List<FunctionSymbol> {
            definitionClause(definition)?.let { return fromClause(it) }

            return (definition as? Call)?.takeIf { Delegation.`is`(it) }?.let { fromDelegation(it) }.orEmpty()
        }

        /**
         * Whether a use at [at] that reaches [definition] is a use of [symbol]: the one place that says so.
         *
         * A definition of any form is a use of a symbol it has at that symbol's arity ([UseSymbols.symbols]), and a
         * `.beam`'s export also of its function's symbol at another arity ([isExportOf]); a clause also of a symbol of
         * the clause that declares its defaults ([defaultsClausesCovering]). A `defimpl` is the exception. There
         * every implementation of a function has one symbol, the protocol's, so a definition that implements no
         * protocol function, such as a helper, is a use of [symbol] only when [symbol] is made from a clause of the
         * same function in the same `defimpl`. A `defdelegate` is a use of the symbol made from it alone,
         * found by its file and head range, since a sibling `defimpl`'s `defdelegate` has an equal symbol; and never at
         * its own head, which its declaration already gives.
         */
        @RequiresReadLock
        fun matches(definition: PsiElement, symbol: FunctionSymbol, at: PsiElement): Boolean =
            matchesDefinition(definition, symbol, at) ||
                (definition as? Call)
                    ?.let { defaultsClausesCovering(it, symbol) }
                    .orEmpty()
                    .any { matchesDefinition(it, symbol, at) }

        /** [matches], asked of [definition] alone. */
        @RequiresReadLock
        private fun matchesDefinition(definition: PsiElement, symbol: FunctionSymbol, at: PsiElement): Boolean {
            if (symbol !in UseSymbols.symbols(definition, symbol.name, symbol.arity) && !isExportOf(definition, symbol)) return false

            val call = definitionClause(definition) ?: definition as? Call ?: return true
            if (!Delegation.`is`(call)) return isInItsImplementation(call, symbol)

            val head = Delegation.nameIdentifier(call) ?: return false
            val atOwnHead = PsiTreeUtil.isAncestor(head, at, false) || PsiTreeUtil.isAncestor(at, head, false)

            return !atOwnHead && isMadeFrom(symbol, call, head)
        }

        /**
         * Whether [definition] is a `.beam`'s export, at another arity, of the function [symbol] is one arity of: a compiled
         * definition, or its clause in the decompiled text.
         */
        @RequiresReadLock
        private fun isExportOf(definition: PsiElement, symbol: FunctionSymbol): Boolean =
            UseSymbols.declarations(definition).any { declaration ->
                val beam = declaration.takeIf { it.name == symbol.name }?.compiledIn() ?: return@any false
                val arity = UseSymbols.headArity(declaration, definition)?.takeIf { it != symbol.arity } ?: return@any false

                val function = CompiledIdentity.of(beam, symbol.name, symbol.arity)

                function == declaration.keyedIdentity() &&
                    listOf(arity, symbol.arity).all { CompiledDefaults.cover(beam, function, it) } &&
                    UseSymbols.symbols(definition, declaration.name, arity).any { own ->
                        own is FunctionSymbol && own.sameApartFromArity(symbol)
                    }
            }

        /**
         * What tells two definitions apart where [matches] cannot rely on symbol equality: a clause's symbols, each with
         * the `defimpl` it is tied to when its clause implements nothing, and a `defdelegate`'s file and head range.
         */
        @RequiresReadLock
        fun definitionKey(definition: PsiElement): Any? {
            definitionClause(definition)?.let { clause -> return fromClause(clause).map { it to helperImplementation(it) } }

            val delegation = (definition as? Call)?.takeIf { Delegation.`is`(it) } ?: return null
            val head = Delegation.nameIdentifier(delegation) ?: return null

            return delegation.containingFile.originalFile.let { it.virtualFile ?: it } to head.textRange
        }

        /**
         * Whether [clause] is a declaration in [symbol]'s function family: a clause of the same module, name, arity
         * and kind, the protocol's own included, or one whose defaults such a clause declares. A clause in a `defimpl`
         * is a member as [matches] says.
         */
        @RequiresReadLock
        fun isFamilyMember(clause: Call, symbol: FunctionSymbol): Boolean {
            val enclosingModular = CallDefinitionClause.enclosingModularMacroCall(clause) ?: return false
            val isMember: (Call) -> Boolean = when {
                Implementation.`is`(enclosingModular) -> { member -> matchesClause(member, symbol) }
                helperImplementation(symbol) != null || owner(enclosingModular) != symbol.owner -> return false
                else -> { member -> declares(member, symbol) }
            }

            return isMember(clause) || defaultsClausesCovering(clause, symbol).any(isMember)
        }

        /** Whether [clause], in [symbol]'s module, has its name, arity and kind. */
        @RequiresReadLock
        private fun declares(clause: Call, symbol: FunctionSymbol): Boolean {
            val nameArity = CallDefinitionClause.nameArityInterval(clause, ResolveState.initial()) ?: return false

            return nameArity.name == symbol.name &&
                symbol.arity in nameArity.arityInterval &&
                (CallDefinitionClause.capabilities(clause)?.let(::isMacro) == true) == symbol.macro
        }

        /** The [defaultsClauses] of [clause] when [symbol] is at an arity below its own, which only they can cover. */
        @RequiresReadLock
        private fun defaultsClausesCovering(clause: Call, symbol: FunctionSymbol): List<Call> =
            CallDefinitionClause.knownWrittenNameArityInterval(clause)
                ?.takeIf { it.name == symbol.name && symbol.arity < it.arityInterval.minimum }
                ?.let { defaultsClauses(clause) }
                .orEmpty()

        /**
         * The clauses that declare the defaults of the definition [clause] is one of, itself included, or of one it
         * overrides, whose defaults call it. A definition's clauses are all of one kind, `def`, `defp`, `defmacro` or
         * `defmacrop`, a guard being a macro. Branches of an `if` may each define another kind.
         */
        @RequiresReadLock
        fun defaultsClauses(clause: Call): List<Call> {
            val modular = CallDefinitionClause.enclosingModularMacroCall(clause) ?: return emptyList()
            val nameArity = CallDefinitionClause.knownWrittenNameArityInterval(clause) ?: return emptyList()
            val kind = kind(clause)

            return defaultedOrSpliced(modular)
                .filter { (declaring, declared) ->
                    declared.arityInterval.defaults() > 0 && haveOneKey(declared, nameArity) && kind(declaring) == kind
                }
                .map { (declaring, _) -> declaring }
        }

        /** Which of Elixir's four kinds of definition [clause] is a clause of: whether it is a macro, and its visibility. */
        @RequiresReadLock
        private fun kind(clause: Call): Pair<Boolean, Visibility>? =
            CallDefinitionClause.capabilities(clause)?.let { isMacro(it) to it.visibility }

        /** The clauses that give [definition]'s function its arities: its [defaultsClauses], or itself where there are none. */
        @RequiresReadLock
        fun arityClauses(definition: Call): List<Call> = defaultsClauses(definition).ifEmpty { listOf(definition) }

        /** Whether [definition]'s function takes [arity] arguments, at one of the arities its [arityClauses] give it. */
        @RequiresReadLock
        fun takes(definition: Call, arity: Int): Boolean =
            arityClauses(definition).any { headTakes(it, arity) }

        /** Whether [clause]'s own head takes [arity] arguments, whatever defaults another head declares. */
        @RequiresReadLock
        fun headTakes(clause: Call, arity: Int): Boolean =
            CallDefinitionClause.nameArityInterval(clause, ResolveState.initial())?.arityInterval?.contains(arity) == true

        /**
         * The heads of [clause]'s name and kind, whatever their arities, that declare a default, where one of that name and
         * kind writes an `unquote_splicing`: which of them are then one function's depends on what the splice brings.
         */
        @RequiresReadLock
        fun defaultsBesideSplices(clause: Call): List<Call> {
            val modular = CallDefinitionClause.enclosingModularMacroCall(clause) ?: return emptyList()
            val name = CallDefinitionClause.knownWrittenNameArityInterval(clause)?.name ?: return emptyList()
            val kind = kind(clause)
            val heads = defaultedOrSpliced(modular).filter { (head, written) -> written.name == name && kind(head) == kind }

            if (heads.none { (_, written) -> written.arityInterval.maximum == null }) return emptyList()

            return heads.map { (head, _) -> head }.filter { head ->
                CallDefinitionClause.head(head)?.let(CallDefinitionHead::writtenParameters).orEmpty().any { it.isDefaultArgument() }
            }
        }

        /** Each clause of [modular] whose head declares defaults or writes an `unquote_splicing`, in source order. */
        @RequiresReadLock
        private fun defaultedOrSpliced(modular: Call): List<Pair<Call, NameArityInterval>> =
            CachedValuesManager.getCachedValue(modular) {
                val clauses = Modular.callDefinitionClauseCallSequence(modular).mapNotNull { clause ->
                    ProgressManager.checkCanceled()

                    CallDefinitionClause.knownWrittenNameArityInterval(clause)
                        ?.takeIf { it.arityInterval.defaults() > 0 || it.arityInterval.maximum == null }
                        ?.let { clause to it }
                }.toList()

                // The file as well: a non-physical file's edits do not move MODIFICATION_COUNT.
                CachedValueProvider.Result.create(clauses, PsiModificationTracker.MODIFICATION_COUNT, modular.containingFile)
            }

        @RequiresReadLock
        private fun matchesClause(clause: Call, symbol: FunctionSymbol): Boolean =
            symbol in fromClause(clause) && isInItsImplementation(clause, symbol)

        /** Whether [definition], one of [symbol]'s, is not in a `defimpl`, or is in one where [matches] counts it as [symbol]'s. */
        @RequiresReadLock
        private fun isInItsImplementation(definition: Call, symbol: FunctionSymbol): Boolean {
            val enclosingModular = CallDefinitionClause.enclosingModularMacroCall(definition) ?: return false
            if (!Implementation.`is`(enclosingModular)) return true

            helperImplementation(symbol)?.let { return it == enclosingModular }

            return implements(definition, symbol)
        }

        /**
         * The `defimpl` of the definition [symbol] is made from when that definition implements no protocol function,
         * whether a `defp` or a public `def` the protocol does not declare, of any form but a `defdelegate`, else `null`.
         */
        @RequiresReadLock
        private fun helperImplementation(symbol: FunctionSymbol): Call? {
            val definition = symbol.anchor()?.takeUnless { it.form == Form.DELEGATION }?.call ?: return null
            val enclosingModular = CallDefinitionClause.enclosingModularMacroCall(definition)?.takeIf { Implementation.`is`(it) }
                ?: return null

            return enclosingModular.takeUnless { implements(definition, symbol) }
        }

        /** Whether [definition], in a `defimpl`, implements the protocol function [symbol] is named by. */
        @RequiresReadLock
        private fun implements(definition: Call, symbol: FunctionSymbol): Boolean =
            ProtocolImplementation.implementsMember(definition, symbol.name, symbol.arity, symbol.macro)

        @RequiresReadLock
        fun isMadeFrom(symbol: FunctionSymbol, definition: Call, head: PsiElement): Boolean =
            // A pointer into a `.beam`'s decompiled text restores its Symbol on the mirror, which has no virtual file.
            definition.containingFile.originalFile.virtualFile == symbol.file.originalFile.virtualFile &&
                UseSymbols.nameRange(head) == symbol.range

        /**
         * The symbols a `defdelegate` declares in its own module.
         *
         * A delegation declares a function whether or not `to:` resolves, and [fromClause] cannot
         * express it because `Delegation.is` and `CallDefinitionClause.is` are disjoint.
         */
        @RequiresReadLock
        fun fromDelegation(delegation: Call): List<FunctionSymbol> {
            val declaration = Delegation.declaration(delegation, ResolveState.initial()) ?: return emptyList()
            val enclosingModular = CallDefinitionClause.enclosingModularMacroCall(delegation) ?: return emptyList()
            if (Protocol.`is`(enclosingModular)) return emptyList()
            val owner = owner(enclosingModular) ?: return emptyList()
            val arityInterval = declaration.arity.arityInterval() ?: return emptyList()
            val nameId = Delegation.nameIdentifier(delegation) ?: return emptyList()
            val declarationFile = delegation.containingFile.originalFile

            return arityInterval.closed().map { arity ->
                FunctionSymbol(declarationFile, UseSymbols.nameRange(nameId), owner, declaration.name, arity, isMacro(declaration.capabilities))
            }
        }
    }
}
