package org.elixir_lang.ui.smoke

import com.intellij.driver.sdk.step
import com.intellij.driver.sdk.ui.components.common.ideFrame
import com.intellij.driver.sdk.ui.components.elements.balloon
import org.elixir_lang.notification.setup_sdk.Notifier.MIX_DEPS_OUTDATED_TITLE
import org.elixir_lang.ui.code_intelligence.Answer
import org.elixir_lang.ui.code_intelligence.FeatureProbes
import org.elixir_lang.ui.code_intelligence.SmokeRow
import org.elixir_lang.ui.code_intelligence.addSdks
import org.elixir_lang.ui.code_intelligence.check
import org.elixir_lang.ui.code_intelligence.verdict
import org.elixir_lang.ui.framework.clickLink
import org.elixir_lang.ui.framework.core.IdeTestContext
import org.elixir_lang.ui.framework.core.NoScreen
import org.elixir_lang.ui.framework.core.assignElixirSdk
import org.elixir_lang.ui.framework.core.ensureIdeInForeground
import org.elixir_lang.ui.framework.core.openProjectAt
import org.elixir_lang.ui.framework.core.waitUntilReady
import org.elixir_lang.ui.sdk_settings.Homes
import org.elixir_lang.ui.sdk_settings.Rows
import org.elixir_lang.ui.sdk_settings.launchIdea
import org.junit.jupiter.api.Test
import java.nio.file.Path
import kotlin.io.path.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.name
import kotlin.io.path.writeText

/**
 * Running and debugging on a copy of the quoter, each reached the user's way and judged by [verdict]. Every row runs;
 * the test then fails naming each that failed.
 *
 * A copy, as the open deletes `deps` and `_build`, the rows write scripts, and the original is the build's.
 */
class QuoterSmokeTest {
    @Test
    fun `each run and debug feature answers as the user should see it`() {
        val rows = Rows()
        IdeTestContext.installHexInPrivateHome()
        launchIdea("QuoterSmokeTest") {
            val quoter = Homes.copy(Path(IdeTestContext.projectPath), NoScreen.projects.resolve("quoter"))
            WRITTEN.forEach { (path, text) -> quoter.resolve(path).apply { parent.createDirectories() }.writeText(text) }
            addSdks()
            openProjectAt(quoter.toString())
            ensureIdeInForeground()
            assignElixirSdk()
            val probes = FeatureProbes(this)
            probes.depsInstalled(quoter)
            ROWS.forEach { row -> rows.check(row.name, verdict(row.answer, row.known, probes.(row.gesture)())) }
        }
        rows.assertAllHeld()
    }

    /** The deps installed through the notification's link, once its run has ended, so no row's run is taken for it. */
    private fun FeatureProbes.depsInstalled(quoter: Path) = step("Install Mix deps") {
        val install = newRun {
            // The notification names the project's root.
            driver.ideFrame { balloon("$MIX_DEPS_OUTDATED_TITLE (${quoter.name})").clickLink("Install deps") }
        }
        val installed = finished(install)
        check(installed.endsWith("exit code 0")) { "Install deps ended:\n$installed" }
        driver.ideFrame { waitUntilReady() }
    }

    private companion object {
        const val QUOTER_TEST = "test/intellij_elixir/quoter_test.exs"
        const val HELLO = "smoke/hello.exs"

        val WRITTEN = mapOf(
            HELLO to "IO.puts(\"hello\")\n",
        )

        val ROWS = listOf(
            SmokeRow("ExUnit gutter", Answer.Is("every test passed")) {
                gutterTests(QUOTER_TEST, "defmodule IntellijElixir.QuoterTest do", "Run 'Mix ExUnit")
            },
            SmokeRow("ExUnit from context", Answer.Is("every test passed")) { contextTests(QUOTER_TEST) },
            SmokeRow("script ▶", Answer.Includes("hello", "exit code 0")) { gutterScript(HELLO, "Run 'Elixir $HELLO'") },
        )
    }
}
