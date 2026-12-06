package org.elixir_lang.run.script

import com.intellij.icons.AllIcons
import com.intellij.execution.lineMarker.ExecutorAction
import com.intellij.execution.lineMarker.RunLineMarkerContributor
import com.intellij.openapi.actionSystem.Separator
import com.intellij.psi.PsiElement

/**
 * The ▶ on a script's first line, with Run, Debug and "Modify Run Configuration..." for each of its [entries].
 *
 * Each entry's items are the platform's, ordered, so the platform runs the configuration the producer of that entry
 * makes or finds, and labels the item with its name. The first entry's order is the platform's default.
 */
internal class ScriptLineMarkerContributor : RunLineMarkerContributor() {
    override fun getInfo(element: PsiElement): Info? {
        if (element.firstChild != null || element.textRange.startOffset != 0) return null

        val count = element.containingFile?.let(::entries)?.size?.takeIf { it > 0 } ?: return null
        val actions = buildList {
            addAll(ExecutorAction.getActionList(Int.MAX_VALUE))

            for (order in 1 until count) {
                add(Separator.create())
                addAll(ExecutorAction.getActionList(order))
            }
        }

        return Info(AllIcons.RunConfigurations.TestState.Run, actions.toTypedArray())
    }
}
