package org.elixir_lang.model.psi

import com.intellij.find.usages.api.PsiUsage
import com.intellij.lang.injection.InjectedLanguageManager
import com.intellij.model.Pointer
import com.intellij.openapi.util.TextRange
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.usages.impl.rules.UsageType

/**
 * A [PsiUsage] backed by a file + range, optionally carrying a [UsageType] so it is grouped under a
 * dedicated heading (e.g. "Implementation") in the usage view. Port of Markdown's `MarkdownPsiUsage`.
 *
 * [usageTextByName] is set when renaming must write something other than the target's new name
 * verbatim into [range] - e.g. a multi-alias group member `Renamee` in `alias Grouped.{Renamee,
 * Sibling}` must be rewritten with the new name RELATIVE to the group qualifier, and a bare
 * aliased reference `Renamee.hello()` with only the new name's last segment. It must be a
 * stateless string transformation (the platform may run it on the UI thread during in-place
 * rename). `null` means the new name is written as-is.
 *
 * [keptByRename] marks a usage a rename of its target leaves as written, such as a `__MODULE__` naming the module.
 */
@Suppress("UnstableApiUsage")
class ElixirPsiUsage(
    override val file: PsiFile,
    override val range: TextRange,
    override val declaration: Boolean,
    override val usageType: UsageType? = null,
    val usageTextByName: ((String) -> String)? = null,
    val keptByRename: Boolean = false
) : PsiUsage {
    override fun createPointer(): Pointer<out ElixirPsiUsage> {
        val declaration = this.declaration // capture for the restore lambda
        val usageType = this.usageType
        val usageTextByName = this.usageTextByName
        val keptByRename = this.keptByRename
        return Pointer.fileRangePointer(file, range) { restoredFile, restoredRange ->
            ElixirPsiUsage(restoredFile, restoredRange, declaration, usageType, usageTextByName, keptByRename)
        }
    }

    companion object {
        fun create(
            element: PsiElement,
            rangeInElement: TextRange,
            declaration: Boolean = false,
            usageType: UsageType? = null,
            usageTextByName: ((String) -> String)? = null,
            keptByRename: Boolean = false
        ): ElixirPsiUsage {
            val (file, range) =
                if (element is PsiFile) {
                    element to rangeInElement
                } else {
                    element.containingFile to rangeInElement.shiftRight(element.textRange.startOffset)
                }
            // A host can carry two injected languages, and a pointer into one fragment can restore into the other.
            val (hostFile, hostRange) = onHost(file, range)

            return ElixirPsiUsage(
                hostFile,
                hostRange,
                declaration,
                usageType,
                usageTextByName,
                keptByRename
            )
        }
    }
}

/** [range] of [file] in the file that hosts it, which is [file] itself where [file] is no injected fragment. */
internal fun onHost(file: PsiFile, range: TextRange): Pair<PsiFile, TextRange> {
    val manager = InjectedLanguageManager.getInstance(file.project)

    return manager.getTopLevelFile(file) to manager.injectedToHost(file, range)
}
