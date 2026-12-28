package org.elixir_lang.ui.sdk_choice

import com.intellij.driver.client.Driver
import com.intellij.driver.sdk.invokeAction
import com.intellij.driver.sdk.openFile
import org.elixir_lang.ui.framework.core.CHOOSER_TITLE
import org.elixir_lang.ui.framework.core.ensureWelcomeScreenInForeground
import org.elixir_lang.ui.framework.core.sdksAt
import org.elixir_lang.ui.sdk_proof.ExpectedSdk
import org.elixir_lang.ui.sdk_proof.proveSdk
import org.elixir_lang.ui.sdk_settings.Homes
import org.elixir_lang.ui.sdk_settings.Rows
import org.elixir_lang.ui.sdk_settings.appears
import org.elixir_lang.ui.sdk_settings.closeInternalErrors
import org.elixir_lang.ui.sdk_settings.failedRow
import org.elixir_lang.ui.sdk_settings.launchIdea
import org.elixir_lang.ui.sdk_settings.launchPyCharm
import org.elixir_lang.ui.sdk_settings.openInThisWindow
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.condition.EnabledOnOs
import org.junit.jupiter.api.condition.OS
import java.nio.file.Path
import kotlin.io.path.exists
import kotlin.io.path.readText
import kotlin.time.Duration.Companion.seconds

/**
 * A module with no Elixir SDK, an `.ex` file of it open: the editor banner's "Choose Elixir SDK..." asks the chooser,
 * focusing the row whose pick the file's module reads. OK writes the pick where the IDE reads it: on PyCharm the facet
 * names it; on IntelliJ IDEA an Elixir module gets it as its own SDK, and a module of another type, here one PyCharm set
 * up, inherits it as the project SDK, with no SDK entry of its own in its `.iml`.
 *
 * With mise pinning an installed Elixir and Erlang, and no tool manager chosen, the same banner's "Use mise" gives the
 * module an SDK on them and turns mise on. A stub answers as mise does, as in [ToolManagerErlangAskTest].
 */
class BannerChooserTest {
    @Test
    fun `on PyCharm the chooser names the pick in the facet`() {
        val rows = Rows()
        val row = "PyCharm"
        launchPyCharm("BannerChooserTest-PY") { homes ->
            val (erlang, elixir) = addSdksOnPage(homes.erlang.a, homes.elixir.a)
            val project = stageProject(NAME, moduleIml("PYTHON_MODULE", "<configuration />"), mapOf(SOURCE_PATH to SOURCE))
            runCatching {
                openInThisWindow(project)
                chooseFromBanner(rows, row, elixir, erlang)
                val named = appears("the facet to name the pick", 30.seconds) { facetSdkName() == elixir }
                rows.check(row, "the facet names '$elixir': '${facetSdkName()}'", named)
                proveSdk(rows, row, NAME, "", ExpectedSdk(elixir, homes.elixir.a), ExpectedSdk(erlang, homes.erlang.a))
            }.onFailure { failure -> failed(rows, row, failure) }
        }
        rows.assertAllHeld()
    }

    @Test
    fun `on IntelliJ IDEA the chooser sets an Elixir module's own SDK`() {
        val rows = Rows()
        val row = "ELIXIR_MODULE"
        launchIdea("BannerChooserTest-IU-elixir") { homes ->
            val (erlang, elixir) = addSdksOnWelcomeScreen(homes.erlang.a, homes.elixir.a)
            val project = stageProject(NAME, moduleIml("ELIXIR_MODULE"), mapOf(SOURCE_PATH to SOURCE))
            runCatching {
                openInThisWindow(project)
                chooseFromBanner(rows, row, elixir, erlang)
                val set = appears("the module's SDK", 30.seconds) { moduleSdk() == elixir }
                rows.check(row, "the module's SDK '${moduleSdk()}' is '$elixir'", set)
                rows.check(row, "the module has its own SDK, not the project's", !moduleInheritsSdk())
                val saved = savedTo(project.resolve("$NAME.iml"), """<orderEntry type="jdk" jdkName="$elixir"""")
                rows.check(row, "the .iml names '$elixir' as the module's SDK", saved)
                proveSdk(rows, row, NAME, "", ExpectedSdk(elixir, homes.elixir.a), ExpectedSdk(erlang, homes.erlang.a))
            }.onFailure { failure -> failed(rows, row, failure) }
        }
        rows.assertAllHeld()
    }

    @Test
    fun `on IntelliJ IDEA the chooser sets the project SDK for a module PyCharm set up`() {
        val rows = Rows()
        val row = "PYTHON_MODULE"
        launchIdea("BannerChooserTest-IU-python") { homes ->
            val (erlang, elixir) = addSdksOnWelcomeScreen(homes.erlang.a, homes.elixir.a)
            // As PyCharm leaves it: the facet names the SDK, which IntelliJ IDEA doesn't read, and there is no misc.xml.
            val iml = moduleIml("PYTHON_MODULE", """<configuration sdkName="$elixir" />""")
            val project = stageProject(NAME, iml, mapOf(SOURCE_PATH to SOURCE))
            runCatching {
                openInThisWindow(project)
                chooseFromBanner(rows, row, elixir, erlang)
                val set = appears("the module's SDK", 30.seconds) { moduleSdk() == elixir }
                rows.check(row, "the module's SDK '${moduleSdk()}' is '$elixir'", set)
                rows.check(row, "the module inherits it as the project SDK", moduleInheritsSdk())
                val saved = savedTo(project.resolve(".idea/misc.xml"), """project-jdk-name="$elixir"""")
                rows.check(row, "misc.xml names '$elixir' as the project SDK", saved)
                val entries = imlLines(project.resolve("$NAME.iml"), "<orderEntry")
                rows.check(row, "the .iml has no SDK entry of its own: $entries", entries.none { "type=\"jdk\"" in it })
                proveSdk(rows, row, NAME, "", ExpectedSdk(elixir, homes.elixir.a), ExpectedSdk(erlang, homes.erlang.a))
            }.onFailure { failure -> failed(rows, row, failure) }
        }
        rows.assertAllHeld()
    }

    @Test
    @EnabledOnOs(OS.LINUX)
    fun `on PyCharm the banner's Use mise names the pinned SDK in the facet`() {
        val rows = Rows()
        val row = "PY-mise"
        launchPyCharm("BannerChooserTest-$row", { withEnv("PATH", stubbedPath()) }) { homes ->
            val project = stageProject(NAME, moduleIml("PYTHON_MODULE", "<configuration />"), mapOf(SOURCE_PATH to SOURCE))
            closeInternalErrors("setup")
            useMiseFromBanner(rows, row, project, homes) { facetSdkName() }
        }
        rows.assertAllHeld()
    }

    @Test
    @EnabledOnOs(OS.LINUX)
    fun `on IntelliJ IDEA the banner's Use mise sets the pinned SDK on the module`() {
        val rows = Rows()
        val row = "IU-mise"
        launchIdea("BannerChooserTest-$row", { withEnv("PATH", stubbedPath()) }) { homes ->
            val project = stageProject(NAME, moduleIml("ELIXIR_MODULE"), mapOf(SOURCE_PATH to SOURCE))
            ensureWelcomeScreenInForeground()
            closeInternalErrors("setup")
            useMiseFromBanner(rows, row, project, homes) { moduleSdk() }
        }
        rows.assertAllHeld()
    }

    /** [project], which mise pins, opened and the banner's "Use mise" clicked: [sdk], the module's, is at mise's install. */
    private fun Driver.useMiseFromBanner(rows: Rows, row: String, project: Path, homes: Homes, sdk: Driver.() -> String?) {
        val install = stageElixirInstall()
        pinWithMise(project, install, homes.erlang)
        runCatching {
            openInThisWindow(project)
            openFile(SOURCE_PATH, waitForCodeAnalysis = false)
            clickBannerLabel(USE_MISE)
            val set = appears("the module's SDK", 60.seconds) { sdk() in sdksAt(install) }
            rows.check(row, "the module's SDK '${sdk()}' is at mise's install", set)
            proveAtMise(rows, row, NAME, "", sdk(), install, homes.erlang.b)
            rows.check(row, "Tool Managers shows mise on, without its environment", toolManagersShowMise() == (true to false))
        }.onFailure { failure -> failed(rows, row, failure) }
    }

    /** The source file opened, and the banner's "Choose Elixir SDK..." clicked: [elixir] picked in the focused row, and OK. */
    private fun Driver.chooseFromBanner(rows: Rows, row: String, elixir: String, erlang: String) {
        askTheChooser(rows, row, SOURCE_PATH)
        pickInChooser(rows, row, elixir, erlang)
    }

    /** Whether [file], once the IDE has saved everything, holds [text]. */
    private fun Driver.savedTo(file: Path, text: String): Boolean {
        invokeAction("SaveAll", now = false)
        return appears("$file to hold $text", 30.seconds) { file.exists() && text in file.readText() }
    }

    private fun Driver.failed(rows: Rows, row: String, failure: Throwable) =
        failedRow(rows, row, failure) { cancelDialogs(CHOOSER_TITLE) }

    private companion object {
        const val NAME = "banner_chooser"
        const val SOURCE_PATH = "lib/$NAME.ex"
        const val SOURCE = "defmodule BannerChooser do\nend"
    }
}
