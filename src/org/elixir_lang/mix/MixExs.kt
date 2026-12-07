package org.elixir_lang.mix

import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFileSystemItem

/** Where a file's Mix project is. */
object MixExs {
    /**
     * The `mix.exs` in [item]'s folder, or else in the nearest folder above it, or `null` if there is none. [item] is
     * its own folder when it is one. In an umbrella, a child application's file gives the child's `mix.exs`.
     */
    fun nearest(item: VirtualFile): VirtualFile? =
        generateSequence(if (item.isDirectory) item else item.parent) { it.parent }
            .firstNotNullOfOrNull { it.findChild(Project.MIX_EXS) }

    /** The folder of [mixExs], or [fallback] when there is none. */
    fun folder(mixExs: VirtualFile?, fallback: String?): String? = mixExs?.parent?.path ?: fallback

    /** The folder of the `mix.exs` nearest [element]'s file, or [fallback] when there is none. */
    fun folder(element: PsiElement, fallback: String?): String? =
        folder((element as? PsiFileSystemItem ?: element.containingFile).virtualFile?.let(::nearest), fallback)
}
