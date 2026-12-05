package org.elixir_lang.ui.sdk_choice

import org.elixir_lang.ui.framework.core.chooser
import org.elixir_lang.ui.framework.core.clickButtonText
import org.elixir_lang.ui.framework.core.isSdk
import org.elixir_lang.ui.framework.core.waitUntilReady
import org.elixir_lang.ui.sdk_choice.RowsTable.BROKEN
import org.elixir_lang.ui.sdk_choice.RowsTable.JDK
import org.elixir_lang.ui.sdk_choice.RowsTable.JDK_TYPE
import org.elixir_lang.ui.sdk_choice.RowsTable.NEW
import org.elixir_lang.ui.sdk_choice.RowsTable.OLD
import org.elixir_lang.ui.sdk_settings.ERROR_OUTLINE
import org.elixir_lang.ui.sdk_settings.Rows
import org.elixir_lang.ui.sdk_settings.appears
import org.elixir_lang.ui.sdk_settings.checkResolvesInAnEditor
import org.elixir_lang.ui.sdk_settings.launchIdea
import org.elixir_lang.ui.sdk_settings.resolvableSource
import org.junit.jupiter.api.Test
import java.nio.file.Path
import kotlin.time.Duration.Companion.seconds

/**
 * An umbrella, `hub` with its apps `alpha` and `beta`, has one row in the chooser, named for `hub` and naming its apps
 * under it, and no row for either app. An app's banner focuses `hub`'s row. OK gives the row's pick to `hub` and each
 * app, and each module's editor resolves the standard library through it; Cancel writes nothing. Over a JDK project SDK,
 * a module that isn't Elixir's keeps the JDK.
 */
class UmbrellaRowTest {
    private val rows = Rows()

    @Test
    fun `the umbrella's one row, from a banner and Cancel, then OK gives its pick to every app`() {
        launchIdea("UmbrellaRowTest-1", configure = { RowsTable.seed(it) }) { _ ->
            val frame = openStaged(stageUmbrella())

            row(rows, BANNER) {
                askTheChooser(rows, BANNER, ALPHA_SOURCE)
                chooser().apply {
                    waitUntilReady()
                    rows.check(BANNER, "no row for alpha or beta", APPS.none { hasRow(it) })
                    val focused = focusedRow(listOf(PROJECT_ROW, HUB))
                    rows.check(BANNER, "alpha's banner focuses hub's row: '$focused'", focused == HUB)
                }
                cancelTheChooser(rows, CANCEL)
                rows.check(CANCEL, "Cancel writes no project SDK: '${projectSdk()}'", projectSdk() == null)
                for (module in MODULES) rows.check(CANCEL, "$module still inherits, with no SDK of its own", moduleInheritsSdk(module))
            }

            row(rows, ONE_ROW) {
                readyChooser(rows, ONE_ROW, frame).apply {
                    rows.check(ONE_ROW, "a row for hub", hasRow(HUB))
                    rows.check(ONE_ROW, "no row for alpha or beta", APPS.none { hasRow(it) })
                    rows.check(ONE_ROW, "hub's row names its apps: '$APPS_LINE'", line(APPS_LINE).present())
                    val offered = rowText(PROJECT_ROW)
                    rows.check(ONE_ROW, "the Project SDK row offers the newest working Elixir '$NEW': '$offered'", isSdk(NEW)(offered))
                    val hub = rowText(HUB)
                    rows.check(ONE_ROW, "hub's row offers '$NEW' as the Project SDK: '$hub'", showsProjectSdk(hub, NEW))
                }
            }

            row(rows, REFUSED) {
                chooser().apply {
                    pickInRow(HUB, isSdk(BROKEN))
                    rows.check(REFUSED, "hub, changed to '$BROKEN', is outlined", appears("hub's outline", 10.seconds) { rowOutline(HUB) == ERROR_OUTLINE })
                    rows.check(REFUSED, "and OK is refused", appears("OK refused", 10.seconds) { !okButton.isEnabled() })
                    pickInRow(HUB, ::isProjectSdk)
                    rows.check(REFUSED, "with hub on Project SDK, OK is allowed", appears("OK allowed", 10.seconds) { okButton.isEnabled() })
                }
            }

            row(rows, OK) {
                chooser().apply {
                    pickInRow(HUB, isSdk(OLD))
                    clickButtonText("OK")
                }
                rows.check(OK, "OK closes the chooser", chooserCloses())
                rows.check(OK, "the project SDK is '$NEW': '${projectSdk()}'", appears("the project SDK", 10.seconds) { projectSdk() == NEW })
                for (module in MODULES) rows.check(OK, "$module has '$OLD' as its own: '${moduleSdk(module)}'", hasOwnSdk(module, OLD))
            }

            for ((module, source) in SOURCES) {
                row(rows, "$module resolves") { checkResolvesInAnEditor(rows, "$module resolves", source, RowsTable.oldHome, RowsTable.erlangHome) }
            }
        }
        rows.assertAllHeld()
    }

    @Test
    fun `over a JDK project SDK, OK on the umbrella's row leaves a module that isn't Elixir's the JDK`() {
        val tools = StagedModule("tools", "tools", moduleIml("JAVA_MODULE"))
        launchIdea("UmbrellaRowTest-2", configure = { RowsTable.seed(it, jdk = true) }) { _ ->
            val frame = openStaged(stageUmbrella(hubModules(tools), projectSdk = JDK to JDK_TYPE))

            row(rows, OVER_JDK) {
                readyChooser(rows, OVER_JDK, frame).apply {
                    rows.check(OVER_JDK, "no row for alpha or beta", APPS.none { hasRow(it) })
                    val offered = rowText(PROJECT_ROW)
                    rows.check(OVER_JDK, "the Project SDK row offers '$NEW' over the JDK: '$offered'", isSdk(NEW)(offered))
                    clickButtonText("OK")
                }
                rows.check(OVER_JDK, "OK closes the chooser", chooserCloses())
                rows.check(OVER_JDK, "the project SDK is '$NEW': '${projectSdk()}'", appears("the project SDK", 10.seconds) { projectSdk() == NEW })
                for (module in MODULES) rows.check(OVER_JDK, "$module inherits '$NEW'", moduleInheritsSdk(module) && moduleSdk(module) == NEW)
                rows.check(OVER_JDK, "tools keeps the JDK as its own: '${moduleSdk("tools")}'", hasOwnSdk("tools", JDK))
            }
        }
        rows.assertAllHeld()
    }

    /** `hub` staged as `mix new --umbrella` makes it, its apps under `apps`, with a source in each module that [checkResolvesInAnEditor] reads. */
    private fun stageUmbrella(modules: List<StagedModule> = hubModules(), projectSdk: Pair<String, String>? = null): Path =
        stageModules(
            HUB,
            modules,
            projectSdk,
            SOURCES.entries.associate { (module, source) ->
                source to resolvableSource("${module.replaceFirstChar(Char::uppercase)}Calls")
            } + ("mix.exs" to mixExs(HUB, "[apps_path: \"apps\", version: \"0.1.0\"]")),
        )

    private companion object {
        val SOURCES = mapOf(HUB to "lib/hub_calls.ex", "alpha" to "apps/alpha/lib/alpha_calls.ex", "beta" to "apps/beta/lib/beta_calls.ex")
        val MODULES = SOURCES.keys
        val APPS = MODULES - HUB
        val ALPHA_SOURCE = SOURCES.getValue("alpha")
        const val APPS_LINE = "umbrella: alpha, beta use hub's SDK"
        const val BANNER = "from alpha's banner"
        const val CANCEL = "Cancel writes nothing"
        const val ONE_ROW = "the umbrella's one row"
        const val REFUSED = "a changed broken row refuses OK"
        const val OK = "OK gives the row's pick to every app"
        const val OVER_JDK = "over a JDK project SDK"
    }
}
