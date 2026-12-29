package org.elixir_lang.module

import com.intellij.openapi.application.EDT
import com.intellij.openapi.components.service
import com.intellij.openapi.module.Module
import com.intellij.openapi.module.ModuleManager
import com.intellij.openapi.project.ModuleListener
import com.intellij.openapi.project.Project
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.elixir_lang.util.ElixirCoroutineService

/** Whether [module] is in its project, not only in a model yet to be committed. */
internal fun isInProject(module: Module): Boolean =
    ModuleManager.getInstance(module.project).findModuleByName(module.name) === module

/**
 * Runs [action] once [modules] are in [project]: at once when they all are, and otherwise on the EDT, once any of the
 * others is added, as the module model holding them commits, and no modal dialog is open. A model disposed instead, on
 * Cancel, leaves the wait to end at the next module added, or with the project.
 */
internal fun onceInProject(project: Project, modules: Collection<Module>, action: () -> Unit) {
    val awaited = modules.filterNot(::isInProject)
    if (awaited.isEmpty()) {
        action()
        return
    }

    val scope = project.service<ElixirCoroutineService>().scope
    val connection = project.messageBus.connect(scope)
    connection.subscribe(ModuleListener.TOPIC, object : ModuleListener {
        override fun modulesAdded(project: Project, added: List<Module>) {
            if (added.any(awaited::contains)) {
                connection.disconnect()
                // This call is inside the commit's write action.
                @Suppress("ObsoleteDispatchersEdt") // [action] writes under the lock `Dispatchers.UI` lacks.
                scope.launch(Dispatchers.EDT) { action() }
            } else if (awaited.all(Module::isDisposed)) {
                connection.disconnect()
            }
        }
    })
}
