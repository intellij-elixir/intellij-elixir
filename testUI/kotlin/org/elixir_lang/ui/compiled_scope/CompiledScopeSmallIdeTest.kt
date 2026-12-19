package org.elixir_lang.ui.compiled_scope

import org.elixir_lang.ui.code_intelligence.FeatureProbes
import org.elixir_lang.ui.sdk_choice.HUB
import org.elixir_lang.ui.sdk_choice.RowsTable
import org.elixir_lang.ui.sdk_choice.StagedModule
import org.elixir_lang.ui.sdk_choice.moduleIml
import org.elixir_lang.ui.sdk_choice.openStaged
import org.elixir_lang.ui.sdk_choice.row
import org.elixir_lang.ui.sdk_choice.stageModules
import org.elixir_lang.ui.sdk_settings.Rows
import org.elixir_lang.ui.sdk_settings.launchPyCharm
import org.junit.jupiter.api.Test

/**
 * On PyCharm, where a module's `.iml` lists only `lib` as a source folder, the project's `mix.exs` decides what is
 * compiled: completion after `Shop.` offers a module under a `test/support` path that `elixirc_paths` names for the test
 * environment, and none from `priv/repo/migrations`, which no path names.
 */
class CompiledScopeSmallIdeTest {
    private val rows = Rows()

    @Test
    fun `completion offers test support modules and no migrations`() {
        val module = StagedModule(HUB, "", moduleIml("PYTHON_MODULE", """<configuration sdkName="${RowsTable.NEW}" />"""))
        launchPyCharm("CompiledScopeSmallIdeTest", configure = { RowsTable.seed(it) }) { _ ->
            val project = stageModules(HUB, listOf(module), files = FILES)
            openStaged(project)
            row(rows, OFFERS) {
                val offered = FeatureProbes(this).completion(SHOP, MARKER, "  Shop.").toString().lines()
                rows.check(OFFERS, "offers Fixtures from test/support: $offered", "Fixtures" in offered)
                rows.check(OFFERS, "offers Order from lib: $offered", "Order" in offered)
                rows.check(OFFERS, "offers nothing from priv/repo/migrations: $offered", offered.none { it.startsWith("Repo") })
            }
        }
        rows.assertAllHeld()
    }

    private companion object {
        const val OFFERS = "completion offers test/support and lib, not priv"
        const val SHOP = "lib/shop.ex"

        /** The caret goes after this line of `lib/shop.ex`, inside its module. */
        const val MARKER = "defmodule Shop do\n"

        val FILES = mapOf(
            "mix.exs" to """
                defmodule Shop.MixProject do
                  use Mix.Project
                  def project, do: [app: :shop, elixirc_paths: elixirc_paths(Mix.env())]
                  defp elixirc_paths(:test), do: ["lib", "test/support"]
                  defp elixirc_paths(_), do: ["lib"]
                end
            """.trimIndent(),
            SHOP to "defmodule Shop do\nend",
            "lib/shop/order.ex" to "defmodule Shop.Order do\n  def new, do: 1\nend",
            "test/support/fixtures.ex" to "defmodule Shop.Fixtures do\n  def order, do: 1\nend",
            "priv/repo/migrations/create_x.exs" to "defmodule Shop.Repo.Migrations.CreateX do\n  def change, do: :ok\nend",
        )
    }
}
