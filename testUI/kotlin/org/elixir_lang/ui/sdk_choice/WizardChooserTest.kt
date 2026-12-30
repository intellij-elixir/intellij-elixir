package org.elixir_lang.ui.sdk_choice

import com.intellij.driver.client.Driver
import com.intellij.driver.sdk.getOpenProjects
import com.intellij.driver.sdk.invokeAction
import com.intellij.driver.sdk.ui.components.common.dialogs.NewProjectDialogUI
import com.intellij.driver.sdk.ui.components.common.dialogs.newProjectDialog
import com.intellij.driver.sdk.ui.components.common.welcomeScreen
import com.intellij.driver.sdk.ui.components.elements.textField
import org.elixir_lang.jps.shared.ElixirSdkTypeId.ELIXIR_SDK_TYPE_ID
import org.elixir_lang.ui.framework.core.addElixirSdkFromDisk
import org.elixir_lang.ui.framework.core.isSdk
import org.elixir_lang.ui.sdk_proof.ExpectedSdk
import org.elixir_lang.ui.sdk_proof.proveSdk
import org.elixir_lang.ui.sdk_settings.Rows
import org.elixir_lang.ui.sdk_settings.appears
import org.elixir_lang.ui.sdk_settings.failedRow
import org.elixir_lang.ui.sdk_settings.launchIdea
import org.elixir_lang.ui.sdk_settings.openInThisWindow
import org.junit.jupiter.api.Test
import java.nio.file.Path
import javax.swing.JTextField
import kotlin.io.path.exists
import kotlin.io.path.readText
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/**
 * IntelliJ IDEA's New Project and New Module wizards, Elixir generator, ask with the SDK rows. New Project's Project SDK
 * row opens on the newest Elixir SDK, and its module's row on inheriting it, which Create makes so. New Module has a row
 * for its module only, opening on the open project's Elixir SDK, and leaves the project's module as it was.
 */
class WizardChooserTest {
    @Test
    fun `New Project gives the project the newest Elixir SDK and the module inherits it`() {
        val rows = Rows()
        launchIdea("WizardChooserTest-project") { homes ->
            val (erlang, newest) = addSdksOnWelcomeScreen(homes.erlang.a, homes.elixir.b)
            lateinit var older: String
            welcomeScreen { older = addElixirSdkFromDisk(homes.elixir.a, erlang) }
            val location = stageSources(PROJECT, mapOf(".git/HEAD" to "ref: refs/heads/main", "README.md" to "# Mine"))
            val before = usersFiles(location)
            runCatching {
                welcomeScreen { createNewProjectButton.click() }
                newProjectDialog {
                    chooseProjectType("Elixir")
                    nameTextField.text = PROJECT
                    locationField.text = location.parent.toString()
                    checkOpensInheriting(rows, NEW_PROJECT, PROJECT, newest)
                    val items = rowItems(PROJECT_ROW)
                    rows.check(NEW_PROJECT, "the Project SDK row lists '$older' too: $items", items.any(isSdk(older)))
                    createButton.click()
                }
                val created = appears("the created project", 3.minutes) {
                    project(PROJECT)?.let { Path.of(it.getBasePath(), "mix.exs").exists() } == true
                }
                rows.check(NEW_PROJECT, "the created project opens with the mix.exs `mix new` wrote", created)
                val after = usersFiles(location)
                rows.check(NEW_PROJECT, "the files already in the location keep their text $before: $after", after == before)
                val set = appears("the project SDK", 30.seconds) { projectSdk() == newest }
                rows.check(NEW_PROJECT, "the project SDK '${projectSdk()}' is '$newest'", set)
                rows.check(NEW_PROJECT, "the module inherits it: '${moduleSdk()}'", moduleInheritsSdk() && moduleSdk() == newest)
                proveSdk(rows, NEW_PROJECT, PROJECT, "", ExpectedSdk(newest, homes.elixir.b), ExpectedSdk(erlang, homes.erlang.a))
            }.onFailure { failure -> failedClosingWizard(rows, NEW_PROJECT, failure) }
        }
        rows.assertAllHeld()
    }

    @Test
    fun `New Module makes its own module, inheriting the project's Elixir SDK`() {
        val rows = Rows()
        launchIdea("WizardChooserTest-module") { homes ->
            val (erlang, elixir) = addSdksOnWelcomeScreen(homes.erlang.a, homes.elixir.a)
            val files = mapOf(".idea/misc.xml" to projectSdkXml(elixir, ELIXIR_SDK_TYPE_ID), "lib/$PLAIN.ex" to "defmodule Plain do\nend")
            val project = stageProject(PLAIN, moduleIml("ELIXIR_MODULE"), files)
            val plainIml = project.resolve("$PLAIN.iml")
            val before = rootEntries(plainIml)
            runCatching {
                openInThisWindow(project)
                invokeAction("NewModule", now = false)
                newProjectDialog {
                    chooseProjectType("Elixir")
                    nameTextField.text = EXTRA
                    checkInherits(rows, NEW_MODULE, EXTRA, elixir)
                    rows.check(NEW_MODULE, "there is no Project SDK row", !hasRow(PROJECT_ROW))
                    createButton.click()
                }
                val made = appears("module '$EXTRA'", 3.minutes) { EXTRA in moduleNames() }
                rows.check(NEW_MODULE, "the project has module '$EXTRA' beside '$PLAIN': ${moduleNames()}", made && PLAIN in moduleNames())
                val inherits = appears("the module to inherit", 30.seconds) { moduleInheritsSdk(EXTRA) && moduleSdk(EXTRA) == elixir }
                rows.check(NEW_MODULE, "'$EXTRA' inherits the project's '$elixir': '${moduleSdk(EXTRA)}'", inherits)
                // The save writes both module files, so once the new one is there the project's is as the route left it.
                invokeAction("SaveAll", now = false)
                val iml = project.resolve("$EXTRA/$EXTRA.iml")
                rows.check(NEW_MODULE, "'$EXTRA''s module file is saved at $iml", appears("$iml", 30.seconds) { iml.exists() })
                val after = rootEntries(plainIml)
                rows.check(NEW_MODULE, "'$PLAIN''s .iml keeps its content and entries $before: $after", after == before)
                proveSdk(rows, NEW_MODULE, EXTRA, "$EXTRA/", ExpectedSdk(elixir, homes.elixir.a), ExpectedSdk(erlang, homes.erlang.a))
            }.onFailure { failure -> failedClosingWizard(rows, NEW_MODULE, failure) }
        }
        rows.assertAllHeld()
    }

    private val NewProjectDialogUI.locationField
        get() = textField { and(byType(JTextField::class.java), byAccessibleName("Location:")) }

    /** The text of each file the user had in [location] before the wizard made a project there, or none for one gone. */
    private fun usersFiles(location: Path): List<String?> =
        listOf(".git/HEAD", "README.md").map { path -> location.resolve(path).takeIf { it.exists() }?.readText() }

    /** The content root and dependency lines of the module file [iml]. */
    private fun rootEntries(iml: Path): List<String> = imlLines(iml, "<content", "<orderEntry")

    private fun Driver.project(name: String) = getOpenProjects().firstOrNull { it.getName() == name }

    private fun Driver.failedClosingWizard(rows: Rows, row: String, failure: Throwable) =
        failedRow(rows, row, failure) { cancelDialogs("New Project", "New Module") }

    private companion object {
        const val PROJECT = "wizard_chooser"
        const val PLAIN = "plain"
        const val EXTRA = "extra"
        const val NEW_PROJECT = "New Project"
        const val NEW_MODULE = "New Module"
    }
}
