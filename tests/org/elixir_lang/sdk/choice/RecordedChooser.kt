package org.elixir_lang.sdk.choice

import com.intellij.openapi.Disposable
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.CommonDataKeys
import com.intellij.openapi.actionSystem.PlatformCoreDataKeys
import com.intellij.openapi.actionSystem.impl.SimpleDataContext
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.module.Module
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Disposer
import com.intellij.platform.eel.provider.getEelDescriptor
import com.intellij.testFramework.TestActionEvent
import com.intellij.testFramework.replaceService
import junit.framework.TestCase.assertEquals
import org.elixir_lang.sdk.elixir.SdkSettingsOpener
import org.elixir_lang.sdk.elixir.SettingsPage
import java.awt.Component

/**
 * What the chooser was asked for, over what, the row it focused and whether it opened on the pins, and the settings pages
 * opened, until [disposable] goes. It is cancelled, or, given [pick], picks that Elixir SDK in the row of every module
 * asked for and presses OK.
 */
@Suppress("UnstableApiUsage") // Project.getEelDescriptor is experimental.
internal class RecordedChooser(disposable: Disposable, var pick: String? = null) {
    val chooserAsked = mutableListOf<List<Module>>()
    val chooserParents = mutableListOf<Component?>()
    val chooserFocused = mutableListOf<Module?>()
    val chooserPinsFirst = mutableListOf<Boolean>()
    val settingsOpened = mutableListOf<Pair<Project?, SettingsPage>>()

    init {
        val application = ApplicationManager.getApplication()
        val chooser = SdkChoice { project, modules, parent, focus, pinsFirst, umbrellaRoots ->
            chooserAsked += modules
            chooserParents += parent
            chooserFocused += focus
            chooserPinsFirst += pinsFirst
            pick?.let { name ->
                SdkRowsDialog(project, project.getEelDescriptor(), umbrellaRoots, null, modules, focus, pinsFirst).run {
                    Disposer.register(disposable, this.disposable)
                    for (row in sdkRows.moduleRows) if (row.module in modules) row.pick(name)
                    clickOk()
                    answer
                }
            }
        }
        application.replaceService(SdkChoice::class.java, chooser, disposable)
        application.replaceService(SdkSettingsOpener::class.java, object : SdkSettingsOpener {
            override fun open(event: AnActionEvent, page: SettingsPage) {
                settingsOpened += event.project to page
            }

            override fun targetName(): String = "Recorded"
        }, disposable)
    }

    fun assertChooserAskedFor(module: Module) {
        assertEquals(listOf(listOf(module)), chooserAsked)
        assertEquals("no settings opened", emptyList<Pair<Project?, SettingsPage>>(), settingsOpened)
    }
}

/** An event for [action] in [project], with [module] as the context's module. */
internal fun moduleEvent(action: AnAction, project: Project, module: Module?): AnActionEvent {
    val context = SimpleDataContext.builder()
        .add(CommonDataKeys.PROJECT, project)
        .add(PlatformCoreDataKeys.MODULE, module)
        .build()
    return TestActionEvent.createTestEvent(action, context)
}
