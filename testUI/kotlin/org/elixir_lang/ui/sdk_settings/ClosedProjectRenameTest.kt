package org.elixir_lang.ui.sdk_settings

import com.intellij.driver.client.Driver
import com.intellij.driver.client.Remote
import com.intellij.driver.sdk.openFile
import com.intellij.driver.sdk.ui.components.elements.balloon
import com.intellij.driver.sdk.ui.ui
import org.elixir_lang.jps.shared.ElixirSdkTypeId.ELIXIR_SDK_TYPE_ID
import org.elixir_lang.ui.framework.core.inProjectStructureSdks
import org.elixir_lang.ui.framework.core.selectItemByAccessibleName
import org.elixir_lang.ui.sdk_choice.facetSdkName
import org.elixir_lang.ui.sdk_choice.moduleSdk
import org.elixir_lang.ui.sdk_choice.projectSdk
import org.elixir_lang.ui.sdk_choice.projectSdkXml
import org.elixir_lang.ui.sdk_choice.stageProject
import org.elixir_lang.ui.sdk_choice.texts
import org.elixir_lang.ui.sdk_proof.ExpectedSdk
import org.elixir_lang.ui.sdk_proof.proveSdk
import org.junit.jupiter.api.Test
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/**
 * An Elixir SDK renamed on its page while project `two`, which names it, is closed: `two` opens on the new name, with no
 * unknown-SDK notice, and on IntelliJ IDEA no problem in Project Structure. `two` names it as its module's own SDK and
 * its project SDK on IntelliJ IDEA, and as its Elixir facet's SDK on PyCharm. Each ends in `two`'s editor resolving into
 * the SDK.
 */
class ClosedProjectRenameTest {
    @Test
    fun `on IntelliJ IDEA a closed project opens on the new name`() = run(pyCharm = false)

    @Test
    fun `on PyCharm a closed project's facet opens on the new name`() = run(pyCharm = true)

    private fun run(pyCharm: Boolean) {
        val rows = Rows()
        val body: Driver.(Homes) -> Unit = { homes ->
            val (erlang, elixir) = addSdks(pyCharm, homes.erlang.a, homes.elixir.a)
            val one = stageProject("one", elixirModuleIml(elixir, pyCharm), mapOf("lib/one.ex" to "defmodule One do\nend"))
            val two = stageProject("two", elixirModuleIml(elixir, pyCharm), twoFiles(elixir, pyCharm))
            pageRow(rows, "rename") {
                // Opened once with its source showing, so its next open loads its cached model and restores the editor.
                openInThisWindow(two)
                openFile(SOURCE, waitForCodeAnalysis = false)
                Thread.sleep(2_000)
                // In this window: `two` closes.
                openInThisWindow(one)
                rename(pyCharm, elixir)
                val table = tableNames()
                rows.check("rename", "the table holds '$RENAMED', not '$elixir': $table", RENAMED in table && elixir !in table)
                proveSdk(rows, "rename", "one", "", ExpectedSdk(RENAMED, homes.elixir.a), ExpectedSdk(erlang, homes.erlang.a))
            }
            pageRow(rows, "open") {
                openInThisWindow(two)
                checkRenamedNotice(rows, elixir)
                val names: () -> List<String?> = { if (pyCharm) listOf(facetSdkName()) else listOf(moduleSdk(), projectSdk()) }
                val named = appears("two to name '$RENAMED'", 1.minutes) { names().all { it == RENAMED } }
                rows.check("open", "two names '$RENAMED': ${names()}", named)
                openFile(SOURCE, waitForCodeAnalysis = false)
                rows.check("open", "the editor shows no unknown-SDK notice", !appearsReading("an unknown-SDK notice", 10.seconds) { unknownSdkNotice() })
                if (!pyCharm) problemCount().let { rows.check("open", "Project Structure counts no problem: $it", it == 0) }
                proveSdk(rows, "open", "two", "", ExpectedSdk(RENAMED, homes.elixir.a), ExpectedSdk(erlang, homes.erlang.a))
            }
            checkNoIdeErrors(rows)
        }
        launchOn(pyCharm, "ClosedProjectRenameTest", body)
        rows.assertAllHeld()
    }

    /** [old] renamed [RENAMED] on its page in the open project `one`, and applied. */
    private fun Driver.rename(pyCharm: Boolean, old: String) =
        onElixirSdkPage(pyCharm, { frameOf("one") }) {
            select(old)
            ui.nameField().text = RENAMED
            apply()
            ok()
        }

    /** `two`'s "Elixir SDK renamed" balloon says its reference to [old] was updated to [RENAMED]. */
    private fun Driver.checkRenamedNotice(rows: Rows, old: String) {
        val notice = frameOf("two").balloon(ELIXIR_SDK_RENAMED)
        rows.check("open", "the '$ELIXIR_SDK_RENAMED' notice shows", appears("the notice", 1.minutes) { notice.present() })
        val line = "two's Elixir SDK '$old' was renamed to '$RENAMED'; updated."
        val told = notice.texts()
        rows.check("open", "the notice says '$line': '$told'", line in told)
    }

    /** The platform's notice over an editor whose project names an SDK the table doesn't have. */
    private fun Driver.unknownSdkNotice(): Boolean = ui.x("//div[@class='UnknownSdkEditorPanel']").present()

    /** The count Project Structure's Problems shows, read a few seconds after it opens, once its analysis has run. */
    private fun Driver.problemCount(): Int = frameOf("two").inProjectStructureSdks {
        driver.selectItemByAccessibleName("Project structure categories", "Problems", fullMatch = true)
        Thread.sleep(5_000)
        val pane = x("//div[@javaclass='$ERROR_PANE']")
        driver.cast(pane.component, ErrorPaneRef::class).getErrorsCount().also { driver.closeProjectStructure() }
    }

    @Remote(ERROR_PANE, plugin = "com.intellij.java/intellij.java.ui")
    interface ErrorPaneRef {
        fun getErrorsCount(): Int
    }

    private companion object {
        const val RENAMED = "Renamed Elixir"
        const val ELIXIR_SDK_RENAMED = "Elixir SDK renamed"
        const val SOURCE = "lib/two.ex"
        const val ERROR_PANE = "com.intellij.openapi.roots.ui.configuration.ErrorPaneConfigurable"

        /** `two`'s source, and on IntelliJ IDEA its project SDK, [elixir]. */
        fun twoFiles(elixir: String, pyCharm: Boolean): Map<String, String> =
            mapOf(SOURCE to "defmodule Two do\nend\n") + if (pyCharm) emptyMap() else mapOf(".idea/misc.xml" to projectSdkXml(elixir, ELIXIR_SDK_TYPE_ID))
    }
}
