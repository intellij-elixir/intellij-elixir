package org.elixir_lang.ui.smoke

import com.intellij.driver.client.Remote
import com.intellij.driver.client.service
import com.intellij.driver.sdk.singleProject
import com.intellij.driver.sdk.waitFor
import com.intellij.driver.sdk.ui.components.common.dialogs.editRunConfigurationsDialog
import com.intellij.driver.sdk.ui.components.common.ideFrame
import com.intellij.driver.sdk.ui.components.common.openMenuItem
import com.intellij.driver.sdk.ui.components.UiComponent.Companion.waitFound
import com.intellij.driver.sdk.ui.components.elements.textField
import com.intellij.driver.sdk.ui.components.elements.tree
import java.awt.event.KeyEvent
import kotlin.time.Duration.Companion.seconds
import org.elixir_lang.ui.code_intelligence.FeatureProbes
import org.elixir_lang.ui.code_intelligence.Reading

/**
 * Run > Edit Configurations..., + > [type], each field labelled by a key of [fields] given its value, OK, then Run
 * (Shift+F10) in `mix.exs`; the run's console once it ends, then its exit code.
 */
internal fun FeatureProbes.configuredRun(type: String, fields: Map<String, String>): Reading = probe {
    finished(configured(type, fields))
}

/** As [configuredRun], for a run that waits on input: its console once it shows [prompt], after which it is stopped. */
internal fun FeatureProbes.configuredPrompt(type: String, prompt: String): Reading = probe {
    prompted(configured(type, emptyMap()), prompt)
}

/** RunClass (Ctrl+Shift+F10) with the caret at the start of [file]; the selected configuration's type and name. */
internal fun FeatureProbes.contextConfiguration(file: String): Reading = probe {
    val editor = editor(file, "", 0)
    stoppedAfter(newRun { started("RunClass", editor) }) {
        val selected = driver.service<RunConfigurations>(driver.singleProject()).getSelectedConfiguration()
        selected?.let { "${it.getType().getDisplayName()}: ${it.getName()}" } ?: "none selected"
    }
}

private fun FeatureProbes.configured(type: String, fields: Map<String, String>): RunDescriptor {
    val name = "Smoke $type"
    driver.ideFrame {
        openMenuItem("Run", "Edit Configurations\u2026")
        editRunConfigurationsDialog {
            closedAfter {
                // The toolbar fills its buttons after the dialog shows, and a click on one not yet laid out is lost.
                waitFor("+ to be laid out", 10.seconds, FeatureProbes.POLL) { driver.cast(addNewConfigurationButton.component, Laid::class).isValid() }
                addNewConfigurationButton.click()
                // Typed into the popup, the type's name can reach the dialog's OK instead, or match a longer name first.
                addNewRunConfigurationPopup {
                    val types = tree()
                    // Types the platform finds no use for in the project are under Other.
                    runCatching { types.clickPath(type) }.getOrElse { types.clickPath(OTHER, type) }
                }
                textField { and(byClass("JTextField"), byVisibleText("Unnamed")) }.waitFound(10.seconds).text = name
                fields.forEach { (label, value) ->
                    textField(field(label)).apply { click(); text = value }
                    // A combo box takes what its editor holds only when the editor loses the focus.
                    keyboard { key(KeyEvent.VK_TAB) }
                }
            }
        }
    }
    // A run's terminal keeps Shift+F10 while it has the focus, which it can still have from the row before.
    val run = newRun { started("Run", editor("mix.exs", "", 0)) }
    if (run.getDisplayName() != name) stoppedAfter(run) { throw IllegalStateException("Run started '${run.getDisplayName()}', not '$name'") }
    return run
}

/** The Add New Configuration tree's node for the types not applicable to the project (`ExecutionBundle`). */
private const val OTHER = "Other"

/** The text field, or a combo's editor, labelled [label]; each field of a configuration's editor has its label beside it. */
private fun field(label: String) =
    "//div[@class='LabeledComponent'][div[@visible_text='$label']]//div[contains(@classhierarchy, 'javax.swing.JTextField ')]"

@Remote("java.awt.Component")
internal interface Laid {
    fun isValid(): Boolean
}

@Remote("com.intellij.execution.RunManager")
internal interface RunConfigurations {
    fun getSelectedConfiguration(): ConfigurationSettings?
}

@Remote("com.intellij.execution.RunnerAndConfigurationSettings")
internal interface ConfigurationSettings {
    fun getName(): String
    fun getType(): ConfigurationTypeRef
}

@Remote("com.intellij.execution.configurations.ConfigurationType")
internal interface ConfigurationTypeRef {
    fun getDisplayName(): String
}
