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
import org.elixir_lang.psi.Protocol
import org.elixir_lang.psi.call.Call
import org.elixir_lang.psi.call.qualification.Qualified
import org.elixir_lang.psi.scope.ancestorTypeSpec
import org.elixir_lang.psi.scope.type.MultiResolve
import org.elixir_lang.reference.resolver.Module as ModuleResolver
import org.elixir_lang.structure_view.element.Type as TypeElement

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
            resolveUnqualified(call).filter(ResolveResult::isValidResult).any { declaresType(it.element) }

        /** Whether [element], which the type walk found, declares the type and not a variable. */
        @RequiresReadLock
        fun declaresType(element: PsiElement?): Boolean =
            element is BeamTypeDefinition || element is Call && (TypeElement.`is`(element) || Protocol.`is`(element))

        /**
         * The type variables [call] names, of those the typespec around it declares ([TypeVariables]): one with no
         * qualifier and no arguments, `t()` included, that isn't a label. `t` is the variable where a type `t/0` exists too.
         */
        @RequiresReadLock
        fun resolveTypeVariableSymbols(call: Call): List<TypeVariableSymbol> {
            if (call is Qualified || call.resolvedFinalArity() != 0 || isNamedTypeLabel(call)) return emptyList()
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
