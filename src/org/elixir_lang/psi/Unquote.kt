package org.elixir_lang.psi

import com.intellij.openapi.progress.ProgressManager
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiPolyVariantReference
import com.intellij.psi.ResolveResult
import com.intellij.psi.ResolveState
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.psi.util.parentsOfType
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.declaration.MacroRole
import org.elixir_lang.lowering.AtomName
import org.elixir_lang.psi.__module__.innermostQuoteOrModular
import org.elixir_lang.psi.__module__.isInBody
import org.elixir_lang.psi.call.Call
import org.elixir_lang.psi.call.SyntacticCall
import org.elixir_lang.psi.call.name.Function.UNQUOTE
import org.elixir_lang.psi.call.name.Function.UNQUOTE_SPLICING
import org.elixir_lang.psi.call.name.Module.KERNEL
import org.elixir_lang.psi.call.qualification.Qualified
import org.elixir_lang.psi.impl.call.CallImpl
import org.elixir_lang.psi.impl.call.body
import org.elixir_lang.psi.impl.call.doPair
import org.elixir_lang.psi.impl.call.finalArguments
import org.elixir_lang.psi.impl.childExpressions
import org.elixir_lang.psi.impl.stripAccessExpression
import org.elixir_lang.psi.impl.stripAccessExpressionAndParentheses
import org.elixir_lang.psi.impl.valueOf
import org.elixir_lang.psi.operation.Match
import org.elixir_lang.psi.operation.Pipe
import org.elixir_lang.psi.scope.Recording
import org.elixir_lang.psi.scope.WhileIn.whileIn
import org.elixir_lang.psi.scope.isTypeSpec
import org.elixir_lang.psi.stub.type.call.Stub

object Unquote {
    @RequiresReadLock
    fun treeWalkUp(unquoteCall: Call, resolveState: ResolveState, keepProcessing: (PsiElement, ResolveState) -> Boolean): Boolean {
        val unquoteCallResolveState = resolveState.putVisitedElement(unquoteCall)

        return unquoteCall
                .finalArguments()
                ?.singleOrNull()
                ?.let { it as? Call }
                ?.takeUnlessHasBeenVisited(unquoteCallResolveState)
                ?.reference
                ?.let { it as PsiPolyVariantReference }
                ?.let { reference -> treeWalkUp(reference, unquoteCallResolveState, keepProcessing) }
                ?: true
    }

    fun `is`(call: Call): Boolean = call.isCalling(KERNEL, UNQUOTE)

    /** The one argument [call] unquotes: `x` of `unquote(x)`, `unquote_splicing(x)` or `Left.unquote(x)(rest)`, but not `rest`. */
    @RequiresReadLock
    fun unquotedArgument(call: Call): PsiElement? = unquotedArgument(call, quoted = false)

    /**
     * [unquotedArgument], where [quoted] says that `Left.unquote(x)` is asked about for code that unquotes it, so
     * [isUnquoted] isn't asked what holds it.
     */
    @RequiresReadLock
    private fun unquotedArgument(call: Call, quoted: Boolean): PsiElement? =
            call.takeIf {
                // The name first, read once: most calls are neither.
                when (val name = it.functionName()) {
                    UNQUOTE -> `is`(it) || (it is Qualified && callsUnquote(it, name) && (quoted || isUnquoted(it)))
                    UNQUOTE_SPLICING -> it.isCalling(KERNEL, UNQUOTE_SPLICING)
                    else -> false
                }
            }?.primaryArguments()?.singleOrNull()

    /** Whether [entrance] is in the [unquotedArgument] of [call]. */
    @RequiresReadLock
    fun isInUnquotedArgument(call: Call, entrance: PsiElement): Boolean = isInUnquotedArgument(call, entrance, quoted = false)

    /** Whether [entrance] is in the [unquotedArgument] of [call], with [quoted] as that takes it. */
    @RequiresReadLock
    private fun isInUnquotedArgument(call: Call, entrance: PsiElement, quoted: Boolean): Boolean =
            unquotedArgument(call, quoted)?.let { PsiTreeUtil.isAncestor(it, entrance, false) } == true

    /**
     * Whether [entrance], written under [quote], is in the expression an `unquote` of [quote] unquotes, which runs where
     * the `quote` is: the receiver and the arguments of `Left.unquote(x)(y)` stay quoted. One in a nested `quote`'s last
     * argument, its body or, when it has only one, its options too, belongs to that (`elixir_quote.erl:328-346`). A
     * `quote` unquotes as a literal `unquote:` option says, else unless it has `bind_quoted:` (`elixir_expand.erl:255-266`).
     * Each nested `quote` is asked through [view].
     */
    @RequiresReadLock
    fun isUnquotedIn(quote: Call, entrance: PsiElement, view: (Call) -> SyntacticCall = SyntacticCall::of): Boolean {
        if (!unquotes(quote)) return false

        return generateSequence(entrance) { it.parent }.takeWhile { it != quote }.toList()
                .takeLastWhile { !(it is Call && QuoteMacro.`is`(view(it)) && isInLastArgument(it, entrance)) }
                .any { call -> call is Call && isInUnquotedArgument(call, entrance, quoted = true) }
    }

    private fun isInLastArgument(call: Call, entrance: PsiElement): Boolean =
            PsiTreeUtil.isAncestor(call.doBlock ?: call.finalArguments()?.lastOrNull(), entrance, false)

    /** Whether [entrance] is code [quote] returns: in its body, and not in what it unquotes. */
    @RequiresReadLock
    fun isQuotedBy(quote: Call, entrance: PsiElement): Boolean = isInBody(quote, entrance) && !isUnquotedIn(quote, entrance)

    /**
     * The argument of each `unquote` in [quote]'s body that [isUnquotedIn] says [quote] unquotes, each once, in the order
     * Elixir runs them, which is the order they are written but for a list's spliced tail ([runOrder]). One inside
     * another's argument is that argument's, and none is looked for in a call other than a nested `quote` that [into]
     * declines: [isUnquotedIn] says which `unquote`s in a nested `quote` are [quote]'s.
     */
    @RequiresReadLock
    fun unquotedArguments(quote: Call, into: (Call) -> Boolean = { true }): Sequence<PsiElement> =
            if (unquotes(quote)) quote.body()?.let { unquotedArguments(quote, it, into) }.orEmpty() else emptySequence()

    private fun unquotedArguments(quote: Call, element: PsiElement, into: (Call) -> Boolean): Sequence<PsiElement> {
        val call = element as? Call
        val argument = call?.let { argumentUnquotedBy(quote, it) }

        return when {
            // `Left` and `rest` of `Left.unquote(x)(rest)` are still quoted code, so their own `unquote`s count
            argument != null ->
                around(element, argument).flatMap {
                    if (it === argument) sequenceOf(it) else unquotedArguments(quote, it, into)
                }
            call != null && !QuoteMacro.`is`(call) && !into(call) -> emptySequence()
            else -> runOrder(quote, element).flatMap { unquotedArguments(quote, it, into) }
        }
    }

    /**
     * The children of [element] in the order Elixir runs what [quote] unquotes in them: as written, except that a list
     * ending in `unquote_splicing(l) | r` runs that tail, `l` then `r`, before the elements ahead of it
     * (`elixir_quote.erl:493-499`).
     */
    private fun runOrder(quote: Call, element: PsiElement): Sequence<PsiElement> {
        val children = element.children
        val tail = children.lastOrNull()?.takeIf { element is ElixirList && isSplicedTail(quote, it) }

        return if (tail != null) sequenceOf(tail) + children.dropLast(1) else children.asSequence()
    }

    private fun isSplicedTail(quote: Call, element: PsiElement): Boolean =
            ((element.stripAccessExpression() as? Pipe)?.leftOperand()?.stripAccessExpression() as? Call)
                    ?.takeIf { it.functionName() == UNQUOTE_SPLICING }
                    ?.let { argumentUnquotedBy(quote, it) } != null

    /** The [unquotedArgument] of [call], written in [quote], where [isUnquotedIn] says [quote] unquotes it. */
    private fun argumentUnquotedBy(quote: Call, call: Call): PsiElement? =
            unquotedArgument(call, quoted = true)?.takeIf { isUnquotedIn(quote, it) }

    /**
     * What [quote] runs where it is written, in the order it runs it: the value of each of its options, then each of its
     * [unquotedArguments].
     */
    @RequiresReadLock
    fun runWhereWritten(quote: Call): Sequence<PsiElement> {
        val doPair = quote.doPair()

        return QuoteMacro.options(quote).asSequence()
                .filterNot { it.element === doPair }
                .map { it.value } + unquotedArguments(quote)
    }

    /** [part] and the children of [element], and theirs, that don't hold it, in the order they are written. */
    private fun around(element: PsiElement, part: PsiElement): Sequence<PsiElement> =
            element.children.asSequence().flatMap { child ->
                if (PsiTreeUtil.isAncestor(child, part, true)) around(child, part) else sequenceOf(child)
            }

    /**
     * The `quote` where [entrance] runs, as code in an `unquote` that escapes it ([isUnquotedIn]), past any module
     * written around that `unquote`, and past the `quote` that one escapes in turn; `null` where [entrance] escapes
     * none. A module written inside the `unquote` is where [entrance] runs, so it escapes nothing. Each call on the way
     * is asked through [view].
     */
    @RequiresReadLock
    fun escaped(entrance: PsiElement, view: (Call) -> SyntacticCall = SyntacticCall::of): Call? =
            generateSequence(escapedOnce(entrance, view)) { escapedOnce(it, view) }.lastOrNull()

    private fun escapedOnce(entrance: PsiElement, view: (Call) -> SyntacticCall): Call? =
            bodyQuotes(entrance, view).firstOrNull()
                    ?.takeIf { isUnquotedIn(it, entrance, view) && !runsInAModule(it, entrance, view) }

    /**
     * Whether [entrance] runs in a module written inside the `unquote` that escapes [quote], the innermost `quote`
     * around it. Any module inside the `unquote` holds the innermost one between them, so the innermost one decides.
     */
    private fun runsInAModule(quote: Call, entrance: PsiElement, view: (Call) -> SyntacticCall): Boolean =
            innermostQuoteOrModular(entrance, view)
                    ?.let { Stub.isModular(view(it)) && isUnquotedIn(quote, it, view) } == true

    /** The `quote` calls whose bodies hold [entrance], innermost first. */
    private fun bodyQuotes(entrance: PsiElement, view: (Call) -> SyntacticCall): Sequence<Call> =
            entrance.parentsOfType<Call>(withSelf = false).filter { QuoteMacro.`is`(view(it)) && isInBody(it, entrance) }

    private fun unquotes(quote: Call): Boolean {
        val options = QuoteMacro.options(quote)

        return when (options.valueOf("unquote")?.let(AtomName::of)) {
            "true" -> true
            "false" -> false
            else -> options.valueOf("bind_quoted") == null
        }
    }

    @RequiresReadLock
    fun isQualified(qualified: Qualified): Boolean =
            isQualified(qualified, qualified.functionName())

    /**
     * Whether [qualified], named [name], is `Left.unquote(x)` where [isUnquoted] says `x` names the function: `unquote`'s
     * own arguments are one, counting a `do` block that follows them but not a piped value, which only joins the call
     * `unquote` makes.
     */
    @RequiresReadLock
    fun isQualified(qualified: Qualified, name: String?): Boolean = callsUnquote(qualified, name) && isUnquoted(qualified)

    private fun callsUnquote(qualified: Qualified, name: String?): Boolean =
            name == UNQUOTE && (qualified.primaryArity() ?: 0) + (if (CallImpl.hasPrimaryDoBlock(qualified)) 1 else 0) == 1

    /**
     * Whether what holds `Left.unquote(x)`, [call], makes it a call of the function `x` names; elsewhere it calls
     * `unquote/1`. The innermost of these decides: what an `unquote` unquotes, which isn't read again; a `quote`, by its
     * options; a definition or a typespec, which unquote wherever in them it is; and another call's body, taken to
     * unquote as an ExUnit `test`'s does, unless it runs in place.
     */
    @RequiresReadLock
    private fun isUnquoted(call: Call): Boolean {
        for (around in call.parentsOfType<Call>(withSelf = false)) {
            ProgressManager.checkCanceled()

            when {
                isInUnquotedArgument(around, call, quoted = true) -> return false
                // An option beside the `do:` in a `quote`'s only argument is left alone, by any `quote` around it too.
                QuoteMacro.`is`(around) ->
                    if (isInLastArgument(around, call)) return isInBody(around, call) && unquotes(around)
                escapes(around, call) -> return true
            }
        }

        return false
    }

    /** Whether [around], no `quote`, is taken to unquote [call], written in it. */
    private fun escapes(around: Call, call: Call): Boolean =
            DefinitionDeclaration.`is`(around) || isTypeSpec(around) ||
                    (isInBody(around, call) && !Stub.isModular(SyntacticCall.of(around)) &&
                            CallDefinitionClause.macroRole(around).block != MacroRole.Block.IN_PLACE)

    /**
     * The arity of the call [call] makes: `Left.unquote(x)(args)` calls with `args`, and `Left.unquote(x)` with none,
     * plus a value piped into either. An `unquote_splicing` counts the elements of a list written in place; any other list
     * can have any length.
     */
    @RequiresReadLock
    fun arity(call: Call): ArityInterval {
        val unquoted = call is Qualified && isQualified(call)
        val counted = if (unquoted) {
            (call.resolvedSecondaryArity() ?: 0) + if (CallImpl.isPipedInto(call)) 1 else 0
        } else {
            call.resolvedPrimaryArity() ?: 0
        }

        val splices = (if (unquoted) call.secondaryArguments() else call.primaryArguments()).orEmpty()
                .filterIsInstance<Call>()
                .filter { it.isUnquoteSplicingArgument() }

        return splices.fold(ArityInterval.exactly(counted - splices.size)) { arity, splice -> arity + splicedLength(splice) }
    }

    private fun splicedLength(splice: Call): ArityInterval =
            (unquotedArgument(splice)?.stripAccessExpressionAndParentheses() as? ElixirList)?.writtenLength() ?: ArityInterval.ANY

    fun ancestorUnquote(descendent: PsiElement): Call? =
            descendent.parent?.parent?.parent?.let { it as? Call }?.takeIf { `is`(it) }

    private fun treeWalkUp(reference: PsiPolyVariantReference,
                           resolveState: ResolveState,
                           keepProcessing: (PsiElement, ResolveState) -> Boolean): Boolean =
            reference
                    .multiResolve(false)
                    .filter(ResolveResult::isValidResult)
                    .mapNotNull(ResolveResult::getElement)
                    .filterIsInstance<Call>()
                    .filter { !resolveState.hasBeenVisited(it) }
                    .let { resolveds -> treeWalkUpUnquoted(resolveds, resolveState, keepProcessing) }

    private fun treeWalkUpUnquoted(unquotedList: List<Call>,
                                   resolveState: ResolveState,
                                   keepProcessing: (PsiElement, ResolveState) -> Boolean): Boolean =
            whileIn(unquotedList) { unquoted ->
                val unquotedResolveState = resolveState.putVisitedElement(unquoted)

                if (CallDefinitionClause.`is`(unquoted)) {
                    Using.treeWalkUp(unquoted, null, unquotedResolveState, keepProcessing)
                } else {
                    // The walk's answer is dropped, so a consumer's stop signal does not end the loop here
                    treeWalkUpUnquotedVariable(
                        unquoted,
                        unquoted,
                        Recording.enter(
                            unquotedResolveState, "UNQUOTE_VALUE", unquoted, stops = true, absorbs = true
                        ),
                        keepProcessing
                    )

                    true
                }
            }

    /**
     * [declaration] is the variable the walk started from, so [Destructure] can pair it with the value at its own
     * position once a [Match] is reached; [unquoted] is the current hop, whose own position is lost as the walk climbs.
     */
    private tailrec fun treeWalkUpUnquotedVariable(unquoted: PsiElement,
                                                   declaration: PsiElement,
                                                   resolveState: ResolveState,
                                                   keepProcessing: (PsiElement, ResolveState) -> Boolean): Boolean {
        // a detached element binds nothing above
        val parent = unquoted.parent ?: return true

        return when (UnquotedVariableWalk.classify(parent)) {
            UnquotedVariableWalk.Bucket.MATCH -> {
                val match = parent as Match

                // empty for `... = variable`, or for two sides that do not line up: neither binds anything further up
                whileIn(Destructure.valuesAt(match.leftOperand(), match.rightOperand(), declaration)) { value ->
                    treeWalkUpValue(value, resolveState, keepProcessing)
                }
            }
            UnquotedVariableWalk.Bucket.RECURSE ->
                treeWalkUpUnquotedVariable(parent, declaration, resolveState, keepProcessing)
            UnquotedVariableWalk.Bucket.STOP,
            UnquotedVariableWalk.Bucket.UNFOLLOWED,
            UnquotedVariableWalk.Bucket.LEAF -> true
        }
    }

    private fun treeWalkUpValue(value: PsiElement,
                                resolveState: ResolveState,
                                keepProcessing: (PsiElement, ResolveState) -> Boolean): Boolean =
            when (value) {
                is Call -> treeWalkUpValue(value, resolveState, keepProcessing)
                // the compiler expands a list literal's elements, so a list of fragments defines each of them
                is ElixirList -> treeWalkUpFragments(value, resolveState, keepProcessing)
                // Only a two-element tuple is a quoted literal. `{:__block__, [], [fragment]}` splices too, but that
                // needs the node's shape read rather than its size, and is not modelled.
                is ElixirTuple ->
                    value.takeIf { it.childExpressions().count() == 2 }
                            ?.let { tuple -> treeWalkUpFragments(tuple, resolveState, keepProcessing) }
                            ?: true
                else -> true
            }

    /** Each element of [container] read as a fragment. Marked visited first: a fragment can answer this container. */
    private fun treeWalkUpFragments(container: PsiElement,
                                    resolveState: ResolveState,
                                    keepProcessing: (PsiElement, ResolveState) -> Boolean): Boolean =
            container
                    .takeUnlessHasBeenVisited(resolveState)
                    ?.let { entered ->
                        val enteredResolveState = resolveState.putVisitedElement(entered)

                        whileIn(entered.childExpressions().toList()) { fragment ->
                            treeWalkUpValue(fragment.stripAccessExpression(), enteredResolveState, keepProcessing)
                        }
                    }
                    ?: true

    private fun treeWalkUpValue(value: Call,
                                resolveState: ResolveState,
                                keepProcessing: (PsiElement, ResolveState) -> Boolean): Boolean =
            when {
                QuoteMacro.`is`(value) -> QuoteMacro.treeWalkUp(value, resolveState, keepProcessing)
                Case.`is`(value) -> Case.treeWalkUp(value, resolveState, keepProcessing)
                else -> {
                    value.reference?.let { it as PsiPolyVariantReference }?.let { reference ->
                        treeWalkUp(reference, resolveState.putVisitedElement(value), keepProcessing)
                    } ?: true
                }
            }
}
