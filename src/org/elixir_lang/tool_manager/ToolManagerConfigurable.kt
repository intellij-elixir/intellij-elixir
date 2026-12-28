package org.elixir_lang.tool_manager

import com.intellij.openapi.application.UI
import com.intellij.openapi.application.asContextElement
import com.intellij.openapi.components.service
import com.intellij.openapi.options.Configurable
import com.intellij.openapi.project.Project
import com.intellij.ui.components.JBCheckBox
import com.intellij.ui.components.JBRadioButton
import com.intellij.ui.dsl.builder.Cell
import com.intellij.ui.dsl.builder.panel
import com.intellij.ui.dsl.builder.selected
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.elixir_lang.help.HelpTopic
import org.elixir_lang.sdk.choice.environmentText
import org.elixir_lang.sdk.choice.modalityOf
import org.elixir_lang.util.ElixirCoroutineService
import java.awt.event.ItemListener
import javax.swing.JComponent
import javax.swing.JLabel

/** Whom a project's tool manager settings are saved for. */
internal const val SAVED_FOR_YOU = "Saved for you in this project, not shared with others who open it."

/**
 * Settings > Languages & Frameworks > Elixir > Tool Managers: the project's tool manager, None or one of
 * [BuiltInToolManagers], and whether its environment applies. Nothing is selected until the user has chosen.
 *
 * Registered in the base `plugin.xml`, so available in every IDE including the small IDEs.
 */
internal class ToolManagerConfigurable(private val project: Project) : Configurable {
    private val settings: ToolManagerSettings get() = ToolManagerSettings.getInstance(project)
    private val managers: List<ElixirToolManager> get() = BuiltInToolManagers.getInstance().all
    private var none: JBRadioButton? = null
    private val choices = mutableMapOf<ElixirToolManager, JBRadioButton>()
    private val environments = mutableMapOf<ElixirToolManager, JBCheckBox>()

    /** Whether the user changed the buttons or a box since the page was reset or applied. */
    private var touched = false
    private var scope: CoroutineScope? = null

    override fun getDisplayName(): String = "Tool Managers"

    override fun getHelpTopic(): String = HelpTopic.TOOL_MANAGERS.id

    override fun createComponent(): JComponent {
        val touch = ItemListener { touched = true }
        val notFound = mutableMapOf<ElixirToolManager, JLabel>()
        val component = panel {
            group("Experimental Tool Manager Integrations") {
                row {
                    comment(SAVED_FOR_YOU)
                }
                if (ToolManagerUse.of(project) is ToolManagerUse.Untrusted) {
                    row {
                        val names = managers.joinToString(" or ") { it.displayName }
                        label("This project isn't trusted, so $names won't run until you trust it.")
                    }
                }
                buttonsGroup("Tool manager for this project:") {
                    row { none = radioButton("None").applyToComponent { addItemListener(touch) }.component }
                    for (manager in managers) {
                        lateinit var choice: Cell<JBRadioButton>
                        row {
                            choice = radioButton(manager.displayName).applyToComponent { addItemListener(touch) }
                            @Suppress("DialogTitleCapitalization") // it follows the name, as "mise not found"
                            notFound[manager] = label("not found").visible(false).component
                        }
                        choices[manager] = choice.component
                        if (providesEnvironment(manager)) {
                            indent {
                                row {
                                    environments[manager] = checkBox(environmentText(manager.displayName))
                                        .comment(
                                            "Adds the environment variables ${manager.displayName} sets for the " +
                                                "project directory to run configurations, builds, the formatter, " +
                                                "Credo, Dialyzer, Mix tasks and dependency checks."
                                        )
                                        .enabledIf(choice.selected)
                                        .applyToComponent { addItemListener(touch) }
                                        .component
                                }
                            }
                        }
                    }
                }
            }
        }

        scope = project.service<ElixirCoroutineService>().supervisedChildScope(javaClass.simpleName).also {
            it.launch(Dispatchers.IO) {
                val missing = notFound.keys.filterNot { manager -> manager.isInstalled(project) }
                withContext(Dispatchers.UI + modalityOf(component).asContextElement()) {
                    for (manager in missing) {
                        choices.getValue(manager).isEnabled = false
                        notFound.getValue(manager).isVisible = true
                    }
                }
            }
        }
        return component
    }

    override fun isModified(): Boolean = touched

    override fun apply() {
        if (!touched) return
        val chosen = choices.entries.firstOrNull { it.value.isSelected }?.key
        val optIns = if (chosen != null) {
            ToolManagerOptIns(chosen.name, environment = environments[chosen]?.isSelected == true)
        } else {
            val unticked = settings.state.chosen ?: managers.firstOrNull()?.name ?: return
            ToolManagerOptIns(unticked, environment = false, enabled = false)
        }
        ToolManagerSettings.adopt(project, optIns)
        touched = false
    }

    override fun reset() {
        if (settings.state.decided) {
            (choices[settings.chosen] ?: none)?.isSelected = true
        } else {
            // A grouped button can't be deselected on its own.
            none?.model?.group?.clearSelection()
        }
        for ((manager, environment) in environments) environment.isSelected = settings.isEnvironmentEnabled(manager)
        touched = false
    }

    override fun disposeUIResources() {
        scope?.cancel()
        scope = null
        none = null
        choices.clear()
        environments.clear()
    }
}
