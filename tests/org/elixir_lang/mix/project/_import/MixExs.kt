package org.elixir_lang.mix.project._import

import com.intellij.openapi.module.Module
import com.intellij.openapi.project.Project
import com.intellij.openapi.roots.LibraryOrderEntry
import com.intellij.openapi.roots.ModuleRootManager
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.testFramework.UsefulTestCase.assertContainsElements
import com.intellij.testFramework.VfsTestUtil
import org.elixir_lang.mix.project.UMBRELLA_MIX_EXS
import org.elixir_lang.mix.project.mixProject
import org.elixir_lang.mix.sync.MixSyncTestHelpers
import org.elixir_lang.mix.sync.contentRootToken
import org.elixir_lang.mix.sync.scopedDepLibraryName

/** The `mix.exs` of the Mix app [app] in [dir]. */
internal fun mixExs(dir: VirtualFile, app: String): VirtualFile =
    VfsTestUtil.createFile(dir, "mix.exs", org.elixir_lang.mix.project.mixExs(app))

/** The Mix app [app] in [dir], with the README and `lib` that `mix new` adds; its folder. */
internal fun mixProjectIn(dir: VirtualFile, app: String): VirtualFile = dir.also {
    for ((path, text) in mixProject(it.name, app)) VfsTestUtil.createFile(it.parent, path, text)
}

/** The umbrella [name] in [parent], with [apps] under its `apps/`; its folder. */
internal fun mixUmbrella(parent: VirtualFile, name: String, vararg apps: String): VirtualFile =
    VfsTestUtil.createDir(parent, name).also { folder ->
        VfsTestUtil.createFile(folder, "mix.exs", UMBRELLA_MIX_EXS)
        VfsTestUtil.createFile(folder, "README.md", "# $name\n")
        for (app in apps) mixExs(VfsTestUtil.createDir(folder, "apps/$app"), app)
    }

/** The Mix app [app] in [dir], declaring `phoenix`, which it has fetched and built. */
internal fun mixAppUsingPhoenix(project: Project, dir: VirtualFile, app: String) {
    VfsTestUtil.createDir(dir, "deps/phoenix/lib")
    VfsTestUtil.createDir(dir, "_build/dev/lib/phoenix/ebin")
    VfsTestUtil.createDir(dir, "lib")
    VfsTestUtil.createFile(dir, "README.md", "# $app\n")
    VfsTestUtil.createFile(
        dir,
        "mix.exs",
        "defmodule ${app.replaceFirstChar(Char::uppercase)}.MixProject do\n" +
            "  use Mix.Project\n\n" +
            "  def project do\n    [app: :$app, deps: deps()]\n  end\n\n" +
            "  def deps do\n    [{:phoenix, \">= 0.0.0\"}]\n  end\n" +
            "end\n",
    )
    // The syncs these files queue would otherwise drain after an import and wire it themselves.
    MixSyncTestHelpers.awaitMixDepsSyncs(project)
}

/** Once the syncs queued so far finish, [module] has the `phoenix` library of the Mix app in [dir]. */
internal fun assertPhoenixIsALibraryOf(project: Project, module: Module, dir: VirtualFile) {
    MixSyncTestHelpers.awaitMixDepsSyncs(project)
    val libraries = ModuleRootManager.getInstance(module).orderEntries.filterIsInstance<LibraryOrderEntry>().mapNotNull { it.libraryName }
    assertContainsElements(libraries, scopedDepLibraryName(contentRootToken(project, dir.url), "phoenix"))
}
