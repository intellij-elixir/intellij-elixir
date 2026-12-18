package org.elixir_lang.mix

import com.intellij.openapi.application.WriteAction
import com.intellij.openapi.util.SystemInfoRt
import com.intellij.openapi.vfs.VirtualFile
import org.elixir_lang.PlatformTestCase
import org.elixir_lang.mix.CompiledFiles.Compilation
import org.junit.Assume.assumeTrue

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
        add("mix.exs", "defmodule Umbrella.MixProject do\n  use Mix.Project\n  def project, do: [apps_path: \"apps\"]\nend\n")
        add("apps/a/mix.exs", MIX_EXS)

        assertEquals(Compilation.NOT_COMPILED, of(add("lib/root.ex")))
        assertEquals(Compilation.COMPILED, of(add("apps/a/lib/a.ex")))
    }

    /** A file in a `_build` is read by the paths of the app whose build holds it, not by the umbrella root's. */
    fun testAFileInAnUmbrellaAppsBuildIsReadByThatAppsPaths() {
        add("mix.exs", "defmodule Umbrella.MixProject do\n  use Mix.Project\n  def project, do: [apps_path: \"apps\"]\nend\n")
        add(
            "apps/a/mix.exs",
            "defmodule A.MixProject do\n  use Mix.Project\n" +
                "  def project, do: [app: :a, build_path: \"../../_build\", deps_path: \"../../deps\", elixirc_paths: Paths.all()]\nend\n",
        )

        assertEquals(Compilation.UNKNOWN, of(add("_build/dev/lib/a/priv/x.ex")))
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

    /** A path names the folder spelled as it is where case matters, as on Linux, macOS's case-sensitive volumes and WSL. */
    fun testAPathDifferingFromAFolderOnlyInCaseNamesNoFolderWhereCaseMatters() {
        assumeTrue(SystemInfoRt.isFileSystemCaseSensitive)
        add("mix.exs", mixExs("[\"Lib\"]"))

        assertEquals(Compilation.NOT_COMPILED, of(add("lib/a.ex")))
    }

    private fun add(path: String, text: String = "defmodule A do\nend\n"): VirtualFile = myFixture.addFileToProject(path, text).virtualFile

    private fun of(file: VirtualFile): Compilation = CompiledFiles.of(file, project)

    /** A project whose `elixirc_paths(_)` gives [paths]. */
    private fun mixExs(paths: String) =
        "defmodule Shop.MixProject do\n  use Mix.Project\n  def project, do: [app: :shop, elixirc_paths: elixirc_paths(Mix.env())]\n" +
            "  defp elixirc_paths(_), do: $paths\nend\n"
}

private const val MIX_EXS =
    "defmodule Shop.MixProject do\n  use Mix.Project\n  def project, do: [app: :shop, elixirc_paths: elixirc_paths(Mix.env())]\n" +
        "  defp elixirc_paths(:test), do: [\"lib\", \"test/support\"]\n  defp elixirc_paths(_), do: [\"lib\"]\nend\n"
