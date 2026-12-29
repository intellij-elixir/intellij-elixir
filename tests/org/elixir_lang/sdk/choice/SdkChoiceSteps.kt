package org.elixir_lang.sdk.choice

import com.intellij.ide.util.projectWizard.WizardContext
import com.intellij.openapi.Disposable
import com.intellij.openapi.project.Project
import com.intellij.openapi.projectRoots.Sdk
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.platform.eel.EelDescriptor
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
import org.elixir_lang.trust.ProcessStart
import java.awt.Component
import java.nio.file.Path
import javax.swing.JComponent
import javax.swing.JPanel

/** A chooser's state in the open [project], over [folders]. */
internal fun inProjectState(project: Project, target: EelDescriptor?, folders: List<Path>): SdkChoiceState =
    SdkChoiceState(project, target, folders) { ProcessStart.InProject(project) }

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

/** Picks the Elixir SDK named [name] in the chooser's list. */
internal fun SdkChoicePanel.pickRow(name: String) = pick(state.entries.single { it.sdk.name == name })

/** Picks the Elixir SDK named [name] in the step's chooser. */
internal fun SdkChoiceStep.pick(name: String) = panel.pickRow(name)

/** Shows the step, picks the Elixir SDK named [name], and presses Next. */
internal fun SdkChoiceStep.pickAndNext(name: String) {
    updateStep()
    pick(name)
    validate()
    updateDataModel()
}

/** Shows the step, takes the tool manager's offer with its first box ticked, and [environment]'s, and presses Next. */
internal fun SdkChoiceStep.takeTheOfferInStep(environment: Boolean = false) {
    updateStep()
    component.takeTheOfferInStep(environment)
    validate()
    updateDataModel()
}

/** Takes the tool manager's offer in the chooser here with its first box ticked, and [environment]'s. */
internal fun JComponent.takeTheOfferInStep(environment: Boolean) {
    waitFor(OFFER).doClick()
    waitFor(IN_STEP).doClick()
    if (environment) waitFor(ENVIRONMENT).doClick()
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

/** What the chooser's tool manager check answers once it has run again over the chooser's folders. */
internal fun SdkChoicePanel.checked(): ToolManagerCheck? = state.checked(this)

/** What [SdkChoiceState.check] answers at [component]'s modality once it has run over the state's folders. */
internal fun SdkChoiceState.checked(component: Component = JPanel()): ToolManagerCheck? {
    var answered = false
    var answer: ToolManagerCheck? = null
    check(component) {
        answer = it
        answered = true
    }
    PlatformTestUtil.waitWithEventsDispatching("the tool manager check did not answer", { answered }, 60)
    return answer
}
