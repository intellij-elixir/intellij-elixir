package org.elixir_lang.ui.smoke

import com.intellij.driver.sdk.ui.components.common.ideFrame
import com.intellij.driver.sdk.ui.components.common.problemsToolWindow
import com.intellij.driver.sdk.ui.components.elements.dialog
import com.intellij.driver.sdk.ui.components.elements.jBlist
import com.intellij.driver.sdk.ui.components.elements.radioButton
import com.intellij.driver.sdk.ui.components.elements.textField
import com.intellij.driver.sdk.ui.components.elements.JTreeUiComponent
import org.elixir_lang.ui.code_intelligence.FeatureProbes
import org.elixir_lang.ui.code_intelligence.GestureNotStarted
import org.elixir_lang.ui.code_intelligence.Reading
import java.awt.event.KeyEvent
import javax.swing.JTree
import kotlin.time.Duration

/**
 * Run Inspection by Name (Ctrl+Shift+Alt+I) from [file], [inspection] typed and taken with Enter, then the whole project
 * analysed; the run's results tree below its root, every node expanded, one path per line, waited for up to [wait].
 */
internal fun FeatureProbes.inspected(file: String, inspection: String, wait: Duration): Reading = probe {
    started("RunInspection", editor(file, "", 0))
    driver.ideFrame {
        val name = textField("//div[@class='MyTextField']")
        name.click()
        // The popup opens on the last name taken.
        name.keyboard {
            hotKey(KeyEvent.VK_CONTROL, KeyEvent.VK_A)
            typeText(inspection)
        }
        val list = jBlist("//div[@class='HeavyWeightWindow']//div[@class='JBList']")
        val listed = { runCatching { list.items }.getOrDefault(emptyList()) }
        if (!until { listed().any { inspection in it } }) throw GestureNotStarted("no '$inspection' listed: ${listed()}")
        name.keyboard { key(KeyEvent.VK_ENTER) }
        dialog("//div[@title=\"Run '$inspection'\"]").closedAfter {
            radioButton { byAccessibleName("Whole project") }.click()
        }
    }
    // The run is a profile named for the inspection, and its results fill in after the run's progress ends.
    var results = ""
    until(wait) {
        runCatching {
            driver.ideFrame {
                problemsToolWindow {
                    results = xx(JTreeUiComponent::class.java) { byType(JTree::class.java) }.list()
                        .map { it.expandAll().collectExpandedPaths().map { row -> row.path } }
                        .firstOrNull { paths -> paths.firstOrNull()?.firstOrNull()?.contains("'$inspection'") == true }
                        ?.drop(1)?.joinToString("\n") { it.drop(1).joinToString(" / ") }
                        .orEmpty()
                }
            }
        }
        results.isNotEmpty()
    }
    results
}
