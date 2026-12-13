package org.elixir_lang.mix.sync

import com.intellij.openapi.vfs.VirtualFile
import com.intellij.testFramework.PsiTestUtil
import com.intellij.testFramework.fixtures.CodeInsightTestFixture

/**
 * Shared VFS fixture helpers for Mix-related tests.
 *
 * Creates representative Mix project structures - single-module, umbrella, and multi-root -
 * on the temp-dir VFS provided by [com.intellij.testFramework.fixtures.BasePlatformTestCase].
 *
 * Centralising setup here means every test class that needs a `deps/`, `_build/`, or
 * `mix.exs` layout uses the same factory methods, so a change to the expected layout only
 * needs to be made in one place.
 *
 * Usage:
 * ```kotlin
 * val root = MixTestFixtures.createMixRoot(myFixture, "my_app")
 * val (umbrella, apps) = MixTestFixtures.createUmbrellaRoot(myFixture, "umbrella", "app_one", "app_two")
 * val roots = MixTestFixtures.createSeparateRoots(myFixture, "project_a", "project_b")
 * MixTestFixtures.addDeps(myFixture, "my_app", "phoenix", "ecto")
 * MixTestFixtures.addBuildArtifacts(myFixture, "my_app", "dev", "phoenix", "ecto")
 * // For nested roots, pass the full relative path used in createMixRoot:
 * MixTestFixtures.addDeps(myFixture, "umbrella/apps/app_one", "phoenix")
 * ```
 */
object MixTestFixtures {

    // Minimal mix.exs content - just enough for virtualFile() to find it via package_manager detection.
    private fun mixExsContent(moduleName: String) =
        "defmodule ${moduleName}.MixProject do\n  use Mix.Project\nend\n"

    /** An umbrella's `mix.exs`, whose apps are the folders under its `apps`. */
    fun umbrellaMixExs(moduleName: String) =
        "defmodule ${moduleName}.MixProject do\n  use Mix.Project\n\n  def project, do: [apps_path: \"apps\"]\nend\n"

    /**
     * Creates a single Mix project root at [rootPath] inside the fixture temp dir and registers
     * it as a module content root so that `isModuleContentRoot` in the path classifier
     * recognises it during classification tests.
     *
     * Creates:
     * - `<rootPath>/mix.exs`
     *
     * Returns the root [VirtualFile].
     */
    fun createMixRoot(fixture: CodeInsightTestFixture, rootPath: String): VirtualFile {
        val root = fixture.tempDirFixture.findOrCreateDir(rootPath)
        val moduleName = rootPath.split("/").last().split("_").joinToString("") { it.replaceFirstChar(Char::uppercase) }
        fixture.tempDirFixture.createFile("$rootPath/mix.exs", mixExsContent(moduleName))
        // Register as a content root so isModuleContentRoot() returns true for this directory.
        // PsiTestUtil.addContentRoot handles the write action internally; LightTestCase removes
        // the entry after the test.
        PsiTestUtil.addContentRoot(fixture.module, root)
        return root
    }

    /**
     * Creates an umbrella project at [umbrellaPath] with sub-apps at
     * `<umbrellaPath>/apps/<appName>` for each name in [appNames].
     *
     * Creates:
     * - `<umbrellaPath>/mix.exs`
     * - `<umbrellaPath>/apps/<appName>/mix.exs` for each [appNames]
     *
     * Returns a [Pair] of (umbrellaRoot, list of app roots).
     */
    fun createUmbrellaRoot(
        fixture: CodeInsightTestFixture,
        umbrellaPath: String,
        vararg appNames: String,
    ): Pair<VirtualFile, List<VirtualFile>> {
        val umbrellaRoot = fixture.tempDirFixture.findOrCreateDir(umbrellaPath)
        fixture.tempDirFixture.createFile("$umbrellaPath/mix.exs", umbrellaMixExs("Umbrella"))
        PsiTestUtil.addContentRoot(fixture.module, umbrellaRoot)
        val appRoots = appNames.map { appName ->
            createMixRoot(fixture, "$umbrellaPath/apps/$appName")
        }
        return umbrellaRoot to appRoots
    }

    /**
     * Creates a Mix project root at [rootPath] whose `mix.exs` declares [depNames] as library deps.
     *
     * The generated `mix.exs` includes a `def deps` function listing each dep as
     * `{:<depName>, ">= 0.0.0"}` so that [org.elixir_lang.mix.watcher.TransitiveResolution] can
     * resolve them via PSI and [org.elixir_lang.mix.sync.MixDepsSyncService.syncLibrariesForModule]
     * can wire the corresponding project libraries into the module's order entries.
     *
     * Registers the root as a module content root (same as [createMixRoot]).
     */
    fun createMixRootWithDeps(
        fixture: CodeInsightTestFixture,
        rootPath: String,
        vararg depNames: String,
    ): VirtualFile {
        val root = fixture.tempDirFixture.findOrCreateDir(rootPath)
        val moduleName = rootPath.split("/").last().split("_")
            .joinToString("") { it.replaceFirstChar(Char::uppercase) }
        val appAtom = rootPath.split("/").last()
        val depsList = if (depNames.isEmpty()) "[]" else
            "[\n" + depNames.joinToString(",\n") { "      {:$it, \">= 0.0.0\"}" } + "\n    ]"
        // DepGatherer requires a project/0 function whose keyword list has `deps: deps()`;
        // it then finds the `def deps` function and reads its returned list.
        fixture.tempDirFixture.createFile(
            "$rootPath/mix.exs",
            "defmodule ${moduleName}.MixProject do\n" +
                "  use Mix.Project\n" +
                "\n" +
                "  def project do\n" +
                "    [\n" +
                "      app: :$appAtom,\n" +
                "      version: \"0.1.0\",\n" +
                "      deps: deps()\n" +
                "    ]\n" +
                "  end\n" +
                "\n" +
                "  def deps do\n" +
                "    $depsList\n" +
                "  end\n" +
                "end\n"
        )
        PsiTestUtil.addContentRoot(fixture.module, root)
        return root
    }

    /**
     * Writes a `mix.exs` at [rootPath] declaring [depTuples] verbatim, and does **not** register a
     * content root - the shape of a dependency's own package file.
     *
     * The tuples are source text rather than names so a caller can attach the option under test,
     * which [createMixRootWithDeps]'s bare `{:name, ">= 0.0.0"}` output cannot express.
     */
    fun createDepMixExs(fixture: CodeInsightTestFixture, rootPath: String, depTuples: String): VirtualFile {
        val root = fixture.tempDirFixture.findOrCreateDir(rootPath)
        val application = rootPath.substringAfterLast('/')
        val moduleName = application.split("_").joinToString("") { it.replaceFirstChar(Char::uppercase) }

        fixture.tempDirFixture.createFile(
            "$rootPath/mix.exs",
            "defmodule ${moduleName}.MixProject do\n" +
                "  use Mix.Project\n" +
                "\n" +
                "  def project do\n" +
                "    [\n" +
                "      app: :$application,\n" +
                "      version: \"0.1.0\",\n" +
                "      deps: deps()\n" +
                "    ]\n" +
                "  end\n" +
                "\n" +
                "  def deps do\n" +
                "    [$depTuples]\n" +
                "  end\n" +
                "end\n"
        )

        return root
    }

    /**
     * Creates multiple independent (non-nested) Mix project roots.
     *
     * Each root path gets a `mix.exs`. Suitable for multi-module workspace fixtures and for the
     * "same dep name across different content roots" parity tests.
     *
     * Returns the list of root [VirtualFile]s in the same order as [rootPaths].
     */
    fun createSeparateRoots(
        fixture: CodeInsightTestFixture,
        vararg rootPaths: String,
    ): List<VirtualFile> = rootPaths.map { createMixRoot(fixture, it) }

    /**
     * Adds `deps/<depName>/` directories (without `mix.exs`) under [rootPath] for each [depNames].
     *
     * [rootPath] must be the same relative path passed to [createMixRoot] - using `VirtualFile.name`
     * would silently create directories at the wrong location for nested roots such as
     * `umbrella/apps/app_one` (where `.name` is just `"app_one"`).
     *
     * Mirrors the real `deps/` layout produced by `mix deps.get`. Creates a `lib/` child
     * inside each dep root so it registers as a source root in sync tests.
     *
     * Returns the list of dep root [VirtualFile]s.
     */
    fun addDeps(
        fixture: CodeInsightTestFixture,
        rootPath: String,
        vararg depNames: String,
    ): List<VirtualFile> {
        return depNames.map { depName ->
            fixture.tempDirFixture.findOrCreateDir("$rootPath/deps/$depName").also {
                fixture.tempDirFixture.findOrCreateDir("$rootPath/deps/$depName/lib")
            }
        }
    }

    /**
     * Adds `_build/<env>/lib/<depName>/ebin/` artifacts under [rootPath] for each [depNames].
     *
     * [rootPath] must be the same relative path passed to [createMixRoot] - see [addDeps] for
     * why `VirtualFile.name` is not used here.
     *
     * Also adds `_build/<env>/consolidated/` to mirror the full `_build` layout expected by
     * `MixDepsSyncService.syncLibraryRoots`.
     *
     * Returns the list of ebin [VirtualFile]s.
     */
    fun addBuildArtifacts(
        fixture: CodeInsightTestFixture,
        rootPath: String,
        env: String,
        vararg depNames: String,
    ): List<VirtualFile> {
        fixture.tempDirFixture.findOrCreateDir("$rootPath/_build/$env/consolidated")
        return depNames.map { depName ->
            fixture.tempDirFixture.findOrCreateDir("$rootPath/_build/$env/lib/$depName/ebin")
        }
    }
}
