package org.elixir_lang.run.script

import com.intellij.psi.PsiFile
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.espec.Spec
import org.elixir_lang.mix.MixExs
import org.elixir_lang.mix.ReadByMix
import org.elixir_lang.mix.Test
import org.elixir_lang.run.ContextPath

internal data class Entry(val kind: Kind, val workingDirectory: String?, val path: String, val name: String) {
    enum class Kind(val label: String) {
        MIX_RUN("Mix run"),
        ELIXIR("Elixir"),
        IEX_MIX_RUN("IEx Mix run"),
        IEX_MIX_DOT_IEX("IEx Mix --dot-iex"),
        IEX_DOT_IEX("IEx --dot-iex"),
    }
}

private const val DOT_IEX = ".iex.exs"

/**
 * The ways to run [file]; none for a file that is no `.exs` script, that Mix reads itself ([ReadByMix]), or that is a
 * test or spec, which their own producers run.
 */
@RequiresReadLock
internal fun entries(file: PsiFile): List<Entry> {
    val virtualFile = file.virtualFile ?: return emptyList()

    if (!virtualFile.name.endsWith(".exs") || Spec.isSpecFile(file) || Test.isTestFile(file) || ReadByMix.reads(file)) {
        return emptyList()
    }

    val mixProject = MixExs.nearest(virtualFile)
    val basePath = file.project.basePath
    val workingDirectory = MixExs.folder(mixProject, basePath)
    val relativePath = ContextPath.relative(virtualFile.path, workingDirectory)
    // `mix`, `elixir` and `iex` read a leading `-` as an option, so `./` keeps the path a path.
    val path = if (relativePath.startsWith("-")) "./$relativePath" else relativePath
    val suffix = ContextPath.nameSuffix(virtualFile, workingDirectory, basePath)
    val kinds = when {
        virtualFile.name == DOT_IEX && mixProject != null -> listOf(Entry.Kind.IEX_MIX_DOT_IEX)
        virtualFile.name == DOT_IEX -> listOf(Entry.Kind.IEX_DOT_IEX)
        mixProject != null -> listOf(Entry.Kind.MIX_RUN, Entry.Kind.ELIXIR, Entry.Kind.IEX_MIX_RUN)
        else -> listOf(Entry.Kind.ELIXIR)
    }

    return kinds.map { Entry(it, workingDirectory, path, "${it.label} $suffix") }
}
