package org.elixir_lang.code_insight.completion

import com.intellij.openapi.roots.ModuleRootModificationUtil
import com.intellij.testFramework.IndexingTestUtil
import org.elixir_lang.declaration.ExpanderSettingTestCase
import org.elixir_lang.mix.sync.MixSyncTestHelpers
import org.elixir_lang.model.psi.config.caret

/** At a struct's name in a file Mix compiles, completion offers only the structs of projects its code reaches. */
class CompiledStructNameCompletionTest : ExpanderSettingTestCase() {
    fun testANestedProjectsStructIsNotOffered() = onTheWalk(::assertANestedProjectsStructIsNotOffered)

    fun testANestedProjectsStructIsNotOfferedWithTheExpanderOn() = withTheExpanderOn(::assertANestedProjectsStructIsNotOffered)

    fun testAStructOfAnAppNotDeclaredIsNotOffered() = onTheWalk(::assertAStructOfAnAppNotDeclaredIsNotOffered)

    fun testAStructOfAnAppNotDeclaredIsNotOfferedWithTheExpanderOn() =
        withTheExpanderOn(::assertAStructOfAnAppNotDeclaredIsNotOffered)

    private fun assertANestedProjectsStructIsNotOffered() {
        add("mix.exs", mixProject("app: :shop"))
        sources("lib", "fixtures")
        add("fixtures/other/mix.exs", mixProject("app: :other"))

        assertOnlyOwnStructsAreOffered(own = "lib", other = "fixtures/other/lib")
    }

    private fun assertAStructOfAnAppNotDeclaredIsNotOffered() {
        add("mix.exs", mixProject("apps_path: \"apps\""))
        add("apps/a/mix.exs", mixProject("app: :a"))
        add("apps/b/mix.exs", mixProject("app: :b"))
        sources("apps/a/lib", "apps/b/lib")

        assertOnlyOwnStructsAreOffered(own = "apps/a/lib", other = "apps/b/lib")
    }

    private fun assertOnlyOwnStructsAreOffered(own: String, other: String) {
        add("$own/zone.ex", "defmodule Zone do\n  defstruct [:a]\nend\n")
        add("$own/ztwo.ex", "defmodule Ztwo do\n  defstruct [:a]\nend\n")
        add("$other/zother.ex", "defmodule Zother do\n  defstruct [:a]\nend\n")
        add("$own/a.ex", "defmodule A do\n  def f, do: %Z\nend\n")
        myFixture.caret("$own/a.ex", "%Z<caret>")

        assertSameElements(myFixture.shownLookupStrings().filter { it.startsWith("Z") }, "Zone", "Ztwo")
    }

    private fun mixProject(keywords: String) = "defmodule P.MixProject do\n  use Mix.Project\n  def project, do: [$keywords]\nend\n"

    private fun sources(vararg folders: String) {
        // The `mix.exs` starts a sync of the project's dependencies, whose write would cancel a completion under way.
        MixSyncTestHelpers.awaitMixDepsSyncs(project)
        ModuleRootModificationUtil.updateModel(module) { model ->
            val entry = model.contentEntries.single()
            entry.clearSourceFolders()
            folders.forEach { entry.addSourceFolder("${entry.url}/$it", false) }
        }
        IndexingTestUtil.waitUntilIndexesAreReady(project)
    }

    private fun add(path: String, text: String) {
        myFixture.addFileToProject(path, text)
        IndexingTestUtil.waitUntilIndexesAreReady(project)
    }
}
