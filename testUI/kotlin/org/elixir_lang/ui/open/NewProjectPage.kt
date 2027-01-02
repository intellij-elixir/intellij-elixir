package org.elixir_lang.ui.open

import com.intellij.driver.client.Driver
import com.intellij.driver.sdk.getOpenProjects
import com.intellij.driver.sdk.invokeAction
import com.intellij.driver.sdk.ui.components.UiComponent
import com.intellij.driver.sdk.ui.components.common.welcomeScreen
import com.intellij.driver.sdk.ui.components.elements.DialogUiComponent
import com.intellij.driver.sdk.ui.components.elements.JListUiComponent
import com.intellij.driver.sdk.ui.components.elements.dialog
import com.intellij.driver.sdk.ui.components.elements.textField
import com.intellij.driver.sdk.ui.ui
import com.intellij.driver.sdk.ui.xQuery
import com.intellij.driver.sdk.waitFor
import org.elixir_lang.ui.sdk_choice.hasRow
import org.elixir_lang.ui.sdk_settings.homeField
import java.nio.file.Path
import javax.swing.JList
import kotlin.time.Duration.Companion.seconds

/** New Project: a dialog, or the same page in the welcome window. */
internal class NewProjectPage(private val driver: Driver) {
    val dialog: DialogUiComponent get() = driver.ui.dialog(xQuery { byTitle(NEW_PROJECT) })

    private val lists: List<JListUiComponent> get() = dialog.xx(JListUiComponent::class.java) { byType(JList::class.java) }.list()

    /** The generators listed. */
    fun names(): List<String> = lists.flatMap { it.items }

    /** New Project from the welcome screen when no project is open, else by its action. */
    fun open() {
        if (driver.getOpenProjects().isEmpty()) {
            driver.welcomeScreen { createNewProjectButton.click() }
        } else {
            @Suppress("UnresolvedPluginConfigReference") // IntelliJ IDEA, which the plugin is built against, has no such action.
            driver.invokeAction("NewDirectoryProject", now = false)
        }
        waitFor("New Project", 30.seconds) { dialog.present() && names().isNotEmpty() }
    }

    /** A small IDE's "Elixir", under its folded "Other", for a project at [location]. */
    fun openElixirAt(location: Path) {
        open()
        if (ELIXIR !in names()) {
            lists.first { list -> list.items.any { OTHER in it } }.clickItem(OTHER, fullMatch = false)
            waitFor("'$ELIXIR' in ${names()}", 10.seconds) { ELIXIR in names() }
        }
        lists.first { ELIXIR in it.items }.clickItem(ELIXIR)
        waitFor("Elixir's page", 30.seconds) { dialog.hasRow(SDK_ROW) }
        dialog.homeField().text = location.toString()
    }

    /** `--module` set to [module], once its group is unfolded. */
    fun setModule(module: String) {
        val field = dialog.textField { and(byClass("JBTextField"), byAccessibleName("--module")) }
        if (!field.present()) dialog.x("//div[@class='CollapsibleTitledSeparatorImpl']").click()
        waitFor("the --module field", 10.seconds) { field.present() }
        field.text = module
    }

    fun createButton(): UiComponent = dialog.x("//div[@class='JButton' and @visible_text='Create']")

    /** Create, once the page allows it. */
    fun create() {
        waitFor("Create to be enabled", 20.seconds) { createButton().isEnabled() }
        createButton().click()
    }

    companion object {
        const val NEW_PROJECT = "New Project"
        const val ELIXIR = "Elixir"

        /** The page's one row, by its name. */
        const val SDK_ROW = "Elixir SDK"
        private const val OTHER = "Other"
    }
}
