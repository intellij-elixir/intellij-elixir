package org.elixir_lang.ui.sdk_choice

import com.intellij.driver.sdk.ui.components.common.welcomeScreen
import com.intellij.driver.sdk.ui.components.idea.ProjectStructureUI
import com.intellij.driver.sdk.ui.ui
import org.elixir_lang.ui.framework.core.addElixirSdkFromDisk
import org.elixir_lang.ui.framework.core.addErlangSdkFromDisk
import org.elixir_lang.ui.framework.core.clickButtonText
import org.elixir_lang.ui.framework.core.ensureWelcomeScreenInForeground
import org.elixir_lang.ui.framework.core.inProjectStructureSdks
import org.elixir_lang.ui.framework.core.projectStructure
import org.elixir_lang.ui.framework.core.sdksAt
import org.elixir_lang.ui.sdk_settings.Rows
import org.elixir_lang.ui.sdk_settings.STAGED_SOURCE
import org.elixir_lang.ui.sdk_settings.appears
import org.elixir_lang.ui.sdk_settings.browseHome
import org.elixir_lang.ui.sdk_settings.checkOneSdkAt
import org.elixir_lang.ui.sdk_settings.checkWorksInAnEditor
import org.elixir_lang.ui.sdk_settings.clickApply
import org.elixir_lang.ui.sdk_settings.closeInternalErrors
import org.elixir_lang.ui.sdk_settings.errorsDuring
import org.elixir_lang.ui.sdk_settings.failedErlangStepRow
import org.elixir_lang.ui.sdk_settings.launchIdea
import org.elixir_lang.ui.sdk_settings.pageRow
import org.elixir_lang.ui.sdk_settings.stageIdeaProject
import org.elixir_lang.ui.sdk_settings.stored
import org.junit.jupiter.api.Test
import kotlin.time.Duration.Companion.seconds

/**
 * On IntelliJ IDEA's Project Structure > SDKs, an Elixir SDK's home browsed to another Elixir install and applied: no
 * dialog asks, the home changes, and the SDK stays paired with its Erlang SDK.
 */
class SdkPageBrowseTest {
    @Test
    fun `browsing an Elixir SDK's home keeps its pairing and asks nothing`() {
        val rows = Rows()
        val row = "browse"
        val project = stageIdeaProject("sdk_page_browse")
        launchIdea("SdkPageBrowseTest") { homes ->
            ensureWelcomeScreenInForeground()
            closeInternalErrors("setup")
            var saved: Pair<String, String>? = null
            welcomeScreen {
                saved = runCatching {
                    val erlang = addErlangSdkFromDisk(homes.erlang.a)
                    val elixir = addElixirSdkFromDisk(homes.elixir.a, erlang)
                    inProjectStructureSdks {
                        val ours = driver.errorsDuring("browsed") {
                            browseHome(elixir, homes.elixir.b)
                            rows.check(row, "no dialog but Project Structure is open", !otherDialogShown())
                            clickApply()
                            // A name the plugin gave follows the home, so the SDK is the one at B.
                            appears("the home applied", 10.seconds) { driver.sdksAt(homes.elixir.b).size == 1 }
                            rows.check(row, "no dialog but Project Structure is open after Apply", !otherDialogShown())
                        }
                        rows.check(row, "the IDE reported no error through the plugin: $ours", ours.isEmpty())
                        clickButtonText("OK")
                    }
                    val moved = driver.checkOneSdkAt(rows, row, homes.elixir.b)
                    val stored = driver.stored(moved)
                    rows.check(row, "home '${stored.home}' is B '${homes.elixir.b}'", stored.isAt(homes.elixir.b))
                    rows.check(row, "the pairing '${stored.pairedErlang}' is still '$erlang'", stored.pairedErlang == erlang)
                    moved to erlang
                }.onFailure { failure ->
                    driver.failedErlangStepRow(rows, row, failure) {
                        val projectStructure = ui.projectStructure()
                        if (projectStructure.present()) {
                            // An Apply relabels Cancel as Close.
                            val close = listOf("Cancel", "Close").firstOrNull { projectStructure.x { byVisibleText(it) }.present() }
                            if (close != null) projectStructure.clickButtonText(close)
                        }
                    }
                }.getOrNull()
            }
            saved?.let { (elixir, erlang) ->
                pageRow(rows, row) {
                    open(project)
                    checkWorksInAnEditor(rows, row, STAGED_SOURCE, "sdk_page_browse", homes.elixir.b, elixir, homes.erlang.a, erlang)
                }
            }
        }
        rows.assertAllHeld()
    }

    private fun ProjectStructureUI.otherDialogShown(): Boolean =
        driver.ui.x("//div[@class='MyDialog' and not(contains(@title, 'Project Structure'))]").present()
}
