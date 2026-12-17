package org.elixir_lang.ui.smoke

import com.intellij.driver.client.Remote
import com.intellij.driver.client.impl.RefWrapper
import com.intellij.driver.client.service
import com.intellij.driver.sdk.ProcessHandlerRef
import com.intellij.driver.sdk.singleProject
import com.intellij.driver.sdk.ui.components.elements.popupMenu
import com.intellij.driver.sdk.ui.ui
import org.elixir_lang.ui.code_intelligence.FeatureProbes
import org.elixir_lang.ui.code_intelligence.GestureNotStarted
import org.elixir_lang.ui.code_intelligence.Reading
import org.elixir_lang.ui.sdk_proof.ObjectRef
import kotlin.time.Duration.Companion.minutes

/** The ▶ on [marker]'s line in [file] clicked and its row starting [entry] taken; the test tree of the run it starts. */
internal fun FeatureProbes.gutterTests(file: String, marker: String, entry: String): Reading = probe {
    testTree(gutterRun(file, marker, entry))
}

/** RunClass (Ctrl+Shift+F10) with the caret at the start of [file]; the test tree of the run it starts. */
internal fun FeatureProbes.contextTests(file: String): Reading = probe {
    val editor = editor(file, "", 0)
    testTree(newRun { started("RunClass", editor) })
}

/** The ▶ on [file]'s first line clicked and its row starting [entry] taken; the run's console once it ends. */
internal fun FeatureProbes.gutterScript(file: String, entry: String): Reading = probe {
    finished(gutterRun(file, "", entry))
}

internal fun FeatureProbes.gutterRun(file: String, marker: String, entry: String): RunDescriptor {
    val icon = gutterIcon(file, marker)
    return newRun {
        icon.click()
        // The ▶'s menu is a Swing popup menu, not a list popup.
        val menu = driver.ui.popupMenu()
        runCatching { menu.selectContains(entry) }.getOrElse {
            throw GestureNotStarted("the ▶'s menu has no '$entry': ${runCatching { menu.itemsList() }.getOrDefault(emptyList())}")
        }
    }
}

/**
 * The run [gesture] starts: the first descriptor that wasn't there before. Not by execution id: a run that reuses a
 * finished run's tab gives the old descriptor its id before its own replaces it (`ExecutionManagerImpl.doStartRunProfile`).
 */
internal fun FeatureProbes.newRun(gesture: () -> Unit): RunDescriptor {
    val contents = driver.service<RunContents>(driver.singleProject())
    val before = contents.getAllDescriptors().map(::identity).toSet()
    gesture()
    var run: RunDescriptor? = null
    // A before-launch build runs before the run's tab opens.
    until(RUN) {
        run = contents.getAllDescriptors().firstOrNull { identity(it) !in before }
        run != null
    }
    return run ?: throw GestureNotStarted("no run started")
}

private fun identity(run: RunDescriptor): Int = (run as RefWrapper).getRef().identityHashCode()

/** [run]'s console once its process ends, then its exit code; a run still going after [RUN] is stopped. */
internal fun FeatureProbes.finished(run: RunDescriptor): String = stoppedAfter(run) { process ->
    if (!until(RUN) { process.isProcessTerminated() }) return@stoppedAfter "still running after $RUN:\n${consoleLines(run)}"
    "${consoleLines(run)}\nexit code ${process.getExitCode()}"
}

/** [run]'s console once it shows [prompt], or once it ends, or after [RUN]; the run is then stopped. */
internal fun FeatureProbes.prompted(run: RunDescriptor, prompt: String): String = stoppedAfter(run) { process ->
    until(RUN) { prompt in consoleText(run) || process.isProcessTerminated() }
    consoleLines(run)
}

/**
 * [read] of [run]'s process, which is then stopped if it is still going, however [read] ends: a run left going makes the
 * next start of its configuration ask, in a modal dialog, whether to stop it.
 */
internal fun <T> FeatureProbes.stoppedAfter(run: RunDescriptor, read: (ProcessHandlerRef) -> T): T {
    val process = run.getProcessHandler() ?: throw GestureNotStarted("the run has no process")
    try {
        return read(process)
    } finally {
        if (!process.isProcessTerminated()) {
            process.destroyProcess()
            until { process.isProcessTerminated() }
        }
    }
}

/** [run]'s console as [shownLines] gives it. */
internal fun FeatureProbes.consoleLines(run: RunDescriptor): String =
    shownLines(consoleText(run), run.getProcessHandler()?.let { driver.cast(it, CommandLined::class).getCommandLineForLog() })

/**
 * [text]'s lines, trimmed, without the empty ones, and without the working directory and environment an IEx console
 * shows first (`iex.ProcessHandler.startNotify`): it can hold secrets, and a failed row's reading is reported. A value is
 * written unquoted, so it can run over lines; what ends the environment is the [commandLine] its process handler writes
 * next.
 */
internal fun shownLines(text: String, commandLine: String?): String {
    val lines = text.lines().map(String::trim).filter(String::isNotEmpty)
    if (lines.firstOrNull()?.startsWith("cd ") != true) return lines.joinToString("\n")
    val end = lines.indexOf(commandLine?.trim())
    return if (end < 0) "an environment with no command line after it" else lines.drop(end).joinToString("\n")
}

private fun FeatureProbes.consoleText(run: RunDescriptor): String = run.getExecutionConsole()?.let(::textOf).orEmpty()

/** A run's console is the platform's text console, a terminal (IEx, a PTY), or a test console holding a text one. */
private fun FeatureProbes.textOf(console: ExecutionConsoleRef): String {
    val classes = classesOf(console)
    return when (classes.firstOrNull { it == TEXT_CONSOLE || it == TERMINAL_CONSOLE || it == TESTS_CONSOLE }) {
        TEXT_CONSOLE -> driver.cast(console, TextConsole::class).let { text ->
            // Its text is what it has flushed to its document; the rest waits for an alarm on the EDT.
            until { !text.hasDeferredOutput() }
            text.getText()
        }
        TERMINAL_CONSOLE -> {
            // A terminal shows what the process wrote after a short delay.
            Thread.sleep(FeatureProbes.SETTLE.inWholeMilliseconds)
            driver.cast(console, TerminalConsole::class).getTerminalWidget().getText()
        }
        TESTS_CONSOLE -> textOf(driver.cast(console, TestsConsole::class).getConsole())
        else -> throw IllegalStateException("a ${classes.first()} console")
    }
}

/**
 * `every test passed` when the run ended with exit code 0 and at least one test, none failed, or else
 * `K of N failed: <names>` and the exit code; read from the test tree once the run ends. A run that ends before all its
 * tests have started shows only the ones that did.
 */
private fun FeatureProbes.testTree(run: RunDescriptor): String = stoppedAfter(run) { process ->
    val console = run.getExecutionConsole() ?: throw GestureNotStarted("the run has no console")
    val classes = classesOf(console)
    check(TEST_RUN_CONSOLE in classes) { "'${run.getDisplayName()}' shows a ${classes.first()}, not a test tree" }
    val root = driver.cast(console, TestRunConsole::class).getResultsViewer().getTestsRootNode()
    if (!until(RUN) { process.isProcessTerminated() && !root.isInProgress() }) {
        return@stoppedAfter "still running after $RUN:\n${consoleLines(run)}"
    }
    // The root comes first.
    val tests = root.getAllTests().drop(1).filter { it.isLeaf() }
    val failed = tests.filter { it.isDefect() }
    val exitCode = process.getExitCode()
    if (exitCode == 0 && tests.isNotEmpty() && failed.isEmpty()) {
        "every test passed"
    } else {
        "${failed.size} of ${tests.size} failed: ${failed.joinToString { it.getName() }}\nexit code $exitCode"
    }
}

/** [console]'s class and its superclasses, most specific first, each looked up only when it is reached. */
private fun FeatureProbes.classesOf(console: ExecutionConsoleRef): Sequence<String> =
    generateSequence(driver.cast(console, ObjectRef::class).getClass()) { it.getSuperclass() }.map { it.getName() }

/** How long a run gets: a first run compiles the quoter, and `mix release` copies ERTS. */
internal val RUN = 5.minutes

private const val TEXT_CONSOLE = "com.intellij.execution.impl.ConsoleViewImpl"
private const val TERMINAL_CONSOLE = "com.intellij.terminal.TerminalExecutionConsole"
private const val TESTS_CONSOLE = "com.intellij.execution.testframework.ui.BaseTestsOutputConsoleView"
private const val TEST_RUN_CONSOLE = "com.intellij.execution.testframework.sm.runner.ui.SMTRunnerConsoleView"

@Remote("com.intellij.execution.ui.RunContentManager")
internal interface RunContents {
    fun getAllDescriptors(): List<RunDescriptor>
}

@Remote("com.intellij.execution.ui.RunContentDescriptor")
internal interface RunDescriptor {
    fun getDisplayName(): String
    fun getProcessHandler(): ProcessHandlerRef?
    fun getExecutionConsole(): ExecutionConsoleRef?
}

@Remote("com.intellij.execution.process.BaseProcessHandler")
internal interface CommandLined {
    fun getCommandLineForLog(): String?
}

@Remote("com.intellij.execution.ui.ExecutionConsole")
internal interface ExecutionConsoleRef

@Remote("com.intellij.execution.impl.ConsoleViewImpl")
internal interface TextConsole {
    fun getText(): String
    fun hasDeferredOutput(): Boolean
}

@Remote("com.intellij.terminal.TerminalExecutionConsole")
internal interface TerminalConsole {
    fun getTerminalWidget(): TerminalWidget
}

@Remote("com.intellij.terminal.JBTerminalWidget")
internal interface TerminalWidget {
    fun getText(): String
}

@Remote("com.intellij.execution.testframework.ui.BaseTestsOutputConsoleView")
internal interface TestsConsole {
    fun getConsole(): ExecutionConsoleRef
}

@Remote("com.intellij.execution.testframework.sm.runner.ui.SMTRunnerConsoleView")
internal interface TestRunConsole {
    fun getResultsViewer(): TestResults
}

@Remote("com.intellij.execution.testframework.sm.runner.ui.SMTestRunnerResultsForm")
internal interface TestResults {
    fun getTestsRootNode(): TestNode
}

@Remote("com.intellij.execution.testframework.sm.runner.SMTestProxy")
internal interface TestNode {
    fun getName(): String
    fun isLeaf(): Boolean
    fun isDefect(): Boolean
    fun isInProgress(): Boolean
    fun getAllTests(): List<TestNode>
}
