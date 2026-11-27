package org.elixir_lang.ui.sdk_choice

import com.intellij.driver.client.Driver
import com.intellij.driver.sdk.ui.components.elements.DialogUiComponent
import com.intellij.driver.sdk.ui.components.elements.dialog
import com.intellij.driver.sdk.ui.ui
import com.intellij.driver.sdk.ui.xQuery
import org.elixir_lang.ui.framework.core.chooser
import org.elixir_lang.ui.framework.core.choosePath
import org.elixir_lang.ui.framework.core.clickButtonText
import org.elixir_lang.ui.framework.core.isSdk
import org.elixir_lang.ui.framework.core.pickInField
import org.elixir_lang.ui.sdk_choice.RowsTable.BROKEN
import org.elixir_lang.ui.sdk_choice.RowsTable.ERLANG
import org.elixir_lang.ui.sdk_choice.RowsTable.INSTALL
import org.elixir_lang.ui.sdk_choice.RowsTable.OLD
import org.elixir_lang.ui.sdk_settings.Rows
import org.elixir_lang.ui.sdk_settings.SdkPage
import org.elixir_lang.ui.sdk_settings.checkNoErlangStep
import org.elixir_lang.ui.sdk_settings.checkNoIdeErrors
import org.elixir_lang.ui.sdk_settings.launchPyCharm
import org.elixir_lang.ui.sdk_settings.tableNames
import org.junit.jupiter.api.Test

/**
 * On PyCharm a row's from-disk pick opens Settings' Elixir SDKs page alone over the chooser, at the new SDK, with no
 * Erlang dialog. The page's Cancel makes no SDK and leaves the row as it was; its OK, with the preselected Erlang SDK
 * untouched, saves the SDK paired, and the row holds it. A broken row's Edit SDK... opens the page at its SDK, whose OK
 * pairs it.
 */
class RowsSdkPageSmallIdeTest {
    private val rows = Rows()

    @Test
    fun `a row's from-disk pick and a broken row's Edit SDK open the Elixir SDKs page, whose OK saves the SDK`() {
        val modules = facetHubModules()
        launchPyCharm("RowsSdkPageSmallIdeTest", configure = { RowsTable.seed(it) }) { _ ->
            val install = stageElixirInstall(INSTALL)
            val frame = openStaged(stageModules(HUB, modules))

            row(rows, CANCELLED) {
                readyChooser(rows, CANCELLED, frame)
                val names = tableNames()
                chooser().clickInRow("alpha", ::isFromDisk)
                choosePath(SdkPage.ELIXIR.chooserTitle, install)
                checkNoErlangStep(rows, CANCELLED)
                rows.check(CANCELLED, "the Elixir SDKs page opens", opens(page()))
                page().clickButtonText("Cancel")
                rows.check(CANCELLED, "the page closes", closes(page()))
                checkNoSdkMade(rows, CANCELLED, install, names)
                val alpha = chooser().rowText("alpha")
                rows.check(CANCELLED, "alpha's row is as before: '$alpha'", isSdk(OLD)(alpha))
                checkChooserShows(rows, CANCELLED)
            }

            row(rows, SAVED) {
                chooser().clickInRow("alpha", ::isFromDisk)
                saveFromDisk(rows, SAVED, page(), "alpha", install, ERLANG)
                checkChooserShows(rows, SAVED)
                cancelTheChooser(rows, SAVED)
            }

            row(rows, EDIT) {
                readyChooser(rows, EDIT, frame).apply {
                    rows.check(EDIT, "beta shows no Edit SDK... before its pick", !editLink("beta").shows())
                    editPicked(rows, EDIT, "beta", BROKEN)
                }
                mendAtPage(rows, EDIT, page(), BROKEN, ERLANG) { pickInField(ERLANG) }
                checkEditedAndCancel(rows, EDIT, "beta", BROKEN)
            }
            checkNoIdeErrors(rows)
        }
        rows.assertAllHeld()
    }

    /** Settings' Elixir SDKs page, shown alone in its own dialog. */
    private fun Driver.page(): DialogUiComponent = ui.dialog(xQuery { byTitle(SdkPage.ELIXIR.label) })

    private companion object {
        const val CANCELLED = "the page's Cancel"
        const val SAVED = "the page's OK"
        const val EDIT = "Edit SDK... on a broken row"
    }
}
