package org.elixir_lang.sdk.choice

import com.intellij.ide.util.projectWizard.WizardContext
import com.intellij.openapi.Disposable
import com.intellij.openapi.project.Project
import com.intellij.openapi.projectRoots.Sdk
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.testFramework.PlatformTestUtil
import junit.framework.TestCase.assertEquals
import junit.framework.TestCase.assertTrue
import org.elixir_lang.mix.project._import.Builder
import org.elixir_lang.mix.project._import.Provider
import org.elixir_lang.sdk.SdkFixtures
import org.elixir_lang.sdk.erlang_dependent.elixirInstall
import org.elixir_lang.sdk.erlang_dependent.install
import org.elixir_lang.tool_manager.ToolManagerOptIns
import org.elixir_lang.tool_manager.ToolManagerSettings
import org.elixir_lang.tool_manager.ToolManagerSettingsListener

/** The Mix import's first step in [context], as `Provider` builds it over [builder]. */
internal fun mixImportStep(context: WizardContext, builder: Builder): SdkRowsStep =
    object : Provider() {
        override fun doGetBuilder() = builder
    }.createSteps(context).first() as SdkRowsStep

/** What a wizard's rows give when its one module's row picks [sdk], with [optIns]. */
internal fun picking(sdk: Sdk, optIns: ToolManagerOptIns? = null): PlannedSdks =
    PlannedSdks(null, mapOf(PlannedModule("picked", null) to RowPick.Own(sdk)), sdk, optIns)

/** Shows the step, picks the Elixir SDK named [name] in each module's row, and presses Next. */
internal fun SdkRowsStep.pickAndNext(name: String) {
    updateStep()
    for (row in sdkRows.moduleRows) row.pick(name)
    assertTrue(next())
}

/** Shows the step, waits until every row holds the tool manager's entry, ticks its [environment] if set, and presses Next. */
internal fun SdkRowsStep.takeTheEntry(environment: Boolean = false) {
    updateStep()
    SdkFixtures.waitUntil("the rows hold the entry") { sdkRows.rows.all { it.holdsEntry } }
    if (environment) component.waitFor(ENVIRONMENT).doClick()
    assertTrue(next())
}

/** Fails unless [project] saved [manager] and its environment as its choice, in the one change [heard] holds. */
internal fun assertSavedOnce(project: Project, manager: FakeToolManager, heard: List<*>) {
    SdkFixtures.waitUntil("the tool manager is saved") { heard.isNotEmpty() }
    PlatformTestUtil.dispatchAllInvocationEventsInIdeEventQueue()
    assertEquals("changes", 1, heard.size)
    assertEquals(listOf(true, manager.name, true), toolManagerState(project).choice())
}

/** Fails if a change of the tool manager's settings is in [heard], or on its way. */
internal fun assertSavedNothing(heard: List<*>) {
    PlatformTestUtil.dispatchAllInvocationEventsInIdeEventQueue()
    assertEquals("changes", 0, heard.size)
}

/** What [record] reads each time [project]'s tool manager settings publish a change, until [disposable] goes. */
internal fun <T> settingsChanges(project: Project, disposable: Disposable, record: () -> T): List<T> =
    mutableListOf<T>().also { heard ->
        project.messageBus.connect(disposable)
            .subscribe(ToolManagerSettings.SETTINGS_CHANGED_TOPIC, ToolManagerSettingsListener { heard += record() })
    }

/** An Erlang SDK named [name] in the table at a new home the VFS knows, removed with [disposable]. */
internal fun erlangForNext(name: String, disposable: Disposable): Sdk {
    // Next refuses an Erlang home the VFS doesn't know, and a heavy test's new directories are unknown until refreshed.
    val home = install("27", "27.3.4").also { LocalFileSystem.getInstance().refreshAndFindFileByPath(it) }
    return SdkFixtures.register(SdkFixtures.erlangSdk(name, home), disposable)
}

/** An Elixir SDK named [elixirName] in the table, paired with an [erlangForNext] named [erlangName], both removed with [disposable]. */
internal fun pairedForNext(elixirName: String, erlangName: String, disposable: Disposable): Sdk {
    val elixir = SdkFixtures.register(SdkFixtures.elixirSdk(elixirName, elixirInstall("1.18.4", "27")), disposable)
    return SdkFixtures.commitPairing(elixir, erlangForNext(erlangName, disposable))
}
