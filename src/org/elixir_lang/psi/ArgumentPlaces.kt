package org.elixir_lang.psi

import com.intellij.psi.PsiElement
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.beam.decompiler.ParameterText
import org.elixir_lang.model.psi.function.FunctionSymbol
import org.elixir_lang.psi.call.Call
import org.elixir_lang.psi.operation.InMatch
import org.elixir_lang.structure_view.element.CallDefinitionHead

/** What a call gives one parameter of a clause. */
internal sealed interface ArgumentPlace {
    /** The call's argument at [index]. */
    data class Argument(val index: Int) : ArgumentPlace

    /** The parameter's default: its [value], `null` where heads that declare it write different ones. */
    data class Defaulted(val value: PsiElement?) : ArgumentPlace

    /** What an `unquote_splicing` brings, or heads that differ, decide it. */
    data object NotTold : ArgumentPlace
}

/** Which argument of a call each parameter of a clause gets. */
internal object ArgumentPlaces {
    /**
     * What a call with [arity] arguments gives each parameter of [clause], in order; `null` where [clause] can't be
     * called with that many.
     */
    @RequiresReadLock
    fun of(clause: Call, arity: Int): List<ArgumentPlace>? {
        val parameters = parameters(clause)

        if (parameters.any { it.isDefaultArgument() }) {
            return if (FunctionSymbol.headTakes(clause, arity)) places(parameters, arity) else null
        }

        val declaring = FunctionSymbol.defaultsBesideSplices(clause)

        if (declaring.isEmpty()) {
            return FunctionSymbol.arityClauses(clause)
                .filter { FunctionSymbol.headTakes(it, arity) }
                .map { places(parameters(it), arity) }
                .reduceOrNull(::agreed)
        }

        // Which clauses are of one function, and so which head's defaults a clause has, depends on what a splice brings.
        val arities = arities(parameters)
        val moving = declaring.map(::parameters).filter { mayLeaveOut(it, arities, arity) }

        return if (arity !in arities && moving.isEmpty()) null else told(parameters, (moving + listOf(parameters)).minOf(::fixed))
    }

    /**
     * Whether [clause] runs for a call whose [places] give its parameters what [given] says ([Destructure.runs]): never
     * surely where a place isn't told.
     */
    @RequiresReadLock
    fun runs(clause: Call, places: List<ArgumentPlace>, given: List<Pair<PsiElement, Given>>, equal: (List<Given>) -> Takes): Takes =
        minOf(Destructure.runs(clause, given, equal), if (ArgumentPlace.NotTold in places) Takes.MAY else Takes.SURELY)

    /**
     * Where the argument at [index] of a call with [arity] arguments is in the call [delegation] makes of its target, which
     * it gives all its parameters; `null` where that can't be told.
     */
    @RequiresReadLock
    fun passedOn(delegation: Call, arity: Int, index: Int): Int? =
        places(parameters(delegation), arity).indexOf(ArgumentPlace.Argument(index)).takeIf { it >= 0 }

    /** What a call with [arity] arguments gives each of [parameters], those of a head that takes that many. */
    private fun places(parameters: List<PsiElement>, arity: Int): List<ArgumentPlace> {
        if (parameters.any { it.isUnquoteSplicingArgument() }) {
            // How many arguments the splice takes decides whether a default before it is used.
            return told(parameters, fixed(parameters))
        }

        val defaulted = parameters.indices.filter { parameters[it].isDefaultArgument() }
        val reached = ParameterText.positionsReaching(parameters.size, defaulted, arity)

        return parameters.mapIndexed { position, parameter ->
            val index = reached.indexOf(position)

            if (index >= 0) ArgumentPlace.Argument(index) else ArgumentPlace.Defaulted((parameter as InMatch).rightOperand())
        }
    }

    /**
     * Whether a head with [parameters] may be of one definition with a clause of [arities], and a call with [arity]
     * arguments leave out one of its defaults.
     */
    private fun mayLeaveOut(parameters: List<PsiElement>, arities: ArityInterval, arity: Int): Boolean {
        val own = arities(parameters)
        val more = ArityInterval(arity + 1)

        return own.overlaps(arities) && own.overlaps(more) && arities.overlaps(more) &&
            maxOf(own.minimum, arities.minimum) - parameters.count { it.isDefaultArgument() } <= arity
    }

    /** The arities a definition with [parameters] may be of, its defaults aside: an `unquote_splicing` brings any number. */
    private fun arities(parameters: List<PsiElement>): ArityInterval =
        ArityInterval.fromArguments(parameters.map(Destructure::withoutDefault).toTypedArray())

    /** How many of [parameters] no `unquote_splicing` or default of theirs moves: those before the first. */
    private fun fixed(parameters: List<PsiElement>): Int =
        parameters.takeWhile { !it.isUnquoteSplicingArgument() && !it.isDefaultArgument() }.size

    /** The first [count] of [parameters] get the arguments at their own places, and the others aren't told. */
    private fun told(parameters: List<PsiElement>, count: Int): List<ArgumentPlace> =
        parameters.indices.map { if (it < count) ArgumentPlace.Argument(it) else ArgumentPlace.NotTold }

    /** What the places two heads give one clause's parameters agree on. */
    private fun agreed(one: List<ArgumentPlace>, other: List<ArgumentPlace>): List<ArgumentPlace> =
        one.zip(other) { place, another ->
            when (place) {
                another -> place
                is ArgumentPlace.Defaulted if another is ArgumentPlace.Defaulted ->
                    if (place.value?.text == another.value?.text) place else ArgumentPlace.Defaulted(null)
                else -> ArgumentPlace.NotTold
            }
        }

    /** The parameters of [clause] as written, in the order [of] gives their places. */
    @RequiresReadLock
    fun parameters(clause: Call): List<PsiElement> =
        CallDefinitionClause.head(clause)?.let(CallDefinitionHead::writtenParameters).orEmpty()
}
