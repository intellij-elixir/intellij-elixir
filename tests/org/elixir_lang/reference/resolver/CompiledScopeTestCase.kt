package org.elixir_lang.reference.resolver

import com.intellij.openapi.application.WriteAction
import com.intellij.openapi.projectRoots.Sdk
import com.intellij.openapi.roots.ModuleRootModificationUtil
import com.intellij.testFramework.IndexingTestUtil
import org.elixir_lang.expander.LegSdkFixtureTestCase
import org.elixir_lang.inspection.UnresolvableModuleQualifier
import org.elixir_lang.mix.sync.MixSyncTestHelpers
import org.elixir_lang.model.psi.config.caret
import java.io.File
import java.io.IOException

/** A Mix project `shop` on disk, with `Shop.Order` and `Shop.Cart` under `lib` and a migration under `priv`. */
abstract class CompiledScopeTestCase : LegSdkFixtureTestCase() {
    override fun setUpSdk(sdk: Sdk) {
        myFixture.enableInspections(UnresolvableModuleQualifier::class.java)
        add("lib/shop/order.ex", "defmodule Shop.Order do\n  def new, do: 1\nend\n")
        add("lib/shop/cart.ex", "defmodule Shop.Cart do\n  def new, do: 1\nend\n")
        add(MIGRATION, "defmodule Shop.Repo.Migrations.CreateX do\n  def change, do: :ok\nend\n")
    }

    /**
     * A project whose `mix.exs` is [mixExs], with [sources] marked Sources and `test` Test Sources, as a Mix project's
     * folders are marked.
     */
    protected fun shop(mixExs: String, sources: List<String> = listOf("lib")) {
        add("mix.exs", mixExs)
        // The `mix.exs` starts a sync of the project's dependencies, whose write would cancel a resolve under way.
        MixSyncTestHelpers.awaitMixDepsSyncs(project)
        ModuleRootModificationUtil.updateModel(module) { model ->
            val entry = model.contentEntries.single()
            entry.clearSourceFolders()
            sources.forEach { entry.addSourceFolder("${entry.url}/$it", false) }
            entry.addSourceFolder("${entry.url}/test", true)
        }
        IndexingTestUtil.waitUntilIndexesAreReady(project)
    }

    protected fun add(path: String, text: String) {
        myFixture.addFileToProject(path, text)
        IndexingTestUtil.waitUntilIndexesAreReady(project)
    }

    /** The compiled module `Guards`, in the folder [ebin]. */
    protected fun addGuardsBeam(ebin: String) {
        val beam = myFixture.tempDirFixture.createFile("$ebin/Elixir.Guards.beam")
        val bytes = File("testData/org/elixir_lang/beam/compiled_guard/ebin/Elixir.Guards.beam").readBytes()
        WriteAction.runAndWait<IOException> { beam.setBinaryContent(bytes) }
        IndexingTestUtil.waitUntilIndexesAreReady(project)
    }

    /** Where Go to Declaration at [marked] in [path] lands. */
    protected fun destinations(path: String, marked: String): String {
        myFixture.caret(path, marked)

        return destinationsAtCaret(::place)
    }

    /** The names basic completion offers after `Shop.` in a file under `lib`. */
    protected fun offeredAfterShop(): List<String> {
        add(OFFER, "defmodule Offer do\n  def offered, do: Shop.\nend\n")
        myFixture.caret(OFFER, "Shop.<caret>")
        myFixture.completeBasic()

        return checkNotNull(myFixture.lookupElementStrings) { "one name inserted: ${myFixture.editor.document.text}" }
    }

    /** The modules `UnresolvableModuleQualifier` reports in [path]. */
    protected fun reports(path: String): List<String> {
        myFixture.configureFromTempProjectFile(path)

        return myFixture.doHighlighting().filter { it.inspectionToolId == "UnresolvableModuleQualifier" }.map { it.text }
    }

    protected fun mixExs(paths: String) =
        "defmodule Shop.MixProject do\n  use Mix.Project\n  def project, do: [app: :shop, elixirc_paths: elixirc_paths(Mix.env())]\n" +
            "  defp elixirc_paths(_), do: $paths\nend\n"

    protected companion object {
        const val SHOP = "lib/shop.ex"
        const val OFFER = "lib/offer.ex"
        const val SEEDS = "priv/repo/seeds.exs"
        const val TEST = "test/shop_test.exs"
        const val DEP = "deps/dep/lib/dep.ex"
        const val MIGRATION = "priv/repo/migrations/create_x.exs"
        const val MIX_EXS =
            "defmodule Shop.MixProject do\n  use Mix.Project\n  def project, do: [app: :shop, elixirc_paths: elixirc_paths(Mix.env())]\n" +
                "  defp elixirc_paths(:test), do: [\"lib\", \"test/support\"]\n  defp elixirc_paths(_), do: [\"lib\"]\nend\n"
    }
}
