package org.elixir_lang.model.psi.route

import com.intellij.openapi.progress.ProgressManager
import com.intellij.psi.PsiElement
import com.intellij.psi.SyntaxTraverser
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.model.psi.config.Read
import org.elixir_lang.model.psi.generic_server.ClauseTarget
import org.elixir_lang.model.psi.generic_server.GenServerDispatch
import org.elixir_lang.psi.Arguments
import org.elixir_lang.psi.CallDefinitionClause
import org.elixir_lang.psi.Case
import org.elixir_lang.psi.Destructure
import org.elixir_lang.psi.ElixirComparisonInfixOperator
import org.elixir_lang.psi.ElixirDoBlock
import org.elixir_lang.psi.ElixirList
import org.elixir_lang.psi.ElixirMapArguments
import org.elixir_lang.psi.ElixirParentheticalStab
import org.elixir_lang.psi.ElixirStabOperation
import org.elixir_lang.psi.EntryKey
import org.elixir_lang.psi.Given
import org.elixir_lang.psi.MapEntries
import org.elixir_lang.psi.Modular
import org.elixir_lang.psi.Takes
import org.elixir_lang.psi.Unquote
import org.elixir_lang.psi.call.Call
import org.elixir_lang.psi.call.qualification.Qualified
import org.elixir_lang.psi.impl.call.body
import org.elixir_lang.psi.impl.stripAccessExpression
import org.elixir_lang.psi.impl.stripAccessExpressionAndParentheses
import org.elixir_lang.psi.impl.written
import org.elixir_lang.psi.isUnquoteSplicingArgument
import org.elixir_lang.psi.operation.In
import org.elixir_lang.psi.operation.Infix
import org.elixir_lang.psi.operation.Match
import org.elixir_lang.psi.operation.NotIn
import org.elixir_lang.psi.reached
import org.elixir_lang.psi.scope.variable.BindingPattern
import org.elixir_lang.structure_view.element.CallDefinitionHead

/** What a LiveView's code, as it is written, does with the action of the route that mounted it. */
internal object LiveAction {
    private const val ASSIGNS = "assigns"
    private const val LIVE_ACTION = "live_action"
    private const val MOUNT = "mount"
    private const val MOUNT_ARITY = 3

    /** The index of the request's params among `mount/3`'s arguments. */
    private const val PARAMS = 0

    /** A term a live action is matched with, in the [code] that matches them. */
    private data class Matched(val term: PsiElement, val code: PsiElement)

    /** Each place [liveView] reads [action] in: a clause it passes the live action to, or [action] where one is matched with it. */
    @RequiresReadLock
    fun reads(liveView: Call, action: String): List<ClauseTarget> =
        Modular.callDefinitionClauseCallSequence(liveView)
            .flatMap { SyntaxTraverser.psiTraverser(it) }
            .flatMap { element ->
                ProgressManager.checkCanceled()

                when (element) {
                    is Call if element !is Qualified -> {
                        val arguments = Read.arguments(element)

                        clausesTaking(element, arguments, liveView, action) + targets(matchedBy(element, arguments), action)
                    }
                    is ElixirMapArguments -> targets(matchedIn(element), action)
                    else -> emptyList()
                }
            }
            .toList()

    /**
     * The clauses of `mount/3` that [liveView] writes and may run for a route whose path names [pathParams]: those whose
     * params the path is sure to fill, or where none is, those a query may.
     */
    @RequiresReadLock
    fun mounts(liveView: Call, pathParams: Set<String>): List<ClauseTarget> {
        val answers = Modular.callDefinitionClauseCallSequence(liveView)
            // LiveView mounts through an exported function alone.
            .filter { CallDefinitionClause.capabilities(it)?.remoteCallable == true }
            .mapNotNull { clause -> GenServerDispatch.clauseMatches(clause, MOUNT, MOUNT_ARITY, PARAMS, Given.Params(pathParams))?.let { clause to it } }
            .toMap()
            .filterValues { it.runs != Takes.CANT }
        val filled = answers.filterValues { it.takes == Takes.SURELY }.ifEmpty { answers }

        return filled.keys.toList().reached { filled.getValue(it).runs }.mapNotNull(GenServerDispatch::targetFor)
    }

    /**
     * The clauses [liveView] writes that [action] reaches, of the function the unqualified [call] passes the live action to
     * in its [arguments], before any `unquote_splicing`, as one moves those after it.
     */
    @RequiresReadLock
    private fun clausesTaking(call: Call, arguments: List<PsiElement>, liveView: Call, action: String): List<ClauseTarget> {
        val name = call.functionName() ?: return emptyList()
        val arity = Unquote.arity(call).singleOrNull() ?: return emptyList()

        return arguments.asSequence()
            .takeWhile { !it.isUnquoteSplicingArgument() }
            .withIndex()
            .filter { (_, argument) -> isRead(argument) }
            .flatMap { (index) ->
                GenServerDispatch.clausesReached(
                    Modular.callDefinitionClauseCallSequence(liveView),
                    name,
                    arity,
                    index,
                    Given.atom(action),
                    onlyWriting = false,
                )
            }
            .mapNotNull(GenServerDispatch::targetFor)
            .toList()
    }

    /** What [call], where it is a `=`, a comparison, an `in` or a `case`, matches the live action in its [arguments] with. */
    @RequiresReadLock
    private fun matchedBy(call: Call, arguments: List<PsiElement>): List<Matched> {
        val read = arguments.firstOrNull(::isRead) ?: return emptyList()

        return when {
            call is Match || call is Infix && call.operator() is ElixirComparisonInfixOperator -> (arguments - read).map { Matched(it, call) }
            read !== arguments.first() -> emptyList()
            call is In || call is NotIn ->
                (arguments.last() as? ElixirList)?.written()?.elements.orEmpty().map { Matched(it, call) }
            Case.`is`(call) ->
                clauses(call).mapNotNull { clause -> pattern(clause)?.let { Matched(it, it) } }
            else -> emptyList()
        }
    }

    /** The clauses of the `case` [call], in its `do` block or in the parentheses its `do:` gives. */
    @RequiresReadLock
    private fun clauses(call: Call): List<ElixirStabOperation> =
        when (val body = call.body()?.stripAccessExpression()) {
            is ElixirDoBlock -> body.stab
            is ElixirParentheticalStab -> body.stab
            else -> null
        }?.stabOperationList.orEmpty()

    /** The one pattern of [clause], without its guard. */
    @RequiresReadLock
    private fun pattern(clause: ElixirStabOperation): PsiElement? {
        val arguments = clause.stabParenthesesSignature?.parenthesesArguments
            ?: clause.stabNoParenthesesSignature?.noParenthesesArguments?.noParenthesesOneArgument

        return (arguments as? Arguments)?.arguments()?.singleOrNull()?.let(CallDefinitionHead::stripGuard)
    }

    /** What the map pattern [map] matches the live action with. */
    @RequiresReadLock
    private fun matchedIn(map: ElixirMapArguments): List<Matched> =
        MapEntries(map).pairs
            .filter { it.key == EntryKey.Atom(LIVE_ACTION) && BindingPattern.binds(it.value) }
            .map { Matched(it.value, map.parent) }

    /** Each [action] the terms of [matched] write. */
    @RequiresReadLock
    private fun targets(matched: List<Matched>, action: String): List<ClauseTarget> =
        matched.mapNotNull { (term, code) ->
            GenServerDispatch.written(term, Given.atom(action))?.let { ClauseTarget(it.containingFile, it.textRange, code.text) }
        }

    /** Whether [element] is `socket.assigns.live_action` or `assigns.live_action`, or matches one with `=`. */
    @RequiresReadLock
    private fun isRead(element: PsiElement): Boolean =
        Destructure.matched(element).any { term ->
            term is Qualified && term.functionName() == LIVE_ACTION && term.resolvedFinalArity() == 0 &&
                (term.qualifier().stripAccessExpressionAndParentheses() as? Call)?.functionName() == ASSIGNS
        }
}
