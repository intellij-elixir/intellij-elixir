package org.elixir_lang.ui.open

import com.intellij.driver.sdk.ui.components.elements.balloon
import org.elixir_lang.ui.framework.clickLink
import org.elixir_lang.ui.framework.core.CHOOSER_TITLE
import org.elixir_lang.ui.sdk_choice.cancelDialogs
import org.elixir_lang.ui.sdk_choice.mixAppFiles
import org.elixir_lang.ui.sdk_choice.moduleIml
import org.elixir_lang.ui.sdk_choice.moduleNames
import org.elixir_lang.ui.sdk_choice.stageProject
import org.elixir_lang.ui.sdk_choice.texts
import org.elixir_lang.ui.sdk_settings.Rows
import org.elixir_lang.ui.sdk_settings.appears
import org.elixir_lang.ui.sdk_settings.failedRow
import org.elixir_lang.ui.sdk_settings.fileOpenInThisWindow
import org.elixir_lang.ui.sdk_settings.frameOf
import org.elixir_lang.ui.sdk_settings.launchIdea
import org.junit.jupiter.api.Test
import kotlin.time.Duration.Companion.minutes

/**
 * IntelliJ IDEA: a Java module saved with an Elixir facet over two Mix projects that have no module of their own. The open
 * makes none and its notice lists both. "Add modules" gives each its module, and the notice that they have no Elixir SDK
 * names them in the Java module's place. No dialog opens.
 */
class MixProjectsWithoutModulesTest {
    @Test
    fun `an open project's Mix projects without modules get them from the notice`() {
        val rows = Rows()
        launchIdea("MixProjectsWithoutModulesTest") {
            val readmes = FOLDERS.values.associate { "${it}README.md" to "# A Mix project" }
            val sources = FOLDERS.entries.fold(readmes) { files, (app, folder) -> files + mixAppFiles(app, folder) }
            val project = stageProject(NAME, moduleIml("JAVA_MODULE", "<configuration />"), sources)
            val watcher = WindowWatcher(this)
            runCatching {
                fileOpenInThisWindow(project)
                watcher.start()

                val notice = frameOf(NAME).balloon("Mix projects without modules")
                val lists = appears("the notice", 5.minutes) { "admin and elixir" in notice.texts() }
                rows.check(ROW, "the notice lists both: '${notice.texts()}'", lists)
                rows.check(ROW, "neither has a module yet: ${moduleNames()}", moduleNames() == listOf(NAME))

                notice.clickLink("Add modules")
                val made = appears("their modules", 1.minutes) { moduleNames().toSet() == FOLDERS.keys + NAME }
                rows.check(ROW, "each has its module: ${moduleNames()}", made)
                val without = frameOf(NAME).balloon("Elixir SDK not valid")
                val names = appears("the SDK notice", 2.minutes) { "admin and web_elixir have no Elixir SDK." in without.texts() }
                rows.check(ROW, "the notice names both and not $NAME: '${without.texts()}'", names)

                val modals = watcher.stop()
                rows.check(ROW, "no dialog opens: $modals", modals.isEmpty())
            }.onFailure { failure ->
                runCatching { watcher.stop() }
                failedRow(rows, ROW, failure) { cancelDialogs(CHOOSER_TITLE) }
            }
        }
        rows.assertAllHeld()
    }

    private companion object {
        const val ROW = "Mix projects without modules"
        const val NAME = "web"

        /** Each Mix project's folder from the project's, by its app. */
        val FOLDERS = mapOf("admin" to "admin/", "web_elixir" to "elixir/")
    }
}
