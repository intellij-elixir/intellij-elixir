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
import org.elixir_lang.ui.framework.core.projectPath
import org.elixir_lang.ui.framework.core.waitUntilReady
import org.elixir_lang.ui.sdk_settings.Homes
import org.elixir_lang.ui.sdk_settings.Rows
import org.elixir_lang.ui.sdk_settings.launchIdea
import org.junit.jupiter.api.Test
import java.nio.file.Path
import kotlin.io.path.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.name
import kotlin.io.path.readLines
import kotlin.io.path.writeText

/**
 * Running and debugging on a copy of the quoter, each reached the user's way and judged by [verdict]. Every row runs;
 * the test then fails naming each that failed.
 *
 * A copy, as the open deletes `deps` and `_build`, the rows write a release and scripts, and the original is the build's.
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
        const val QUOTER = "lib/intellij_elixir/quoter.ex"
        const val QUOTER_TEST = "test/intellij_elixir/quoter_test.exs"
        const val SPEC = "test/smoke_spec.exs"
        const val HELLO = "smoke/hello.exs"
        const val RAISE = "smoke/raise.exs"
        const val RELEASE = "_build/dev/rel/quoter/bin/quoter"

        /** The version a release of the copy prints: its `mix.exs`'s, as the build picks which quoter is copied. */
        val VERSION = Path(IdeTestContext.projectPath).resolve("mix.exs").readLines()
            .firstNotNullOf { Regex("""^\s*version: "([^"]+)"""").find(it)?.groupValues?.get(1) }

        val WRITTEN = mapOf(
            HELLO to "IO.puts(\"hello\")\n",
            RAISE to "raise \"smoke\"\n",
            SPEC to "# The ESpec producer's file; neither subject has ESpec.\n",
        )

        val ROWS = listOf(
            SmokeRow("ExUnit gutter", Answer.Is("every test passed")) {
                gutterTests(QUOTER_TEST, "defmodule IntellijElixir.QuoterTest do", "Run 'Mix ExUnit")
            },
            SmokeRow("ExUnit from context", Answer.Is("every test passed")) { contextTests(QUOTER_TEST) },
            // Debugs the configuration the row before selected, whose tests reach the breakpoint.
            SmokeRow("debug at a breakpoint", Answer.Is("$QUOTER: answering_raises(fn -> Code.string_to_quoted(code, opts) end)")) {
                stoppedAt(QUOTER, "answering_raises(fn -> Code.string_to_quoted(code, opts) end)")
            },
            SmokeRow("ESpec from context", Answer.Is("Elixir Mix ESpec: Mix ESpec $SPEC")) { contextConfiguration(SPEC) },
            SmokeRow("script ▶", Answer.Includes("hello", "exit code 0")) { gutterScript(HELLO, "Run 'Elixir $HELLO'") },
            SmokeRow("Elixir type", Answer.Includes("hello", "exit code 0")) {
                configuredRun("Elixir", mapOf("elixir arguments:" to HELLO))
            },
            SmokeRow("IEx type", Answer.Includes("iex(1)>")) {
                configuredPrompt("Elixir IEx", "iex(1)>")
            },
            SmokeRow("IEx Mix type", Answer.Includes("iex(1)>")) { configuredPrompt("Elixir IEx Mix", "iex(1)>") },
            SmokeRow("Mix type", Answer.Includes("exit code 0")) {
                configuredRun("Elixir Mix", mapOf("mix arguments:" to "release --overwrite"))
            },
            SmokeRow("Distillery type", Answer.Includes("quoter $VERSION", "exit code 0")) {
                configuredRun(
                    "Elixir Distillery Release CLI",
                    mapOf("Release CLI path:" to driver.projectPath(RELEASE).toString(), "Release CLI arguments:" to "version"),
                )
            },
            SmokeRow("console link", Answer.Is("$RAISE: raise \"smoke\"")) { consoleLinkFollowed(RAISE, "Run 'Elixir $RAISE'", "$RAISE:1", HELLO) },
            SmokeRow("Debugger page", Answer.Includes("Smoke.*")) { moduleFilters("Smoke.*") },
        )
    }
}
