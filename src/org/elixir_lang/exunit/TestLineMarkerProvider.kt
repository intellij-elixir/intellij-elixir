package org.elixir_lang.exunit

import com.intellij.execution.TestStateStorage
import com.intellij.execution.lineMarker.RunLineMarkerContributor
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.util.system.OS
import org.elixir_lang.declaration.ExUnitPart
import org.elixir_lang.expander.interpreter.Filename
import org.elixir_lang.sdk.wsl.wslCompat

/**
 * Provides the gutter "run" icons for tests.
 */
internal class ExUnitLineMarkerProvider : RunLineMarkerContributor() {
    override fun getInfo(element: PsiElement): Info? {
        val (_, part) = runPart(element) ?: return null
        val fileUrl by lazy(LazyThreadSafetyMode.NONE) { fileUrlAsExUnitSeesIt(element.containingFile) }
        val storage = TestStateStorage.getInstance(element.project)
        // ExUnit never emits describe-level TC events with a locationHint, so TestStateStorage has no entry for a
        // describe or a module.
        val state = when (part) {
            is ExUnitPart.Test -> storage?.getState("$fileUrl:${part.line}")
            is ExUnitPart.Group -> storage?.let { aggregateTestStates(it, fileUrl, part.lines) }
            ExUnitPart.None -> return null
        }

        return withExecutorActions(getTestStateIcon(state, part is ExUnitPart.Group))
    }

    private fun fileUrlAsExUnitSeesIt(containingFile: PsiFile): String {
        val path = Filename.lowercaseDrive(containingFile.virtualFile.path, OS.CURRENT)

        // On WSL, ExUnit reports the POSIX path, but IDEA references the file by the UNC path. We convert it to posix if
        // it is UNC, otherwise return unchanged.
        return "file://" + if (OS.CURRENT == OS.Windows) wslCompat.maybeParseWindowsUncPath(path) else path
    }

    /** The first failure among the states of the tests at [lines] of [fileUrl], else the first pass, else `null`. */
    private fun aggregateTestStates(
        storage: TestStateStorage,
        fileUrl: String,
        lines: Set<Int>,
    ): TestStateStorage.Record? {
        var goodState: TestStateStorage.Record? = null

        for (state in lines.asSequence().mapNotNull { storage.getState("$fileUrl:$it") }) {
            when (state.magnitude) {
                6, 8 -> return state                            // FAILED/ERROR -> red icon, stop scanning
                1 -> if (goodState == null) goodState = state   // PASSED/COMPLETE -> remember first, keep looking
            }
        }

        return goodState
    }
}
