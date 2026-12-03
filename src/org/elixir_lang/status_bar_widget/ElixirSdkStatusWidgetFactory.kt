package org.elixir_lang.status_bar_widget

import com.intellij.openapi.diagnostic.debug
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.module.ModuleManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.wm.StatusBar
import com.intellij.openapi.wm.StatusBarWidget
import com.intellij.openapi.wm.StatusBarWidgetFactory
import kotlinx.coroutines.CoroutineScope
import org.elixir_lang.isElixirModule
import org.elixir_lang.settings.ElixirExperimentalSettings

private val LOG = logger<ElixirSdkStatusWidgetFactory>()

internal fun statusBarWidgetOn(): Boolean = ElixirExperimentalSettings.instance.state.enableStatusBarWidget

internal class ElixirSdkStatusWidgetFactory : StatusBarWidgetFactory {
    override fun getId(): String = ElixirEditorBasedSdkWidget.ID

    override fun getDisplayName(): String = "Elixir SDK Status"

    override fun isAvailable(project: Project): Boolean {
        if (!statusBarWidgetOn()) return false

        val hasElixirModule = ModuleManager.getInstance(project).modules.any { it.isElixirModule() }
        LOG.debug { "isAvailable called for project ${project.name}, returning $hasElixirModule" }
        return hasElixirModule
    }

    override fun canBeEnabledOn(statusBar: StatusBar): Boolean = statusBarWidgetOn()

    override fun createWidget(project: Project, scope: CoroutineScope): StatusBarWidget {
        LOG.debug { "Creating widget for project: ${project.name}" }
        return ElixirEditorBasedSdkWidget(project, scope)
    }

    // Mark this widget as configurable so users can enable/disable it
    override fun isConfigurable(): Boolean = true

    // if the experimental setting is enabled, make it so the widget immediately appears in the status bar
    override fun isEnabledByDefault(): Boolean = true
}
