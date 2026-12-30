package org.elixir_lang.credo.inspection_tool

import com.intellij.execution.process.ProcessOutput
import com.intellij.notification.Notification
import com.intellij.openapi.roots.ModuleRootManager
import com.intellij.openapi.util.text.StringUtil
import com.intellij.testFramework.VfsTestUtil
import org.elixir_lang.expander.LegSdk
import org.elixir_lang.junit.capturedNotifications
import org.elixir_lang.junit.logs.expectWarnings
import org.elixir_lang.new_project_wizard.cancelsMix
import org.elixir_lang.sdk.condition.InspectionTestCase
import org.elixir_lang.sdk.condition.on
import java.nio.file.Files

/** What a `mix credo` that failed says of itself: one line, in a notice and beside the results. A cancelled one says nothing. */
class GlobalFailureTest : InspectionTestCase() {
    fun testADependencyThatDoesNotCompileIsSaidByItsError() = assertEquals(
        "** (CompileError) lib/b_e.ex: cannot compile module B.E (errors have been logged)",
        failureLine(DEPENDENCY_STDOUT, DEPENDENCY_STDERR),
    )

    fun testAProjectWithNoCredoIsSaidAfterItsWarnings() = assertEquals(
        "** (Mix) The task \"credo\" could not be found",
        failureLine(NO_CREDO_STDOUT, NO_CREDO_STDERR),
    )

    fun testAChangedCompileTimeValueIsSaidByItsErrorNotItsAdvice() = assertEquals(
        "** (Mix) the application :c has a different value set for key :k during runtime compared to compile time. " +
            "Since this application environment entry was marked as compile time, " +
            "this difference can lead to different behavior than expected:",
        failureLine("", COMPILE_ENV_STDERR),
    )

    fun testAFailureThatIsNoExceptionIsSaidByItsFirstLine() =
        assertEquals("first", failureLine("other", "\nfirst\nsecond"))

    fun testAFailureThatPrintsNothingGivesTheFallback() = assertEquals("fallback", failureLine("", "\n"))

    fun testTheNoticeShowsAnExceptionsTagsAsText() {
        val module = app("raising")
        val root = ModuleRootManager.getInstance(module).contentRoots.single()
        VfsTestUtil.createFile(root, "lib/raising.ex", "raise \"got <name> & </name>\"\n")
        LegSdk.heldUntil(module, testRootDisposable)

        lateinit var notices: List<Notification>
        // What Credo printed and what is shown are both logged.
        expectWarnings(Global::class.java, Regex("^Credo ")) {
            notices = capturedNotifications(project) { inspect(Global::class) }
        }

        val notice = notices.single { it.title == "Credo inspection failed in 1 working directory" }
        val shown = StringUtil.removeHtmlTags(notice.content).trimEnd()
        assertTrue(shown, shown.endsWith("- ${root.path}: ** (RuntimeError) got <name> & </name>"))
    }

    fun testCancelStopsCredoAndTheInspectionAndSaysNothing() {
        val modules = listOf(app("alpha"), app("beta"))
        val roots = modules.map { ModuleRootManager.getInstance(it).contentRoots.single() }
        for ((module, root) in modules.zip(roots)) {
            VfsTestUtil.createFile(root, "lib/${module.name}.ex", "Process.sleep(15_000)\nFile.write!(\"finished\", \"\")\n")
        }
        on(modules.last(), LegSdk.heldUntil(modules.first(), testRootDisposable))
        val ended = cancelsMix("mix credo", testRootDisposable)

        val notices = capturedNotifications(project) { inspectCancelled(Global::class) }.filter { "Credo" in it.title }

        assertEquals("runs ${ended()}", 1, ended().size)
        assertEmpty("runs that weren't stopped", roots.filter { Files.exists(it.toNioPath().resolve("finished")) })
        assertEmpty(notices.map { it.content })
    }

    private fun failureLine(stdout: String, stderr: String): String =
        ProcessOutput(stdout, stderr, 1, false, false).failureLine("fallback")

    /** Each as Mix 1.20.4 wrote it for `mix credo --format flycheck --mute-exit-status`. */
    private companion object {
        val DEPENDENCY_STDOUT = """
            ==> b
            Compiling 2 files (.ex)
        """.trimIndent()

        val DEPENDENCY_STDERR = """
                warning: variable "x" is unused (if the variable is not meant to be used, prefix it with an underscore)
                │
              3 │     x = 1
                │     ~
                │
                └─ lib/b.ex:3:5: B.f/0

                error: undefined function nope/0 (expected B.E to define such a function or for it to be imported, but none are available)
                │
              2 │   def g, do: nope()
                │              ^^^^
                │
                └─ lib/b_e.ex:2:14: B.E.g/0


            == Compilation error in file lib/b_e.ex ==
            ** (CompileError) lib/b_e.ex: cannot compile module B.E (errors have been logged)

            could not compile dependency :b, "mix compile" failed. Errors may have been logged above. You can recompile this dependency with "mix deps.compile b --force", update it with "mix deps.update b" or clean it with "mix deps.clean b"
        """.trimIndent()

        val NO_CREDO_STDOUT = """
            Compiling 1 file (.ex)
            Generated w app
        """.trimIndent()

        val NO_CREDO_STDERR = """
                warning: variable "x" is unused (if the variable is not meant to be used, prefix it with an underscore)
                │
              3 │     x = 1
                │     ~
                │
                └─ lib/w.ex:3:5: W.f/0

            ** (Mix) The task "credo" could not be found
        """.trimIndent()

        val COMPILE_ENV_STDERR = """
            ** (Mix) the application :c has a different value set for key :k during runtime compared to compile time. Since this application environment entry was marked as compile time, this difference can lead to different behavior than expected:

              * Compile time value was set to: 1
              * Runtime value was set to: 2

            To fix this error, you might:

              * Make the runtime value match the compile time one

              * Recompile your project. If the misconfigured application is a dependency, you may need to run "mix deps.clean c --build"

              * Alternatively, you can disable this check. If you are using releases, you can set :validate_compile_env to false in your release configuration. If you are using Mix to start your system, you can pass the --no-validate-compile-env flag
        """.trimIndent()
    }
}
