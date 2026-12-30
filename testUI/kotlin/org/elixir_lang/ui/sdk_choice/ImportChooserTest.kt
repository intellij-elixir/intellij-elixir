package org.elixir_lang.ui.sdk_choice

import com.intellij.driver.client.Driver
import com.intellij.driver.client.Remote
import com.intellij.driver.sdk.Project
import com.intellij.driver.sdk.getNotifications
import com.intellij.driver.sdk.getOpenProjects
import com.intellij.driver.sdk.invokeAction
import com.intellij.driver.sdk.ui.components.common.dialogs.newProjectDialog
import com.intellij.driver.sdk.ui.components.elements.JTreeUiComponent
import com.intellij.driver.sdk.ui.components.elements.textField
import com.intellij.driver.sdk.ui.components.idea.ProjectStructureUI
import com.intellij.driver.sdk.ui.ui
import com.intellij.driver.sdk.waitForIndicators
import org.elixir_lang.jps.shared.ElixirSdkTypeId.ELIXIR_SDK_TYPE_ID
import org.elixir_lang.ui.framework.core.INDEXING_TIMEOUT
import org.elixir_lang.ui.framework.core.clickButtonText
import org.elixir_lang.ui.framework.core.isSdk
import org.elixir_lang.ui.framework.core.projectStructure
import org.elixir_lang.ui.framework.core.selectItemByAccessibleName
import org.elixir_lang.ui.framework.core.selectItemFromList
import org.elixir_lang.ui.framework.core.waitUntilReady
import org.elixir_lang.ui.sdk_proof.ExpectedSdk
import org.elixir_lang.ui.sdk_proof.proveSdk
import org.elixir_lang.ui.sdk_settings.ERROR_OUTLINE
import org.elixir_lang.ui.sdk_settings.Homes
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
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/**
 * IntelliJ IDEA's Mix import, from File > New > Project from Existing Sources and Module from Existing Sources and from
 * Project Structure, and Project Structure's New Module. The import asks for the root, then the Mix projects found, then
 * an SDK for each top-level one, whose pick its apps share. Inside Project Structure the module is made into the dialog's
 * model, so Cancel drops it.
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
                checkRootAndList(rows, IMPORT_PROJECT, IMPORT_PROJECT, hub, listOf("alpha", "beta", HUB))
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
                checkNoSdkNotice(rows, IMPORT_PROJECT)
            }.onFailure { failure -> failed(rows, IMPORT_PROJECT, failure) }
        }
        rows.assertAllHeld()
    }

    @Test
    @EnabledOnOs(OS.LINUX)
    fun `Module from Existing Sources adds a Mix project left out before, on the Project SDK`() {
        val rows = Rows()
        launchIdea("ImportChooserTest-module") { homes ->
            val (erlang, elixir) = addSdksOnWelcomeScreen(homes.erlang.a, homes.elixir.a)
            val extra = stageLeftOut(homes, elixir)
            runCatching {
                openInThisWindow(extra.parent)
                checkLeftOut(rows, IMPORT_MODULE)
                fromExistingSources("ImportModule", extra, IMPORT_MODULE, EXTERNAL_MODEL, "Mix")
                importLeftOut(rows, IMPORT_MODULE, extra, elixir)
                checkImported(rows, IMPORT_MODULE, ExpectedSdk(elixir, homes.elixir.a), ExpectedSdk(erlang, homes.erlang.a))
            }.onFailure { failure -> failed(rows, IMPORT_MODULE, failure) }
        }
        rows.assertAllHeld()
    }

    @Test
    @EnabledOnOs(OS.LINUX)
    fun `Project Structure's Import Module lists a Mix project left out before, and its OK adds it`() {
        val rows = Rows()
        launchIdea("ImportChooserTest-structure-import") { homes ->
            val (erlang, elixir) = addSdksOnWelcomeScreen(homes.erlang.a, homes.elixir.a)
            val extra = stageLeftOut(homes, elixir)
            runCatching {
                openInThisWindow(extra.parent)
                checkLeftOut(rows, STRUCTURE_IMPORT)
                addInProjectStructure("Import Module")
                fromExistingSources(null, extra, IMPORT_MODULE, EXTERNAL_MODEL, "Mix")
                importLeftOut(rows, STRUCTURE_IMPORT, extra, elixir)
                ui.projectStructure {
                    val listed = appears("'$EXTRA' in the module tree", 30.seconds) { EXTRA in moduleTree() }
                    rows.check(STRUCTURE_IMPORT, "Project Structure lists '$EXTRA': ${moduleTree()}", listed)
                    clickButtonText("OK")
                }
                checkImported(rows, STRUCTURE_IMPORT, ExpectedSdk(elixir, homes.elixir.a), ExpectedSdk(erlang, homes.erlang.a))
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

    /** The wizard titled [title], from its first page: the root page shows [root], and the list after it [apps], all ticked. */
    private fun Driver.checkRootAndList(rows: Rows, row: String, title: String, root: Path, apps: List<String>) {
        val wizard = wizard(title)
        wizard.x(NEXT).click()
        val field = wizard.textField(ROOT_FIELD)
        rows.check(row, "the root page follows the first", appears("the root page", 30.seconds) { field.present() })
        rows.check(row, "its root is $root: '${field.text}'", field.text == root.toString())
        wizard.x(NEXT).click()
        val list = wizard.x(MIX_PROJECTS)
        rows.check(row, "the list of Mix projects follows the root page", appears("the list", 1.minutes) { list.present() })
        val chooser = cast(list.component, MixProjectsRef::class)
        val ticked = chooser.getMarkedElements().map { it.getName() }
        rows.check(row, "it lists $apps, all ticked: $ticked of ${chooser.getElementCount()}", ticked == apps && chooser.getElementCount() == apps.size)
    }

    /** The project [PLAIN] on the Project SDK [elixir], with a Mix project in its folder that it has seen and has no module for; that one's folder. */
    private fun stageLeftOut(homes: Homes, elixir: String): Path {
        val seen = $$"""
            <?xml version="1.0" encoding="UTF-8"?>
            <project version="4">
              <component name="ElixirSeenMixProjects" seeded="true">
                <option name="mixExsPaths"><list><option value="$PROJECT_DIR$/$$EXTRA/mix.exs" /></list></option>
              </component>
            </project>
        """.trimIndent()
        val files = mapOf(
            ".idea/misc.xml" to projectSdkXml(elixir, ELIXIR_SDK_TYPE_ID),
            ".idea/workspace.xml" to seen,
            "lib/$PLAIN.ex" to "defmodule Plain do\nend",
        )
        return mixNew(homes, EXTRA, root = stageProject(PLAIN, moduleIml("ELIXIR_MODULE"), files))
    }

    private fun Driver.checkLeftOut(rows: Rows, row: String) =
        rows.check(row, "the open leaves '$EXTRA' out: ${moduleNames()}", moduleNames() == listOf(PLAIN))

    /** The import of [stageLeftOut]'s Mix project at [extra], from the wizard's first page to its Create. */
    private fun Driver.importLeftOut(rows: Rows, row: String, extra: Path, elixir: String) {
        checkRootAndList(rows, row, IMPORT_MODULE, extra, listOf(EXTRA))
        walkWizard(rows, row, IMPORT_MODULE, EXTRA) {
            checkInherits(rows, row, EXTRA, elixir)
            rows.check(row, "there is no Project SDK row", !hasRow(PROJECT_ROW))
        }
    }

    /** [EXTRA] has a module on the Project SDK, [elixir], which works in it, and no notice asks for an SDK. */
    private fun Driver.checkImported(rows: Rows, row: String, elixir: ExpectedSdk, erlang: ExpectedSdk) {
        val set = appears("$EXTRA's SDK", 2.minutes) { sdkOf(EXTRA) == elixir.name && moduleInheritsSdk(EXTRA) }
        rows.check(row, "'$EXTRA' inherits '${elixir.name}': '${sdkOf(EXTRA)}'", set)
        rows.check(row, "the project has '$PLAIN' and '$EXTRA': ${moduleNames()}", moduleNames().toSet() == setOf(PLAIN, EXTRA))
        proveSdk(rows, row, EXTRA, "$EXTRA/", elixir, erlang)
        checkNoSdkNotice(rows, row)
    }

    private fun Driver.checkNoSdkNotice(rows: Rows, row: String) {
        waitForIndicators(INDEXING_TIMEOUT)
        val asking = notifications().filter { NOT_VALID in it }
        rows.check(row, "no notice asks for an SDK: $asking", asking.isEmpty())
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

    /** The title and content of every notification the IDE holds, the application's and each open project's. */
    private fun Driver.notifications(): List<String> =
        (listOf<Project?>(null) + getOpenProjects()).flatMap { getNotifications(it) }.map { "${it.getTitle()}: ${it.getContent()}" }

    private fun Driver.failed(rows: Rows, row: String, failure: Throwable) =
        failedRow(rows, row, failure) { cancelDialogs(IMPORT_PROJECT, IMPORT_MODULE, "New Module", "Project Structure") }

    private companion object {
        const val HUB = "hub"
        const val EXTRA = "extra"
        const val PLAIN = "plain"
        const val DROPPED = "dropped"
        const val KEPT = "kept"
        const val IMPORT_PROJECT = "Import Project"
        const val IMPORT_MODULE = "Import Module"
        const val STRUCTURE_IMPORT = "Project Structure Import Module"
        const val STRUCTURE_NEW = "Project Structure New Module"
        const val EXTERNAL_MODEL = "from external model"
        const val NOT_VALID = "Elixir SDK not valid"
        const val ROOT_FIELD = "//div[@class='TextFieldWithBrowseButton']//div[contains(@classhierarchy, 'javax.swing.JTextField ')]"
        const val MIX_PROJECTS = "//div[contains(@classhierarchy, 'com.intellij.ide.util.ElementsChooser ')]"
    }
}

/** The import's list of the Mix projects it found. The driver looks its elements' class up in the list's plugin. */
@Remote("com.intellij.ide.util.ElementsChooser", plugin = "org.elixir_lang")
internal interface MixProjectsRef {
    fun getElementCount(): Int
    fun getMarkedElements(): List<OtpAppRef>
}

@Remote("org.elixir_lang.mix.project.OtpApp", plugin = "org.elixir_lang")
internal interface OtpAppRef {
    fun getName(): String
}
