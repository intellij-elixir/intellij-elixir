package org.elixir_lang.reference.resolver

import com.intellij.openapi.application.WriteAction
import org.elixir_lang.code_insight.nonDeclarationUsageCountAtCaret
import org.elixir_lang.model.psi.config.caret
import java.io.File
import java.io.IOException

/**
 * Code in a file Mix compiles reaches only modules defined in files Mix compiles, whatever the folder marks say.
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

    /** A folder marked Sources holding a project of its own is compiled by that project's `mix compile`, not this one's. */
    fun testCompiledCodeDoesNotReachANestedProjectInAFolderMarkedSources() {
        shop(mixExs("[\"lib\"]"), sources = listOf("lib", "fixtures"))
        add("fixtures/other/mix.exs", "defmodule Other.MixProject do\n  use Mix.Project\n  def project, do: [app: :other]\nend\n")
        add("fixtures/other/lib/other.ex", "defmodule Other do\n  def new, do: 1\nend\n")
        add("lib/a.ex", "defmodule A do\n  def other, do: Other.new()\nend\n")

        assertEquals("none", destinations("lib/a.ex", "Oth<caret>er.new"))
    }

    /** `test/support` is compiled by the app's `mix compile`, which never compiles a project nested in its tree. */
    fun testTestSupportCodeDoesNotReachAModuleANestedProjectCompiles() {
        nestedOther("[]")

        assertEquals("none", destinations(SUPPORT, "Shop.Oth<caret>er.new"))
    }

    /** A nested project's `mix compile` compiles only its own files and its deps', and the outer project is neither. */
    fun testANestedProjectsCodeDoesNotReachTheOuterProjectsModules() {
        nestedOther("[]")
        add(OTHER, "defmodule Shop.Other do\n  def order, do: Shop.Order.new()\nend\n")

        assertEquals("none", destinations(OTHER, "Shop.Or<caret>der.new"))
    }

    /** Mix prunes the code path to an app's declared deps, so `z` doesn't reach `b`, a sibling it doesn't declare. */
    fun testAnUmbrellaAppDoesNotReachAnAppItDoesNotDeclare() {
        umbrella()

        assertEquals("none", destinations(Z, "<caret>B.f"))
    }

    fun testALiteralDepsListReachesItsPathDepAndNoOtherProject() {
        shop(
            "defmodule Shop.MixProject do\n  use Mix.Project\n  def project, do: [app: :shop, deps: [{:dep, path: \"deps_src/dep\"}]]\nend\n",
            listOf("lib", "deps_src/dep/lib", "test/fixtures/other/lib"),
        )
        add("deps_src/dep/mix.exs", mixProject("dep"))
        add("deps_src/dep/lib/dep.ex", "defmodule Dep do\n  def f, do: 1\nend\n")
        add("test/fixtures/other/mix.exs", mixProject("other"))
        add(OTHER, "defmodule Shop.Other do\n  def new, do: 1\nend\n")
        add(SHOP, "defmodule Shop do\n  def dep, do: Dep.f()\n  def other, do: Shop.Other.new()\nend\n")

        assertEquals("deps_src/dep/lib/dep.ex:1", destinations(SHOP, "De<caret>p.f()"))
        assertEquals("none", destinations(SHOP, "Shop.Oth<caret>er.new"))
    }

    // Guards: each keeps the scope it has today.

    fun testTestSupportCodeReachesAnInTreePathDepAndItsOwnPathDep() {
        shopDepending("[{:dep, path: \"deps_src/dep\"}]", listOf("lib", "deps_src/dep/lib", "deps_src/dep2/lib"))
        add("deps_src/dep/mix.exs", mixProject("dep", ", deps: deps()", "  defp deps, do: [{:dep2, path: \"../dep2\"}]\n"))
        add("deps_src/dep/lib/dep.ex", "defmodule Dep do\n  def f, do: 1\nend\n")
        add("deps_src/dep2/mix.exs", mixProject("dep2"))
        add("deps_src/dep2/lib/dep2.ex", "defmodule Dep2 do\n  def f, do: 1\nend\n")
        add(SUPPORT, "defmodule Shop.Support do\n  def dep, do: Dep.f()\n  def dep2, do: Dep2.f()\nend\n")

        assertEquals("deps_src/dep/lib/dep.ex:1", destinations(SUPPORT, "De<caret>p.f()"))
        assertEquals("deps_src/dep2/lib/dep2.ex:1", destinations(SUPPORT, "Dep<caret>2.f()"))
    }

    /** Mix compiles every `.ex` under the dep's `lib`, one under a nested `mix.exs` too. */
    fun testCompiledCodeReachesAModuleUnderANestedMixExsInAPathDepsLib() {
        nestedInDep(mixProject("dep"))

        assertEquals("$NESTED_IN_DEP:1", destinations(SHOP, "Nes<caret>ted.f()"))
    }

    fun testCompiledCodeReachesAModuleUnderANestedMixExsInAPathDepWhosePathsAreUnknown() {
        nestedInDep(mixProject("dep", ", elixirc_paths: Paths.all()"))

        assertEquals("$NESTED_IN_DEP:1", destinations(SHOP, "Nes<caret>ted.f()"))
    }

    /** The dep compiles only `src`, so the nested project's `lib` is no part of it. */
    fun testCompiledCodeDoesNotReachANestedProjectAPathDepDoesNotCompile() {
        nestedInDep(mixProject("dep", ", elixirc_paths: [\"src\"]"))

        assertEquals("none", destinations(SHOP, "Nes<caret>ted.f()"))
    }

    /** A `shop` with a `path:` dep whose `mix.exs` is [dep], calling a module of a project nested in the dep's `lib`. */
    private fun nestedInDep(dep: String) {
        shopDepending("[{:dep, path: \"deps_src/dep\"}]", listOf("lib", "deps_src/dep/lib"))
        add("deps_src/dep/mix.exs", dep)
        add("deps_src/dep/lib/fixture/mix.exs", mixProject("fixture"))
        add(NESTED_IN_DEP, "defmodule Nested do\n  def f, do: 1\nend\n")
        add(SHOP, "defmodule Shop do\n  def nested, do: Nested.f()\nend\n")
    }

    fun testTestSupportCodeDoesNotReachANestedProjectsBuild() {
        nestedOther("[]")

        assertEquals("none", guardsDestinations("test/fixtures/other/_build/dev/lib/other/ebin"))
    }

    fun testTestSupportCodeDoesNotReachABeamInANestedProject() {
        nestedOther("[]")

        assertEquals("none", guardsDestinations("test/fixtures/other/ebin"))
    }

    fun testTestSupportCodeReachesAPathDepsBuild() {
        nestedOther("[{:other, path: \"test/fixtures/other\"}]")

        assertFalse("none" == guardsDestinations("test/fixtures/other/_build/dev/lib/other/ebin"))
    }

    /** Where Go to Declaration on `Guards`, a module only a `.beam` in [ebin] defines, lands from `test/support`. */
    private fun guardsDestinations(ebin: String): String {
        val beam = myFixture.tempDirFixture.createFile("$ebin/Elixir.Guards.beam")
        val bytes = File("testData/org/elixir_lang/beam/compiled_guard/ebin/Elixir.Guards.beam").readBytes()
        WriteAction.runAndWait<IOException> { beam.setBinaryContent(bytes) }
        add(SUPPORT, "defmodule Shop.Support do\n  def guards, do: Guards.f()\nend\n")

        return destinations(SUPPORT, "Gua<caret>rds.f()")
    }

    fun testAnUmbrellaAppReachesAnAppItDeclaresInUmbrella() {
        umbrella()

        assertEquals("apps/c/lib/c.ex:1", destinations(Z, "<caret>C.f"))
    }

    fun testCompiledCodeReachesTheAppsOfAPathDepThatIsAnUmbrella() {
        shopDepending("[{:umb, path: \"deps_src/umb\"}]", listOf("lib", "deps_src/umb/apps/x/lib"))
        add("deps_src/umb/mix.exs", "defmodule Umb.MixProject do\n  use Mix.Project\n  def project, do: [apps_path: \"apps\"]\nend\n")
        add("deps_src/umb/apps/x/mix.exs", mixProject("x"))
        add("deps_src/umb/apps/x/lib/x.ex", "defmodule X do\n  def f, do: 1\nend\n")
        add(SHOP, "defmodule Shop do\n  def x, do: X.f()\nend\n")

        assertEquals("deps_src/umb/apps/x/lib/x.ex:1", destinations(SHOP, "<caret>X.f"))
    }

    /** A dep whose `path:` can't be read could be the nested project, so the reach is Unknown. */
    fun testAnUnreadablePathKeepsTodaysScope() {
        nestedOther("[{:other, path: helper()}]")

        assertEquals("$OTHER:1", destinations(SUPPORT, "Shop.Oth<caret>er.new"))
    }

    /** Mix takes `{app, opts}` for any list, so options that can't be read could place the dep at the nested project. */
    fun testOptionsThatCantBeReadKeepTodaysScope() {
        nestedOther("[{:other, other_opts()}]\n  defp other_opts, do: [path: \"test/fixtures/other\"]")

        assertEquals("$OTHER:1", destinations(SUPPORT, "Shop.Oth<caret>er.new"))
    }

    /** Mix puts a fetched dep the project declares on the code path, which the reach doesn't follow. */
    fun testCompiledCodeReachesAFetchedDepInContent() {
        shopDepending("[{:dep, \"~> 1.0\"}]", listOf("lib", "deps/dep/lib"))
        add("deps/dep/mix.exs", mixProject("dep"))
        add(DEP, "defmodule Dep do\n  def f, do: 1\nend\n")
        add(SHOP, "defmodule Shop do\n  def dep, do: Dep.f()\nend\n")

        assertEquals("$DEP:1", destinations(SHOP, "De<caret>p.f()"))
    }

    /** Where `deps_path:` can't be read, where Mix fetches deps isn't known. */
    fun testAnUnreadableDepsPathKeepsTodaysScope() {
        fetchedDep("  def project, do: [app: :shop, deps_path: deps_path()]\n  defp deps_path, do: System.get_env(\"DEPS\", \"vendor/deps\")")

        assertEquals("vendor/deps/dep/lib/dep.ex:1", destinations(SHOP, "De<caret>p.f()"))
    }

    fun testADepsPathOnlyOneBranchWritesKeepsTodaysScope() {
        fetchedDep(
            "  def project do\n    if System.get_env(\"VENDORED\") do\n      [app: :shop, deps_path: \"vendor/deps\"]\n" +
                "    else\n      [app: :shop]\n    end\n  end",
        )

        assertEquals("vendor/deps/dep/lib/dep.ex:1", destinations(SHOP, "De<caret>p.f()"))
    }

    fun testAnAbsoluteDepsPathKeepsTodaysScope() {
        fetchedDep("  def project, do: [app: :shop, deps_path: \"/src/vendor/deps\"]")

        assertEquals("vendor/deps/dep/lib/dep.ex:1", destinations(SHOP, "De<caret>p.f()"))
    }

    /** The deps folder is the asker's own, which no project above the dep's file keeps its deps in. */
    fun testANestedProjectReachesAFetchedDepOutsideItsFolder() {
        fetchedDep("  def project, do: [app: :shop]")
        add(
            "tools/gen/mix.exs",
            "defmodule Gen.MixProject do\n  use Mix.Project\n" +
                "  def project, do: [app: :gen, deps_path: \"../../vendor/deps\", deps: [{:dep, \"~> 1.0\"}]]\nend\n",
        )
        add("tools/gen/lib/gen.ex", "defmodule Gen do\n  def dep, do: Dep.f()\nend\n")

        assertEquals("vendor/deps/dep/lib/dep.ex:1", destinations("tools/gen/lib/gen.ex", "De<caret>p.f()"))
    }

    /** A `shop` whose `mix.exs` holds [project], calling a dep fetched into `vendor/deps`, its `lib` marked Sources. */
    private fun fetchedDep(project: String) {
        shop("defmodule Shop.MixProject do\n  use Mix.Project\n$project\nend\n", listOf("lib", "vendor/deps/dep/lib"))
        add("vendor/deps/dep/mix.exs", mixProject("dep"))
        add("vendor/deps/dep/lib/dep.ex", "defmodule Dep do\n  def f, do: 1\nend\n")
        add(SHOP, "defmodule Shop do\n  def dep, do: Dep.f()\nend\n")
    }

    /** Without pruning, an app compiled earlier in the same run is on the code path. */
    fun testAnUmbrellaWithoutPruningKeepsTodaysScope() {
        umbrella(", prune_code_paths: false")

        assertEquals("apps/b/lib/b.ex:1", destinations(Z, "<caret>B.f"))
    }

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

    fun testFindUsagesInAnUnmarkedScriptCountsItsOwnMODULE() = assertItsOwnUsagesAreFound("priv/repo/helper.exs")

    fun testFindUsagesInAnUnmarkedSpecCountsItsOwnMODULE() = assertItsOwnUsagesAreFound("spec/helper_spec.exs")

    fun testAnUnmarkedScriptDoesNotReachAnotherOutsideTheMarkedFolders() {
        shop(MIX_EXS)
        add("priv/repo/helper.exs", "defmodule Helper do\n  def migrate, do: Shop.Repo.Migrations.CreateX.change()\nend\n")

        assertEquals("none", destinations("priv/repo/helper.exs", "Shop.Repo.Migrations.Create<caret>X"))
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

    /** The app depending on [deps], with `test/fixtures/other` a project of its own defining `Shop.Other`. */
    private fun nestedOther(deps: String) {
        shopDepending(deps, listOf("lib"))
        add("test/fixtures/other/mix.exs", mixProject("other"))
        add(OTHER, "defmodule Shop.Other do\n  def new, do: 1\nend\n")
        add(SUPPORT, "defmodule Shop.Support do\n  def other, do: Shop.Other.new()\nend\n")
    }

    /** An umbrella of `b`, `c` and `z`, where `z` declares only `c`, and the root's `project/0` also writes [keywords]. */
    private fun umbrella(keywords: String = "") {
        shop(
            "defmodule Umbrella.MixProject do\n  use Mix.Project\n  def project, do: [apps_path: \"apps\"$keywords]\nend\n",
            sources = listOf("apps/b/lib", "apps/c/lib", "apps/z/lib"),
        )
        for (app in listOf("b", "c")) {
            add("apps/$app/mix.exs", mixProject(app))
            add("apps/$app/lib/$app.ex", "defmodule ${app.uppercase()} do\n  def f, do: 1\nend\n")
        }
        add("apps/z/mix.exs", mixProject("z", ", deps: deps()", "  defp deps, do: [{:c, in_umbrella: true}]\n"))
        add(Z, "defmodule Z do\n  def b, do: B.f()\n  def c, do: C.f()\nend\n")
    }

    private fun shopDepending(deps: String, sources: List<String>) = shop(
        "defmodule Shop.MixProject do\n  use Mix.Project\n" +
            "  def project, do: [app: :shop, elixirc_paths: elixirc_paths(Mix.env()), deps: deps()]\n" +
            "  defp elixirc_paths(:test), do: [\"lib\", \"test/support\"]\n  defp elixirc_paths(_), do: [\"lib\"]\n" +
            "  defp deps, do: $deps\nend\n",
        sources,
    )

    private fun mixProject(app: String, keywords: String = "", functions: String = "") =
        "defmodule ${app.replaceFirstChar { it.uppercase() }}.MixProject do\n  use Mix.Project\n" +
            "  def project, do: [app: :$app$keywords]\n$functions" + "end\n"

    /** Find Usages from `__MODULE__` in the module [path] defines lists it and the use of the module's name. */
    private fun assertItsOwnUsagesAreFound(path: String) {
        shop(MIX_EXS)
        add(path, "defmodule Helper do\n  def name, do: __MODULE__\n  def go, do: Helper.name()\nend\n")
        myFixture.caret(path, "__MOD<caret>ULE__")

        assertEquals(2, myFixture.nonDeclarationUsageCountAtCaret(project))
    }

    private companion object {
        const val SUPPORT = "test/support/support.ex"
        const val OTHER = "test/fixtures/other/lib/other.ex"
        const val NESTED_IN_DEP = "deps_src/dep/lib/fixture/lib/nested.ex"
        const val Z = "apps/z/lib/z.ex"
    }
}
