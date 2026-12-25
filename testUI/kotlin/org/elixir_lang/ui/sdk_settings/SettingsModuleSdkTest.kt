package org.elixir_lang.ui.sdk_settings

import com.intellij.driver.client.Driver
import com.intellij.driver.sdk.step
import com.intellij.driver.sdk.ui.components.common.ideFrame
import com.intellij.driver.sdk.ui.components.elements.DialogUiComponent
import com.intellij.driver.sdk.ui.components.elements.JListUiComponent
import com.intellij.driver.sdk.ui.components.elements.dialog
import com.intellij.driver.sdk.ui.components.elements.jBlist
import com.intellij.driver.sdk.ui.components.settings.SettingsDialogUiComponent
import com.intellij.driver.sdk.ui.components.settings.settingsDialog
import com.intellij.driver.sdk.ui.ui
import com.intellij.driver.sdk.ui.xQuery
import org.elixir_lang.ui.framework.core.choosePath
import org.elixir_lang.ui.framework.core.clickButtonText
import org.elixir_lang.ui.framework.core.clickSdkFieldRow
import org.elixir_lang.ui.framework.core.fieldText
import org.elixir_lang.ui.framework.core.isSdk
import org.elixir_lang.ui.framework.core.pickInField
import org.elixir_lang.ui.sdk_choice.HUB
import org.elixir_lang.ui.sdk_choice.RowsTable
import org.elixir_lang.ui.sdk_choice.RowsTable.ERLANG
import org.elixir_lang.ui.sdk_choice.RowsTable.INSTALL
import org.elixir_lang.ui.sdk_choice.RowsTable.NEW
import org.elixir_lang.ui.sdk_choice.RowsTable.OLD
import org.elixir_lang.ui.sdk_choice.StagedModule
import org.elixir_lang.ui.sdk_choice.addFromDiskOnItsPage
import org.elixir_lang.ui.sdk_choice.checkNoSdkMade
import org.elixir_lang.ui.sdk_choice.closes
import org.elixir_lang.ui.sdk_choice.facetIml
import org.elixir_lang.ui.sdk_choice.facetSdkName
import org.elixir_lang.ui.sdk_choice.hubModules
import org.elixir_lang.ui.sdk_choice.isFromDisk
import org.elixir_lang.ui.sdk_choice.mixExs
import org.elixir_lang.ui.sdk_choice.openStaged
import org.elixir_lang.ui.sdk_choice.opens
import org.elixir_lang.ui.sdk_choice.proveOnRows
import org.elixir_lang.ui.sdk_choice.row
import org.elixir_lang.ui.sdk_choice.stageElixirInstall
import org.elixir_lang.ui.sdk_choice.stageModules
import org.elixir_lang.ui.sdk_proof.ExpectedSdk
import org.elixir_lang.ui.sdk_proof.proveSdk
import org.junit.jupiter.api.Test
import kotlin.time.Duration.Companion.seconds

/**
 * On PyCharm's Settings > Languages & Frameworks > Elixir, over the umbrella `hub` and the project `web` beside it: an
 * SDK added from disk in `web`'s field opens its page over Settings, and an SDK picked for `hub` reaches its apps, each
 * given only by Settings' OK.
 */
class SettingsModuleSdkTest {
    private val rows = Rows()

    @Test
    fun `a project's SDK is added in its field, and an umbrella's is given to its apps`() {
        val hub = StagedModule(HUB, "", facetIml(NEW))
        val alpha = StagedModule("alpha", "apps/alpha", facetIml(NEW))
        val beta = StagedModule("beta", "apps/beta", facetIml(NEW))
        val web = StagedModule("web", "web", facetIml(null))
        val umbrella = "mix.exs" to mixExs(HUB, "[apps_path: \"apps\", version: \"0.1.0\"]")
        launchPyCharm("SettingsModuleSdkTest", configure = { RowsTable.seed(it) }) { _ ->
            val install = stageElixirInstall(INSTALL)
            openStaged(stageModules(HUB, hubModules(hub, alpha, beta, web), files = mapOf(umbrella)))

            row(rows, CANCELLED) {
                onElixirPage("Cancel") {
                    val listed = projects().items
                    rows.check(CANCELLED, "the page lists the two projects: $listed", listed == listOf(HUB, web.name))
                    projects().clickItem(web.name)
                    val before = fieldText()
                    val names = tableNames()
                    clickSdkFieldRow(::isFromDisk)
                    choosePath(SdkPage.ELIXIR.chooserTitle, install)
                    rows.check(CANCELLED, "the new SDK's page opens", opens(sdkPage()))
                    sdkPage().clickButtonText("Cancel")
                    rows.check(CANCELLED, "the page closes", closes(sdkPage()))
                    checkNoSdkMade(rows, CANCELLED, install, names)
                    rows.check(CANCELLED, "the field shows '$before' again: '${fieldText()}'", appears("the field", 10.seconds) { fieldText() == before })
                }
            }

            row(rows, SAVED) {
                var added = ""
                onElixirPage("OK") {
                    projects().clickItem(web.name)
                    clickSdkFieldRow(::isFromDisk)
                    added = addFromDiskOnItsPage(rows, SAVED, sdkPage(), install, ERLANG)
                    rows.check(SAVED, "the field shows '$added': '${fieldText()}'", appears("the field", 10.seconds) { isSdk(added)(fieldText()) })
                    val given = facetSdkName(web.name)
                    rows.check(SAVED, "web has no SDK before Settings' OK: $given", given == null)
                }
                val given = facetSdkName(web.name)
                rows.check(SAVED, "Settings' OK gives web '$added': $given", given == added)
                proveSdk(rows, SAVED, web.name, web.folder, ExpectedSdk(added, install), RowsTable.expectedErlang)
            }

            row(rows, UMBRELLA) {
                onElixirPage("OK") {
                    projects().clickItem(HUB)
                    pickInField(OLD)
                }
                val given = listOf(hub, alpha, beta).associate { it.name to facetSdkName(it.name) }
                rows.check(UMBRELLA, "hub and its apps have '$OLD': $given", given.values.all { it == OLD })
                proveOnRows(rows, UMBRELLA, hub, OLD)
            }
            checkNoIdeErrors(rows)
        }
        rows.assertAllHeld()
    }

    /** [body] on Settings > Languages & Frameworks > Elixir, opened for it and closed after with [close]. */
    private fun Driver.onElixirPage(close: String, body: SettingsDialogUiComponent.() -> Unit) = step("Settings > Elixir") {
        openSettings()
        ideFrame {
            settingsDialog {
                openTreeSettingsSection("Languages & Frameworks", "Elixir")
                body()
                clickButtonText(close)
                check(closes(this)) { "Settings stays open after $close" }
            }
        }
    }

    /** The page's list of the projects it gives an SDK. */
    private fun SettingsDialogUiComponent.projects(): JListUiComponent = jBlist("//div[@class='JBList']")

    /** Settings' Elixir SDKs page, shown alone in its own dialog. */
    private fun Driver.sdkPage(): DialogUiComponent = ui.dialog(xQuery { byTitle(SdkPage.ELIXIR.label) })

    private companion object {
        const val CANCELLED = "the new SDK's page's Cancel"
        const val SAVED = "the new SDK's page's OK"
        const val UMBRELLA = "an umbrella's pick"
    }
}
