package org.elixir_lang.ui.sdk_settings

import com.intellij.driver.client.Driver
import com.intellij.driver.sdk.ui.components.common.welcomeScreen
import com.intellij.driver.sdk.ui.components.elements.WindowUiComponent
import org.elixir_lang.ui.framework.core.addElixirSdkFromDisk
import org.elixir_lang.ui.framework.core.addErlangSdkFromDisk
import org.elixir_lang.ui.framework.core.clickButtonText
import org.elixir_lang.ui.framework.core.ensureWelcomeScreenInForeground
import org.elixir_lang.ui.framework.core.inProjectStructureSdks
import org.elixir_lang.ui.framework.core.sdksAt
import org.elixir_lang.ui.framework.core.under
import org.elixir_lang.ui.sdk_choice.open
import org.junit.jupiter.api.Test

/**
 * A Model's home changed with the home field's browse button and applied: the SDK table then holds the new home, its
 * library paths and its version. On PyCharm's Internal Erlang SDKs and SDKs pages, in modal Settings; on IntelliJ IDEA's
 * Project Structure > SDKs, whose browse throws before it sets the new home's paths up (IDEA-396709).
 */
class SdkHomeBrowseTest {
    @Test
    fun `browsing to a new home keeps it on both SDK pages`() {
        val rows = Rows()
        launchPyCharm("SdkHomeBrowseTest") { homes ->
            closeInternalErrors("setup")
            addElixirOnPage(homes.elixir.a, addErlangOnPage(homes.erlang.a))
            val erlang = browseRow(rows, SdkPage.ERLANG, homes.erlang)
            // The Erlang SDK's move renames the Elixir SDK the plugin named after it, so each row finds its Model by its home.
            val elixir = browseRow(rows, SdkPage.ELIXIR, homes.elixir)
            if (erlang != null && elixir != null) {
                val row = "the browsed SDKs work in an editor"
                pageRow(rows, row) {
                    openInThisWindow(stagePyCharmProject("sdk_home_browse_pycharm"))
                    checkWorksInAnEditor(rows, row, STAGED_SOURCE, "sdk_home_browse_pycharm", homes.elixir.b, elixir, homes.erlang.b, erlang)
                }
            }
        }
        rows.assertAllHeld()
    }

    @Test
    fun `on IntelliJ IDEA an Elixir SDK browsed to a new home takes its paths and version`() {
        val rows = Rows()
        val project = stageIdeaProject("sdk_home_browse")
        launchIdea("SdkHomeBrowseTest-idea") { homes ->
            ensureWelcomeScreenInForeground()
            closeInternalErrors("setup")
            var saved: Pair<String, String>? = null
            welcomeScreen {
                val erlang = addErlangSdkFromDisk(homes.erlang.a)
                ideaRow(rows, "E-pick", homes.elixir, erlang, pick = true)
                saved = ideaRow(rows, "E-disk", homes.elixir, erlang, pick = false)?.let { it to erlang }
            }
            saved?.let { (elixir, erlang) ->
                pageRow(rows, "E-disk") {
                    open(project)
                    checkWorksInAnEditor(rows, "E-disk", STAGED_SOURCE, "sdk_home_browse", homes.elixir.b, elixir, homes.erlang.a, erlang)
                }
            }
        }
        rows.assertAllHeld()
    }

    /** The Model at [home]'s A browsed to its B on [sdkPage]; its name at B, or null if the row threw. */
    private fun Driver.browseRow(rows: Rows, sdkPage: SdkPage, home: Home): String? {
        val page = sdkPage.label
        val homeA = home.a
        val homeB = home.b
        closeInternalErrors("$page-start")
        val model = checkOneSdkAt(rows, page, homeA)
        val before = stored(model)
        val versionA = before.version
        rows.check(page, "before Browse a CLASSES root lies under A '$homeA'", before.classesRoots.any { under(it, homeA) })
        return runCatching {
            inSettings(sdkPage) {
                val browsed = driver.errorsDuring("$page-browsed") { browseHome(model, sdkPage.chooserTitle, homeB) }
                rows.check(page, "the IDE reported no error on Browse: $browsed", browsed.isEmpty())
                val applied = driver.errorsDuring("$page-applied") {
                    clickApply()
                    Thread.sleep(1_000)
                }
                rows.check(page, "the IDE reported no error on Apply: $applied", applied.isEmpty())
                clickButtonText("OK")
            }
            // A name the plugin gave follows the home, so the Model is the one SDK at B.
            val moved = checkOneSdkAt(rows, page, homeB)
            val stored = stored(moved)
            rows.check(page, "home '${stored.home}' is B '$homeB'", stored.isAt(homeB))
            rows.check(page, "a CLASSES root lies under B: ${stored.classesRoots}", stored.classesRoots.any { under(it, homeB) })
            rows.check(page, "no CLASSES root lies under A '$homeA'", stored.classesRoots.none { under(it, homeA) })
            rows.check(
                page,
                "version '${stored.version}' is not A's '$versionA' and names B's '${home.bVersion}'",
                stored.version != versionA && stored.version.orEmpty().contains(home.bVersion),
            )
            moved
        }.onFailure { failure ->
            rows.fail(page, failure)
            closeInternalErrors("$page-failed")
            cancelSettings()
        }.getOrNull()
    }

    /**
     * X, added at Elixir A paired with [erlang], browsed to B on Project Structure > SDKs: with [pick], by the popup's row
     * for Y, an SDK added at B; else from disk. The stored X is read after Apply and again after OK. The platform's own
     * error from the browse is allowed; only an error through the plugin fails the row. X's name at B, or null if the row
     * threw.
     */
    private fun WindowUiComponent.ideaRow(rows: Rows, row: String, home: Home, erlang: String, pick: Boolean): String? =
        driver.pageRow(rows, row) {
            val x = addElixirSdkFromDisk(home.a, erlang)
            val y = if (pick) addElixirSdkFromDisk(home.b, erlang) else null
            val atB = driver.sdksAt(home.b).toSet()
            inProjectStructureSdks {
                selectSdk(x)
                val browsed = driver.errorsDuring("$row-browse") {
                    if (y != null) browseHomePick(y) else browseHomeFromDisk(home.b)
                    Thread.sleep(1_000)
                }
                rows.check(row, "the IDE reported no error through the plugin on Browse: $browsed", browsed.isEmpty())
                val applied = driver.errorsDuring("$row-apply") {
                    clickApply()
                    Thread.sleep(1_000)
                }
                rows.check(row, "the IDE reported no error through the plugin on Apply: $applied", applied.isEmpty())
                // The follow may have renamed X: it is the one SDK at B the browse added.
                val moved = (driver.sdksAt(home.b) - atB).single()
                driver.checkAllB(rows, row, "after Apply", moved, home)
                val ok = driver.errorsDuring("$row-ok") { clickButtonText("OK") }
                rows.check(row, "the IDE reported no error through the plugin on OK: $ok", ok.isEmpty())
                driver.checkAllB(rows, row, "after OK", moved, home)
                driver.checkPaired(rows, row, moved, erlang)
                moved
            }
        }

    /** The stored [model] has B's home, CLASSES and SOURCES under B and none under A, and a version naming B's. */
    private fun Driver.checkAllB(rows: Rows, row: String, step: String, model: String, home: Home) {
        val stored = stored(model)
        rows.check(row, "$step '$model''s home '${stored.home}' is B", stored.isAt(home.b))
        for ((type, roots) in listOf("CLASSES" to stored.classesRoots, "SOURCES" to stored.sourcesRoots)) {
            rows.check(row, "$step a $type root lies under B, none under A: $roots", roots.any { under(it, home.b) } && roots.none { under(it, home.a) })
        }
        rows.check(row, "$step the version '${stored.version}' names B's '${home.bVersion}'", stored.version.orEmpty().contains(home.bVersion))
    }
}
