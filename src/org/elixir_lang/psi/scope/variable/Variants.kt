package org.elixir_lang.psi.scope.variable

import com.intellij.codeInsight.completion.PrioritizedLookupElement
import com.intellij.codeInsight.lookup.LookupElement
import com.intellij.codeInsight.lookup.LookupElementBuilder
import com.intellij.psi.PsiNameIdentifierOwner
import com.intellij.psi.PsiNamedElement
import com.intellij.psi.ResolveState
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.model.psi.ElixirUsageQueries
import org.elixir_lang.psi.call.Call
import org.elixir_lang.psi.impl.ElixirPsiImplUtil
import org.elixir_lang.psi.impl.ProcessDeclarationsImpl.DECLARING_SCOPE
import org.elixir_lang.psi.impl.call.CallImpl
import org.elixir_lang.psi.putInitialVisitedElement
import org.elixir_lang.psi.scope.Variable
import org.elixir_lang.reference.Callable

class Variants : Variable() {
    private var lookupElementByName = mutableMapOf<String, LookupElement>()

    /**
     * Decides whether `match` matches the criteria being searched for.  All other [.execute] methods
     * eventually end here.
     *
     * @return `false`, as all variables should be found.  Prefix filtering will be done later by IDEA core.
     */
    override fun executeOnVariable(match: PsiNamedElement, state: ResolveState): Boolean {
        // a name met while reading a value is not a binding to offer; its binding, if any, is met on its own
        if (state.get(DECLARING_SCOPE) == false) return true
        // the name being typed is not offered as a binding of itself
        if (match == state.get(ElixirPsiImplUtil.ENTRANCE)) return true

        val declaration = match.reference?.resolve() ?: match
        val name = (declaration as? PsiNamedElement)?.name ?: match.name

        // Elixir never binds `_`.
        if (name != null && name != Callable.IGNORED) {
            // Dedup by name: a variable rebound in the same scope or shadowed across nested scopes has
            // multiple declaration sites, but the completion popup only shows the name, so each name
            // must appear once. `treeWalkUp` visits the nearest (innermost/shadowing) binding first,
            // so `computeIfAbsent` keeps that one as the navigation target.
            lookupElementByName.computeIfAbsent(name) {
                val written = (declaration as? PsiNameIdentifierOwner)?.nameIdentifier?.text ?: name

                LookupElementBuilder
                        .createWithSmartPointer(written, declaration)
                        .withLookupStrings(ElixirUsageQueries.lookupStrings(name, declaration))
                        .withRenderer(org.elixir_lang.code_insight.lookup.element_renderer.Variable(written))
            }
        }

        return true
    }

    private fun toList(): List<LookupElement> = lookupElementByName.values.toList()

    companion object {
        /** The priority that puts a variable below the functions, which have none. */
        private const val BELOW_FUNCTIONS = -1.0

        /**
         * The variables in scope at [entrance]. A variable can be piped into only to call it, as in `|> fun.()`, so there
         * they stand below the functions.
         */
        @RequiresReadLock
        fun lookupElementList(entrance: Call): List<LookupElement> {
            val variants = Variants()

            variants.walkUp(
                    entrance,
                    ResolveState
                            .initial()
                            .put(ElixirPsiImplUtil.ENTRANCE, entrance)
                            .putInitialVisitedElement(entrance)
            )

            return variants.toList().let { variables ->
                if (CallImpl.isPipedInto(entrance)) {
                    variables.map { PrioritizedLookupElement.withPriority(it, BELOW_FUNCTIONS) }
                } else {
                    variables
                }
            }
        }
    }
}
