package org.elixir_lang.mix

import com.intellij.openapi.application.WriteAction
import com.intellij.openapi.util.SystemInfoRt
import com.intellij.openapi.vfs.VfsUtil
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.PsiDocumentManager
import org.elixir_lang.PlatformTestCase
import org.elixir_lang.mix.CompiledFiles.Compilation
import org.elixir_lang.mix.project.UMBRELLA_MIX_EXS

/**
 * Whether Mix compiles a file, as `Mix.Utils.extract_files(elixirc_paths, [:ex])` gives it: every `.ex` under a folder
 * any env's `elixirc_paths` names, hidden ones aside, and any file it names directly.
 */
class CompiledFilesTest : PlatformTestCase() {
    fun testAnExUnderANamedFolderIsCompiled() {
        add("mix.exs", MIX_EXS)

        assertEquals(Compilation.COMPILED, of(add("lib/shop/order.ex")))
    }

    fun testAnExsUnderANamedFolderIsNotCompiled() {
        add("mix.exs", MIX_EXS)

        assertEquals(Compilation.NOT_COMPILED, of(add("lib/seeds.exs")))
    }

    /** `Path.wildcard` matches no hidden folder or file. */
    fun testAnExUnderADotFolderIsNotCompiled() {
        add("mix.exs", MIX_EXS)

        assertEquals(Compilation.NOT_COMPILED, of(add("lib/.hidden/a.ex")))
        assertEquals(Compilation.NOT_COMPILED, of(add("lib/.b.ex")))
    }

    fun testAFileNamedDirectlyIsCompiledWhateverItsExtension() {
        add("mix.exs", mixExs("[\"lib\", \"extra/setup.exs\"]"))

        assertEquals(Compilation.COMPILED, of(add("extra/setup.exs")))
        assertEquals(Compilation.NOT_COMPILED, of(add("extra/other.ex")))
    }

    /** A path that names nothing adds no file, and the others still count. */
    fun testAMissingPathCompilesNothing() {
        add("mix.exs", mixExs("[\"lib\", \"generated\"]"))

        assertEquals(Compilation.COMPILED, of(add("lib/a.ex")))
        assertEquals(Compilation.NOT_COMPILED, of(add("other/b.ex")))
    }

    fun testAFolderOnlyTheTestEnvNamesIsCompiled() {
        add("mix.exs", MIX_EXS)

        assertEquals(Compilation.COMPILED, of(add("test/support/fixtures.ex")))
        assertEquals(Compilation.NOT_COMPILED, of(add("test/shop_test.exs")))
    }

    /** `compile.elixir` is recursive, so an umbrella compiles each app in its own folder and nothing in its root. */
    fun testAnUmbrellaRootCompilesNothingOfItsOwn() {
        add("mix.exs", UMBRELLA_MIX_EXS)
        add("apps/a/mix.exs", MIX_EXS)

        assertEquals(Compilation.NOT_COMPILED, of(add("lib/root.ex")))
        assertEquals(Compilation.COMPILED, of(add("apps/a/lib/a.ex")))
    }

    /** A file in a `_build` is read by the paths of the app whose build holds it, not by the umbrella root's. */
    fun testAFileInAnUmbrellaAppsBuildIsReadByThatAppsPaths() {
        add("mix.exs", UMBRELLA_MIX_EXS)
        add("apps/a/mix.exs", appOfTheUmbrella("", ":a"))

        assertEquals(Compilation.UNKNOWN, of(add("_build/dev/lib/a/priv/x.ex")))
    }

    /** The folder names an umbrella app whose `app:` can't be read, as Mix refuses one that isn't named for its folder. */
    fun testAFileInTheBuildOfAnAppNamedThroughAnAttributeIsReadByThatAppsPaths() {
        add("mix.exs", UMBRELLA_MIX_EXS)
        add("apps/web/mix.exs", appOfTheUmbrella("@app :web", "@app"))

        assertEquals(Compilation.UNKNOWN, of(add("_build/dev/lib/web/priv/x.ex")))
    }

    /** The umbrella's own folder has the app's name, and the build is still the app's. */
    fun testAFileInTheBuildOfAnAppInAnUmbrellaFolderOfItsNameIsReadByThatAppsPaths() {
        add("my_app/mix.exs", UMBRELLA_MIX_EXS)
        add("my_app/apps/my_app/mix.exs", appOfTheUmbrella("", ":my_app"))

        assertEquals(Compilation.UNKNOWN, of(add("my_app/_build/dev/lib/my_app/priv/x.ex")))
    }

    /** Mix compiles a template with the module that embeds it, and an Erlang file or a `.beam` with other compilers. */
    fun testAFileOtherThanElixirSourceIsUnknown() {
        add("mix.exs", MIX_EXS)

        assertEquals(Compilation.UNKNOWN, of(add("lib/page.html.heex", "<p>x</p>\n")))
        assertEquals(Compilation.UNKNOWN, of(add("src/a.erl", "-module(a).\n")))
        assertEquals(Compilation.UNKNOWN, of(add("ebin/Elixir.A.beam", "")))
    }

    fun testAFileUnderNoMixProjectIsUnknown() {
        assertEquals(Compilation.UNKNOWN, of(add("lib/a.ex")))
    }

    fun testAProjectWhosePathsAreUnknownIsUnknown() {
        add("mix.exs", "defmodule Shop.MixProject do\n  use Mix.Project\n  def project, do: [app: :shop, elixirc_paths: Paths.all()]\nend\n")

        assertEquals(Compilation.UNKNOWN, of(add("lib/a.ex")))
        assertEquals(Compilation.UNKNOWN, of(add("priv/b.ex")))
    }

    fun testAPathWithATrailingSlashIsThatFolder() {
        add("mix.exs", mixExs("[\"lib/\"]"))

        assertEquals(Compilation.COMPILED, of(add("lib/a.ex")))
        assertEquals(Compilation.NOT_COMPILED, of(add("library/b.ex")))
    }

    /** The answer reads the folders as `mix.exs` names them, not as they stood when it was first read. */
    fun testAFolderCreatedAfterTheReadingIsCompiled() {
        add("mix.exs", mixExs("[\"lib\", \"dev\"]"))
        assertEquals(Compilation.COMPILED, of(add("lib/a.ex")))

        assertEquals(Compilation.COMPILED, of(add("dev/d.ex")))
    }

    /** Mix compiles every `.ex` under its paths, so a nested `mix.exs` whose own paths don't name the file doesn't take it. */
    fun testAFileUnderANestedMixExsInsideANamedFolderIsCompiledByTheProjectAboveIt() {
        add("mix.exs", MIX_EXS)
        add("lib/nested/mix.exs", "defmodule Nested.MixProject do\n  use Mix.Project\n  def project, do: [app: :nested]\nend\n")

        assertEquals(Compilation.COMPILED, of(add("lib/nested/r.ex")))
        assertEquals(Compilation.COMPILED, of(add("lib/nested/lib/n.ex")))
    }

    /** The paths are read against where the `mix.exs` is now. */
    fun testAFileOfAProjectWhoseFolderWasRenamedIsCompiled() {
        add("app/mix.exs", MIX_EXS)
        val a = add("app/lib/a.ex")
        assertEquals(Compilation.COMPILED, of(a))

        WriteAction.runAndWait<Throwable> { a.parent.parent.rename(this, "renamed") }

        assertEquals("renamed/lib/a.ex", a.path.substringAfter("/src/"))
        assertEquals(Compilation.COMPILED, of(a))
    }

    fun testAPathDifferingFromAFolderOnlyInCaseNamesItOnlyWhereCaseFolds() {
        add("mix.exs", mixExs("[\"Lib\"]"))

        val expected = if (SystemInfoRt.isFileSystemCaseSensitive) Compilation.NOT_COMPILED else Compilation.COMPILED
        assertEquals(expected, of(add("lib/a.ex")))
    }

    /** Where a `path:` dep's folder isn't there, what Mix reaches through it isn't known. */
    fun testReachedIsUnknownWhereADepsFolderIsMissing() {
        val mixExs = add("mix.exs", withDeps("[{:dep, path: \"deps_src/missing\"}]"))

        assertNull(CompiledFiles.reached(mixExs, project).folders)
    }

    /** Where Mix fetches deps isn't known where the lists `project/0` may return write different `deps_path:`s. */
    fun testReachedIsUnknownWhereProjectMayWriteTwoDepsPaths() {
        val mixExs = add(
            "mix.exs",
            "defmodule Shop.MixProject do\n  use Mix.Project\n  def project do\n    [app: :shop, deps_path: \"a\"]\n" +
                "  rescue\n    _ -> [app: :shop, deps_path: \"b\"]\n  end\nend\n",
        )

        assertNull(CompiledFiles.reached(mixExs, project).folders)
    }

    /** Mix installs an umbrella app's deps where the umbrella's `deps_path:` says. */
    fun testReachedIsKnownWhereOnlyAnAppsOwnDepsPathCantBeRead() {
        add("mix.exs", UMBRELLA_OF_B)
        val mixExs = add(
            "apps/b/mix.exs",
            "defmodule B.MixProject do\n  use Mix.Project\n  def project, do: [app: :b, deps_path: System.get_env(\"DEPS\")]\nend\n",
        )

        assertEquals(listOf("/src/apps/b"), reachedPaths(mixExs))
    }

    fun testReachedIsUnknownWhereADepUmbrellasAppsCantBeRead() {
        val mixExs = add("mix.exs", withDeps("[{:umb, path: \"deps_src/umb\"}]"))
        add(
            "deps_src/umb/mix.exs",
            "defmodule Umb.MixProject do\n  use Mix.Project\n  def project, do: [apps_path: apps_path()]\n  defp apps_path, do: \"apps\"\nend\n",
        )

        assertNull(CompiledFiles.reached(mixExs, project).folders)
    }

    fun testReachedFollowsAnEditToADepsMixExs() {
        val mixExs = add("mix.exs", withDeps("[{:dep, path: \"deps_src/dep\"}]"))
        val dep = add("deps_src/dep/mix.exs", "defmodule Dep.MixProject do\n  use Mix.Project\n  def project, do: [app: :dep]\nend\n")
        add("deps_src/dep2/lib/dep2.ex")
        assertDoesntContain(reachedPaths(mixExs), "/src/deps_src/dep2")

        WriteAction.run<Throwable> {
            VfsUtil.saveText(
                dep,
                "defmodule Dep.MixProject do\n  use Mix.Project\n  def project, do: [app: :dep, deps: deps()]\n" +
                    "  defp deps, do: [{:dep2, path: \"../dep2\"}]\nend\n",
            )
        }
        PsiDocumentManager.getInstance(project).commitAllDocuments()

        assertContainsElements(reachedPaths(mixExs), "/src/deps_src/dep", "/src/deps_src/dep2")
    }

    fun testReachedFollowsAnEditMakingItAnAppOfAnUmbrellaThatDoesntPrune() {
        val umbrella = add("mix.exs", UMBRELLA_OF_B)
        val mixExs = add("apps/a/mix.exs", "defmodule A.MixProject do\n  use Mix.Project\n  def project, do: [app: :a]\nend\n")
        add("apps/b/mix.exs", "defmodule B.MixProject do\n  use Mix.Project\n  def project, do: [app: :b]\nend\n")
        assertEquals(listOf("/src/apps/a"), reachedPaths(mixExs))

        WriteAction.run<Throwable> { VfsUtil.saveText(umbrella, UMBRELLA_OF_B.replace("apps: [:b]", "apps: [:a, :b], prune_code_paths: false")) }
        PsiDocumentManager.getInstance(project).commitAllDocuments()

        assertNull(CompiledFiles.reached(mixExs, project).folders)
    }

    /** An umbrella app, its `app:` written as [app] after [attribute], whose `elixirc_paths:` can't be read. */
    private fun appOfTheUmbrella(attribute: String, app: String) =
        "defmodule App.MixProject do\n  use Mix.Project\n  $attribute\n" +
            "  def project, do: [app: $app, build_path: \"../../_build\", deps_path: \"../../deps\", elixirc_paths: Paths.all()]\nend\n"

    private fun reachedPaths(mixExs: VirtualFile): List<String> = checkNotNull(CompiledFiles.reached(mixExs, project).folders).map { it.path }

    /** A `shop` project whose `deps:` is `deps()`, giving [deps]. */
    private fun withDeps(deps: String) =
        "defmodule Shop.MixProject do\n  use Mix.Project\n  def project, do: [app: :shop, deps: deps()]\n  defp deps, do: $deps\nend\n"

    private fun add(path: String, text: String = "defmodule A do\nend\n"): VirtualFile = myFixture.addFileToProject(path, text).virtualFile

    private fun of(file: VirtualFile): Compilation =
        MixExs.compiling(file, project)?.let { CompiledFiles.of(file, it, project) } ?: Compilation.UNKNOWN

    /** A project whose `elixirc_paths(_)` gives [paths]. */
    private fun mixExs(paths: String) =
        "defmodule Shop.MixProject do\n  use Mix.Project\n  def project, do: [app: :shop, elixirc_paths: elixirc_paths(Mix.env())]\n" +
            "  defp elixirc_paths(_), do: $paths\nend\n"
}

private const val MIX_EXS =
    "defmodule Shop.MixProject do\n  use Mix.Project\n  def project, do: [app: :shop, elixirc_paths: elixirc_paths(Mix.env())]\n" +
        "  defp elixirc_paths(:test), do: [\"lib\", \"test/support\"]\n  defp elixirc_paths(_), do: [\"lib\"]\nend\n"

/** An umbrella whose apps under `apps` are `:b` alone. */
private const val UMBRELLA_OF_B = "defmodule Umb.MixProject do\n  use Mix.Project\n  def project, do: [apps_path: \"apps\", apps: [:b]]\nend\n"
