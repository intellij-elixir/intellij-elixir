package org.elixir_lang.mix

import com.intellij.psi.PsiElement
import org.elixir_lang.PlatformTestCase
import org.elixir_lang.expander.cancelledAfter
import org.elixir_lang.mix.ProjectKeywords.UsesMixProject
import org.elixir_lang.psi.ElixirFile

class ProjectKeywordsTest : PlatformTestCase() {
    fun testAppIsTheProjectsAppAtom() {
        val mixExs = mixExs(
            """
            defmodule MyApp.MixProject do
              use Mix.Project

              def project do
                [app: :"my_app", version: "0.1.0"]
              end
            end
            """
        )

        assertEquals(ProjectKeywords.Reading.Written("my_app"), ProjectKeywords.app(mixExs))
    }

    fun testParenthesizedAppIsTheAtom() {
        val mixExs = mixExs(
            """
            defmodule MyApp.MixProject do
              use Mix.Project

              def project do
                [app: (:my_app), version: "0.1.0"]
              end
            end
            """
        )

        assertEquals(ProjectKeywords.Reading.Written("my_app"), ProjectKeywords.app(mixExs))
    }

    /** A `rescue` block may return another list, so a body without an `app:` is one of two readings. */
    fun testAnAppOnlyTheRescueGivesIsOneOfTwo() {
        assertEquals(
            ambiguous(ProjectKeywords.Reading.Absent, ProjectKeywords.Reading.Written("b")),
            ProjectKeywords.app(handlerProject("[version: \"0.1.0\"]", "[app: :b]")),
        )
    }

    fun testABodyAndARescueThatGiveTwoAppsAreBothRead() {
        assertEquals(
            ambiguousApps("a", "b"),
            ProjectKeywords.app(handlerProject("[app: :a]", "[app: :b]")),
        )
    }

    fun testABodyAndARescueThatGiveOneAppAreOneReading() {
        assertEquals(ProjectKeywords.Reading.Written("a"), ProjectKeywords.app(handlerProject("[app: :a]", "[app: :a]")))
    }

    fun testARescueThatGivesAConfigPathIsOneOfTwoWithMixsDefault() {
        assertEquals(
            ambiguous(ProjectKeywords.Reading.Written("config/config.exs"), ProjectKeywords.Reading.Written("x.exs")),
            ProjectKeywords.configPath(handlerProject("[app: :a]", "[config_path: \"x.exs\"]")),
        )
    }

    fun testABodyAndARescueThatGiveTwoConfigPathsAreBothRead() {
        assertEquals(
            ambiguous(ProjectKeywords.Reading.Written("a.exs"), ProjectKeywords.Reading.Written("b.exs")),
            ProjectKeywords.configPath(handlerProject("[config_path: \"a.exs\"]", "[config_path: \"b.exs\"]")),
        )
    }

    /** `else` clauses match the body's value, so the function returns what they return, never the body's. */
    fun testAnElseReplacesTheBodysList() {
        assertEquals(ProjectKeywords.Reading.Written("b"), ProjectKeywords.app(blockProject("[app: :a]", "else\n    _ -> [app: :b]")))
    }

    fun testEachElseClauseIsAReading() {
        assertEquals(
            ambiguousApps("b", "c"),
            ProjectKeywords.app(blockProject("[app: :a]", "else\n    [] -> [app: :b]\n    _ -> [app: :c]")),
        )
    }

    fun testACatchThatReturnsNoListIsAnUnknownReading() {
        assertEquals(
            ambiguous(ProjectKeywords.Reading.Written("a"), ProjectKeywords.Reading.Unknown),
            ProjectKeywords.app(blockProject("[app: :a]", "catch\n    _ -> foo()")),
        )
    }

    /** `after` does not change the value a function returns. */
    fun testAnAfterKeepsTheBodysList() {
        assertEquals(ProjectKeywords.Reading.Written("a"), ProjectKeywords.app(blockProject("[app: :a]", "after\n    :ok")))
    }

    fun testARescueKeywordIsReadAsTheBlockIs() {
        assertEquals(
            ambiguousApps("a", "b"),
            ProjectKeywords.app(keywordsProject("[app: :a], rescue: (_ -> [app: :b])")),
        )
    }

    /** A `do:` in brackets as a definition's last argument is its body, as one written bare is. */
    fun testABracketedKeywordBodyIsRead() {
        assertEquals(
            ProjectKeywords.Reading.Written("a"),
            ProjectKeywords.app(mixExs("defmodule MyApp.MixProject do\n  use Mix.Project\n\n  def project, [do: [app: :a]]\nend\n")),
        )
    }

    fun testAnElseKeywordReplacesTheBodysList() {
        assertEquals(ProjectKeywords.Reading.Written("b"), ProjectKeywords.app(keywordsProject("[app: :a], else: (_ -> [app: :b])")))
    }

    /** `Keyword.get/2` reads a list's pairs in order, tuples included, so `{:app, :a}` is an `app:`. */
    fun testAnAppWrittenAsATupleIsRead() {
        assertEquals(ProjectKeywords.Reading.Written("my_app"), ProjectKeywords.app(keywordsProject("[{:app, :my_app}, deps: deps()]")))
    }

    fun testAnAppWrittenAsATupleBeforeAKeywordIsTheFirst() {
        assertEquals(ProjectKeywords.Reading.Written("actual"), ProjectKeywords.app(keywordsProject("[{:app, :actual}, app: :other]")))
    }

    /** `Keyword.merge/2` raises on an element that is no pair, so Mix reads no project from such a list. */
    fun testAnElementThatIsNoPairMakesTheAppUnknown() {
        assertEquals(ProjectKeywords.Reading.Unknown, ProjectKeywords.app(keywordsProject("[foo, app: :a]")))
    }

    fun testAnAppWrittenAfterATupleIsStillRead() {
        assertEquals(
            ProjectKeywords.Reading.Written("my_app"),
            ProjectKeywords.app(keywordsProject("[{:version, \"0.1.0\"}, app: :my_app]")),
        )
    }

    fun testAConfigPathBesideATupleIsMixsDefault() {
        assertEquals(
            ProjectKeywords.Reading.Written("config/config.exs"),
            ProjectKeywords.configPath(keywordsProject("[{:app, :my_app}, deps: deps()]")),
        )
    }

    fun testKeywordsAreTheBodysLastExpression() {
        val mixExs = mixExs(
            """
            defmodule MyApp.MixProject do
              use Mix.Project

              def project do
                [app: :discarded]
                [app: :returned, version: "0.1.0"]
              end
            end
            """
        )

        assertEquals(ProjectKeywords.Reading.Written("returned"), ProjectKeywords.app(mixExs))
    }

    fun testKeywordDoProjectHasItsApp() {
        val mixExs = mixExs(
            """
            defmodule MyApp.MixProject do
              use Mix.Project

              def project, do: [app: :my_app, version: "0.1.0"]
            end
            """
        )

        assertEquals(ProjectKeywords.Reading.Written("my_app"), ProjectKeywords.app(mixExs))
    }

    fun testNoProjectFunctionHasAnUnknownApp() {
        val mixExs = mixExs(
            """
            defmodule MyApp.MixProject do
              use Mix.Project

              defp project, do: [app: :private]

              def application do
                [extra_applications: [:logger]]
              end
            end
            """
        )

        assertEquals(ProjectKeywords.Reading.Unknown, ProjectKeywords.app(mixExs))
    }

    fun testConfigPathIsTheWrittenString() {
        val mixExs = mixExs(
            """
            defmodule MyApp.MixProject do
              use Mix.Project

              def project do
                [app: :my_app, config_path: "../../con\x66ig/config.exs"]
              end
            end
            """
        )

        assertEquals(ProjectKeywords.Reading.Written("../../config/config.exs"), ProjectKeywords.configPath(mixExs))
    }

    fun testParenthesizedConfigPathIsTheString() {
        val mixExs = mixExs(
            """
            defmodule MyApp.MixProject do
              use Mix.Project

              def project do
                [app: :my_app, config_path: ("../../config/config.exs")]
              end
            end
            """
        )

        assertEquals(ProjectKeywords.Reading.Written("../../config/config.exs"), ProjectKeywords.configPath(mixExs))
    }

    /** `Config.Reader` raises on a charlist `config_path:`, so it names no file. */
    fun testACharlistConfigPathIsUnknown() {
        assertEquals(ProjectKeywords.Reading.Unknown, ProjectKeywords.configPath(keywordsProject("[app: :my_app, config_path: 'config/other.exs']")))
    }

    fun testNonLiteralConfigPathIsUnknown() {
        val mixExs = mixExs(
            """
            defmodule MyApp.MixProject do
              use Mix.Project

              def project do
                [app: :my_app, config_path: Path.join("config", "config.exs")]
              end
            end
            """
        )

        assertEquals(ProjectKeywords.Reading.Unknown, ProjectKeywords.configPath(mixExs))
    }

    fun testAbsentConfigPathIsMixsDefault() {
        val mixExs = mixExs(
            """
            defmodule MyApp.MixProject do
              use Mix.Project

              def project, do: [app: :my_app]
            end
            """
        )

        assertEquals(ProjectKeywords.Reading.Written("config/config.exs"), ProjectKeywords.configPath(mixExs))
    }

    fun testEmptyProjectListHasTheDefaultConfigPath() {
        val mixExs = mixExs(
            """
            defmodule MyApp.MixProject do
              use Mix.Project

              def project, do: []
            end
            """
        )

        assertEquals(ProjectKeywords.Reading.Written("config/config.exs"), ProjectKeywords.configPath(mixExs))
    }

    fun testAConfigPathWrittenAsATupleIsRead() {
        val mixExs = mixExs(
            """
            defmodule MyApp.MixProject do
              use Mix.Project

              def project, do: [{:config_path, "settings/main.exs"}]
            end
            """
        )

        assertEquals(ProjectKeywords.Reading.Written("settings/main.exs"), ProjectKeywords.configPath(mixExs))
    }

    fun testAppIsAbsentWhereTheListHasNone() {
        val mixExs = mixExs(
            """
            defmodule MyApp.MixProject do
              use Mix.Project

              def project, do: [apps_path: "apps", deps: deps()]

              defp deps, do: []
            end
            """
        )

        assertEquals(ProjectKeywords.Reading.Absent, ProjectKeywords.app(mixExs))
    }

    fun testAppIsAbsentFromAnEmptyProjectList() {
        val mixExs = mixExs(
            """
            defmodule MyApp.MixProject do
              use Mix.Project

              def project, do: []
            end
            """
        )

        assertEquals(ProjectKeywords.Reading.Absent, ProjectKeywords.app(mixExs))
    }

    fun testAppNamedThroughAnAttributeIsUnknown() {
        val mixExs = mixExs(
            """
            defmodule MyApp.MixProject do
              use Mix.Project

              @app :my_app

              def project, do: [app: @app, version: "0.1.0"]
            end
            """
        )

        assertEquals(ProjectKeywords.Reading.Unknown, ProjectKeywords.app(mixExs))
    }

    fun testAnAppAloneWrittenAsATupleIsRead() {
        val mixExs = mixExs(
            """
            defmodule MyApp.MixProject do
              use Mix.Project

              def project, do: [{:app, :my_app}]
            end
            """
        )

        assertEquals(ProjectKeywords.Reading.Written("my_app"), ProjectKeywords.app(mixExs))
    }

    /** Mix keeps a key the project gives twice, and reads the first. */
    fun testAnAppGivenTwiceIsTheFirst() {
        assertEquals(ProjectKeywords.Reading.Written("a"), ProjectKeywords.app(keywordsProject("[app: :a, app: :b]")))
    }

    fun testAConfigPathGivenTwiceIsTheFirst() {
        assertEquals(
            ProjectKeywords.Reading.Written("a.exs"),
            ProjectKeywords.configPath(keywordsProject("[app: :a, config_path: \"a.exs\", config_path: \"b.exs\"]")),
        )
    }

    /** `project/0` takes no argument, so its first clause is the one Mix calls, whatever it returns. */
    fun testAppOfAFirstProjectClauseThatIsNotAListIsUnknown() {
        val mixExs = mixExs(
            """
            defmodule MyApp.MixProject do
              use Mix.Project

              def project, do: config()

              def project, do: [app: :my_app]

              defp config, do: [app: :other]
            end
            """
        )

        assertEquals(ProjectKeywords.Reading.Unknown, ProjectKeywords.app(mixExs))
    }

    /** Mix reads the project of the module that `use Mix.Project` pushes, not a helper module's `project/0` before it. */
    fun testAHelpersProjectBeforeTheMixProjectIsPassedOver() {
        val mixExs = mixExs(
            """
            defmodule Helper do
              def project, do: []
            end

            defmodule MyApp.MixProject do
              use Mix.Project

              def project, do: [app: :my_app, config_path: "a.exs"]
            end
            """
        )

        assertEquals(ProjectKeywords.Reading.Written("my_app"), ProjectKeywords.app(mixExs))
        assertEquals(ProjectKeywords.Reading.Written("a.exs"), ProjectKeywords.configPath(mixExs))
    }

    /** `use Elixir.Mix.Project` names the module `use Mix.Project` does. */
    fun testAnElixirHeadedMixProjectIsTheProject() {
        val mixExs = mixExs(
            """
            defmodule Helper do
              def project, do: []
            end

            defmodule MyApp.MixProject do
              use Elixir.Mix.Project

              def project, do: [app: :my_app]
            end
            """
        )

        assertEquals(ProjectKeywords.Reading.Written("my_app"), ProjectKeywords.app(mixExs))
    }

    fun testAMixProjectUsedThroughAnAliasIsTheProject() {
        val mixExs = mixExs(
            """
            defmodule MyApp.MixProject do
              alias Mix.Project
              use Project

              def project, do: [app: :my_app]
            end
            """
        )

        assertEquals(ProjectKeywords.Reading.Written("my_app"), ProjectKeywords.app(mixExs))
    }

    fun testAMixProjectUsedThroughAnAliasBesideAHelpersProjectIsTheProject() {
        val mixExs = mixExs(
            """
            defmodule Helper do
              def project, do: [app: :helper]
            end

            defmodule MyApp.MixProject do
              alias Mix.Project
              use Project

              def project, do: [app: :my_app]
            end
            """
        )

        assertEquals(ProjectKeywords.Reading.Written("my_app"), ProjectKeywords.app(mixExs))
    }

    fun testAMixProjectUsedThroughAnAliasWithAsIsTheProject() {
        val mixExs = mixExs(
            """
            defmodule Helper do
              def project, do: [app: :helper]
            end

            defmodule MyApp.MixProject do
              alias Mix.Project, as: MixProject
              use MixProject

              def project, do: [app: :my_app]
            end
            """
        )

        assertEquals(ProjectKeywords.Reading.Written("my_app"), ProjectKeywords.app(mixExs))
    }

    /** `alias Elixir.Mix.Project` aliases the module `alias Mix.Project` does. */
    fun testAMixProjectUsedThroughAnElixirHeadedAliasIsTheProject() {
        val mixExs = mixExs(
            """
            defmodule Helper do
              def project, do: [app: :helper]
            end

            defmodule MyApp.MixProject do
              alias Elixir.Mix.Project, as: MixProject
              use MixProject

              def project, do: [app: :my_app]
            end
            """
        )

        assertEquals(ProjectKeywords.Reading.Written("my_app"), ProjectKeywords.app(mixExs))
    }

    /** `use` of another module's `Project` through an alias pushes no project, so Mix reads none from the file. */
    fun testAnAliasOfAnotherModulesProjectIsNotTheProject() {
        val mixExs = mixExs(
            """
            defmodule MyApp.MixProject do
              alias MyApp.Project
              use Project

              def project, do: [app: :my_app]
            end
            """
        )

        assertEquals(ProjectKeywords.Reading.Unknown, ProjectKeywords.app(mixExs))
    }

    /** A module that doesn't `use Mix.Project` pushes no project, so Mix reads none from the file. */
    fun testAProjectOfAModuleThatDoesNotUseMixProjectIsUnknown() {
        val mixExs = mixExs(
            """
            defmodule MyApp.MixProject do
              def project, do: [app: :my_app]
            end
            """
        )

        assertEquals(ProjectKeywords.Reading.Unknown, ProjectKeywords.app(mixExs))
    }

    // Each spelling names `Mix.Project` as Elixir expands it.

    fun testAMixProjectUsedThroughAChainedAliasIsTheProject() {
        assertApp("alias Mix, as: M\nalias M.Project\nuse Project")
    }

    fun testAMixProjectUsedThroughAnAliasBeforeTheModuleIsTheProject() {
        assertEquals(
            ProjectKeywords.Reading.Written("my_app"),
            ProjectKeywords.app(mixExs("alias Mix.Project\n\n" + projectModule("use Project"))),
        )
    }

    fun testAMixProjectUsedThroughAnElixirHeadedAliasWithoutAsIsTheProject() {
        assertApp("alias Elixir.Mix.Project\nuse Project")
    }

    fun testAMixProjectUsedThroughAMultiAliasIsTheProject() {
        assertApp("alias Mix.{Project}\nuse Project")
    }

    // An alias applies only after it, in the scope it is written in.

    fun testAnAliasInsideAFunctionIsNotInTheModulesScope() {
        assertNotTheProject("def project do\n  alias Mix.Project\n  [app: :my_app]\nend\n\nuse Project", project = "")
    }

    fun testAnAliasInsideAnIfIsNotInTheModulesScope() {
        assertNotTheProject("if true do\n  alias Mix.Project\nend\n\nuse Project")
    }

    fun testAnAliasAfterTheUseIsNotInItsScope() {
        assertNotTheProject("use Project\nalias Mix.Project")
    }

    /** A nested `defmodule` aliases its first segment to the module it defines, so `Mix.Project` names `Outer.Mix.Project`. */
    fun testANestedMixModuleMakesMixProjectAnotherModule() {
        assertNotTheProject("defmodule Mix.Project do\nend\n\nuse Mix.Project")
    }

    /** `defprotocol` defines its module through `defmodule`, so it aliases its first segment as a nested `defmodule` does. */
    fun testANestedMixProtocolMakesMixProjectAnotherModule() {
        assertNotTheProject("defprotocol Mix.Project do\n  def f(x)\nend\n\nuse Mix.Project")
    }

    fun testAProjectModuleNestedInAnotherModuleIsTheProject() {
        val mixExs = mixExs(
            """
            defmodule Outer do
              defmodule Inner do
                use Mix.Project

                def project, do: [app: :inner]
              end
            end
            """
        )

        assertEquals(ProjectKeywords.Reading.Written("inner"), ProjectKeywords.app(mixExs))
    }

    /** `Mix.Project` reads the project of the first module that uses it, and raises where that module has no `project/0`. */
    fun testAFirstMixProjectWithoutAProjectFunctionIsUnknown() {
        val mixExs = mixExs(
            """
            defmodule First do
              use Mix.Project
            end

            defmodule Second do
              use Mix.Project

              def project, do: [app: :second]
            end
            """
        )

        assertEquals(ProjectKeywords.Reading.Unknown, ProjectKeywords.app(mixExs))
    }

    fun testElixircOptionsAfterATupleAreRead() {
        assertEquals(
            "[token_metadata: true]",
            written(parserOptions(keywordsProject("[{:app, :a}, elixirc_options: [parser_options: [token_metadata: true]]]"))),
        )
    }

    fun testAnElixircOptionWrittenAsATupleIsRead() {
        assertEquals(
            "[columns: true]",
            written(parserOptions(keywordsProject("[elixirc_options: [{:parser_options, [columns: true]}]]"))),
        )
    }

    fun testAnElixircOptionAfterOneWrittenAsATupleIsTheLast() {
        assertEquals(
            "[columns: true]",
            written(parserOptions(keywordsProject("[elixirc_options: [{:parser_options, x}, parser_options: [columns: true]]]"))),
        )
    }

    /** A `rescue` block may return other `elixirc_options:`, so the body's are one of two readings. */
    fun testARescueThatGivesNoElixircOptionsIsOneOfTwo() {
        val reading = parserOptions(handlerProject("[app: :a, elixirc_options: [parser_options: []]]", "[app: :a]"))

        assertEquals(
            listOf("Written([])", "Absent"),
            reading.candidates.map { if (it is ProjectKeywords.Reading.Written) "Written(${it.value.text})" else it.toString() },
        )
    }

    fun testABodyAndARescueWithoutElixircOptionsAreAbsentOfOne() {
        assertEquals(
            ProjectKeywords.Reading.Absent,
            parserOptions(handlerProject("[app: :a]", "[app: :a]")),
        )
    }

    /** `Code.compiler_options/1` puts each pair in turn, so an option the project gives twice is the last. */
    fun testAnElixircOptionGivenTwiceIsTheLast() {
        val reading = parserOptions(
            keywordsProject("[app: :a, elixirc_options: [parser_options: [columns: false], parser_options: [columns: true]]]"),
        )

        assertEquals("[columns: true]", written(reading))
    }

    // A `project/0` whose last expression branches returns any of its branches' lists.

    fun testEachBranchOfAnIfIsAReading() =
        assertEquals(ambiguousApps("a", "b"), appReturning("if x() do\n  [app: :a]\nelse\n  [app: :b]\nend"))

    /** `Kernel.if` is the `if` macro, named through its module. */
    fun testEachBranchOfAKernelQualifiedIfIsAReading() =
        assertEquals(ambiguousApps("a", "b"), appReturning("Kernel.if x() do\n  [app: :a]\nelse\n  [app: :b]\nend"))

    fun testEachBranchOfAKeywordIfIsAReading() =
        assertEquals(ambiguousApps("a", "b"), ProjectKeywords.app(keywordsProject("if(x(), do: [app: :a], else: [app: :b])")))

    /** An `unless` with no `else` gives `nil`, which is no list. */
    fun testAnUnlessWithoutElseIsOneReadingOrUnknown() =
        assertEquals(
            ambiguous(ProjectKeywords.Reading.Written("a"), ProjectKeywords.Reading.Unknown),
            appReturning("unless x() do\n  [app: :a]\nend"),
        )

    fun testEachClauseOfACaseIsAReading() =
        assertEquals(ambiguousApps("a", "b"), appReturning("case x() do\n  :p -> [app: :a]\n  _ -> [app: :b]\nend"))

    fun testEachClauseOfACondIsAReading() =
        assertEquals(ambiguousApps("a", "b"), appReturning("cond do\n  x() -> [app: :a]\n  true -> [app: :b]\nend"))

    /** A `with` with no `else` gives the value its clause failed to match, which isn't read. */
    fun testAWithWithoutElseIsItsBodyOrUnknown() =
        assertEquals(
            ambiguous(ProjectKeywords.Reading.Written("a"), ProjectKeywords.Reading.Unknown),
            appReturning("with {:ok, _} <- x() do\n  [app: :a]\nend"),
        )

    fun testAWithElseClauseIsAReadingBesideItsBody() =
        assertEquals(
            ambiguousApps("a", "b"),
            appReturning("with {:ok, _} <- x() do\n  [app: :a]\nelse\n  _ -> [app: :b]\nend"),
        )

    fun testATryRescueIsAReadingBesideItsBody() =
        assertEquals(ambiguousApps("a", "b"), appReturning("try do\n  [app: :a]\nrescue\n  _ -> [app: :b]\nend"))

    fun testATryAfterKeepsItsBodysList() =
        assertEquals(ProjectKeywords.Reading.Written("a"), appReturning("try do\n  [app: :a]\nafter\n  :ok\nend"))

    /** `try`'s `else` clauses match its body's value, so the body's list is never returned. */
    fun testATryElseReplacesItsBodysList() =
        assertEquals(
            ProjectKeywords.Reading.Written("b"),
            appReturning("try do\n  [app: :a]\nelse\n  _ -> [app: :b]\nend"),
        )

    fun testAReceiveAfterIsAReadingBesideItsClauses() =
        assertEquals(
            ambiguousApps("a", "b"),
            appReturning("receive do\n  :p -> [app: :a]\nafter\n  0 -> [app: :b]\nend"),
        )

    /** A `receive` may have no message clauses, only an `after`, which then gives its value. */
    fun testAReceiveWithOnlyAnAfterGivesItsAfter() =
        assertEquals(ProjectKeywords.Reading.Written("a"), appReturning("receive do\nafter\n  0 -> [app: :a]\nend"))

    /** Only one branch is compiled, and which isn't read. */
    fun testAProjectInEachBranchOfAnIfGivesBothReadings() =
        assertEquals(
            ambiguousApps("a", "b"),
            ProjectKeywords.app(
                mixExs(
                    projectModule(
                        "use Mix.Project",
                        "if x() do\n  def project, do: [app: :a]\nelse\n  def project, do: [app: :b]\nend",
                    )
                )
            ),
        )

    fun testABranchInsideABranchGivesEachOfItsReadings() =
        assertEquals(
            ambiguousApps("a", "b", "c"),
            appReturning("case x() do\n  :p -> (if y() do [app: :a] else [app: :b] end)\n  _ -> [app: :c]\nend"),
        )

    fun testABranchThatReturnsNoListIsAnUnknownReading() =
        assertEquals(
            ambiguous(ProjectKeywords.Reading.Written("a"), ProjectKeywords.Reading.Unknown),
            appReturning("if x() do\n  [app: :a]\nelse\n  foo()\nend"),
        )

    fun testAParenthesizedDoKeywordBodyIsItsLastExpression() =
        assertEquals(ProjectKeywords.Reading.Written("a"), ProjectKeywords.app(keywordsProject("(x = 1; [app: :a])")))

    /** A `for` gives a list of its block's values, never a keyword list Mix reads. */
    fun testAForIsUnknown() =
        assertEquals(ProjectKeywords.Reading.Unknown, appReturning("for _ <- [1], do: [app: :a]"))

    fun testAppsPathWritten() =
        assertEquals(ProjectKeywords.Reading.Written("components"), ProjectKeywords.appsPath(keywordsProject("[apps_path: \"components\"]")))

    fun testAppsPathAbsent() =
        assertEquals(ProjectKeywords.Reading.Absent, ProjectKeywords.appsPath(keywordsProject("[app: :my_app]")))

    fun testAppsPathComputedIsUnknown() =
        assertEquals(ProjectKeywords.Reading.Unknown, ProjectKeywords.appsPath(keywordsProject("[apps_path: Path.join(\"a\", \"b\")]")))

    fun testAppsList() =
        assertEquals(
            ProjectKeywords.Reading.Written(listOf("alpha", "beta")),
            ProjectKeywords.apps(keywordsProject("[apps_path: \"apps\", apps: [:alpha, :beta]]")),
        )

    /** Mix reads `apps: nil` as no `apps:`, listing every folder. */
    fun testAppsNilIsAbsent() =
        assertEquals(ProjectKeywords.Reading.Absent, ProjectKeywords.apps(keywordsProject("[apps_path: \"apps\", apps: nil]")))

    /** `Mix.Project` raises on an `apps:` element that isn't an atom, so the umbrella's apps aren't known. */
    fun testAppsListWithANonAtomIsUnknown() =
        assertEquals(ProjectKeywords.Reading.Unknown, ProjectKeywords.apps(keywordsProject("[apps_path: \"apps\", apps: [:alpha, \"beta\"]]")))

    fun testAppsListWithATailIsUnknown() =
        assertEquals(ProjectKeywords.Reading.Unknown, ProjectKeywords.apps(keywordsProject("[apps_path: \"apps\", apps: [:alpha | more()]]")))

    private fun ambiguousApps(vararg apps: String): ProjectKeywords.Reading<String> =
        ProjectKeywords.Reading.Ambiguous(apps.map { ProjectKeywords.Reading.Written(it) })

    /** The app of a `project/0` whose `do` block is [body]. */
    private fun appReturning(body: String): ProjectKeywords.Reading<String> = ProjectKeywords.app(blockProject(body, ""))

    /** The `parser_options` of [mixExs]'s `elixirc_options:`, each as written. */
    private fun parserOptions(mixExs: ElixirFile): ProjectKeywords.Reading<PsiElement> =
        ProjectKeywords.elixircOption(mixExs, "parser_options") { ProjectKeywords.Reading.Written(it) }

    private fun <T> ambiguous(vararg candidates: ProjectKeywords.Reading.Single<T>): ProjectKeywords.Reading<T> =
        ProjectKeywords.Reading.Ambiguous(candidates.toList())

    private fun written(reading: ProjectKeywords.Reading<PsiElement>): String? = (reading as? ProjectKeywords.Reading.Written)?.value?.text

    /** A `project/0` whose `do` block returns [body], followed by [blocks]. */
    private fun blockProject(body: String, blocks: String): ElixirFile =
        mixExs("defmodule MyApp.MixProject do\n  use Mix.Project\n\n  def project do\n    $body\n  $blocks\n  end\nend\n")

    /** A module defined under a branch is defined only where the branch runs, which isn't read, so the project isn't known. */
    fun testAProjectModuleNestedUnderABranchMakesItUnknown() {
        val mixExs = mixExs(
            """
            defmodule Wrapper do
              if false do
                defmodule Unused do
                  use Mix.Project

                  def project, do: [app: :unused]
                end
              end

              defmodule Actual do
                use Mix.Project

                def project, do: [app: :actual]
              end
            end
            """
        )

        assertEquals(ProjectKeywords.Reading.Unknown, ProjectKeywords.app(mixExs))
    }

    /** A module under a top-level branch may be defined before the next one, so the project isn't known. */
    fun testAProjectModuleUnderATopLevelBranchMakesItUnknown() {
        val mixExs = mixExs(
            """
            if true do
              defmodule First do
                use Mix.Project

                def project, do: [app: :first]
              end
            end

            defmodule Second do
              use Mix.Project

              def project, do: [app: :second]
            end
            """
        )

        assertEquals(ProjectKeywords.Reading.Unknown, ProjectKeywords.app(mixExs))
    }

    /** A module with no `use` never uses `Mix.Project`, whether or not the call around it runs, so it is passed over. */
    fun testAModuleWithNoUseUnderAFunctionBeforeTheProjectIsPassedOver() {
        val mixExs = mixExs(
            """
            defmodule Helpers do
              def unused do
                defmodule Data do
                end
              end
            end

            defmodule MyApp.MixProject do
              use Mix.Project

              def project, do: [app: :my_app]
            end
            """
        )

        assertEquals(ProjectKeywords.Reading.Written("my_app"), ProjectKeywords.app(mixExs))
    }

    /** A `use` under a branch runs only where the branch does, so whether the module uses `Mix.Project` isn't known. */
    fun testAUseUnderABranchMakesItUnknown() {
        val mixExs = mixExs(projectModule("if Mix.env() == :prod, do: use(Mix.Project)"))

        assertEquals(ProjectKeywords.Reading.Unknown, ProjectKeywords.app(mixExs))
        assertEquals(UsesMixProject.UNKNOWN, ProjectKeywords.projectModules(mixExs).first().usesMixProject)
    }

    /** Mix compiles `lib` where the project names no `elixirc_paths:`. */
    fun testElixircPathsAbsentIsLib() {
        assertEquals(paths(compiled("lib")), ProjectKeywords.elixircPaths(keywordsProject("[app: :my_app]")))
    }

    /** Each clause `Mix.env()` may reach names its paths; a path only the `:test` clause names is compiled only there. */
    fun testElixircPathsAreEachEnvClausesPaths() {
        assertEquals(
            paths(compiled("lib"), testOnly("test/support")),
            ProjectKeywords.elixircPaths(elixircPathsProject("defp elixirc_paths(:test), do: [\"lib\", \"test/support\"]\ndefp elixirc_paths(_), do: [\"lib\"]")),
        )
    }

    /** A clause runs for the env its parameter matches with `=`, on either side of it, as for the env alone. */
    fun testElixircPathsOfAnEnvClauseThatBindsItAreThatEnvs() {
        for (parameter in listOf(":test = env", "env = :test", ":test = _env", "(:test = env)", "a = :test = b")) {
            assertEquals(
                parameter,
                paths(compiled("lib"), testOnly("test/support")),
                ProjectKeywords.elixircPaths(
                    elixircPathsProject("defp elixirc_paths($parameter), do: [\"lib\", \"test/support\"]\ndefp elixirc_paths(_), do: [\"lib\"]")
                ),
            )
        }
    }

    /** One env is not two atoms, so the clause never runs. */
    fun testElixircPathsOfAClauseThatMatchesTwoEnvsAreNoEnvs() {
        assertEquals(
            paths(compiled("lib")),
            ProjectKeywords.elixircPaths(elixircPathsProject("defp elixirc_paths(:test = :dev), do: [\"tools\"]\ndefp elixirc_paths(_), do: [\"lib\"]")),
        )
    }

    /** `++` joins the lists each side gives, and a path reached only through the `:test` clause is compiled only there. */
    fun testElixircPathsJoinedWithPlusPlusAreBothLists() {
        assertEquals(
            paths(compiled("lib"), testOnly("test/support")),
            ProjectKeywords.elixircPaths(
                elixircPathsProject("defp elixirc_paths(:test), do: elixirc_paths(:dev) ++ [\"test/support\"]\ndefp elixirc_paths(_), do: [\"lib\"]")
            ),
        )
    }

    /** Elixir reads `[a | rest]` as `[a] ++ rest`. */
    fun testElixircPathsWrittenWithATailAreBothLists() {
        assertEquals(
            paths(testOnly("test/support"), compiled("lib")),
            ProjectKeywords.elixircPaths(
                elixircPathsProject("defp elixirc_paths(:test), do: [\"test/support\" | elixirc_paths(:dev)]\ndefp elixirc_paths(_), do: [\"lib\"]")
            ),
        )
    }

    fun testElixircPathsBesideAListThatCantBeReadAreUnknown() {
        listOf("[\"lib\" | Other.paths()]", "[\"lib\"] ++ Other.paths()", "Other.paths() ++ [\"lib\"]").forEach { paths ->
            assertEquals(
                paths,
                ProjectKeywords.Reading.Unknown,
                ProjectKeywords.elixircPaths(elixircPathsProject("defp elixirc_paths(_), do: $paths")),
            )
        }
    }

    /** A list joined with `++` to the `:test` clause's is reached only through that clause, as each side keeps its own env. */
    fun testElixircPathsJoinedToAnEnvClausesPathsKeepTheirTestOnly() {
        assertEquals(
            paths(compiled("lib"), testOnly("test/support"), compiled("x")),
            ProjectKeywords.elixircPaths(
                mixExs(
                    "defmodule MyApp.MixProject do\n  use Mix.Project\n\n" +
                        "  def project, do: [app: :my_app, elixirc_paths: elixirc_paths(Mix.env()) ++ [\"x\"]]\n\n" +
                        "  defp elixirc_paths(:test), do: [\"lib\", \"test/support\"]\n  defp elixirc_paths(_), do: [\"lib\"]\nend\n"
                )
            ),
        )
    }

    /** `nil` is merged over Mix's default, and `mix compile` raises on it, so it names no paths. */
    fun testElixircPathsNilIsUnknown() {
        assertEquals(ProjectKeywords.Reading.Unknown, ProjectKeywords.elixircPaths(keywordsProject("[app: :my_app, elixirc_paths: nil]")))
    }

    /** Mix up to 1.19 compiles a charlist path, and 1.20 raises on it, so which it is depends on the leg. */
    fun testElixircPathsWithACharlistIsUnknown() {
        assertEquals(
            ProjectKeywords.Reading.Unknown,
            ProjectKeywords.elixircPaths(elixircPathsProject("defp elixirc_paths(_), do: ['lib']")),
        )
    }

    /** A clause that calls itself never returns a list. */
    fun testElixircPathsThatCallThemselvesAreUnknown() {
        assertEquals(
            ProjectKeywords.Reading.Unknown,
            ProjectKeywords.elixircPaths(elixircPathsProject("defp elixirc_paths(:test), do: elixirc_paths(:test) ++ [\"test/support\"]\ndefp elixirc_paths(_), do: [\"lib\"]")),
        )
    }

    /** `Mix.env()` is an atom, so a clause for a string never runs. */
    fun testElixircPathsOfAStringClauseAreNotMixEnvs() {
        assertEquals(
            paths(compiled("lib")),
            ProjectKeywords.elixircPaths(elixircPathsProject("defp elixirc_paths(\"test\"), do: [\"tools\"]\ndefp elixirc_paths(_), do: [\"lib\"]")),
        )
    }

    /** Each `++` of a list joined to itself is read once per side, not once per pair of the lists each side may be. */
    fun testElixircPathsJoinedToThemselvesManyTimesAreRead() {
        assertEquals(
            paths(compiled("lib"), testOnly("test/support")),
            ProjectKeywords.elixircPaths(
                mixExs(
                    "defmodule MyApp.MixProject do\n  use Mix.Project\n\n  def project, do: [app: :my_app, elixirc_paths: j5()]\n\n" +
                        (1..5).joinToString("") { "  defp j$it, do: j${it - 1}() ++ j${it - 1}()\n" } +
                        "  defp j0, do: env_paths(Mix.env())\n" +
                        "  defp env_paths(:test), do: [\"lib\", \"test/support\"]\n  defp env_paths(_), do: [\"lib\"]\nend\n"
                )
            ),
        )
    }

    fun testElixircPathsOfHelpersEachCallingTheNextTwiceAreReadInTime() {
        val mixExs = mixExs(
            "defmodule MyApp.MixProject do\n  use Mix.Project\n\n  def project, do: [app: :my_app, elixirc_paths: j40()]\n\n" +
                (1..40).joinToString("") { "  defp j$it, do: j${it - 1}() ++ j${it - 1}()\n" } +
                "  defp j0, do: env_paths(Mix.env())\n" +
                "  defp env_paths(:test), do: [\"lib\", \"test/support\"]\n  defp env_paths(_), do: [\"lib\"]\nend\n"
        )

        assertEquals(paths(compiled("lib"), testOnly("test/support")), cancelledAfter(10) { ProjectKeywords.elixircPaths(mixExs) })
    }

    fun testElixircPathsOfHelpersEachReachingTheNextByTwoRoutesAreReadInTime() {
        val mixExs = mixExs(
            "defmodule MyApp.MixProject do\n  use Mix.Project\n\n  def project, do: [app: :my_app, elixirc_paths: j40()]\n\n" +
                (1..40).joinToString("") {
                    "  defp j$it, do: a$it() ++ b$it()\n  defp a$it, do: j${it - 1}()\n  defp b$it, do: j${it - 1}()\n"
                } +
                "  defp j0, do: env_paths(Mix.env())\n" +
                "  defp env_paths(:test), do: [\"lib\", \"test/support\"]\n  defp env_paths(_), do: [\"lib\"]\nend\n"
        )

        assertEquals(paths(compiled("lib"), testOnly("test/support")), cancelledAfter(10) { ProjectKeywords.elixircPaths(mixExs) })
    }

    fun testElixircPathsOfHelpersEachRunningBothClausesOfTheNextAreReadInTime() {
        val mixExs = mixExs(
            "defmodule MyApp.MixProject do\n  use Mix.Project\n\n  def project, do: [app: :my_app, elixirc_paths: j40(Mix.env())]\n\n" +
                (1..40).joinToString("") {
                    "  defp j$it(:test), do: j${it - 1}(Mix.env())\n  defp j$it(_), do: j${it - 1}(Mix.env())\n"
                } +
                "  defp j0(:test), do: [\"lib\", \"test/support\"]\n  defp j0(_), do: [\"lib\"]\nend\n"
        )

        assertEquals(paths(compiled("lib"), testOnly("test/support")), cancelledAfter(10) { ProjectKeywords.elixircPaths(mixExs) })
    }

    fun testElixircPathsOfHelpersEachCallingTheNextTwiceAboveOneThatCallsItselfAreReadInTime() {
        val mixExs = mixExs(
            "defmodule MyApp.MixProject do\n  use Mix.Project\n\n  def project, do: [app: :my_app, elixirc_paths: j40()]\n\n" +
                (1..40).joinToString("") { "  defp j$it, do: j${it - 1}() ++ j${it - 1}()\n" } +
                "  defp j0, do: if(System.get_env(\"AGAIN\"), do: j0(), else: [\"lib\"])\nend\n"
        )

        assertEquals(ProjectKeywords.Reading.Unknown, cancelledAfter(10) { ProjectKeywords.elixircPaths(mixExs) })
    }

    /** `inner(Mix.env())` in the clause `outer(:dev)` runs only where the env is `:dev`, so never `inner(:test)`. */
    fun testElixircPathsCarryTheEnvAClauseWasChosenForIntoTheCallsItMakes() {
        assertEquals(
            paths(compiled("lib")),
            ProjectKeywords.elixircPaths(
                projectCalling(
                    "outer(Mix.env())",
                    "defp outer(:dev), do: inner(Mix.env())\ndefp outer(_), do: [\"lib\"]\n" +
                        "defp inner(:test), do: [\"tools\"]\ndefp inner(_), do: [\"lib\"]",
                )
            ),
        )
    }

    /** `env` is `Mix.env()`, so `paths(:test)` runs only in the test env. */
    fun testElixircPathsCarryMixEnvThroughAParameter() {
        assertEquals(
            paths(compiled("lib"), testOnly("support")),
            ProjectKeywords.elixircPaths(elixircPathsProject("defp elixirc_paths(env), do: paths(env)\n$ENV_PATHS")),
        )
    }

    /** `helper(Mix.env())` in the clause `outer(:dev)` gives `env` the env that clause runs in, so never `paths(:test)`. */
    fun testElixircPathsCarryAChosenEnvThroughAParameter() {
        assertEquals(
            paths(compiled("lib")),
            ProjectKeywords.elixircPaths(
                projectCalling(
                    "outer(Mix.env())",
                    "defp outer(:dev), do: helper(:mix, Mix.env())\ndefp outer(_), do: [\"lib\"]\n" +
                        "defp helper(_kind, env), do: paths(env)\n$ENV_PATHS",
                )
            ),
        )
    }

    fun testElixircPathsCarryALiteralThroughAParameter() {
        assertEquals(
            paths(compiled("lib")),
            ProjectKeywords.elixircPaths(projectCalling("base(:dev)", "defp base(env), do: paths(env)\n$ENV_PATHS")),
        )
    }

    /** The body binds `env` again, to a value that isn't read, so either clause of `paths` may run in any env. */
    fun testElixircPathsOfAParameterBoundAgainAreEveryClauses() {
        assertEquals(
            paths(compiled("lib"), compiled("support")),
            ProjectKeywords.elixircPaths(
                elixircPathsProject("defp elixirc_paths(env) do\n  env = other(env)\n  paths(env)\nend\n$ENV_PATHS")
            ),
        )
    }

    /** The `env` of `@env` is the attribute's name, and binds no `env`. */
    fun testElixircPathsOfAParameterBesideAnAttributeOfItsNameCarryItsValue() {
        assertEquals(
            paths(compiled("lib")),
            ProjectKeywords.elixircPaths(
                projectCalling("base(:dev)", "@env :dev\ndefp base(env) do\n  @env = env\n  paths(env)\nend\n$ENV_PATHS")
            ),
        )
    }

    /** The `dirs` of `@dirs` is the attribute's name, so the one in the body calls the function. */
    fun testElixircPathsOfABareCallInAClauseThatMatchesAnAttributeOfItsNameAreItsFunctions() =
        assertPaths(paths(compiled("lib")), "list(:all)", "@dirs :all\ndefp list(@dirs), do: dirs\ndefp dirs, do: [\"lib\"]")

    /** A bare name given a `do` block is a call, whatever a parameter of its name holds. */
    fun testElixircPathsOfABareCallWithADoBlockAreItsFunctions() =
        assertPaths(
            paths(compiled("lib")),
            "list(:all)",
            "defp list(dirs) do\n  dirs do\n    :x\n  end\nend\ndefp dirs(do: _), do: [\"lib\"]",
        )

    fun testElixircPathsOfAClauseEveryArgumentMatchesEndTheSearch() {
        assertEquals(
            paths(compiled("lib")),
            ProjectKeywords.elixircPaths(
                projectCalling("paths(:dev, :local)", "defp paths(:dev, _), do: [\"lib\"]\ndefp paths(_, _), do: [\"tools\"]")
            ),
        )
    }

    /** `paths(x, x)` runs only where both arguments are one term. */
    fun testElixircPathsOfAClauseRepeatingAVariableTheArgumentsDifferForAreNotRead() {
        assertEquals(
            paths(compiled("lib")),
            ProjectKeywords.elixircPaths(projectCalling("paths(:dev, :local)", "defp paths(x, x), do: [\"tools\"]\ndefp paths(_, _), do: [\"lib\"]")),
        )
    }

    fun testElixircPathsOfAClauseRepeatingAVariableTheArgumentsAreForEndTheSearch() {
        assertEquals(
            paths(compiled("tools")),
            ProjectKeywords.elixircPaths(projectCalling("paths(:dev, :dev)", "defp paths(x, x), do: [\"tools\"]\ndefp paths(_, _), do: [\"lib\"]")),
        )
    }

    /** Both arguments are one env, which can't be `:dev` and `:test`. */
    fun testElixircPathsOfAClauseNamingTwoEnvsForOneAreNotRead() {
        assertEquals(
            paths(compiled("lib")),
            ProjectKeywords.elixircPaths(
                projectCalling("paths(Mix.env(), Mix.env())", "defp paths(:dev, :test), do: [\"tools\"]\ndefp paths(_, _), do: [\"lib\"]")
            ),
        )
    }

    fun testElixircPathsOfAClauseNamingOneEnvTwiceAreThatEnvs() {
        assertEquals(
            paths(compiled("lib"), testOnly("support")),
            ProjectKeywords.elixircPaths(
                projectCalling(
                    "paths(Mix.env(), Mix.env())",
                    "defp paths(:test, :test), do: [\"lib\", \"support\"]\ndefp paths(_, _), do: [\"lib\"]",
                )
            ),
        )
    }

    /** `x` is `:test`, so `Mix.env()`, given to the same `x`, is too. */
    fun testElixircPathsOfAClauseRepeatingAVariableForMixEnvAndAnAtomAreThatEnvs() {
        assertEquals(
            paths(compiled("lib"), testOnly("support")),
            ProjectKeywords.elixircPaths(
                projectCalling("paths(Mix.env(), :test)", "defp paths(x, x), do: [\"lib\", \"support\"]\ndefp paths(_, _), do: [\"lib\"]")
            ),
        )
    }

    fun testElixircPathsOfAClauseRepeatingAVariableForAnotherEnvThanItNamesAreNotRead() {
        assertEquals(
            paths(compiled("lib")),
            ProjectKeywords.elixircPaths(
                projectCalling(
                    "paths(Mix.env(), :test, Mix.env())",
                    "defp paths(x, x, :dev), do: [\"tools\"]\ndefp paths(_, _, _), do: [\"lib\"]",
                )
            ),
        )
    }

    fun testElixircPathsOfAClauseRepeatingAVariableForMixEnvEndTheSearch() {
        assertEquals(
            paths(compiled("lib")),
            ProjectKeywords.elixircPaths(
                projectCalling("paths(Mix.env(), Mix.env())", "defp paths(x, x), do: [\"lib\"]\ndefp paths(_, _), do: [\"tools\"]")
            ),
        )
    }

    fun testElixircPathsOfAClauseAnArgumentRulesOutAreNotRead() {
        assertEquals(
            paths(compiled("tools")),
            ProjectKeywords.elixircPaths(
                projectCalling("paths(:prod, :local)", "defp paths(:dev, _), do: [\"lib\"]\ndefp paths(_, _), do: [\"tools\"]")
            ),
        )
    }

    /** `Mix.env()` is an atom, so a clause for a float never runs. */
    fun testElixircPathsOfAFloatClauseAreNotMixEnvs() {
        assertEquals(
            paths(compiled("lib")),
            ProjectKeywords.elixircPaths(elixircPathsProject("defp elixirc_paths(1.0), do: [\"tools\"]\ndefp elixirc_paths(_), do: [\"lib\"]")),
        )
    }

    fun testElixircPathsOfATupleClauseAreNotMixEnvs() {
        assertEquals(
            paths(compiled("lib")),
            ProjectKeywords.elixircPaths(elixircPathsProject("defp elixirc_paths({:test, _}), do: [\"tools\"]\ndefp elixirc_paths(_), do: [\"lib\"]")),
        )
    }

    /** Mix runs `elixirc_paths(:test)` in every env, so the paths of the clause it runs are compiled in every env. */
    fun testElixircPathsOfALiteralTestArgumentAreNotTestOnly() {
        assertEquals(
            paths(compiled("lib"), compiled("test/support")),
            ProjectKeywords.elixircPaths(
                projectCalling(
                    "elixirc_paths(:test)",
                    "defp elixirc_paths(:test), do: [\"lib\", \"test/support\"]\ndefp elixirc_paths(_), do: [\"lib\"]",
                )
            ),
        )
    }

    /** `test_paths:` is read through a local call as `elixirc_paths:` is: each clause's paths. */
    fun testTestPathsThroughALocalCallAreItsClausesPaths() {
        assertEquals(
            ProjectKeywords.Reading.Written(listOf("integration", "test")),
            ProjectKeywords.testPaths(
                projectCalling(
                    "test_paths(Mix.env())",
                    "defp test_paths(:integration), do: [\"integration\"]\ndefp test_paths(_), do: [\"test\"]",
                    keyword = "test_paths",
                )
            ),
        )
    }

    fun testTestPathsWhoseClauseInterpolatesAreUnknown() {
        assertEquals(
            ProjectKeywords.Reading.Unknown,
            ProjectKeywords.testPaths(
                projectCalling(
                    "test_paths(System.get_env(\"POOL\"))",
                    "defp test_paths(nil), do: [\"test\"]\ndefp test_paths(pool), do: [\"integration_test/#{pool}\"]",
                    keyword = "test_paths",
                )
            ),
        )
    }

    fun testAHeadsMixEnvDefaultIsTheEnvTheCallRunsIn() =
        assertPaths(paths(compiled("lib"), testOnly("support")), "paths()", "defp paths(env \\\\ Mix.env())\n$ENV_PATHS")

    fun testAMixEnvDefaultIsPassedOnToAnotherFunction() =
        assertPaths(paths(compiled("lib"), testOnly("support")), "outer()", "defp outer(env \\\\ Mix.env()), do: paths(env)\n$ENV_PATHS")

    /** `paths/0` runs in the test env alone, so its `other` clause never does. */
    fun testAMixEnvDefaultIsTheEnvAlreadyKnown() =
        assertPaths(
            paths(compiled("lib"), testOnly("support")),
            "outer(Mix.env())",
            "defp outer(:test), do: paths()\ndefp outer(_), do: [\"lib\"]\n" +
                "defp paths(env \\\\ Mix.env())\ndefp paths(:test), do: [\"lib\", \"support\"]\ndefp paths(_), do: [\"other\"]"
        )

    fun testADefaultFillsTheParameterTheCallLeavesOut() {
        val kindFirst = "defp paths(kind, env \\\\ :dev)\ndefp paths(:mix, :test), do: [\"tools\"]\ndefp paths(:mix, _), do: [\"lib\"]"

        assertPaths(paths(compiled("lib")), "paths(:mix)", kindFirst)
        assertPaths(paths(compiled("tools")), "paths(:mix, :test)", kindFirst)
    }

    /** A parameter without a default always takes an argument, so `:mix` is `kind`. */
    fun testADefaultBeforeAParameterWithoutOneIsLeftOut() =
        assertPaths(
            paths(compiled("lib")),
            "paths(:mix)",
            "defp paths(env \\\\ :dev, kind)\ndefp paths(:dev, :mix), do: [\"lib\"]\ndefp paths(_, _), do: [\"tools\"]"
        )

    fun testAProjectBelowAHeadWithDefaultsIsRead() =
        assertEquals(
            ProjectKeywords.Reading.Written("my_app"),
            ProjectKeywords.app(mixExs(projectModule("use Mix.Project\n\ndef project(opts \\\\ [])", "def project(_opts), do: [app: :my_app]")))
        )

    fun testAProjectWithADefaultIsRead() =
        assertEquals(
            ProjectKeywords.Reading.Written("my_app"),
            ProjectKeywords.app(mixExs(projectModule("use Mix.Project", "def project(opts \\\\ []), do: [app: :my_app]")))
        )

    fun testADefaultOfProjectIsPassedOnToAnotherFunction() {
        val given = "do: [app: :my_app, elixirc_paths: paths(env)]"
        val expected = listOf(":dev" to paths(compiled("lib")), "Mix.env()" to paths(compiled("lib"), testOnly("support")))
            .flatMap { (default, paths) ->
                val head = "def project(env \\\\ $default)"

                listOf("$head, $given" to paths, "$head\ndef project(env), $given" to paths)
            }

        assertEquals(
            expected.joinToString("\n"),
            expected.joinToString("\n") { (clauses, _) ->
                (clauses to ProjectKeywords.elixircPaths(mixExs(projectModule("use Mix.Project\n\n$ENV_PATHS", clauses)))).toString()
            }
        )
    }

    /** Whichever clause of `project/0` runs, the project's paths in each env are the same. */
    fun testClausesOfProjectForAnEnvWithTheSamePathsAreOneReading() {
        val expected = listOf("[\"lib\"]" to paths(compiled("lib")), "paths(Mix.env())" to paths(compiled("lib"), testOnly("support")))

        assertEquals(
            expected.joinToString("\n"),
            expected.joinToString("\n") { (value, _) ->
                val clauses = "def project(env \\\\ Mix.env())\n" +
                    "def project(:test), do: [elixirc_paths: $value]\ndef project(_), do: [elixirc_paths: $value]"

                (value to ProjectKeywords.elixircPaths(mixExs(projectModule("use Mix.Project\n\n$ENV_PATHS", clauses)))).toString()
            }
        )
    }

    private fun assertPaths(expected: ProjectKeywords.Reading<List<ProjectKeywords.ElixircPath>>, call: String, clauses: String) =
        assertEquals(expected, ProjectKeywords.elixircPaths(projectCalling(call, clauses)))

    /** A project whose [keyword] is [call], one of the functions [clauses] define. */
    private fun projectCalling(call: String, clauses: String, keyword: String = "elixirc_paths"): ElixirFile =
        mixExs(
            "defmodule MyApp.MixProject do\n  use Mix.Project\n\n  def project, do: [app: :my_app, $keyword: $call]\n\n" +
                "${clauses.prependIndent("  ")}\nend\n"
        )

    /** A project whose `elixirc_paths:` is `elixirc_paths(Mix.env())`, defined by [clauses]. */
    private fun elixircPathsProject(clauses: String): ElixirFile = projectCalling("elixirc_paths(Mix.env())", clauses)

    private fun paths(vararg paths: ProjectKeywords.ElixircPath) = ProjectKeywords.Reading.Written(paths.toList())

    private fun compiled(path: String) = ProjectKeywords.ElixircPath(path, testOnly = false)

    private fun testOnly(path: String) = ProjectKeywords.ElixircPath(path, testOnly = true)

    /** A `project/0` that returns [body], or [handled] where its `rescue` block runs. */
    private fun handlerProject(body: String, handled: String): ElixirFile = blockProject(body, "rescue\n    _ -> $handled")

    /** A `project/0` that returns [body]. */
    private fun keywordsProject(body: String): ElixirFile =
        mixExs("defmodule MyApp.MixProject do\n  use Mix.Project\n\n  def project, do: $body\nend\n")

    /** That a module whose [body] precedes its `project/0` is read as the project of `my_app`. */
    private fun assertApp(body: String) {
        assertEquals(ProjectKeywords.Reading.Written("my_app"), ProjectKeywords.app(mixExs(projectModule(body))))
    }

    /** That a module whose [body] precedes [project] is no project, as its `use` names another module than `Mix.Project`. */
    private fun assertNotTheProject(body: String, project: String = MY_APP_PROJECT) {
        val mixExs = mixExs(projectModule(body, project))

        assertEquals(ProjectKeywords.Reading.Unknown, ProjectKeywords.app(mixExs))
        assertEquals(UsesMixProject.NO, ProjectKeywords.projectModules(mixExs).first().usesMixProject)
    }

    /** A module of [body], then [project]. */
    private fun projectModule(body: String, project: String = MY_APP_PROJECT): String =
        "defmodule MyApp.MixProject do\n${body.prependIndent("  ")}\n\n${project.prependIndent("  ")}\nend\n"

    private fun mixExs(text: String): ElixirFile =
        myFixture.configureByText(Project.MIX_EXS, text.trimIndent()) as ElixirFile
}

/** The `project/0` of a module read as the project of `my_app`. */
private const val MY_APP_PROJECT = "def project, do: [app: :my_app]"

/** A `paths/1` that names `support` only where its argument is `:test`. */
private const val ENV_PATHS = "defp paths(:test), do: [\"lib\", \"support\"]\ndefp paths(_), do: [\"lib\"]"
