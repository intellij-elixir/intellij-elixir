package org.elixir_lang.ui.open

import com.intellij.driver.sdk.invokeAction
import com.intellij.driver.sdk.ui.components.elements.balloon
import com.intellij.driver.sdk.waitForIndicators
import org.elixir_lang.ui.framework.clickLink
import org.elixir_lang.ui.framework.core.CHOOSER_TITLE
import org.elixir_lang.ui.framework.core.chooser
import org.elixir_lang.ui.framework.core.waitUntilReady
import org.elixir_lang.ui.sdk_choice.CHOOSE_LABEL
import org.elixir_lang.ui.sdk_choice.ModuleSdkEntry
import org.elixir_lang.ui.sdk_choice.StagedModule
import org.elixir_lang.ui.sdk_choice.addSdksOnWelcomeScreen
import org.elixir_lang.ui.sdk_choice.cancelDialogs
import org.elixir_lang.ui.sdk_choice.cancelTheChooser
import org.elixir_lang.ui.sdk_choice.chooserShows
import org.elixir_lang.ui.sdk_choice.focusedRow
import org.elixir_lang.ui.sdk_choice.mixNew
import org.elixir_lang.ui.sdk_choice.moduleIml
import org.elixir_lang.ui.sdk_choice.rowField
import org.elixir_lang.ui.sdk_choice.stageModules
import org.elixir_lang.ui.sdk_settings.Rows
import org.elixir_lang.ui.sdk_settings.appears
import org.elixir_lang.ui.sdk_settings.failedRow
import org.elixir_lang.ui.sdk_settings.frameOf
import org.elixir_lang.ui.sdk_settings.launchIdea
import org.elixir_lang.ui.sdk_settings.openInThisWindow
import org.elixir_lang.ui.sdk_settings.projectAt
import org.junit.jupiter.api.Test
import java.nio.file.Path
import kotlin.time.Duration.Companion.minutes

/**
 * IntelliJ IDEA: `mix new extra` run outside the IDE, in the folder of an open project, gives `extra` its module, and no
 * dialog opens. The notice that it has no Elixir SDK opens the chooser on its row, above those that come first by name.
 */
class CreatedMixProjectTest {
    @Test
    fun `mix new outside the IDE makes a module, and the notice asks for its SDK`() {
        val rows = Rows()
        launchIdea("CreatedMixProjectTest") { homes ->
            val (_, elixir) = addSdksOnWelcomeScreen(homes.erlang.a, homes.elixir.a)
            val project = stageModules(NAME, listOf(StagedModule(NAME, "", moduleIml("ELIXIR_MODULE", sdk = ModuleSdkEntry.Own(elixir)))))
            val watcher = WindowWatcher(this)
            runCatching {
                openInThisWindow(project)
                val frame = frameOf(NAME)
                val opened = checkNotNull(projectAt(project)) { "no project at $project" }
                waitForIndicators(opened, 5.minutes)

                watcher.start()
                mixNew(homes, EXTRA, root = project)
                invokeAction("Synchronize", now = false, component = frame.component)

                rows.check(ROW, "extra's module appears", appears("extra's module", 1.minutes) { modules(opened).any { it.name == EXTRA } })
                val extra = modules(opened).single { it.name == EXTRA }
                rows.check(ROW, "its file is in its folder: ${extra.iml}", extra.iml == project.resolve(Path.of(EXTRA, "$EXTRA.iml")))
                val notice = frame.balloon("Elixir SDK not valid")
                rows.check(ROW, "the notice shows", appears("the notice", 2.minutes) { notice.present() })
                val modals = watcher.stop()
                rows.check(ROW, "no dialog opens: $modals", modals.isEmpty())

                notice.clickLink(CHOOSE_LABEL)
                rows.check(ROW, "the notice asks the chooser", chooserShows())
                with(chooser()) {
                    waitUntilReady()
                    val focused = focusedRow(listOf(EXTRA, NAME))
                    rows.check(ROW, "the focused row is extra's: $focused", focused == EXTRA)
                    val (extraY, ownY) = listOf(EXTRA, NAME).map { rowField(it).getLocationOnScreen().y }
                    rows.check(ROW, "extra's row is first: $extraY above $ownY", extraY < ownY)
                }
                cancelTheChooser(rows, ROW)
            }.onFailure { failure ->
                runCatching { watcher.stop() }
                failedRow(rows, ROW, failure) { cancelDialogs(CHOOSER_TITLE) }
            }
        }
        rows.assertAllHeld()
    }

    private companion object {
        const val ROW = "mix new"
        const val NAME = "created_in"
        const val EXTRA = "extra"
    }
}
