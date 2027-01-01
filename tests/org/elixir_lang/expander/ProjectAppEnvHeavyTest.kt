package org.elixir_lang.expander

import com.ericsson.otp.erlang.OtpErlangAtom
import com.intellij.openapi.application.ReadAction
import com.intellij.openapi.application.WriteAction
import com.intellij.openapi.roots.ModuleRootManager
import com.intellij.openapi.roots.ModuleRootModificationUtil
import com.intellij.openapi.roots.OrderRootType
import com.intellij.openapi.roots.libraries.LibraryTablesRegistrar
import com.intellij.openapi.util.io.FileUtil
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.PsiFile
import com.intellij.testFramework.IndexingTestUtil
import com.intellij.testFramework.PsiTestUtil
import com.intellij.testFramework.VfsTestUtil
import org.elixir_lang.declaration.enableExpander
import org.elixir_lang.expander.interpreter.ARM_BUDGET
import org.elixir_lang.facet.FacetModelFixtures
import org.elixir_lang.junit.writtenFolder
import org.elixir_lang.mix.library.Kind as MixLibraryKind
import org.elixir_lang.psi.ElixirFile
import org.elixir_lang.sdk.SdkFixtures
import java.io.File
import java.util.concurrent.Callable

/**
 * A module body's `Application` env reads answer from what a default build of the project sees: the project's config,
 * else a dependency's `.app`. The project's own app is built from the sources being expanded, so its `.app` is not read.
 */
class ProjectAppEnvHeavyTest : ConfigHeavyTestCase() {
    override fun setUp() {
        super.setUp()
        enableExpander(testRootDisposable)
    }

    fun testEachSourceAnswersAndAnEditMovesTheHeldExpansion() {
        val root = project(
            "config/config.exs" to "import Config\n\nconfig :dep, :configured, :value\n",
            // The project's own build, in its content, as a library too.
            "_build/dev/lib/app/ebin/app.app" to app("app", "{key, value}"),
            "lib/declared.ex" to module("Declared", "Application.get_env(:dep, :key)", ":value"),
            "lib/unset.ex" to module("Unset", "Application.get_env(:dep, :missing, :default)", ":default"),
            "lib/configured.ex" to module("Configured", "Application.get_env(:dep, :configured)", ":other"),
            "lib/own.ex" to module("Own", "Application.get_env(:app, :key)", ":value"),
        )
        val dep = ebin(app("dep", "{key, value}, {configured, other}"))
        library("dep", dep)
        library("app", root.findFileByRelativePath("_build/dev/lib/app/ebin")!!)
        val files = listOf("declared", "unset", "configured", "own").map { psi(root, "lib/$it.ex") }

        // A known answer defines one of `equal` and `different`; one that isn't known leaves the walk defining both.
        assertEquals(
            "Elixir.Declared compiled equal/0\nElixir.Unset compiled equal/0\n" +
                "Elixir.Configured compiled different/0\nElixir.Own compiled different/0",
            files.joinToString("\n") { ended(it) },
        )

        val declared = files.first()
        save(dep.findChild("dep.app")!!, app("dep", "{key, other}, {configured, other}"))

        assertEquals("the dependency's .app edited", "Elixir.Declared compiled different/0", ended(declared))

        edit(project, psi(root, "config/config.exs"), "import Config\n\nconfig :dep, :configured, :value\nconfig :dep, :key, :value\n")

        assertEquals("the config edited", "Elixir.Declared compiled equal/0", ended(declared))
    }

    /** A dependency built in several envs has a `.app` in each: copies that declare the same env answer as one. */
    fun testADependencyBuiltInSeveralEnvsAnswersWhereItsCopiesAgree() {
        val root = project("lib/declared.ex" to module("Declared", "Application.get_env(:dep, :key)", ":value"))
        val dev = ebin(app("dep", "{key, value}"))
        val test = ebin(app("dep", "{key, value}"))
        library("dep", dev, test)
        val declared = psi(root, "lib/declared.ex")

        assertEquals("Elixir.Declared compiled equal/0", ended(declared))

        save(test.findChild("dep.app")!!, app("dep", "{key, other}"))

        assertEquals("the copies differ", "Elixir.Declared compiled different/0 equal/0", ended(declared))
    }

    /**
     * On IntelliJ IDEA a module with the Elixir facet that keeps a JDK reads the project's Elixir SDK, whose `logger.app`
     * sets `:truncate`: once the facet is added, while the SDK has `logger`'s root, and once it has it back.
     */
    fun testTheSdksAppFileAnswersWhereEveryModuleKeepsItsJdk() {
        val root = project("lib/logs.ex" to module("Logs", "Application.get_env(:logger, :truncate)", "8096"))
        val sdk = SdkFixtures.makeProjectSdk(project, ModuleRootManager.getInstance(module).sdk!!)
        val logger = sdk.rootProvider.getFiles(OrderRootType.CLASSES).single { it.findChild("logger.app") != null }
        ModuleRootModificationUtil.setModuleSdk(module, SdkFixtures.jdk("Kept JDK", testRootDisposable))
        IndexingTestUtil.waitUntilIndexesAreReady(project)
        val logs = psi(root, "lib/logs.ex")
        assertEquals("with no facet", "Elixir.Logs compiled different/0", ended(logs))

        FacetModelFixtures.facet(module)
        FacetModelFixtures.settle(project)
        assertEquals("the facet added", "Elixir.Logs compiled equal/0", ended(logs))

        SdkFixtures.commit(sdk) { removeRoot(logger, OrderRootType.CLASSES) }
        FacetModelFixtures.settle(project)
        assertEquals("the SDK's root removed", "Elixir.Logs compiled different/0", ended(logs))

        FacetModelFixtures.addClassesRoot(sdk, logger)
        FacetModelFixtures.settle(project)
        assertEquals("the SDK's root added", "Elixir.Logs compiled equal/0", ended(logs))
    }

    /** A stale install's `ex_unit.app` beside the SDK's, differing in env: the SDK's copy is the one the asker loads. */
    fun testTheSdksAppFileAnswersBesideAStaleInstalls() {
        val root = project(
            "mix.exs" to MIX_EXS,
            "lib/timeout.ex" to module("Timeout", "Application.get_env(:ex_unit, :assert_receive_timeout)", "100"),
        )
        staleExUnit()

        assertEquals("Elixir.Timeout compiled equal/0", ended(psi(root, "lib/timeout.ex")))
    }

    /** `ExUnit.Case.test/3` reads `:ex_unit`'s env while it expands, so a stale install's `ex_unit.app` reaches it. */
    fun testATestModuleCompilesBesideAStaleInstallsAppFile() {
        val root = project(
            "mix.exs" to MIX_EXS,
            "lib/app.ex" to "defmodule App do\nend\n",
            "test/a_test.exs" to "defmodule ATest do\n  use ExUnit.Case\n\n  test \"a\" do\n    assert 1 == 1\n  end\nend\n",
        )
        PsiTestUtil.addSourceRoot(module, root.findChild("test")!!, true)
        IndexingTestUtil.waitUntilIndexesAreReady(project)
        val test = psi(root, "test/a_test.exs")
        val alone = ended(test)
        assertTrue(alone, alone.startsWith("Elixir.ATest compiled"))

        staleExUnit()

        assertEquals(alone, ended(test))
    }

    /**
     * A copy under the project's content, though excluded as Mix sync excludes a build, loads before the SDK's: where
     * the two differ, the key isn't known.
     */
    fun testAnExcludedBuildsAppFileBesideTheSdksLeavesADifferingKeyUnknown() {
        val root = project(
            "mix.exs" to MIX_EXS,
            "_build/dev/lib/ex_unit/ebin/ex_unit.app" to app("ex_unit", "{assert_receive_timeout, 200}"),
            "lib/timeout.ex" to module("Timeout", "Application.get_env(:ex_unit, :assert_receive_timeout)", "100"),
        )
        PsiTestUtil.addExcludedRoot(module, root.findChild("_build")!!)
        library("ex_unit", root.findFileByRelativePath("_build/dev/lib/ex_unit/ebin")!!)

        assertEquals("Elixir.Timeout compiled different/0 equal/0", ended(psi(root, "lib/timeout.ex")))
    }

    /** A module library holding another install's `ex_unit` `ebin`, whose `.app` sets `:assert_receive_timeout` to 200. */
    private fun staleExUnit() {
        library("mise Elixir 1.19.6-otp-28", ebin(app("ex_unit", "{assert_receive_timeout, 200}"), "ex_unit"))
    }

    /**
     * An app the project can't have, with no `.app` anywhere, no `deps/` folder, no library and no `mix.exs` naming it,
     * is one Elixir never loaded: its env has no keys, so a read gives the default.
     */
    fun testAnAppWithNoAppFileFolderOrLibraryIsUnset() {
        val root = project("lib/engines.ex" to templateEngines())

        assertEquals("Elixir.Engines compiled equal/0", ended(psi(root, "lib/engines.ex")))
    }

    fun testAnUmbrellaRootLeavesAnAbsentAppUnset() {
        val root = project(
            "mix.exs" to projectMixExs("[apps_path: \"apps\", deps: deps()]", "defp deps, do: []"),
            "lib/engines.ex" to templateEngines(),
        )

        assertEquals("Elixir.Engines compiled equal/0", ended(psi(root, "lib/engines.ex")))
    }

    /** A project created by `mix phx.new` declares its dependencies in `deps/0`, with options on some of them. */
    fun testAGeneratedPhoenixProjectLeavesAnUndeclaredAppUnset() {
        val root = project(
            "mix.exs" to projectMixExs(
                "[app: :my_app, version: \"0.1.0\", elixirc_paths: elixirc_paths(Mix.env()), " +
                    "start_permanent: Mix.env() == :prod, aliases: aliases(), deps: deps()]",
                """
                |defp elixirc_paths(:test), do: ["lib", "test/support"]
                |defp elixirc_paths(_), do: ["lib"]
                |
                |defp aliases, do: []
                |
                |defp deps do
                |  [
                |    {:phoenix, "~> 1.7.14"},
                |    {:phoenix_live_view, "~> 1.0", override: true},
                |    {:phoenix_live_reload, "~> 1.2", only: :dev},
                |    {:esbuild, "~> 0.8", runtime: Mix.env() == :dev},
                |    {:heroicons, github: "tailwindlabs/heroicons", tag: "v2.1.1", sparse: "optimized", app: false, compile: false, depth: 1},
                |    {:bandit, "~> 1.5"}
                |  ]
                |end
                """.trimMargin(),
            ),
            "lib/engines.ex" to templateEngines(),
        )

        assertEquals("Elixir.Engines compiled equal/0", ended(psi(root, "lib/engines.ex")))
    }

    /** `mix deps.get` fetches a dependency into `deps/<app>` before anything compiles it. */
    fun testAFolderFetchedAfterAnUnsetAnswerMovesTheHeldExpansion() {
        val root = project("lib/engines.ex" to templateEngines())
        val engines = psi(root, "lib/engines.ex")

        assertEquals("Elixir.Engines compiled equal/0", ended(engines))

        VfsTestUtil.createFile(root, "deps/phoenix_view/README", "")

        assertEquals("Elixir.Engines compiled different/0 equal/0", ended(engines))
    }

    fun testAFetchedButUncompiledDependencyStaysUnknown() {
        val root = project("deps/phoenix_view/README" to "", "lib/engines.ex" to templateEngines())

        assertEquals("Elixir.Engines compiled different/0 equal/0", ended(psi(root, "lib/engines.ex")))
    }

    /** Mix sync makes a library for each dependency `mix.lock` names, before `deps.get` gives it any root. */
    fun testAnUnfetchedDeclaredDependencyStaysUnknown() {
        val root = project("lib/engines.ex" to templateEngines())
        phoenixViewLibrary()

        assertEquals("Elixir.Engines compiled different/0 equal/0", ended(psi(root, "lib/engines.ex")))
    }

    fun testAnUmbrellaChildsAppStaysUnknown() {
        val root = project(
            "apps/child/mix.exs" to projectMixExs("[app: :child, version: \"0.1.0\"]"),
            "lib/engines.ex" to templateEngines("child"),
        )

        assertEquals("Elixir.Engines compiled different/0 equal/0", ended(psi(root, "lib/engines.ex")))
    }

    fun testAnOwnAppNamedThroughAnAttributeStaysUnknown() {
        val root = project(
            "apps/child/mix.exs" to projectMixExs("[app: @app, version: \"0.1.0\"]", "@app :child"),
            "lib/engines.ex" to templateEngines("child"),
        )

        assertEquals("Elixir.Engines compiled different/0 equal/0", ended(psi(root, "lib/engines.ex")))
    }

    /** A path dependency's `mix.exs` can rename its app, which the index never reads, so a declared name stays unknown. */
    fun testARenamedPathDependencyStaysUnknown() {
        val root = project(
            "mix.exs" to projectMixExs("[app: :app, deps: deps()]", "defp deps, do: [{:foo, path: \"../bar\"}]"),
            "lib/engines.ex" to templateEngines("foo"),
        )

        assertEquals("Elixir.Engines compiled different/0 equal/0", ended(psi(root, "lib/engines.ex")))
    }

    fun testDepsTheIndexCantReadKeepEveryAppUnknown() {
        val root = project(
            "mix.exs" to projectMixExs("[app: :app, deps: deps() ++ extra()]", "defp deps, do: []"),
            "lib/engines.ex" to templateEngines(),
        )

        assertEquals("Elixir.Engines compiled different/0 equal/0", ended(psi(root, "lib/engines.ex")))
    }

    /** `Engines`, which defines `equal/0` where [app] has no `:template_engines` setting, else `different/0`. */
    private fun templateEngines(app: String = "phoenix_view") =
        module("Engines", "Application.get_env(:$app, :template_engines)", "nil")

    /** A `mix.exs` whose `project/0` returns [project], beside [definitions]. */
    private fun projectMixExs(project: String, definitions: String = "") =
        "defmodule App.MixProject do\n  use Mix.Project\n\n  def project, do: $project\n\n" +
            definitions.prependIndent("  ") + "\nend\n"

    /**
     * `phoenix_view`'s library in the project's table, of Mix's kind, named as Mix sync names it, with no roots, on the
     * module.
     */
    private fun phoenixViewLibrary() {
        WriteAction.runAndWait<Throwable> {
            val model = LibraryTablesRegistrar.getInstance().getLibraryTable(project).modifiableModel
            val library = model.createLibrary("phoenix_view [app]", MixLibraryKind)
            model.commit()
            ModuleRootModificationUtil.addDependency(module, library)
        }
        IndexingTestUtil.waitUntilIndexesAreReady(project)
    }

    /**
     * A config file that reads the env, beside a setting whose key its own expansion names, expands, and so does a file
     * that reads the env it sets. A read in a config file isn't known.
     */
    fun testAConfigFileThatReadsTheEnvBesideAnAliasKeyExpands() {
        val root = project(
            "config/config.exs" to
                "import Config\n\n_ = Application.get_env(:dep, :key)\nconfig :dep, App.Repo, a: 1\nconfig :dep, :configured, Application.get_env(:dep, :key)\n",
            "lib/configured.ex" to module("Configured", "Application.get_env(:dep, :configured)", "nil"),
        )
        library("dep", ebin(app("dep", "{key, value}")))

        assertEquals("", render(expansion(holder, psi(root, "config/config.exs"))))
        assertEquals("Elixir.Configured compiled different/0 equal/0", ended(psi(root, "lib/configured.ex")))
    }

    /**
     * A config file that requires a module reading the env, then imports it beside an alias key, expands, and so does
     * the module on its own. Elixir raises `CompileError`: it expands the file before running it, when the module isn't
     * loaded yet.
     */
    fun testAConfigFileThatCompilesAModuleReadingTheEnvBesideAnAliasKeyExpands() {
        val root = project(
            "config/config.exs" to
                "import Config\n\nCode.require_file(\"../lib/helpers.ex\", __DIR__)\nimport App.Helpers\nconfig :dep, App.Repo, a: 1\n",
            "lib/helpers.ex" to module("App.Helpers", "Application.get_env(:dep, :key)", "nil"),
        )
        library("dep", ebin(app("dep", "{key, value}")))

        assertEquals("", render(expansion(holder, psi(root, "config/config.exs"))))
        assertEquals("Elixir.App.Helpers compiled different/0", ended(psi(root, "lib/helpers.ex")))
    }

    /** A setting a default build doesn't run, in another env's config file or under a condition, leaves the key unset. */
    fun testASettingADefaultBuildMayNotRunLeavesWhetherTheKeyIsSetUnknown() {
        val root = project(
            "config/config.exs" to "import Config\n\nif false, do: config(:dep, :conditional, true)\n",
            "config/prod.exs" to "import Config\n\nconfig :dep, :prod, true\n",
            "lib/conditional.ex" to
                module("Conditional", "match?({:ok, _}, Application.fetch_env(:dep, :conditional))", "false"),
            "lib/prod.ex" to module("Prod", "match?({:ok, _}, Application.fetch_env(:dep, :prod))", "false"),
        )
        library("dep", ebin(app("dep", "{key, value}")))

        assertEquals(
            "Elixir.Conditional compiled equal/0\nElixir.Prod compiled equal/0",
            listOf("conditional", "prod").joinToString("\n") { ended(psi(root, "lib/$it.ex")) },
        )
    }

    /** A setting whose key, options or app only the evaluation can read answers its value; another app's keys their `.app`. */
    fun testASettingTheIndexCantReadLeavesTheKeysItMaySetUnknown() {
        val root = project(
            "config/config.exs" to "import Config\n\nkey = :key\nconfig :dep, key, :value\n",
            "lib/dep.ex" to module("Dep", "Application.get_env(:dep, :key)", ":value"),
            "lib/other.ex" to module("Other", "Application.get_env(:other, :key)", ":value"),
        )
        library("dep", ebin(app("dep", "{key, value}")))
        library("other", ebin(app("other", "{key, value}"), "other"))
        val config = psi(root, "config/config.exs")
        val files = listOf("dep", "other").map { psi(root, "lib/$it.ex") }
        val known = "Elixir.Dep compiled equal/0\nElixir.Other compiled equal/0"

        assertEquals("a key", known, files.joinToString("\n") { ended(it) })

        for ((what, setting) in listOf(
            "options" to "options = [key: :value]\nconfig :dep, options",
            "a keyword key" to "key = \"key\"\nconfig :dep, \"#{key}\": :value",
            "a tuple in the options" to "config :dep, [{:key, :value}]",
        )) {
            edit(project, config, "import Config\n\n$setting\n")

            assertEquals(what, known, files.joinToString("\n") { ended(it) })
        }

        edit(project, config, "import Config\n\napp = :dep\nconfig app, key: :value\n")

        assertEquals("an app", known, files.joinToString("\n") { ended(it) })
    }

    /**
     * Each other way a default build's config may set a key: what the read evaluates answers its value, a key of an app
     * it wrote is unknown, and where the read declined, or Elixir raises, the keys it may set are unknown.
     */
    fun testAConfigInputTheIndexCantReadLeavesTheKeysItMaySetUnknown() {
        val root = project(
            "config/config.exs" to "import Config\n",
            "config/dev.exs" to "import Config\n",
            "config/envs/dev.exs" to "import Config\n\nconfig :dep, :key, :other\n",
            "lib/dep.ex" to module("Dep", "Application.get_env(:dep, :key)", ":value"),
            "lib/other.ex" to module("Other", "Application.get_env(:other, :key)", ":value"),
        )
        library("dep", ebin(app("dep", "{key, value}")))
        library("other", ebin(app("other", "{key, value}"), "other"))
        val config = psi(root, "config/config.exs")
        val files = listOf("dep", "other").map { psi(root, "lib/$it.ex") }
        val known = "Elixir.Dep compiled equal/0\nElixir.Other compiled equal/0"
        val different = "Elixir.Dep compiled different/0\nElixir.Other compiled equal/0"
        val depUnknown = "Elixir.Dep compiled different/0 equal/0\nElixir.Other compiled equal/0"
        val bothUnknown = "Elixir.Dep compiled different/0 equal/0\nElixir.Other compiled different/0 equal/0"

        assertEquals("nothing set", known, files.joinToString("\n") { ended(it) })

        val inputs = listOf(
            Triple("a returned keyword list", "[dep: [key: :other]]", different),
            Triple("a returned atom", "import Config\n\n:ok", known),
            Triple("a put_env", "import Config\n\nApplication.put_env(:dep, :key, :other)", depUnknown),
            Triple("a put_env of an app in a variable", "import Config\n\napp = :dep\nApplication.put_env(app, :key, :other)", depUnknown),
            Triple("a put_all_env", "import Config\n\nApplication.put_all_env(dep: [key: :other])", depUnknown),
            Triple("a persist", "Mix.Config.persist(dep: [key: :other])", depUnknown),
            Triple("a config through an alias of Config", "import Config\n\nalias Config, as: C\nC.config(:dep, :other_key, :x)", known),
            Triple(
                "a put_env through an alias of Application",
                "import Config\n\nalias Application, as: A\nA.put_env(:dep, :key, :other)",
                depUnknown,
            ),
            Triple("an imported put_env", "import Config\n\nimport Application\nput_env(:dep, :key, :other)", depUnknown),
            Triple(
                "a put_env of a module the expansion can't name",
                "import Config\n\nmodule = String.to_atom(System.fetch_env!(\"M\"))\nmodule.put_env(:dep, :key, :other)\n:ok",
                depUnknown,
            ),
            Triple("an apply of config", "import Config\n\napply(Config, :config, [:dep, :key, :other])\n:ok", different),
            Triple(
                "an Erlang apply of put_env",
                "import Config\n\n:erlang.apply(Application, :put_env, [:dep, :key, :other])\n:ok",
                depUnknown,
            ),
            Triple("a captured config", "import Config\n\nset = &config/3\nset.(:dep, :key, :other)\n:ok", different),
            Triple(
                "an evaluated put_env",
                "import Config\n\nCode.eval_string(\"Application.put_env(:dep, :key, :other)\")\n:ok",
                depUnknown,
            ),
            Triple(
                "an evaluated persistent put_env",
                "import Config\n\nCode.eval_string(\"Application.put_env(:dep, :key, :other, persistent: true)\")\n:ok",
                depUnknown,
            ),
            Triple(
                "an evaluated put_env of a key the app doesn't declare",
                "import Config\n\nCode.eval_string(\"Application.put_env(:dep, :other_key, :other)\")\n:ok",
                depUnknown,
            ),
            Triple("a config without import Config", "config :dep, :key, :other", bothUnknown),
            Triple(
                "an import of a module the file requires, which Elixir expands before the require runs, raising",
                "import Config\n\nCode.require_file(\"../lib/other.ex\", __DIR__)\nimport Other\nconfig :dep, App.Repo, a: 1",
                known,
            ),
            Triple(
                "such an import before a setting of the key",
                "import Config\n\nCode.require_file(\"../lib/other.ex\", __DIR__)\nimport Other\nconfig :dep, :key, :other",
                depUnknown,
            ),
            Triple("an import from the config directory", "import Config\n\nimport_config \"#{config_env()}.exs\"", known),
            Triple("an import from elsewhere", "import Config\n\nimport_config \"envs/dev.exs\"", different),
            Triple("an import of Mix's env from the config directory", "import Config\n\nimport_config \"#{Mix.env()}.exs\"", known),
            Triple("an import of Mix's env with no parentheses", "import Config\n\nimport_config \"#{Mix.env}.exs\"", known),
            Triple(
                "an import of Config's env from the config directory",
                "import Config\n\nimport_config \"#{Config.config_env()}.exs\"",
                known,
            ),
            Triple(
                "an interpolated import from elsewhere",
                "import Config\n\nenv = \"envs/dev\"\nimport_config \"#{env}.exs\"",
                different,
            ),
            Triple("a returned variable named config", "config = [dep: [key: :other]]\nconfig", different),
        )

        assertEquals(
            inputs.joinToString("\n\n") { (what, _, expected) -> "$what:\n$expected" },
            inputs.joinToString("\n\n") { (what, text, _) ->
                edit(project, config, "$text\n")

                "$what:\n${files.joinToString("\n") { ended(it) }}"
            },
        )

        edit(project, config, "import Config\n")
        edit(project, psi(root, "mix.exs"), MIX_EXS.replace("version: \"0.1.0\"]", "version: \"0.1.0\"] ++ []"))

        assertEquals("a project the index can't read", bothUnknown, files.joinToString("\n") { ended(it) })
    }

    /**
     * Whether a config file's call is a setting can rest on a module its expansion reads: an edit to that module moves a
     * held expansion that read the key.
     */
    fun testAnEditToAModuleAConfigFilesExpansionReadsMovesTheHeldExpansion() {
        val root = project(
            "config/config.exs" to "import Config\n\nuse App.Helper\nC.config(:dep, :key, :other)\n:ok\n",
            "lib/helper.ex" to helper("Other"),
            "lib/dep.ex" to module("Dep", "Application.get_env(:dep, :key)", ":value"),
        )
        library("dep", ebin(app("dep", "{key, value}")))
        val dep = psi(root, "lib/dep.ex")
        val helper = psi(root, "lib/helper.ex")

        assertEquals("Elixir.Dep compiled equal/0", ended(dep))

        edit(project, helper, helper("Config"))

        assertEquals("a setting", "Elixir.Dep compiled different/0 equal/0", ended(dep))

        edit(project, helper, helper("Other"))
        edit(project, psi(root, "config/config.exs"), "import Config\n\nuse App.Helper\napp = :dep\nC.put_env(app, :key, :other)\n:ok\n")

        assertEquals("Elixir.Dep compiled equal/0", ended(dep))

        edit(project, helper, helper("Application"))

        assertEquals("a write of an app not written", "Elixir.Dep compiled different/0 equal/0", ended(dep))
    }

    /**
     * A dependency's `.app` file that names another app, and copies whose envs differ only in a zero's sign, leave the
     * app's keys unknown: the VM keeps the sign even where `=:=` can't tell the two zeros apart.
     */
    fun testAnAppFileOfAnotherAppOrCopiesDifferingInAZerosSignLeaveTheKeysUnknown() {
        val root = project(
            "lib/named.ex" to module("Named", "Application.get_env(:dep, :key)", ":value"),
            "lib/zero.ex" to module("Zero", "Application.get_env(:zero, :key) === 0.0", "true"),
        )
        library("dep", ebin(app("other", "{key, value}")))
        library("zero", ebin(app("zero", "{key, 0.0}"), "zero"), ebin(app("zero", "{key, -0.0}"), "zero"))

        assertEquals(
            "Elixir.Named compiled different/0 equal/0\nElixir.Zero compiled different/0 equal/0",
            listOf("named", "zero").joinToString("\n") { ended(psi(root, "lib/$it.ex")) },
        )
    }

    /** An imported file's stopped run leaves undone what the raise after it may rest on, so the raise is no more certain. */
    fun testARaiseAfterAReadDeclinedAnswersAsMainDoes() {
        val (dep, other) = readers(
            "import Config\n\nconfig :dep, :key, :other\nimport_config \"env.exs\"\nimport_config \"config.exs\"\n",
            "config/env.exs" to "import Config\n\nconfig :other, port: String.to_integer(System.get_env(\"PORT\") || \"4000\")\n",
        )

        assertEquals("Elixir.Dep compiled different/0 equal/0\nElixir.Other compiled equal/0", "${ended(dep)}\n${ended(other)}")
    }

    /** A value from the system is unknown, and leaves the keys beside it known. */
    fun testASystemReadLeavesTheKeysBesideItKnown() {
        val (dep, other) = readers(
            "import Config\n\nconfig :dep, :key, :other\nconfig :other, port: String.to_integer(System.get_env(\"PORT\") || \"4000\")\n",
        )

        assertEquals("Elixir.Dep compiled different/0\nElixir.Other compiled equal/0", "${ended(dep)}\n${ended(other)}")
    }

    /**
     * A macro's code the evaluator lost ran in the read, so the read's table isn't what Elixir's is. The settings index can't
     * read what `H.m()` sets, so `:other`'s key is unknown too, where the table leaves it to the `.app`.
     */
    fun testUnfollowedCodeInAReadAnswersAsMainDoes() {
        val (dep, other) = readers(
            "import Config\n\ndefmodule H do\n  defmacro m do\n    _ = System.get_env(\"X\")\n    :ok\n  end\nend\n\n" +
                "require H\nH.m()\nconfig :dep, :key, :other\n",
        )

        assertEquals(
            "Elixir.Dep compiled different/0 equal/0\nElixir.Other compiled different/0 equal/0",
            "${ended(dep)}\n${ended(other)}",
        )
    }

    /**
     * In `H.f/0`, an arm over a value not known writes `:dep`'s env, and an arm after it declines. The module's code goes
     * on past the decline, and its read of `:dep`'s key is of an app the first arm may have written: Elixir defines
     * `different/0` where `X` is unset, `equal/0` where it is set.
     */
    fun testAnAppAnArmWroteBeforeAnArmThatDeclinedIsWrittenPastTheDecline() {
        val root = project(
            "lib/dep.ex" to "defmodule H do\n  def f do\n    case System.get_env(\"X\") do\n" +
                "      nil -> Application.put_env(:dep, :key, :new)\n      _ -> :file.set_cwd(\".\")\n    end\n  end\nend\n\n" +
                past("H.f()\n"),
        )
        library("dep", ebin(app("dep", "{key, value}")))

        assertEquals("Elixir.H compiled f/0\nElixir.Dep compiled different/0 equal/0", ended(psi(root, "lib/dep.ex")))
    }

    /**
     * `H.f/1` runs again for a count not known. Its first pass writes `:dep`'s env, its loop's arms use up those a run
     * takes ([ARM_BUDGET]), and its next pass declines. The module's code goes on past the decline, and its read of
     * `:dep`'s key is of an app the first pass may have written: Elixir defines `equal/0` where `X` is unset,
     * `different/0` where it is a count above 0.
     */
    fun testAnAppAPassWroteBeforeAPassThatDeclinedIsWrittenPastTheDecline() {
        val root = project(
            "lib/dep.ex" to "defmodule H do\n  def g(x), do: if(x, do: f(String.to_integer(x)), else: :ok)\n\n  def f(0), do: :ok\n\n  def f(n) do\n" +
                "    case System.get_env(\"X\") do\n      nil -> 1\n      \"a\" -> 2\n      _ -> 3\n    end\n\n" +
                "    for _ <- 1..${ARM_BUDGET / 2 - 4}, do: if(System.get_env(\"X\"), do: 1, else: 2)\n" +
                "    f(n - 1)\n    Application.put_env(:dep, :key, :new)\n  end\nend\n\n" +
                past("H.g(System.get_env(\"X\"))\n"),
        )
        library("dep", ebin(app("dep", "{key, value}")))

        assertEquals("Elixir.H compiled f/1 g/1\nElixir.Dep compiled different/0 equal/0", ended(psi(root, "lib/dep.ex")))
    }

    /**
     * In `H.f/0`, inside an arm over a value not known, one arm writes `:dep`'s env and the arm after it loops past the
     * thread's stack. The module's read of `:dep`'s key is of an app the first arm may have written: Elixir defines
     * `different/0` where `Y` is set and `X` unset, `equal/0` otherwise.
     */
    fun testAnAppAnArmWroteBeforeAnArmThatOverflowedIsWrittenPastTheDecline() {
        val root = project(
            "lib/dep.ex" to "defmodule H do\n  def f do\n    if System.get_env(\"Y\") do\n      case System.get_env(\"X\") do\n" +
                "        nil -> Application.put_env(:dep, :key, :new)\n" +
                "        _ -> loop(String.to_integer(System.get_env(\"X\")), [])\n      end\n    end\n  end\n\n" +
                "  def loop(0, acc), do: acc\n  def loop(n, acc), do: loop(n - 1, [:yes | acc])\nend\n\n" +
                past("H.f()\n"),
        )
        library("dep", ebin(app("dep", "{key, value}")))

        assertEquals("Elixir.H compiled f/0 loop/2\nElixir.Dep compiled different/0 equal/0", ended(psi(root, "lib/dep.ex")))
    }

    /** The read follows the file a `case` requires, and that file's write of `:dep`'s key is the read's. */
    fun testAFileACaseRequiresWritesTheRead() {
        val (dep, other) = readers(
            "import Config\n\ncase Code.require_file(\"extra.exs\", __DIR__) do\n  nil -> raise \"no\"\n  _ -> :ok\nend\n",
            "config/extra.exs" to "import Config\nconfig :dep, :key, :other\n",
        )

        assertEquals("Elixir.Dep compiled different/0\nElixir.Other compiled equal/0", "${ended(dep)}\n${ended(other)}")
    }

    /** The read follows the file a `cond` condition requires, and that file's write of `:dep`'s key is the read's. */
    fun testAFileACondConditionRequiresWritesTheRead() {
        val (dep, other) = readers(
            "import Config\n\ncond do\n  Code.require_file(\"extra.exs\", __DIR__) == nil -> raise \"no\"\n  true -> :ok\nend\n",
            "config/extra.exs" to "import Config\nconfig :dep, :key, :other\n",
        )

        assertEquals("Elixir.Dep compiled different/0\nElixir.Other compiled equal/0", "${ended(dep)}\n${ended(other)}")
    }

    /** A `case` of a system read runs each arm that may be taken, and a raise in one leaves the read's keys known. */
    fun testACaseOfASystemReadLeavesTheKeysAfterItKnown() {
        val (dep, other) = readers(
            "import Config\n\ncase System.get_env(\"X\") do\n  nil -> raise \"no\"\n  _ -> :ok\nend\n\nconfig :dep, :key, :other\n",
        )

        assertEquals("Elixir.Dep compiled different/0\nElixir.Other compiled equal/0", "${ended(dep)}\n${ended(other)}")
    }

    /** The issue's example: a module reading the keys beside a system read and a build path, on 1.20.4 and 1.11.4. */
    fun testASettingFromSystemGetEnvLeavesOnlyItsKeyUnknown() {
        val root = project(
            "mix.exs" to MY_APP_MIX_EXS,
            "config/config.exs" to
                "import Config\n\nconfig :my_app, port: String.to_integer(System.get_env(\"PORT\") || \"4000\")\n" +
                "config :my_app, node_path: [Path.expand(\"../deps\", __DIR__), Mix.Project.build_path()]\nconfig :my_app, feature: true\n",
            "lib/feature.ex" to module("Feature", "Application.compile_env(:my_app, :feature)", "true"),
            "lib/listener.ex" to module("Listener", "Application.compile_env(:my_app, :port)", "4000"),
            "lib/node_path.ex" to module("NodePath", "Application.compile_env(:my_app, :node_path)", "[]"),
        )

        assertEquals(
            "Elixir.Feature compiled equal/0\nElixir.Listener compiled different/0 equal/0\nElixir.NodePath compiled different/0 equal/0",
            listOf("feature", "listener", "node_path").joinToString("\n") { ended(psi(root, "lib/$it.ex")) },
        )
    }

    /** `mix phx.new` 1.8.13's config: the esbuild key holds the build path, and `dev.exs` turns the dev routes on. */
    fun testAGeneratedConfigsBuildPathLeavesTheDevRoutesKnown() {
        val root = project(
            "config/config.exs" to
                "import Config\n\nconfig :esbuild,\n  version: \"0.17.11\",\n  app: [\n    args: ~w(js/app.js --bundle),\n" +
                "    cd: Path.expand(\"../assets\", __DIR__),\n" +
                "    env: %{\"NODE_PATH\" => [Path.expand(\"../deps\", __DIR__), Mix.Project.build_path()]}\n  ]\n\n" +
                "import_config \"#{config_env()}.exs\"\n",
            "config/dev.exs" to "import Config\n\nconfig :app, dev_routes: true\n",
            "lib/routes.ex" to module("Routes", "Application.compile_env(:app, :dev_routes)", "true"),
            "lib/esbuild.ex" to module("Esbuild", "Application.compile_env(:esbuild, :app)", "nil"),
        )

        assertEquals(
            "Elixir.Routes compiled equal/0\nElixir.Esbuild compiled different/0 equal/0",
            listOf("routes", "esbuild").joinToString("\n") { ended(psi(root, "lib/$it.ex")) },
        )
    }

    /**
     * A function the read made runs in the read's run, not its caller's, so the caller doesn't see what it writes. A known
     * divergence (#4509): Elixir defines `different/0`, as the later read sees the write.
     */
    fun testAWriteByAFunctionInAConfigValueIsNotSeen() {
        val root = project(
            "config/config.exs" to "import Config\n\nconfig :dep, setter: fn -> Application.put_env(:dep, :key, :other) end\nconfig :dep, key: :value\n",
            "lib/dep.ex" to module("Dep", "(Application.get_env(:dep, :setter).(); Application.get_env(:dep, :key))", ":value"),
        )
        library("dep", ebin(app("dep", "{key, value}")))

        assertEquals("Elixir.Dep compiled equal/0", ended(psi(root, "lib/dep.ex")))
    }

    /** A known divergence (#4509): Elixir defines `different/0`. */
    fun testAWriteByAFunctionNestedInAConfigValueIsNotSeen() {
        val root = project(
            "config/config.exs" to "import Config\n\nconfig :dep, setter: [run: {fn -> Application.put_env(:dep, :key, :other) end}]\nconfig :dep, key: :value\n",
            "lib/dep.ex" to module("Dep", "(elem(Application.get_env(:dep, :setter)[:run], 0).(); Application.get_env(:dep, :key))", ":value"),
        )
        library("dep", ebin(app("dep", "{key, value}")))

        assertEquals("Elixir.Dep compiled equal/0", ended(psi(root, "lib/dep.ex")))
    }

    /** A remote capture names its function, so it runs in its caller's run. */
    fun testARemoteCaptureInAConfigValueAnswersFromTheTable() {
        val root = project(
            "config/config.exs" to "import Config\n\nconfig :dep, key: &:erlang.is_atom/1\n",
            "lib/dep.ex" to module("Dep", "Application.get_env(:dep, :key).(:a)", "true"),
        )
        library("dep", ebin(app("dep", "{key, value}")))

        assertEquals("Elixir.Dep compiled equal/0", ended(psi(root, "lib/dep.ex")))
    }

    /** Copying each of the value's parts where it appears would take more than the IDE's heap. */
    fun testASharedConfigValueIsReadInBoundedWork() {
        assertSharedValueIsReadInBoundedWork("config :dep, :key, t\n")
    }

    fun testASharedValueDeepMergedInAConfigIsReadInBoundedWork() {
        assertSharedValueIsReadInBoundedWork("config :dep, :key, [a: t]\nconfig :dep, :key, [b: t]\n")
    }

    fun testASharedValueInAKeywordListResultIsReadInBoundedWork() {
        assertSharedValueIsReadInBoundedWork("[dep: [key: t]]\n")
    }

    fun testASharedKeywordListMergedWithItselfInAConfigIsMergedInBoundedWork() {
        assertSharedValueIsReadInBoundedWork("config :dep, :key, t\nconfig :dep, :key, t\n", "t = [a: t, b: t]\n")
    }

    fun testTwoSharedKeywordListsMergedInAConfigAreMergedInBoundedWork() {
        assertSharedValueIsReadInBoundedWork(
            "u = []\n${"u = [a: u, b: u]\n".repeat(40)}config :dep, :key, t\nconfig :dep, :key, u\n",
            "t = [a: t, b: t]\n",
        )
    }

    fun testTwoSharedMapsSetInArmsAreJoinedInBoundedWork() {
        assertSharedValueIsReadInBoundedWork(inArms("u = %{a: u, b: u}\n"), "t = %{a: t, b: t}\n")
    }

    fun testTwoSharedImproperListsSetInArmsAreJoinedInBoundedWork() {
        assertSharedValueIsReadInBoundedWork(inArms("u = [u | {u}]\n"), "t = [t | {t}]\n")
    }

    /** `u`, doubled forty times by [doubling] as `t` is, and arms over a system read setting `:dep`'s `:key` to `t` or `u`. */
    private fun inArms(doubling: String) =
        "u = []\n${doubling.repeat(40)}if System.get_env(\"X\") do\n  config :dep, :key, t\nelse\n  config :dep, :key, u\nend\n"

    /** A config file that doubles `t` forty times by [doubling], then ends in [last], answers a module reading `:dep`'s `:key` in bounded work. */
    private fun assertSharedValueIsReadInBoundedWork(last: String, doubling: String = "t = {t, t}\n") {
        val root = project(
            "config/config.exs" to "import Config\n\nt = []\n${doubling.repeat(40)}$last",
            "lib/dep.ex" to module("Dep", "Application.get_env(:dep, :key)", ":value"),
        )
        library("dep", ebin(app("dep", "{key, value}")))
        val file = psi(root, "lib/dep.ex")
        val expansion = whileCheckingIndicators(CancelAt(2_000_000)) {
            ExpanderThreads.onTheCallersThread {
                ReadAction.computeBlocking<FileExpansion, Throwable> { holder.expansion(file as ElixirFile, legInputs) }
            }
        }

        assertEquals("Elixir.Dep compiled different/0", render(expansion))
    }

    /** The result statement runs a second time for its value, which declining or not, the first run already said. */
    fun testALegacyResultsLastStatementSetsNoDeclineFlag() {
        val (dep, other) = readers("[dep: [key: :other]]\n")

        assertEquals("Elixir.Dep compiled different/0\nElixir.Other compiled equal/0", "${ended(dep)}\n${ended(other)}")
    }

    fun testAReadThatDeclinedNothingAnswersFromTheTable() {
        val (dep, other) = readers("import Config\n\nconfig :dep, :key, :other\nconfig :other, :unrelated, 1\n")

        assertEquals("Elixir.Dep compiled different/0\nElixir.Other compiled equal/0", "${ended(dep)}\n${ended(other)}")
    }

    /** Elixir reads `[]`, so the `.app`s answer, as they do where the read declined. */
    fun testAnUnknownLastValueWithNoConfigAnswersFromTheIndex() {
        val (dep, other) = readers("defmodule Helper do\nend\n")

        assertEquals("Elixir.Dep compiled equal/0\nElixir.Other compiled equal/0", "${ended(dep)}\n${ended(other)}")
    }

    /** A reader rests on what its own read read: another env's file, or a file outside the config, leaves it held. */
    fun testAnEditOutsideAReadersReadLeavesItsExpansionHeld() {
        val root = envReader()
        val reader = psi(root, "lib/dep.ex")
        val held = expansion(holder, reader)

        edit(project, psi(root, "config/test.exs"), "import Config\n\nconfig :dep, :key, :value\n")
        assertSame("test.exs", held, expansion(holder, reader))

        edit(project, psi(root, "lib/unrelated.ex"), "defmodule Unrelated do\n  def f, do: 1\nend\n")
        assertSame("an unrelated file", held, expansion(holder, reader))
    }

    fun testAnEditToAFileAReadImportedMovesAReader() {
        val root = envReader()
        val reader = psi(root, "lib/dep.ex")

        assertEquals("Elixir.Dep compiled different/0", ended(reader))

        edit(project, psi(root, "config/dev.exs"), "import Config\n\nconfig :dep, :key, :value\n")

        assertEquals("Elixir.Dep compiled equal/0", ended(reader))
    }

    /** Which `_build` env's config a dependency built in two reads isn't known, so the settings index answers. */
    fun testADependencyBuiltInTwoEnvsAnswersAsMainDoes() {
        val root = project(
            "config/config.exs" to "import Config\n\nconfig :dep, :key, :other\n",
            "deps/dep/mix.exs" to "defmodule Dep.MixProject do\n  use Mix.Project\n\n  def project, do: [app: :dep, version: \"0.1.0\"]\nend\n",
            "deps/dep/lib/in_dep.ex" to module("InDep", "Application.get_env(:dep, :key)", ":value"),
            "_build/dev/lib/dep/ebin/dep.app" to app("dep", "{key, value}"),
            "_build/test/lib/dep/ebin/dep.app" to app("dep", "{key, value}"),
        )
        PsiTestUtil.addExcludedRoot(module, root.findChild("deps")!!)
        IndexingTestUtil.waitUntilIndexesAreReady(project)

        assertEquals("Elixir.InDep compiled different/0 equal/0", ended(psi(root, "deps/dep/lib/in_dep.ex")))
    }

    /** Elixir's answer for `apply/3`, a capture and an `fn`: each is `config`, which only the evaluation sees. */
    fun testAConfigThroughAnApplyACaptureOrAnFnAnswersItsValue() {
        val (dep, other) = readers("import Config\n")
        val config = psi(dep.virtualFile.parent.parent, "config/config.exs")

        for ((what, setting) in listOf(
            "an apply" to "apply(Config, :config, [:dep, :key, :other])\n:ok",
            "a capture" to "set = &config/2\nset.(:dep, key: :other)\n:ok",
            "an fn in a variable" to "set = fn app, key, value -> config(app, key, value) end\nset.(:dep, :key, :other)\n:ok",
        )) {
            edit(project, config, "import Config\n\n$setting\n")

            assertEquals(what, "Elixir.Dep compiled different/0\nElixir.Other compiled equal/0", "${ended(dep)}\n${ended(other)}")
        }
    }

    /**
     * Elixir's answer depends on what loading the app does to the write, which isn't read: `:value` for a key its `.app`
     * declares unless the write persists, `:other` otherwise. So any key of a written app is unknown.
     */
    fun testAWriteInAReadLeavesItsAppUnknown() {
        val root = project(
            "config/config.exs" to "import Config\n",
            "lib/dep.ex" to module("Dep", "Application.get_env(:dep, :key)", ":value"),
            "lib/undeclared.ex" to module("Undeclared", "Application.get_env(:dep, :other_key)", "nil"),
            "lib/other.ex" to module("Other", "Application.get_env(:other, :key)", ":value"),
        )
        library("dep", ebin(app("dep", "{key, value}")))
        library("other", ebin(app("other", "{key, value}"), "other"))
        val config = psi(root, "config/config.exs")
        val files = listOf("dep", "undeclared", "other").map { psi(root, "lib/$it.ex") }

        for ((what, write) in listOf(
            "an Erlang apply" to ":erlang.apply(Application, :put_env, [:dep, :key, :other])",
            "an Erlang apply persistent" to ":erlang.apply(Application, :put_env, [:dep, :key, :other, [persistent: true]])",
            "an undeclared key" to ":erlang.apply(Application, :put_env, [:dep, :other_key, :other])",
            "a direct put_env" to "Application.put_env(:dep, :key, :other)",
        )) {
            edit(project, config, "import Config\n\n$write\n:ok\n")

            assertEquals(
                what,
                "Elixir.Dep compiled different/0 equal/0\nElixir.Undeclared compiled different/0 equal/0\nElixir.Other compiled equal/0",
                files.joinToString("\n") { ended(it) },
            )
        }
    }

    fun testAKeyNoConfigSetsOfTheCompilingAppIsUnset() {
        val root = project("lib/own.ex" to module("Own", "Application.get_env(:app, :key)", "nil"))

        assertEquals("Elixir.Own compiled equal/0", ended(psi(root, "lib/own.ex")))
    }

    fun testTheCompilingAppsMixExsEnvIsUnsetWhileItCompiles() {
        val root = projectWithItsOwnEnv()

        assertEquals("Elixir.Own compiled different/0", ended(psi(root, "lib/own.ex")))
    }

    fun testACompileEnvOfTheCompilingAppGivesItsDefault() {
        val root = project("lib/own.ex" to module("Own", "Application.compile_env(:app, :key, [])", "[]"))

        assertEquals("Elixir.Own compiled equal/0", ended(psi(root, "lib/own.ex")))
    }

    /** `a` is loaded while `b` compiles, so `b`'s read of `a`'s key stays unknown. */
    fun testAnUmbrellaAppReadsItsOwnKeyAsUnset() {
        val root = project(
            "mix.exs" to projectMixExs("[apps_path: \"apps\", version: \"0.1.0\"]"),
            "apps/a/mix.exs" to projectMixExs("[app: :a, version: \"0.1.0\"]"),
            "apps/b/mix.exs" to
                projectMixExs("[app: :b, version: \"0.1.0\", deps: deps()]", "defp deps, do: [{:a, in_umbrella: true}]"),
            "apps/a/lib/a.ex" to module("A", "Application.get_env(:a, :k)", "nil"),
            "apps/b/lib/b.ex" to module("B", "Application.get_env(:a, :k)", "nil"),
        )

        assertEquals("Elixir.A compiled equal/0", ended(psi(root, "apps/a/lib/a.ex")))
        assertEquals("the sibling", "Elixir.B compiled different/0 equal/0", ended(psi(root, "apps/b/lib/b.ex")))
    }

    fun testADependencysFileReadsItsOwnKeyAsUnset() {
        assertADependencysFileReadsItsOwnKeyAsUnset("dep", "deps/dep", "\"~> 1.0\"")
    }

    fun testAPathDependencysFileReadsItsOwnKeyAsUnset() {
        assertADependencysFileReadsItsOwnKeyAsUnset("pdep", "pdep", "path: \"pdep\"")
    }

    /** [dep], in [folder] and required as [requirement], reads its own key as unset, and the project its `.app`'s value. */
    private fun assertADependencysFileReadsItsOwnKeyAsUnset(dep: String, folder: String, requirement: String) {
        val root = project(
            "mix.exs" to projectMixExs("[app: :app, deps: deps()]", "defp deps, do: [{:$dep, $requirement}]"),
            "$folder/mix.exs" to projectMixExs("[app: :$dep, version: \"0.1.0\"]"),
            "$folder/lib/r.ex" to module("R", "Application.get_env(:$dep, :key)", "nil"),
            "lib/root.ex" to module("Root", "Application.get_env(:$dep, :key)", ":value"),
        )
        library(dep, ebin(app(dep, "{key, value}"), dep))

        assertEquals("Elixir.R compiled equal/0", ended(psi(root, "$folder/lib/r.ex")))
        assertEquals("the project's file", "Elixir.Root compiled equal/0", ended(psi(root, "lib/root.ex")))
    }

    /** `use Gettext.Backend`'s shape: a `Keyword.fetch!/2` of options merged with the compiling app's own env. */
    fun testALoggerMacroAfterACompileEnvOfTheCompilingAppCompiles() {
        val root = project(
            "lib/g.ex" to """
                |defmodule G do
                |  @opts Keyword.merge([interpolation: :i], Application.compile_env(:app, G, []))
                |  @i Keyword.fetch!(@opts, :interpolation)
                |  require Logger
                |  def f, do: Logger.error("x")
                |end
                |
            """.trimMargin(),
        )

        assertEquals("Elixir.G compiled f/0", ended(psi(root, "lib/g.ex")))
    }

    /** Mix sets the key around the compile, over any value config gives it. */
    fun testTheCompilingAppIsLoggersCompileTimeApplication() {
        val read = "Application.get_env(:logger, :compile_time_application)"
        val root = project(
            "mix.exs" to projectMixExs("[app: :app, deps: deps()]", "defp deps, do: [{:dep, \"~> 1.0\"}]"),
            "config/config.exs" to "import Config\n",
            "deps/dep/mix.exs" to projectMixExs("[app: :dep, version: \"0.1.0\"]"),
            "deps/dep/lib/r.ex" to module("R", read, ":dep"),
            "lib/own.ex" to module("Own", read, ":app"),
        )
        val own = psi(root, "lib/own.ex")

        assertEquals("Elixir.Own compiled equal/0", ended(own))
        assertEquals("the dependency's file", "Elixir.R compiled equal/0", ended(psi(root, "deps/dep/lib/r.ex")))

        edit(project, psi(root, "config/config.exs"), "import Config\n\nconfig :logger, compile_time_application: :other\n")

        assertEquals("config setting the key", "Elixir.Own compiled equal/0", ended(own))
    }

    /** A file in an app's `_build` that Mix may compile is compiled as that app, as one in the app's own folder is. */
    fun testAFileInAnUmbrellaAppsBuildCompilesAsThatApp() {
        val read = "Application.get_env(:logger, :compile_time_application)"
        val root = project(
            "mix.exs" to projectMixExs("[apps_path: \"apps\"]"),
            "apps/a/mix.exs" to projectMixExs("[app: :a, build_path: \"../../_build\", deps_path: \"../../deps\", elixirc_paths: Paths.all()]"),
            "_build/dev/lib/a/priv/x.ex" to module("X", read, ":a"),
        )

        assertEquals("Elixir.X compiled equal/0", ended(psi(root, "_build/dev/lib/a/priv/x.ex")))
    }

    /** A file in a dependency's build is compiled as the dependency, whose app names the build, not as the project. */
    fun testAFileInADependencysBuildCompilesAsTheDependency() {
        val read = "Application.get_env(:logger, :compile_time_application)"
        val root = project(
            "mix.exs" to projectMixExs("[app: :app, elixirc_paths: Paths.all()]"),
            "_build/dev/lib/jason/priv/x.ex" to module("X", read, ":jason"),
        )

        assertEquals("Elixir.X compiled equal/0", ended(psi(root, "_build/dev/lib/jason/priv/x.ex")))
    }

    /** Mix builds each app of an umbrella checked out as a dependency as a dependency of its own, under its app. */
    fun testAnAppOfAnUmbrellaDependencyCompilesAsItsApp() {
        val read = "Application.get_env(:logger, :compile_time_application)"
        val root = project(
            "mix.exs" to projectMixExs("[app: :app, deps: deps()]", "defp deps, do: [{:umb, path: \"deps/umb\"}]"),
            "deps/umb/mix.exs" to projectMixExs("[apps_path: \"apps\", version: \"0.1.0\"]"),
            "deps/umb/apps/a/mix.exs" to projectMixExs("[app: :a, version: \"0.1.0\"]"),
            "deps/umb/apps/a/lib/r.ex" to module("R", read, ":a"),
        )

        assertEquals("Elixir.R compiled equal/0", ended(psi(root, "deps/umb/apps/a/lib/r.ex")))
    }

    /** A `subdir:` into a checkout whose `mix.exs` writes its app as an attribute is built under the declared app, not the subdirectory's name. */
    fun testADependencyFromASubdirWritingItsAppAsAnAttributeCompilesAsItsDeclaredApp() {
        val read = "Application.get_env(:logger, :compile_time_application)"
        val root = project(
            "mix.exs" to projectMixExs("[app: :app, deps: deps()]", "defp deps, do: [{:foo, path: \"deps/foo\"}]"),
            "deps/foo/libs/foo_core/mix.exs" to "defmodule Foo.MixProject do\n  use Mix.Project\n  @app :foo\n\n  def project, do: [app: @app, version: \"0.1.0\"]\nend\n",
            "deps/foo/libs/foo_core/lib/r.ex" to module("R", read, ":foo"),
            "deps/foo/libs/foo_core/lib/s.ex" to module("S", read, ":foo"),
        )

        assertEquals("Elixir.R compiled equal/0", ended(psi(root, "deps/foo/libs/foo_core/lib/r.ex")))
        assertEquals("Elixir.S compiled equal/0", ended(psi(root, "deps/foo/libs/foo_core/lib/s.ex")))
    }

    /** A `path:` dep into a checkout under the app the project declares it by, whose `mix.exs` writes its app as an attribute, is built under the declared app. */
    fun testAPathDepIntoACheckoutWritingItsAppAsAnAttributeCompilesAsItsDeclaredApp() {
        val read = "Application.get_env(:logger, :compile_time_application)"
        val root = project(
            "mix.exs" to projectMixExs("[app: :app, deps: deps()]", "defp deps, do: [{:foo_core, path: \"deps/mono/packages/foo_core\"}]"),
            "deps/mono/packages/foo_core/mix.exs" to "defmodule FooCore.MixProject do\n  use Mix.Project\n  @app :foo_core\n\n  def project, do: [app: @app, version: \"0.1.0\"]\nend\n",
            "deps/mono/packages/foo_core/lib/r.ex" to module("R", read, ":foo_core"),
        )

        assertEquals("Elixir.R compiled equal/0", ended(psi(root, "deps/mono/packages/foo_core/lib/r.ex")))
    }

    /** The same where a dependency, not the project, declares the `path:` dep: Mix builds it under the name that dependency gives. */
    fun testAPathDepDeclaredByADependencyWritingItsAppAsAnAttributeCompilesAsItsDeclaredApp() {
        val read = "Application.get_env(:logger, :compile_time_application)"
        val root = project(
            "mix.exs" to projectMixExs("[app: :app, deps: deps()]", "defp deps, do: [{:parent, path: \"deps/parent\"}]"),
            "deps/parent/mix.exs" to projectMixExs("[app: :parent, deps: deps()]", "defp deps, do: [{:local, path: \"../local_src\"}]"),
            "deps/local_src/mix.exs" to "defmodule Local.MixProject do\n  use Mix.Project\n  @app :local\n\n  def project, do: [app: @app, version: \"0.1.0\"]\nend\n",
            "deps/local_src/lib/r.ex" to module("R", read, ":local"),
        )

        assertEquals("Elixir.R compiled equal/0", ended(psi(root, "deps/local_src/lib/r.ex")))
    }

    /** The same where the dependency declaring the `path:` dep is a fetched one, checked out into the deps folder. */
    fun testAPathDepDeclaredByAFetchedDependencyWritingItsAppAsAnAttributeCompilesAsItsDeclaredApp() {
        val read = "Application.get_env(:logger, :compile_time_application)"
        val root = project(
            "mix.exs" to projectMixExs("[app: :app, deps: deps()]", "defp deps, do: [{:fetched, \"~> 1.0\"}]"),
            "deps/fetched/mix.exs" to projectMixExs("[app: :fetched, deps: deps()]", "defp deps, do: [{:local, path: \"../local_src\"}]"),
            "deps/local_src/mix.exs" to "defmodule Local.MixProject do\n  use Mix.Project\n  @app :local\n\n  def project, do: [app: @app, version: \"0.1.0\"]\nend\n",
            "deps/local_src/lib/r.ex" to module("R", read, ":local"),
        )

        assertEquals("Elixir.R compiled equal/0", ended(psi(root, "deps/local_src/lib/r.ex")))
    }

    /** An app of an umbrella checked out as a dependency is built under its folder's name though it writes its `app:` as an attribute. */
    fun testAnAppOfAnUmbrellaDependencyWritingItsAppAsAnAttributeCompilesAsItsApp() {
        val read = "Application.get_env(:logger, :compile_time_application)"
        val root = project(
            "mix.exs" to projectMixExs("[app: :app, deps: deps()]", "defp deps, do: [{:umb, path: \"deps/umb\"}]"),
            "deps/umb/mix.exs" to projectMixExs("[apps_path: \"apps\", version: \"0.1.0\"]"),
            "deps/umb/apps/a/mix.exs" to "defmodule A.MixProject do\n  use Mix.Project\n  @app :a\n\n  def project, do: [app: @app, version: \"0.1.0\"]\nend\n",
            "deps/umb/apps/a/lib/r.ex" to module("R", read, ":a"),
        )

        assertEquals("Elixir.R compiled equal/0", ended(psi(root, "deps/umb/apps/a/lib/r.ex")))
    }

    /** The same through an umbrella that is itself an app of the umbrella checked out as a dependency. */
    fun testAnAppOfAnUmbrellaAppOfAnUmbrellaDependencyWritingItsAppAsAnAttributeCompilesAsItsApp() {
        val read = "Application.get_env(:logger, :compile_time_application)"
        val root = project(
            "mix.exs" to projectMixExs("[app: :app, deps: deps()]", "defp deps, do: [{:umb, path: \"deps/umb\"}]"),
            "deps/umb/mix.exs" to projectMixExs("[apps_path: \"apps\", version: \"0.1.0\"]"),
            "deps/umb/apps/inner/mix.exs" to projectMixExs("[apps_path: \"apps\", version: \"0.1.0\"]"),
            "deps/umb/apps/inner/apps/x/mix.exs" to "defmodule X.MixProject do\n  use Mix.Project\n  @app :x\n\n  def project, do: [app: @app, version: \"0.1.0\"]\nend\n",
            "deps/umb/apps/inner/apps/x/lib/r.ex" to module("R", read, ":x"),
        )

        assertEquals("Elixir.R compiled equal/0", ended(psi(root, "deps/umb/apps/inner/apps/x/lib/r.ex")))
    }

    /** An app of an umbrella below the checkout, as a `subdir:` of a repository gives, is built under its folder's name though it writes its `app:` as an attribute. */
    fun testAnAppOfAnUmbrellaBelowADependencyCheckoutWritingItsAppAsAnAttributeCompilesAsItsApp() {
        val read = "Application.get_env(:logger, :compile_time_application)"
        val root = project(
            "mix.exs" to projectMixExs("[app: :app, deps: deps()]", "defp deps, do: [{:mono, path: \"deps/mono\"}]"),
            "deps/mono/packages/umb/mix.exs" to projectMixExs("[apps_path: \"apps\", version: \"0.1.0\"]"),
            "deps/mono/packages/umb/apps/a/mix.exs" to "defmodule A.MixProject do\n  use Mix.Project\n  @app :a\n\n  def project, do: [app: @app, version: \"0.1.0\"]\nend\n",
            "deps/mono/packages/umb/apps/a/lib/r.ex" to module("R", read, ":a"),
        )

        assertEquals("Elixir.R compiled equal/0", ended(psi(root, "deps/mono/packages/umb/apps/a/lib/r.ex")))
    }

    /** A content root with no `mix.exs` of its own is compiled by the project above it, under that project's app and config. */
    fun testAContentRootWithNoMixExsCompilesAsTheProjectAboveIt() {
        val directory = createTempDir("app")
        listOf(
            "mix.exs" to projectMixExs("[app: :app]"),
            "config/config.exs" to "import Config\n\nconfig :app, key: :outer\n",
            "lib/r.ex" to module("R", "Application.compile_env(:app, :key)", ":outer"),
            "lib/a.ex" to module("A", "Application.get_env(:logger, :compile_time_application)", ":app"),
        ).forEach { (path, text) -> FileUtil.writeToFile(File(directory, path), text) }
        val lib = writtenFolder(directory).findChild("lib")!!
        PsiTestUtil.addContentRoot(module, lib)
        IndexingTestUtil.waitUntilIndexesAreReady(project)

        assertEquals("Elixir.R compiled equal/0", ended(psi(lib, "r.ex")))
        assertEquals("the compiling app", "Elixir.A compiled equal/0", ended(psi(lib, "a.ex")))
    }

    /**
     * Mix compiles every `.ex` under the project's `elixirc_paths`, so a file under a nested `mix.exs` there, whose own
     * paths don't name it, compiles under the project's app and config.
     */
    fun testAFileUnderANestedMixExsInTheProjectsPathsCompilesAsTheProject() {
        val root = project(
            "config/config.exs" to "import Config\n\nconfig :app, key: :outer\n",
            "lib/nested/mix.exs" to "defmodule Nested.MixProject do\n  use Mix.Project\n\n  def project, do: [app: :nested]\nend\n",
            "lib/nested/config/config.exs" to "import Config\n\nconfig :app, key: :nested\n",
            "lib/nested/r.ex" to module("R", "Application.get_env(:logger, :compile_time_application)", ":app"),
            "lib/nested/k.ex" to module("K", "Application.compile_env(:app, :key)", ":outer"),
        )

        assertEquals("Elixir.R compiled equal/0", ended(psi(root, "lib/nested/r.ex")))
        assertEquals("the project's config", "Elixir.K compiled equal/0", ended(psi(root, "lib/nested/k.ex")))
    }

    /** `Logger`'s `application:` branch asks for the working directory, which a decline the walk went past leaves unknown. */
    fun testALoggerMacroAfterADeclineTheWalkWentOnPastStops() {
        val root = project(
            "lib/g.ex" to """
                |defmodule E do
                |  _ = :persistent_term.get(:x, nil)
                |end
                |
                |defmodule G do
                |  require Logger
                |  def f, do: Logger.error("x")
                |end
                |
            """.trimMargin(),
        )

        assertEquals("Elixir.E compiled\nElixir.G stopped", ended(psi(root, "lib/g.ex")))
    }

    fun testAnOwnAppNamedThroughAnAttributeReadsItselfAsToday() {
        val root = project(
            "mix.exs" to projectMixExs("[app: @app, version: \"0.1.0\"]", "@app :app"),
            "lib/own.ex" to module("Own", "Application.get_env(:app, :key)", "nil"),
        )

        assertEquals("Elixir.Own compiled different/0 equal/0", ended(psi(root, "lib/own.ex")))
    }

    /** Mix doesn't compile a script, so the app is loaded with its env, and Logger's key isn't set around it. */
    fun testAScriptReadsTheAppsKeyAsToday() {
        val root = project(
            "test/a_test.exs" to
                module("ATest", "Application.get_env(:app, :key)", ":value") +
                module("ALogger", "Application.get_env(:logger, :compile_time_application)", "nil"),
        )

        assertEquals(
            "Elixir.ATest compiled different/0 equal/0\nElixir.ALogger compiled equal/0",
            ended(psi(root, "test/a_test.exs")),
        )
    }

    fun testAConfigWriteOfTheCompilingAppLeavesItsKeysUnknown() {
        val root = project(
            "config/config.exs" to "import Config\n\nApplication.put_env(:app, :other, 1)\n",
            "lib/own.ex" to module("Own", "Application.get_env(:app, :key)", "nil"),
        )

        assertEquals("Elixir.Own compiled different/0 equal/0", ended(psi(root, "lib/own.ex")))
    }

    /** The public env may answer code that runs with the app started, so it keeps the answers of a loaded app. */
    fun testARuntimeReadOfTheCompilingAppsEnvIsAsToday() {
        val own = psi(projectWithItsOwnEnv(), "lib/own.ex")

        val answers = ReadAction.nonBlocking(Callable {
            val env = holder.appEnv(legInputs, own)

            listOf(env.of("app", OtpErlangAtom("key")), env.of("logger", OtpErlangAtom("compile_time_application")))
        }).executeSynchronously()

        assertEquals(listOf(AppEnvValue.Unreadable(AppEnv.APP_FILE_VALUE), AppEnvValue.Declared(OtpErlangAtom("nil"))), answers)
    }

    /** `mix.exs` declares `env:`, and its built `.app`, left in content as Mix sync leaves it, holds the same key. */
    private fun projectWithItsOwnEnv() =
        project(
            "mix.exs" to projectMixExs("[app: :app, version: \"0.1.0\"]", "def application, do: [env: [key: :value]]"),
            "_build/dev/lib/app/ebin/app.app" to app("app", "{key, value}"),
            "lib/own.ex" to module("Own", "Application.get_env(:app, :key)", ":value"),
        )

    /** A completion copy has no virtual file, and runs as the script it copies does: alone, assuming no written key. */
    fun testACompletionCopyOfAScriptIsSequentialAsItsFile() {
        val written = "defmodule A do\n  Application.put_env(:dep, :new, :mine)\n  _ = Application.get_env(:dep, :new)\n  :ok = :bad\nend"
        val script = psi(project("priv/s.exs" to written), "priv/s.exs")
        val copy = completionCopy(script)

        assertEquals("the file", "raised []", defines(holder, script))
        assertEquals("the copy", "raised []", defines(holder, copy))
    }

    fun testAConfigOfAWrittenKeyAnswersTheConfig() {
        val (dep, _) = readers("import Config\n\nApplication.put_env(:dep, :key, :x)\nconfig :dep, :key, :other\n")
        val config = psi(dep.virtualFile.parent.parent, "config/config.exs")

        assertEquals("the write first", "Elixir.Dep compiled different/0", ended(dep))

        edit(project, config, "import Config\n\nconfig :dep, :key, :other\nApplication.put_env(:dep, :key, :x)\n")

        assertEquals("the write after", "Elixir.Dep compiled different/0", ended(dep))
    }

    /** The issue's example: what `mix compile` and `mix test` print for it, on Elixir 1.20.4 and 1.11.4. */
    fun testAModuleBodyReadsItsBuildsConfig() {
        val body = "  @repo Application.compile_env(:my_app, MyApp.Repo)\n" +
            "  if @repo == [log: false, pool_size: 2], do: def(dev_repo, do: 1)\n" +
            "  if @repo == [pool_size: 10, log: false], do: def(test_repo, do: 1)\n" +
            "  if Application.compile_env(:my_app, :feature), do: def(feature, do: :on)\n"
        val root = project(
            "mix.exs" to MY_APP_MIX_EXS,
            "config/config.exs" to
                "import Config\n\nconfig :my_app, MyApp.Repo, pool_size: 10, log: false\nconfig :my_app, feature: true\n\nimport_config \"#{config_env()}.exs\"\n",
            "config/dev.exs" to "import Config\n\nconfig :my_app, MyApp.Repo, pool_size: 2\n",
            "config/test.exs" to "import Config\n\nconfig :my_app, feature: false\n",
            "lib/my_app.ex" to "defmodule MyApp do\n${body}end\n",
            "test/support/my_app_test_support.ex" to "defmodule MyAppTestSupport do\n${body}end\n",
        )

        assertEquals("Elixir.MyApp compiled dev_repo/0 feature/0", ended(psi(root, "lib/my_app.ex")))
        assertEquals("Elixir.MyAppTestSupport compiled test_repo/0", ended(psi(root, "test/support/my_app_test_support.ex")))
    }

    /** Where only one arm of the config sets a key, the dependency's `.app` says what else it may be: here a function that writes. */
    fun testAKeyOneArmSetsMayBeWhatTheAppFileSays() {
        val reads = listOf("Missing" to "missing", "Listed" to "listed", "Hooked" to "hook")
        val root = project(
            "config/config.exs" to "import Config\n\nconfig :demo, z: 1\n" +
                "if System.get_env(\"X\", \"a\") == \"b\", do: config(:dep, missing: [:a], listed: [:a], hook: [:a])\n",
            "lib/dep.ex" to "defmodule Dep do\n  def hook(_, _), do: (File.cd!(\"lib\"); {:done, 1})\nend\n",
            *reads.map { (name, key) ->
                "lib/$key.ex" to module(name, "File.cwd!()", "nil", "  _ = Enum.map(Application.get_env(:dep, :$key, []), & &1)\n")
            }.toTypedArray(),
        )
        library("dep", ebin(app("dep", "{listed, [b]}, {hook, fun 'Elixir.Dep':hook/2}")))

        assertEquals(
            "Elixir.Missing compiled different/0\nElixir.Listed compiled different/0\nElixir.Hooked compiled different/0 equal/0",
            reads.joinToString("\n") { (_, key) -> ended(psi(root, "lib/$key.ex")) },
        )
    }

    /** A module reading `:dep`'s `:key`, which `dev.exs` sets, beside `test.exs` and a file no read reaches. */
    private fun envReader(): VirtualFile {
        val root = project(
            "config/config.exs" to "import Config\n\nimport_config \"#{config_env()}.exs\"\n",
            "config/dev.exs" to "import Config\n\nconfig :dep, :key, :other\n",
            "config/test.exs" to "import Config\n",
            "lib/dep.ex" to module("Dep", "Application.get_env(:dep, :key)", ":value"),
            "lib/unrelated.ex" to "defmodule Unrelated do\nend\n",
        )
        library("dep", ebin(app("dep", "{key, value}")))

        return root
    }

    /** The modules reading `:dep`'s and `:other`'s `:key`, each declared `:value`, under the config file [config]. */
    private fun readers(config: String, vararg imported: Pair<String, String>): Pair<PsiFile, PsiFile> {
        val root = project(
            "config/config.exs" to config,
            *imported,
            "lib/dep.ex" to module("Dep", "Application.get_env(:dep, :key)", ":value"),
            "lib/other.ex" to module("Other", "Application.get_env(:other, :key)", ":value"),
        )
        library("dep", ebin(app("dep", "{key, value}")))
        library("other", ebin(app("other", "{key, value}"), "other"))

        return psi(root, "lib/dep.ex") to psi(root, "lib/other.ex")
    }

    /** How [file]'s module ended, from the held expansion, which a fresh one equals, with what it defined if it compiled. */
    private fun ended(file: PsiFile): String {
        val held = render(expansion(holder, file))

        assertEquals("${file.name} held against fresh", render(freshExpansion(project, file)), held)

        return held
    }

    private fun render(expansion: FileExpansion): String =
        expansion.modules.joinToString("\n") { result ->
            when (result.ended) {
                ExpansionResult.Ended.Compiled ->
                    (listOf("${result.module} compiled") + result.table.entries.map { "${it.key.name}/${it.key.arity}" }.sorted())
                        .joinToString(" ")
                is ExpansionResult.Ended.Stopped -> "${result.module} stopped"
                else -> "${result.module} ${result.ended}"
            }
        }

    /** The dependency [app]'s `ebin`, outside the project's content, holding only its `.app` file, [text]. */
    private fun ebin(text: String, app: String = "dep"): VirtualFile {
        val directory = createTempDir("$app-ebin")
        FileUtil.writeToFile(File(directory, "$app.app"), text)

        return writtenFolder(directory)
    }

    private fun library(name: String, vararg ebins: VirtualFile) {
        ModuleRootModificationUtil.addModuleLibrary(module, name, ebins.map { it.url }, emptyList())
        IndexingTestUtil.waitUntilIndexesAreReady(project)
    }

    private companion object {
        /** The issue's `mix.exs`, for `:my_app`. */
        const val MY_APP_MIX_EXS =
            "defmodule MyApp.MixProject do\n  use Mix.Project\n\n  def project, do: [app: :my_app, version: \"0.1.0\", elixir: \"~> 1.11\"]\nend\n"

        fun app(name: String, env: String) = "{application, $name, [{vsn, \"0.1.0\"}, {modules, []}, {env, [$env]}]}.\n"

        /** `Dep`, which runs [statements], then defines `equal/0` where `:dep`'s key is `:value`, else `different/0`. */
        fun past(statements: String) = module("Dep", "Application.get_env(:dep, :key)", ":value", "  $statements\n")

        /**
         * A module running [statements], then defining `equal/0` where [read] gives [value] and `different/0` where it
         * doesn't.
         */
        fun module(name: String, read: String, value: String, statements: String = "") =
            "defmodule $name do\n$statements  if $read == $value, do: def(equal, do: 1)\n" +
                "  if $read != $value, do: def(different, do: 1)\nend\n"

        /** `App.Helper`, whose `__using__/1` aliases [module] as `C`. */
        fun helper(module: String) =
            "defmodule App.Helper do\n  defmacro __using__(_) do\n    quote do\n      alias $module, as: C\n    end\n  end\nend\n"
    }
}
