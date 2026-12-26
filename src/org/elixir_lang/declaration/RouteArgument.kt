package org.elixir_lang.declaration

/**
 * A node written in a Phoenix router, as the argument it is of the route Phoenix made of it.
 *
 * @property module the atom text of the module the route goes to
 * @property action the atom text of the route's action where the node is the action, `null` where it is the module
 * @property live whether [module] is a `live` route's LiveView
 */
data class RouteArgument(val module: String, val action: String?, val live: Boolean)
