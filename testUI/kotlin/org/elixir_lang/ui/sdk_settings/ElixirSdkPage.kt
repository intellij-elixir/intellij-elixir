package org.elixir_lang.ui.sdk_settings

import com.intellij.driver.client.Driver
import com.intellij.driver.sdk.ui.components.UiComponent
import com.intellij.driver.sdk.ui.components.elements.WindowUiComponent
import com.intellij.driver.sdk.ui.components.elements.tree
import com.intellij.driver.sdk.ui.components.idea.ProjectStructureUI
import com.intellij.driver.sdk.waitFor
import org.elixir_lang.ui.framework.core.clickButtonText
import org.elixir_lang.ui.framework.core.inProjectStructureSdks
import org.elixir_lang.ui.sdk_choice.ModuleSdkEntry
import org.elixir_lang.ui.sdk_choice.addSdksOnPage
import org.elixir_lang.ui.sdk_choice.addSdksOnWelcomeScreen
import org.elixir_lang.ui.sdk_choice.facetSdkName
import org.elixir_lang.ui.sdk_choice.moduleIml
import org.elixir_lang.ui.sdk_choice.moduleSdk
import java.nio.file.Path
import kotlin.time.Duration.Companion.seconds

/** The Elixir SDK page as both hosts show it: IntelliJ IDEA's Project Structure > SDKs, PyCharm's Settings > Elixir > SDKs. */
internal interface ElixirSdkPage {
    val ui: UiComponent

    fun select(name: String)

    /** [name]'s home browsed to [home]. */
    fun browseHome(name: String, home: String)

    fun cancel()

    /** What the page's Name field shows. */
    fun shownName(): String = ui.nameField().text

    fun apply() = ui.clickApply()

    fun ok() = ui.clickButtonText("OK")
}

/** [test]'s launch on PyCharm when [pyCharm], else on IntelliJ IDEA, with [configure] run on its config directory. */
internal fun launchOn(pyCharm: Boolean, test: String, body: Driver.(Homes) -> Unit, configure: (Path) -> Unit = {}) =
    if (pyCharm) {
        launchPyCharm("$test-pycharm", configure = configure, body = body)
    } else {
        launchIdea("$test-idea", configure = configure, body = body)
    }

/** An Erlang SDK and an Elixir SDK paired with it, added on PyCharm's SDK pages or IntelliJ IDEA's welcome screen; their names. */
internal fun Driver.addSdks(pyCharm: Boolean, erlangHome: String, elixirHome: String): Pair<String, String> =
    if (pyCharm) addSdksOnPage(erlangHome, elixirHome) else addSdksOnWelcomeScreen(erlangHome, elixirHome)

/** A module on [elixir]: its own module SDK on IntelliJ IDEA, its facet's on PyCharm. */
internal fun elixirModuleIml(elixir: String, pyCharm: Boolean): String =
    if (pyCharm) moduleIml("PYTHON_MODULE", """<configuration sdkName="$elixir" />""")
    else moduleIml("ELIXIR_MODULE", sdk = ModuleSdkEntry.Own(elixir))

/** The SDK the module [elixirModuleIml] writes names: its own module SDK on IntelliJ IDEA, its facet's on PyCharm. */
internal fun Driver.elixirModuleSdk(pyCharm: Boolean): String? = if (pyCharm) facetSdkName() else moduleSdk()

/** [body] as row [row]: a throw is that row's failure, with the dialogs it left open closed. What [body] returned, or null if it threw. */
internal fun <T> Driver.pageRow(rows: Rows, row: String, body: () -> T): T? =
    runCatching(body).onFailure { failure ->
        failedErlangStepRow(rows, row, failure) {
            runCatching { closeProjectStructure() }
            cancelSettings()
        }
    }.getOrNull()

/**
 * [body] on the Elixir SDK page of a dialog opened for it: PyCharm's Settings when [pyCharm], else Project Structure from
 * [window]. The body closes the dialog, with [ElixirSdkPage.ok] or [ElixirSdkPage.cancel].
 */
internal fun <T> Driver.onElixirSdkPage(pyCharm: Boolean, window: () -> WindowUiComponent, body: ElixirSdkPage.() -> T): T =
    if (pyCharm) {
        inSettings(SdkPage.ELIXIR) {
            val settings = this
            object : ElixirSdkPage {
                override val ui: UiComponent = settings
                override fun select(name: String) = settings.selectRow(name)
                override fun browseHome(name: String, home: String) = settings.browseHome(name, SdkPage.ELIXIR.chooserTitle, home)
                override fun cancel() = settings.clickButtonText("Cancel")
            }.body()
        }
    } else {
        window().inProjectStructureSdks { ProjectStructurePage(this).body() }
    }

private class ProjectStructurePage(override val ui: ProjectStructureUI) : ElixirSdkPage {
    override fun select(name: String) = ui.selectSdk(name)

    override fun browseHome(name: String, home: String) = ui.browseHome(name, home)

    override fun cancel() = ui.driver.closeProjectStructure()
}

/** [name]'s row selected on Project Structure > SDKs, and its page shown. */
internal fun ProjectStructureUI.selectSdk(name: String) {
    tree().clickRow { it == name }
    waitFor("the page of '$name'", 10.seconds) { selectedRow() == name }
}

/** The row selected on Project Structure > SDKs. */
internal fun ProjectStructureUI.selectedRow(): String? = tree().collectSelectedPaths().singleOrNull()?.path?.last()

/** The rows listed on Project Structure > SDKs. */
internal fun ProjectStructureUI.sdkRows(): List<String> = tree().collectExpandedPaths().map { it.path.last() }

/** [name]'s row selected on Project Structure > SDKs, then [browseHomeFromDisk] to [home] in the chooser titled [title]. */
internal fun ProjectStructureUI.browseHome(name: String, home: String, title: String = SdkPage.ELIXIR.chooserTitle) {
    selectSdk(name)
    browseHomeFromDisk(home, title)
    Thread.sleep(1_000)
}
