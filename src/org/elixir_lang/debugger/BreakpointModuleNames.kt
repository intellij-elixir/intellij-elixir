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
import org.elixir_lang.expander.interpreter.Filename
import org.elixir_lang.expander.relativeTo
import org.elixir_lang.language_level.ElixirLanguageLevelResolver
import org.elixir_lang.mix.MixExs
import org.elixir_lang.mix.project.found.Umbrellas
import org.elixir_lang.psi.ElixirFile
import org.elixir_lang.psi.impl.getModuleNames
import org.elixir_lang.run.ensureWorkingDirectory
import org.elixir_lang.sdk.elixir.ElixirSdkLookup
import org.elixir_lang.sdk.wsl.effectiveOS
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

/**
 * The modules whose compiled lines name the template [file] as Elixir records it: from the folder of the project that
 * compiles it, or its whole path outside it.
 */
@RequiresReadLock
private fun templateModuleNames(project: Project, psiFile: org.elixir_lang.eex.File, file: VirtualFile): Set<String> {
    val module = ModuleUtilCore.findModuleForPsiElement(psiFile)
    val mixExs = MixExs.compiling(file, project) {
        Umbrellas.dependencyOf(project, file, MixExs.dependencyFolders(project, file))
    }
    val directory = MixExs.folder(mixExs, ensureWorkingDirectory(project, module))
    val os = effectiveOS(ElixirSdkLookup.mostSpecificSdk(psiFile)?.homePath)
    val level = ElixirLanguageLevelResolver.languageLevelFor(psiFile)
    // `null` only where the directory isn't known.
    val name = relativeTo(Filename.lowercaseDrive(file.path, os), { directory }, os, level)!!

    return FileBasedIndex
        .getInstance()
        .getContainingFiles(Index.NAME, name, GlobalSearchScope.allScope(project))
        .map { fileNameVirtualFile -> beamFileModuleName(fileNameVirtualFile.name) }
        .toSet()
}

/** The atoms the debugger sets breakpoints in; a module whose name has no value until run time has none. */
internal fun moduleAtoms(moduleNames: Set<String>): Set<String> = moduleNames.mapNotNull(Module::atom).toSet()

internal fun beamFileModuleName(fileName: String): String = Module.indexName(fileName.removeSuffix(".beam"))
