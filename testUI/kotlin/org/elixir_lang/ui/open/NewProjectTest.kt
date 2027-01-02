package org.elixir_lang.ui.open

import com.intellij.driver.client.Driver
import com.intellij.driver.sdk.getOpenProjects
import com.intellij.driver.sdk.ui.components.UiComponent
import com.intellij.driver.sdk.ui.components.common.welcomeScreen
import com.intellij.driver.sdk.ui.components.elements.dialog
import com.intellij.driver.sdk.ui.ui
import com.intellij.driver.sdk.ui.xQuery
import com.intellij.driver.sdk.waitFor
import org.elixir_lang.jps.shared.ErlangSdkTypeId.ERLANG_SDK_TYPE_ID
import org.elixir_lang.ui.framework.core.NoScreen
import org.elixir_lang.ui.framework.core.clickButtonText
import org.elixir_lang.ui.framework.core.fieldText
import org.elixir_lang.ui.framework.core.isSdk
import org.elixir_lang.ui.open.NewProjectPage.Companion.ELIXIR
import org.elixir_lang.ui.open.NewProjectPage.Companion.NEW_PROJECT
import org.elixir_lang.ui.open.NewProjectPage.Companion.SDK_ROW
import org.elixir_lang.ui.sdk_choice.RowsTable
import org.elixir_lang.ui.sdk_choice.RowsTable.ERLANG
import org.elixir_lang.ui.sdk_choice.RowsTable.INSTALL
import org.elixir_lang.ui.sdk_choice.RowsTable.NEW
import org.elixir_lang.ui.sdk_choice.RowsTable.OLD
import org.elixir_lang.ui.sdk_choice.cancelDialogs
import org.elixir_lang.ui.sdk_choice.checkNoSdkNotice
import org.elixir_lang.ui.sdk_choice.clickInRow
import org.elixir_lang.ui.sdk_choice.closes
import org.elixir_lang.ui.sdk_choice.facetSdkName
import org.elixir_lang.ui.sdk_choice.isDetected
import org.elixir_lang.ui.sdk_choice.isNoSdk
import org.elixir_lang.ui.sdk_choice.opens
import org.elixir_lang.ui.sdk_choice.pickInRow
import org.elixir_lang.ui.sdk_choice.row
import org.elixir_lang.ui.sdk_choice.rowText
import org.elixir_lang.ui.sdk_choice.saveNewSdk
import org.elixir_lang.ui.sdk_choice.stageElixirInstall
import org.elixir_lang.ui.sdk_choice.texts
import org.elixir_lang.ui.sdk_choice.waitForProject
import org.elixir_lang.ui.sdk_proof.ExpectedSdk
import org.elixir_lang.ui.sdk_proof.proveSdk
import org.elixir_lang.ui.sdk_settings.Rows
import org.elixir_lang.ui.sdk_settings.SdkPage
import org.elixir_lang.ui.sdk_settings.answerWhereToOpen
import org.elixir_lang.ui.sdk_settings.appears
import org.elixir_lang.ui.sdk_settings.checkNoIdeErrors
import org.elixir_lang.ui.sdk_settings.ebins
import org.elixir_lang.ui.sdk_settings.jdkXml
import org.elixir_lang.ui.sdk_settings.launchIdea
import org.elixir_lang.ui.sdk_settings.launchPyCharm
import org.elixir_lang.ui.sdk_settings.onElixirPage
import org.elixir_lang.ui.sdk_settings.projectAt
import org.elixir_lang.ui.sdk_settings.writeJdkTable
import org.junit.jupiter.api.Test
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.exists
import kotlin.io.path.invariantSeparatorsPathString
import kotlin.io.path.readText
import kotlin.io.path.writeText
import kotlin.jvm.optionals.getOrNull
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/**
 * New Project's "Elixir". PyCharm's makes the project with `mix new` and opens it on the SDK its page's row holds, with no
 * notice. With no project open, a failed `mix new` and its progress each show in a dialog, and neither a failure nor a
 * Cancel opens anything. IntelliJ IDEA, which has an "Elixir" of its own, lists no second one.
 */
class NewProjectTest {
    private val rows = Rows()

    @Test
    fun `PyCharm's New Project opens an Elixir project on the SDK its page picks`() {
        lateinit var install: String
        launchPyCharm("NewProjectTest", configure = { configDir ->
            writeJdkTable(configDir, listOf(jdkXml(ERLANG, ERLANG_SDK_TYPE_ID, RowsTable.erlangVersion, RowsTable.erlangHome, ebins(RowsTable.erlangHome))))
            install = stageElixirInstall(INSTALL)
        }) { _ ->
            val page = NewProjectPage(this)
            waitFor("the start project", 2.minutes) { getOpenProjects().isNotEmpty() }
            lateinit var elixir: String

            onPage(NONE) {
                page.openElixirAt(at("first"))
                with(page.dialog) {
                    val opensOn = rowText(SDK_ROW)
                    rows.check(NONE, "the row opens on no SDK: '$opensOn'", isNoSdk(opensOn))
                    rows.check(NONE, "Create is off", !page.createButton().isEnabled())
                    rows.check(NONE, "the page says why", appears("the reason", 10.seconds) { "An Elixir SDK must be chosen." in texts() })
                    clickInRow(SDK_ROW, isDetected(INSTALL))
                }
                elixir = saveNewSdk(rows, NONE, ui.dialog(xQuery { byTitle(SdkPage.ELIXIR.label) }), install, ERLANG)
                page.create()
                checkMade(NONE, "first", ExpectedSdk(elixir, install))
            }

            onPage(ONE) {
                page.openElixirAt(at("second"))
                val opensOn = page.dialog.rowText(SDK_ROW)
                rows.check(ONE, "the row opens on '$elixir': '$opensOn'", isSdk(elixir)(opensOn))
                page.create()
                checkMade(ONE, "second", ExpectedSdk(elixir, install))
            }
            checkNoIdeErrors(rows)
        }
        rows.assertAllHeld()
    }

    /** New Project closes, and [name] opens on [elixir]: its facet, Settings and a call into it each say so, and no notice shows. */
    private fun Driver.checkMade(row: String, name: String, elixir: ExpectedSdk) {
        rows.check(row, "New Project closes", closes(NewProjectPage(this).dialog))
        rows.check(row, "$name opens", appears("$name to open", 2.minutes) { answerWhereToOpen(); projectAt(at(name)) != null })
        waitForProject(at(name))
        val given = facetSdkName(name)
        rows.check(row, "$name's facet names '${elixir.name}': '$given'", given == elixir.name)
        proveSdk(rows, row, name, "", elixir, RowsTable.expectedErlang)
        checkNoSdkNotice(rows, row)
        onElixirPage("Cancel") {
            rows.check(row, "Settings > Elixir shows '${elixir.name}': '${fieldText()}'", isSdk(elixir.name)(fieldText()))
        }
    }

    @Test
    fun `PyCharm's welcome window says a failed mix new in a dialog, and its progress can be cancelled`() {
        lateinit var pidFile: Path
        launchPyCharm("NewProjectWelcomeTest", configure = { configDir ->
            RowsTable.seed(configDir)
            showWelcomeWindow(configDir)
            pidFile = holdMix(Path.of(RowsTable.oldHome))
        }) { _ ->
            val page = NewProjectPage(this)
            waitFor("the welcome window", 2.minutes) { welcomeScreen().present() }

            onPage(FAILS) {
                page.openElixirAt(at("fails"))
                page.dialog.pickInRow(SDK_ROW, isSdk(NEW))
                page.setModule("String")
                page.create()
                val told = ui.dialog(xQuery { byTitle("mix new failed") })
                rows.check(FAILS, "a dialog says it", opens(told, 1.minutes))
                val says = told.texts()
                rows.check(FAILS, "with mix's reason: '$says'", "String" in says)
                told.clickButtonText("OK")
                rows.check(FAILS, "nothing opens: ${openProjects()}", closes(told) && openProjects().isEmpty())
            }

            onPage(CANCELLED) {
                page.openElixirAt(at("cancelled"))
                page.dialog.pickInRow(SDK_ROW, isSdk(OLD))
                page.create()
                val cancel = progressCancel()
                rows.check(CANCELLED, "the progress is a dialog with a Cancel", opens(cancel))
                waitFor("mix to start", 30.seconds) { pidFile.exists() && pidFile.readText().isNotEmpty() }
                val mix = pidFile.readText().toLong()
                rows.check(CANCELLED, "mix runs", isAlive(mix))
                cancel.click()
                rows.check(CANCELLED, "mix is stopped", appears("mix to stop", 30.seconds) { !isAlive(mix) })
                rows.check(CANCELLED, "the progress closes", closes(cancel))
                rows.check(CANCELLED, "nothing opens: ${openProjects()}", openProjects().isEmpty())
            }
            checkNoIdeErrors(rows)
        }
        rows.assertAllHeld()
    }

    @Test
    fun `IntelliJ IDEA's New Project lists Elixir once`() {
        launchIdea("NewProjectIdeaTest", configure = { RowsTable.seed(it) }) { _ ->
            val page = NewProjectPage(this)
            waitFor("the welcome screen", 2.minutes) { welcomeScreen().present() }
            onPage(ONCE) {
                page.open()
                val names = page.names()
                rows.check(ONCE, "Elixir is listed once: $names", names.count { it == ELIXIR } == 1)
            }
            checkNoIdeErrors(rows)
        }
        rows.assertAllHeld()
    }

    /** [body] as row [name], with New Project closed after it. */
    private fun Driver.onPage(name: String, body: () -> Unit) {
        row(rows, name, body)
        // Last, as the dialogs [row] closes after a failure can be over it.
        runCatching { cancelDialogs(NEW_PROJECT) }
    }

    private fun Driver.openProjects(): List<String> = getOpenProjects().map { it.getName() }

    /** The Cancel of the dialog that shows the progress of `mix new`, which cuts a long title short. */
    private fun Driver.progressCancel(): UiComponent =
        ui.x("//div[.//div[@class='JProgressBar'] and not(.//div[@class='SdkComboBox'])]//div[@class='JButton' and @visible_text='Cancel']")

    private companion object {
        const val NONE = "PyCharm with no Elixir SDK"
        const val ONE = "PyCharm with one working Elixir SDK"
        const val FAILS = "a mix new that fails"
        const val CANCELLED = "a mix new that is cancelled"
        const val ONCE = "IntelliJ IDEA's list"

        fun at(name: String): Path = NoScreen.projects.resolve(name)

        fun isAlive(pid: Long): Boolean = ProcessHandle.of(pid).getOrNull()?.isAlive == true

        /** PyCharm shows its welcome window with no project open, not its start project. */
        fun showWelcomeWindow(configDir: Path) = configDir.resolve("options").createDirectories().resolve("advancedSettings.xml").writeText(
            """
            <application>
              <component name="AdvancedSettings">
                <option name="settings">
                  <map>
                    <entry key="welcome.screen.non.modal.enabled" value="false" />
                  </map>
                </option>
              </component>
            </application>
            """.trimIndent(),
        )

        /** The Elixir install at [home] given a `mix` that says its process in the file this gives, then runs until stopped. */
        fun holdMix(home: Path): Path {
            val pidFile = NoScreen.privateHome.resolve("held-mix.pid")
            home.resolve("bin/mix").writeText("File.write!(\"${pidFile.invariantSeparatorsPathString}\", System.pid())\nProcess.sleep(:infinity)\n")
            return pidFile
        }
    }
}
