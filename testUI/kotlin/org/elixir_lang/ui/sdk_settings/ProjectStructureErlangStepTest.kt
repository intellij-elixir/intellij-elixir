package org.elixir_lang.ui.sdk_settings

import com.intellij.driver.client.Driver
import com.intellij.driver.sdk.openFile
import com.intellij.driver.sdk.ui.components.common.ideFrame
import com.intellij.driver.sdk.ui.components.common.welcomeScreen
import com.intellij.driver.sdk.ui.components.elements.WindowUiComponent
import com.intellij.driver.sdk.ui.components.idea.ProjectStructureUI
import org.elixir_lang.ui.framework.core.ERLANG_STEP_TITLE
import org.elixir_lang.ui.framework.core.addElixirSdkFromDisk
import org.elixir_lang.ui.framework.core.addErlangSdkFromDisk
import org.elixir_lang.ui.framework.core.clickButtonText
import org.elixir_lang.ui.framework.core.ensureWelcomeScreenInForeground
import org.elixir_lang.ui.framework.core.inProjectStructureSdks
import org.elixir_lang.ui.framework.core.sdksAt
import org.elixir_lang.ui.sdk_choice.open
import org.elixir_lang.ui.sdk_choice.sdkDialog
import org.elixir_lang.ui.sdk_proof.ExpectedSdk
import org.elixir_lang.ui.sdk_proof.proveSdk
import org.junit.jupiter.api.Test
import kotlin.time.Duration.Companion.seconds

/**
 * On IntelliJ IDEA's Project Structure > SDKs: from the welcome screen with no project open, renaming the Erlang SDK an
 * Elixir SDK is paired with updates the pairing; with a project open, deleting it asks nothing and is told once the
 * dialog closes, in a notice whose "Choose Erlang SDK..." opens the Elixir SDK's page.
 */
class ProjectStructureErlangStepTest {
    @Test
    fun `the pairing follows a rename and a delete is told after the dialog closes`() {
        val rows = Rows()
        launchIdea("ProjectStructureErlangStepTest") { homes ->
            ensureWelcomeScreenInForeground()
            closeInternalErrors("setup")
            var paired: Pair<String, String>? = null
            welcomeScreen {
                val erlangA = addErlangSdkFromDisk(homes.erlang.a)
                val erlangB = addErlangSdkFromDisk(homes.erlang.b)
                renameThePairedErlang(rows, homes, erlangB)
                paired = pageRow(rows, DELETE) { addElixirSdkFromDisk(homes.elixir.a, erlangA) to erlangA }
            }
            paired?.let { (elixir, erlangA) -> pageRow(rows, DELETE) { deleteThePairedErlang(rows, homes, elixir, erlangA) } }
        }
        rows.assertAllHeld()
    }

    /**
     * An Elixir SDK paired with [erlangB], renamed from the welcome screen with no project open: the pairing follows the
     * name at Apply, and a second Apply in the same dialog (for a rename of the Elixir SDK) keeps it.
     */
    private fun WindowUiComponent.renameThePairedErlang(rows: Rows, homes: Homes, erlangB: String) {
        val row = "rename the paired Erlang SDK"
        runCatching {
            val elixir = addElixirSdkFromDisk(homes.elixir.b, erlangB)
            val renamed = "$erlangB renamed"
            val elixirRenamed = "$elixir renamed"
            inProjectStructureSdks {
                rename(erlangB, renamed)
                clickApply()
                appears("the rename applied", 10.seconds) { driver.stored(elixir).pairedErlang == renamed }
                val applied = driver.stored(elixir).pairedErlang
                rows.check(row, "after Apply the stored pairing '$applied' is the new name '$renamed'", applied == renamed)
                rename(elixir, elixirRenamed)
                clickApply()
                appears("the Elixir SDK's rename applied", 10.seconds) { runCatching { driver.stored(elixirRenamed) }.isSuccess }
                clickButtonText("OK")
            }
            val paired = driver.stored(elixirRenamed).pairedErlang
            rows.check(row, "after a second Apply the stored pairing '$paired' is the new name '$renamed'", paired == renamed)
        }.onFailure { failure -> driver.failed(rows, row, failure) }
    }

    /** The SDK named [name] selected on the SDKs page and its name field set to [newName]. */
    private fun ProjectStructureUI.rename(name: String, newName: String) {
        selectSdk(name)
        nameField().text = newName
    }

    /**
     * With the project on [elixir] open and its source too: [erlangA], [elixir]'s Erlang SDK and alone at its home, deleted
     * on Project Structure > SDKs asks nothing while the dialog is open; once it closes, the notice and the banner tell it,
     * and the notice's "Choose Erlang SDK..." opens [elixir]'s page, where the Erlang SDK at the other home is picked and
     * works.
     */
    private fun Driver.deleteThePairedErlang(rows: Rows, homes: Homes, elixir: String, erlangA: String) {
        val row = DELETE
        open(stageProjectOn(NAME, elixir, pyCharm = false))
        openFile(STAGED_SOURCE, waitForCodeAnalysis = false)
        check(sdksAt(homes.erlang.a) == listOf(erlangA)) { "precondition: '$erlangA' is alone at its home" }
        val pick = sdksAt(homes.erlang.b).single()
        ideFrame {
            inProjectStructureSdks {
                selectSdk(erlangA)
                x(LIST_REMOVE).click()
                applyRemovalAskingNothing(rows, row, erlangA, homes.erlang.a, ERLANG_STEP_TITLE)
            }
        }
        val saved = checkDeletionNotice(rows, row, NAME, elixir, homes.elixir.a, erlangA, pick, sdkDialog())
        proveSdk(rows, row, NAME, "", ExpectedSdk(saved, homes.elixir.a), ExpectedSdk(pick, homes.erlang.b))
    }

    private fun Driver.failed(rows: Rows, row: String, failure: Throwable) =
        failedErlangStepRow(rows, row, failure) { closeProjectStructure() }

    private companion object {
        const val DELETE = "delete the paired Erlang SDK"
        const val NAME = "erlang_step"
    }
}
