package org.elixir_lang.ui.smoke

import com.intellij.driver.client.Remote
import com.intellij.driver.client.service
import com.intellij.driver.sdk.VirtualFile
import com.intellij.driver.sdk.singleProject
import com.intellij.driver.sdk.ui.components.common.ideFrame
import com.intellij.driver.sdk.ui.components.common.runToolWindow
import com.intellij.driver.sdk.ui.components.common.editor
import org.elixir_lang.ui.code_intelligence.FeatureProbes
import org.elixir_lang.ui.code_intelligence.GestureNotStarted
import org.elixir_lang.ui.code_intelligence.Reading
import java.nio.file.Path
import kotlin.io.path.readLines

/**
 * A line breakpoint toggled (Ctrl+F8) on [marker]'s line in [file], then the selected configuration under Debug
 * (Shift+F9); where the session stops, as `location()` shows it. The session is stopped and the breakpoint toggled off
 * after.
 */
internal fun FeatureProbes.stoppedAt(file: String, marker: String): Reading = probe {
    started("ToggleLineBreakpoint", editor(file, marker, 0))
    try {
        val debuggers = driver.service<Debuggers>(driver.singleProject())
        val run = newRun { started("Debug", editor(file, marker, 0)) }
        // Its process ending ends the debug session.
        stoppedAfter(run) { process ->
            var position: SourcePosition? = null
            until(RUN) {
                position = debuggers.getCurrentSession()?.takeIf { it.isSuspended() }?.getCurrentPosition()
                position != null || process.isProcessTerminated()
            }
            position?.let { at ->
                val path = at.getFile().getPath()
                // A source position's line is 0-based.
                locationOf(path, Path.of(path).readLines()[at.getLine()])
            } ?: "not suspended:\n${consoleLines(run)}"
        }
    } finally {
        started("ToggleLineBreakpoint", editor(file, marker, 0))
    }
}

/**
 * The script [file] run through its ▶'s [entry], then, from the start of [from], the console's link on [link] clicked;
 * where the caret lands. [from] is another file, as the ▶ leaves the caret where the link leads.
 */
internal fun FeatureProbes.consoleLinkFollowed(file: String, entry: String, link: String, from: String): Reading = probe {
    val run = gutterRun(file, "", entry)
    val console = finished(run)
    if (link !in console) throw GestureNotStarted("the console shows no '$link':\n$console")
    editor(from, "", 0)
    val before = location()
    driver.ideFrame { runToolWindow { editor().clickOn(link) } }
    landed(before)
}

@Remote("com.intellij.xdebugger.XDebuggerManager")
internal interface Debuggers {
    fun getCurrentSession(): DebugSession?
}

@Remote("com.intellij.xdebugger.XDebugSession")
internal interface DebugSession {
    fun isSuspended(): Boolean
    fun getCurrentPosition(): SourcePosition?
}

@Remote("com.intellij.xdebugger.XSourcePosition")
internal interface SourcePosition {
    fun getFile(): VirtualFile
    fun getLine(): Int
}
