package org.elixir_lang.ui.sdk_settings

import com.intellij.driver.client.Driver
import com.intellij.driver.sdk.openFile
import com.intellij.driver.sdk.ui.ui
import com.intellij.driver.sdk.ui.components.elements.dialog
import com.intellij.driver.sdk.ui.xQuery
import org.elixir_lang.ui.framework.core.ERLANG_STEP_TITLE
import org.elixir_lang.ui.framework.core.sdksAt
import org.elixir_lang.ui.sdk_proof.ExpectedSdk
import org.elixir_lang.ui.sdk_proof.proveSdk
import org.junit.jupiter.api.Test

/**
 * On PyCharm's Settings > Elixir pages, in modal Settings, with a project open: deleting the Erlang SDK an Elixir SDK is
 * paired with asks nothing and is told once Settings closes, in a notice whose "Choose Erlang SDK..." opens the Elixir
 * SDK's page.
 */
class SettingsErlangStepTest {
    @Test
    fun `a delete is told after Settings closes`() {
        val rows = Rows()
        launchPyCharm("SettingsErlangStepTest") { homes ->
            closeInternalErrors("setup")
            pageRow(rows, DELETE) {
                val erlangA = addErlangOnPage(homes.erlang.a)
                val pick = addErlangOnPage(homes.erlang.b)
                val elixir = addElixirOnPage(homes.elixir.b, erlangA)
                deleteThePairedErlang(rows, homes, elixir, erlangA, pick)
            }
        }
        rows.assertAllHeld()
    }

    /**
     * With the project on [elixir] open and its source too: [erlangA], [elixir]'s Erlang SDK and alone at its home, deleted
     * on Settings > Elixir > Erlang SDKs asks nothing while Settings is open; once it closes, the notice and the banner tell
     * it, and the notice's "Choose Erlang SDK..." opens [elixir]'s page, where [pick] is picked and works.
     */
    private fun Driver.deleteThePairedErlang(rows: Rows, homes: Homes, elixir: String, erlangA: String, pick: String) {
        val row = DELETE
        openInThisWindow(stageProjectOn(NAME, elixir, pyCharm = true))
        openFile(STAGED_SOURCE, waitForCodeAnalysis = false)
        check(sdksAt(homes.erlang.a) == listOf(erlangA)) { "precondition: '$erlangA' is alone at its home" }
        inSettings(SdkPage.ERLANG) {
            removeRow(erlangA)
            applyRemovalAskingNothing(rows, row, erlangA, homes.erlang.a, ERLANG_STEP_TITLE)
        }
        val dialog = ui.dialog(xQuery { byTitle(SdkPage.ELIXIR.label) })
        val saved = checkDeletionNotice(rows, row, NAME, elixir, homes.elixir.b, erlangA, pick, dialog)
        proveSdk(rows, row, NAME, "", ExpectedSdk(saved, homes.elixir.b), ExpectedSdk(pick, homes.erlang.b))
    }

    private companion object {
        const val DELETE = "delete the paired Erlang SDK"
        const val NAME = "settings_erlang_step"
    }
}
