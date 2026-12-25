package org.elixir_lang.mix

import com.intellij.openapi.roots.CompilerModuleExtension
import com.intellij.openapi.roots.ModuleRootManager
import com.intellij.openapi.roots.ModuleRootModificationUtil
import org.elixir_lang.PlatformTestCase
import org.elixir_lang.mix.project.FolderMark
import org.elixir_lang.mix.project.mixExsCalling
import org.elixir_lang.mix.project.mixExsReturning
import org.elixir_lang.mix.project.phoenixMixExs

/**
 * Covers what [Project.addFolders] configures: the folder marks Mix's own paths give, and what it sets beyond them.
 */
class ProjectAddFoldersTest : PlatformTestCase() {

    /**
     * An Elixir module must not exclude IntelliJ's compiler output: Elixir compiles to `_build`, and
     * the plugin's own project converter exists to strip `<exclude-output/>` from `ELIXIR_MODULE`s -
     * so a module that keeps the flag is offered for "conversion" every time its project is opened.
     *
     * `JavaSettingsSerializer.saveJavaSettings` writes the tag when this property is true, and also
     * when a module has no Java settings at all, which is why [Project.addFolders] sets it rather
     * than leaving it alone.
     */
    fun testDoesNotExcludeCompilerOutput() {
        val root = myFixture.tempDirFixture.findOrCreateDir("mix_app")

        ModuleRootModificationUtil.updateModel(module) { model ->
            // Mirrors JavaModuleBuilder.setupRootModel, which turns this on before
            // ElixirModuleBuilder gets to call addFolders.
            model.getModuleExtension(CompilerModuleExtension::class.java).isExcludeOutput = true

            Project.addFolders(model, root)
        }

        assertFalse(
            "addFolders must clear exclude-output, or every project the plugin creates is offered" +
                    " for conversion when it is next opened",
            ModuleRootManager.getInstance(module)
                .getModuleExtension(CompilerModuleExtension::class.java)
                .isExcludeOutput
        )
    }

    fun testAFolderElixircPathsNamesIsMarkedSources() {
        val marks = marks(mixExsReturning("[app: :a, elixirc_paths: [\"lib\", \"dev\"]]"), "lib", "dev")

        assertEquals(FolderMark.SOURCES, marks["dev"])
        assertEquals(FolderMark.SOURCES, marks["lib"])
    }

    /** Mix compiles `support` only in the test env, which is what Test Sources means. */
    fun testAFolderOnlyTheTestEnvNamesIsMarkedTestSources() {
        val marks = marks(
            mixExsCalling(
                "elixirc_paths: elixirc_paths(Mix.env())",
                "defp elixirc_paths(:test), do: [\"lib\", \"support\"]\n  defp elixirc_paths(_), do: [\"lib\"]",
            ),
            "lib",
            "support",
        )

        assertEquals(FolderMark.TEST_SOURCES, marks["support"])
        assertEquals(FolderMark.SOURCES, marks["lib"])
    }

    /** Mix compiles every `.ex` under `lib` in every env, `lib/support` included, whichever clause also names it. */
    fun testAFolderTheTestEnvNamesUnderACompiledOneIsNotMarkedTestSources() {
        val marks = marks(
            mixExsCalling(
                "elixirc_paths: elixirc_paths(Mix.env())",
                "defp elixirc_paths(:test), do: [\"lib\", \"lib/support\"]\n  defp elixirc_paths(_), do: [\"lib\"]",
            ),
            "lib/support",
        )

        assertNull(marks["lib/support"])
        assertEquals(FolderMark.SOURCES, marks["lib"])
    }

    /** Compiling `lib` reaches no hidden folder, so Mix compiles `lib/.support` only where the test env names it. */
    fun testAHiddenFolderTheTestEnvNamesUnderACompiledOneIsMarkedTestSources() {
        val marks = marks(
            mixExsCalling(
                "elixirc_paths: elixirc_paths(Mix.env())",
                "defp elixirc_paths(:test), do: [\"lib\", \"lib/.support\"]\n  defp elixirc_paths(_), do: [\"lib\"]",
            ),
            "lib/.support",
        )

        assertEquals(FolderMark.TEST_SOURCES, marks["lib/.support"])
        assertEquals(FolderMark.SOURCES, marks["lib"])
    }

    /** Everything under a Test Sources folder is test source already. */
    fun testTestSupportInTestIsNotMarkedAgain() {
        val marks = marks(phoenixMixExs(), "lib", "test/support")

        assertNull(marks["test/support"])
        assertEquals(FolderMark.TEST_SOURCES, marks["test"])
        assertEquals(FolderMark.SOURCES, marks["lib"])
    }

    fun testTestSupportIsMarkedWhereTestIsNot() {
        val marks = marks(phoenixMixExs("test_paths: [\"spec\"]"), "lib", "spec", "test/support")

        assertEquals(FolderMark.TEST_SOURCES, marks["test/support"])
        assertNull(marks["test"])
        assertEquals(FolderMark.TEST_SOURCES, marks["spec"])
    }

    fun testTestSupportDevCompilesIsMarkedSources() {
        val marks = marks(
            mixExsCalling(
                "elixirc_paths: elixirc_paths(Mix.env())",
                "defp elixirc_paths(env) when env in [:dev, :test], do: [\"lib\", \"test/support\"]\n  defp elixirc_paths(_), do: [\"lib\"]",
            ),
            "lib",
            "test/support",
        )

        assertEquals(FolderMark.SOURCES, marks["test/support"])
        assertEquals(FolderMark.TEST_SOURCES, marks["test"])
    }

    fun testAFolderAHelperGivenTheEnvNamesOnlyForTestIsMarkedTestSources() {
        val marks = marks(
            mixExsCalling(
                "elixirc_paths: elixirc_paths(Mix.env())",
                "defp elixirc_paths(env), do: paths(env)\n" +
                    "  defp paths(:test), do: [\"lib\", \"support\"]\n  defp paths(_), do: [\"lib\"]",
            ),
            "lib",
            "support",
        )

        assertEquals(FolderMark.TEST_SOURCES, marks["support"])
        assertEquals(FolderMark.SOURCES, marks["lib"])
    }

    fun testTestPathsAreMarkedTestSources() {
        val marks = marks(mixExsReturning("[app: :a, test_paths: [\"integration\"]]"), "lib", "integration", "test")

        assertEquals(FolderMark.TEST_SOURCES, marks["integration"])
        assertNull("`test_paths:` names no `test`", marks["test"])
    }

    fun testTestPathsThroughAnEnvClauseAreMarked() {
        val marks = marks(
            mixExsCalling(
                "test_paths: test_paths(Mix.env())",
                "defp test_paths(:integration), do: [\"integration\"]\n  defp test_paths(_), do: [\"test\"]",
            ),
            "lib",
            "integration",
            "test",
        )

        assertEquals(FolderMark.TEST_SOURCES, marks["integration"])
        assertEquals(FolderMark.TEST_SOURCES, marks["test"])
    }

    fun testTheProjectFolderElixircPathsNamesIsMarkedSources() {
        val marks = marks(mixExsReturning("[app: :a, elixirc_paths: [\".\"]]"), "lib", "test")

        assertEquals(FolderMark.SOURCES, marks[""])
        assertEquals(FolderMark.TEST_SOURCES, marks["test"])
    }

    fun testTheProjectFolderTestPathsNamesIsMarkedTestSources() {
        val marks = marks(mixExsReturning("[app: :a, test_paths: [\".\"]]"), "lib")

        assertEquals(FolderMark.TEST_SOURCES, marks[""])
        assertEquals(FolderMark.SOURCES, marks["lib"])
    }

    /** A file Mix compiles because its path names it is compiled all the same, but a mark is for a folder. */
    fun testAFileElixircPathsNamesIsNotMarked() {
        val root = mixApp(mixExsReturning("[app: :a, elixirc_paths: [\"lib\", \"tools/gen.ex\"]]"), "lib", "tools")
        myFixture.tempDirFixture.createFile("${root.name}/tools/gen.ex", "defmodule Gen do\nend\n")
        val marks = marksOf(root)

        assertNull(marks["tools/gen.ex"])
        assertNull(marks["tools"])
        assertEquals(FolderMark.SOURCES, marks["lib"])
    }

    /** With Mix's paths known, a folder Mix doesn't compile isn't marked for its name alone. */
    fun testWebIsNotMarkedWhenPathsAreKnown() {
        val marks = marks(mixExsReturning("[app: :a]"), "lib", "web", "spec", "test")

        assertNull(marks["web"])
        assertNull(marks["spec"])
        assertEquals(FolderMark.SOURCES, marks["lib"])
        assertEquals(FolderMark.TEST_SOURCES, marks["test"])
    }

    /** An umbrella root compiles and tests nothing of its own: each app does, in its own folder. */
    fun testAnUmbrellaRootIsMarkedExcludedOnly() {
        val marks = marks(mixExsReturning("[apps_path: \"apps\"]"), "apps", "lib", "test")

        assertEquals(emptyList<String>(), marks.filterValues { it != FolderMark.EXCLUDED }.keys.toList())
        assertEquals(FolderMark.EXCLUDED, marks["deps"])
    }

    fun testUnknownPathsKeepTheTable() {
        val marks = marks(mixExsReturning("[app: :a, elixirc_paths: Paths.all()]"), "lib", "web", "spec", "test")

        assertEquals(FolderMark.SOURCES, marks["lib"])
        assertEquals(FolderMark.SOURCES, marks["web"])
        assertEquals(FolderMark.TEST_SOURCES, marks["spec"])
        assertEquals(FolderMark.TEST_SOURCES, marks["test"])
    }

    /** The marks [Project.addFolders] gives a Mix project whose `mix.exs` is [mixExs], with [folders] on disk. */
    private fun marks(mixExs: String, vararg folders: String): Map<String, FolderMark> = marksOf(mixApp(mixExs, *folders))

    private fun mixApp(mixExs: String, vararg folders: String): com.intellij.openapi.vfs.VirtualFile {
        val name = "mix_app_${getTestName(true)}"
        val root = myFixture.tempDirFixture.findOrCreateDir(name)
        myFixture.tempDirFixture.createFile("$name/mix.exs", mixExs)
        folders.forEach { myFixture.tempDirFixture.findOrCreateDir("$name/$it") }

        return root
    }

    /** Each folder [Project.addFolders] marks under [root], by its path relative to it, in a model left uncommitted. */
    private fun marksOf(root: com.intellij.openapi.vfs.VirtualFile): Map<String, FolderMark> {
        val model = ModuleRootManager.getInstance(module).modifiableModel

        try {
            Project.addFolders(model, root)
            val entry = model.contentEntries.single { it.url == root.url }
            val relative = { url: String -> url.removePrefix(root.url).removePrefix("/") }

            return entry.sourceFolders.associate { relative(it.url) to if (it.isTestSource) FolderMark.TEST_SOURCES else FolderMark.SOURCES } +
                entry.excludeFolderUrls.associate { relative(it) to FolderMark.EXCLUDED }
        } finally {
            model.dispose()
        }
    }
}
