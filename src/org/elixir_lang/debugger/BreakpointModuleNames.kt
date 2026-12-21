package org.elixir_lang.debugger

import com.intellij.openapi.module.ModuleUtilCore
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.PsiManager
import com.intellij.psi.search.GlobalSearchScope
import com.intellij.util.concurrency.annotations.RequiresReadLock
import com.intellij.util.indexing.FileBasedIndex
import org.elixir_lang.Module
import org.elixir_lang.beam.chunk.lines.file_names.Index
import org.elixir_lang.psi.ElixirFile
import org.elixir_lang.psi.impl.getModuleNames
import org.elixir_lang.run.ensureWorkingDirectory
import org.elixir_lang.util.ReadActions

/** The modules a breakpoint at [offset] in [file] stops in: none unless [file] is an Elixir or EEx file. */
internal fun breakpointModuleNames(project: Project, file: VirtualFile, offset: Int): Set<String> =
    ReadActions.compute {
        when (val psiFile = PsiManager.getInstance(project).findFile(file)) {
            is ElixirFile -> psiFile.findElementAt(offset)?.getModuleNames().orEmpty()
            is org.elixir_lang.eex.File -> templateModuleNames(project, psiFile, file)
            else -> emptySet()
        }
    }

/** The modules whose compiled lines name the template [file], relative to its module's working directory. */
@RequiresReadLock
private fun templateModuleNames(project: Project, psiFile: org.elixir_lang.eex.File, file: VirtualFile): Set<String> {
    val module = ModuleUtilCore.findModuleForPsiElement(psiFile)
    val rootDirectory = ensureWorkingDirectory(project, module)

    return try {
        java.io.File(file.path).relativeTo(java.io.File(rootDirectory))
    } catch (_: IllegalArgumentException) {
        null
    }?.let { relativeFile ->
        FileBasedIndex
            .getInstance()
            .getContainingFiles(Index.NAME, relativeFile.path, GlobalSearchScope.allScope(project))
            .map { fileNameVirtualFile -> beamFileModuleName(fileNameVirtualFile.name) }
            .toSet()
    } ?: emptySet()
}

/** The atoms the debugger sets breakpoints in; a module whose name has no value until run time has none. */
internal fun moduleAtoms(moduleNames: Set<String>): Set<String> = moduleNames.mapNotNull(Module::atom).toSet()

internal fun beamFileModuleName(fileName: String): String = Module.indexName(fileName.removeSuffix(".beam"))
