package org.elixir_lang.model.psi.type

import com.intellij.model.Symbol
import com.intellij.model.psi.PsiSymbolReference
import com.intellij.openapi.util.TextRange
import com.intellij.psi.PsiElement
import com.intellij.psi.ResolveResult
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.beam.psi.TypeDefinition as BeamTypeDefinition
import org.elixir_lang.declaration.CandidateSource
import org.elixir_lang.declaration.Feature
import org.elixir_lang.declaration.QualifiedModule
import org.elixir_lang.declaration.sourceFor
import org.elixir_lang.psi.UnqualifiedNoArgumentsCall
import org.elixir_lang.psi.call.Call
import org.elixir_lang.psi.call.qualification.Qualified
import org.elixir_lang.psi.scope.ancestorTypeSpec
import org.elixir_lang.psi.scope.type.MultiResolve
import org.elixir_lang.reference.resolver.Module as ModuleResolver

@Suppress("UnstableApiUsage")
class TypeReference(
    private val call: Call,
    private val rangeInElement: TextRange
) : PsiSymbolReference {
    override fun getElement(): PsiElement = call

    override fun getRangeInElement(): TextRange = rangeInElement

    @RequiresReadLock
    override fun resolveReference(): Collection<Symbol> {
        val variables = resolveTypeVariableSymbols(call)

        return variables.ifEmpty { resolveSymbols(call, sourceFor(Feature.SYMBOL_REFERENCES)) }
    }

    companion object {
        /**
         * Resolves [call] to the [TypeSymbol]s of the types it names, each once: for a qualified [call], those [source]
         * finds in the module it holds; none for a type variable or a label; for any other, the `@type`/`@typep`/`@opaque`s in
         * scope, a decompiled
         * [BeamTypeDefinition]'s as its
         * [navigationElement][com.intellij.psi.PsiElement.getNavigationElement], the decompiled `.beam` mirror's `@type`.
         */
        @RequiresReadLock
        fun resolveSymbols(call: Call, source: CandidateSource): List<TypeSymbol> {
            if (isNamedTypeLabel(call)) return emptyList()

            if (call is Qualified) {
                val name = call.functionName() ?: return emptyList()

                return when (val module = source.qualifiedModule(call)) {
                    is QualifiedModule.Held ->
                        source.types(module, name, call.resolvedFinalArity()).found.mapNotNull(TypeSymbol::of).distinct()
                    is QualifiedModule.Absent, QualifiedModule.Unknown -> emptyList()
                }
            }

            if (resolveTypeVariableSymbols(call).isNotEmpty()) return emptyList()

            return resolveUnqualified(call)
                .asSequence()
                .filter(ResolveResult::isValidResult)
                .mapNotNull { it.element?.let(TypeSymbol::fromDeclaration) }
                .distinct()
                .toList()
        }

        /**
         * Whether the unqualified [call] names a type in scope. More lenient than [resolveSymbols]: it counts a decompiled
         * [BeamTypeDefinition] as a type on its own, without requiring the decompiled `.beam` mirror to expose a usable
         * `@type` [Call], so the inspection never false-flags a genuinely defined BEAM type even if its mirror cannot be
         * rendered.
         */
        @RequiresReadLock
        fun unqualifiedResolvesToType(call: Call): Boolean =
            resolveUnqualified(call).any(ResolveResult::isValidResult)

        /**
         * The type variables [call] names, of those the typespec around it declares ([TypeVariables]): only a bare name that
         * isn't a label names one. `t` is the variable where a type `t/0` exists too, and `t()` is always the type.
         */
        @RequiresReadLock
        fun resolveTypeVariableSymbols(call: Call): List<TypeVariableSymbol> {
            if (call !is UnqualifiedNoArgumentsCall<*> || isNamedTypeLabel(call)) return emptyList()
            val name = call.functionName() ?: return emptyList()

            return call.ancestorTypeSpec()
                ?.let(TypeVariables::declaredBy)
                .orEmpty()
                .filter { TypeVariableSymbol.variableName(it) == name }
                .mapNotNull(TypeVariableSymbol::fromDeclaration)
        }

        @RequiresReadLock
        private fun resolveUnqualified(call: Call): List<ResolveResult> =
            call.functionName()?.let { name ->
                val arity = call.resolvedFinalArity()
                val inScope = MultiResolve.resolveResults(name, arity, false, call)
                if (inScope.any(ResolveResult::isValidResult) ||
                    TypeBuiltins.BUILTIN_ARITY_BY_NAME[name]?.contains(arity) != true
                ) {
                    inScope
                } else {
                    inScope + resolveBuiltin(call, name, arity)
                }
            } ?: emptyList()

        @RequiresReadLock
        private fun resolveBuiltin(entrance: PsiElement, name: String, arity: Int): List<ResolveResult> =
            ModuleResolver
                .resolvePreferred(entrance, org.elixir_lang.Module.indexName("erlang"), incompleteCode = false, inScope = false)
                .flatMap { MultiResolve.resolveResults(name, arity, false, it.element) }
    }
}
