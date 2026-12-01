package org.elixir_lang.tool_manager

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import org.elixir_lang.tool_manager.mise.MiseToolManager

/**
 * Every built-in [ElixirToolManager], in the order the chooser asks them for pins, using the first answer per folder.
 *
 * To add a new built-in tool manager, add it here. One that applies an environment to the processes the plugin
 * starts also goes in [org.elixir_lang.jps.shared.tool_manager.builtInToolManagerEnvironments], which the JPS build
 * reads too.
 *
 * A test replaces the service with one built from its own list. A light service's class must be final.
 */
@Service
class BuiltInToolManagers(val all: List<ElixirToolManager>) {
    constructor() : this(listOf(MiseToolManager()))

    /** The tool manager whose [ElixirToolManager.name] is [name], when one is registered. */
    fun named(name: String?): ElixirToolManager? = all.firstOrNull { it.name == name }

    companion object {
        fun getInstance(): BuiltInToolManagers = ApplicationManager.getApplication().service()
    }
}
