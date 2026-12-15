package org.elixir_lang.ui.smoke

import com.intellij.driver.sdk.waitFor
import com.intellij.driver.sdk.ui.components.common.ideFrame
import com.intellij.driver.sdk.ui.components.elements.DialogUiComponent
import com.intellij.driver.sdk.ui.components.elements.checkBox
import com.intellij.driver.sdk.ui.components.settings.settingsDialog
import org.elixir_lang.ui.code_intelligence.FeatureProbes
import org.elixir_lang.ui.framework.core.clickButtonText
import org.elixir_lang.ui.sdk_settings.cancelSettings
import org.elixir_lang.ui.sdk_settings.clickApply
import org.elixir_lang.ui.sdk_settings.openSettings
import kotlin.time.Duration.Companion.seconds

/**
 * [read] while the box [box] on Settings > [page] is ticked. Every box a row ticks is off by default, and it is unticked
 * again after, so no later row or run starts with it on.
 */
internal fun <T> FeatureProbes.whileTicked(page: List<String>, box: String, read: () -> T): T =
    whileOn({ ticked -> boxSet(page, box, ticked) }, read)

internal fun <T> whileOn(set: (Boolean) -> Unit, read: () -> T): T {
    val value = try {
        // Inside, as ticking can apply the box and then fail to close its dialog.
        set(true)
        read()
    } catch (e: Throwable) {
        // That failure is the reading; one unticking too is kept beside it.
        runCatching { set(false) }.exceptionOrNull()?.let(e::addSuppressed)
        throw e
    }
    set(false)
    return value
}

/** Settings > [page] with the box [box] set to [ticked], applied and closed. */
private fun FeatureProbes.boxSet(page: List<String>, box: String, ticked: Boolean) {
    driver.openSettings()
    driver.ideFrame {
        settingsDialog {
            closedAfter {
                openTreeSettingsSection(*page.toTypedArray())
                val tick = checkBox { byAccessibleName(box) }
                if (ticked) tick.check() else tick.uncheck()
                clickApply()
            }
        }
    }
}

/** [change] on the dialog, then OK; cancelled if it throws. */
private fun DialogUiComponent.closedAfter(change: () -> Unit) {
    try {
        change()
    } catch (e: Throwable) {
        driver.cancelSettings()
        throw e
    }
    clickButtonText("OK")
    // A shortcut pressed while the dialog is still closing reaches no editor.
    waitFor("the dialog to close", 5.seconds, FeatureProbes.POLL) { !present() }
}
