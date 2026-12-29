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
import org.elixir_lang.psi.ElixirAtom
import org.elixir_lang.psi.Modular
import org.elixir_lang.psi.Module
import org.elixir_lang.psi.call.Call
import org.elixir_lang.psi.impl.call.confirms
import org.elixir_lang.psi.impl.call.finalArguments
import org.elixir_lang.psi.impl.quotedAtomValue
import org.elixir_lang.psi.impl.stripAccessExpression
import org.elixir_lang.psi.impl.stripAccessExpressionAndParentheses
import org.elixir_lang.structure_view.element.CallDefinitionHead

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

    private data class Dispatch(val handlerName: String, val handlerArity: Int)

    /**
     * Returns one [GenServerHandlerTarget] per handler clause whose atom matches [atom], or an empty list if [atom] is
     * not the message argument of a supported send site, or no handler matches.
     */
    @RequiresReadLock
    fun handlerTargetsForRequestAtom(atom: ElixirAtom): List<GenServerHandlerTarget> {
        val (sendCall, dispatch) = enclosingSendSite(atom) ?: return emptyList()
        val arguments = sendCall.finalArguments() ?: return emptyList()
        // The message is always the second argument (index 1) of the send site.
        if (arguments.size < 2 || arguments[1].stripAccessExpressionAndParentheses() !== atom) return emptyList()

        val messageName = quotedAtomValue(atom) ?: return emptyList()
        val module = Module.enclosing(sendCall.parent) ?: return emptyList()

        return Modular
            .callDefinitionClauseCallSequence(module)
            .filter { clause -> clauseMatches(clause, dispatch, messageName) }
            .mapNotNull { clause -> targetFor(clause) }
            .distinct()
            .toList()
    }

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

    @RequiresReadLock
    private fun clauseMatches(clause: Call, dispatch: Dispatch, messageName: String): Boolean {
        if (CallDefinitionClause.nameArityInterval(clause, ResolveState.initial())?.name != dispatch.handlerName) return false
        if (!FunctionSymbol.takes(clause, dispatch.handlerArity)) return false
        if (CallDefinitionClause.capabilities(clause)?.quotesArguments == true) return false
        val declaring = parameters(FunctionSymbol.arityClauses(clause).first()).map(PsiElement::getText)
        // The message is the first argument, which a default before it leaves to a later parameter.
        val position = ParameterText.positionsReaching(declaring, dispatch.handlerArity).firstOrNull() ?: return false
        val paramAtom = parameters(clause).getOrNull(position)?.stripAccessExpression() as? ElixirAtom ?: return false
        return quotedAtomValue(paramAtom) == messageName
    }

    @RequiresReadLock
    private fun parameters(clause: Call): List<PsiElement> =
        (CallDefinitionClause.head(clause)?.let(CallDefinitionHead::strip) as? Call)?.let(CallDefinitionHead::parameters)?.toList().orEmpty()

    @RequiresReadLock
    private fun targetFor(clause: Call): GenServerHandlerTarget? {
        val nameElement = CallDefinitionClause.nameIdentifier(clause) ?: return null
        val presentation =
            runCatching { CallDefinitionClause.declaration(clause, ResolveState.initial())?.let { DeclarationHead.text(it, clause) } }
                .getOrElse { if (it is ProcessCanceledException) throw it else null }
                ?: nameElement.text
        return GenServerHandlerTarget(clause.containingFile, UseSymbols.nameRange(nameElement), presentation)
    }
}
