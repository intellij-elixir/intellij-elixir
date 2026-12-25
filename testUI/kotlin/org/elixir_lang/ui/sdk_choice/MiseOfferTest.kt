package org.elixir_lang.ui.sdk_choice

import com.intellij.driver.client.Driver
import com.intellij.driver.sdk.ui.components.UiComponent
import com.intellij.driver.sdk.ui.components.elements.JCheckBoxUi
import org.elixir_lang.ui.framework.core.CHOOSER_TITLE
import org.elixir_lang.ui.framework.core.chooser
import org.elixir_lang.ui.framework.core.clickButtonText
import org.elixir_lang.ui.framework.core.sdksAt
import org.elixir_lang.ui.framework.core.waitUntilReady
import org.elixir_lang.ui.sdk_settings.Home
import org.elixir_lang.ui.sdk_settings.Rows
import org.elixir_lang.ui.sdk_settings.appears
import org.elixir_lang.ui.sdk_settings.cancelSettings
import org.elixir_lang.ui.sdk_settings.closeInternalErrors
import org.elixir_lang.ui.sdk_settings.failedRow
import org.elixir_lang.ui.sdk_settings.launchIdea
import org.elixir_lang.ui.sdk_settings.launchPyCharm
import org.elixir_lang.ui.sdk_settings.openInThisWindow
import org.elixir_lang.ui.sdk_settings.stored
import org.elixir_lang.ui.sdk_settings.tableNames
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.condition.EnabledOnOs
import org.junit.jupiter.api.condition.OS
import java.nio.file.Path
import kotlin.time.Duration.Companion.seconds

/**
 * A module with no Elixir SDK whose mise config pins an installed Elixir and Erlang, with no tool manager chosen: the
 * banner's "Choose Elixir SDK..." asks the chooser, whose module row holds mise's entry, with mise's environment box
 * unticked and whom it is saved for. OK chooses mise and gives the module, or on PyCharm the facet, an Elixir SDK at
 * mise's install paired with an Erlang SDK at mise's. Another pick in each row holding the entry hides the box. Pins with
 * no Erlang open the new SDK's page at OK. A config mise won't read until it is trusted is said under the rows, and no
 * entry is offered until mise answers.
 *
 * As in [ToolManagerErlangAskTest], a stub first on the IDE's PATH answers as mise does. It is a shell script, so the
 * rows run on Linux.
 */
class MiseOfferTest {
    @Test
    @EnabledOnOs(OS.LINUX)
    fun `on IntelliJ IDEA taking mise's offer sets the module's SDK and turns mise on`() {
        val row = "IU"
        onIdeaWithThePins(row) { rows, install, erlang ->
            takeTheOffer(rows, row, install, erlang)
            val set = appears("the module's SDK", 30.seconds) { moduleSdk() in sdksAt(install) }
            rows.check(row, "the module's SDK '${moduleSdk()}' is at mise's install", set)
            pairedWithMisesErlang(rows, row, moduleSdk(), erlang)
            proveAtMise(rows, row, NAME, "", moduleSdk(), install, erlang.b)
            rows.check(row, "Tool Managers shows mise on", toolManagersShowMiseOn())
        }
    }

    @Test
    @EnabledOnOs(OS.LINUX)
    fun `on PyCharm taking mise's offer names it in the facet and turns mise on`() {
        val row = "PY"
        onPyCharmWithThePins(row) { rows, install, erlang ->
            takeTheOffer(rows, row, install, erlang)
            val named = appears("the facet to name an SDK", 30.seconds) { facetSdkName() in sdksAt(install) }
            rows.check(row, "the facet names '${facetSdkName()}', at mise's install", named)
            pairedWithMisesErlang(rows, row, facetSdkName(), erlang)
            proveAtMise(rows, row, NAME, "", facetSdkName(), install, erlang.b)
            rows.check(row, "Tool Managers shows mise on", toolManagersShowMiseOn())
        }
    }

    @Test
    @EnabledOnOs(OS.LINUX)
    fun `on IntelliJ IDEA an untrusted config is said under the rows, and the pins are offered once mise answers`() {
        val rows = Rows()
        val row = "untrusted"
        launchIdea("MiseOfferTest-IU-untrusted", { withEnv("PATH", stubbedPath()) }) { homes ->
            val install = stageElixirInstall()
            val project = stageProject(NAME, moduleIml("ELIXIR_MODULE"), mapOf(SOURCE_PATH to SOURCE, "mise.toml" to "[env]\nMIX_ENV = \"dev\"\n"))
            val config = project.resolve("mise.toml")
            // What mise prints for a config with `[env]` it has not been told to trust.
            stubMise(project, """echo 'mise ERROR Config files in $config are not trusted.' >&2; exit 1""", TOOLS)
            open(project)
            runCatching {
                askTheChooser(rows, row, SOURCE_PATH)
                chooser().apply {
                    waitUntilReady()
                    val message = line("is not trusted")
                    rows.check(row, "the chooser says the config is not trusted", appears("the message", 30.seconds) { message.present() })
                    val items = rowItems(NAME)
                    rows.check(row, "and no entry: $items", items.none(::isMiseEntry))
                    // The config trusted: mise answers its pins.
                    pinWithMise(project, install, homes.erlang)
                    driver.scanThePins()
                    val entry = entryFor(install, homes.erlang)
                    rows.check(row, "the next scan offers '$entry' in the row: '${rowText(NAME)}'", appears("the entry", 30.seconds) { holds(NAME, entry) })
                    rows.check(row, "and the message goes", appears("the message gone", 10.seconds) { !message.present() })
                    clickButtonText("Cancel")
                }
            }.onFailure { failure -> failed(rows, row, failure) }
        }
        rows.assertAllHeld()
    }

    @Test
    @EnabledOnOs(OS.LINUX)
    fun `on IntelliJ IDEA another pick in each row holding mise's entry hides its box`() {
        val row = "IU-another"
        onIdeaWithThePins(row) { rows, install, erlang -> takeTheOfferThenUseAnother(rows, row, install, erlang) }
    }

    @Test
    @EnabledOnOs(OS.LINUX)
    fun `on PyCharm another pick in the row holding mise's entry hides its box`() {
        val row = "PY-another"
        onPyCharmWithThePins(row) { rows, install, erlang -> takeTheOfferThenUseAnother(rows, row, install, erlang) }
    }

    @Test
    @EnabledOnOs(OS.LINUX)
    fun `on IntelliJ IDEA pins with no Erlang open the new SDK's page at OK`() {
        val rows = Rows()
        val row = "no Erlang pinned"
        launchIdea("MiseOfferTest-IU-no-erlang", { withEnv("PATH", stubbedPath()) }) { homes ->
            val install = stageElixirInstall()
            val project = stageProject(NAME, moduleIml("ELIXIR_MODULE"), mapOf(SOURCE_PATH to SOURCE))
            val elixir = Path.of(install).fileName.toString()
            stubMiseByFolder(mapOf(project to Pins(elixir, install, homes.erlang.bVersion, homes.erlang.b, erlangPinned = false)))
            open(project)
            runCatching {
                askTheChooser(rows, row, SOURCE_PATH)
                val names = tableNames()
                chooser().apply {
                    waitUntilReady()
                    val entry = miseEntry(elixir, erlang = null)
                    rows.check(row, "the module row holds '$entry': '${rowText(NAME)}'", appears("the entry", 30.seconds) { holds(NAME, entry) })
                    clickButtonText("OK")
                }
                rows.check(row, "OK closes the chooser", chooserCloses())
                val page = sdkDialog()
                rows.check(row, "and opens the new SDK's page", opens(page, 60.seconds))
                page.clickButtonText("Cancel")
                checkNoSdkMade(rows, row, install, names)
            }.onFailure { failure -> failed(rows, row, failure) }
        }
        rows.assertAllHeld()
    }

    /** IntelliJ IDEA open on a module with no SDK, whose mise config pins a staged Elixir and Erlang: [body] is row [row]. */
    private fun onIdeaWithThePins(row: String, body: Driver.(rows: Rows, install: String, erlang: Home) -> Unit) {
        val rows = Rows()
        launchIdea("MiseOfferTest-$row", { withEnv("PATH", stubbedPath()) }) { homes ->
            val install = stageElixirInstall()
            val project = stageProject(NAME, moduleIml("ELIXIR_MODULE"), mapOf(SOURCE_PATH to SOURCE))
            pinWithMise(project, install, homes.erlang)
            open(project)
            runCatching { body(rows, install, homes.erlang) }.onFailure { failure -> failed(rows, row, failure) }
        }
        rows.assertAllHeld()
    }

    /** PyCharm open on a facet with no SDK, whose mise config pins a staged Elixir and Erlang: [body] is row [row]. */
    private fun onPyCharmWithThePins(row: String, body: Driver.(rows: Rows, install: String, erlang: Home) -> Unit) {
        val rows = Rows()
        launchPyCharm("MiseOfferTest-$row", { withEnv("PATH", stubbedPath()) }) { homes ->
            val install = stageElixirInstall()
            val project = stageProject(NAME, moduleIml("PYTHON_MODULE", "<configuration />"), mapOf(SOURCE_PATH to SOURCE))
            pinWithMise(project, install, homes.erlang)
            closeInternalErrors("setup")
            runCatching {
                openInThisWindow(project)
                body(rows, install, homes.erlang)
            }.onFailure { failure -> failed(rows, row, failure) }
        }
        rows.assertAllHeld()
    }

    /**
     * The chooser's module row holds mise's entry for the Elixir at [install] and its [erlang], with mise's environment
     * box unticked; then [then] with the box.
     */
    private fun Driver.withTheEntryHeld(rows: Rows, row: String, install: String, erlang: Home, then: UiComponent.(JCheckBoxUi) -> Unit) {
        askTheChooser(rows, row, SOURCE_PATH)
        chooser().apply {
            waitUntilReady()
            val entry = entryFor(install, erlang)
            rows.check(row, "the module row holds '$entry': '${rowText(NAME)}'", appears("the entry", 30.seconds) { holds(NAME, entry) })
            val environment = environmentBox()
            rows.check(row, "its environment box shows", appears("the box", 30.seconds) { environment.shows() })
            rows.check(row, "unticked", !environment.isSelected())
            rows.check(row, "with whom it is saved for", line("Saved for you in this project").present())
            then(environment)
        }
    }

    /** The entry held, and OK. */
    private fun Driver.takeTheOffer(rows: Rows, row: String, install: String, erlang: Home) {
        withTheEntryHeld(rows, row, install, erlang) {
            clickButtonText("OK")
        }
        rows.check(row, "OK closes the chooser", chooserCloses())
    }

    /** The entry held, then "<No SDK>" picked in each row holding it: the box hides; then Cancel. */
    private fun Driver.takeTheOfferThenUseAnother(rows: Rows, row: String, install: String, erlang: Home) =
        withTheEntryHeld(rows, row, install, erlang) { environment ->
            for (held in listOf(PROJECT_ROW, NAME).filter { hasRow(it) && isMiseEntry(rowText(it)) }) pickInRow(held, ::isNoSdk)
            rows.check(row, "another pick hides the box", appears("the box hidden", 10.seconds) { !environment.shows() })
            clickButtonText("Cancel")
        }

    /** The chooser's mise entry for the Elixir at [install], whose folder is named for its version, and [erlang]. */
    private fun entryFor(install: String, erlang: Home) = miseEntry(Path.of(install).fileName.toString(), erlang.bVersion)

    /** [elixir] is paired with an Erlang SDK at mise's [erlang] install. */
    private fun Driver.pairedWithMisesErlang(rows: Rows, row: String, elixir: String?, erlang: Home) {
        val paired = elixir?.let { stored(it).pairedErlang }
        rows.check(row, "'$elixir' is paired with '$paired', at mise's Erlang", paired != null && paired in sdksAt(erlang.b))
    }

    private fun Driver.failed(rows: Rows, row: String, failure: Throwable) =
        failedRow(rows, row, failure) {
            cancelDialogs(CHOOSER_TITLE)
            cancelSettings()
        }

    private companion object {
        const val NAME = "mise_offer"
        const val SOURCE_PATH = "lib/$NAME.ex"
        const val SOURCE = "defmodule MiseOffer do\nend"
        val TOOLS = listOf("elixir", "erlang")
    }
}
