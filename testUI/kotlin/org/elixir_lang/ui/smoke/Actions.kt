package org.elixir_lang.ui.smoke

import com.intellij.driver.client.Remote
import com.intellij.driver.sdk.Project
import com.intellij.driver.sdk.closeAllNotifications
import com.intellij.driver.sdk.getNotifications
import com.intellij.driver.sdk.singleProject
import com.intellij.driver.sdk.ui.components.common.ideFrame
import com.intellij.driver.sdk.ui.components.common.openMenuItem
import com.intellij.driver.sdk.ui.components.common.popups.searchEverywherePopup
import com.intellij.driver.sdk.ui.components.common.toolwindows.projectView
import com.intellij.driver.sdk.ui.components.elements.balloon
import com.intellij.driver.sdk.ui.components.elements.dialog
import com.intellij.driver.sdk.ui.components.settings.settingsDialog
import com.intellij.driver.sdk.ui.ui
import com.intellij.driver.sdk.ui.xQuery
import com.intellij.driver.sdk.waitForIndicators
import org.elixir_lang.ui.code_intelligence.FeatureProbes
import org.elixir_lang.ui.code_intelligence.GestureNotStarted
import org.elixir_lang.ui.code_intelligence.Reading
import org.elixir_lang.ui.framework.core.assignElixirSdk
import org.elixir_lang.ui.framework.core.chooser
import org.elixir_lang.ui.framework.core.clearElixirSdk
import org.elixir_lang.ui.framework.core.clickButtonText
import org.elixir_lang.ui.framework.core.isSdk
import org.elixir_lang.ui.framework.core.projectStructurePage
import org.elixir_lang.ui.framework.pickInMenu
import org.elixir_lang.ui.sdk_choice.chooserShows
import org.elixir_lang.ui.sdk_choice.moduleSdk
import org.elixir_lang.ui.sdk_choice.pickInRow
import org.elixir_lang.ui.sdk_proof.sdkBannerTexts
import org.elixir_lang.ui.sdk_settings.cancelSettings
import org.elixir_lang.ui.sdk_settings.closeProjectStructure
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/** Tools > Elixir > [item]'s notification, as its balloon shows it. */
internal fun FeatureProbes.toolsElixirNoticed(item: String, title: String): Reading = probe {
    noticed(title) { toolsElixir(item) }
}

/**
 * The module SDK of the module named [module] after Tools > Elixir > Choose Elixir SDK... and [sdk] picked in its row, from
 * no SDK. The SDK is given back after, however the gesture ends.
 */
internal fun FeatureProbes.sdkChosen(module: String, sdk: String): Reading = probe {
    whileOn({ cleared -> if (cleared) driver.clearElixirSdk() else driver.assignElixirSdk() }) {
        // Clearing the SDK changes the project's roots, and a menu opened while the IDE takes that in can close.
        driver.waitForIndicators(1.minutes)
        toolsElixir("Choose Elixir SDK...")
        if (!driver.chooserShows()) throw GestureNotStarted("Choose Elixir SDK... showed no chooser")
        driver.chooser().closedAfter { driver.chooser().pickInRow(module, isSdk(sdk)) }
        var chosen: String? = null
        until { driver.moduleSdk(module).also { chosen = it } != null }
        chosen ?: "no SDK"
    }
}

/**
 * Tools > Elixir > Install Mix Deps (hex, rebar, deps.get, deps.compile): its run's console when it doesn't end with exit
 * code 0, else its notification.
 */
internal fun FeatureProbes.depsInstalledFromMenu(title: String): Reading = probe {
    driver.closeAllNotifications()
    val installed = finished(newRun { toolsElixir("Install Mix Deps (hex, rebar, deps.get, deps.compile)") })
    if (!installed.endsWith("exit code 0")) return@probe installed
    notice(title)
}

/**
 * Tools > Elixir > Sync Dependency Libraries, with the library [library] first removed from the project's libraries: its
 * notification, then whether the project view's External Libraries lists [shown].
 */
internal fun FeatureProbes.librarySynced(library: String, shown: String): Reading = probe {
    driver.withWriteAction {
        val table = utility(LibraryTables::class).getInstance().getLibraryTable(singleProject())
        table.getLibraryByName(library)?.let(table::removeLibrary) ?: throw GestureNotStarted("no library '$library' to remove")
    }
    val notice = noticed(SYNC_TITLE) { toolsElixir("Sync Dependency Libraries") }
    projectViewActivated()
    var listed = emptyList<String>()
    until(RUN) { externalLibraries().also { listed = it }.contains(shown) }
    "$notice\n" + if (shown in listed) "$shown listed" else "$shown not among $listed"
}

/** Find Action (Ctrl+Shift+A) from [file], [typed] and its match taken with Enter: the Project Structure page that opens. */
internal fun FeatureProbes.foundAction(file: String, typed: String): Reading = probe {
    started("GotoAction", editor(file, "", 0))
    driver.ideFrame { searchEverywherePopup { searchAndChooseFirst(typed, exactMatch = true) } }
    var page: String? = null
    until { runCatching { driver.projectStructurePage() }.getOrNull().also { page = it } != null }
    driver.closeProjectStructure()
    page ?: "no Project Structure page"
}

/** Tools > Elixir > Configure Elixir SDKs..., a small IDE's: the Settings page it opens, its path in the tree. */
internal fun FeatureProbes.settingsOpened(): Reading = probe {
    toolsElixir("Configure Elixir SDKs...")
    var page: List<String>? = null
    // A node's text is empty until the tree has drawn it.
    until { settingsPage().also { page = it }?.all(String::isNotEmpty) == true }
    driver.cancelSettings()
    page?.joinToString(" > ") ?: "no Settings page"
}

/**
 * Tools > Elixir > Delete All Elixir/Erlang SDKs..., Yes: its notification, then the banner of the Elixir file [file] once
 * opened.
 */
internal fun FeatureProbes.sdksDeleted(title: String, file: String): Reading = probe {
    val notice = noticed(title) {
        toolsElixir("Delete All Elixir/Erlang SDKs...")
        driver.ui.dialog(xQuery { byTitle("Delete All Elixir/Erlang SDKs") }).clickButtonText("Yes")
    }
    val opened = editor(file, "", 0).editor.getVirtualFile()
    var banner = emptyList<String>()
    until { driver.sdkBannerTexts(opened).also { banner = it }.isNotEmpty() }
    "$notice\n${banner.joinToString(" ").ifEmpty { "no banner" }}"
}

private fun FeatureProbes.toolsElixir(item: String) = driver.ideFrame {
    // The Main Menu button's own action isn't registered, and each of the menu's is.
    driver.pickInMenu(isItems = { it != null }) { openMenuItem("Tools", "Elixir", item) }
}

/** [gesture]'s notification titled [title]; notifications already shown are closed first, so none is taken for it. */
private fun FeatureProbes.noticed(title: String, gesture: () -> Unit): String {
    driver.closeAllNotifications()
    gesture()
    return notice(title)
}

/** The balloon titled [title]: its title and message, or, when none shows, the notifications there are. */
private fun FeatureProbes.notice(title: String): String {
    var shown = ""
    until(NOTICE) { balloonText(title).also { shown = it }.isNotEmpty() }
    return shown.ifEmpty { "no '$title' balloon; notifications: ${driver.getNotifications().map { "${it.getTitle()}: ${it.getContent()}" }}" }
}

private fun FeatureProbes.balloonText(title: String): String = runCatching {
    var text = ""
    driver.ideFrame {
        val balloon = balloon(title)
        // The message comes first, a wrapped line to a text, each but the last ending in its space.
        if (balloon.present()) text = "$title: ${balloon.getAllTexts().map { it.text }.filter { it != title }.joinToString("")}"
    }
    text
}.getOrDefault("")

/** The project view's External Libraries, expanded: its libraries. */
private fun FeatureProbes.externalLibraries(): List<String> = runCatching {
    var libraries = emptyList<String>()
    driver.ideFrame {
        projectView {
            projectViewTree.expandPath(EXTERNAL_LIBRARIES)
            libraries = projectViewTree.collectExpandedPaths().map { it.path }.filter { it.size == 2 && it[0] == EXTERNAL_LIBRARIES }.map { it[1] }
        }
    }
    libraries
}.getOrDefault(emptyList())

/** The page selected in the Settings tree, from its top, or null while Settings isn't open. */
private fun FeatureProbes.settingsPage(): List<String>? = runCatching {
    var page: List<String>? = null
    // The tree's root is hidden.
    driver.ideFrame { settingsDialog { page = settingsTree.collectSelectedPaths().singleOrNull()?.path?.drop(1) } }
    page
}.getOrNull()

private const val SYNC_TITLE = "Syncing Elixir dependency libraries"
private const val EXTERNAL_LIBRARIES = "External Libraries"

/** A notification balloon shows a few seconds after its action ends, and fades after. */
private val NOTICE = 30.seconds

@Remote("com.intellij.openapi.roots.libraries.LibraryTablesRegistrar")
private interface LibraryTables {
    fun getInstance(): LibraryTables
    fun getLibraryTable(project: Project): LibraryTable
}

@Remote("com.intellij.openapi.roots.libraries.LibraryTable")
private interface LibraryTable {
    fun getLibraryByName(name: String): Library?
    fun removeLibrary(library: Library)
}

@Remote("com.intellij.openapi.roots.libraries.Library")
private interface Library
