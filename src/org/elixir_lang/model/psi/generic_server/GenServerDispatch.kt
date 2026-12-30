package org.elixir_lang.model.psi.generic_server

import com.intellij.openapi.progress.ProcessCanceledException
import com.intellij.openapi.progress.ProgressManager
import com.intellij.psi.PsiElement
import com.intellij.psi.ResolveState
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.beam.decompiler.ParameterText
import org.elixir_lang.model.psi.function.FunctionSymbol
import org.elixir_lang.model.psi.function.UseSymbols
import org.elixir_lang.navigation.DeclarationHead
import org.elixir_lang.psi.CallDefinitionClause
import org.elixir_lang.psi.Destructure
import org.elixir_lang.psi.ElixirAtom
import org.elixir_lang.psi.Given
import org.elixir_lang.psi.Modular
import org.elixir_lang.psi.Module
import org.elixir_lang.psi.Takes
import org.elixir_lang.psi.call.Call
import org.elixir_lang.psi.impl.call.confirms
import org.elixir_lang.psi.impl.call.finalArguments
import org.elixir_lang.psi.impl.quotedAtomValue
import org.elixir_lang.psi.impl.stripAccessExpressionAndParentheses
import org.elixir_lang.structure_view.element.CallDefinitionHead

/**
 * Whether a clause's parameter [takes] the value a call gives it, whether the clause [runs] for it, and whether the
 * parameter [writes] it.
 */
internal class ClauseAnswer(val takes: Takes, val runs: Takes, val writes: Boolean)

/**
 * Resolves GenServer / `Process` message send sites to the matching handler clause(s) in the enclosing
 * module, using naive "skeleton" matching (constant atom message vs. constant atom pattern).
 *
 * Supported dispatch trios (message is always the second argument, index 1):
 * - `GenServer.call/2`       -> `handle_call/3`
 * - `GenServer.cast/2`       -> `handle_cast/2`
 * - `Process.send/3`         -> `handle_info/2`
 * - `Process.send_after/3`   -> `handle_info/2`
 */
internal object GenServerDispatch {
    private const val GEN_SERVER = "GenServer"
    private const val PROCESS = "Process"

    /** The index of a handler's message among its arguments. */
    private const val MESSAGE = 0

    private data class Dispatch(val handlerName: String, val handlerArity: Int)

    /**
     * Returns one [ClauseTarget] per handler clause whose atom matches [atom], or an empty list if [atom] is
     * not the message argument of a supported send site, or no handler matches.
     */
    @RequiresReadLock
    fun handlerTargetsForRequestAtom(atom: ElixirAtom): List<ClauseTarget> {
        val (sendCall, dispatch) = enclosingSendSite(atom) ?: return emptyList()
        val arguments = sendCall.finalArguments() ?: return emptyList()
        // The message is always the second argument (index 1) of the send site.
        if (arguments.size < 2 || arguments[1].stripAccessExpressionAndParentheses() !== atom) return emptyList()

        val messageName = quotedAtomValue(atom) ?: return emptyList()
        val module = Module.enclosing(sendCall.parent) ?: return emptyList()

        return clausesWriting(messageName, module, dispatch.handlerName, dispatch.handlerArity, MESSAGE)
    }

    /** Each clause of [name]/[arity] that [module] writes with the atom [atomName] as the parameter its argument at [index] reaches. */
    @RequiresReadLock
    internal fun clausesWriting(atomName: String, module: Call, name: String, arity: Int, index: Int): List<ClauseTarget> =
        Modular
            .callDefinitionClauseCallSequence(module)
            .filter { clause -> clauseMatches(clause, name, arity, index, Given.atom(atomName))?.writes == true }
            .mapNotNull { clause -> targetFor(clause) }
            .toList()

    @RequiresReadLock
    private fun enclosingSendSite(atom: PsiElement): Pair<Call, Dispatch>? {
        var element: PsiElement? = atom.parent
        while (element != null) {
            ProgressManager.checkCanceled()
            if (element is Call) {
                dispatchFor(element)?.let { return element to it }
            }
            element = element.parent
        }
        return null
    }

    @RequiresReadLock
    private fun dispatchFor(call: Call): Dispatch? = when {
        calls(call, GEN_SERVER, "call", 2) -> Dispatch("handle_call", 3)
        calls(call, GEN_SERVER, "cast", 2) -> Dispatch("handle_cast", 2)
        calls(call, PROCESS, "send", 3) -> Dispatch("handle_info", 2)
        calls(call, PROCESS, "send_after", 3) -> Dispatch("handle_info", 2)
        else -> null
    }

    private fun calls(call: Call, module: String, name: String, arity: Int): Boolean =
        call.isCalling(module, name, arity) && confirms(call, module, name, arity)

    /**
     * How [clause] takes a call of [name]/[arity] whose argument at [index] is [given]; `null` where it is no clause of
     * that function, as a head without a body is not.
     */
    @RequiresReadLock
    internal fun clauseMatches(clause: Call, name: String, arity: Int, index: Int, given: Given): ClauseAnswer? {
        if (CallDefinitionClause.nameArityInterval(clause, ResolveState.initial())?.name != name) return null
        if (!FunctionSymbol.takes(clause, arity)) return null
        if (CallDefinitionClause.capabilities(clause)?.quotesArguments == true) return null
        if (!clause.hasDoBlockOrKeyword()) return null
        val parameters = parameters(clause)
        val declaring = parameters(FunctionSymbol.arityClauses(clause).first()).map(PsiElement::getText)
        // An argument's index is not always its parameter's: a default before it may be left out.
        val parameter = ParameterText.positionsReaching(declaring, arity).getOrNull(index)?.let(parameters::getOrNull)
            ?: return ClauseAnswer(Takes.CANT, Takes.CANT, writes = false)

        return ClauseAnswer(
            Destructure.takes(parameter, given),
            runs = Destructure.runs(clause, parameters.map { it to if (it === parameter) given else Given.Unknown }) { Takes.MAY },
            writes = written(parameter, given) != null,
        )
    }

    /** The atom [given] where [parameter], any default of its own aside, is it or matches it with `=`. */
    @RequiresReadLock
    internal fun written(parameter: PsiElement, given: Given): PsiElement? =
        Destructure.matched(Destructure.withoutDefault(parameter)).firstOrNull { Destructure.literal(it)?.let(Given::Literal) == given }

    @RequiresReadLock
    private fun parameters(clause: Call): List<PsiElement> =
        CallDefinitionClause.head(clause)?.let(CallDefinitionHead::writtenParameters).orEmpty()

    /** [clause] as a target, `null` where it names no function. */
    @RequiresReadLock
    internal fun targetFor(clause: Call): ClauseTarget? {
        val nameElement = CallDefinitionClause.nameIdentifier(clause) ?: return null
        val presentation =
            runCatching { CallDefinitionClause.declaration(clause, ResolveState.initial())?.let { DeclarationHead.text(it, clause) } }
                .getOrElse { if (it is ProcessCanceledException) throw it else null }
                ?: nameElement.text
        return ClauseTarget(clause.containingFile, UseSymbols.nameRange(nameElement), presentation)
    }
}
