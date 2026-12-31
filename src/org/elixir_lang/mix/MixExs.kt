package org.elixir_lang.mix

import com.intellij.openapi.vfs.VfsUtilCore
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFileSystemItem
import com.intellij.psi.PsiManager
import com.intellij.util.concurrency.annotations.RequiresBackgroundThread
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.mix.project.found.Umbrellas
import org.elixir_lang.psi.ElixirFile
import org.elixir_lang.validContentRoots
import java.util.concurrent.ConcurrentHashMap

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
     * builds it in ([builtFolder]), [dependency] by default [dependencyOf]; for a file in a `_build`, that of the project
     * whose build holds it ([builder]). [read] is given each `mix.exs` the answer rests on.
     */
    @RequiresReadLock
    @RequiresBackgroundThread(generateAssertion = false)
    fun compiling(
        file: VirtualFile,
        project: com.intellij.openapi.project.Project,
        read: ((VirtualFile) -> Unit)? = null,
        dependency: () -> Umbrellas.Dependency? = { dependencyOf(project, file, read) },
    ): VirtualFile? {
        buildEnvFolder(file)?.let { return builder(file, it, project, read) }
        val innermost = nearest(file) ?: return null
        dependency()?.let { return builtFolder(file, it).findChild(Project.MIX_EXS)?.also { mixExs -> read?.invoke(mixExs) } }

        return (sequenceOf(innermost) + above(innermost.parent))
            .firstOrNull { read?.invoke(it); CompiledFiles.of(file, it, project) != CompiledFiles.Compilation.NOT_COMPILED }
            ?: innermost
    }

    /**
     * The dependency holding [file], `null` outside one: under the nearest folder holding the deps of a content root or of
     * a Mix project above [file] ([Umbrellas.dependencyHolding]). [read] is given each `mix.exs` that lookup reads, the
     * umbrellas' it walks through included ([walked]).
     */
    @RequiresReadLock
    fun dependencyOf(
        project: com.intellij.openapi.project.Project,
        file: VirtualFile,
        read: ((VirtualFile) -> Unit)? = null,
    ): Umbrellas.Dependency? = Dependencies(project, asker = null).holding(file, read)

    /**
     * [dependencyOf] for many files, with the folders holding the deps of each set of Mix projects read once and kept. The
     * deps of the project at [asker] count too, as its `deps_path:` may name a folder outside it.
     */
    class Dependencies(private val project: com.intellij.openapi.project.Project, private val asker: VirtualFile?) {
        private val holders = ConcurrentHashMap<List<VirtualFile>, Map<VirtualFile, List<VirtualFile>>>()

        /** The dependency holding [file]; [read] is as [dependencyOf]'s. */
        @RequiresReadLock
        fun holding(file: VirtualFile, read: ((VirtualFile) -> Unit)? = null): Umbrellas.Dependency? {
            val candidates = (dependencyFolders(project, file) + listOfNotNull(asker)).distinct()
            read?.let { walked(project, candidates).forEach(it) }

            return Umbrellas.dependencyHolding(file, holders.getOrPut(candidates) { Umbrellas.holdersOf(project, file, candidates) }::get)
        }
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
        read: ((VirtualFile) -> Unit)?,
    ): VirtualFile? {
        val owner = env.parent.parent ?: return null
        read?.let {
            walked(project, listOf(owner)).forEach(it)
            // Mix reads its apps'.
            Umbrellas.projectFoldersOf(project, owner).mapNotNull { folder -> folder.findChild(Project.MIX_EXS) }.forEach(it)
        }
        val builders = Umbrellas.projectsBuildingIn(project, owner).ifEmpty { return null }
        val app = builtApp(file, env)
        val builder = builders.singleOrNull { builder -> app != null && builder != owner && Dep.builtAppOf(builder) { app(it, project) } == app }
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
     * Each `mix.exs` the walks from [folders] to their deps projects read, matched or not: each content root's, and each at
     * or above a folder a walk goes through.
     */
    @RequiresReadLock
    fun walked(project: com.intellij.openapi.project.Project, folders: Collection<VirtualFile>): Set<VirtualFile> {
        val read = project.validContentRoots().mapNotNullTo(HashSet()) { it.findChild(Project.MIX_EXS) }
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
     * The folders whose projects' deps may hold [file] ([Umbrellas.dependencyHolding]): each content root, and each folder
     * above [file] with a `mix.exs`.
     */
    @RequiresReadLock
    private fun dependencyFolders(project: com.intellij.openapi.project.Project, file: VirtualFile): List<VirtualFile> =
        (project.validContentRoots().asSequence() + above(file).map(VirtualFile::getParent))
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
