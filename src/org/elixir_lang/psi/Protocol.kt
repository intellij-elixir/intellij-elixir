package org.elixir_lang.psi

import com.intellij.psi.PsiElement
import com.intellij.psi.ResolveState
import com.intellij.util.Processor
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.NameArity
import org.elixir_lang.beam.psi.Module as BeamModule
import org.elixir_lang.declaration.Feature
import org.elixir_lang.declaration.sourceFor
import org.elixir_lang.model.psi.function.UseSymbols
import org.elixir_lang.psi.call.Call
import org.elixir_lang.psi.call.SyntacticCall
import org.elixir_lang.psi.call.name.Function
import org.elixir_lang.psi.call.name.Module.KERNEL
import org.jetbrains.annotations.Contract

object Protocol {
    /** The type that `defprotocol` defines. */
    val DEFAULT_TYPE = NameArity("t", 0)

    @RequiresReadLock
    @JvmStatic
    fun `is`(call: Call): Boolean = `is`(SyntacticCall.of(call))

    @RequiresReadLock
    @JvmStatic
    fun `is`(call: SyntacticCall): Boolean =
        call.isCalling(KERNEL, Function.DEFPROTOCOL, 2) && Module.isDefiningClause(call) &&
            call.confirms(KERNEL, Function.DEFPROTOCOL, 2)

    fun `is`(moduleImpl: BeamModule): Boolean =
        moduleImpl.callDefinitions().any { callDefinitionImpl ->
            callDefinitionImpl.exportedName() == "__protocol__" && callDefinitionImpl.exportedArity(ResolveState.initial()) == 1
        }

    /**
     * Used so the Symbol model (the `ProtocolFunction` symbol) owns Find Usages / navigation for protocol
     * function names instead of the legacy `PsiReference`-based find-usages, which otherwise contributes a
     * redundant second target.
     */
    @RequiresReadLock
    @Contract(pure = true)
    fun isHead(element: PsiElement): Boolean =
        when (val module = CallDefinitionClause.namedAt(element)?.let(UseSymbols::linkModule)) {
            is Call -> `is`(module)
            is BeamModule -> `is`(module)
            else -> false
        }

    /**
     * Each `defimpl` that implements [defprotocol], a `defprotocol` or a protocol's `.beam` module, as the source for
     * [Feature.IMPLEMENTATIONS] pairs them.
     */
    @RequiresReadLock
    fun processImplementations(defprotocol: PsiElement, consumer: Processor<in PsiElement>) {
        sourceFor(Feature.IMPLEMENTATIONS).implementations(defprotocol, consumer)
    }
}
