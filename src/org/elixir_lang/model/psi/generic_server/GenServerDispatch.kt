package org.elixir_lang.model.psi.generic_server

import com.intellij.openapi.progress.ProcessCanceledException
import com.intellij.openapi.progress.ProgressManager
import com.intellij.psi.PsiElement
import com.intellij.psi.ResolveState
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.code_insight.attributeValue
import org.elixir_lang.model.psi.function.UseSymbols
import org.elixir_lang.model.psi.module.ModuleReference
import org.elixir_lang.navigation.DeclarationHead
import org.elixir_lang.psi.ArgumentPlace
import org.elixir_lang.psi.ArgumentPlaces
import org.elixir_lang.psi.CallDefinitionClause
import org.elixir_lang.psi.Destructure
import org.elixir_lang.psi.ElixirAtom
import org.elixir_lang.psi.Given
import org.elixir_lang.psi.Modular
import org.elixir_lang.psi.Module
import org.elixir_lang.psi.QualifiableAlias
import org.elixir_lang.psi.Takes
import org.elixir_lang.psi.UnqualifiedNoArgumentsCall
import org.elixir_lang.psi.__MODULE__
import org.elixir_lang.psi.__module__.currentModularAt
import org.elixir_lang.psi.call.Call
import org.elixir_lang.psi.call.SyntacticCall
import org.elixir_lang.psi.call.name.Module.KERNEL
import org.elixir_lang.psi.impl.ModuleName
import org.elixir_lang.psi.impl.call.CallImpl
import org.elixir_lang.psi.impl.call.confirms
import org.elixir_lang.psi.impl.call.finalArguments
import org.elixir_lang.psi.impl.moduleName
import org.elixir_lang.psi.impl.quotedAtomValue
import org.elixir_lang.psi.impl.stripAccessExpressionAndParentheses
import org.elixir_lang.psi.reached
import org.elixir_lang.reference.resolver.Module as ModuleResolver
import org.elixir_lang.structure_view.element.Delegation

/**
 * Whether a clause's parameter [takes] the value a call gives it, whether the clause [runs] for it, and whether the
 * parameter [writes] it.
 */
internal class ClauseAnswer(val takes: Takes, val runs: Takes, val writes: Boolean)

/**
 * Resolves GenServer / `Process` message send sites to the handler clauses of the enclosing module that the message, an
 * atom, reaches.
 *
 * Supported dispatch trios, the message being each send's second argument, a piped value its first:
 * - `GenServer.call/2..3`       -> `handle_call/3`
 * - `GenServer.cast/2`          -> `handle_cast/2`
 * - `send/2`, `Process.send/3`  -> `handle_info/2`
 * - `Process.send_after/3..4`   -> `handle_info/2`
 */
internal object GenServerDispatch {
    private const val GEN_SERVER = "GenServer"
    private const val PROCESS = "Process"

    /** The index of a handler's message among its arguments. */
    private const val MESSAGE = 0

    /** The handler a send reaches, and whether it goes [toProcess], which may be no `GenServer`. */
    private data class Dispatch(val handlerName: String, val handlerArity: Int, val toProcess: Boolean)

    /**
     * Each handler clause the message [atom] may run in the module around it; none where [atom] is no message of a
     * supported send. A clause that doesn't write [atom] is left out where the send goes to another server, or to a
     * process that isn't known to be the module's own.
     */
    @RequiresReadLock
    fun handlerTargetsForRequestAtom(atom: ElixirAtom): List<ClauseTarget> {
        val (sendCall, dispatch) = enclosingSendSite(atom) ?: return emptyList()
        val message = sendCall.finalArguments()?.getOrNull(if (CallImpl.hasPrimaryPipe(sendCall)) 0 else 1) ?: return emptyList()
        if (Destructure.matched(message).none { it === atom }) return emptyList()

        val messageName = quotedAtomValue(atom) ?: return emptyList()
        val module = Module.enclosing(sendCall.parent) ?: return emptyList()

        val server = server(SyntacticCall.firstPrimaryArgument(sendCall), module)

        return clausesReached(
            Modular.callDefinitionClauseCallSequence(module),
            dispatch.handlerName,
            dispatch.handlerArity,
            MESSAGE,
            Given.atom(messageName),
            onlyWriting = if (dispatch.toProcess) server != Server.THIS_MODULES else server == Server.ANOTHERS,
        ).mapNotNull(::targetFor)
    }

    /**
     * The clauses of [name]/[arity] among [clauses] that a call whose argument at [index] is [given] may run, in order, up
     * to the first that surely does. With [onlyWriting], a clause that doesn't write [given] is as if it weren't there.
     * A `defdelegate` among [clauses] is taken to be of [name]/[arity], and takes any argument.
     */
    @RequiresReadLock
    internal fun clausesReached(
        clauses: Sequence<Call>,
        name: String,
        arity: Int,
        index: Int,
        given: Given,
        onlyWriting: Boolean,
    ): List<Call> =
        clauses.toList().reached { clause ->
            val answer =
                if (Delegation.`is`(clause)) {
                    ClauseAnswer(Takes.SURELY, Destructure.runs(clause, emptyList()) { Takes.SURELY }, writes = false)
                } else {
                    clauseMatches(clause, name, arity, index, given)
                }

            answer?.takeIf { it.writes || !onlyWriting }?.runs ?: Takes.CANT
        }

    /** Whose process a send's first argument names. */
    private enum class Server { THIS_MODULES, ANOTHERS, NOT_KNOWN }

    /**
     * The process [receiver] names, a send's first argument in [module]; an attribute's is the one it is set to. For a
     * send in a `quote`, `self()` and `__MODULE__` are its caller's.
     */
    @RequiresReadLock
    private fun server(receiver: PsiElement?, module: Call): Server {
        val written = receiver?.stripAccessExpressionAndParentheses() ?: return Server.NOT_KNOWN

        return when (val named = attributeValue(written)?.stripAccessExpressionAndParentheses() ?: written) {
            is ElixirAtom -> moduleName(named)?.let { server(named, it, module) } ?: Server.NOT_KNOWN
            is QualifiableAlias -> server(named, ModuleResolver.writtenName(named), module)
            is Call -> when {
                !isSelf(named) && !__MODULE__.`is`(named) -> Server.NOT_KNOWN
                currentModularAt(written) == module -> Server.THIS_MODULES
                else -> Server.ANOTHERS
            }
            else -> Server.NOT_KNOWN
        }
    }

    /** The process that [named], an alias or an atom of the module [name], names in [module]. */
    @RequiresReadLock
    private fun server(named: PsiElement, name: ModuleName, module: Call): Server =
        if (ModuleReference.declarations(named, name).any { it.isValidResult && it.element == module }) {
            Server.THIS_MODULES
        } else {
            Server.ANOTHERS
        }

    /** Whether [call] is `self()`, which without its parentheses is a variable. */
    @RequiresReadLock
    private fun isSelf(call: Call): Boolean = call !is UnqualifiedNoArgumentsCall<*> && calls(call, KERNEL, "self", 0)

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
        calls(call, GEN_SERVER, "call", 2) || calls(call, GEN_SERVER, "call", 3) -> Dispatch("handle_call", 3, toProcess = false)
        calls(call, GEN_SERVER, "cast", 2) -> Dispatch("handle_cast", 2, toProcess = false)
        calls(call, PROCESS, "send", 3) -> Dispatch("handle_info", 2, toProcess = true)
        calls(call, PROCESS, "send_after", 3) || calls(call, PROCESS, "send_after", 4) -> Dispatch("handle_info", 2, toProcess = true)
        calls(call, KERNEL, "send", 2) -> Dispatch("handle_info", 2, toProcess = true)
        else -> null
    }

    private fun calls(call: Call, module: String, name: String, arity: Int): Boolean =
        call.isCalling(module, name, arity) && confirms(call, module, name, arity)

    /**
     * How [clause] takes a call of [name]/[arity] whose argument at [index] is [given]; `null` where it is no clause of
     * that function, as a head without a body is not. It may take one whose parameter can't be told ([ArgumentPlaces]).
     */
    @RequiresReadLock
    internal fun clauseMatches(clause: Call, name: String, arity: Int, index: Int, given: Given): ClauseAnswer? {
        if (CallDefinitionClause.nameArityInterval(clause, ResolveState.initial())?.name != name) return null
        if (CallDefinitionClause.capabilities(clause)?.quotesArguments == true) return null
        if (!clause.hasDoBlockOrKeyword()) return null
        val places = ArgumentPlaces.of(clause, arity) ?: return null
        val parameters = ArgumentPlaces.parameters(clause)
        val parameter = parameters.getOrNull(places.indexOf(ArgumentPlace.Argument(index)))

        if (parameter == null && ArgumentPlace.NotTold !in places) return ClauseAnswer(Takes.CANT, Takes.CANT, writes = false)

        val held = parameters.zip(places) { each, place ->
            each to when (place) {
                is ArgumentPlace.Argument -> if (each === parameter) given else Given.Unknown
                is ArgumentPlace.Defaulted -> place.value?.let(Destructure::literal)?.let(Given::Literal) ?: Given.Unknown
                ArgumentPlace.NotTold -> Given.Unknown
            }
        }

        return ClauseAnswer(
            takes = parameter?.let { Destructure.takes(it, given) } ?: Takes.MAY,
            runs = ArgumentPlaces.runs(clause, places, held) { Takes.MAY },
            writes = parameter != null && written(parameter, given) != null,
        )
    }

    /** The atom [given] where [parameter], any default of its own aside, is it or matches it with `=`. */
    @RequiresReadLock
    internal fun written(parameter: PsiElement, given: Given): PsiElement? =
        Destructure.matched(Destructure.withoutDefault(parameter)).firstOrNull { Destructure.literal(it)?.let(Given::Literal) == given }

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
