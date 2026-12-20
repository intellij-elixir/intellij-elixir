package org.elixir_lang.mix

import com.intellij.openapi.roots.ProjectRootManager
import com.intellij.openapi.vfs.VfsUtilCore
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFileSystemItem
import com.intellij.psi.PsiManager
import com.intellij.util.concurrency.annotations.RequiresBackgroundThread
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.mix.project.found.Umbrellas
import org.elixir_lang.psi.ElixirFile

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
     * The `mix.exs` of the project that compiles [file]: of those above it, innermost first, the first whose paths don't
     * leave it out ([CompiledFiles]), else the innermost, as Mix compiles every `.ex` under a project's paths, one under a
     * nested `mix.exs` too, and each umbrella app in its own folder. For a dependency's file, that of the project Mix
     * builds it in ([builtFolder]); for a file in a `_build`, that of the project whose build holds it ([builder]).
     * [read] is given each `mix.exs` the answer rests on.
     */
    @RequiresReadLock
    @RequiresBackgroundThread(generateAssertion = false)
    fun compiling(
        file: VirtualFile,
        project: com.intellij.openapi.project.Project,
        read: (VirtualFile) -> Unit = {},
        dependency: () -> Umbrellas.Dependency?,
    ): VirtualFile? {
        buildEnvFolder(file)?.let { return builder(file, it, project, read) }
        val innermost = nearest(file) ?: return null
        dependency()?.let { return builtFolder(file, it).findChild(Project.MIX_EXS)?.also(read) }

        return (sequenceOf(innermost) + above(innermost.parent))
            .firstOrNull { read(it); CompiledFiles.of(file, it, project) != CompiledFiles.Compilation.NOT_COMPILED }
            ?: innermost
    }

    /**
     * The `mix.exs` of the project whose build in a `_build` holds [file], [env] being the env folder under it: of the
     * projects whose [Umbrellas.buildPathOf] is that `_build`, as an umbrella's apps share one, the one whose app the
     * `lib/<app>` under [env] names, else the deps project the `_build` is of, as for a dependency's; `null` where it is
     * no project's.
     */
    private fun builder(
        file: VirtualFile,
        env: VirtualFile,
        project: com.intellij.openapi.project.Project,
        read: (VirtualFile) -> Unit,
    ): VirtualFile? {
        val owner = env.parent.parent ?: return null
        walked(project, listOf(owner)).forEach(read)
        // Mix reads its apps'.
        Umbrellas.projectFoldersOf(project, owner).mapNotNull { it.findChild(Project.MIX_EXS) }.forEach(read)
        val builders = Umbrellas.projectsBuildingIn(project, owner).ifEmpty { return null }
        val app = builtApp(file, env)
        val builder = builders.singleOrNull { builder -> app != null && builder.findChild(Project.MIX_EXS)?.let { app(it, project) } == app }
            ?: owner

        return builder.findChild(Project.MIX_EXS)
    }

    /**
     * The app whose build holds [file], a file in a `_build`, [env] being the env folder under it: the `<app>` of the
     * `lib/<app>` that holds it, as Mix names an app's build, `null` where none does.
     */
    fun builtApp(file: VirtualFile, env: VirtualFile): String? =
        VfsUtilCore.getRelativePath(file, env)?.split('/')?.takeIf { it.size > 1 && it[0] == "lib" }?.get(1)

    /** The `app:` [mixExs] writes, `null` where it writes none. */
    @RequiresReadLock
    fun app(mixExs: VirtualFile, project: com.intellij.openapi.project.Project): String? =
        (mixExs.takeIf(VirtualFile::isValid)
            ?.let { PsiManager.getInstance(project).findFile(it) as? ElixirFile }
            ?.let(ProjectKeywords::app) as? ProjectKeywords.Reading.Written)?.value

    /**
     * Each `mix.exs` the walks from [folders] to their deps projects read ([Umbrellas.dependencyOf]), matched or not: each
     * content root's, and each at or above a folder a walk goes through.
     */
    @RequiresReadLock
    fun walked(project: com.intellij.openapi.project.Project, folders: Collection<VirtualFile>): Set<VirtualFile> {
        val read = ProjectRootManager.getInstance(project).contentRoots.mapNotNullTo(HashSet()) { it.findChild(Project.MIX_EXS) }
        for (folder in folders) {
            for (walked in listOf(folder) + Umbrellas.umbrellasWalked(project, folder)) {
                walked.findChild(Project.MIX_EXS)?.let(read::add)
                read += above(walked)
            }
        }

        return read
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
