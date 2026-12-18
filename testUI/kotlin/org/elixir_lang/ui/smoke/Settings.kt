package org.elixir_lang.ui.smoke

import com.intellij.driver.sdk.waitFor
import com.intellij.driver.sdk.ui.components.common.ideFrame
import com.intellij.driver.sdk.ui.components.elements.DialogUiComponent
import com.intellij.driver.sdk.ui.components.elements.checkBox
import com.intellij.driver.sdk.ui.components.elements.checkBoxTree
import com.intellij.driver.sdk.ui.components.elements.table
import com.intellij.driver.sdk.ui.components.settings.settingsDialog
import org.elixir_lang.ui.code_intelligence.FeatureProbes
import org.elixir_lang.ui.code_intelligence.Reading
import org.elixir_lang.ui.framework.core.clickButtonText
import org.elixir_lang.ui.sdk_settings.clickApply
import org.elixir_lang.ui.sdk_settings.openSettings
import java.awt.event.KeyEvent
import kotlin.time.Duration.Companion.seconds

/**
 * [read] while the box [box] on Settings > [page] is ticked. Every box a row ticks is off by default, and it is unticked
 * again after, so no later row or run starts with it on.
 */
internal fun <T> FeatureProbes.whileTicked(page: List<String>, box: String, read: () -> T): T =
    whileOn({ ticked -> boxSet(page, box, ticked) }, read)

/** [read] while the hint at [path] in Settings > Editor > Inlay Hints is ticked, as [whileTicked]. */
internal fun <T> FeatureProbes.whileHintTicked(path: List<String>, read: () -> T): T =
    whileOn({ ticked -> hintSet(path, ticked) }, read)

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

/** Settings > Editor > Inlay Hints with the hint at [path] in its tree set to [ticked], applied and closed. */
private fun FeatureProbes.hintSet(path: List<String>, ticked: Boolean) {
    driver.openSettings()
    driver.ideFrame {
        settingsDialog {
            closedAfter {
                openTreeSettingsSection("Editor", "Inlay Hints")
                val tree = checkBoxTree()
                // Only the groups start expanded.
                tree.expandPath(*path.dropLast(1).toTypedArray())
                tree.switchCheckBoxByPath(path, ticked)
                clickApply()
            }
        }
    }
}

/**
 * The module filters on Settings > Build, Execution, Deployment > Debugger > Stepping, one per line, read while [pattern]
 * is one of them. It is added with the list's Add, typed over the `*` Add gives, and removed after.
 */
internal fun FeatureProbes.moduleFilters(pattern: String): Reading = probe {
    whileOn({ on -> moduleFilterSet(pattern, on) }) {
        lateinit var filters: String
        driver.openSettings()
        driver.ideFrame {
            settingsDialog {
                closedAfter {
                    openTreeSettingsSection(*STEPPING)
                    filters = table(MODULE_FILTERS).content().values.mapNotNull { it[1] }.joinToString("\n")
                }
            }
        }
        filters
    }
}

/** [pattern] added to the module filters on Settings > ... > Stepping or, unless [on], removed; applied and closed. */
private fun FeatureProbes.moduleFilterSet(pattern: String, on: Boolean) {
    driver.openSettings()
    driver.ideFrame {
        settingsDialog {
            closedAfter {
                openTreeSettingsSection(*STEPPING)
                val filters = table(MODULE_FILTERS)
                if (on) {
                    x(MODULE_FILTER_ADD).click()
                    // The page scrolls, and a click on a cell scrolls only the list, so the page is scrolled to the list's pane,
                    // leaving the list on the row Add scrolled it to.
                    x(MODULE_FILTER_LIST).moveMouse()
                    filters.doubleClickCell(filters.rowCount() - 1, 1)
                    // The double-click opens the cell's editor with the focus in it. Enter would reach the dialog's OK and
                    // close it.
                    keyboard {
                        hotKey(KeyEvent.VK_CONTROL, KeyEvent.VK_A)
                        typeText(pattern)
                        key(KeyEvent.VK_TAB)
                    }
                } else {
                    x(MODULE_FILTER_LIST).moveMouse()
                    filters.clickCell { it == pattern }
                    x(MODULE_FILTER_REMOVE).click()
                }
                clickApply()
            }
        }
    }
}

private val STEPPING = arrayOf("Build, Execution, Deployment", "Debugger", "Stepping")

/** The Elixir section's list, which follows its label; the page holds other languages' sections too. */
private const val MODULE_FILTER_SECTION = "//div[@visible_text='Do not step into the Modules:']/following-sibling::div[1]"
private const val MODULE_FILTERS = "$MODULE_FILTER_SECTION//div[@class='JBTable']"
private const val MODULE_FILTER_LIST = "$MODULE_FILTER_SECTION//div[contains(@classhierarchy, 'javax.swing.JScrollPane ')]"
private const val MODULE_FILTER_ADD = "$MODULE_FILTER_SECTION//div[@accessiblename='Add']"
private const val MODULE_FILTER_REMOVE = "$MODULE_FILTER_SECTION//div[@accessiblename='Remove']"

/** [change] on the dialog, then OK; cancelled if it throws, as a dialog left open blocks every gesture after it. */
internal fun DialogUiComponent.closedAfter(change: () -> Unit) {
    try {
        change()
    } catch (e: Throwable) {
        if (present()) clickButtonText("Cancel")
        throw e
    }
    clickButtonText("OK")
    // A shortcut pressed while the dialog is still closing reaches no editor.
    waitFor("the dialog to close", 5.seconds, FeatureProbes.POLL) { !present() }
}
