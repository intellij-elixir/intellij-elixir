package org.elixir_lang.declaration

import com.intellij.openapi.Disposable
import com.intellij.openapi.module.Module
import com.intellij.openapi.project.ProjectManager
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.util.registry.Registry
import com.intellij.openapi.util.use
import com.intellij.psi.PsiManager
import com.intellij.testFramework.runInEdtAndWait
import com.intellij.util.SystemProperties
import org.elixir_lang.expander.ExpanderSource
import org.elixir_lang.expander.ExpanderThreads.Companion.ASSERTION_KEY
import org.elixir_lang.expander.LegSdk
import org.elixir_lang.settings.ElixirExperimentalSettings

/** The features that read the expander with the setting on. */
internal val EXPANDER_FEATURES = setOf(
    Feature.SYMBOL_REFERENCES,
    Feature.HIGHLIGHTING,
    Feature.DOCUMENTATION,
    Feature.PARAMETER_INFO,
    Feature.REFERENCES_INSPECTION,
    Feature.IMPORT_INSPECTION,
    Feature.IMPLEMENTATIONS,
    Feature.EX_UNIT_TESTS,
    Feature.BEHAVIOURS,
    Feature.COMPLETION,
    Feature.INLAY_HINTS,
)

/** The value of the expander that answers [feature]: navigation's reads only what is held, the rest the computing value. */
internal fun expanderValueFor(feature: Feature): CandidateSource =
    if (feature == Feature.SYMBOL_REFERENCES) ExpanderSource.Navigation else ExpanderSource

/** Turns the Experimental setting that opens the expander's path on until [disposable] is disposed, which restores it. */
internal fun enableExpander(disposable: Disposable) {
    setExpander(true, disposable)
}

/** Runs the expander with the leg's SDK as [module]'s, both until [disposable] is disposed, so the expansion answers rather than the name index. */
internal fun enableExpander(module: Module, disposable: Disposable) {
    LegSdk.heldUntil(module, disposable)
    enableExpander(disposable)
}

/**
 * With "Run the expander" on, the leg's SDK as [module]'s until [disposable] is disposed, so the expansion answers
 * rather than the name index; with it off, nothing.
 */
internal fun legSdkWhenTheExpanderIsOn(module: Module, disposable: Disposable) {
    if (expanderFlagOn()) enableExpander(module, disposable)
}

/** [block] with `ExpanderThreads`' assertion key on until it returns, under [parent], as the IDE has it. */
internal fun <T> underTheAssertionKey(parent: Disposable, block: () -> T): T =
    Disposer.newDisposable(parent, ASSERTION_KEY).use { key ->
        Registry.get(ASSERTION_KEY).setValue(true, key)
        block()
    }

/** Turns the Experimental setting off until [disposable] is disposed, for a test that pins what the plugin does with it off. */
internal fun disableExpander(disposable: Disposable) {
    setExpander(false, disposable)
}

/** Runs [test] with the leg's SDK as [module]'s, with the expander off, then on, undoing each under [parent]. */
internal fun eachExpander(module: Module, parent: Disposable, test: () -> Unit) = Disposer.newDisposable(parent).use { sdk ->
    LegSdk.heldUntil(module, sdk)
    eachExpanderSetting(sdk) { test() }
}

/** Runs [test] with the expander off, then on, told which, undoing each under [parent]. */
internal fun eachExpanderSetting(parent: Disposable, test: (setting: String) -> Unit) {
    for (on in listOf(false, true)) {
        Disposer.newDisposable(parent).use { disposable ->
            setExpander(on, disposable)
            test(if (on) "on" else "off")
        }
    }
}

/**
 * Sets the switch that puts [ExpanderSource] behind every feature, `-PdeclarationSource`'s system property, when [on],
 * or clears it, until [disposable] is disposed, which restores it. At most once per disposable: past a few hundred
 * children a disposable disposes them in the order they were registered, which would leave the inner value.
 */
internal fun expanderSwitch(on: Boolean, disposable: Disposable) {
    val original = SystemProperties.setProperty(SOURCE_PROPERTY, if (on) EXPANDER else null)
    Disposer.register(disposable) { SystemProperties.setProperty(SOURCE_PROPERTY, original) }
}

/**
 * [block] with [expanderSwitch] set as [on] says, restored when it returns or throws. Inline: a lambda in a JUnit 3 test
 * method compiles to a `test...$lambda$0` method, which JUnit 3 runs as a test.
 */
internal inline fun <T> underExpanderSwitch(on: Boolean, block: () -> T): T =
    Disposer.newDisposable().use {
        expanderSwitch(on, it)
        block()
    }

/**
 * Sets the Experimental setting as [on] says until [disposable] is disposed. Off, it also clears [expanderSwitch], which
 * outranks the setting, so a test of the setting off reads the walk under `-PdeclarationSource=expander` too; a test of
 * the switch with the setting off sets the switch after it.
 */
private fun setExpander(on: Boolean, disposable: Disposable) {
    if (!on && expanderSwitchOn()) expanderSwitch(false, disposable)

    val state = ElixirExperimentalSettings.instance.state
    val original = state.enableExpander
    state.enableExpander = on
    dropPsiCaches()
    Disposer.register(disposable) {
        state.enableExpander = original
        dropPsiCaches()
    }
}

/** As [ExpanderPathListener] does when the setting changes: else what was kept under one setting is read under the other. */
private fun dropPsiCaches() = runInEdtAndWait {
    ProjectManager.getInstance().openProjects.forEach { PsiManager.getInstance(it).dropPsiCaches() }
}
