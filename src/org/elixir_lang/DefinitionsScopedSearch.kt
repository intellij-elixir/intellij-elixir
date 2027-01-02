package org.elixir_lang

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.QueryExecutorBase
import com.intellij.openapi.application.ReadAction
import com.intellij.openapi.progress.ProgressManager
import com.intellij.psi.PsiElement
import com.intellij.psi.ResolveState
import com.intellij.psi.SmartPointerManager
import com.intellij.psi.search.searches.DefinitionsScopedSearch
import com.intellij.util.Processor
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.beam.psi.CallDefinition as BeamCallDefinition
import org.elixir_lang.beam.psi.Module as BeamModule
import org.elixir_lang.beam.psi.impl.ModuleElementImpl
import org.elixir_lang.declaration.Declaration
import org.elixir_lang.declaration.Feature
import org.elixir_lang.declaration.Resolved
import org.elixir_lang.declaration.Use
import org.elixir_lang.model.psi.alias.AliasSymbol
import org.elixir_lang.model.psi.protocol.ProtocolImplementation
import org.elixir_lang.psi.CallDefinitionClause
import org.elixir_lang.psi.CallDefinitionClause.enclosingModularMacroCall
import org.elixir_lang.psi.DefinitionDeclaration
import org.elixir_lang.psi.Protocol
import org.elixir_lang.psi.QualifiableAlias
import org.elixir_lang.psi.call.Call
import org.elixir_lang.psi.impl.declaringModuleCall
import org.elixir_lang.psi.impl.referredModulars
import org.elixir_lang.psi.outerMostQualifiableAlias
import java.util.concurrent.Callable

internal class DefinitionsScopedSearch :
    QueryExecutorBase<PsiElement, DefinitionsScopedSearch.SearchParameters>() {
    /**
     * In the background a write restarts the search, so what it finds is handed on once it is over: the list Go to
     * Implementation shows can't be given an implementation twice.
     */
    override fun processQuery(
        queryParameters: DefinitionsScopedSearch.SearchParameters,
        consumer: Processor<in PsiElement>
    ) {
        if (ApplicationManager.getApplication().isReadAccessAllowed) return search(queryParameters, consumer)

        val found = ReadAction.nonBlocking(Callable {
            buildList {
                if (queryParameters.isQueryValid) {
                    search(queryParameters) { add(SmartPointerManager.createPointer(it)) }
                }
            }
        }).inSmartMode(queryParameters.project).executeSynchronously()

        for (pointer in found) {
            ProgressManager.checkCanceled()

            val next = ReadAction.computeBlocking<Boolean, RuntimeException> { pointer.element?.let(consumer::process) ?: true }
            if (!next) return
        }
    }

    @RequiresReadLock
    private fun search(queryParameters: DefinitionsScopedSearch.SearchParameters, consumer: Processor<in PsiElement>) {
        when (val element = queryParameters.element) {
            // Only the searched call can be a use: a modular an alias names is a declaration.
            is Call -> processQuery(element, consumer, uses = true)
            is QualifiableAlias -> processQuery(element, consumer)
        }
    }

    private fun processQuery(qualifiableAlias: QualifiableAlias, consumer: Processor<in PsiElement>) {
        ProgressManager.checkCanceled()
        val outerMostQualifiableAlias = qualifiableAlias.outerMostQualifiableAlias()
        // A declaration's name carries no reference, so it cannot resolve to its own declaration.
        val declaringModuleCall = declaringModuleCall(outerMostQualifiableAlias)

        if (declaringModuleCall != null) {
            processQuery(declaringModuleCall, consumer)
        } else {
            (AliasSymbol.modulesNamedAt(outerMostQualifiableAlias)
                ?: outerMostQualifiableAlias.referredModulars())
                .forEach { modular ->
                    processQuery(modular, consumer)
                }
        }
    }

    private fun processQuery(psiElement: PsiElement, consumer: Processor<in PsiElement>) {
        when (psiElement) {
            is Call -> processQuery(psiElement, consumer)
            is BeamModule -> processQuery(psiElement, consumer)
            is BeamCallDefinition -> processQuery(psiElement, consumer)
        }
    }

    private fun processQuery(callArgument: Call, consumer: Processor<in PsiElement>, uses: Boolean = false) {
        // "Go To Implementation" (Ctrl+Alt+B) resolves its source through the element-name path, which
        // lands on the *name-call head* of the clause (e.g. `perform()` inside `def perform()`), not on
        // the enclosing `CallDefinitionClause`. Since protocol-function names are owned by the Symbol
        // model, they carry no self-resolving reference to fall back on, so normalize the head call up to
        // its enclosing def clause before dispatching.
        val call = CallDefinitionClause.namedAt(callArgument)?.takeIf(Protocol::isHead) ?: callArgument

        when {
            Protocol.`is`(call) -> Protocol.processImplementations(call, consumer)
            CallDefinitionClause.`is`(call) -> processClause(call, consumer)
            uses -> processUse(call, consumer)
        }
    }

    private fun processClause(clause: Call, consumer: Processor<in PsiElement>) {
        enclosingModularMacroCall(clause)?.let { modularCall ->
            if (Protocol.`is`(modularCall)) {
                DefinitionDeclaration.of(clause, ResolveState.initial())?.let { member ->
                    processImplementers(modularCall, member, consumer)
                }
            } else {
                // A `.beam`'s decompiled clause pairs as the `.beam`'s definition it was decompiled from.
                (clause.getUserData(ModuleElementImpl.COMPILED_ELEMENT) as? BeamCallDefinition)?.let { processQuery(it, consumer) }
            }
        }
    }

    /** The implementations of what [use], a call, resolves to: a protocol's function, compiled or in source. */
    private fun processUse(use: Call, consumer: Processor<in PsiElement>) {
        val resolved = Use.of(use)
            ?.let { Resolved.projection(it, false, feature = Feature.IMPLEMENTATIONS) }
            ?.let { Resolved.results(it) }
            .orEmpty()

        for (result in resolved) {
            ProgressManager.checkCanceled()

            result.element.takeIf { result.isValidResult }?.let { processQuery(it, consumer) }
        }
    }

    private fun processQuery(moduleImpl: BeamModule, consumer: Processor<in PsiElement>) {
        if (Protocol.`is`(moduleImpl)) {
            Protocol.processImplementations(moduleImpl, consumer)
        }
    }

    private fun processQuery(callDefinitionImpl: BeamCallDefinition, consumer: Processor<in PsiElement>) {
        val moduleImpl = callDefinitionImpl.parent

        if (Protocol.`is`(moduleImpl)) {
            processImplementers(moduleImpl, callDefinitionImpl.declaration(), consumer)
        }
    }

    /** The definitions of every `defimpl` of [protocol] that implement [member]. */
    private fun processImplementers(protocol: PsiElement, member: Declaration, consumer: Processor<in PsiElement>) {
        val process = Processor<PsiElement> { defimpl ->
            ProgressManager.checkCanceled()

            var continueProcessing = true

            when (defimpl) {
                is Call ->
                    for (defimplChild in CallDefinitionClause.modularChildCalls(defimpl)) {
                        ProgressManager.checkCanceled()

                        if (DefinitionDeclaration.of(defimplChild, ResolveState.initial())
                                ?.let { ProtocolImplementation.implementedBy(member, it) } == true &&
                            !consumer.process(defimplChild)
                        ) {
                            continueProcessing = false
                            break
                        }
                    }

                is BeamModule ->
                    for (callDefinition in defimpl.callDefinitions()) {
                        ProgressManager.checkCanceled()

                        if (ProtocolImplementation.implementedBy(member, callDefinition.declaration()) &&
                            !consumer.process(callDefinition)
                        ) {
                            continueProcessing = false
                            break
                        }
                    }
            }

            continueProcessing
        }

        when (protocol) {
            is Call -> Protocol.processImplementations(protocol, process)
            is BeamModule -> Protocol.processImplementations(protocol, process)
        }
    }
}
