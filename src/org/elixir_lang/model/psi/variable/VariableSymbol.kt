package org.elixir_lang.model.psi.variable

import com.intellij.find.usages.api.SearchTarget
import com.intellij.find.usages.api.UsageHandler
import com.intellij.icons.AllIcons
import com.intellij.model.Pointer
import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.util.TextRange
import com.intellij.platform.backend.navigation.NavigationRequest
import com.intellij.platform.backend.navigation.NavigationTarget
import com.intellij.platform.backend.presentation.TargetPresentation
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiNameIdentifierOwner
import com.intellij.psi.search.SearchScope
import com.intellij.psi.util.CachedValueProvider
import com.intellij.psi.util.CachedValuesManager
import com.intellij.psi.util.PsiModificationTracker
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.expander.isSpecialFormName
import org.elixir_lang.heex.TemplateBindings
import org.elixir_lang.lowering.AtomName
import org.elixir_lang.model.psi.ElixirRenameTarget
import org.elixir_lang.model.psi.atom.contentElement
import org.elixir_lang.model.psi.placeInAncestor
import org.elixir_lang.model.psi.placePointer
import org.elixir_lang.psi.ElixirAtom
import org.elixir_lang.psi.ElixirKeywordKey
import org.elixir_lang.psi.ElixirVariable
import org.elixir_lang.psi.QuoteMacro
import org.elixir_lang.psi.CallDefinitionClause
import org.elixir_lang.psi.UnqualifiedBracketOperation
import org.elixir_lang.psi.UnqualifiedNoArgumentsCall
import org.elixir_lang.psi.__module__.CompiledBy
import org.elixir_lang.psi.__module__.compiledBy
import org.elixir_lang.psi.call.Call
import org.elixir_lang.psi.impl.PsiNamedElementImpl
import org.elixir_lang.psi.impl.declarations.UseScopeImpl
import org.elixir_lang.psi.call.name.Function
import org.elixir_lang.psi.call.name.Module
import org.elixir_lang.psi.scope.call_definition_clause.DeclaringForm
import org.elixir_lang.psi.scope.variable.BindingPattern
import org.elixir_lang.psi.scope.variable.MultiResolve
import org.elixir_lang.reference.CaptureNameArity
import java.util.*

@Suppress("UnstableApiUsage")
class VariableSymbol(
    override val file: PsiFile,
    override val range: TextRange,
    val name: String,
    val kind: Kind
) : ElixirRenameTarget, NavigationTarget, SearchTarget {
    enum class Kind {
        PARAMETER,
        VARIABLE,
        IGNORED
    }

    override val searchText: String get() = name
    override val targetName: String get() = name

    override fun createPointer(): Pointer<out VariableSymbol> {
        val name = this.name
        val kind = this.kind
        return placePointer(file, range, anchored = { clausePlace() }) { restoredFile, restoredRange ->
            VariableSymbol(restoredFile, restoredRange, name, kind)
        }
    }

    private fun clausePlace(): Pointer<Pair<PsiFile, TextRange>>? {
        // Anchor to the enclosing call-definition clause (the `def`/`defp`/... a large, structurally
        // stable ancestor) and recompute the occurrence by its offset within that clause. A variable's
        // own name element is essentially the identifier leaf, and a plain file-range marker collapses:
        // an in-place (Shift+F6) rename replaces the whole identifier, which invalidates a pointer
        // anchored to that leaf/marker. The programmatic commit then reverts the live edit and
        // re-dereferences the target pointer; if it is null the whole rename is dropped (a no-op). The
        // enclosing clause survives the identifier replacement, so the occurrence range is recomputed
        // from the (restored) clause on dereference.
        return generateSequence(file.findElementAt(range.startOffset)) { it.parent }
            .filterIsInstance<Call>()
            .firstOrNull { CallDefinitionClause.`is`(it) }
            ?.let { placeInAncestor(it, file, range) }
    }

    override fun computePresentation(): TargetPresentation = presentation()

    override fun navigationRequest(): NavigationRequest? =
        NavigationRequest.sourceNavigationRequest(file, range)

    /**
     * The scope every usage lies in, or `null` when there is no such local scope: a declaration inside `quote` is
     * read wherever the quote is expanded, so its usages are found by the word search alone.
     */
    override val maximalSearchScope: SearchScope?
        @RequiresReadLock get() = chainRootDeclaration()?.takeUnless { isQuoted(it) }?.let { UseScopeImpl.get(it) }

    /** The declaration this symbol stands on, or `null` when it stands on a read. */
    @RequiresReadLock
    fun declaration(): PsiElement? = written()?.takeIf { isDeclaration(it) }

    /** The chain root of the declaration this symbol stands on, or `null` when it stands on none. */
    @RequiresReadLock
    fun chainRootDeclaration(): PsiElement? = declaration()?.let { chainRootOf(it) }

    /**
     * This variable's identity for search and rename: its chain root, as a symbol.
     *
     * Two occurrences are the same variable exactly when their chain roots are equal, which is
     * what lets a usage search tell an inner binding from the outer one it shadows.
     */
    @RequiresReadLock
    fun chainRootSymbol(): VariableSymbol? = written()?.let { chainRootOf(it) }?.let { fromElement(it) }

    override val usageHandler: UsageHandler
        get() = UsageHandler.createEmptyUsageHandler(name)

    override fun presentation(): TargetPresentation =
        TargetPresentation.builder(name)
            .icon(AllIcons.Nodes.Variable)
            .containerText(kind.name.lowercase())
            .presentation()

    override fun equals(other: Any?): Boolean =
        other is VariableSymbol &&
            other.name == name &&
            other.kind == kind &&
            other.file.virtualFile == file.virtualFile &&
            other.range == range

    override fun hashCode(): Int = Objects.hash(name, kind, file.virtualFile, range)

    override fun toString(): String = "VariableSymbol($name, $kind, $range)"

    /** The name written at [range]. */
    @RequiresReadLock
    private fun written(): PsiElement? =
        generateSequence(file.findElementAt(range.startOffset)) { it.parent }
            .firstOrNull { bindable(it) && nameIdentifierElement(it)?.textRange == range }

    companion object {
        /**
         * The earliest same-named declaration in this declaration's rebinding chain - possibly itself.
         *
         * A rebinding (`x = x + 1` after `x = input`) SHADOWS the earlier binding, but the chain
         * reads and writes one user-facing variable, so search and rename must span the whole chain.
         * A use scope anchored at a later rebinding starts at its own statement and would miss the
         * earlier bindings and the reads that resolve to them. What an assignment rebinds is what a
         * read just before it resolves to, so the chain is followed with the resolver, which already
         * knows that a binding inside a preceding `if` branch does not leak out and that a top-level
         * statement binds for the statements after it. The chain ends at a binding that starts afresh.
         * Companion functions, so the cached value's provider depends on the declaration alone and
         * retains no symbol.
         */
        @RequiresReadLock
        private fun chainRootOf(declaration: PsiElement): PsiElement =
            CachedValuesManager.getCachedValue(declaration) {
                val name = variableName(declaration)
                CachedValueProvider.Result.create(
                    if (name == null) declaration else followChain(declaration, name),
                    PsiModificationTracker.MODIFICATION_COUNT
                )
            }

        @RequiresReadLock
        private fun followChain(root: PsiElement, name: String): PsiElement {
            ProgressManager.checkCanceled()
            // a pattern binds a name once however often it writes it, so its first writing is the root
            BindingPattern.of(root)?.let { pattern -> return firstWritingIn(pattern, name) ?: root }
            // what a pattern that assigns rebinds is bound before it, so no writing in it sees another there
            val assignment = BindingPattern.assigned(root) ?: return root
            firstWritingIn(assignment.pattern, name)?.takeIf { it !== root }?.let { return chainRootOf(it) }

            val earlier = MultiResolve.earlierBindings(name, root, assignment)
                .filter { isBefore(it, root) && isDeclaration(it) }
                .minByOrNull { it.textRange.startOffset } ?: return root

            // each link's own root is cached, so a chain of k links costs k lookups over the whole chain
            return chainRootOf(earlier)
        }

        /** Whether [earlier] is bound before [later]: in its file, or in the code around the sigil whose template it is in. */
        @RequiresReadLock
        private fun isBefore(earlier: PsiElement, later: PsiElement): Boolean =
            if (earlier.containingFile == later.containingFile) {
                TemplateBindings.isBefore(earlier, later)
            } else {
                isAroundTemplateOf(earlier, later)
            }

        /** Whether [declaration] is in the file of the sigil whose template [use] is in. */
        @RequiresReadLock
        internal fun isAroundTemplateOf(declaration: PsiElement, use: PsiElement): Boolean =
            (compiledBy(use) as? CompiledBy.Sigil)?.sigil?.containingFile == declaration.containingFile

        /** The first [name] that [pattern] itself binds, and not a pattern or an `unquote` in it. */
        @RequiresReadLock
        private fun firstWritingIn(pattern: PsiElement, name: String): PsiElement? =
            PsiTreeUtil.collectElements(pattern) { bindable(it) && variableName(it) == name && isDeclaration(it) }
                .filter { (BindingPattern.of(it) ?: BindingPattern.assigned(it)?.pattern) === pattern }
                .minByOrNull { it.textRange.startOffset }

        /** Whether [element] is what may be bound: a name alone, the one in a struct's braces, or a key of `bind_quoted:`. */
        private fun bindable(element: PsiElement): Boolean =
            element is UnqualifiedNoArgumentsCall<*> || element is ElixirVariable || QuoteMacro.isBindQuotedKey(element)

        /** Whether [element] sits inside a `quote`, whose bindings are read wherever the quote is expanded. */
        private fun isQuoted(element: PsiElement): Boolean =
            generateSequence(element.parent) { it.parent }
                .filterIsInstance<Call>()
                .any { it.isCalling(Module.KERNEL, Function.QUOTE) }

        @RequiresReadLock
        fun fromDeclaration(call: Call): VariableSymbol? {
            if (!isDeclaration(call)) return null
            return fromElement(call)
        }

        @RequiresReadLock
        fun fromDeclaration(element: PsiElement): VariableSymbol? {
            if (!isDeclaration(element)) return null
            return fromElement(element)
        }

        @RequiresReadLock
        fun fromCall(call: Call): VariableSymbol? {
            return fromElement(call)
        }

        @RequiresReadLock
        fun fromElement(element: PsiElement): VariableSymbol? {
            val kind = classify(element) ?: return null
            val nameElement = nameIdentifierElement(element) ?: return null
            val name = variableName(element) ?: return null

            return VariableSymbol(element.containingFile, nameElement.textRange, name, kind)
        }

        /**
         * Whether [element] can be a variable: a bare name, a variable, the receiver of `m[k]` or a key of `quote`'s
         * `bind_quoted:`. A bare name piped into, given a `do` block or captured is a call, `x(v)` or `&x/1`, whatever
         * variable shares its name. So is an option of a bitstring's segment, `<<x::x>>`, and `__MODULE__` is a special
         * form.
         */
        @RequiresReadLock
        fun isOccurrence(element: PsiElement): Boolean =
            when (element) {
                is UnqualifiedNoArgumentsCall<*> ->
                    element.resolvedFinalArity() == 0 && CaptureNameArity.of(element) == null &&
                        !org.elixir_lang.reference.Callable.isBitStreamSegmentOption(element)
                is ElixirVariable, is UnqualifiedBracketOperation -> true
                else -> QuoteMacro.isBindQuotedKey(element)
            } && !isSpecialFormName(variableName(element))

        @RequiresReadLock
        fun classify(element: PsiElement): Kind? {
            if (!isOccurrence(element)) return null

            return when {
                org.elixir_lang.reference.Callable.isIgnored(element) ->
                    Kind.IGNORED
                // the receiver of `m[k]` reads `m`
                element is UnqualifiedBracketOperation -> Kind.VARIABLE
                org.elixir_lang.reference.Callable.isParameter(element) ->
                    Kind.PARAMETER
                element is ElixirVariable || org.elixir_lang.reference.Callable.isVariable(element) ->
                    Kind.VARIABLE
                else -> null
            }
        }

        @RequiresReadLock
        fun isDeclaration(call: Call): Boolean = isDeclaration(call as PsiElement)

        @RequiresReadLock
        fun isDeclaration(element: PsiElement): Boolean {
            if (classify(element) == null || DeclaringForm.named(element) != null) return false
            if (BindingPattern.of(element) != null) return true
            if (BindingPattern.isGuardRead(element) || BindingPattern.isMatchRead(element)) return false

            return BindingPattern.pinOf(element) == null && BindingPattern.assigned(element) != null
        }

        @RequiresReadLock
        fun isHead(element: PsiElement): Boolean =
            generateSequence(element) { it.parent }
                .firstOrNull { it is Call || bindable(it) }
                ?.let { fromDeclaration(it) } != null

        @RequiresReadLock
        fun variableName(element: PsiElement): String? =
            when (element) {
                is Call -> element.functionName()
                is ElixirVariable -> element.name
                is ElixirKeywordKey, is ElixirAtom -> AtomName.of(element)
                is UnqualifiedBracketOperation -> PsiNamedElementImpl.identifierAtom(element.identifier)
                else -> null
            }

        @RequiresReadLock
        fun nameIdentifierElement(element: PsiElement): PsiElement? =
            when (element) {
                is Call -> element.functionNameElement()
                is ElixirKeywordKey, is ElixirAtom -> contentElement(element)
                is PsiNameIdentifierOwner -> element.nameIdentifier ?: element
                is UnqualifiedBracketOperation -> element.identifier
                else -> null
            }
    }
}
