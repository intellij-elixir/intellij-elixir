package org.elixir_lang.ui.documentation

import com.intellij.driver.sdk.openFile
import com.intellij.driver.sdk.step
import com.intellij.driver.sdk.ui.components.common.codeEditor
import com.intellij.driver.sdk.ui.components.common.ideFrame
import com.intellij.driver.sdk.waitFor
import com.intellij.driver.sdk.waitForIndicators
import com.intellij.ide.starter.driver.engine.runIdeWithDriver
import com.intellij.ide.starter.project.LocalProjectInfo
import org.elixir_lang.ui.framework.core.INDEXING_TIMEOUT
import org.elixir_lang.ui.framework.core.IdeTestContext
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.writeText
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/** Auto-wrap on typing keeps a list item's continuation line in an indented documentation heredoc. No SDK. */
class DocumentationAutoWrapTest {
    @Test
    fun `auto-wrap keeps a documentation line at the closing indent`(@TempDir project: Path) {
        project.resolve("lib").createDirectories()
        project.resolve("lib/a.ex").writeText("defmodule A do\n  @moduledoc \"\"\"\n  * item\n$LINE\n  \"\"\"\nend\n")
        wrapOnTyping(project)

        IdeTestContext.setupTestContext("DocumentationAutoWrap", project = LocalProjectInfo(project))
            .runIdeWithDriver(runTimeout = 10.minutes)
            .useDriverAndCloseIde {
                waitForIndicators(INDEXING_TIMEOUT)
                openFile("lib/a.ex")
                step("Type past the right margin") {
                    ideFrame {
                        codeEditor {
                            click()
                            moveCaretToOffset(text.indexOf(LINE) + LINE.length)
                            keyboard { typeText(" dddd") }
                            // The keys reach the editor after `typeText` returns.
                            waitFor("the wrapped line", 10.seconds, errorMessage = { "the editor holds: $text" }) {
                                "\n    cc dddd" in text
                            }
                        }
                    }
                }
            }
    }

    private fun wrapOnTyping(project: Path) {
        val codeStyles = project.resolve(".idea/codeStyles").createDirectories()
        codeStyles.resolve("codeStyleConfig.xml").writeText(
            """
            <component name="ProjectCodeStyleConfiguration">
              <state>
                <option name="USE_PER_PROJECT_SETTINGS" value="true" />
              </state>
            </component>
            """.trimIndent()
        )
        codeStyles.resolve("Project.xml").writeText(
            """
            <component name="ProjectCodeStyleConfiguration">
              <code_scheme name="Project" version="173">
                <option name="RIGHT_MARGIN" value="${LINE.length + 1}" />
                <option name="WRAP_WHEN_TYPING_REACHES_RIGHT_MARGIN" value="true" />
              </code_scheme>
            </component>
            """.trimIndent()
        )
    }

    private companion object {
        const val LINE = "    aaaa bbbb cc"
    }
}
