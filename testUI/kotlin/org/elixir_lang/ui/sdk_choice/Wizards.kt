package org.elixir_lang.ui.sdk_choice

import com.intellij.driver.client.Driver
import com.intellij.driver.sdk.Project
import com.intellij.driver.sdk.getNotifications
import com.intellij.driver.sdk.getOpenProjects
import com.intellij.driver.sdk.invokeAction
import com.intellij.driver.sdk.ui.components.UiComponent
import com.intellij.driver.sdk.ui.components.elements.comboBox
import com.intellij.driver.sdk.ui.components.elements.dialog
import com.intellij.driver.sdk.ui.ui
import com.intellij.driver.sdk.ui.xQuery
import com.intellij.driver.sdk.waitFor
import com.intellij.driver.sdk.waitForIndicators
import com.intellij.driver.sdk.waitNotNull
import org.elixir_lang.ui.framework.core.INDEXING_TIMEOUT
import org.elixir_lang.ui.framework.core.choosePath
import org.elixir_lang.ui.framework.core.isSdk
import org.elixir_lang.ui.sdk_settings.Rows
import org.elixir_lang.ui.sdk_settings.appears
import org.elixir_lang.ui.sdk_settings.projectAt
import java.nio.file.Path
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/**
 * File > New > Project or Module from Existing Sources, run by [action] or, when there is none, by a gesture already
 * made, of [path]: the wizard titled [title], on the first page's radio button whose name contains [choice], with the
 * list item [model] clicked when given.
 */
internal fun Driver.fromExistingSources(action: String?, path: Path, title: String, choice: String, model: String? = null) {
    action?.let { invokeAction(it, now = false) }
    val chooser = ui.dialog(xQuery { byTitle(CHOOSE_IMPORT) })
    choosePath(CHOOSE_IMPORT, path.toString())
    // Once in a run the chooser stayed open after its OK with the path typed; it is typed again.
    if (!closes(chooser, 10.seconds)) {
        val shown = chooser.texts()
        runCatching { choosePath(CHOOSE_IMPORT, path.toString()) }
        check(closes(chooser, 10.seconds)) { "The file chooser stays open after OK, showing '$shown'" }
    }
    val wizard = wizard(title)
    waitFor("the $title wizard", 30.seconds) { wizard.present() }
    wizard.x("//div[@class='JBRadioButton' and contains(@accessiblename, '$choice')]").click()
    model?.let { wizard.x("//div[@class='JBList']").waitOneText(it).click() }
}

/**
 * Walks the wizard titled [title] page by page, pressing Next, then Create or Finish, and on the page with [module]'s SDK
 * row runs [atRows] once. No page may show an SDK combo of the platform's: one is a second ask, preselecting what it
 * shows. [row] checks that a page has [module]'s row.
 */
internal fun Driver.walkWizard(rows: Rows, row: String, title: String, module: String, atRows: UiComponent.() -> Unit) {
    val wizard = wizard(title)
    var asked = false
    for (page in 1..10) {
        Thread.sleep(1_000)
        if (!wizard.present()) break
        val combo = wizard.comboBox(SDK_COMBO)
        if (combo.present()) {
            rows.check(row, "page $page asks with no SDK combo, here preselecting '${combo.getSelectedItem()}'", false)
        }
        if (!asked && wizard.hasRow(module)) {
            wizard.atRows()
            asked = true
        }
        val next = wizard.x(NEXT)
        val finish = wizard.x(FINISH)
        val shown = wizard.texts()
        when {
            next.present() && next.isEnabled() -> next.click()
            finish.present() && finish.isEnabled() -> finish.click()
            else -> break
        }
        // A click before the next page shows would land on this one.
        val message = message(title)
        appears("the next page", 5.minutes) { !wizard.present() || wizard.readTexts() != shown || message.present() }
        if (message.present()) {
            rows.check(row, "page $page moves on with no message, here '${message.texts()}'", false)
            message.x(OK).click()
            break
        }
        if (wizard.present() && wizard.texts() == shown) {
            rows.check(row, "page $page moves on", false)
            break
        }
    }
    rows.check(row, "a page has '$module''s row", asked)
    rows.check(row, "the wizard closed", closes(wizard))
}

/** The Project SDK row opens on [sdk], and [module]'s on inheriting it. */
internal fun UiComponent.checkOpensInheriting(rows: Rows, row: String, module: String, sdk: String) {
    val project = rowText(PROJECT_ROW)
    rows.check(row, "the Project SDK row opens on '$sdk': '$project'", isSdk(sdk)(project))
    checkInherits(rows, row, module, sdk)
}

/** [module]'s row is on "Project SDK", naming [sdk]. */
internal fun UiComponent.checkInherits(rows: Rows, row: String, module: String, sdk: String) {
    val text = rowText(module)
    rows.check(row, "'$module''s row is on Project SDK, '$sdk': '$text'", showsProjectSdk(text, sdk))
}

/** The text [wizard] shows, or none once it has closed. */
internal fun UiComponent.texts(): String = runCatching { readTexts() }.getOrDefault("")

/** As [texts], but a read that fails throws, so a wait makes it again and doesn't take it for a change of text. */
private fun UiComponent.readTexts(): String = getAllTexts().joinToString("") { it.text }

/** Whether [dialog] closes within [timeout]. */
internal fun closes(dialog: UiComponent, timeout: Duration = 1.minutes): Boolean =
    appears("the dialog to close", timeout) { !dialog.present() }

/** The project open at [path], once it is open and indexed. */
internal fun Driver.waitForProject(path: Path) {
    val opened = waitNotNull("$path to open", 2.minutes) { projectAt(path) }
    waitForIndicators(opened, 5.minutes)
}

/** Checks that no notice the IDE holds, shown still or not, asks for an SDK. */
internal fun Driver.checkNoSdkNotice(rows: Rows, row: String) {
    waitForIndicators(INDEXING_TIMEOUT)
    val asking = notifications().filter { "Elixir SDK not valid" in it }
    rows.check(row, "no notice asks for an SDK: $asking", asking.isEmpty())
}

/** The title and content of every notification the IDE holds, the application's and each open project's. */
private fun Driver.notifications(): List<String> =
    (listOf<Project?>(null) + getOpenProjects()).flatMap { getNotifications(it) }.map { "${it.getTitle()}: ${it.getContent()}" }

internal fun Driver.wizard(title: String) = ui.dialog("//div[contains(@title, '$title')]")

/** A message over the wizard titled [title], such as the error a step's refusal shows. */
private fun Driver.message(title: String) =
    ui.dialog("//div[@class='MyDialog' and not(contains(@title, '$title')) and .//div[@class='JButton' and @visible_text='OK'] and not(.//div[@class='JButton' and @visible_text='Cancel'])]")

private const val CHOOSE_IMPORT = "Select File or Directory to Import"
private const val SDK_COMBO = "//div[@class='JdkComboBox']"
internal const val NEXT = "//div[@class='JButton' and @visible_text='Next']"
private const val OK = "//div[@class='JButton' and @visible_text='OK']"
private const val FINISH = "//div[@class='JButton' and (@visible_text='Create' or @visible_text='Finish')]"
