package org.elixir_lang.ui.sdk_choice

import com.intellij.driver.client.Driver
import com.intellij.driver.sdk.Project
import com.intellij.driver.sdk.getNotifications
import com.intellij.driver.sdk.getOpenProjects
import com.intellij.driver.sdk.invokeAction
import com.intellij.driver.sdk.ui.components.common.dialogs.newProjectDialog
import com.intellij.driver.sdk.ui.components.common.welcomeScreen
import com.intellij.driver.sdk.ui.components.elements.JTreeUiComponent
import com.intellij.driver.sdk.ui.components.idea.ProjectStructureUI
import com.intellij.driver.sdk.ui.ui
import com.intellij.driver.sdk.waitForIndicators
import org.elixir_lang.ui.framework.core.INDEXING_TIMEOUT
import org.elixir_lang.ui.framework.core.addElixirSdkFromDisk
import org.elixir_lang.ui.framework.core.clickButtonText
import org.elixir_lang.ui.framework.core.isSdk
import org.elixir_lang.ui.framework.core.projectStructure
import org.elixir_lang.ui.framework.core.sdksAt
import org.elixir_lang.ui.framework.core.selectItemByAccessibleName
import org.elixir_lang.ui.framework.core.selectItemFromList
import org.elixir_lang.ui.framework.core.waitUntilReady
import org.elixir_lang.ui.sdk_proof.ExpectedSdk
import org.elixir_lang.ui.sdk_proof.proveSdk
import org.elixir_lang.ui.sdk_settings.ERROR_OUTLINE
import org.elixir_lang.ui.sdk_settings.Rows
import org.elixir_lang.ui.sdk_settings.appears
import org.elixir_lang.ui.sdk_settings.failedRow
import org.elixir_lang.ui.sdk_settings.launchIdea
import org.elixir_lang.ui.sdk_settings.openInThisWindow
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.condition.EnabledOnOs
import org.junit.jupiter.api.condition.OS
import java.nio.file.Path
import javax.swing.JTree
import kotlin.io.path.exists
import kotlin.io.path.readLines
import kotlin.io.path.readText
import kotlin.io.path.writeText
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/**
 * IntelliJ IDEA's Mix import, from File > New > Project from Existing Sources and Module from Existing Sources and from
 * Project Structure, and Project Structure's New Module: each asks with an SDK row for the module it makes, the import's
 * for its root, whose pick every module it makes gets. Inside Project Structure the module is made into the dialog's
 * model, so Cancel drops it, and OK saves the tool manager its row's entry chose.
 */
class ImportChooserTest {
    @Test
    @EnabledOnOs(OS.LINUX)
    fun `Project from Existing Sources gives every app of an umbrella the pick`() {
        val rows = Rows()
        launchIdea("ImportChooserTest-project") { homes ->
            val (erlang, elixir) = addSdksOnWelcomeScreen(homes.erlang.a, homes.elixir.a)
            val hub = mixNew(homes, HUB, umbrella = true)
            runCatching {
                fromExistingSources("ImportProject", hub, IMPORT_PROJECT, EXTERNAL_MODEL, "Mix")
                walkWizard(rows, IMPORT_PROJECT, IMPORT_PROJECT, HUB) {
                    checkOpensInheriting(rows, IMPORT_PROJECT, HUB, elixir)
                    for (app in listOf("alpha", "beta")) rows.check(IMPORT_PROJECT, "'$app' has no row", !hasRow(app))
                    pickInRow(HUB, isSdk(elixir))
                }
                waitForProject(hub)
                for (app in listOf(HUB, "alpha", "beta")) {
                    val set = appears("$app's SDK", 30.seconds) { hasOwnSdk(app, elixir) }
                    rows.check(IMPORT_PROJECT, "'$app''s own SDK '${sdkOf(app)}' is the pick '$elixir'", set)
                    proveSdk(rows, IMPORT_PROJECT, app, folderOf(hub, app), ExpectedSdk(elixir, homes.elixir.a), ExpectedSdk(erlang, homes.erlang.a))
                }
            }.onFailure { failure -> failed(rows, IMPORT_PROJECT, failure) }
        }
        rows.assertAllHeld()
    }

    @Test
    @EnabledOnOs(OS.LINUX)
    fun `Module from Existing Sources runs the deps tasks on the pick`() {
        val rows = Rows()
        launchIdea("ImportChooserTest-module") { homes ->
            val (erlang, _) = addSdksOnWelcomeScreen(homes.erlang.a, homes.elixir.a)
            lateinit var elixir: String
            welcomeScreen { elixir = addElixirSdkFromDisk(homes.elixir.b, erlang) }
            val plain = stagePlain()
            val other = mixNew(homes, OTHER)
            val mixExs = other.resolve("mix.exs")
            mixExs.writeText(RECORD_HOME + mixExs.readText())
            runCatching {
                openInThisWindow(plain)
                fromExistingSources("ImportModule", other, IMPORT_MODULE, EXTERNAL_MODEL, "Mix")
                walkWizard(rows, IMPORT_MODULE, IMPORT_MODULE, OTHER) { pickInRow(OTHER, isSdk(elixir)) }
                val set = appears("$OTHER's SDK", 2.minutes) { sdkOf(OTHER) == elixir }
                rows.check(IMPORT_MODULE, "'$OTHER''s SDK '${sdkOf(OTHER)}' is the pick '$elixir'", set)
                proveSdk(rows, IMPORT_MODULE, OTHER, folderOf(other, OTHER), ExpectedSdk(elixir, homes.elixir.b), ExpectedSdk(erlang, homes.erlang.a))
                val ranWith = other.resolve(RAN_WITH).takeIf { it.exists() }?.readLines().orEmpty().map { Path.of(it).toRealPath() }
                val pickHome = Path.of(homes.elixir.b).toRealPath()
                rows.check(IMPORT_MODULE, "mix ran with the pick's home $pickHome only: $ranWith", ranWith.isNotEmpty() && ranWith.all { it == pickHome })
                waitForIndicators(INDEXING_TIMEOUT)
                val unpaired = notifications().filter { NO_ERLANG_SDK in it }
                rows.check(IMPORT_MODULE, "no notification says an SDK has no Erlang SDK: $unpaired", unpaired.isEmpty())
            }.onFailure { failure -> failed(rows, IMPORT_MODULE, failure) }
        }
        rows.assertAllHeld()
    }

    @Test
    @EnabledOnOs(OS.LINUX)
    fun `Project Structure's Import Module takes mise's entry, and its OK turns mise on`() {
        val rows = Rows()
        launchIdea("ImportChooserTest-structure-import", { withEnv("PATH", stubbedPath()) }) { homes ->
            val install = stageElixirInstall()
            val plain = stagePlain()
            val hub = mixNew(homes, HUB, umbrella = true)
            pinWithMise(hub, install, homes.erlang)
            runCatching {
                openInThisWindow(plain)
                val before = toolManagersShowMiseOn()
                addInProjectStructure("Import Module")
                fromExistingSources(null, hub, IMPORT_MODULE, EXTERNAL_MODEL, "Mix")
                val entry = miseEntry(Path.of(install).fileName.toString(), homes.erlang.bVersion)
                walkWizard(rows, STRUCTURE_IMPORT, IMPORT_MODULE, HUB) {
                    val held = appears("the entry", 30.seconds) { holds(HUB, entry) }
                    rows.check(STRUCTURE_IMPORT, "'$HUB''s row holds '$entry': '${rowText(HUB)}'", held)
                    rows.check(STRUCTURE_IMPORT, "mise's environment box is enabled", environmentBox().run { shows() && isEnabled() })
                }
                ui.projectStructure { clickButtonText("OK") }
                for (app in listOf(HUB, "alpha", "beta")) {
                    val set = appears("$app's SDK", 30.seconds) { sdkOf(app)?.let { it in sdksAt(install) } == true }
                    rows.check(STRUCTURE_IMPORT, "'$app''s SDK '${sdkOf(app)}' is at mise's install", set)
                    proveAtMise(rows, STRUCTURE_IMPORT, app, folderOf(hub, app), sdkOf(app), install, homes.erlang.b)
                }
                val after = toolManagersShowMiseOn()
                rows.check(STRUCTURE_IMPORT, "Tool Managers shows mise on after OK, ${onOff(before)} before: ${onOff(after)}", after && !before)
            }.onFailure { failure -> failed(rows, STRUCTURE_IMPORT, failure) }
        }
        rows.assertAllHeld()
    }

    @Test
    fun `Project Structure's New Module wants a pick, and is dropped on Cancel and kept with the pick on OK`() {
        val rows = Rows()
        launchIdea("ImportChooserTest-structure-new") { homes ->
            val (erlang, elixir) = addSdksOnWelcomeScreen(homes.erlang.a, homes.elixir.a)
            val plain = stagePlain()
            runCatching {
                openInThisWindow(plain)
                newModuleInProjectStructure(rows, DROPPED, elixir)
                ui.projectStructure { clickButtonText("Cancel") }
                val dropped = !appears("module '$DROPPED'", 10.seconds) { DROPPED in moduleNames() }
                rows.check(STRUCTURE_NEW, "Cancel leaves no module '$DROPPED': ${moduleNames()}", dropped)
                newModuleInProjectStructure(rows, KEPT, elixir)
                ui.projectStructure { clickButtonText("OK") }
                val set = appears("$KEPT's SDK", 2.minutes) { sdkOf(KEPT) == elixir }
                rows.check(STRUCTURE_NEW, "OK leaves '$KEPT' with the pick '$elixir' as its SDK: '${sdkOf(KEPT)}'", set)
                proveSdk(rows, STRUCTURE_NEW, KEPT, "$KEPT/", ExpectedSdk(elixir, homes.elixir.a), ExpectedSdk(erlang, homes.erlang.a))
            }.onFailure { failure -> failed(rows, STRUCTURE_NEW, failure) }
        }
        rows.assertAllHeld()
    }

    /**
     * Project Structure > Modules > + > New Module, Elixir, named [name]: with no SDK to inherit, Create leaves the wizard
     * open until [elixir] is picked. Project Structure stays open, listing it.
     */
    private fun Driver.newModuleInProjectStructure(rows: Rows, name: String, elixir: String) {
        addInProjectStructure("New Module")
        newProjectDialog {
            chooseProjectType("Elixir")
            nameTextField.text = name
            rows.check(STRUCTURE_NEW, "'$name''s row opens on no SDK: '${rowText(name)}'", isNoSdk(rowText(name)))
            createButton.click()
            val refused = appears("the row's outline", 10.seconds) { rowOutline(name) == ERROR_OUTLINE } && present()
            rows.check(STRUCTURE_NEW, "Create with no pick outlines the row and leaves the wizard open", refused)
            pickInRow(name, isSdk(elixir))
            createButton.click()
        }
        // `mix new`'s progress blocks the dialog until the module is made, and a click on it then is lost.
        ui.projectStructure {
            check(appears("'$name' in the module tree", 2.minutes) { name in moduleTree() }) { "Project Structure lists no '$name': ${moduleTree()}" }
        }
    }

    /** Project Structure opened on Modules, and its + > [item]. */
    private fun Driver.addInProjectStructure(item: String) {
        invokeAction("ShowProjectStructureSettings", now = false)
        ui.projectStructure {
            waitUntilReady()
            driver.selectItemByAccessibleName("Project structure categories", "Modules")
            xx("//div[@class='ActionButton' and (@accessiblename='Add' or @myicon='add.svg')]").list().first().click()
        }
        selectItemFromList(item)
    }

    /** The module names Project Structure's Modules page lists, uncommitted ones included. */
    private fun ProjectStructureUI.moduleTree(): List<String> =
        xx(JTreeUiComponent::class.java) { byType(JTree::class.java) }.list().flatMap { tree -> tree.collectExpandedPaths().map { it.path.last() } }

    /** [module]'s folder, as the step takes it, in the Mix project at [root], whose apps are under `apps`: absolute, as the project that is open holds neither. */
    private fun folderOf(root: Path, module: String): String = if (module == root.fileName.toString()) "$root/" else "$root/apps/$module/"

    private fun stagePlain(): Path = stageProject(PLAIN, moduleIml("ELIXIR_MODULE"), mapOf("lib/$PLAIN.ex" to "defmodule Plain do\nend"))

    /** The SDK of the module named [name], or null while there is no such module. */
    private fun Driver.sdkOf(name: String): String? = runCatching { moduleSdk(name) }.getOrNull()

    /** The content of every notification the IDE holds, the application's and each open project's. */
    private fun Driver.notifications(): List<String> =
        (listOf<Project?>(null) + getOpenProjects()).flatMap { getNotifications(it) }.map { it.getContent() }

    private fun onOff(on: Boolean) = if (on) "on" else "off"

    private fun Driver.failed(rows: Rows, row: String, failure: Throwable) =
        failedRow(rows, row, failure) { cancelDialogs(IMPORT_PROJECT, IMPORT_MODULE, "New Module", "Project Structure") }

    private companion object {
        const val HUB = "hub"
        const val OTHER = "other"
        const val PLAIN = "plain"
        const val DROPPED = "dropped"
        const val KEPT = "kept"
        const val IMPORT_PROJECT = "Import Project"
        const val IMPORT_MODULE = "Import Module"
        const val STRUCTURE_IMPORT = "Project Structure Import Module"
        const val STRUCTURE_NEW = "Project Structure New Module"
        const val EXTERNAL_MODEL = "from external model"
        const val NO_ERLANG_SDK = "no Erlang SDK"
        const val RAN_WITH = "mix-ran-with"

        /** Appends the home of the Elixir running Mix to [RAN_WITH] beside `mix.exs`, each time Mix loads the project. */
        const val RECORD_HOME =
            "File.write!(Path.join(__DIR__, \"$RAN_WITH\"), Path.expand(\"../..\", to_string(:code.lib_dir(:elixir))) <> \"\\n\", [:append])\n\n"
    }
}
