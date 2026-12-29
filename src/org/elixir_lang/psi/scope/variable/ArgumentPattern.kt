package org.elixir_lang.psi.scope.variable

import com.intellij.psi.PsiElement
import com.intellij.psi.ResolveState
import com.intellij.psi.util.CachedValueProvider
import com.intellij.psi.util.CachedValuesManager
import com.intellij.psi.util.PsiModificationTracker
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.ecto.Query
import org.elixir_lang.model.psi.config.Keys
import org.elixir_lang.model.psi.variable.VariableSymbol
import org.elixir_lang.psi.DefinitionDeclaration
import org.elixir_lang.psi.QuotableKeywordList
import org.elixir_lang.psi.QuoteMacro
import org.elixir_lang.psi.call.Call
import org.elixir_lang.psi.call.SyntacticCall
import org.elixir_lang.psi.call.name.Function
import org.elixir_lang.psi.call.name.Module
import org.elixir_lang.psi.ex_unit.Assertions
import org.elixir_lang.psi.impl.ElixirPsiImplUtil.ENTRANCE
import org.elixir_lang.psi.impl.call.CallImpl.hasDoBlockOrKeyword
import org.elixir_lang.psi.impl.call.blockKeywordPairs
import org.elixir_lang.psi.impl.call.confirms
import org.elixir_lang.psi.impl.call.finalArguments
import org.elixir_lang.psi.impl.declarations.UseScopeImpl
import org.elixir_lang.psi.operation.In
import org.elixir_lang.psi.operation.Infix
import org.elixir_lang.psi.operation.Match
import org.elixir_lang.psi.putInitialVisitedElement
import org.elixir_lang.psi.scope.Variable
import org.elixir_lang.psi.scope.ancestorTypeSpec

/**
 * An argument in which a macro's [call] binds names: the one place that says which calls do, and how far the names reach.
 */
class ArgumentPattern private constructor(val pattern: PsiElement, val call: Call, private val reach: Reach) {
    private enum class Reach {
        /** Only itself, for its guard: `match?/2`, which is `case value do pattern -> true; _ -> false end`. */
        ITSELF,
        /** Itself and the code after the call: `destructure/2`, `assert_receive` and `assert_received`. */
        AFTER,
        /** What follows it in the call, but nothing a `^` pins, nor the source its own `in` gives: an `Ecto.Query` macro. */
        CALL,
        /** Itself and the call's blocks: any other macro with a `do` block. */
        BLOCKS,
    }

    /** Whether its guard reads what the call's value binds, as a `case` clause's guard does. */
    val isClause: Boolean get() = reach == Reach.ITSELF

    /** Whether what it binds goes on after the call, as an assignment's names do. */
    val isAssignment: Boolean get() = reach == Reach.AFTER

    /** Whether only the macro's source says if it binds, so a name that is bound before the call is taken to be read. */
    val isAssumed: Boolean get() = reach == Reach.BLOCKS

    /** Whether a read at [entrance] can see what this binds. */
    @RequiresReadLock
    fun reaches(entrance: PsiElement?): Boolean =
        entrance == null || pattern.holds(entrance) || when (reach) {
            Reach.ITSELF -> false
            Reach.AFTER -> !call.holds(entrance)
            Reach.CALL ->
                call.holds(entrance) &&
                    entrance.textRange.startOffset > pattern.textRange.startOffset &&
                    entrance.parentsIn(call).none(BindingPattern::isPin) &&
                    !pattern.parentsIn(call).filterIsInstance<In>().firstOrNull()?.rightOperand().holds(entrance)
            Reach.BLOCKS -> call.doBlock.holds(entrance) || call.blockKeywordPairs().any { it.keywordValue.holds(entrance) }
        }

    /** Whether [element], in [pattern], is bound by it rather than read. */
    @RequiresReadLock
    fun binds(element: PsiElement): Boolean = !isAssumed || !isBoundOutside(element, call)

    companion object {
        /**
         * The arguments in which [call] binds names; none for a call that is given them all as values, nor for one the
         * walk reads for itself, as a definition, a `for` or a `with`.
         */
        @RequiresReadLock
        fun of(
            call: Call,
            state: ResolveState = ResolveState.initial()
        ): List<ArgumentPattern> {
            // a piped value is an argument, so a pipe holds what its left operand binds, and the call it pipes into the rest
            val pipedInto = Keys.pipedInto(call)
            val macro = pipedInto ?: call
            val written = if (pipedInto == null) call else (call as Infix).leftOperand()
            val question = firstArgument(macro, written, Function.MATCH_QUESTION_MARK)
            val destructured = firstArgument(macro, written, Function.DESTRUCTURE)

            return when {
                question != null -> listOf(ArgumentPattern(question, call, Reach.ITSELF))
                destructured != null -> listOf(ArgumentPattern(destructured, call, Reach.AFTER))
                hasDoBlockOrKeyword(call) -> when {
                    // these bind in ways of their own, which the walk reads for itself
                    DefinitionDeclaration.`is`(call) ||
                        call.isCallingMacro(Module.KERNEL, Function.FOR) ||
                        call.isCallingMacro(Module.KERNEL, "with") ||
                        call.isCallingMacro(Module.KERNEL, Function.COND) ||
                        Variable.hasCondition(call) ||
                        QuoteMacro.`is`(call) -> emptyList()
                    // a head in `@callback run(choice, do: block)` is a type's
                    UseScopeImpl.bodyIsOwnScope(call) && call.ancestorTypeSpec() == null ->
                        argumentsBeforeBlocks(call).map { ArgumentPattern(it, call, Reach.BLOCKS) }
                    else -> emptyList()
                }
                Query.isChild(macro, state) ->
                    Query.bindings(macro, state).filter { written.holds(it) }.map { ArgumentPattern(it, call, Reach.CALL) }
                Assertions.isChild(macro, state) -> buildList {
                    Assertions.walkChild(macro, state) { pattern, _ ->
                        if (written.holds(pattern)) add(ArgumentPattern(pattern, call, Reach.AFTER))
                        true
                    }
                }
                else -> emptyList()
            }
        }

        /** The pattern of [call] that [element] is in, and not in a body there, which binds its own names. */
        @RequiresReadLock
        fun holding(call: Call, element: PsiElement): ArgumentPattern? =
            if (element.parentsIn(call).none(BindingPattern::isBody) && call.finalArguments().orEmpty().any { it.holds(element) }) {
                of(call).firstOrNull { it.pattern.holds(element) }
            } else {
                null
            }

        /** The pattern that binds [element] for the code after its call, or `null`. */
        @RequiresReadLock
        fun assigning(element: PsiElement): ArgumentPattern? {
            for (ancestor in generateSequence(element.parent) { it.parent }) {
                if (BindingPattern.isBody(ancestor)) return null
                if (ancestor is Match && ancestor.leftOperand().holds(element)) return null
                if (ancestor is Call) holding(ancestor, element)?.let { return it.takeIf(ArgumentPattern::isAssignment) }
            }

            return null
        }

        /** Whether something before [call], the nearest one whose pattern holds [element], binds its name. */
        private fun isBoundOutside(element: PsiElement, call: Call): Boolean {
            val name = VariableSymbol.variableName(element) ?: return false

            return CachedValuesManager.getCachedValue(element) {
                val state = ResolveState.initial().put(ENTRANCE, call).putInitialVisitedElement(call)
                val bound = MultiResolve.resolveInScope(name, false, call, state).any { it.isValidResult }

                CachedValueProvider.Result.create(bound, PsiModificationTracker.MODIFICATION_COUNT)
            }
        }

        /** What [macro] is given first, where it is `Kernel`'s [name]`/2` and that is in [written]. */
        private fun firstArgument(macro: Call, written: PsiElement?, name: String): PsiElement? =
            if (macro.isCalling(Module.KERNEL, name, 2) && confirms(macro, Module.KERNEL, name, 2)) {
                SyntacticCall.firstPrimaryArgument(macro)?.takeIf { written.holds(it) }
            } else {
                null
            }

        private fun argumentsBeforeBlocks(call: Call): List<PsiElement> {
            val arguments = call.finalArguments().orEmpty().toList()
            val blocks = call.blockKeywordPairs()
            val options = (blocks.firstOrNull()?.parent as? QuotableKeywordList ?: return arguments).quotableKeywordPairList()

            return arguments.dropLast(1) + (options - blocks.toSet()).map { it.keywordValue }
        }

        private fun PsiElement.parentsIn(call: Call): Sequence<PsiElement> =
            generateSequence(this) { it.parent }.takeWhile { it !== call }

        private fun PsiElement?.holds(element: PsiElement): Boolean =
            this != null && PsiTreeUtil.isAncestor(this, element, false)
    }
}
