package org.elixir_lang.model.psi.route

import com.intellij.model.Symbol
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.Module
import org.elixir_lang.declaration.Feature
import org.elixir_lang.declaration.Found
import org.elixir_lang.declaration.Resolved
import org.elixir_lang.declaration.RouteArgument
import org.elixir_lang.declaration.Use
import org.elixir_lang.declaration.isContract
import org.elixir_lang.declaration.sourceFor
import org.elixir_lang.model.psi.atom.runsInModuleBody
import org.elixir_lang.model.psi.function.UseSymbols
import org.elixir_lang.model.psi.module.ModuleReference
import org.elixir_lang.psi.ElixirAtom
import org.elixir_lang.psi.call.Call

/** What the action a Phoenix route names by an atom leads to. */
@Suppress("UnstableApiUsage")
internal object RouteAction {
    /** What Phoenix calls an action with: the `conn` and its params. */
    private const val ARITY = 2

    /**
     * Each clause of the actions the controller routes made of [atom] call, and where the LiveViews of its `live`
     * routes [read] it, navigable only: no usage search lists a route's action, so Find Usages and Rename don't start
     * from one.
     */
    @RequiresReadLock
    fun functions(atom: ElixirAtom): List<Symbol> {
        if (!runsInModuleBody(atom)) return emptyList()
        val (live, controllers) = sourceFor(Feature.SYMBOL_REFERENCES).routeArguments(atom).partition(RouteArgument::live)

        return UseSymbols.navigable(
            controllers.flatMap { route -> route.action?.let { reached(atom, route.module, it) }.orEmpty() }.map { it to ARITY },
        ) + live.flatMap { route -> route.action?.let { read(atom, route, it) }.orEmpty() }.distinct()
    }

    /** Where each copy of the LiveView of [route] reads [action], and where it doesn't, the `mount/3` that runs for it. */
    @RequiresReadLock
    private fun read(atom: ElixirAtom, route: RouteArgument, action: String): List<Symbol> {
        val liveViews = ModuleReference.declarations(atom, ModuleReference.moduleName(route.module)).mapNotNull { it.element as? Call }

        return liveViews.flatMap { liveView ->
            LiveAction.reads(liveView, action).ifEmpty { LiveAction.mounts(liveView, route.pathParams) }
        }
    }

    /**
     * What [action] names in [module], as `apply(module, action, [conn, params])` reaches it. The link from one
     * declaration of [module] reaches what each of them defines.
     */
    @RequiresReadLock
    private fun reached(atom: ElixirAtom, module: String, action: String): List<Found> {
        val controller = ModuleReference.declarations(atom, ModuleReference.moduleName(module))
            .firstNotNullOfOrNull { it.element }

        return Resolved
            .step(Use.link(atom, controller, action, ARITY, Module.indexName(module)), incompleteCode = false) { found ->
                val declaration = found.candidate.declaration

                !isContract(found) && found.candidate.reach.remotelyReaches(declaration.capabilities, runtime = true)
            }
            .map { it.found }
            .filter { it.candidate.applicability.admitted }
    }
}
