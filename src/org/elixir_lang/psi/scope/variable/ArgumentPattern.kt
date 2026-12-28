package org.elixir_lang.psi.scope.variable

import com.intellij.psi.PsiElement
import com.intellij.psi.ResolveState
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.ecto.Query
import org.elixir_lang.psi.DefinitionDeclaration
import org.elixir_lang.psi.ModuleWalker
import org.elixir_lang.psi.QuoteMacro
import org.elixir_lang.psi.call.Call
import org.elixir_lang.psi.call.name.Function
import org.elixir_lang.psi.call.name.Module
import org.elixir_lang.psi.ex_unit.Assertions
import org.elixir_lang.psi.impl.call.CallImpl
import org.elixir_lang.psi.impl.call.CallImpl.hasDoBlockOrKeyword
import org.elixir_lang.psi.impl.call.confirms
import org.elixir_lang.psi.impl.call.finalArguments
import org.elixir_lang.psi.impl.declarations.UseScopeImpl
import org.elixir_lang.psi.operation.Infix
import org.elixir_lang.psi.scope.Variable

/** An argument in which a macro's call binds names: the one place that says which calls do, and how far the names reach. */
class ArgumentPattern private constructor(val pattern: PsiElement, private val reach: Reach) {
    private enum class Reach {
        /** Only itself, for its guard: `match?/2`, which is `case value do pattern -> true; _ -> false end`. */
        ITSELF,
        /** Itself and on, whatever the call is written in: `destructure/2` and a macro with a `do` block. */
        ONWARD,
        /** Itself and on, but nowhere if the call is in a value: an `Ecto.Query` macro and ExUnit's assertions. */
        ONWARD_UNLESS_IN_VALUE,
    }

    /** Whether its guard reads what the call's value binds, as a `case` clause's guard does. */
    val isClause: Boolean get() = reach == Reach.ITSELF

    /** Whether it binds even if the call is in a value. */
    val bindsInValue: Boolean get() = reach != Reach.ONWARD_UNLESS_IN_VALUE

    /** Whether a read at [entrance] can see what this binds. */
    fun reaches(entrance: PsiElement?): Boolean =
        reach != Reach.ITSELF || entrance == null || PsiTreeUtil.isAncestor(pattern, entrance, false)

    companion object {
        /**
         * The arguments in which [call] binds names; none for a call that is given them all as values, nor for one the
         * walk reads for itself, as a definition, a `for` or a `with`.
         */
        @RequiresReadLock
        fun of(call: Call, state: ResolveState): List<ArgumentPattern> {
            val question = matchQuestionPattern(call)

            return when {
                // these bind in ways of their own, which the walk reads for itself
                DefinitionDeclaration.`is`(call) ||
                    call.isCallingMacro(Module.KERNEL, Function.FOR) ||
                    call.isCallingMacro(Module.KERNEL, "with") ||
                    call.isCallingMacro(Module.KERNEL, Function.COND) ||
                    Variable.hasCondition(call) ||
                    QuoteMacro.`is`(call) -> emptyList()
                question != null -> listOf(ArgumentPattern(question, Reach.ITSELF))
                call.isCalling(Module.KERNEL, Function.DESTRUCTURE, 2) &&
                    confirms(call, Module.KERNEL, Function.DESTRUCTURE, 2) ->
                    call.finalArguments().orEmpty().take(1).map { ArgumentPattern(it, Reach.ONWARD) }
                hasDoBlockOrKeyword(call) ->
                    if (UseScopeImpl.bodyIsOwnScope(call)) {
                        call.finalArguments().orEmpty().map { ArgumentPattern(it, Reach.ONWARD) }
                    } else {
                        emptyList()
                    }
                Query.isChild(call, state) -> walked(Query, call, state)
                Assertions.isChild(call, state) -> walked(Assertions, call, state)
                else -> emptyList()
            }
        }

        /** The pattern of the `match?/2` that [call] is, or that it pipes its left operand into. */
        @RequiresReadLock
        internal fun matchQuestionPattern(call: Call): PsiElement? = when {
            isMatchQuestion(call) -> if (CallImpl.isPipedInto(call)) null else call.finalArguments()?.firstOrNull()
            call is Infix && (call.rightOperand() as? Call)?.let { CallImpl.isPipedInto(it) && isMatchQuestion(it) } == true ->
                call.leftOperand()
            else -> null
        }

        @RequiresReadLock
        private fun isMatchQuestion(call: Call): Boolean =
            call.isCalling(Module.KERNEL, Function.MATCH_QUESTION_MARK, 2) &&
                confirms(call, Module.KERNEL, Function.MATCH_QUESTION_MARK, 2)

        private fun walked(walker: ModuleWalker, call: Call, state: ResolveState): List<ArgumentPattern> = buildList {
            walker.walkChild(call, state) { pattern, _ -> add(ArgumentPattern(pattern, Reach.ONWARD_UNLESS_IN_VALUE)) }
        }
    }
}
