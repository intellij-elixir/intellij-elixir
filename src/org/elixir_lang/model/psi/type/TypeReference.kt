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
        val typeSymbols = resolveSymbols(call, sourceFor(Feature.SYMBOL_REFERENCES))

        return typeSymbols.ifEmpty { resolveTypeVariableSymbols(call) }
    }

    companion object {
        /**
         * Resolves [call] to the [TypeSymbol]s of the types it names, each once: for a qualified [call], those [source]
         * finds in the module it holds; for any other, the `@type`/`@typep`/`@opaque`s in scope, a decompiled
         * [BeamTypeDefinition]'s as its
         * [navigationElement][com.intellij.psi.PsiElement.getNavigationElement], the decompiled `.beam` mirror's `@type`.
         */
        @RequiresReadLock
        fun resolveSymbols(call: Call, source: CandidateSource): List<TypeSymbol> {
            if (call is Qualified) {
                val name = call.functionName() ?: return emptyList()

                return when (val module = source.qualifiedModule(call)) {
                    is QualifiedModule.Held ->
                        source.types(module, name, call.resolvedFinalArity()).found.mapNotNull(TypeSymbol::of).distinct()
                    is QualifiedModule.Absent, QualifiedModule.Unknown -> emptyList()
                }
            }

            return resolveUnqualified(call)
                .asSequence()
                .filter(ResolveResult::isValidResult)
                .mapNotNull { it.element?.let(TypeSymbol::fromDeclaration) }
                .distinct()
                .toList()
        }

        /**
         * Whether [qualified] names a type of any of [modulars], used by the unresolvable-type inspection to decide
         * whether a name is a real type. More lenient than [resolveSymbols]: it counts a decompiled [BeamTypeDefinition]
         * as a type on its own, without requiring the decompiled `.beam` mirror to expose a usable `@type` [Call], so the
         * inspection never false-flags a genuinely defined BEAM type even if its mirror cannot be rendered.
         */
        @RequiresReadLock
        fun resolvesToType(qualified: Qualified, modulars: Set<PsiElement>): Boolean =
            anyType(resolveQualified(qualified, modulars))

        /** [resolvesToType] for an unqualified [call]. */
        @RequiresReadLock
        fun unqualifiedResolvesToType(call: Call): Boolean = anyType(resolveUnqualified(call))

        private fun anyType(resolved: List<ResolveResult>): Boolean =
            resolved
                .filter(ResolveResult::isValidResult)
                .any { declaresType(it.element) }

        /** Whether [element], which the type walk found, declares the type and not a variable. */
        @RequiresReadLock
        fun declaresType(element: PsiElement?): Boolean =
            element is BeamTypeDefinition || element is Call && (TypeElement.`is`(element) || Protocol.`is`(element))

        /**
         * Resolves an unqualified type name to the type variable(s) that declare it - a head parameter of an
         * enclosing `@type`/`@typep`/`@opaque` (e.g. `a` in `@type box(a) :: {:box, a}`) or a `@spec ... when`
         * binding. Qualified names can never be type variables, so they resolve to nothing here. Only consulted
         * when [resolveSymbols] finds no `@type` definition, so real types always win.
         */
        @RequiresReadLock
        fun resolveTypeVariableSymbols(call: Call): List<TypeVariableSymbol> {
            if (call is Qualified) return emptyList()
            val name = call.functionName() ?: return emptyList()

            return MultiResolve.resolveResults(name, call.resolvedFinalArity(), false, call)
                .filter(ResolveResult::isValidResult)
                .mapNotNull { it.element }
                .mapNotNull { TypeVariableSymbol.fromDeclaration(it) }
                .distinct()
        }

        @RequiresReadLock
        private fun resolveQualified(qualified: Qualified, modulars: Set<PsiElement>): List<ResolveResult> {
            val name = qualified.functionName() ?: return emptyList()
            val arity = qualified.resolvedFinalArity()

            return modulars.flatMap { MultiResolve.resolveResults(name, arity, false, it) }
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
