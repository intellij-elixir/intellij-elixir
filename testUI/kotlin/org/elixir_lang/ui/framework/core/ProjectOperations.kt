package org.elixir_lang.ui.framework.core

import com.intellij.driver.client.Driver
import com.intellij.driver.client.Remote
import com.intellij.driver.sdk.Module
import com.intellij.driver.sdk.Project
import com.intellij.driver.sdk.WaitForException
import com.intellij.driver.sdk.getModules
import com.intellij.driver.sdk.invokeAction
import com.intellij.driver.sdk.step
import com.intellij.driver.sdk.ui.*
import com.intellij.driver.sdk.ui.UiText.Companion.asString
import com.intellij.driver.sdk.ui.components.UiComponent
import com.intellij.driver.sdk.ui.components.common.welcomeScreen
import com.intellij.driver.sdk.ui.components.elements.DialogUiComponent
import com.intellij.driver.sdk.ui.components.elements.JListUiComponent
import com.intellij.driver.sdk.ui.components.elements.WindowUiComponent
import com.intellij.driver.sdk.ui.components.elements.comboBox
import com.intellij.driver.sdk.ui.components.elements.dialog
import com.intellij.driver.sdk.ui.components.elements.jBlist
import com.intellij.driver.sdk.ui.components.elements.textField
import com.intellij.driver.sdk.ui.components.elements.tree
import com.intellij.driver.sdk.ui.components.idea.ProjectStructureUI
import com.intellij.driver.sdk.waitFor
import com.intellij.driver.sdk.waitForIndicators
import com.intellij.driver.sdk.waitNotNull
import com.intellij.openapi.util.text.StringUtil
import org.elixir_lang.jps.shared.ElixirSdkTypeId.ELIXIR_SDK_TYPE_ID
import java.nio.file.Path
import javax.swing.JTextField
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/**
 * Extensions for project and SDK operations.
 */

/**
 * Cleans IntelliJ IDEA project configuration files and Mix build artifacts.
 *
 * This removes:
 * - .idea directory (contains project settings, workspace, etc.)
 * - quoter.iml (module file for the quoter project the tests open)
 * - deps directory (Mix dependencies)
 * - _build directory (Mix build artifacts)
 *
 * @param projectPath The absolute file system path to the project directory
 * @param keepBuild Leaves `deps`, `_build` and `out`, for a project whose compiled beams are read
 */
private fun cleanIdeaFiles(projectPath: String, keepBuild: Boolean) {
    step("Clean existing IntelliJ configuration and Mix build files") {
        val projectDir = java.io.File(projectPath)
        val moduleFiles = if (keepBuild) {
            projectDir.walkTopDown().filter { it.extension == "iml" }.map { it.relativeTo(projectDir).path }.toList()
        } else {
            listOf("quoter.iml")
        }
        val pathsToClean = buildList {
            add(".idea")
            addAll(moduleFiles)
            if (!keepBuild) addAll(listOf("deps", "_build", "out"))
        }

        pathsToClean.forEach { path ->
            val file = java.io.File(projectDir, path)
            if (file.exists()) {
                println("Deleting $path at: ${file.absolutePath}")
                if (file.isDirectory) file.deleteRecursively() else file.delete()
                println("$path deleted successfully")
            } else {
                println("No existing $path found")
            }
        }
    }
}

/**
 * Opens an existing project at the specified path.
 *
 * This method uses the welcome screen to open a project by entering the path
 * in the file chooser dialog.
 *
 * @receiver Driver The UI test driver instance
 * @param path The absolute file system path to the project directory
 * @param keepBuild Leaves the project's compiled output in place
 * @param ready How long the project window may take to be ready
 * @throws Exception if the project cannot be opened or UI components are not found
 */
fun Driver.openProjectAt(path: String, keepBuild: Boolean = false, ready: Duration = INDEXING_TIMEOUT) = step("Open project at $path") {
    cleanIdeaFiles(path, keepBuild)

    welcomeScreen {
        openProjectButton.click()
    }

    choosePath("Open File or Project", path)
    // The open asks for the modules' Elixir SDK; the callers set it with assignElixirSdk.
    waitForOpenAndCancelChooser(ready)
}

/** The chooser's title: the dialog that asks for modules' Elixir SDK. */
const val CHOOSER_TITLE = "Choose Elixir SDK"

/**
 * Waits for the opened project's indicators to finish and cancels the chooser the open asks with. A chooser that never
 * shows fails the wait. Cancelling a chooser that showed while an indicator was running lets that indicator finish, so
 * the indicators are waited for again.
 */
private fun Driver.waitForOpenAndCancelChooser(ready: Duration) = step("Wait for the open and cancel the chooser") {
    val quiet = waitForIndicatorsOrChooser(null, ready)
    waitFor("the chooser", 2.minutes) { chooser().present() }
    chooser().clickButtonText("Cancel")
    if (!quiet) waitForIndicators(ready)
}

/**
 * Waits for the indicators of [opened], or of the one open project when none is given, to go quiet, or until the
 * chooser shows, which it leaves up for the caller. The chooser can hold an indicator that is waiting on it, so each
 * wait is a short slice. Returns whether the indicators went quiet.
 */
fun Driver.waitForIndicatorsOrChooser(opened: Project?, timeout: Duration): Boolean {
    val end = TimeSource.Monotonic.markNow() + timeout
    while (!chooser().present()) {
        try {
            if (opened == null) waitForIndicators(INDICATOR_SLICE) else waitForIndicators(opened, INDICATOR_SLICE)
            return true
        } catch (e: WaitForException) {
            if (end.hasPassedNow()) throw e
        }
    }
    return false
}

/** `waitForIndicators` needs 10 s with no indicator, so a slice must be longer than that. */
private val INDICATOR_SLICE = 15.seconds

/** The chooser, by its title. */
fun Driver.chooser(): DialogUiComponent = ui.dialog(xQuery { byTitle(CHOOSER_TITLE) })

/**
 * Types [path] into the file chooser titled [title] and confirms it once the chooser's tree selects it. The chooser
 * preselects a folder of its own, and text typed while that selection still writes the path field never reaches the
 * tree, whose selection OK then opens; so the path is typed again until the tree follows it.
 */
fun Driver.choosePath(title: String, path: String) {
    ui.dialog(xQuery { byTitle(title) }) {
        val field = comboBox().textField { byType(JTextField::class.java) }
        val tree = tree()
        val names = Path.of(path).map(Path::toString)
        fun selects(): Boolean = field.text == path && tree.collectSelectedPaths().singleOrNull()?.path?.takeLast(names.size) == names
        // A chooser with nothing to preselect selects nothing, so this wait isn't required to end in a selection.
        runCatching { waitFor("the file chooser's own selection", 10.seconds) { tree.collectSelectedPaths().isNotEmpty() } }
        val selected = (1..3).any {
            comboBox().enterTextWithFocus(path)
            runCatching { waitFor("the file chooser to select '$path'", 10.seconds) { selects() } }.isSuccess
        }
        check(selected) { "the file chooser never selected '$path': it reads '${field.text}', its tree ${tree.collectSelectedPaths()}" }
        clickButtonText("OK")
    }
}

/** Adds an Erlang SDK at [sdkPath] with Project Structure > SDKs, and returns its name. */
fun WindowUiComponent.addErlangSdkFromDisk(sdkPath: String): String = addedAt(sdkPath) { newErlangSdk(sdkPath) }

/** Adds an Elixir SDK at [sdkPath] with Project Structure > SDKs, picking the Erlang SDK named [erlang] on its page, and returns its name. */
fun WindowUiComponent.addElixirSdkFromDisk(sdkPath: String, erlang: String): String = addedAt(sdkPath) {
    newElixirSdk(sdkPath)
    pickInField(erlang)
}

/** Project Structure > SDKs with [add] run, then its OK: the name of the SDK it added at [sdkPath]. */
internal fun WindowUiComponent.addedAt(sdkPath: String, add: ProjectStructureUI.() -> Unit): String {
    val before = driver.sdksAt(sdkPath).toSet()
    inProjectStructureSdks {
        add()
        clickButtonText("OK")
    }
    waitUntilReady()
    return (driver.sdksAt(sdkPath) - before).single()
}

/**
 * The names of the SDKs in the table whose home is [home]. By home, as IntelliJ IDEA registers a JDK it detects while a
 * test starts.
 */
fun Driver.sdksAt(home: String): List<String> = withReadAction {
    utility(SdkTable::class).getInstance().getAllJdks()
        .filter { sdk -> isHome(sdk.getHomePath(), home) }
        .map { it.getName() }
}

/** Whether an SDK's [stored] home is [home], compared as paths, so separators don't matter. */
fun isHome(stored: String?, home: String): Boolean = stored?.let(Path::of) == Path.of(home)

/** Project Structure's SDKs page's button, which no other page shows. */
const val ADD_NEW_SDK = "//div[@visible_text='Add New SDK' or @accessiblename='Add New SDK']"

/**
 * Project Structure opened from this window on its SDKs page, with [body] inside; the body closes the dialog. Opened by
 * its action, not its shortcut: under Xvfb the welcome screen doesn't answer one. Not `now`, as the dialog is modal.
 */
fun <T> WindowUiComponent.inProjectStructureSdks(body: ProjectStructureUI.() -> T): T = step("Project Structure > SDKs") {
    driver.invokeAction("ShowProjectStructureSettings", now = false, component = component)
    projectStructure().run {
        waitUntilReady()
        if (NoScreen.onScreen) {
            // On a real display a click right after the dialog opens can leave its first page showing.
            waitFor("the SDKs page", 30.seconds, 1.seconds) {
                driver.selectItemByAccessibleName("Project structure categories", "SDKs")
                x(ADD_NEW_SDK).present()
            }
        } else {
            driver.selectItemByAccessibleName("Project structure categories", "SDKs")
        }
        body()
    }
}

/** Add New SDK's popup, the Detected row [matches] accepts clicked once detection has reported it. */
fun ProjectStructureUI.clickDetectedRow(matches: (String) -> Boolean) =
    step("Add New SDK: the Detected row") {
        clickPopupRow("the Detected row", matches) { clickButtonText("Add New SDK") }
    }

/** The list of the row popup showing: Add New SDK's or an SDK field's. */
fun Driver.popupList() = ui.jBlist(xQuery { byClass("MyList") })

/** The popup [open] shows, once a row [matches] accepts is listed; every row [read] reads in it, in order. */
fun UiComponent.popupRows(
    what: String,
    matches: (String) -> Boolean,
    read: (JListUiComponent) -> List<String> = JListUiComponent::items,
    open: () -> Unit,
): List<String> {
    open()
    val list = driver.popupList()
    var items = emptyList<String>()
    waitFor(what, 60.seconds) { list.present() && read(list).also { items = it }.any(matches) }
    return items
}

/** The row [matches] accepts clicked, in the popup [open] shows. */
private fun UiComponent.clickPopupRow(what: String, matches: (String) -> Boolean, open: () -> Unit) {
    val rows = popupRows(what, matches, open = open)
    driver.popupList().clickItem(rows[rows.indexOfRow(matches)], fullMatch = true)
}

/** The platform's SDK field on an Elixir SDK's page: the only `SdkComboBox` on an SDKs page. */
const val SDK_FIELD = "//div[@class='SdkComboBox']"

/** The platform's SDK field on Project Structure's Project page and on a module's Dependencies tab. */
private const val JDK_FIELD = "//div[@class='JdkComboBox']"

/**
 * The SDK field opened, once a row [matches] accepts is listed; every row it listed, in order. Its popup is not Swing's,
 * so the driver's combo select can't reach it.
 */
fun UiComponent.openSdkField(matches: (String) -> Boolean): List<String> =
    step("the SDK field's rows") { popupRows("the field's row", matches) { x(SDK_FIELD).click() } }

/** The SDK field's row [matches] accepts clicked. */
fun UiComponent.clickSdkFieldRow(matches: (String) -> Boolean) =
    step("the SDK field: click a row") { clickPopupRow("the field's row", matches) { x(SDK_FIELD).click() } }

/** The SDK field's first row clicked, as soon as it shows; the driver reads the highlighted first row as blank, so not by text. */
fun UiComponent.clickSdkFieldFirstRow(): List<String> = step("the SDK field: click the first row") {
    val rows = openSdkField { true }
    driver.popupList().clickItemAtIndex(0)
    rows
}

/** What the SDK field shows. */
fun UiComponent.fieldText(): String = x(SDK_FIELD).getAllTexts().asString(" ")

/** The SDK field's row naming [erlang] picked, once the field shows it. */
fun UiComponent.pickInField(erlang: String) {
    clickSdkFieldRow(isSdk(erlang))
    waitFor("the field to show '$erlang'", 10.seconds) { isSdk(erlang)(fieldText()) }
}

/** The Project page's or Dependencies tab's SDK field's row [matches] accepts clicked. */
fun UiComponent.clickJdkFieldRow(matches: (String) -> Boolean) = step("the Project or Module SDK field: click a row") {
    clickPopupRow("the Project or Module SDK field's row", matches) { x(JDK_FIELD).click() }
}

/** The Project page's or Dependencies tab's SDK field's Add SDK > [item], which opens that type's own add. */
fun UiComponent.addInJdkField(item: String) = step("the Project or Module SDK field: Add SDK > $item") {
    clickJdkFieldRow { it.startsWith("Add SDK") }
    val group = waitNotNull("the Add SDK group", 10.seconds) {
        driver.ui.xx("//div[@class='MyList']", JListUiComponent::class.java).list().firstOrNull { item in it.items }
    }
    group.clickItem(item)
}

/** What the Project page's or Dependencies tab's SDK field shows. */
fun UiComponent.jdkFieldText(): String = x(JDK_FIELD).getAllTexts().asString(" ")

/** Modules > the module it has picked > Dependencies, once its Module SDK field shows. */
fun ProjectStructureUI.openDependencies() = step("Modules > Dependencies") {
    driver.selectItemByAccessibleName("Project structure categories", "Modules")
    x { byVisibleText("Dependencies") }.click()
    waitFor("the Module SDK field", 10.seconds) { x(JDK_FIELD).present() }
}

/** The page Project Structure's categories list shows, as the list reads: a group's first page after the group's name. */
fun Driver.projectStructurePage(): String? = ui.jBlist(xQuery { byAccessibleName("Project structure categories") }).selectedItems.singleOrNull()

/** Whether Project Structure's categories list shows [page]. */
fun Driver.projectStructureShows(page: String): Boolean = projectStructurePage()?.let { it == page || it.endsWith(" $page") } == true

/** Add New SDK > Erlang, at [sdkPath]. */
fun ProjectStructureUI.newErlangSdk(sdkPath: String) =
    newSdk("Add Erlang SDK for Elixir SDK from disk", sdkPath, "Select Home Directory for Erlang SDK for Elixir SDK")

/** Add New SDK > Elixir, at [sdkPath]. */
fun ProjectStructureUI.newElixirSdk(sdkPath: String) = newSdk(ELIXIR_FROM_DISK, sdkPath, "Select Home Directory for Elixir SDK")

/** Add New SDK > Elixir, up to its folder chooser. */
fun ProjectStructureUI.openElixirSdkFromDisk() = openNewSdk(ELIXIR_FROM_DISK)

internal const val ELIXIR_FROM_DISK = "Add Elixir SDK from disk"

private fun ProjectStructureUI.newSdk(sdkType: String, sdkPath: String, dialogTitle: String) = step("Add SDK: $sdkType from $sdkPath") {
    openNewSdk(sdkType)
    driver.choosePath(dialogTitle, sdkPath)
}

/** Add New SDK, with the row [sdkType] chosen. */
private fun ProjectStructureUI.openNewSdk(sdkType: String) {
    clickButtonText("Add New SDK")
    driver.selectItemFromList(sdkType)
}

@Remote("com.intellij.openapi.roots.ModuleRootModificationUtil")
private interface ModuleSdk {
    fun setModuleSdk(module: Module, sdk: TableSdk)
}

/**
 * Gives every module of the open project the one Elixir SDK in the table, as its module SDK: where a user sets it in
 * IntelliJ IDEA, and what `ElixirSdkLookup.resolve(module)` reads there. Opening a project leaves its modules with no
 * Elixir SDK; this is setup, not a gesture under test.
 */
fun Driver.assignElixirSdk() = step("Assign the Elixir SDK") {
    val sdk = utility(SdkTable::class).getInstance().getAllJdks().single { it.getSdkType().getName() == ELIXIR_SDK_TYPE_ID }
    getModules().forEach { utility(ModuleSdk::class).setModuleSdk(it, sdk) }
}

/** The Erlang step's title for an Elixir SDK add; the deletion ask's adds the name of the Elixir SDK it asks for. */
const val ERLANG_STEP_TITLE = "Erlang for Elixir SDK"

/** What the Erlang step showed before the pick: its entries and the selected ones. */
class ErlangStepShown(val entries: List<String>, val selected: List<String>) {
    fun lists(name: String): Boolean = entryIndex(entries, name) >= 0
}

/**
 * In the Erlang step titled [title], picks the entry named [erlang] (an Erlang SDK's name, or an install's home) and
 * clicks [confirm]: "Create" for an Elixir SDK add, "OK" for the deletion ask.
 */
fun Driver.pickInErlangStep(erlang: String, title: String = ERLANG_STEP_TITLE, confirm: String = "Create"): ErlangStepShown =
    step("Erlang step '$title': pick $erlang") {
        lateinit var shown: ErlangStepShown
        ui.dialog(xQuery { byTitle(title) }) {
            waitUntilReady()
            val list = jBlist()
            val entries = list.items
            shown = ErlangStepShown(entries, list.selectedItems)
            val index = entryIndex(entries, erlang)
            check(index >= 0) { "no entry '$erlang' in the Erlang step: $entries" }
            list.clickItemAtIndex(index)
            clickButtonText(confirm)
        }
        shown
    }

/** Cancels an Erlang step a failed row left open. */
fun Driver.cancelErlangStep() {
    val step = ui.x("//div[starts-with(@title, '$ERLANG_STEP_TITLE')]")
    if (step.present()) step.clickButtonText("Cancel")
}

/** The index of the Erlang step's entry named [name]. */
private fun entryIndex(entries: List<String>, name: String): Int = entries.indexOfFirst(isSdk(name))

/**
 * Whether a list item is the SDK named [name], which a list draws with its version or pairing after the name. The
 * platform's SDK lists cut a name over 50 characters (`SdkAppearanceServiceImpl`); the plugin's own draw it whole.
 */
fun isSdk(name: String): (String) -> Boolean {
    val drawn = listOf(name, StringUtil.shortenTextWithEllipsis(name, 50, 0))
    return { item -> drawn.any { item == it || item.startsWith("$it ") } }
}

/** The index of the first row [matches] accepts; fails when two it accepts read the same, as names cut alike do. */
internal fun List<String>.indexOfRow(matches: (String) -> Boolean): Int {
    val accepted = filter(matches)
    check(accepted.size == accepted.toSet().size) { "rows that read the same: $accepted" }
    return indexOfFirst(matches)
}
