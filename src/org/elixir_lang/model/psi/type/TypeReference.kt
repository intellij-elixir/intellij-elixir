package org.elixir_lang.model.psi.type

import com.intellij.model.Symbol
import com.intellij.model.psi.PsiSymbolReference
import com.intellij.openapi.util.TextRange
import com.intellij.psi.PsiElement
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.declaration.CandidateSource
import org.elixir_lang.declaration.Feature
import org.elixir_lang.declaration.QualifiedModule
import org.elixir_lang.declaration.TypeFound
import org.elixir_lang.declaration.sourceFor
import org.elixir_lang.expander.ExpanderSource
import org.elixir_lang.model.psi.function.NavigationOnlySymbol
import org.elixir_lang.model.psi.function.Placed
import org.elixir_lang.psi.UnqualifiedNoArgumentsCall
import org.elixir_lang.psi.Unquote
import org.elixir_lang.psi.call.Call
import org.elixir_lang.psi.call.qualification.Qualified
import org.elixir_lang.psi.scope.ancestorTypeSpec
import org.elixir_lang.structure_view.element.Type as TypeElement

@Suppress("UnstableApiUsage")
class TypeReference(
    private val call: Call,
    private val rangeInElement: TextRange
) : PsiSymbolReference {
    override fun getElement(): PsiElement = call

    override fun getRangeInElement(): TextRange = rangeInElement

    /**
     * The Symbols [call] names: a type the usage search doesn't find it to name is navigable only, as Find Usages and
     * rename would start from it and leave [call] out.
     */
    @RequiresReadLock
    override fun resolveReference(): Collection<Symbol> {
        val variables = resolveTypeVariableSymbols(call)
        if (variables.isNotEmpty()) return variables

        val source = sourceFor(Feature.SYMBOL_REFERENCES)
        val searching = sourceFor(Feature.FIND_USAGES_AND_RENAME)
        val symbols = types(call, source).mapNotNull(::symbol).distinct()
        // The expander's two values find the same types, and only one of them may expand a file while the user waits.
        if ((source is ExpanderSource) == (searching is ExpanderSource)) return symbols
        val searched by lazy { types(call, searching).mapNotNull(TypeSymbol::of) }

        return symbols.map { if (it is TypeSymbol && it !in searched) NavigationOnlySymbol(it) else it }
    }

    companion object {
        /** The [TypeSymbol]s of the types [call] names, as [source] finds them, each once; none for a type variable or a label. */
        @RequiresReadLock
        fun resolveSymbols(call: Call, source: CandidateSource): List<TypeSymbol> =
            if (isNamedTypeLabel(call) || resolveTypeVariableSymbols(call).isNotEmpty()) {
                emptyList()
            } else {
                types(call, source).mapNotNull(TypeSymbol::of).distinct()
            }

        /** The types [source] finds [call], no type variable, to name, in the module it holds where [call] is qualified. */
        @RequiresReadLock
        private fun types(call: Call, source: CandidateSource): List<TypeFound> {
            val name = call.functionName() ?: return emptyList()
            val arity = Unquote.arity(call)

            return if (call is Qualified) {
                when (val module = source.qualifiedModule(call)) {
                    is QualifiedModule.Held -> source.types(module, name, arity).found
                    is QualifiedModule.Absent, QualifiedModule.Unknown -> emptyList()
                }
            } else {
                source.localTypes(call, name, arity).found
            }
        }

        /** What [type] opens as: with no [TypeSymbol], as one a `quote` writes has none, its written name. */
        @RequiresReadLock
        private fun symbol(type: TypeFound): Symbol? =
            TypeSymbol.of(type) ?: (type.element as? Call)?.let(TypeElement::nameIdentifier)?.let(::Placed)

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
    }
}
