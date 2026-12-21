package org.elixir_lang.reference.resolver

/**
 * Code in a file Mix compiles reaches only modules defined in files Mix compiles, whatever the folder marks say; a file
 * Mix doesn't compile, a dependency's, and one under paths that can't be read keep the source folders' scope.
 */
class CompiledScopeTest : CompiledScopeTestCase() {
    fun testCompiledCodeDoesNotResolveAModuleInPriv() {
        shop(MIX_EXS, sources = listOf("lib", "priv"))
        add(SHOP, "defmodule Shop do\n  def migrate, do: Shop.Repo.Migrations.CreateX.change()\nend\n")

        assertEquals("none", destinations(SHOP, "Shop.Repo.Migrations.Create<caret>X"))
    }

    fun testCompiledCodeIsNotOfferedAModuleInPriv() {
        shop(MIX_EXS, sources = listOf("lib", "priv"))

        val offered = offeredAfterShop()
        assertContainsElements(offered, "Order", "Cart")
        assertEmpty(offered.filter { it.startsWith("Repo") })
    }

    fun testCompiledCodeReportsAModuleInPrivUnresolved() {
        shop(MIX_EXS, sources = listOf("lib", "priv"))
        add(SHOP, "defmodule Shop do\n  def migrate, do: Shop.Repo.Migrations.CreateX.change()\nend\n")

        assertEquals(listOf("Shop.Repo.Migrations.CreateX"), reports(SHOP))
    }

    /** `dev` is no source folder, but Mix compiles it. */
    fun testCompiledCodeResolvesAModuleInAFolderElixircPathsNames() {
        shop(mixExs("[\"lib\", \"dev\"]"))
        add("dev/dev.ex", "defmodule Shop.Dev do\n  def hello, do: 1\nend\n")
        add(SHOP, "defmodule Shop do\n  def dev, do: Shop.Dev.hello()\nend\n")

        assertEquals("dev/dev.ex:1", destinations(SHOP, "Shop.D<caret>ev.hello"))
    }

    /** `test/support` is under the test source folder, but Mix compiles it for the test env. */
    fun testCompiledCodeResolvesAndIsOfferedAModuleInTestSupport() {
        shop(MIX_EXS)
        add("test/support/fixtures.ex", "defmodule Shop.Fixtures do\n  def order, do: 1\nend\n")
        add(SHOP, "defmodule Shop do\n  def fixture, do: Shop.Fixtures.order()\nend\n")

        assertEquals("test/support/fixtures.ex:1", destinations(SHOP, "Shop.Fix<caret>tures.order"))
        assertContainsElements(offeredAfterShop(), "Fixtures", "Order")
    }

    /** Mix compiles only `.ex` files under a folder it names. */
    fun testCompiledCodeDoesNotResolveAModuleInAnExsUnderLib() {
        shop(MIX_EXS)
        add("lib/seeds.exs", "defmodule Shop.Seeds do\n  def run, do: 1\nend\n")
        add(SHOP, "defmodule Shop do\n  def seed, do: Shop.Seeds.run()\nend\n")

        assertEquals("none", destinations(SHOP, "Shop.See<caret>ds.run"))
    }

    /** A project nested in the app's tree, outside its `elixirc_paths`, is compiled only by its own `mix compile`. */
    fun testCompiledCodeDoesNotReachAModuleANestedProjectCompiles() {
        shop(MIX_EXS)
        add("test/fixtures/other/mix.exs", "defmodule Other.MixProject do\n  use Mix.Project\n  def project, do: [app: :other]\nend\n")
        add("test/fixtures/other/lib/other.ex", "defmodule Shop.Other do\n  def new, do: 1\nend\n")
        add(SHOP, "defmodule Shop do\n  def other, do: Shop.Other.new()\nend\n")

        assertEquals("none", destinations(SHOP, "Shop.Oth<caret>er.new"))
        assertDoesntContain(offeredAfterShop(), "Other")
    }

    /** Mix compiles every `.ex` under `lib`, one under a nested `mix.exs` whose own paths don't name it too. */
    fun testCompiledCodeResolvesAModuleUnderANestedMixExsInLib() {
        shop(MIX_EXS)
        add("lib/nested/mix.exs", "defmodule Nested.MixProject do\n  use Mix.Project\n  def project, do: [app: :nested]\nend\n")
        add("lib/nested/r.ex", "defmodule Shop.Nested do\n  def new, do: 1\nend\n")
        add(SHOP, "defmodule Shop do\n  def nested, do: Shop.Nested.new()\nend\n")

        assertEquals("lib/nested/r.ex:1", destinations(SHOP, "Shop.Nes<caret>ted.new"))
    }

    /** `inner(Mix.env())` under `outer(:dev)` runs only in `:dev`, so `inner(:test)`'s `tools` is never compiled. */
    fun testCompiledCodeDoesNotReachAFolderOnlyAClauseForAnotherEnvNames() = assertToolsUnreached(
        "outer(Mix.env())",
        "defp outer(:dev), do: inner(Mix.env())\n  defp outer(_), do: [\"lib\"]\n" +
            "  defp inner(:test), do: [\"tools\"]\n  defp inner(_), do: [\"lib\"]",
    )

    fun testCompiledCodeDoesNotReachAFolderOnlyAClauseAfterOneEveryArgumentMatchesNames() = assertToolsUnreached(
        "paths(:dev, :local)",
        "defp paths(:dev, _), do: [\"lib\"]\n  defp paths(_, _), do: [\"tools\"]",
    )

    fun testCompiledCodeDoesNotReachAFolderOnlyAClauseAnArgumentRulesOutNames() = assertToolsUnreached(
        "paths(:dev, :local)",
        "defp paths(_, :remote), do: [\"tools\"]\n  defp paths(_, _), do: [\"lib\"]",
    )

    /** `Mix.env()` is an atom, so the clause for `1.0` never runs. */
    fun testCompiledCodeDoesNotReachAFolderOnlyAFloatClauseNames() = assertToolsUnreached(
        "elixirc_paths(Mix.env())",
        "defp elixirc_paths(1.0), do: [\"tools\"]\n  defp elixirc_paths(_), do: [\"lib\"]",
    )

    // Guards: each keeps the scope it has today.

    fun testAPrivScriptResolvesAModuleInLib() {
        shop(MIX_EXS, sources = listOf("lib", "priv"))
        add(SEEDS, "Shop.Order.new()\n")

        assertEquals("lib/shop/order.ex:1", destinations(SEEDS, "Shop.Or<caret>der.new"))
    }

    fun testATestFileResolvesAModuleInLib() {
        shop(MIX_EXS)
        add(TEST, "defmodule ShopTest do\n  def order, do: Shop.Order.new()\nend\n")

        assertEquals("lib/shop/order.ex:1", destinations(TEST, "Shop.Or<caret>der.new"))
    }

    fun testCompiledCodeUnderUnknownPathsKeepsTodaysScope() {
        shop(
            "defmodule Shop.MixProject do\n  use Mix.Project\n  def project, do: [app: :shop, elixirc_paths: Paths.all()]\nend\n",
            sources = listOf("lib", "priv"),
        )
        add(SHOP, "defmodule Shop do\n  def migrate, do: Shop.Repo.Migrations.CreateX.change()\nend\n")

        assertEquals("$MIGRATION:1", destinations(SHOP, "Shop.Repo.Migrations.Create<caret>X"))
    }

    /** A dependency's file is compiled by its own project, whose compiled files the app's scope doesn't hold. */
    fun testADependencysSourceKeepsTodaysScope() {
        shop(MIX_EXS)
        add("test/support/fixtures.ex", "defmodule Shop.Fixtures do\n  def order, do: 1\nend\n")
        add("deps/dep/mix.exs", "defmodule Dep.MixProject do\n  use Mix.Project\n  def project, do: [app: :dep]\nend\n")
        add(DEP, "defmodule Dep do\n  def fixture, do: Shop.Fixtures.order()\nend\n")

        assertEquals("none", destinations(DEP, "Shop.Fix<caret>tures.order"))
    }

    /** A dependency's file is compiled by its own project, as a dependency, so it keeps today's scope of the app's files. */
    fun testADependencysSourceReachesAModuleInPrivAsToday() {
        shop(MIX_EXS, sources = listOf("lib", "priv"))
        add("deps/dep/mix.exs", "defmodule Dep.MixProject do\n  use Mix.Project\n  def project, do: [app: :dep]\nend\n")
        add(DEP, "defmodule Dep do\n  def migrate, do: Shop.Repo.Migrations.CreateX.change()\nend\n")

        assertEquals("$MIGRATION:1", destinations(DEP, "Shop.Repo.Migrations.Create<caret>X"))
    }

    /**
     * That `lib/a.ex` doesn't reach `Tools.T` in `tools`, marked Sources beside `lib`, where `elixirc_paths:` is [call],
     * one of the functions [clauses] define, which never names `tools` in a clause Mix runs.
     */
    private fun assertToolsUnreached(call: String, clauses: String) {
        shop(
            "defmodule Shop.MixProject do\n  use Mix.Project\n  def project, do: [app: :shop, elixirc_paths: $call]\n  $clauses\nend\n",
            sources = listOf("lib", "tools"),
        )
        add("tools/t.ex", "defmodule Tools.T do\n  def t, do: 1\nend\n")
        add("lib/a.ex", "defmodule A do\n  def t, do: Tools.T.t()\nend\n")

        assertEquals("none", destinations("lib/a.ex", "Tools.<caret>T.t"))
    }
}
