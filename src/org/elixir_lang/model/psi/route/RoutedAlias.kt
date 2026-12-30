package org.elixir_lang.model.psi.route

import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.Module
import org.elixir_lang.declaration.Feature
import org.elixir_lang.expander.LexicalAliases
import org.elixir_lang.model.psi.atom.runsInModuleBody
import org.elixir_lang.psi.QualifiableAlias
import org.elixir_lang.reference.resolver.Module as ModuleResolver

/** The modules Phoenix routes made of [alias] go to: none is asked for where none can be made. */
@RequiresReadLock
internal fun routedNames(alias: QualifiableAlias): List<String> =
    if (runsInModuleBody(alias)) {
        ModuleResolver.routedNames(alias, Feature.FIND_USAGES_AND_RENAME).map { it.name }
    } else {
        emptyList()
    }

/** Whether a Phoenix route made of [alias] goes to another module than [module], the one the aliases in lexical scope make it. */
@RequiresReadLock
internal fun isRoutedElsewhere(alias: QualifiableAlias, module: String): Boolean = routedNames(alias).any { it != module }

/**
 * What Phoenix puts in front of the module that the aliases in lexical scope make [alias], for a route made of it:
 * `DemoWeb.` for `PageController` in `scope "/", DemoWeb`, and nothing where no route is. `null` where the module the route
 * goes to doesn't end with that module.
 */
@RequiresReadLock
internal fun routePrefix(alias: QualifiableAlias): String? {
    val routed = routedNames(alias).firstOrNull() ?: return ""
    val written = LexicalAliases.named(alias)?.module?.let(Module::indexName) ?: return null

    return routed.removeSuffix(written).takeIf { it != routed && (it.isEmpty() || it.endsWith('.')) }
}
