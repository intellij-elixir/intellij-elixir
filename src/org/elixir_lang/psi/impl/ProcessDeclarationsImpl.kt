package org.elixir_lang.psi.impl

import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.util.Key
import com.intellij.psi.PsiElement
import com.intellij.psi.ResolveState
import com.intellij.psi.scope.PsiScopeProcessor
import com.intellij.psi.util.CachedValue
import com.intellij.psi.util.CachedValueProvider
import com.intellij.psi.util.CachedValuesManager
import com.intellij.psi.util.PsiModificationTracker
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.ecto.Query
import org.elixir_lang.ecto.Schema
import org.elixir_lang.errorreport.Logger
import org.elixir_lang.heex.TemplateBindings
import org.elixir_lang.psi.*
import org.elixir_lang.psi.call.Call
import org.elixir_lang.psi.call.name.Function.*
import org.elixir_lang.psi.call.name.Module.KERNEL
import org.elixir_lang.psi.ex_unit.Assertions
import org.elixir_lang.psi.ex_unit.Case
import org.elixir_lang.psi.impl.ElixirPsiImplUtil.ENTRANCE
import org.elixir_lang.psi.impl.call.CallImpl.hasDoBlockOrKeyword
import org.elixir_lang.psi.impl.call.confirms
import org.elixir_lang.psi.impl.declarations.UseScopeImpl
import org.elixir_lang.psi.impl.declarations.UseScopeImpl.selector
import org.elixir_lang.psi.mix.Generator
import org.elixir_lang.psi.operation.*
import org.elixir_lang.psi.operation.infix.Position
import org.elixir_lang.psi.operation.infix.Triple
import org.elixir_lang.psi.scope.Variable
import org.elixir_lang.psi.scope.WalkProbe
import org.elixir_lang.psi.scope.WhileIn.whileIn
import org.elixir_lang.psi.scope.variable.BindingPattern
import org.elixir_lang.psi.stub.type.call.Stub
import org.elixir_lang.structure_view.element.Callback
import org.elixir_lang.structure_view.element.Delegation

object ProcessDeclarationsImpl {
    @JvmField
    val DECLARING_SCOPE = Key<Boolean>("DECLARING_SCOPE")

    /**
     * Whether [operation] is `&&`, `||`, `and` or `or`. Outside a guard or a match each expands to a `case` on its left
     * operand with its right one in a clause, so the right one reads what the left one binds.
     */
    private fun isShortCircuit(operation: Infix): Boolean =
        (operation is And || operation is Or) && operation.operator().text in SHORT_CIRCUIT

    private val SHORT_CIRCUIT = setOf("&&", "||", "and", "or")

    /** Entered from [operation]'s right operand, reads its left one as a value. */
    private fun executeOnLeftOperand(
        operation: Infix,
        processor: PsiScopeProcessor,
        state: ResolveState,
        lastParent: PsiElement?
    ): Boolean =
        operation.leftOperand()
            ?.takeUnless { PsiTreeUtil.isAncestor(it, lastParent!!, false) }
            // the left operand is not inherently declaring, it should only be if a match is in the left operand
            ?.let { processor.execute(it, state.put(DECLARING_SCOPE, false)) }
            ?: true

    @RequiresReadLock
    @JvmStatic
    fun processDeclarations(
        atUnqualifiedNoParenthesesCall: AtUnqualifiedNoParenthesesCall<*>,
        processor: PsiScopeProcessor,
        state: ResolveState,
        @Suppress("UNUSED_PARAMETER") lastParent: PsiElement?,
        @Suppress("UNUSED_PARAMETER") place: PsiElement
    ): Boolean {
        val identifierName = atUnqualifiedNoParenthesesCall.atIdentifier.identifierName()

        return if (ModuleAttribute.isTypeSpecName(identifierName)) {
            processor.execute(atUnqualifiedNoParenthesesCall, state) &&
                    atUnqualifiedNoParenthesesCall.argument?.let { argument ->
                        processDeclarationInTypeSpecArgument(argument, processor, state)
                    } ?: true
        } else {
            processor.execute(atUnqualifiedNoParenthesesCall, state)
        }
    }

    private fun processDeclarationInTypeSpecArgument(
        argument: PsiElement,
        processor: PsiScopeProcessor,
        state: ResolveState
    ): Boolean =
        when (argument) {
            // `Type` are gotten going up, don't need to go down here
            is Type -> true
            is When -> processDeclarationInTypeSpecArgument(argument, processor, state)
            else -> true
        }

    private fun processDeclarationInTypeSpecArgument(
        argument: When,
        processor: PsiScopeProcessor,
        state: ResolveState
    ): Boolean =
        argument.rightOperand()?.stripAccessExpression()?.let {
            processDeclarationInTypeSpecRestrictions(it, processor, state)
        } ?: true

    private fun processDeclarationInTypeSpecRestrictions(
        restrictions: PsiElement,
        processor: PsiScopeProcessor,
        state: ResolveState
    ): Boolean =
        when (restrictions) {
            is ElixirList -> restrictions.whileInChildExpressions {
                processDeclarationInTypeSpecRestrictions(it, processor, state)
            }
            is QuotableKeywordList -> whileIn(restrictions.quotableKeywordPairList()) {
                processDeclarationInTypeSpecRestrictions(it, processor, state)
            }
            is QuotableKeywordPair -> processor.execute(restrictions.keywordKey, state)
            is Type -> restrictions.leftOperand()?.let {
                processor.execute(it, state)
            } ?: true
            // The `when` isn't finished being type, so its argument is the `def` like:
            // `@spec foo(bar) :: term() when\ndef foo(`
            is Call,
                // Fixes #2577
            is ElixirTuple -> true
            // Anything else restricts no type variable; keep walking
            else -> true
        }

    /**
     * `def(macro)?p?`, `for`, or `with` can declare variables
     */
    @RequiresReadLock
    @JvmStatic
    fun processDeclarations(
        call: Call,
        processor: PsiScopeProcessor,
        state: ResolveState,
        lastParent: PsiElement?,
        place: PsiElement
    ): Boolean =
        // need to check if call is place because lastParent is set to place at start of treeWalkUp
        if (!call.isEquivalentTo(lastParent) || call.isEquivalentTo(place)) {
            when {
                // The module walk sees every call: a `defmodule` in a call's arguments sets its alias after it.
                processor is org.elixir_lang.psi.scope.Module -> processor.execute(call, state)
                call is Infix && isShortCircuit(call) -> executeOnLeftOperand(call, processor, state, lastParent)
                call.isCalling(KERNEL, ALIAS) ||
                        CallDefinitionClause.`is`(call) || // call parameters
                        Callback.`is`(call) ||
                        Case.isChild(call, state) ||
                        Delegation.`is`(call) || // delegation call parameters
                        Exception.`is`(call) ||
                        Implementation.`is`(call) ||
                        Import.`is`(call) ||
                        Module.`is`(call) ||
                        Protocol.`is`(call) ||
                        Use.`is`(call) ||
                        (call.isCalling(KERNEL, DESTRUCTURE) && confirms(call, KERNEL, DESTRUCTURE)) || // left operand
                        (call.isCalling(KERNEL, MATCH_QUESTION_MARK) && confirms(call, KERNEL, MATCH_QUESTION_MARK)) ||
                        call.isCalling(KERNEL, REQUIRE) ||
                        QuoteMacro.`is`(call) || // quote :bind_quoted keys for Variable resolver OR call definitions for Callable resolver
                        Generator.isEmbed(call, state) ||
                        Assertions.isChild(call, state)
                -> processor.execute(call, state)
                Schema.isChild(call, state) -> {
                    processor.execute(call, state)
                }
                hasDoBlockOrKeyword(call) ->
                    // macros that take do blocks often allow variables to be declared in their arguments
                    processor.execute(call, state)
                Query.isChild(call, state) -> {
                    processor.execute(call, state)
                }
                /* a pattern piped into `match?` binds for its own guard and nowhere else; the arguments' walk below
                   would skip it from the guard, and read it as a value, whose matches bind, from after it */
                processor is Variable && Variable.matchQuestionPipedInto(call) != null -> processor.execute(call, state)
                // any other call is given its arguments as values
                processor is Variable -> processor.executeOnValues(call, state)
                else -> true
            }
        } else {
            true
        }

    @JvmStatic
    fun processDeclarations(
        alias: ElixirAlias,
        processor: PsiScopeProcessor,
        state: ResolveState,
        lastParent: PsiElement,
        place: PsiElement
    ): Boolean =
        processDeclarationsRecursively(
            alias,
            processor,
            state,
            lastParent,
            place
        )

    @JvmStatic
    fun processDeclarations(
        file: ElixirFile,
        processor: PsiScopeProcessor,
        state: ResolveState,
        lastParent: PsiElement,
        place: PsiElement
    ): Boolean {
        val keepProcessing = processDeclarationsInPreviousSibling(file, processor, state, lastParent, place)

        if (keepProcessing) {
            processor.execute(file, state)
        }

        return keepProcessing
    }

    @JvmStatic
    fun processDeclarations(
        multipleAliases: ElixirMultipleAliases,
        processor: PsiScopeProcessor,
        state: ResolveState,
        lastParent: PsiElement,
        entrance: PsiElement
    ): Boolean {
        return processDeclarationsRecursively(
            multipleAliases,
            processor,
            state,
            lastParent,
            entrance
        )
    }

    @JvmStatic
    @RequiresReadLock
    fun processDeclarations(
        scope: ElixirEex,
        processor: PsiScopeProcessor,
        state: ResolveState,
        lastParent: PsiElement,
        place: PsiElement
    ): Boolean =
        if (processor is Variable) {
            val reader = state.get(ENTRANCE)?.let { TemplateBindings.statementHolding(scope, it) }

            TemplateBindings.seenBy(scope, reader).all { processStatement(it, null, processor, state, lastParent, place) }
        } else {
            processDeclarationsInTemplate(scope, processor, state, lastParent, place)
        }

    @JvmStatic
    fun processDeclarations(
        scope: ElixirEexTag,
        processor: PsiScopeProcessor,
        state: ResolveState,
        lastParent: PsiElement,
        place: PsiElement
    ): Boolean =
        if (processor is Variable) {
            // what the other statements see of it, its section reads
            state.get(ENTRANCE)
                ?.let { entrance -> scope.childExpressions().firstOrNull { PsiTreeUtil.isAncestor(it, entrance, false) } }
                ?.let { entered -> processStatement(scope, entered, processor, state, lastParent, place) }
                ?: true
        } else {
            processDeclarationsInTemplate(scope, processor, state, lastParent, place)
        }

    /** Reads what [statement] of a template binds, before [entered] where the walk comes from that expression of it. */
    private fun processStatement(
        statement: ElixirEexTag,
        entered: PsiElement?,
        processor: PsiScopeProcessor,
        state: ResolveState,
        lastParent: PsiElement,
        place: PsiElement
    ): Boolean {
        // a `:for`'s value is the only `<-` that is a statement
        val pattern = TemplateBindings.letPattern(statement) ?: statement.childExpressions().singleOrNull() as? InMatch
        if (pattern != null) return processor.execute(pattern, state.put(DECLARING_SCOPE, true))

        return processDeclarations(
            entered?.siblingExpressions(forward = false, withSelf = false) ?: statement.childExpressions(forward = false),
            processor,
            state,
            lastParent,
            place
        )
    }

    /** A walk from a child of [scope] reads the children before it; one from after [scope] reads them all. */
    private fun processDeclarationsInTemplate(
        scope: PsiElement,
        processor: PsiScopeProcessor,
        state: ResolveState,
        lastParent: PsiElement,
        place: PsiElement
    ): Boolean =
        if (scope.isEquivalentTo(lastParent.parent)) {
            processDeclarationsInPreviousSibling(scope, processor, state, lastParent, place)
        } else {
            processDeclarations(scope.childExpressions(forward = false), processor, state, lastParent, place)
        }

    @JvmStatic
    fun processDeclarations(
        scope: ElixirStabBody,
        processor: PsiScopeProcessor,
        state: ResolveState,
        lastParent: PsiElement,
        place: PsiElement
    ): Boolean =
        processDeclarationsInPreviousSibling(scope, processor, state, lastParent, place)

    @JvmStatic
    fun processDeclarations(
        stabOperation: ElixirStabOperation,
        processor: PsiScopeProcessor,
        state: ResolveState,
        @Suppress("UNUSED_PARAMETER") lastParent: PsiElement,
        @Suppress("UNUSED_PARAMETER") place: PsiElement
    ): Boolean {
        var keepProcessing = true
        val signature = stabOperation.leftOperand()

        if (signature != null) {
            val declaringScope = isDeclaringScope(stabOperation)

            keepProcessing = processor.execute(signature, state.put(DECLARING_SCOPE, declaringScope))
        }

        return keepProcessing
    }

    @JvmStatic
    fun processDeclarations(
        match: Match,
        processor: PsiScopeProcessor,
        state: ResolveState,
        lastParent: PsiElement,
        @Suppress("UNUSED_PARAMETER") place: PsiElement
    ): Boolean {
        val leftOperand = match.leftOperand()
        val rightOperand = match.rightOperand()
        val operands = when (Triple(match.children).ancestorPosition(lastParent)) {
            Position.LEFT -> listOf(leftOperand)
            Position.RIGHT -> listOf(rightOperand)
            // a read after the match goes to what its left side binds, not to what its right side reads
            null if processor is Variable -> listOf(leftOperand, rightOperand)
            Position.OPERATOR, null -> listOf(rightOperand, leftOperand)
        }

        return operands.filterNotNull().all { processor.execute(it, state) }
    }

    @JvmStatic
    fun processDeclarations(
        type: Type,
        processor: PsiScopeProcessor,
        state: ResolveState
    ): Boolean =
        type
            .leftOperand()
            // the value of a typed segment is read, but in a pattern
            ?.takeIf { processor !is Variable || BindingPattern.binds(type) }
            ?.let { processor.execute(it, state) }
            ?: true

    @JvmStatic
    fun processDeclarations(
        qualifiedAlias: QualifiedAlias,
        processor: PsiScopeProcessor,
        state: ResolveState,
        @Suppress("UNUSED_PARAMETER") lastParent: PsiElement,
        @Suppress("UNUSED_PARAMETER") place: PsiElement
    ): Boolean {
        return processor.execute(qualifiedAlias, state)
    }

    // Private Functions

    /**
     * @see [Elixir Scoping](https://elixir-lang.readthedocs.io/en/latest/technical/scoping.html)
     *
     * @see [](https://github.com/alco/elixir/wiki/Scoping-Rules-in-Elixir-
    ) */
    private fun createsNewScope(element: PsiElement): Boolean {
        WalkProbe.count(WalkProbe.Counter.SIBLING_FILTER)
        return selector(element) == UseScopeImpl.UseScopeSelector.SELF
    }

    @JvmStatic
    fun isDeclaringScope(stabOperation: ElixirStabOperation): Boolean =
        stabOperation.leftOperand()?.let(BindingPattern::isReadClauseHead) != true

    /**
     * Processes declarations in siblings of `lastParent` backwards from `lastParent`.
     *
     * @param scope an [ElixirStabBody] or [ElixirFile] that has a sequence of expressions as children
     */
    private fun processDeclarationsInPreviousSibling(
        scope: PsiElement,
        processor: PsiScopeProcessor,
        state: ResolveState,
        lastParent: PsiElement,
        place: PsiElement
    ): Boolean =
        if (scope.isEquivalentTo(lastParent.parent)) {
            processKept(previousSiblings(scope, lastParent, processor), processor, state, lastParent, place)
        } else {
            if (lastParent !is ElixirFile) {
                Logger.error(
                    PsiElement::class.java,
                    "Scope is not lastParent's parent\nlastParent:\n" + lastParent.text,
                    scope
                )
            }

            true
        }

    /** Which of a block's expressions a walk meets beside the one it comes from. */
    private enum class SiblingWalk {
        /** A module attribute's walk meets every sibling. */
        EVERY,

        /** A module walk meets those that create no scope of their own, and a `defmodule` inside a module. */
        MODULE,

        /** Any other walk meets those that create no scope of their own. */
        DECLARING;

        companion object {
            fun of(processor: PsiScopeProcessor): SiblingWalk =
                when (processor) {
                    is org.elixir_lang.psi.scope.ModuleAttribute -> EVERY
                    is org.elixir_lang.psi.scope.Module -> MODULE
                    else -> DECLARING
                }
        }
    }

    /** Whether [walk] meets [sibling], where [newScope] says whether a sibling creates a scope of its own. */
    private fun keeps(
        walk: SiblingWalk,
        sibling: PsiElement,
        newScope: (PsiElement) -> Boolean = ::createsNewScope
    ): Boolean =
        when (walk) {
            SiblingWalk.EVERY -> true
            SiblingWalk.MODULE ->
                !newScope(sibling) ||
                    sibling is Call && Stub.isModular(sibling) && CallDefinitionClause.enclosingModularMacroCall(sibling) != null
            SiblingWalk.DECLARING -> !newScope(sibling)
        }

    /** [scope]'s child expressions that each walk reading the cache keeps ([keeps]), and each child's position. */
    private class DeclaringChildren(val kept: Map<SiblingWalk, List<PsiElement>>, val positionByChild: Map<PsiElement, Int>)

    private val DECLARING_CHILDREN = Key<CachedValue<DeclaringChildren>>("DECLARING_CHILDREN")

    private fun declaringChildren(scope: PsiElement): DeclaringChildren =
        CachedValuesManager.getCachedValue(scope, DECLARING_CHILDREN) {
            val children = scope.childExpressions().toList()
            val newScope = children.associateWith {
                ProgressManager.checkCanceled()
                createsNewScope(it)
            }

            val declaring = children.filter { keeps(SiblingWalk.DECLARING, it, newScope::getValue) }
            val module = children.filter { keeps(SiblingWalk.MODULE, it, newScope::getValue) }

            CachedValueProvider.Result.create(
                DeclaringChildren(
                    // The module walk keeps more only beside a nested `defmodule`, so most blocks cache one list.
                    mapOf(
                        SiblingWalk.MODULE to if (module.size == declaring.size) declaring else module,
                        SiblingWalk.DECLARING to declaring,
                    ),
                    children.withIndex().associate { (position, child) -> child to position }
                ),
                PsiModificationTracker.MODIFICATION_COUNT
            )
        }

    /**
     * [lastParent]'s previous siblings, nearest first, that [processDeclarations] keeps for [processor]. A module
     * attribute's processor keeps every sibling, so only the others read the cached split.
     */
    private fun previousSiblings(scope: PsiElement, lastParent: PsiElement, processor: PsiScopeProcessor): Sequence<PsiElement> {
        val all = { lastParent.siblingExpressions(forward = false, withSelf = false) }
        val walk = SiblingWalk.of(processor)

        if (walk == SiblingWalk.EVERY) {
            return all()
        }

        val declaringChildren = declaringChildren(scope)
        val lastParentPosition = declaringChildren.positionByChild[lastParent] ?: return all().filter { keeps(walk, it) }
        val declaring = declaringChildren.kept.getValue(walk)
        val before = declaring.binarySearchBy(lastParentPosition) { declaringChildren.positionByChild.getValue(it) }
            .let { if (it >= 0) it else -it - 1 }

        return declaring.subList(0, before).asReversed().asSequence()
    }

    fun processDeclarations(
        sequence: Sequence<PsiElement>,
        processor: PsiScopeProcessor,
        state: ResolveState,
        lastParent: PsiElement,
        place: PsiElement
    ): Boolean =
        // A block with its own variables can still be part of the module's body, as a DSL's is.
        processKept(
            sequence.filter { keeps(SiblingWalk.of(processor), it) },
            processor,
            state,
            lastParent,
            place
        )

    /**
     * [processDeclarations] over [kept], which holds only what it keeps for [processor]. Only the variable resolver is
     * done once a sibling answers; every other walk goes on above them.
     */
    private fun processKept(
        kept: Sequence<PsiElement>,
        processor: PsiScopeProcessor,
        state: ResolveState,
        lastParent: PsiElement,
        place: PsiElement
    ): Boolean =
        kept.all {
            /* A call decides what it declares through its own `processDeclarations`, and so do a template and the alias
               shapes. A container that is a statement on its own, `[x = 1]` or `"#{x = 1}"`, has none, so the variable
               resolver reads its children instead, as a value: only a match inside binds, and `f` in `{f, 1}` calls `f`.
               Every other walk keeps the shape's own answer. */
            if (answersForItself(it) || processor !is Variable) {
                it.processDeclarations(processor, state, lastParent, place)
            } else {
                processor.execute(it, state.put(DECLARING_SCOPE, false))
            }
        } || processor !is Variable

    /** The shapes with a `processDeclarations` of their own, the overloads above. */
    private fun answersForItself(element: PsiElement): Boolean =
        element is Call || element is ElixirEex || element is ElixirStabBody || element is ElixirStabOperation ||
            element is ElixirAlias || element is QualifiedAlias || element is ElixirMultipleAliases

    private fun processDeclarationsRecursively(
        psiElement: PsiElement,
        processor: PsiScopeProcessor,
        state: ResolveState,
        lastParent: PsiElement,
        place: PsiElement
    ): Boolean {
        var keepProcessing = processor.execute(psiElement, state)

        if (keepProcessing) {
            var child: PsiElement? = psiElement.firstChild

            while (child !== null && child !== lastParent) {
                if (!child.processDeclarations(processor, state, lastParent, place)) {
                    keepProcessing = false

                    break
                }

                child = child.nextSibling
            }
        }

        return keepProcessing
    }
}
