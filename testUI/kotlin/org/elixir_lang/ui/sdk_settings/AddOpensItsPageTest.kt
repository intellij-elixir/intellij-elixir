package org.elixir_lang.ui.sdk_settings

import com.intellij.driver.client.Driver
import com.intellij.driver.sdk.invokeAction
import com.intellij.driver.sdk.ui.components.common.IdeaFrameUI
import com.intellij.driver.sdk.ui.components.common.toolwindows.projectView
import com.intellij.driver.sdk.ui.components.elements.popupMenu
import com.intellij.driver.sdk.ui.components.idea.ProjectStructureUI
import com.intellij.driver.sdk.ui.ui
import com.intellij.driver.sdk.ui.xQuery
import org.elixir_lang.ui.framework.core.SDK_FIELD
import org.elixir_lang.ui.framework.core.addInJdkField
import org.elixir_lang.ui.framework.core.addedAt
import org.elixir_lang.ui.framework.core.choosePath
import org.elixir_lang.ui.framework.core.clickButtonText
import org.elixir_lang.ui.framework.core.clickJdkFieldRow
import org.elixir_lang.ui.framework.core.inProjectStructureSdks
import org.elixir_lang.ui.framework.core.isSdk
import org.elixir_lang.ui.framework.core.jdkFieldText
import org.elixir_lang.ui.framework.core.newErlangSdk
import org.elixir_lang.ui.framework.core.openDependencies
import org.elixir_lang.ui.framework.core.popupList
import org.elixir_lang.ui.framework.core.projectStructure
import org.elixir_lang.ui.framework.core.projectStructurePage
import org.elixir_lang.ui.framework.core.projectStructureShows
import org.elixir_lang.ui.framework.core.sdksAt
import org.elixir_lang.ui.framework.core.selectItemByAccessibleName
import org.elixir_lang.ui.framework.core.waitUntilReady
import org.elixir_lang.ui.sdk_choice.hasOwnSdk
import org.elixir_lang.ui.sdk_choice.mixExs
import org.elixir_lang.ui.sdk_choice.moduleIml
import org.elixir_lang.ui.sdk_choice.moduleSdk
import org.elixir_lang.ui.sdk_choice.open
import org.elixir_lang.ui.sdk_choice.projectSdk
import org.elixir_lang.ui.sdk_choice.stageElixirInstall
import org.elixir_lang.ui.sdk_choice.stageProject
import org.elixir_lang.ui.sdk_proof.ExpectedSdk
import org.elixir_lang.ui.sdk_proof.proveSdk
import org.junit.jupiter.api.Test
import java.awt.event.KeyEvent
import java.nio.file.Path
import kotlin.time.Duration.Companion.seconds

/**
 * On IntelliJ IDEA's Project Structure: an Erlang SDK added on the SDKs page needs nothing more, and an Elixir SDK added
 * in the Project page's SDK field or a module's Module SDK field opens on its own page, with the registered Erlang SDK
 * preselected, so OK saves it paired.
 */
class AddOpensItsPageTest {
    private val rows = Rows()

    @Test
    fun `an Elixir SDK added in a Project or Module SDK field opens on its page`() {
        // Staged before the IDE starts: a folder made after it is unknown to its file system, and File > Open can miss it.
        val first = stageProject(FIRST, moduleIml("ELIXIR_MODULE"), mapOf("mix.exs" to mixExs(FIRST)))
        val second = stageProject(SECOND, moduleIml("ELIXIR_MODULE"), mapOf("mix.exs" to mixExs(SECOND)))
        launchIdea("AddOpensItsPageTest") { homes ->
            val installs = stageElixirInstall()
            open(first)
            val frame = frameOf(FIRST)
            val erlang = row(ERLANG) { erlangOnItsOwn(frame, homes) }
            if (erlang != null) {
                row(PROJECT_FIELD) { detectedInTheProjectField(frame, installs, homes, erlang) }
                row(MODULE_FIELD) { fromDiskInTheModuleField(second, homes, erlang) }
            }
        }
        rows.assertAllHeld()
    }

    /** SDKs > Add New SDK > Erlang: its page has no SDK field and no dialog opens; OK registers it. Its name. */
    private fun Driver.erlangOnItsOwn(frame: IdeaFrameUI, homes: Homes): String {
        val made = frame.addedAt(homes.erlang.b) {
            val added = rowAddedBy { newErlangSdk(homes.erlang.b) }
            rows.check(ERLANG, "its page is selected: ${selectedRow()}", appears("its page", 10.seconds) { selectedRow() == added })
            rows.check(ERLANG, "its page has no SDK field", !x(SDK_FIELD).present())
            rows.check(ERLANG, "no dialog is over Project Structure", driver.dialogCount() == 1)
        }
        checkClosed(ERLANG)
        return made
    }

    /**
     * File > Project Structure > Project, the SDK field's Detected Elixir row: SDKs shows with the new SDK selected, asking
     * no Erlang step, [erlang] preselected and in its Name; the field holds it, and OK saves it paired as the project SDK,
     * which works in an editor.
     */
    private fun Driver.detectedInTheProjectField(frame: IdeaFrameUI, install: String, homes: Homes, erlang: String) {
        val elixir = frame.inProjectStructureSdks {
            val rowsBefore = sdkRows().toSet()
            driver.selectItemByAccessibleName("Project structure categories", "Project")
            clickJdkFieldRow { "installs/elixir" in it }
            driver.checkNoErlangStep(rows, PROJECT_FIELD)
            val elixir = onItsPage(PROJECT_FIELD, rowsBefore, erlang, homes.erlang.bVersion)
            driver.selectItemByAccessibleName("Project structure categories", "Project")
            val field = jdkFieldText()
            // The page's Name reaches the SDK only at OK, so until then the field draws the name the SDK was added with.
            val added = elixir.removeSuffix(" (Erlang ${homes.erlang.bVersion})")
            rows.check(PROJECT_FIELD, "the Project SDK field holds it, as '$added': $field", isSdk(added)(field))
            clickButtonText("OK")
            elixir
        }
        checkSaved(PROJECT_FIELD, install, elixir, erlang)
        rows.check(PROJECT_FIELD, "it is the project SDK: ${projectSdk()}", projectSdk() == elixir)
        proveSdk(rows, PROJECT_FIELD, FIRST, "", ExpectedSdk(elixir, install), ExpectedSdk(erlang, homes.erlang.b))
    }

    /**
     * Open Module Settings on [project], a project with no SDK, then the Module SDK field's Add SDK > Elixir from disk: the
     * question whether to make it the project's too is answered No; then SDKs shows with it selected and [erlang]
     * preselected, and OK saves it paired as the module's own SDK, which works in an editor.
     */
    private fun Driver.fromDiskInTheModuleField(project: Path, homes: Homes, erlang: String) {
        openInThisWindow(project)
        rows.check(MODULE_FIELD, "the project has no SDK: ${projectSdk()}", projectSdk() == null)
        openModuleSettings(frameOf(SECOND))
        val elixir = ui.projectStructure().run {
            waitUntilReady()
            driver.selectItemByAccessibleName("Project structure categories", "SDKs")
            val rowsBefore = sdkRows().toSet()
            // Open Module Settings picked the module, and Modules keeps the pick.
            openDependencies()
            addInJdkField(FROM_DISK_IN_GROUP)
            driver.choosePath(SdkPage.ELIXIR.chooserTitle, homes.elixir.a)
            val asked = appears("the question '$CREATE_SDK'", 30.seconds) { driver.dialogShown(CREATE_SDK) }
            rows.check(MODULE_FIELD, "the question '$CREATE_SDK' is asked", asked)
            driver.ui.x(xQuery { byTitle(CREATE_SDK) }).clickButtonText("No")
            val elixir = onItsPage(MODULE_FIELD, rowsBefore, erlang, homes.erlang.bVersion)
            clickButtonText("OK")
            elixir
        }
        checkSaved(MODULE_FIELD, homes.elixir.a, elixir, erlang)
        rows.check(MODULE_FIELD, "it is the module's own SDK: ${moduleSdk(SECOND)}", hasOwnSdk(SECOND, elixir))
        rows.check(MODULE_FIELD, "the project still has no SDK: ${projectSdk()}", projectSdk() == null)
        proveSdk(rows, MODULE_FIELD, SECOND, "", ExpectedSdk(elixir, homes.elixir.a), ExpectedSdk(erlang, homes.erlang.b))
    }

    /**
     * The SDKs page shows, with the one row not in [rowsBefore] selected and its page preselecting [erlang], at [version],
     * whose name the Name field and the row then take; the new SDK's name.
     */
    private fun ProjectStructureUI.onItsPage(row: String, rowsBefore: Set<String>, erlang: String, version: String): String {
        val shown = appears("the SDKs page", 30.seconds) { driver.projectStructureShows("SDKs") }
        rows.check(row, "Project Structure shows SDKs: ${driver.projectStructurePage()}", shown)
        val added = sdkRows() - rowsBefore
        rows.check(row, "the new SDK's row is selected: ${selectedRow()} of $added", added.size == 1 && selectedRow() == added.single())
        checkPreselects(rows, row, erlang)
        // A name already taken gets a " (2)" after the Erlang's, so the Erlang's is looked for within the name.
        val named = appears("the Name to follow the Erlang", 10.seconds) { nameField().text.let { " (Erlang $version)" in it && it == selectedRow() } }
        val elixir = selectedRow().orEmpty()
        rows.check(row, "the Name field and the row follow Erlang $version: '${nameField().text}'", named)
        return elixir
    }

    /** Open Module Settings from the Project view's node of [SECOND]'s module, which opens Project Structure on it. */
    private fun Driver.openModuleSettings(frame: IdeaFrameUI) {
        invokeAction("ActivateProjectToolWindow", now = false, component = frame.component)
        frame.projectView { projectViewTree.rightClickPath(SECOND, fullMatch = false) }
        frame.popupMenu().select("Open Module Settings")
    }

    private fun Driver.checkClosed(row: String) =
        rows.check(row, "OK closes Project Structure", appears("Project Structure to close", 30.seconds) { !ui.projectStructure().present() })

    private fun Driver.checkSaved(row: String, elixirHome: String, elixir: String, erlang: String) {
        checkClosed(row)
        val elixirs = sdksAt(elixirHome)
        rows.check(row, "the Elixir SDK is in the table: $elixirs", elixir in elixirs)
        checkPaired(rows, row, elixir, erlang)
    }

    /** [body] as [row]: a throw is that row's failure, with what it left open closed; the IDE reports no error during it. */
    private fun <T> Driver.row(row: String, body: Driver.() -> T): T? {
        var result: T? = null
        val errors = errorsDuring(row) {
            runCatching { result = body() }.onFailure { failure ->
                runCatching { popupList().keyboard { key(KeyEvent.VK_ESCAPE) } }
                failedErlangStepRow(rows, row, failure) {
                    runCatching { if (dialogShown(CREATE_SDK)) ui.x(xQuery { byTitle(CREATE_SDK) }).clickButtonText("No") }
                    closeProjectStructure()
                }
            }
        }
        rows.check(row, "no IDE error: $errors", errors.isEmpty())
        return result
    }

    private companion object {
        const val FIRST = "opens_page_first"
        const val SECOND = "opens_page_second"

        /** The Module SDK field's question, on a project with no SDK, whether the new SDK is the project's too. */
        const val CREATE_SDK = "Create SDK"

        const val ERLANG = "an Erlang SDK added on the SDKs page needs no more"
        const val PROJECT_FIELD = "a Detected Elixir in the Project SDK field opens on its page"
        const val MODULE_FIELD = "an Elixir from disk in the Module SDK field opens on its page"
    }
}
