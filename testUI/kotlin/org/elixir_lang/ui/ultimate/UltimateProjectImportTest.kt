package org.elixir_lang.ui.ultimate

import com.intellij.driver.sdk.step
import com.intellij.driver.sdk.ui.components.common.ideFrame
import com.intellij.driver.sdk.ui.components.common.runToolWindow
import com.intellij.driver.sdk.ui.components.common.toolwindows.projectView
import com.intellij.driver.sdk.ui.components.elements.balloon
import com.intellij.driver.sdk.ui.components.elements.popupMenu
import com.intellij.ide.starter.driver.engine.runIdeWithDriver
import org.elixir_lang.notification.setup_sdk.Notifier.MIX_DEPS_OUTDATED_TITLE
import org.elixir_lang.ui.code_intelligence.addSdks
import org.elixir_lang.ui.framework.core.*
import org.elixir_lang.ui.sdk_proof.ExpectedSdk
import org.elixir_lang.ui.sdk_proof.proveSdk
import org.elixir_lang.ui.sdk_settings.Homes
import org.elixir_lang.ui.sdk_settings.Rows
import org.elixir_lang.ui.sdk_settings.buildElixirHome
import org.elixir_lang.ui.sdk_settings.buildErlangHome
import org.elixir_lang.ui.sdk_settings.checkOneSdkAt
import org.elixir_lang.ui.sdk_settings.stored
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.io.path.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.name
import kotlin.time.Duration.Companion.minutes

/**
 * Integration test for Elixir project import in IntelliJ IDEA, in free mode:
 * 1. SDK configuration (Erlang and Elixir)
 * 2. Project import
 * 3. Mix deps installation
 * 4. Running tests via the IDE
 */
class UltimateProjectImportTest {
    @Test
    fun `import Elixir project and install its deps`() {
        val rows = Rows()
        step("Run test: import Elixir project and install its deps") {
            val ctx = IdeTestContext.setupTestContext("UltimateProjectImportTest")
            IdeTestContext.installHexInPrivateHome()
            // A copy, as `openProjectAt` deletes `deps` and `_build`, and the unit tests' quoter is built in the original.
            val projects = NoScreen.privateHome.resolve("projects").createDirectories()
            val project = Homes.copy(Path(IdeTestContext.projectPath), projects.resolve("quoter"))
            // The notification names the project's root.
            val depsOutdated = "$MIX_DEPS_OUTDATED_TITLE (${project.name})"

            ctx.runIdeWithDriver().useDriverAndCloseIde {
                    addSdks()
                    openProjectAt(project.toString())
                    ensureIdeInForeground()
                    assignElixirSdk()
                    step("Install Mix deps") {
                        ideFrame {
                            val notificationBalloon = balloon(depsOutdated)
                            // Notification actions appear as ActionLink components in the balloon
                            val installButton = notificationBalloon.x { byVisibleText("Install deps") }
                            installButton.click()
                            waitUntilReady()
                        }
                    }

                    step("Run ExUnit tests") {
                        ideFrame {
                            projectView {
                                projectViewTree.rightClickPath(project.name, "test", fullMatch = false)
                            }
                            popupMenu().selectContains("Run 'Mix ExUnit")

                            // Wait for test runner to open and tests to execute
                            waitUntilReady()

                            runToolWindow {
                                waitContainsText("tests passed", null, true, 5.minutes)
                            }
                        }
                    }
                    step("Verify deps watcher isn't showing anymore") {
                        ideFrame {
                            waitUntilReady()
                            val notificationBalloon = balloon(depsOutdated)
                            assertTrue(notificationBalloon.notPresent())
                        }
                    }
                    step("Verify the saved SDKs work in an editor") {
                        val row = "the imported project"
                        val elixir = checkOneSdkAt(rows, row, buildElixirHome)
                        val erlang = checkNotNull(stored(elixir).pairedErlang) { "'$elixir' has no Erlang SDK" }
                        proveSdk(rows, row, "quoter", "", ExpectedSdk(elixir, buildElixirHome), ExpectedSdk(erlang, buildErlangHome))
                    }
                }
        }
        rows.assertAllHeld()
    }
}
