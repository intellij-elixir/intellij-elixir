package org.elixir_lang.mix

import com.intellij.openapi.project.Project as IdeProject
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiManager
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.model.psi.config.ConfigFiles
import org.elixir_lang.psi.ElixirFile

/** The files Mix reads itself, which no one runs. */
internal object ReadByMix {
    private const val FORMATTER = ".formatter.exs"
    private const val TEST_HELPER = "test_helper.exs"

    /**
     * Whether Mix reads [file] as part of any build, as: the `mix.exs` that makes its folder a project, a config file
     * ([ConfigFiles.scope]), any `.formatter.exs`, or the `test_helper.exs` that `mix test` requires from each of the
     * nearest `mix.exs`'s `:test_paths`. A `:test_paths` that can't be read, as a config path, leaves nothing out.
     */
    @RequiresReadLock
    fun reads(file: PsiFile): Boolean {
        val virtualFile = file.virtualFile ?: return false
        if (virtualFile.name == FORMATTER) return true
        val mixExs = MixExs.nearest(virtualFile)

        return mixExs == virtualFile ||
            (virtualFile.name == TEST_HELPER && mixExs != null && inTestPath(file.project, virtualFile, mixExs)) ||
            ConfigFiles.scope(file.project).contains(virtualFile)
    }

    @RequiresReadLock
    private fun inTestPath(project: IdeProject, virtualFile: VirtualFile, mixExs: VirtualFile): Boolean {
        val mixExsFile = PsiManager.getInstance(project).findFile(mixExs) as? ElixirFile ?: return false

        return ProjectKeywords.testPaths(mixExsFile).candidates
            .filterIsInstance<ProjectKeywords.Reading.Written<List<String>>>()
            .flatMap { it.value }
            .any { path ->
                mixExs.fileSystem.findFileByPath(ConfigFiles.configFilePath(mixExs, path)) == virtualFile.parent
            }
    }
}
