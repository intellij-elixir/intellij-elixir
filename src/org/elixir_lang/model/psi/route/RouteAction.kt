package org.elixir_lang.model.psi.route

import com.intellij.model.Symbol
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.declaration.Feature
import org.elixir_lang.declaration.Found
import org.elixir_lang.declaration.Resolved
import org.elixir_lang.declaration.RouteArgument
import org.elixir_lang.declaration.Use
import org.elixir_lang.declaration.isContract
import org.elixir_lang.declaration.sourceFor
import org.elixir_lang.model.psi.function.NavigationOnlySymbol
import org.elixir_lang.model.psi.function.UseSymbols
import org.elixir_lang.model.psi.module.ModuleReference
import org.elixir_lang.psi.ElixirAtom
import org.elixir_lang.psi.__module__.innermostQuoteOrModular
import org.elixir_lang.psi.call.SyntacticCall
import org.elixir_lang.psi.scope.call_definition_clause.DeclaringForm

/** The action a Phoenix route names by an atom. */
@Suppress("UnstableApiUsage")
internal object RouteAction {
    /** What Phoenix calls an action with: the `conn` and its params. */
    private const val ARITY = 2

    /**
     * Each clause of the actions the controller routes made of [atom] call, navigable only: no usage search lists a
     * route's action, so Find Usages and Rename don't start from one.
     */
    @RequiresReadLock
    fun functions(atom: ElixirAtom): List<Symbol> =
        if (mayBeRoutes(atom)) {
            sourceFor(Feature.SYMBOL_REFERENCES).routeArguments(atom)
                .filterNot(RouteArgument::live)
                .flatMap { route -> route.action?.let { reached(atom, route.module, it) }.orEmpty() }
                // One macro may define the action in several controllers a loop routes to.
                .distinctBy(Found::element)
                .flatMap { found -> UseSymbols.symbols(found, ARITY).map(::NavigationOnlySymbol).ifEmpty { UseSymbols.placed(found) } }
        } else {
            emptyList()
        }

    /**
     * Whether a route may be made of [atom], read without expanding its file, as asking for its routes does: it runs in a
     * module's body, and not in completion's copy of a file.
     */
    @RequiresReadLock
    private fun mayBeRoutes(atom: ElixirAtom): Boolean {
        val file = atom.containingFile

        return file.originalFile === file &&
            innermostQuoteOrModular(atom, SyntacticCall::of) != null &&
            DeclaringForm.enclosing(atom) == null
    }

    /**
     * What [action] names in [module], as `apply(module, action, [conn, params])` reaches it. The link from one
     * declaration of [module] reaches what each of them defines.
     */
    @RequiresReadLock
    private fun reached(atom: ElixirAtom, module: String, action: String): List<Found> {
        val controller = ModuleReference.declarations(atom, ModuleReference.moduleName(module))
            .firstNotNullOfOrNull { it.element }
            ?: return emptyList()

        return Resolved
            .step(Use.link(atom, controller, action, ARITY), incompleteCode = false) { found ->
                val declaration = found.candidate.declaration

                !isContract(found) && found.candidate.reach.remotelyReaches(declaration.capabilities, runtime = true)
            }
            .map { it.found }
            .filter { it.candidate.applicability.admitted }
    }
}
