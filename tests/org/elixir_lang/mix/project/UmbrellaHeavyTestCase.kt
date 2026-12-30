package org.elixir_lang.mix.project

import com.intellij.openapi.application.WriteAction
import com.intellij.openapi.project.Project
import com.intellij.openapi.projectRoots.Sdk
import com.intellij.openapi.roots.LibraryOrderEntry
import com.intellij.openapi.roots.ModuleOrderEntry
import com.intellij.openapi.roots.ModuleRootManager
import com.intellij.testFramework.runInEdtAndWait
import kotlinx.coroutines.runBlocking
import org.elixir_lang.junit.HANG_LIMIT
import org.elixir_lang.junit.HeavyTestCase
import org.elixir_lang.junit.read
import org.elixir_lang.mix.project.found.ReopenedFolder
import org.elixir_lang.mix.project.found.moduleNamed
import org.elixir_lang.mix.project.found.readSettingsFoundChanged
import org.elixir_lang.mix.sync.MixSyncTestHelpers.awaitMixDepsSyncs
import org.elixir_lang.sdk.elixir.ElixirSdkAssignment
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.FileTime
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import kotlin.io.path.createDirectories

/** The umbrella `hub` on disk, whose app `beta` depends on its app `alpha` and on the fetched `phoenix`. */
abstract class UmbrellaHeavyTestCase : HeavyTestCase() {
    /** An open dispatches to `Dispatchers.EDT`, which a [runBlocking] on the EDT would never reach. */
    override fun runInDispatchThread(): Boolean = false

    internal fun hub(): ReopenedFolder = ReopenedFolder(createTempDir("umbrella").toPath().toRealPath(), "hub").apply {
        write(
            "mix.exs" to UMBRELLA_MIX_EXS,
            "apps/alpha/mix.exs" to mixExs("alpha"),
            "apps/alpha/lib/alpha.ex" to "defmodule Alpha do\nend\n",
            "apps/beta/mix.exs" to betaDependingOn("phoenix"),
            "apps/beta/lib/beta.ex" to "defmodule Beta do\nend\n",
        )
        fetch(this, "phoenix")
    }

    /** `beta`'s `mix.exs`, depending on `alpha` and on the packages [packages]. */
    protected fun betaDependingOn(vararg packages: String): String {
        val deps = listOf("{:alpha, in_umbrella: true}") + packages.map { "{:$it, \">= 0.0.0\"}" }
        return mixExsReturning("[app: :beta, version: \"0.1.0\", deps: [${deps.joinToString()}]]")
    }

    /** Has [folder] hold the package [name], as `mix deps.get` and a compile leave it. */
    internal fun fetch(folder: ReopenedFolder, name: String) {
        folder.write("deps/$name/mix.exs" to mixExs(name), "deps/$name/lib/$name.ex" to "defmodule Fetched do\nend\n")
        folder.path.resolve("_build/dev/lib/$name/ebin").createDirectories()
    }

    protected fun assign(project: Project, sdk: Sdk) = runInEdtAndWait {
        WriteAction.run<Throwable> { for (name in MODULES) ElixirSdkAssignment.assign(moduleNamed(project, name), sdk) }
    }

    /** Each module's Elixir SDK, by name, for those that name one. */
    protected fun sdks(project: Project): Map<String, String> = read {
        MODULES.mapNotNull { name -> (ElixirSdkAssignment.entry(moduleNamed(project, name)) as? ElixirSdkAssignment.Entry.Named)?.let { name to it.name } }.toMap()
    }

    /** What `beta` depends on: its modules, and its project libraries that exist, less the content root each is named for. */
    protected fun betasDependencies(project: Project): Set<String> = read {
        ModuleRootManager.getInstance(moduleNamed(project, "beta")).orderEntries.mapNotNullTo(sortedSetOf()) { entry ->
            when (entry) {
                is ModuleOrderEntry -> entry.moduleName
                is LibraryOrderEntry -> entry.library?.name?.substringBefore(" [")
                else -> null
            }
        }
    }

    protected fun awaitBetasDependencies(project: Project, message: String, vararg expected: String) =
        await({ "$message: ${betasDependencies(project)}" }) { betasDependencies(project) == expected.toSet() }

    /** Has the platform read the settings files a refresh found changed, and the syncs that asks for run. */
    protected fun readChangedSettings(project: Project) {
        readSettingsFoundChanged(project)
        awaitMixDepsSyncs(project)
    }

    internal fun moduleFile(folder: ReopenedFolder, module: String): Path =
        folder.path.resolve(if (module == "hub") "hub.iml" else "apps/$module/$module.iml")

    /** Writes [file]'s own text again, later than before, so a refresh finds it changed. */
    protected fun writeAgain(file: Path) {
        val written = Files.getLastModifiedTime(file)
        Files.write(file, Files.readAllBytes(file))
        Files.setLastModifiedTime(file, FileTime.fromMillis(written.toMillis() + 2_000))
    }

    /** Whether [condition] holds within [timeoutMillis]. */
    protected fun holdsWithin(timeoutMillis: Long, condition: () -> Boolean): Boolean {
        val deadline = System.nanoTime() + timeoutMillis * 1_000_000
        while (!condition()) {
            if (System.nanoTime() > deadline) return false
            Thread.sleep(10)
        }
        return true
    }

    protected fun await(message: () -> String, condition: () -> Boolean) {
        if (!holdsWithin(HANG_LIMIT.inWholeMilliseconds, condition)) fail(message())
    }

    /** What [future] gives, waited for as long. */
    protected fun <T> await(future: CompletableFuture<T>): T = future.get(HANG_LIMIT.inWholeSeconds, TimeUnit.SECONDS)

    protected companion object {
        val MODULES = listOf("hub", "alpha", "beta")
    }
}
