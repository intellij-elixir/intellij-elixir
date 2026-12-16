package org.elixir_lang.ui.sdk_choice

import com.intellij.driver.client.Driver
import com.intellij.driver.sdk.ui.components.common.ideFrame
import com.intellij.driver.sdk.ui.components.common.welcomeScreen
import com.intellij.driver.sdk.ui.components.elements.balloon
import org.elixir_lang.ui.framework.clickLink
import org.elixir_lang.ui.framework.core.CHOOSER_TITLE
import org.elixir_lang.ui.framework.core.addElixirSdkFromDisk
import org.elixir_lang.ui.framework.core.inProjectStructureSdks
import org.elixir_lang.ui.sdk_proof.ExpectedSdk
import org.elixir_lang.ui.sdk_proof.proveSdk
import org.elixir_lang.ui.sdk_settings.LIST_REMOVE
import org.elixir_lang.ui.sdk_settings.Rows
import org.elixir_lang.ui.sdk_settings.appears
import org.elixir_lang.ui.sdk_settings.applyRemovalAskingNothing
import org.elixir_lang.ui.sdk_settings.closeProjectStructure
import org.elixir_lang.ui.sdk_settings.failedErlangStepRow
import org.elixir_lang.ui.sdk_settings.launchIdea
import org.elixir_lang.ui.sdk_settings.openInThisWindow
import org.elixir_lang.ui.sdk_settings.selectSdk
import org.junit.jupiter.api.Test
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/**
 * IntelliJ IDEA, the status bar widget off: deleting the open module's Elixir SDK from the table raises "Elixir SDK not
 * valid", which leads with "Use <name>" for the one working Elixir SDK left; its "Choose Elixir SDK..." asks the chooser,
 * and the pick resolves the standard library and Erlang's.
 */
class NoticeChooserTest {
    @Test
    fun `the notice's Choose Elixir SDK asks the chooser`() {
        val rows = Rows()
        val row = "notice"
        launchIdea("NoticeChooserTest") { homes ->
            val (erlang, elixir) = addSdksOnWelcomeScreen(homes.erlang.a, homes.elixir.a)
            lateinit var doomed: String
            welcomeScreen { doomed = addElixirSdkFromDisk(homes.elixir.b, erlang) }
            val iml = moduleIml("ELIXIR_MODULE", sdk = ModuleSdkEntry.Own(doomed))
            val project = stageProject(NAME, iml, mapOf(SOURCE_PATH to "defmodule $MODULE do\nend"))
            runCatching {
                openInThisWindow(project)
                ideFrame {
                    inProjectStructureSdks {
                        selectSdk(doomed)
                        x(LIST_REMOVE).click()
                        applyRemovalAskingNothing(rows, row, doomed, homes.elixir.b, CHOOSER_TITLE)
                    }
                    val notice = balloon(TITLE)
                    rows.check(row, "the notice shows", appears("the notice", 2.minutes) { notice.present() })
                    val links = notice.clickLink(CHOOSE_LABEL)
                    rows.check(row, "the notice's links $links lead with Use $elixir", links.firstOrNull() == "Use $elixir")
                }
                rows.check(row, "the notice asks the chooser", chooserShows(30.seconds))
                pickInChooser(rows, row, elixir, erlang)
                proveSdk(rows, row, NAME, "", ExpectedSdk(elixir, homes.elixir.a), ExpectedSdk(erlang, homes.erlang.a))
            }.onFailure { failure -> failed(rows, row, failure) }
        }
        rows.assertAllHeld()
    }

    private fun Driver.failed(rows: Rows, row: String, failure: Throwable) =
        failedErlangStepRow(rows, row, failure) {
            cancelDialogs(CHOOSER_TITLE)
            closeProjectStructure()
        }

    private companion object {
        const val NAME = "notice_chooser"
        const val MODULE = "NoticeChooser"
        const val SOURCE_PATH = "lib/$NAME.ex"
        const val TITLE = "Elixir SDK not valid"
    }
}
