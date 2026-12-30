package org.elixir_lang.declaration

/**
 * A node written in a Phoenix router, as the argument it is of the route Phoenix made of it.
 *
 * @property module the atom text of the module the route goes to
 * @property action the atom text of the route's action where the node is the action, `null` where it is the module
 * @property live whether [module] is a `live` route's LiveView
 * @property pathParams the names of the dynamic parts of a `live` route's path where the node is its action, otherwise empty
 */
data class RouteArgument(val module: String, val action: String?, val live: Boolean, val pathParams: Set<String> = emptySet())

/** The modules the routes made of a node go to, where the node is their module and not their action, which may be an alias too. */
fun Set<RouteArgument>.routedModules(): Set<String> = filter { it.action == null }.mapTo(HashSet(), RouteArgument::module)
