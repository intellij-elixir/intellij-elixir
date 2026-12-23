package org.elixir_lang.model.psi.protocol

import com.intellij.openapi.progress.ProgressManager
import com.intellij.psi.PsiElement
import com.intellij.psi.ResolveState
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.beam.psi.CallDefinition
import org.elixir_lang.beam.psi.Module as BeamModule
import org.elixir_lang.declaration.ArityKnowledge
import org.elixir_lang.declaration.Declaration
import org.elixir_lang.declaration.SameFunction
import org.elixir_lang.model.psi.function.FunctionSymbol
import org.elixir_lang.psi.CallDefinitionClause
import org.elixir_lang.psi.DefinitionDeclaration
import org.elixir_lang.psi.Implementation
import org.elixir_lang.psi.arityInterval
import org.elixir_lang.psi.call.Call

/**
 * Whether a definition in a `defimpl` implements a protocol function. A `defimpl` sets `@behaviour` to its protocol
 * and the protocol's functions are `def` callbacks, so the definition must be a public run-time function, whether
 * written as a clause or a `defdelegate`, with the member's name at an arity it covers. A macro member is implemented
 * by nothing.
 */
object ProtocolImplementation {
    /** [member] is a definition of the protocol itself, source or compiled. */
    fun implementedBy(member: Declaration, implementer: Declaration): Boolean =
        implementedBy(FunctionSymbol.isMacro(member.capabilities), implementer, implementer.sameFunction(member))

    fun implementedBy(member: ProtocolFunction, implementer: Declaration): Boolean =
        implementedBy(member.macro, implementer, implementer.sameFunction(member.name, ArityKnowledge.Exact(member.arity)))

    /**
     * The source protocol functions [implementer]'s definition, in a `defimpl`, implements: those of the protocol the
     * `defimpl` names, at the arities the definition has, which Go To lands on. Empty when it implements none, the
     * protocol does not resolve or it is compiled.
     */
    @RequiresReadLock
    fun membersImplementedBy(implementer: Call): List<ProtocolFunction> =
        implementedByDefinition(implementer).filterIsInstance<ImplementedMember.Source>().map { it.member }

    /**
     * The source protocol functions found and renamed with [implementer]'s definition, in a `defimpl`: every one that a
     * `def` it implements declares. A `def` with a default argument declares each arity it covers, so an implementation
     * of `f/2` is one of `f/1` too.
     */
    @RequiresReadLock
    fun membersOfImplementedDefs(implementer: Call): List<ProtocolFunction> =
        membersOfDefs(implementedByDefinition(implementer))

    /** Whether [implementer], a clause or `defdelegate` in a `defimpl`, itself implements a `def` that declares [member]. */
    @RequiresReadLock
    fun implementsDefOf(implementer: Call, member: ProtocolFunction): Boolean =
        member in membersOfDefs(implementedMembers(implementer, listOf(implementer)))

    @RequiresReadLock
    private fun membersOfDefs(implemented: List<ImplementedMember>): List<ProtocolFunction> =
        implemented
            .filterIsInstance<ImplementedMember.Source>()
            .map { it.element }
            .distinct()
            .flatMap(ProtocolFunction::fromClause)

    /** Where each protocol member [implementer]'s definition, in a `defimpl`, implements is defined, once each. */
    @RequiresReadLock
    fun memberElementsImplementedBy(implementer: Call): List<PsiElement> =
        implementedByDefinition(implementer).map { it.element }.distinct()

    /**
     * Whether [implementer], a clause or `defdelegate` in a `defimpl`, itself implements the member of the protocol the
     * `defimpl` names that is [name]`/`[arity], source or compiled. A compiled protocol has no [ProtocolFunction], so
     * this is what says a clause implements nothing for either.
     */
    @RequiresReadLock
    fun implementsMember(implementer: Call, name: String, arity: Int, macro: Boolean): Boolean =
        implementedMembers(implementer, listOf(implementer)).any {
            when (it) {
                is ImplementedMember.Source ->
                    it.member.name == name && it.member.arity == arity && it.member.macro == macro

                is ImplementedMember.Compiled ->
                    it.member.name == name &&
                        it.member.arity.arityInterval()?.contains(arity) == true &&
                        FunctionSymbol.isMacro(it.member.capabilities) == macro
            }
        }

    /**
     * A protocol member a definition in a `defimpl` implements, and where the member is defined: the `def` clause of a
     * source protocol, or the compiled protocol's call definition. A source clause with a default argument gives one
     * member per arity it covers, all at its one [element].
     */
    sealed interface ImplementedMember {
        val element: PsiElement

        class Source(val member: ProtocolFunction, override val element: Call) : ImplementedMember

        class Compiled(val member: Declaration, override val element: CallDefinition) : ImplementedMember
    }

    /** The members of its protocol that the definition [implementer] is a clause of implements. */
    @RequiresReadLock
    private fun implementedByDefinition(implementer: Call): List<ImplementedMember> =
        implementedMembers(implementer, FunctionSymbol.arityClauses(implementer))

    /** The members of the protocol of the `defimpl` around [implementer] that one of [clauses] implements. */
    @RequiresReadLock
    private fun implementedMembers(implementer: Call, clauses: List<Call>): List<ImplementedMember> {
        val declarations = clauses.mapNotNull { DefinitionDeclaration.of(it, ResolveState.initial()) }
        if (declarations.isEmpty()) return emptyList()
        val defimpl = CallDefinitionClause.enclosingModularMacroCall(implementer)?.takeIf { Implementation.`is`(it) }
            ?: return emptyList()
        return Implementation.protocols(defimpl).flatMap { protocol ->
            ProgressManager.checkCanceled()

            when (protocol) {
                is Call ->
                    CallDefinitionClause.modularChildCalls(protocol)
                        .filter { CallDefinitionClause.`is`(it) }
                        .flatMap { clause ->
                            ProtocolFunction.fromClause(clause)
                                .filter { member -> declarations.any { implementedBy(member, it) } }
                                .map { ImplementedMember.Source(it, clause) }
                        }

                is BeamModule ->
                    protocol.callDefinitions()
                        .filter { member -> declarations.any { implementedBy(member.declaration(), it) } }
                        .map { ImplementedMember.Compiled(it.declaration(), it) }

                else -> emptyList()
            }
        }
    }

    /** An arity not yet knowable implements nothing. */
    private fun implementedBy(macro: Boolean, implementer: Declaration, sameFunction: SameFunction): Boolean =
        !macro && implementer.capabilities.remoteCallable && sameFunction == SameFunction.YES
}
