package org.elixir_lang.exunit

import com.intellij.execution.TestStateStorage
import com.intellij.execution.lineMarker.RunLineMarkerContributor
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.impl.source.tree.LeafPsiElement
import com.intellij.util.system.OS
import org.elixir_lang.declaration.ExUnitPart
import org.elixir_lang.declaration.Feature
import org.elixir_lang.declaration.canHaveRunMarker
import org.elixir_lang.declaration.isWrittenNameFirst
import org.elixir_lang.declaration.sourceFor
import org.elixir_lang.mix.Test
import org.elixir_lang.psi.call.Call
import org.elixir_lang.sdk.wsl.wslCompat

/**
 * Provides the gutter "run" icons for tests.
 */
internal class ExUnitLineMarkerProvider : RunLineMarkerContributor() {
    override fun getInfo(element: PsiElement): Info? {

        // The platform calls getInfo for every element (leaf and composite) and recommends returning null as fast
        // as possible, marking leaf elements only.
        if (element !is LeafPsiElement) {
            return null
        }

        val parent = element.parent?.parent

        if (parent !is Call) {
            return null
        }

        if (parent.functionNameElement() != element.parent || !canHaveRunMarker(parent)) {
            return null
        }

        val containingFile = element.containingFile ?: return null

        if (!Test.isUnderTestSources(containingFile)) {
            return null
        }

        val part = sourceFor(Feature.EX_UNIT_TESTS).exUnitPart(parent)

        // A qualified module definition, such as `Module.create`, gets no marker.
        if (part is ExUnitPart.TestModule && !isWrittenNameFirst(parent)) {
            return null
        }

        val fileUrl by lazy(LazyThreadSafetyMode.NONE) { fileUrlAsExUnitSeesIt(containingFile) }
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

    private fun fileUrlAsExUnitSeesIt(containingFile: PsiFile): String =
            "file://" + if (OS.CURRENT == OS.Windows) {
                // In Elixir, the drive letter is lowercase for some reason.
                val fixedDriveLetter = containingFile.virtualFile.path.replaceFirstChar { it.lowercase() }
                // On WSL, ExUnit reports the POSIX path, but IDEA references the file by the UNC path. We convert it to posix if
                // it is UNC, otherwise return unchanged.
                wslCompat.maybeParseWindowsUncPath(fixedDriveLetter)
            } else {
                containingFile.virtualFile.path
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
