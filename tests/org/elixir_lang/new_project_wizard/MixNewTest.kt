package org.elixir_lang.new_project_wizard

import com.intellij.execution.configurations.GeneralCommandLine
import com.intellij.notification.Notification
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.progress.EmptyProgressIndicator
import com.intellij.openapi.progress.ProgressIndicator
import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.progress.util.ProgressIndicatorBase
import com.intellij.openapi.ui.Messages
import com.intellij.openapi.ui.TestDialogManager
import com.intellij.openapi.util.Computable
import com.intellij.openapi.util.io.FileUtil
import com.intellij.openapi.util.text.StringUtil
import com.intellij.openapi.vfs.VfsUtil
import com.intellij.openapi.vfs.VirtualFileManager
import com.intellij.openapi.vfs.newvfs.BulkFileListener
import com.intellij.openapi.vfs.newvfs.events.VFileEvent
import com.intellij.testFramework.PlatformTestUtil
import org.elixir_lang.Elixir
import org.elixir_lang.expander.LegSdk
import org.elixir_lang.junit.HeavyTestCase
import org.elixir_lang.junit.notifiedOn
import org.elixir_lang.junit.onPooledThread
import org.elixir_lang.new_project_wizard.MixNew.Outcome.Cancelled
import org.elixir_lang.new_project_wizard.MixNew.Outcome.Failed
import org.elixir_lang.new_project_wizard.MixNew.Outcome.Made
import org.elixir_lang.sdk.SdkFixtures
import org.elixir_lang.sdk.condition.ElixirSdkHomeGone
import org.elixir_lang.tool_manager.textOf
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.Callable
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

class MixNewTest : HeavyTestCase() {
    private val dialogs = mutableListOf<String>()
    private lateinit var applicationNotices: List<Notification>
    private lateinit var projectNotices: List<Notification>
    private lateinit var location: Path

    override fun setUp() {
        super.setUp()
        TestDialogManager.setTestDialog({ dialogs += shown(it); Messages.OK }, testRootDisposable)
        applicationNotices = notifiedOn(ApplicationManager.getApplication().messageBus, testRootDisposable) { it }
        projectNotices = notifiedOn(project.messageBus, testRootDisposable) { it }
        location = FileUtil.createTempDirectory("mixNew", null).toPath().resolve("extra")
    }

    fun testAFailureIsSaidOnceWithMixsMessageInANotificationWithAProjectOpen() {
        MixNew.say(Failed(CRASH))

        assertEquals(listOf("mix new failed" to CRASH), applicationNotices.map { it.title to shown(it.content) })
        assertEmpty(dialogs)
    }

    fun testAFailureIsSaidOnceWithMixsMessageInADialogWithNoProjectOpen() {
        PlatformTestUtil.forceCloseProjectWithoutSaving(project)

        MixNew.say(Failed(CRASH))

        assertEquals(listOf(CRASH), dialogs)
        assertEmpty(applicationNotices)
    }

    fun testARefusedSdkIsSaidOnceInANotificationWithAProjectOpen() {
        MixNew.sayRefused(project, REFUSAL)

        assertEquals(listOf("Can't run 'mix new': Elixir SDK '<Gone>': its home doesn't exist."), projectNotices.map(::textOf))
        assertEmpty(applicationNotices)
        assertEmpty(dialogs)
    }

    fun testARefusedSdkIsSaidOnceInADialogWithNoProjectOpen() {
        PlatformTestUtil.forceCloseProjectWithoutSaving(project)

        MixNew.sayRefused(null, REFUSAL)

        assertEquals(listOf("Elixir SDK '<Gone>': its home doesn't exist."), dialogs)
        assertEmpty(applicationNotices)
    }

    fun testAFailureWithNoErrorOutputGivesTheOtherOutput() = assertEquals(Failed("said on stdout"), run(standIn("stdout")))

    fun testAFailureThatPrintsNothingGivesTheExitCode() = assertEquals(Failed("mix new exited with code 3."), run(standIn("silent")))

    fun testATimeoutIsAFailure() =
        assertEquals(Failed("mix new didn't finish in 2 seconds."), run(standIn("sleep"), timeout = 2.seconds))

    fun testAProcessThatCantStartIsAFailure() {
        val outcome = run(GeneralCommandLine("/no/such/mix"))

        assertTrue("$outcome", outcome is Failed && "/no/such/mix" in FileUtil.toSystemIndependentName(outcome.reason))
    }

    fun testAFolderThatCantBeMadeIsAFailure() {
        Files.writeString(location, "a file in the way")

        val outcome = run(standIn("made"))

        assertTrue("$outcome", outcome is Failed && location.toString() in outcome.reason)
    }

    fun testCancelStopsTheProcess() {
        val pidFile = location.resolveSibling("pid")
        val sdk = LegSdk.heldUntil(module, testRootDisposable)
        val elixir = Elixir.commandLine(mapOf("PID_FILE" to pidFile.toString()), pidFile.parent.toString(), sdk, project = project).apply {
            addParameters("-e", "File.write(System.get_env(~s(PID_FILE)), System.pid()); Process.sleep(60_000)")
        }
        val indicator = EmptyProgressIndicator()
        val outcome = ApplicationManager.getApplication()
            .executeOnPooledThread(Callable { MixNew.run(location, elixir, indicator, timeout = 60.seconds) })
        SdkFixtures.waitUntil("Elixir started", 30_000) { Files.exists(pidFile) && Files.size(pidFile) > 0 }
        val beam = ProcessHandle.of(Files.readString(pidFile).trim().toLong()).orElseThrow()
        val processes = listOf(beam) + beam.descendants().toList()

        indicator.cancel()

        SdkFixtures.waitUntil("a process is left 10 seconds after Cancel", 10_000) { processes.none { it.isAlive } }
        assertEquals(Cancelled, PlatformTestUtil.waitForFuture(outcome, 10_000))
    }

    fun testACancelWhileTheNewFilesAreReadIsCancelled() {
        // A new file is an event only in a folder whose children are loaded.
        VfsUtil.findFile(location.parent, true)!!.children
        val indicator = ProgressIndicatorBase()
        ApplicationManager.getApplication().messageBus.connect(testRootDisposable).subscribe(
            VirtualFileManager.VFS_CHANGES,
            object : BulkFileListener {
                override fun after(events: List<VFileEvent>) {
                    if (events.any { FileUtil.isAncestor(location.toString(), it.path, false) }) indicator.cancel()
                }
            },
        )

        val outcome = onPooledThread {
            ProgressManager.getInstance().runProcess(Computable { MixNew.run(location, standIn("made"), indicator) }, indicator)
        }

        assertTrue("nothing was read", indicator.isCanceled)
        assertEquals(Cancelled, outcome)
    }

    fun testCancelSaysNothing() {
        val indicator = EmptyProgressIndicator()
        indicator.cancel()

        val outcome = run(standIn("fail"), indicator)
        MixNew.say(outcome)

        assertEquals(Cancelled, outcome)
        assertEmpty(applicationNotices)
        assertEmpty(dialogs)
    }

    /** A logged error fails the test. */
    fun testAUsersFailureIsNotLoggedAsAnError() {
        assertEquals(Failed(TAKEN), run(standIn("fail")))

        Files.writeString(location.resolve("mix.exs"), "")
        assertEquals(Failed("$location already has a Mix project"), run(standIn("made")))
    }

    fun testAProcessThatReadsItsInputGetsItsEnd() = assertEquals(Made, run(standIn("read"), timeout = 10.seconds))

    private fun run(
        commandLine: GeneralCommandLine,
        indicator: ProgressIndicator = EmptyProgressIndicator(),
        timeout: Duration = 30.seconds,
    ): MixNew.Outcome = onPooledThread { MixNew.run(location, commandLine, indicator, timeout) }

    /** What a user reads of [html]. */
    private fun shown(html: String): String = StringUtil.convertLineSeparators(StringUtil.removeHtmlTags(html))

    /** A JVM running a single-file program in place of `mix new`, which behaves the same on every OS. */
    private fun standIn(behaviour: String): GeneralCommandLine {
        val source = FileUtil.createTempDirectory("standIn", null, true).toPath().resolve("StandIn.java")
        Files.writeString(source, STAND_IN)

        return GeneralCommandLine(ProcessHandle.current().info().command().orElseThrow(), source.toString(), behaviour)
            .withWorkingDirectory(location)
    }

    private companion object {
        const val TAKEN = "** (Mix) Module name String is already taken, please choose another name"
        const val CRASH = "** (RuntimeError) got <name> & #PID<0.94.0>\nlib/mix/tasks/new.ex:1: (file)"
        val REFUSAL = ElixirSdkHomeGone(null, "<Gone>", null, null)

        val STAND_IN = """
            class StandIn {
                public static void main(String[] args) throws Exception {
                    switch (args[0]) {
                        case "fail" -> {
                            System.err.println("\033[31m$TAKEN\033[0m");
                            System.exit(1);
                        }
                        case "stdout" -> {
                            System.out.println("said on stdout");
                            System.exit(1);
                        }
                        case "silent" -> System.exit(3);
                        case "sleep" -> Thread.sleep(60_000);
                        case "read" -> System.in.readAllBytes();
                        case "made" -> java.nio.file.Files.createFile(java.nio.file.Path.of("mix.exs"));
                    }
                }
            }
        """.trimIndent()
    }
}
