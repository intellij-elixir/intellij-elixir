package org.elixir_lang.ui.tool_manager

import com.intellij.driver.client.Driver
import com.intellij.driver.sdk.openFile
import com.intellij.driver.sdk.ui.components.elements.BalloonUiComponent
import com.intellij.driver.sdk.ui.components.elements.balloon
import com.intellij.driver.sdk.ui.ui
import org.elixir_lang.ui.framework.clickLink
import org.elixir_lang.ui.framework.core.projectFile
import org.elixir_lang.ui.framework.core.sdksAt
import org.elixir_lang.ui.sdk_choice.BANNER
import org.elixir_lang.ui.sdk_choice.CHOOSE_LABEL
import org.elixir_lang.ui.sdk_choice.REFUSED_CONFIG
import org.elixir_lang.ui.sdk_choice.USE_MISE
import org.elixir_lang.ui.sdk_choice.addSdksOnPage
import org.elixir_lang.ui.sdk_choice.addSdksOnWelcomeScreen
import org.elixir_lang.ui.sdk_choice.bannerLabel
import org.elixir_lang.ui.sdk_choice.pinWithMise
import org.elixir_lang.ui.sdk_choice.pinWithRefusedMise
import org.elixir_lang.ui.sdk_choice.proveAtMise
import org.elixir_lang.ui.sdk_choice.scanThePins
import org.elixir_lang.ui.sdk_choice.stageElixirInstall
import org.elixir_lang.ui.sdk_choice.stageProject
import org.elixir_lang.ui.sdk_choice.stubbedPath
import org.elixir_lang.ui.sdk_choice.texts
import org.elixir_lang.ui.sdk_choice.toolManagersShowMise
import org.elixir_lang.ui.sdk_proof.sdkBannerTexts
import org.elixir_lang.ui.sdk_settings.Homes
import org.elixir_lang.ui.sdk_settings.Rows
import org.elixir_lang.ui.sdk_settings.appears
import org.elixir_lang.ui.sdk_settings.cancelSettings
import org.elixir_lang.ui.sdk_settings.elixirModuleIml
import org.elixir_lang.ui.sdk_settings.elixirModuleSdk
import org.elixir_lang.ui.sdk_settings.failedRow
import org.elixir_lang.ui.sdk_settings.frameOf
import org.elixir_lang.ui.sdk_settings.launchIdea
import org.elixir_lang.ui.sdk_settings.launchPyCharm
import org.elixir_lang.ui.sdk_settings.openInThisWindow
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.condition.EnabledOnOs
import org.junit.jupiter.api.condition.OS
import java.nio.file.Path
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/**
 * mise's notices in a project whose module already has a working Elixir SDK, one after another: its config is refused,
 * and "Trust folder in mise" has it read; the pins are then offered, and "Use mise" sets the SDK at them; the pins change, the
 * notice and the file's banner say so, and "Configure from mise" sets the SDK at the new ones.
 *
 * A stub first on the IDE's PATH answers as mise does. It is a shell script, so the rows run on Linux.
 */
class MiseNoticeTest {
    @Test
    @EnabledOnOs(OS.LINUX)
    fun `on IntelliJ IDEA mise's notices trust its config, use it and follow its pins`() {
        val rows = Rows()
        launchIdea("MiseNoticeTest-IU", { withEnv("PATH", stubbedPath()) }) { homes ->
            val (_, elixir) = addSdksOnWelcomeScreen(homes.erlang.a, homes.elixir.a)
            followTheNotices(rows, "IU", elixir, homes, pyCharm = false)
        }
        rows.assertAllHeld()
    }

    @Test
    @EnabledOnOs(OS.LINUX)
    fun `on PyCharm mise's notices trust its config, use it and follow its pins`() {
        val rows = Rows()
        launchPyCharm("MiseNoticeTest-PY", { withEnv("PATH", stubbedPath()) }) { homes ->
            val (_, elixir) = addSdksOnPage(homes.erlang.a, homes.elixir.a)
            followTheNotices(rows, "PY", elixir, homes, pyCharm = true)
        }
        rows.assertAllHeld()
    }

    /** The three notices of a project whose module is on [elixir], each its own row of [ide]. */
    private fun Driver.followTheNotices(rows: Rows, ide: String, elixir: String, homes: Homes, pyCharm: Boolean) {
        val install = stageElixirInstall()
        val project = stageProject(NAME, elixirModuleIml(elixir, pyCharm), mapOf(SOURCE_PATH to SOURCE))
        pinWithRefusedMise(project, install, homes.erlang)
        row(rows, "$ide trust") { row ->
            openInThisWindow(project)
            openFile(SOURCE_PATH, waitForCodeAnalysis = false)
            val notice = notice(
                rows, row, "mise needs your permission to read $REFUSED_CONFIG",
                "This file can run code or change your environment, so mise won't use it until you trust its folder.",
            )
            val links = notice.clickLink(TRUST)
            rows.check(row, "the notice's links $links lead with it", links.firstOrNull() == TRUST)
            rows.check(row, "the notice goes", goes(notice))
        }
        row(rows, "$ide use") { row ->
            val pins = "Elixir ${Path.of(install).fileName} and Erlang ${homes.erlang.bVersion}"
            val notice = notice(rows, row, OFFER_TITLE, "mise specifies $pins for this project.")
            notice.clickLink(USE_MISE)
            rows.check(row, "the notice goes", goes(notice))
            checkSdkAt(rows, row, install, homes, pyCharm)
            rows.check(row, "Tool Managers shows mise on, without its environment", toolManagersShowMise() == (true to false))
        }
        row(rows, "$ide drift") { row ->
            openFile(SOURCE_PATH, waitForCodeAnalysis = false)
            pinWithMise(project, homes.elixir.b, homes.erlang, homes.elixir.bVersion)
            scanThePins()
            val sentence = "$NAME's Elixir SDK is ${homes.elixir.aVersion} (Erlang ${homes.erlang.bVersion}), " +
                "but mise specifies Elixir ${homes.elixir.bVersion} and Erlang ${homes.erlang.bVersion}."
            val notice = notice(rows, row, TITLE, sentence)
            // An editor with room for the sentence alone, one with room for the links beside it, and the first again.
            for ((width, place) in listOf(1400 to "under", 1900 to "beside", 1400 to "under")) {
                frameOf(NAME).resize(width, 900)
                val stands = appears("the links $place the sentence", 30.seconds) { sentence in bannerTexts() && linksStand() == place }
                rows.check(row, "at $width the file's banner says all of it, its links $place: ${linksStand()} ${bannerTexts()}", stands)
            }
            rows.check(row, "and offers the chooser", bannerLabel(CHOOSE_LABEL).present())
            notice.clickLink("Configure from mise")
            rows.check(row, "the notice goes", goes(notice))
            rows.check(row, "the banner goes", appears("no banner", 1.minutes) { bannerTexts().isEmpty() })
            checkSdkAt(rows, row, homes.elixir.b, homes, pyCharm)
        }
    }

    /** The balloon titled [title], checked to say [sentence]. */
    private fun Driver.notice(rows: Rows, row: String, title: String, sentence: String): BalloonUiComponent {
        val notice = frameOf(NAME).balloon(title)
        val says = appears("the notice", 2.minutes) { sentence in notice.texts() }
        rows.check(row, "the notice says '$sentence': '${notice.texts()}'", says)
        return notice
    }

    private fun goes(notice: BalloonUiComponent): Boolean = appears("the notice to go", 1.minutes) { !notice.present() }

    private fun Driver.bannerTexts(): List<String> = projectFile(SOURCE_PATH)?.let { sdkBannerTexts(it) }.orEmpty()

    /** Whether the banner's links stand "under" its sentence or "beside" it; null while it doesn't show. */
    private fun Driver.linksStand(): String? = runCatching {
        val sentence = ui.x("$BANNER//div[@class='JLabel' and starts-with(@visible_text, '$NAME')]")
        val under = bannerLabel(CHOOSE_LABEL).getLocationOnScreen().y >= sentence.getLocationOnScreen().y + sentence.component.height
        if (under) "under" else "beside"
    }.getOrNull()

    /** The module's SDK comes to be the one at the Elixir [install], paired with mise's Erlang, and resolves both libraries. */
    private fun Driver.checkSdkAt(rows: Rows, row: String, install: String, homes: Homes, pyCharm: Boolean) {
        val set = appears("the module's SDK", 1.minutes) { elixirModuleSdk(pyCharm) in sdksAt(install) }
        rows.check(row, "the module's SDK '${elixirModuleSdk(pyCharm)}' is at $install", set)
        proveAtMise(rows, row, NAME, "", elixirModuleSdk(pyCharm), install, homes.erlang.b)
    }

    private fun Driver.row(rows: Rows, row: String, body: Driver.(String) -> Unit) {
        runCatching { body(row) }.onFailure { failure -> failedRow(rows, row, failure) { cancelSettings() } }
    }

    private companion object {
        const val NAME = "mise_notice"
        const val SOURCE_PATH = "lib/$NAME.ex"
        const val SOURCE = "defmodule MiseNotice do\nend"
        const val TITLE = "Elixir SDK tool manager"
        const val TRUST = "Trust folder in mise"
        const val OFFER_TITLE = "Elixir"
    }
}
