package org.elixir_lang.expander

import com.intellij.openapi.application.ReadAction
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.testFramework.IndexingTestUtil
import com.intellij.util.system.OS
import org.elixir_lang.model.psi.config.ConfigFiles
import java.util.concurrent.Callable

/**
 * A project's config read as `Config.Reader.read_imports!/2` reads it. Each expected table and file list is what that
 * gave for the fixture on Elixir 1.20.4 and 1.11.4, unless a row says otherwise.
 */
class ConfigReadHeavyTest : ConfigHeavyTestCase() {
    fun testImportConfigOfTheEnvFile() {
        val configEnv = project(
            CONFIG to "import Config\n\nconfig :app, k: 1, nested: [a: 1]\nimport_config \"#{config_env()}.exs\"\n",
            DEV to "import Config\n\nconfig :app, k: 2, nested: [b: 2]\n",
        )

        assertEquals("[{app,[{k,2},{nested,[{a,1},{b,2}]}]}] [config/dev.exs, config/config.exs]", read(configEnv))

        val mixEnv = project(
            CONFIG to "import Config\n\nconfig :app, k: 1\nimport_config \"#{Mix.env()}.exs\"\n",
            DEV to "import Config\n\nconfig :app, k: 2\n",
        )

        assertEquals("[{app,[{k,2}]}] [config/dev.exs, config/config.exs]", read(mixEnv))
    }

    /** Elixir raises at a form none of its clauses takes, which ends the read as any raise does. */
    fun testAFormElixirHasNoClauseForRaises() = assertEquals("raised", keys("config :app, k: 1\ncond do: []", "k"))

    /** A module that raises at such a form ends the read wherever Elixir runs the module, as one with an error does. */
    fun testAModuleThatRaisesAtAFormElixirHasNoClauseForRaises() {
        for (body in listOf("cond do: []", "nope()")) {
            for (module in listOf(
                "defmodule M do\n  $body\nend",
                "defmodule M do\n  defmodule N do\n    $body\n  end\nend",
                "if true do\n  defmodule M do\n    $body\n  end\nend",
            )) {
                assertEquals(module, "raised", keysInOwnRoot("config :app, k: 1\n$module", listOf("k")))
            }
        }
    }

    fun testAFileExistsGuardedImportIsFollowed() {
        val present = project(CONFIG to GUARDED, DEV to "import Config\n\nconfig :app, k: 2\n")

        assertEquals("[{app,[{k,2}]}] [config/dev.exs, config/config.exs]", read(present))

        val absent = project(CONFIG to GUARDED)

        assertEquals("[{app,[{k,1}]}] [config/config.exs]", read(absent))
    }

    /** `Code.eval_string/1` reads a list of code points as it reads a string. */
    fun testAnEvaluatedListOfCodePointsIsItsText() {
        val root = project(CONFIG to "import Config\n\nconfig :app, k: elem(Code.eval_string([?1, ?\\s, ?+, ?\\s, ?2]), 0), s: elem(Code.eval_string(\"1 + 2\"), 0)\n")

        assertEquals("[{app,[{k,3},{s,3}]}] [config/config.exs]", read(root))
    }

    /** Past no guard, the missing file's `File.Error` ends the read, and so the build. */
    fun testAnUnguardedImportOfAMissingFileLeavesEveryKeyUnknown() {
        val root = project(CONFIG to "import Config\n\nconfig :app, k: 1\nimport_config \"#{Mix.env()}.exs\"\n")

        assertEquals("unknown", read(root))
    }

    fun testARelativeImportFromANestedApp() {
        val root = project(
            CONFIG to "import Config\n\nconfig :shared, k: 1\n",
            "apps/a/mix.exs" to MIX_EXS,
            "apps/a/lib/reader.ex" to READER,
            "apps/a/config/config.exs" to "import Config\n\nconfig :app, k: 2\nimport_config \"../../../config/config.exs\"\n",
        )

        assertEquals(
            "[{app,[{k,2}]},{shared,[{k,1}]}] [config/config.exs, apps/a/config/config.exs]",
            read(root, reader = "apps/a/lib/reader.ex"),
        )
    }

    /** A file in the project's build reads the config of the project whose build it is. */
    fun testAFileInTheProjectsBuildReadsItsConfig() {
        val root = project(CONFIG to "import Config\n\nconfig :app, k: 1\n", "_build/test/lib/app/priv/seeds.exs" to "")

        assertEquals("[{app,[{k,1}]}] [config/config.exs]", read(root, reader = "_build/test/lib/app/priv/seeds.exs"))
    }

    /** An umbrella's apps share its `_build`, so a file under `lib/<app>` reads the config of the app it names. */
    fun testAFileInAnUmbrellasBuildReadsTheConfigOfTheAppItIsUnder() {
        val root = umbrellaWithAnApp("_build/test/lib/a/priv/seeds.exs")

        assertEquals("[{a,[{k,2}]}] [apps/a/config/config.exs]", read(root, reader = "_build/test/lib/a/priv/seeds.exs"))
    }

    /** A dependency's build in an umbrella's `_build` reads the umbrella's config, which Mix compiles it with. */
    fun testADependencysFileInAnUmbrellasBuildReadsTheUmbrellasConfig() {
        val root = umbrellaWithAnApp("_build/test/lib/jason/priv/seeds.exs")

        assertEquals("[{a,[{k,1}]}] [config/config.exs]", read(root, reader = "_build/test/lib/jason/priv/seeds.exs"))
    }

    /** An umbrella whose config sets `:a`'s `k` to 1 and its app `a`, whose own config sets it to 2, with [built] in its `_build`. */
    private fun umbrellaWithAnApp(built: String): VirtualFile = project(
        "mix.exs" to "defmodule Umbrella.MixProject do\n  use Mix.Project\n\n  def project, do: [apps_path: \"apps\"]\nend\n",
        CONFIG to "import Config\n\nconfig :a, k: 1\n",
        "apps/a/mix.exs" to "defmodule A.MixProject do\n  use Mix.Project\n\n  def project, do: [app: :a, version: \"0.1.0\"]\nend\n",
        "apps/a/config/config.exs" to "import Config\n\nconfig :a, k: 2\n",
        built to "",
    )

    /** Mix doesn't change directory for `import_config`: an imported file's relative paths are from the reading project. */
    fun testAnImportedFilesRelativePathsAreFromTheReadingProject() {
        val root = project(
            CONFIG to "import Config\nimport_config \"../shared/shared.exs\"\n",
            "config/enabled" to "",
            "shared/mix.exs" to MIX_EXS,
            "shared/shared.exs" to
                "import Config\nconfig :app, k: File.exists?(\"config/enabled\"), rel: Path.relative_to_cwd(__DIR__) == \"shared\"\n",
        )

        assertEquals(
            "[{app,[{k,true},{rel,true}]}] [shared/shared.exs, config/config.exs]",
            read(root),
        )
    }

    /**
     * A path with a drive is relative off Windows, so `File.exists?` reads it from the project's directory. Windows,
     * where it is absolute, can't make the `c:` directory the case needs.
     */
    fun testAPathWithADriveIsRelativeOffWindows() {
        if (OS.CURRENT == OS.Windows) return

        val root = project(CONFIG to "import Config\nconfig :app, k: File.exists?(\"c:/marker\")\n", "c:/marker" to "")

        assertEquals("[{app,[{k,true}]}] [config/config.exs]", read(root))
    }

    /** The same file read by two projects reads each one's directory, each with its own table. */
    fun testAConfigFileTwoProjectsReadIsReadFromEachProject() {
        val root = project(
            CONFIG to "import Config\nconfig :app, here: File.exists?(\"marker\")\n",
            "apps/a/mix.exs" to mixExs("config_path: \"../../config/config.exs\""),
            "apps/a/lib/reader.ex" to READER,
            "apps/a/marker" to "",
        )

        assertEquals("[{app,[{here,false}]}] [config/config.exs]", read(root))
        assertEquals("[{app,[{here,true}]}] [config/config.exs]", read(root, reader = "apps/a/lib/reader.ex"))
    }

    /** The file's statements run once, so a `config` that reads what it writes sees only what came before. */
    fun testAConfigReadingItsOwnKeyRunsOnce() {
        val root = project(CONFIG to "import Config\nconfig :app, k: [2 | (Config.read_config(:app)[:k] || [])]\n")

        assertRead("[{app,[{k,[2]}]}] [config/config.exs]", read(root), before = "unknown")
    }

    /** A result after an import takes its value from the last statement, without importing again. */
    fun testAKeywordListResultAfterAnImportIsTheConfig() {
        val root = project(CONFIG to "import Config\nimport_config \"dev.exs\"\n[app: [k: 1]]\n", DEV to "import Config\n")

        assertEquals("[{app,[{k,1}]}] [config/dev.exs, config/config.exs]", read(root))
    }

    /** A `rescue` above an imported file's raise declines. */
    fun testARescuedErrorFromAnImportedFileIsDeclined() {
        val root = project(CONFIG to rescuing("dev.exs"), DEV to "import Config\nimport_config \"missing.exs\"\n")

        assertEquals("declined", read(root))
    }

    fun testARescuedMissingImportReadsItsFields() {
        assertEquals("[{app,[{k,true}]}] [config/config.exs]", read(project(CONFIG to rescuing("missing.exs"))))
    }

    /** Elixir reads an import with `File.read!/1`, whose `File.Error` gives the read's reason. */
    fun testARescuedImportOfADirectoryIsEisdir() {
        val root = project(CONFIG to rescuing("sub", "e.reason"), "config/sub/dev.exs" to "import Config\n")

        assertEquals("[{app,[{k,eisdir}]}] [config/config.exs]", read(root))
    }

    /** On Windows, whose answer for a name past a file isn't read, it declines. */
    fun testARescuedImportPastAFileIsEnotdir() {
        val root = project(CONFIG to rescuing("dev.exs/x.exs", "e.reason"), DEV to "import Config\n")

        assertEquals(if (OS.CURRENT == OS.Windows) "declined" else "[{app,[{k,enotdir}]}] [config/config.exs]", read(root))
    }

    /** On Windows, whose path check reads a binary's NUL, it declines. */
    fun testARescuedImportOfANameHoldingANulIsBadarg() {
        val root = project(CONFIG to rescuing("a\\0.exs", "e.reason"))

        assertEquals(if (OS.CURRENT == OS.Windows) "declined" else "[{app,[{k,badarg}]}] [config/config.exs]", read(root))
    }

    fun testAMissingImportInAnImportedFileLeavesEveryKeyUnknown() {
        val root = project(CONFIG to "import Config\nimport_config \"dev.exs\"\n", DEV to "import Config\nimport_config \"missing.exs\"\n")

        assertEquals("unknown", read(root))
    }

    /** An import whose name isn't UTF-8 declines, as how the OS takes it isn't read, not the file its text names. */
    fun testAnImportOfANameThatIsntUtf8Declines() {
        val root = project(
            CONFIG to "import Config\nimport_config <<0xFF, \".exs\">>\n",
            "config/\uFFFD.exs" to "import Config\nconfig :app, k: 1\n",
        )

        assertEquals("declined", read(root))
    }

    /**
     * An import in a module an `fn` defines, which Elixir may call any number of times or never, may have written the
     * config or not, so the read declines. Elixir gives `[app: [j: 2]]`, as the `fn` isn't called.
     */
    fun testAnImportInAModuleAnUncalledFnDefinesDeclines() {
        val root = project(
            CONFIG to "import Config\n\n_ = Enum.map([], fn _ -> defmodule B do import_config \"dev.exs\" end end)\nconfig :app, j: 2\n",
            DEV to "import Config\n\nconfig :app, k: 1\n",
        )

        assertEquals("declined", read(root))
    }

    /**
     * An import in a module an `fn` defines, which Elixir may call any number of times or never, may have imported the
     * file or not, so a later import of the same file, which Elixir would refuse as imported twice, declines. Elixir gives
     * `[app: [j: 2]]`, as the `fn` isn't called.
     */
    fun testAnImportInAModuleAnUncalledFnDefinesThenAgainDeclines() {
        val root = project(
            CONFIG to "import Config\n\n_ = Enum.map([], fn _ -> defmodule B do import_config \"dev.exs\" end end)\nimport_config \"dev.exs\"\nconfig :app, j: 2\n",
            DEV to "import Config\n",
        )

        assertEquals("declined", read(root))
    }

    /** Elixir raises `KeyError` for the unknown key, a raise whose fields the read doesn't hold. */
    fun testAnImportedFilesUnknownStructKeyIsDeclined() {
        val root = project(CONFIG to "import Config\nimport_config \"dev.exs\"\n", DEV to "import Config\n%URI{nope: 1}\n")

        assertEquals("declined", read(root))
    }

    /** Elixir raises `CompileError` for the module's undefined variable, which ends the read. */
    fun testAnImportedFilesTaintedModuleLeavesEveryKeyUnknown() {
        val root = project(
            CONFIG to "import Config\nimport_config \"dev.exs\"\n",
            DEV to "import Config\ndefmodule T do\n  def f, do: x\nend\n",
        )

        assertEquals("unknown", read(root))
    }

    /** Elixir raises `CompileError` for the nested module's undefined variable, which ends the read. */
    fun testAnImportedFilesTaintedNestedModuleLeavesEveryKeyUnknown() {
        val root = project(
            CONFIG to "import Config\nimport_config \"dev.exs\"\n",
            DEV to "import Config\ndefmodule T do\n  defmodule U do\n    def f, do: x\n  end\nend\n",
        )

        assertEquals("unknown", read(root))
    }

    /** A config that imports [file], rescuing its `File.Error` as `k`'s [value]. */
    private fun rescuing(file: String, value: String = "match?(%{reason: :enoent}, e)") =
        "import Config\ntry do\n  import_config \"$file\"\nrescue\n  e in File.Error -> config :app, k: $value\nend\n"

    /** Elixir compiles this module as the read reaches it, under the read's env; the plugin's copy wouldn't be, so it declines. */
    fun testAModuleInAFileTheReadImportsIsDeclined() {
        val root = project(
            CONFIG to "import Config\nimport_config \"../lib/h.ex\"\nconfig :app, k: H.value()\n",
            "lib/h.ex" to HELPER_BY_ENV,
        )

        assertEquals("declined", read(root, env = "test"))
    }

    /** Elixir raises, as Mix reads config before it loads the project's code. */
    fun testAProjectModuleTheReadDoesNotImportIsDeclined() {
        val root = project(CONFIG to "import Config\nconfig :app, k: H.value()\n", "lib/h.ex" to HELPER_BY_ENV)

        assertEquals("declined", read(root, env = "test"))
    }

    fun testAModuleInAnImportedExsFileIsDeclined() {
        val root = project(
            CONFIG to "import Config\nimport_config \"helper.exs\"\nconfig :app, k: H.value()\n",
            "config/helper.exs" to HELPER_BY_ENV,
        )

        assertEquals("declined", read(root, env = "test"))
    }

    /** Elixir's later calls get the imported file's definition, which the plugin's read doesn't take in, so it declines. */
    fun testAModuleAnImportedFileRedefinesIsDeclined() {
        val root = project(
            CONFIG to "import Config\ndefmodule H do\n  def value, do: 0\nend\nimport_config \"helper.exs\"\nconfig :app, k: H.value()\n",
            "config/helper.exs" to HELPER_BY_ENV,
        )

        assertEquals("declined", read(root, env = "test"))
    }

    /** A module an imported file defines declines the read, whether or not a call after it reads it. */
    fun testAModuleInAnImportedFileNothingCallsIsDeclined() {
        val root = project(CONFIG to "import Config\nimport_config \"helper.exs\"\nconfig :app, k: 1\n", "config/helper.exs" to HELPER_BY_ENV)

        assertEquals("declined", read(root, env = "test"))
    }

    /** A module nested in one that raises is defined before the raise, so Elixir's later call gets the import's `T.U`. */
    fun testAModuleNestedInOneAnImportedFileRaisesInIsDeclined() {
        val root = project(
            CONFIG to "import Config\ndefmodule T.U do\n  def f, do: 0\nend\n" +
                "try do\n  import_config \"dev.exs\"\nrescue\n  _ -> :ok\nend\nconfig :app, k: T.U.f()\n",
            DEV to "import Config\ndefmodule T do\n  defmodule U do\n    def f, do: 1\n  end\n\n  raise \"x\"\nend\n",
        )

        assertEquals("declined", read(root))
    }

    fun testAModuleTheReadsOwnFileDefinesIsRead() {
        assertEquals(
            "[{app,[{k,t}]}] [config/config.exs]",
            read(project(CONFIG to HELPER_BY_ENV + "config :app, k: H.value()\n"), env = "test"),
        )
    }

    fun testASubfolderImportUnderProd() {
        val root = project(
            CONFIG to "import Config\n\nconfig :app, k: 1\nimport_config \"#{config_env()}.exs\"\n",
            "config/prod.exs" to "import Config\n\nimport_config \"prod/database.exs\"\n",
            "config/prod/database.exs" to "import Config\n\nconfig :app, Repo, pool_size: 10\n",
        )

        assertEquals(
            "[{app,[{k,1},{'Elixir.Repo',[{pool_size,10}]}]}] [config/prod/database.exs, config/prod.exs, config/config.exs]",
            read(root, "prod"),
        )
    }

    /** Each raises `ArgumentError` in Elixir: a file already read is recursion, whether or not it is still running. */
    fun testARecursiveImportLeavesEveryKeyUnknown() {
        val self = project(CONFIG to "import Config\n\nconfig :app, k: 1\nimport_config \"config.exs\"\n")
        val mutual = project(CONFIG to "import Config\n\nimport_config \"dev.exs\"\n", DEV to "import Config\n\nimport_config \"config.exs\"\n")
        val sibling = project(
            CONFIG to "import Config\n\nimport_config \"dev.exs\"\nimport_config \"dev.exs\"\n",
            DEV to "import Config\n\nconfig :app, k: 2\n",
        )

        assertEquals("self", "unknown", read(self))
        assertEquals("mutual", "unknown", read(mutual))
        assertEquals("a sibling twice", "unknown", read(sibling))
    }

    /** Before 1.18 the imported call is a `CompileError`, which ends the read. */
    fun testReadConfigReadsAnEarlierWrite() {
        val root = project(
            CONFIG to "import Config\n\nconfig :app, k: 1\nimport_config \"dev.exs\"\n",
            DEV to "import Config\n\nconfig :app, k2: read_config(:app)[:k]\n",
        )

        assertRead("[{app,[{k,1},{k2,1}]}] [config/dev.exs, config/config.exs]", read(root), before = "unknown")
    }

    fun testUseMixConfigWithImportAndWildcard() {
        val plain = project(
            CONFIG to "use Mix.Config\n\nconfig :app, k: 1\nimport_config \"#{Mix.env()}.exs\"\n",
            DEV to "use Mix.Config\n\nconfig :app, k: 2\n",
        )

        assertEquals("[{app,[{k,2}]}] [config/dev.exs, config/config.exs]", read(plain))

        val wildcard = project(
            CONFIG to "use Mix.Config\n\nconfig :app, k: 1\nimport_config \"extra/*.exs\"\n",
            "config/extra/a.exs" to "use Mix.Config\n\nconfig :app, a: 1\n",
            "config/extra/b.exs" to "use Mix.Config\n\nconfig :app, b: 2, k: 3\n",
        )

        assertEquals("[{app,[{a,1},{b,2},{k,3}]}] [config/extra/b.exs, config/extra/a.exs, config/config.exs]", read(wildcard))

        val noMatch = project(CONFIG to "use Mix.Config\n\nconfig :app, k: 1\nimport_config \"extra/*.exs\"\n")

        assertEquals("[{app,[{k,1}]}] [config/config.exs]", read(noMatch))

        val dotFile = project(
            CONFIG to "use Mix.Config\n\nconfig :app, k: 1\nimport_config \".*.exs\"\n",
            "config/.a.exs" to "use Mix.Config\n\nconfig :app, a: 1\n",
        )

        assertEquals("Path.wildcard/1 skips a name starting with a dot", "[{app,[{k,1}]}] [config/config.exs]", read(dotFile))
    }

    /** `{a,{b,c}}` raises in `filelib`, which the run doesn't read. */
    fun testAWildcardThatCantBeCompiledDeclines() =
        assertEquals("declined", read(project(CONFIG to "use Mix.Config\n\nimport_config \"{a,{b,c}}.exs\"\n")))

    /** A `[` with no `]` is the character itself in `filelib`, so it matches only a file of that name. */
    fun testAnUnclosedBracketInAWildcardIsItself() {
        val config = CONFIG to "use Mix.Config\n\nimport_config \"[.exs\"\n"

        assertEquals("[] [config/config.exs]", read(project(config)))
        assertEquals(
            "[{app,[{a,1}]}] [config/[.exs, config/config.exs]",
            read(project(config, "config/[.exs" to "use Mix.Config\n\nconfig :app, a: 1\n")),
        )
    }

    /** A path the SDK's machine resolves can't be looked up from the IDE, so what is there isn't known. */
    fun testAnAbsolutePathUnderAnSdkOnAnotherOsDeclines() {
        val root = project(CONFIG to "import Config\n", "config/elsewhere.exs" to "import Config\n\nconfig :app, k: 2\n")
        val reader = root.findFileByRelativePath("lib/reader.ex")!!
        val elsewhere = "${root.path}/config/elsewhere.exs"
        val other = legInputs.copy(os = if (OS.CURRENT == OS.Windows) OS.Linux else OS.Windows)

        for ((what, config) in listOf(
            "File.exists?/1" to "import Config\n\nconfig :app, k: File.exists?(\"$elsewhere\")\n",
            "import_config" to "import Config\n\nimport_config \"$elsewhere\"\n",
            "a wildcard" to "use Mix.Config\n\nimport_config \"${root.path}/config/else*.exs\"\n",
        )) {
            edit(project, psi(root, CONFIG), config)

            assertTrue(what, table(reader, inputs = other)!!.declined)
        }
    }

    fun testAKeywordListResultIsTheConfig() {
        assertEquals("[{app,[{k,1}]}] [config/config.exs]", read(project(CONFIG to "[app: [k: 1]]\n")))
        assertEquals("a result not a list", "[] [config/config.exs]", read(project(CONFIG to ":ok\n")))
    }

    /** Elixir has the value here: the plugin doesn't read it, so nothing in the result is known. */
    fun testAKeywordListResultWithAnUnknownValueIsUnknown() {
        assertEquals("unknown", read(project(CONFIG to "[app: [k: Application.get_env(:app, :k)]]\n")))
        assertEquals("a system read", "unknown", read(project(CONFIG to "[app: [k: System.get_env(\"HOME\")]]\n")))
    }

    /** `Code.eval_string/3` gives `nil` for an empty text, which is no list. */
    fun testAnEmptyFile() = assertEquals("[] [config/config.exs]", read(project(CONFIG to "")))

    fun testAFileOfOnlyComments() = assertEquals("[] [config/config.exs]", read(project(CONFIG to "# import Config\n")))

    /** A `defmodule`'s value is no list, so the config is what the modules' bodies set. */
    fun testAFileOfOnlyModules() {
        assertEquals("[] [config/config.exs]", read(project(CONFIG to "defmodule A do\nend\n\ndefmodule B do\nend\n")))
        assertEquals(
            "a module that configures",
            "[{app,[{k,1}]}] [config/config.exs]",
            read(project(CONFIG to "defmodule A do\n  import Config\n  config :app, k: 1\nend\n")),
        )
        assertEquals("a body that declines", "declined", read(project(CONFIG to "defmodule A do\n  File.write!(\"written\", \"x\")\nend\n")))
    }

    /** The config is `[]` where the last value is no list, which a value not known may be unless its type is another. */
    fun testAFileThatEndsInAValueNotKnown() {
        assertEquals("a text", "[] [config/config.exs]", read(project(CONFIG to "name = System.get_env(\"NAME\", \"a\")\n")))
        assertEquals("an integer", "[] [config/config.exs]", read(project(CONFIG to "System.system_time()\n")))
        assertEquals("any", "declined", read(project(CONFIG to "Application.get_env(:app, :k)\n")))
    }

    fun testAnImportedFileStartsWithAnEmptyBinding() {
        val root = project(
            CONFIG to "import Config\n\nx = 1\nconfig :app, k: x\nimport_config \"dev.exs\"\n",
            DEV to "import Config\n\nconfig :app, seen: Keyword.has_key?(binding(), :x)\n",
        )

        assertEquals("[{app,[{k,1},{seen,false}]}] [config/dev.exs, config/config.exs]", read(root))
    }

    fun testAKeywordValueDeepMerges() {
        val root = project(
            CONFIG to
                "import Config\n\nconfig :app, Repo, pool_size: 10, log: false\n" +
                "config :app, nested: [a: [x: 1, y: 2], b: 1], list: [1, 2], scalar: [a: 1]\n" +
                "config :app, Repo, pool_size: 2\nconfig :app, nested: [a: [y: 3]], list: [3], scalar: 4\n",
        )

        assertEquals(
            "[{app,[{'Elixir.Repo',[{log,false},{pool_size,2}]},{nested,[{b,1},{a,[{x,1},{y,3}]}]},{list,[3]},{scalar,4}]}] [config/config.exs]",
            read(root),
        )
    }

    /** Mix loads `runtime.exs` after compiling. */
    fun testRuntimeExsIsNotRead() {
        val root = project(CONFIG to "import Config\n\nconfig :app, k: 1\n", "config/runtime.exs" to "import Config\n\nconfig :app, k: 2\n")

        assertEquals("[{app,[{k,1}]}] [config/config.exs]", read(root))
    }

    /** Mix reads nothing where the default path is missing. */
    fun testNoConfigFileIsAnEmptyTable() {
        assertEquals("[] []", read(project()))
    }

    /** Mix raises `File.Error` for any other missing path, so the build fails. */
    fun testAMissingWrittenConfigPathLeavesEveryKeyUnknown() {
        assertEquals("unknown", read(project("mix.exs" to mixExs("config_path: \"other/config.exs\""))))
    }

    /** Mix expands `config_path:`, so an absolute one is read, and its directory's files count as config. */
    fun testAnAbsoluteConfigPath() {
        val root = project("conf/config.exs" to "import Config\n\nconfig :app, k: 1\n")

        edit(project, psi(root, "mix.exs"), mixExs("config_path: \"${root.path}/conf/config.exs\""))
        IndexingTestUtil.waitUntilIndexesAreReady(project)

        assertEquals("[{app,[{k,1}]}] [conf/config.exs]", read(root))
        assertTrue(
            ReadAction.nonBlocking(Callable { ConfigFiles.scope(project).contains(root.findFileByRelativePath("conf/config.exs")!!) }).executeSynchronously(),
        )
    }

    /** A read of the env inside a config file's own read isn't known (Elixir has `nil` here, as the app isn't loaded). */
    fun testCompileEnvAtAConfigFilesTopIsConfigured() {
        for (read in listOf("Application.get_env(:app, :k)", "Application.compile_env(:app, :k)")) {
            val root = project(CONFIG to "import Config\n\nconfig :app, k: 1\nconfig :app, read: $read\n")

            assertEquals(read, "[{app,[{k,1},{read,#Unknown}]}] [config/config.exs]", read(root))
        }
    }

    private companion object {
        const val GUARDED =
            "import Config\n\nconfig :app, k: 1\n\nif File.exists?(\"config/#{Mix.env()}.exs\") do\n  import_config \"#{Mix.env()}.exs\"\nend\n"
        const val HELPER_BY_ENV =
            "import Config\ndefmodule H do\n  if Mix.env() == :test do\n    def value, do: :t\n  else\n    def value, do: :d\n  end\nend\n"
    }
}
