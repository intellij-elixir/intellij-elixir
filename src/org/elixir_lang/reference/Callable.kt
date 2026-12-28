package org.elixir_lang.reference

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.project.DumbService
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Computable
import com.intellij.openapi.util.TextRange
import com.intellij.psi.*
import com.intellij.psi.impl.source.resolve.ResolveCache
import com.intellij.psi.search.LocalSearchScope
import com.intellij.psi.search.SearchScope
import com.intellij.psi.util.CachedValueProvider
import com.intellij.psi.util.CachedValuesManager
import com.intellij.psi.util.PsiModificationTracker
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.usageView.UsageViewLongNameLocation
import com.intellij.usageView.UsageViewShortNameLocation
import com.intellij.usageView.UsageViewTypeLocation
import com.intellij.util.IncorrectOperationException
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.annotator.Parameter
import org.elixir_lang.declaration.Resolved
import org.elixir_lang.expander.ARGUMENTLESS_SPECS
import org.elixir_lang.expander.isSpecialFormName
import org.elixir_lang.heex.TemplateBindings
import org.elixir_lang.model.psi.variable.VariableReference
import org.elixir_lang.model.psi.variable.VariableSymbol
import org.elixir_lang.psi.*
import org.elixir_lang.psi.ElementDescriptionProvider.Companion.VARIABLE_USAGE_VIEW_TYPE_LOCATION_ELEMENT_DESCRIPTION
import org.elixir_lang.psi.call.Call
import org.elixir_lang.psi.call.Named
import org.elixir_lang.psi.call.name.Function
import org.elixir_lang.psi.call.name.Module
import org.elixir_lang.psi.impl.ElixirPsiImplUtil.DEFAULT_OPERATOR
import org.elixir_lang.psi.impl.call.confirms
import org.elixir_lang.psi.impl.declarations.UseScopeImpl
import org.elixir_lang.psi.impl.declarations.UseScopeImpl.selector
import org.elixir_lang.psi.impl.declarations.selfAndFollowingSiblingsSearchScope
import org.elixir_lang.psi.impl.selfOrEnclosingMacroCall
import org.elixir_lang.psi.impl.stripAccessExpressionAndParentheses
import org.elixir_lang.psi.operation.Addition
import org.elixir_lang.psi.operation.InMatch
import org.elixir_lang.psi.operation.Match
import org.elixir_lang.psi.operation.Type
import org.elixir_lang.psi.scope.variable.ArgumentPattern
import org.elixir_lang.psi.scope.variable.BindingPattern
import org.elixir_lang.psi.scope.variable.Variants
import org.elixir_lang.resolvesToMacro
import org.elixir_lang.structure_view.element.Delegation
import org.jetbrains.annotations.Contract

class Callable : PsiReferenceBase<Call>, PsiPolyVariantReference {

    /*
     * Constructors
     */

    constructor(call: Call) : super(call)

    private constructor(call: Call, rangeInCall: TextRange) : super(call, rangeInCall)

    @Throws(IncorrectOperationException::class)
    override fun handleElementRename(newElementName: String): PsiElement {
        return (myElement as NamedElement).setName(newElementName)
    }

    /*
     *
     * Instance Methods
     *
     */

    /*
     * Public Instance Methods
     */

    /**
     * The variables in scope at an unqualified call with no arguments. The definitions visible at an unqualified call
     * are offered by [org.elixir_lang.code_insight.completion.contributor.CallableItems], and at a qualified one by
     * [org.elixir_lang.code_insight.completion.provider.CallDefinitionClause.addCompletions].
     */
    @RequiresReadLock
    override fun getVariants(): Array<Any> =
        if (myElement is UnqualifiedNoArgumentsCall<*>) {
            Variants.lookupElementList(myElement).toTypedArray()
        } else {
            emptyArray()
        }

    override fun isReferenceTo(element: PsiElement): Boolean =
        multiResolve(false).any {
            it.isValidResult && element.manager.areElementsEquivalent(it.element, element)
        }

    /**
     * Returns the results of resolving the reference.
     *
     * @param incompleteCode if true, the code in the context of which the reference is
     * being resolved is considered incomplete, and the method may return additional
     * invalid results.
     * @return the array of results for resolving the reference.
     */
    override fun multiResolve(incompleteCode: Boolean): Array<ResolveResult> =
        resolveWithCaching(myElement.project, this, incompleteCode)

    /**
     * Returns the element which is the target of the reference.
     *
     * @return the target element, or null if it was not possible to resolve the reference to a valid target.
     */
    override fun resolve(): PsiElement? = Resolved.target(this)

    /*
     * Protected Instance Methods
     */

    override fun calculateDefaultRangeInElement(): TextRange {
        val myElementRangeInDocument = myElement.textRange
        val myElementStartOffset = myElementRangeInDocument.startOffset

        return (myElement as? Named)?.let { named ->
            named.nameIdentifier?.let { nameIdentifier ->
                val nameIdentifierRangeInDocument = nameIdentifier.textRange
                TextRange(
                    nameIdentifierRangeInDocument.startOffset - myElementStartOffset,
                    nameIdentifierRangeInDocument.endOffset - myElementStartOffset
                )
            }
        } ?: TextRange(0, myElementRangeInDocument.endOffset - myElementStartOffset)
    }

    companion object {
        val BIT_STRING_TYPES: Set<String> = specsOf("type")

        const val IGNORED = "_"

        @Contract(pure = true)
        fun bitStringSegmentOptionElementDescription(
            call: Call,
            location: ElementDescriptionLocation
        ): String? {
            var elementDescription = call.name?.let { name ->
                when {
                    BIT_STRING_ENDIANNESS.contains(name) -> bitStringEndiannessElementDescription(location)
                    BIT_STRING_SIGNEDNESS.contains(name) -> bitStringSignednessElementDescription(location)
                    BIT_STRING_TYPES.contains(name) -> bitStringTypeElementDescription(location)
                    else -> null
                }
            }

            // getType is @NotNull, so must have fallback
            if (elementDescription == null && location === UsageViewTypeLocation.INSTANCE) {
                elementDescription = "bitstring segment option"
            }

            return elementDescription
        }

        private val BIT_STRING_ENDIANNESS = specsOf("endianness")
        private val BIT_STRING_SIGNEDNESS = specsOf("sign")

        /** The specs of a segment that set its [key]. */
        private fun specsOf(key: String): Set<String> = ARGUMENTLESS_SPECS.filterValues { (set) -> set == key }.keys

        @Contract(pure = true)
        private fun bitStringEndiannessElementDescription(location: ElementDescriptionLocation): String? =
            if (location === UsageViewTypeLocation.INSTANCE) {
                "bitstring endianness"
            } else {
                null
            }

        @Contract(pure = true)
        private fun bitStringSignednessElementDescription(location: ElementDescriptionLocation): String? =
            if (location === UsageViewTypeLocation.INSTANCE) {
                "bitstring signedness"
            } else {
                null
            }

        @Contract(pure = true)
        private fun bitStringTypeElementDescription(location: ElementDescriptionLocation): String? =
            if (location === UsageViewTypeLocation.INSTANCE) {
                "bitstring type"
            } else {
                null
            }

        /**
         * Callable for any of the following built-in definers
         *
         *
         *  * `def`
         *  * `defimpl`
         *  * `defmacro`
         *  * `defmacrop`
         *  * `defmodule`
         *  * `defp`
         *  * `defprotocol`
         *
         *
         * @param call definer call
         */
        fun definer(call: Call): Callable {
            val functionNameElement = call.functionNameElement()!!

            // Can't use `getStartOffsetInParent` because `functionNameElement` doesn't have to be a direct child of `call`
            // Can't use `getTextOffset` because that's the offset to the navigationElement, which is nameIdentifier
            val functionNameElementStartOffset = functionNameElement.textRange.startOffset
            val callStartOffset = call.textRange.startOffset
            val startOffset = functionNameElementStartOffset - callStartOffset

            return Callable(call, TextRange(startOffset, startOffset + functionNameElement.textLength))
        }

        fun ignoredElementDescription(location: ElementDescriptionLocation): String? =
            if (location === UsageViewTypeLocation.INSTANCE) {
                "ignored"
            } else {
                null
            }

        /**
         * Whether [element] is a modifier in a bitstring segment's type: the right operand of `::` in `<<>>`, or an
         * operand of the `-` that joins modifiers there. A call's name counts, as in `size(8)`; its arguments don't.
         */
        @Contract(pure = true)
        fun isBitStreamSegmentOption(element: PsiElement): Boolean =
            typeContext(element)
                ?.takeIf(::isSegment)
                ?.rightOperand()
                ?.takeIf { PsiTreeUtil.isAncestor(it, element, false) }
                ?.let { isBitStreamSegmentOptionDown(it, element) } == true

        @RequiresReadLock
        @JvmStatic
        @Contract(pure = true)
        fun isDefiner(call: Call): Boolean =
            org.elixir_lang.psi.CallDefinitionClause.`is`(call) ||
                    Delegation.`is`(call) ||
                    Implementation.`is`(call) ||
                    org.elixir_lang.psi.Module.`is`(call) ||
                    Protocol.`is`(call)

        @JvmStatic
        @Contract(pure = true)
        fun isIgnored(element: PsiElement): Boolean =
            element is UnqualifiedNoArgumentsCall<*> && element.name == IGNORED

        @Contract(pure = true)
        @JvmStatic
        fun isParameter(ancestor: PsiElement): Boolean =
            !isSpecialFormName(ancestor) && Parameter(ancestor).let { Parameter.putParameterized(it).type != null }

        @JvmStatic
        fun isParameterWithDefault(element: PsiElement): Boolean {
            val parent = element.parent

            return if (parent is InMatch) {
                val operator = parent.operator()
                val operatorText = operator.text

                if (operatorText == DEFAULT_OPERATOR) {
                    val defaulted = parent.leftOperand()

                    if (defaulted != null && defaulted.isEquivalentTo(element)) {
                        isParameter(parent)
                    } else {
                        false
                    }
                } else {
                    false
                }
            } else {
                false
            }
        }

        @RequiresReadLock
        @Contract(pure = true)
        @JvmStatic
        fun isVariable(element: PsiElement): Boolean =
            /* The key of `quote bind_quoted: [name: value] do ... end` is the bound variable itself, so it answers
               before the walk; met as an ancestor, a quoted key `["#{name}": 1]` is looked through like a string. */
            QuoteMacro.isBindQuotedKey(element) || isVariableFrom(element, element)

        /** Whether [ancestor], or what is above it, declares [element]. */
        @Contract(pure = true)
        private tailrec fun isVariableFrom(ancestor: PsiElement, element: PsiElement): Boolean =
            when (VariableWalk.classify(ancestor)) {
                VariableWalk.Bucket.DECLARES -> true
                // a detached element has nothing above it to declare a variable
                VariableWalk.Bucket.TRANSPARENT -> isVariableFrom(ancestor.parent ?: return false, element)
                VariableWalk.Bucket.STATEMENT ->
                    if (BindingPattern.of(element)?.parent === ancestor) {
                        true
                    } else {
                        isVariableFrom(ancestor.parent ?: return false, element)
                    }
                VariableWalk.Bucket.CALL -> isVariable(ancestor as Call, element)
                VariableWalk.Bucket.STOP, VariableWalk.Bucket.LEAF -> false
            }

        @RequiresReadLock
        fun parameterElementDescription(call: Call, location: ElementDescriptionLocation): String? =
            if (location === UsageViewLongNameLocation.INSTANCE || location === UsageViewShortNameLocation.INSTANCE) {
                call.name
            } else if (location === UsageViewTypeLocation.INSTANCE) {
                val parent = call.parent

                if (parent is ElixirNoParenthesesOneArgument) {
                    val grandParent = parent.parent

                    if (grandParent is Call) {
                        if (org.elixir_lang.psi.CallDefinitionClause.`is`(grandParent)) {
                            org.elixir_lang.psi.CallDefinitionClause.elementDescription(grandParent, location)
                        } else {
                            null
                        }
                    } else {
                        null
                    }
                } else {
                    null
                } ?: "parameter"
            } else {
                null
            }

        fun parameterWithDefaultElementDescription(location: ElementDescriptionLocation): String? =
            if (location === UsageViewTypeLocation.INSTANCE) {
                "parameter with default"
            } else {
                null
            }

        fun variableElementDescription(call: Call, location: ElementDescriptionLocation): String? =
            if (location === UsageViewLongNameLocation.INSTANCE || location === UsageViewShortNameLocation.INSTANCE) {
                call.name
            } else if (location === UsageViewTypeLocation.INSTANCE) {
                VARIABLE_USAGE_VIEW_TYPE_LOCATION_ELEMENT_DESCRIPTION
            } else {
                null
            }

        /**
         * Scoped by the walk above it, and by the scope of every declaration it belongs with: a declaration's
         * chain root, or the declarations a use reads and their chain roots. A use scope must hold every
         * reference, and the walk from a use starts at its own statement, after the declaration's. Finding what
         * it belongs with resolves, which needs the indices, so while they are being built the walk alone
         * answers; with them, the answer is kept until the PSI changes, as highlighting, search and rename each
         * ask for it.
         */
        @RequiresReadLock
        @JvmStatic
        fun variableUseScope(call: UnqualifiedNoArgumentsCall<*>): SearchScope =
            if (DumbService.isDumb(call.project)) {
                variableUseScope(call, call)
            } else {
                CachedValuesManager.getCachedValue(call) {
                    CachedValueProvider.Result.create(
                        variableUseScopeWithBelongings(call),
                        PsiModificationTracker.MODIFICATION_COUNT
                    )
                }
            }

        /** The walk's scope joined with each belonging's; a module scope joins the walk, never replaces it. */
        @RequiresReadLock
        private fun variableUseScopeWithBelongings(call: UnqualifiedNoArgumentsCall<*>): SearchScope {
            val belongsWith = if (VariableSymbol.isDeclaration(call)) {
                listOfNotNull(VariableSymbol.fromDeclaration(call)?.chainRootDeclaration()?.takeIf { it !== call })
            } else {
                declarationsRead(call)
            }

            // the scope of a variable around a sigil holds the sigil, and so every use in its template
            val around = belongsWith.filter { VariableSymbol.isAroundTemplateOf(it, call) }
            val scopes = around.ifEmpty { belongsWith }.map(UseScopeImpl::get)

            return (if (around.isEmpty()) listOf(variableUseScope(call, call)) + scopes else scopes).reduce { scope, theirs ->
                // the platform's union of two local scopes replaces overlapping elements with their common parent
                if (scope is LocalSearchScope && theirs is LocalSearchScope) {
                    scope.including(theirs)
                } else {
                    scope.union(theirs)
                }
            }
        }

        /** Both scopes' elements in text order, less any inside another; the platform's union climbs to parents. */
        private fun LocalSearchScope.including(other: LocalSearchScope): LocalSearchScope {
            val kept = ArrayList<PsiElement>(scope.size + other.scope.size)

            for (element in (scope.asList() + other.scope).sortedWith(BY_START_THEN_WIDEST)) {
                ProgressManager.checkCanceled()
                // sorted so, an element inside another follows it, so the last kept is the only one to test
                if (kept.lastOrNull()?.let { PsiTreeUtil.isAncestor(it, element, false) } != true) kept += element
            }

            return LocalSearchScope(kept.toTypedArray())
        }

        private val BY_START_THEN_WIDEST = compareBy<PsiElement>(
            { it.containingFile.virtualFile?.path },
            { it.textRange.startOffset },
            { -it.textRange.length }
        )

        /** The declarations [use] reads, resolved as usage membership resolves them, and their chain roots. */
        private fun declarationsRead(use: UnqualifiedNoArgumentsCall<*>): List<UnqualifiedNoArgumentsCall<*>> =
            VariableReference.resolveSymbols(use)
                .flatMap { listOfNotNull(it.declaration(), it.chainRootDeclaration()) }
                .distinct()

        /** Whether [type] is a bitstring's segment, as `b::binary-size(n)` is in `<<b::binary-size(n)>>`. */
        @RequiresReadLock
        private fun isSegment(type: Type): Boolean =
            PsiTreeUtil.getParentOfType(type, ElixirBitString::class.java)?.children.orEmpty().any { segment ->
                val written = segment.stripAccessExpressionAndParentheses()

                // a generator's last segment is the left of its `<-`
                ((written as? InMatch)?.leftOperand()?.stripAccessExpressionAndParentheses() ?: written) === type
            }

        /**
         * Searches downward from `ancestor`, only returning true if `element` is a type, unit, size or
         * modifier.
         *
         * @return `true` if `element` is a type, unit, size, or modifier.  i.e. something separated by
         * `-`. *   `false` if `element` is a variable used in `size(variable)`.
         */
        private fun isBitStreamSegmentOptionDown(ancestor: PsiElement, element: PsiElement): Boolean =
            when {
                ancestor.isEquivalentTo(element) -> true
                ancestor is Addition && ancestor.functionName() == "-" ->
                    listOfNotNull(ancestor.leftOperand(), ancestor.rightOperand())
                        .any { isBitStreamSegmentOptionDown(it, element) }
                ancestor is UnqualifiedParenthesesCall<*> ->
                    ancestor.functionNameElement()?.isEquivalentTo(element) == true
                else -> false
            }

        @Contract(pure = true)
        private fun isVariable(call: Call, element: PsiElement): Boolean =
            when {
                call is UnqualifiedNoArgumentsCall<*> -> {
                    val name = call.name

                    // _ is an "ignored" not a variable
                    if (name != IGNORED && !isSpecialFormName(name)) {
                        call.parent?.let { isVariableFrom(it, element) } ?: false
                    } else {
                        false
                    }
                }
                // module attribute, so original may be a unqualified no argument type name
                call is AtUnqualifiedNoParenthesesCall<*> -> false
                ArgumentPattern.holding(call, element) != null -> true
                call.isCallingMacro(Module.KERNEL, Function.FOR) -> true
                call.isCalling(Module.KERNEL, Function.VAR_BANG) && confirms(call, Module.KERNEL, Function.VAR_BANG) -> true
                /* A `def`'s arguments are values, so they cannot be declarations; a `defmacro`'s
                   are quoted and may well be bound - the `Kernel` names above are built-in cases of
                   exactly that. Which kind this is cannot be told from the syntax, so
                   resolve it. */
                call is UnqualifiedParenthesesCall<*> -> resolvesToMacro(call)
                else -> call.parent?.let { isVariableFrom(it, element) } ?: false
            }

        private fun variableUseScope(call: Call): LocalSearchScope =
            when (selector(call)) {
                UseScopeImpl.UseScopeSelector.PARENT -> scopeAbove(call)
                UseScopeImpl.UseScopeSelector.SELF -> LocalSearchScope(call)
                // what follows a statement of a template is not its sibling
                UseScopeImpl.UseScopeSelector.SELF_AND_FOLLOWING_SIBLINGS if call.parent is ElixirEexTag -> scopeAbove(call)
                UseScopeImpl.UseScopeSelector.SELF_AND_FOLLOWING_SIBLINGS -> {
                    val selfAndFollowingSiblingList = ArrayList<PsiElement>()
                    var sibling: PsiElement? = call

                    while (sibling != null) {
                        selfAndFollowingSiblingList.add(sibling)

                        sibling = sibling.nextSibling
                    }

                    LocalSearchScope(selfAndFollowingSiblingList.toTypedArray())
                }
            }

        private fun variableUseScope(match: Match): LocalSearchScope =
            // a detached match has nothing above it to scope the variable
            (match.parent ?: return LocalSearchScope.EMPTY).let { parent ->
                when (parent) {
                    is ElixirStabBody -> {
                        val ancestor = PsiTreeUtil.getContextOfType(
                            parent,
                            ElixirAnonymousFunction::class.java,
                            ElixirBlockItem::class.java,
                            ElixirDoBlock::class.java,
                            ElixirParentheticalStab::class.java,
                            ElixirStabOperation::class.java
                        )

                        val blockCall = (ancestor as? ElixirDoBlock ?: ancestor as? ElixirBlockItem)?.selfOrEnclosingMacroCall()

                        if (ancestor is ElixirParentheticalStab) {
                            variableUseScope(match, parent)
                        } else if (blockCall != null && selector(blockCall) == UseScopeImpl.UseScopeSelector.PARENT) {
                            // a function is given its `do` block and block keywords as values, so a match in them binds after it
                            scopeAbove(blockCall)
                        } else {
                            /* all non-ElixirParentheticalStab are block-like and so could have multiple statements after the match
                               where the match variable is used */
                            match.selfAndFollowingSiblingsSearchScope()
                        }
                    }

                    else -> scopeAbove(match)
                }
            }

        // a detached element has nothing above it to scope the variable
        private fun scopeAbove(element: PsiElement): LocalSearchScope =
            element.parent?.let { variableUseScope(element, it) } ?: LocalSearchScope.EMPTY

        /** The scope [ancestor] gives the variable below it, reached through [child], its direct child. */
        private tailrec fun variableUseScope(child: PsiElement, ancestor: PsiElement): LocalSearchScope =
            when (VariableUseScopeWalk.classify(ancestor)) {
                // a detached element has nothing above it to scope the variable
                VariableUseScopeWalk.Bucket.PARENT ->
                    variableUseScope(ancestor, ancestor.parent ?: return LocalSearchScope.EMPTY)
                VariableUseScopeWalk.Bucket.SELF -> LocalSearchScope(ancestor)
                VariableUseScopeWalk.Bucket.FOLLOWING -> child.selfAndFollowingSiblingsSearchScope()
                VariableUseScopeWalk.Bucket.STATEMENT -> TemplateBindings.useScope(ancestor as ElixirEexTag)
                VariableUseScopeWalk.Bucket.MATCH -> variableUseScope(ancestor as Match)
                VariableUseScopeWalk.Bucket.CALL -> variableUseScope(ancestor as Call)
                VariableUseScopeWalk.Bucket.EMPTY, VariableUseScopeWalk.Bucket.LEAF -> LocalSearchScope.EMPTY
            }
    }
}

/* Needs to be wrapped in a ReadAction for Find Usage of call definition clauses when the potential usage is a Call as
   the Find Usage isn't executed in an overall ReadAction, which is checked by resolveWithCaching */
private fun resolveWithCaching(project: Project, callable: Callable, incompleteCode: Boolean): Array<ResolveResult> =
    ApplicationManager.getApplication().runReadAction(ResolveWithCachingComputable(project, callable, incompleteCode))

private class ResolveWithCachingComputable(
    val project: Project,
    val callable: Callable,
    val incompleteCode: Boolean
) : Computable<Array<ResolveResult>> {
    override fun compute(): Array<ResolveResult> {
        ApplicationManager.getApplication().assertReadAccessAllowed()
        return ResolveCache
            .getInstance(project)
            .resolveWithCaching(
                callable,
                org.elixir_lang.reference.resolver.Callable,
                false,
                incompleteCode
            )
    }
}

private fun typeContext(element: PsiElement): Type? =
    ApplicationManager.getApplication().runReadAction(TypeContextComputable(element))

private class TypeContextComputable(val element: PsiElement) : Computable<Type?> {
    override fun compute(): Type? {
        ApplicationManager.getApplication().assertReadAccessAllowed()
        return PsiTreeUtil.getContextOfType(element, Type::class.java)
    }
}
