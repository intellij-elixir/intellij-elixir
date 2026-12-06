package org.elixir_lang.run.script

import com.intellij.psi.PsiFile
import com.intellij.psi.PsiFileFactory
import org.elixir_lang.ElixirLanguage
import org.elixir_lang.PlatformTestCase

class EntriesTest : PlatformTestCase() {
    fun testAScriptInAMixProjectGetsMixRunElixirAndIExMixRun() {
        mixExs("[app: :my_app]")

        assertMixRunElixirAndIExMixRun("scripts/my_script.exs")
    }

    fun testSeedsGetThreeEntries() {
        mixExs("[app: :my_app]")

        assertMixRunElixirAndIExMixRun("priv/repo/seeds.exs")
    }

    fun testADotIExInTheProjectRootGetsIExMixDotIEx() {
        mixExs("[app: :my_app]")

        assertNames(setOf("IEx Mix --dot-iex .iex.exs"), script(".iex.exs"))
    }

    fun testADotIExInAFolderGetsIExMixDotIEx() {
        mixExs("[app: :my_app]")

        assertNames(setOf("IEx Mix --dot-iex rel/overlays/.iex.exs"), script("rel/overlays/.iex.exs"))
    }

    fun testAScriptOutsideAMixProjectGetsElixir() {
        assertKinds(setOf(Entry.Kind.ELIXIR), script("scripts/my_script.exs"))
    }

    fun testADotIExOutsideAMixProjectGetsIExDotIEx() {
        assertKinds(setOf(Entry.Kind.IEX_DOT_IEX), script("rel/.iex.exs"))
    }

    fun testMixExsGetsNone() {
        assertNone(mixExs("[app: :my_app]"))
    }

    fun testTheConfigFilesGetNone() {
        mixExs("[app: :my_app]")

        assertNone(script("config/config.exs"))
        assertNone(script("config/runtime.exs"))
        assertNone(script("config/dev.exs"))
    }

    fun testAFileInACustomConfigFolderGetsNone() {
        mixExs("[app: :my_app, config_path: \"conf/config.exs\"]")

        assertNone(script("conf/prod.exs"))
    }

    fun testTheRootConfigOfAnUmbrellaChildGetsNone() {
        mixExs("[app: :child, config_path: \"../../config/config.exs\"]", "apps/child/mix.exs")

        assertNone(script("config/x.exs"))
    }

    fun testFormatterFilesGetNone() {
        mixExs("[app: :my_app]")

        assertNone(script(".formatter.exs"))
        assertNone(script("lib/nested/.formatter.exs"))
    }

    fun testATestHelperInTheTestFolderGetsNone() {
        mixExs("[app: :my_app]")

        assertNone(script("test/test_helper.exs"))
    }

    fun testATestHelperInAWrittenTestPathGetsNone() {
        mixExs("[app: :my_app, test_paths: [\"integration\"]]")

        assertNone(script("integration/test_helper.exs"))
    }

    fun testTestAndSpecFilesAndSourcesGetNone() {
        mixExs("[app: :my_app]")

        assertNone(script("test/a_test.exs"))
        assertNone(script("spec/a_spec.exs"))
        assertNone(script("lib/a.ex"))
    }

    fun testAFileWithoutAVirtualFileGetsNone() {
        val file = PsiFileFactory.getInstance(project)
            .createFileFromText("a.exs", ElixirLanguage, "IO.puts(1)\n", false, false)
        assertNull(file.virtualFile)

        assertNone(file)
    }

    fun testOtherToolsConfigsKeepTheirEntries() {
        mixExs("[app: :my_app]")

        assertMixRunElixirAndIExMixRun(".credo.exs")
    }

    fun testATestHelperOutsideATestPathKeepsItsEntries() {
        mixExs("[app: :my_app]")

        assertMixRunElixirAndIExMixRun("scripts/test_helper.exs")
    }

    /** `mix run -task.exs` reads the name as options, so the path says it is a path. */
    fun testAScriptNamedLikeAnOptionIsGivenAsAPath() {
        mixExs("[app: :my_app]")

        assertEquals(setOf("./-task.exs"), entries(script("-task.exs")).map { it.path }.toSet())
    }

    /** An unreadable `config_path:` leaves nothing out. */
    fun testAnUnknownConfigPathKeepsEntries() {
        mixExs("[app: :my_app, config_path: path()]")

        assertMixRunElixirAndIExMixRun("config/x.exs")
    }

    /** An unreadable `test_paths:` leaves nothing out. */
    fun testAnUnknownTestPathsKeepsEntries() {
        mixExs("[app: :my_app, test_paths: paths()]")

        assertMixRunElixirAndIExMixRun("test/test_helper.exs")
    }

    private fun mixExs(keywords: String, path: String = "mix.exs"): PsiFile =
        myFixture.addFileToProject(
            path,
            "defmodule MixProject do\n  use Mix.Project\n\n  def project do\n    $keywords\n  end\nend\n"
        )

    private fun script(path: String): PsiFile = myFixture.addFileToProject(path, "IO.puts(1)\n")

    /** [path] in a Mix project gets `Mix run`, `Elixir` and `IEx Mix run` entries named by it. */
    private fun assertMixRunElixirAndIExMixRun(path: String) {
        assertNames(setOf("Mix run $path", "Elixir $path", "IEx Mix run $path"), script(path))
    }

    private fun assertNames(expected: Set<String>, file: PsiFile) {
        assertEquals(expected, entries(file).map { it.name }.toSet())
    }

    /** Where there is no `mix.exs`, the light fixture's project folder isn't above its files, so only the kinds are pinned. */
    private fun assertKinds(expected: Set<Entry.Kind>, file: PsiFile) {
        assertEquals(expected, entries(file).map { it.kind }.toSet())
    }

    private fun assertNone(file: PsiFile) {
        assertEquals(emptyList<String>(), entries(file).map { it.name })
    }
}
