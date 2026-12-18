package org.elixir_lang.mix

import com.intellij.openapi.roots.ProjectRootManager
import com.intellij.openapi.vfs.VfsUtilCore
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFileSystemItem
import org.elixir_lang.mix.project.found.Umbrellas

/** Where a file's Mix project is. */
object MixExs {
    /**
     * The `mix.exs` in [item]'s folder, or else in the nearest folder above it, or `null` if there is none. [item] is
     * its own folder when it is one. In an umbrella, a child application's file gives the child's `mix.exs`.
     */
    fun nearest(item: VirtualFile): VirtualFile? =
        generateSequence(if (item.isDirectory) item else item.parent) { it.parent }
            .firstNotNullOfOrNull { it.findChild(Project.MIX_EXS) }

    /**
     * The `mix.exs` of the project that compiles [file]: the innermost above it, as Mix compiles each umbrella app in its
     * own; for a dependency's file, that of the project Mix builds it in ([builtFolder]).
     */
    fun compiling(file: VirtualFile, dependency: () -> Umbrellas.Dependency?): VirtualFile? {
        val mixExs = nearest(file) ?: return null
        val held = dependency() ?: return mixExs

        return builtFolder(file, held).findChild(Project.MIX_EXS)
    }

    /**
     * The folder of the project Mix builds [file], held by [dependency], in: the nearest above [file] with a `mix.exs`
     * ([nearest]) inside the dependency's folder, as a git dep's `subdir:` or `sparse:` and an umbrella dependency's app
     * give, else the checkout.
     */
    fun builtFolder(file: VirtualFile, dependency: Umbrellas.Dependency): VirtualFile =
        nearest(file)?.takeIf { VfsUtilCore.isAncestor(dependency.folder, it, true) }?.parent
            ?: dependency.folder

    /**
     * The folders whose projects' deps may hold [file] ([Umbrellas.dependencyOf]): each content root, and each folder
     * above [file] with a `mix.exs`.
     */
    fun dependencyFolders(project: com.intellij.openapi.project.Project, file: VirtualFile): List<VirtualFile> =
        (ProjectRootManager.getInstance(project).contentRoots.asSequence() + above(file).map(VirtualFile::getParent))
            .distinct()
            .toList()

    /** Each `mix.exs` in the directories above [file], innermost first. */
    fun above(file: VirtualFile): Sequence<VirtualFile> =
        generateSequence(file.parent) { it.parent }.mapNotNull { it.findChild(Project.MIX_EXS) }

    /** The folder of [mixExs], or [fallback] when there is none. */
    fun folder(mixExs: VirtualFile?, fallback: String?): String? = mixExs?.parent?.path ?: fallback

    /** The folder of the `mix.exs` nearest [element]'s file, or [fallback] when there is none. */
    fun folder(element: PsiElement, fallback: String?): String? =
        folder((element as? PsiFileSystemItem ?: element.containingFile).virtualFile?.let(::nearest), fallback)
}
