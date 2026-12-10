package org.elixir_lang.ui.sdk_settings

import com.intellij.driver.client.Driver
import com.intellij.driver.sdk.ui.UiText.Companion.asString
import com.intellij.driver.sdk.ui.components.UiComponent
import com.intellij.driver.sdk.ui.components.idea.ProjectStructureUI
import com.intellij.driver.sdk.ui.components.settings.SettingsDialogUiComponent
import org.elixir_lang.jps.shared.ElixirSdkTypeId.ELIXIR_SDK_TYPE_ID
import org.elixir_lang.jps.shared.ErlangSdkTypeId.ERLANG_SDK_TYPE_ID
import org.elixir_lang.ui.framework.core.clickButtonText
import org.elixir_lang.ui.framework.core.inProjectStructureSdks
import org.elixir_lang.ui.framework.core.under
import org.elixir_lang.ui.sdk_choice.stageProject
import org.elixir_lang.ui.sdk_proof.ExpectedSdk
import org.elixir_lang.ui.sdk_proof.proveSdk
import org.junit.jupiter.api.Test
import java.nio.file.Path
import kotlin.time.Duration.Companion.seconds

/**
 * The plugin's Erlang SDK moved to another home on its page, with project `one` open on an Elixir SDK the plugin names
 * after it: before Apply the page names the Elixir SDKs Apply renames, Cancel renames none, and Apply renames them as
 * the page said, on an Elixir SDK's page left open too; a later Apply keeps the names and the code paths. On IntelliJ
 * IDEA's Project Structure > SDKs and PyCharm's Settings > Elixir, each ending in `one`'s editor resolving into the
 * Erlang SDK's new home.
 */
class ErlangMoveTest {
    @Test
    fun `on IntelliJ IDEA the Erlang SDK page names what Apply renames`() = run(pyCharm = false)

    @Test
    fun `on PyCharm the Erlang SDK page names what Apply renames`() = run(pyCharm = true)

    private fun run(pyCharm: Boolean) {
        val rows = Rows()
        val body: Driver.(Homes) -> Unit = { homes ->
            val one = stageProject("one", elixirModuleIml(P, pyCharm))
            openInThisWindow(one)
            val host = Host(this, pyCharm)

            pageRow(rows, "line") { theLine(rows, host, homes.erlang) }
            pageRow(rows, "Cancel") { cancelled(rows, host, homes.erlang) }
            val renamed = pageRow(rows, "Apply") { applyRenames(rows, host, homes.erlang) }
            if (renamed != null) proveSdk(rows, "editor", "one", "", ExpectedSdk(renamed, homes.elixir.a), ExpectedSdk(E, homes.erlang.b))
            checkNoIdeErrors(rows)
        }
        launchOn(pyCharm, "ErlangMoveTest", body, configure = ::seed)
        rows.assertAllHeld()
    }

    /** E's page and the Elixir SDKs' pages of one dialog: Project Structure > SDKs, or Settings > Elixir. */
    private class Host(val driver: Driver, val pyCharm: Boolean) {
        fun <T> session(body: Session.() -> T): T =
            if (pyCharm) {
                driver.inSettings(SdkPage.ELIXIR) { SettingsSession(this).body() }
            } else {
                driver.frameOf("one").inProjectStructureSdks { ProjectStructureSession(this).body() }
            }

        /** The SDK `one` names: its module's own on IntelliJ IDEA, its facet's on PyCharm. */
        fun oneSdk(): String? = driver.elixirModuleSdk(pyCharm)
    }

    private interface Session {
        val ui: UiComponent

        /** The SDK [name]'s page shown, one of [page]'s. */
        fun show(page: SdkPage, name: String)

        /** The Erlang SDK [name]'s home browsed to [home] on its page, which stays shown. */
        fun browseErlangHome(name: String, home: String)

        /** What the page's Name field shows. */
        fun shownName(): String = ui.nameField().text

        /** The rows the Elixir SDKs' list shows. */
        fun elixirRows(): List<String>

        /** The line the Erlang SDK page shows, or null. */
        fun line(): String? =
            ui.xx("//div[@class='JBLabel' and starts-with(@visible_text, '$LINE')]").list().firstOrNull()?.getAllTexts()?.asString("")

        fun apply() = ui.clickApply()

        fun ok() = ui.clickButtonText("OK")

        fun cancel()
    }

    private class ProjectStructureSession(override val ui: ProjectStructureUI) : Session {
        override fun show(page: SdkPage, name: String) = ui.selectSdk(name)

        override fun browseErlangHome(name: String, home: String) = ui.browseHome(name, home, SdkPage.ERLANG.chooserTitle)

        override fun elixirRows(): List<String> = ui.sdkRows()

        override fun cancel() = ui.driver.closeProjectStructure()
    }

    private class SettingsSession(override val ui: SettingsDialogUiComponent) : Session {
        override fun show(page: SdkPage, name: String) {
            ui.openSdkPage(page)
            ui.selectRow(name)
        }

        override fun browseErlangHome(name: String, home: String) {
            ui.openSdkPage(SdkPage.ERLANG)
            ui.browseHome(name, SdkPage.ERLANG.chooserTitle, home)
        }

        override fun elixirRows(): List<String> {
            ui.openSdkPage(SdkPage.ELIXIR)
            return ui.rowNames()
        }

        override fun cancel() = ui.clickButtonText("Cancel")
    }

    /** E's page: no line at its saved home; browsed to B, a line naming P and P2 under B's version, and not U. */
    private fun theLine(rows: Rows, host: Host, erlang: Home) = host.session {
        show(SdkPage.ERLANG, E)
        rows.check("line", "no line at the saved home: '${line()}'", line() == null)
        browseErlangHome(E, erlang.b)
        val names = awaitLine(rows, "line", erlang)
        rows.check("line", "it names P and P2 under Erlang ${erlang.bVersion}: $names", names != null)
        rows.check("line", "it leaves U out: '${line()}'", line()?.contains(U) == false)
        cancel()
    }

    /** Guard: the line's gestures, then Cancel: the table, E's home and `one` are as staged. */
    private fun Driver.cancelled(rows: Rows, host: Host, erlang: Home) {
        host.session {
            browseErlangHome(E, erlang.b)
            awaitLine(rows, "Cancel", erlang)
            cancel()
        }
        val table = tableNames()
        rows.check("Cancel", "the table holds P, P2 and U as staged: $table", listOf(P, P2, U).all(table::contains))
        rows.check("Cancel", "E is at A", stored(E).isAt(erlang.a))
        rows.check("Cancel", "one names P: '${host.oneSdk()}'", host.oneSdk() == P)
    }

    /**
     * In one dialog, P's page shown, then E browsed to B and applied: the table and P's page hold the names the line gave
     * P and P2, `one` names P's, and E, P and U are on B's code paths; a later Apply, after U's Name typed, keeps those
     * names and P's and U's code paths on B.
     */
    private fun Driver.applyRenames(rows: Rows, host: Host, erlang: Home): String = host.session {
        show(SdkPage.ELIXIR, P)
        browseErlangHome(E, erlang.b)
        val (pNew, p2New) = awaitLine(rows, "Apply", erlang) ?: error("no line: '${line()}'")
        apply()
        val renamed = appears("the renames applied", 15.seconds) { pNew in tableNames() }
        val table = tableNames()
        rows.check("Apply", "the table holds P and P2 under the line's names: $table", renamed && p2New in table && P !in table && P2 !in table)
        rows.check("Apply", "U keeps its name: $table", U in table)
        rows.check("Apply", "E is at B", stored(E).isAt(erlang.b))
        checkPathsOnB(rows, "Apply", listOf(E, pNew, U), erlang)
        rows.check("Apply", "one names '$pNew': '${host.oneSdk()}'", appears("one to follow", 10.seconds) { host.oneSdk() == pNew })

        show(SdkPage.ELIXIR, pNew)
        rows.check("open page", "P's Name field reads '$pNew': '${shownName()}'", appears("P's Name field", 10.seconds) { shownName() == pNew })
        val listRows = elixirRows()
        rows.check("open page", "the list holds '$pNew' and '$p2New': $listRows", pNew in listRows && p2New in listRows && P !in listRows)

        show(SdkPage.ELIXIR, U)
        ui.nameField().text = U_TYPED
        apply()
        appears("U renamed", 10.seconds) { U_TYPED in tableNames() }
        val later = tableNames()
        rows.check("later Apply", "P and P2 keep their new names: $later", pNew in later && p2New in later)
        checkPathsOnB(rows, "later Apply", listOf(pNew, U_TYPED), erlang)
        ok()
        pNew
    }

    /** [row]'s check that each of [sdks]' code paths are [erlang]'s B's, not its A's. */
    private fun Driver.checkPathsOnB(rows: Rows, row: String, sdks: List<String>, erlang: Home) {
        for (sdk in sdks) {
            val classes = stored(sdk).classesRoots
            rows.check(row, "'$sdk''s code paths are B's, not A's: $classes", classes.any { under(it, erlang.b) } && classes.none { under(it, erlang.a) })
        }
    }

    /** The line, once it shows, as P's and P2's new names when it names those two under B's version; else null. */
    private fun Session.awaitLine(rows: Rows, row: String, erlang: Home): Pair<String, String>? {
        val shown = appears("the Erlang page's line", 15.seconds) { line() != null }
        val text = line()
        rows.check(row, "the line shows before Apply: '$text'", shown)
        val pNew = text?.substringAfter(": ")?.substringBefore(", ") ?: return null
        return (pNew to "$pNew (2)").takeIf {
            text == "${LINE}2 Elixir SDKs named for this Erlang: $pNew, $pNew (2)" && "(Erlang ${erlang.bVersion})" in pNew
        }
    }

    private companion object {
        const val LINE = "Apply also renames "
        const val E = "Erlang Move"
        const val P = "Elixir Move"
        const val P2 = "Elixir Move (2)"
        const val U = "work"
        const val U_TYPED = "work2"

        /**
         * The table written in [configDir]: E at the Erlang install the build resolves; on the Elixir install, P and P2
         * paired with E under the plugin's marker, and U paired with E without it; each with its code paths.
         */
        fun seed(configDir: Path) {
            val erlang = buildErlangHome
            val elixir = buildElixirHome
            val erlangVersion = otpVersion(Path.of(erlang))
            val elixirVersion = elixirVersion(Path.of(elixir))
            fun elixirSdk(name: String, marked: Boolean) =
                jdkXml(name, ELIXIR_SDK_TYPE_ID, elixirVersion, elixir, ebins(elixir) + ebins(erlang), pairedXml(erlang, E, marked))
            writeJdkTable(
                configDir,
                listOf(
                    jdkXml(E, ERLANG_SDK_TYPE_ID, erlangVersion, erlang, ebins(erlang)),
                    elixirSdk(P, marked = true),
                    elixirSdk(P2, marked = true),
                    elixirSdk(U, marked = false),
                ),
            )
        }
    }
}
