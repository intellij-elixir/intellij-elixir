package org.elixir_lang.model.psi.route

import com.intellij.model.Symbol
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.declaration.Feature
import org.elixir_lang.declaration.RouteArgument
import org.elixir_lang.declaration.sourceFor
import org.elixir_lang.model.psi.atom.runsInModuleBody
import org.elixir_lang.model.psi.module.ModuleReference
import org.elixir_lang.psi.ElixirAtom
import org.elixir_lang.psi.call.Call

/**
 * What the action of a `live` Phoenix route leads to. [org.elixir_lang.declaration.Use.atom] has a controller's, which
 * Phoenix calls by its name.
 */
@Suppress("UnstableApiUsage")
internal object RouteAction {
    /**
     * Where the LiveViews of the `live` routes made of [atom] [read] it, navigable only: they name no function by it, so
     * Find Usages and Rename don't start from one.
     */
    @RequiresReadLock
    fun functions(atom: ElixirAtom): List<Symbol> {
        if (!runsInModuleBody(atom)) return emptyList()

        return sourceFor(Feature.SYMBOL_REFERENCES).routeArguments(atom)
            .filter(RouteArgument::live)
            .flatMap { route -> route.action?.let { read(atom, route, it) }.orEmpty() }
            .distinct()
    }

    /** Where each copy of the LiveView of [route] reads [action], and where it doesn't, the `mount/3` that runs for it. */
    @RequiresReadLock
    private fun read(atom: ElixirAtom, route: RouteArgument, action: String): List<Symbol> {
        val liveViews = ModuleReference.declarations(atom, ModuleReference.moduleName(route.module)).mapNotNull { it.element as? Call }

        return liveViews.flatMap { liveView ->
            LiveAction.reads(liveView, action).ifEmpty { LiveAction.mounts(liveView, route.pathParams) }
        }
    }
}
