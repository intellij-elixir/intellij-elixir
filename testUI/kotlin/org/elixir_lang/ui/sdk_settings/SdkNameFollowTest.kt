package org.elixir_lang.ui.sdk_settings

import com.intellij.driver.client.Driver
import com.intellij.driver.sdk.ui.components.common.welcomeScreen
import org.elixir_lang.ui.framework.core.addErlangSdkFromDisk
import org.elixir_lang.ui.framework.core.ensureWelcomeScreenInForeground
import org.elixir_lang.ui.framework.core.pickInField
import org.elixir_lang.ui.sdk_choice.facetSdkName
import org.elixir_lang.ui.sdk_choice.moduleSdk
import org.elixir_lang.ui.sdk_choice.stageProject
import org.junit.jupiter.api.Test
import java.nio.file.Path
import kotlin.io.path.readText
import kotlin.time.Duration.Companion.seconds

/**
 * An Elixir SDK the plugin named, on its page with project `one` open on it: its name follows a new Erlang and a new
 * home before Apply, Apply carries the name to the table and to `one`, and Cancel leaves both as they were. On IntelliJ
 * IDEA's Project Structure > SDKs and PyCharm's Settings > Elixir > SDKs, each ending in `one`'s editor resolving into
 * the SDK's new home and Erlang.
 */
class SdkNameFollowTest {
    @Test
    fun `on IntelliJ IDEA the plugin's name follows the page`() = run(pyCharm = false)

    @Test
    fun `on PyCharm the plugin's name follows the page`() = run(pyCharm = true)

    private fun run(pyCharm: Boolean) {
        val rows = Rows()
        val body: Driver.(Homes) -> Unit = { homes ->
            val otherHome = Homes.stageErlangOfAnotherMajor()
            val otherVersion = otpVersionFile(Path.of(otherHome)).readText().trim()
            val (erlang, elixir) = addSdks(pyCharm, homes.erlang.a, homes.elixir.a)
            val other = if (pyCharm) addErlangOnPage(otherHome) else addErlangOnWelcomeScreen(otherHome)
            val one = stageProject("one", elixirModuleIml(elixir, pyCharm), mapOf(SOURCE to resolvableSource("One")))
            openInThisWindow(one)
            val page = Page(this, pyCharm, rows)

            page.row("Cancel") { cancelAfterAFollow(it, page, elixir, erlang, other) }
            val rePaired = page.row("re-pair") { rePair(it, page, elixir, other, otherVersion) }
            val moved = rePaired?.let { name -> page.row("home") { homeChange(it, page, name, homes.elixir) } }
            if (moved != null) checkResolvesInAnEditor(rows, "home", SOURCE, homes.elixir.b, otherHome)
            checkNoIdeErrors(rows)
        }
        launchOn(pyCharm, "SdkNameFollowTest", body)
        rows.assertAllHeld()
    }

    /** The project's dialogs and its SDK reference, on either host. */
    private class Page(val driver: Driver, val pyCharm: Boolean, val rows: Rows) {
        fun <T> session(body: ElixirSdkPage.() -> T): T = driver.onElixirSdkPage(pyCharm, { driver.frameOf("one") }, body)

        /** The SDK `one` names: its module's own on IntelliJ IDEA, its facet's on PyCharm. */
        fun oneSdk(): String? = if (pyCharm) driver.facetSdkName() else driver.moduleSdk()

        /** [body] under [row], its failure the row's and whatever it left open closed; what it returned, or null if it threw. */
        fun <T> row(row: String, body: Driver.(String) -> T): T? = driver.pageRow(rows, row) { driver.body(row) }
    }

    /** [elixir] re-paired with [other] and its page cancelled: the table, its pairing and `one` are as they were. */
    private fun Driver.cancelAfterAFollow(row: String, page: Page, elixir: String, erlang: String, other: String) {
        page.session {
            select(elixir)
            ui.pickInField(other)
            page.rows.check(row, "the Name field follows before Cancel", appears("the Name field to follow", 10.seconds) { shownName() != elixir })
            cancel()
        }
        val table = tableNames()
        page.rows.check(row, "the table still holds '$elixir': $table", elixir in table)
        page.rows.check(row, "'$elixir' is still paired with '$erlang'", stored(elixir).pairedErlang == erlang)
        val oneSdk = page.oneSdk()
        page.rows.check(row, "one still names '$elixir': '$oneSdk'", oneSdk == elixir)
    }

    /**
     * [elixir] re-paired with [other], whose version is [otherVersion]: the Name field and the list's row follow before
     * Apply, and Apply carries the name to the table and to `one`. Returns the name it followed to.
     */
    private fun Driver.rePair(row: String, page: Page, elixir: String, other: String, otherVersion: String): String {
        val followed = page.session {
            select(elixir)
            ui.pickInField(other)
            page.rows.check(row, "the Name field names Erlang $otherVersion before Apply", appears("the follow", 10.seconds) { shownName().let { it != elixir && "(Erlang $otherVersion)" in it } })
            val name = shownName()
            // The small IDEs' list draws its rows itself, so it reads the Name field only when told to.
            if (page.pyCharm) ui.rowNames().let { page.rows.check(row, "the list's row reads '$name': $it", name in it) }
            apply()
            ok()
            name
        }
        checkRenamed(row, page, elixir, followed)
        return followed
    }

    /**
     * [name]'s home browsed to [home]'s B: the Name field follows to B's version before Apply, and Apply
     * carries the home and the name to the table and to `one`. Returns the name it followed to.
     */
    private fun Driver.homeChange(row: String, page: Page, name: String, home: Home): String {
        val followed = page.session {
            browseHome(name, home.b)
            page.rows.check(row, "the Name field names Elixir ${home.bVersion} before Apply", appears("the follow", 10.seconds) { shownName().let { it != name && "Elixir ${home.bVersion}" in it } })
            val shown = shownName()
            apply()
            ok()
            shown
        }
        checkRenamed(row, page, name, followed)
        page.rows.check(row, "'$followed' is saved at B", stored(followed).isAt(home.b))
        return followed
    }

    /** The table holds [new] and not [old], and `one` names [new], within 10 seconds of the dialog closing. */
    private fun Driver.checkRenamed(row: String, page: Page, old: String, new: String) {
        val table = tableNames()
        page.rows.check(row, "the table holds '$new', not '$old': $table", new in table && old !in table)
        val named = appears("one to name '$new'", 10.seconds) { page.oneSdk() == new }
        page.rows.check(row, "one names '$new': '${page.oneSdk()}'", named)
    }

    /** An Erlang SDK added at [home] from the welcome screen; its name. */
    private fun Driver.addErlangOnWelcomeScreen(home: String): String {
        ensureWelcomeScreenInForeground()
        lateinit var name: String
        welcomeScreen { name = addErlangSdkFromDisk(home) }
        return name
    }

    private companion object {
        const val SOURCE = "lib/one.ex"
    }
}
