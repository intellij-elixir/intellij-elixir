package org.elixir_lang.mix

import com.intellij.openapi.application.ReadAction
import com.intellij.openapi.command.WriteCommandAction
import com.intellij.openapi.progress.EmptyProgressIndicator
import com.intellij.openapi.progress.ProgressManager
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.util.concurrency.AppExecutorUtil
import org.elixir_lang.PlatformTestCase
import org.elixir_lang.psi.ElixirAccessExpression
import org.elixir_lang.psi.ElixirDoBlock
import org.elixir_lang.psi.ElixirFile
import java.util.concurrent.TimeUnit

class DepsTest : PlatformTestCase() {
    /**
     * No source parses to an access expression without exactly one child, so the test gives a second child to the one ending
     * a `deps` helper.
     */
    fun testDepsHelperEndingInAccessExpressionWithoutExactlyOneChildHasNoDeps() {
        val psiFile = myFixture.configureByText(
            "mix.exs",
            """
            defmodule Sample.MixProject do
              use Mix.Project

              def project do
                [deps: deps()]
              end

              defp deps do
                [ecto_dep()]
              end

              defp ecto_dep do
                1
              end
            end
            """.trimIndent()
        )
        val accessExpression = PsiTreeUtil.findChildrenOfType(psiFile, ElixirAccessExpression::class.java).single {
            PsiTreeUtil.getParentOfType(it, ElixirDoBlock::class.java)?.parent?.text?.startsWith("defp ecto_dep") == true
        }

        WriteCommandAction.runWriteCommandAction(project) {
            accessExpression.node.addChild(accessExpression.firstChild.copy().node)
        }

        assertEquals(2, accessExpression.children.size)

        val gatherer = DepGatherer()
        val indicator = EmptyProgressIndicator()
        val cancellation = AppExecutorUtil.getAppScheduledExecutorService().schedule(indicator::cancel, 10, TimeUnit.SECONDS)

        try {
            ProgressManager.getInstance().runProcess({ psiFile.accept(gatherer) }, indicator)
        } finally {
            cancellation.cancel(false)
        }

        assertFalse("gathering deps did not return within 10 seconds", indicator.isCanceled)
        assertEmpty(gatherer.depSet)
    }

    /** A `deps` function written `defp deps, do: [...]` returns its list as a `do:` value, as one with a `do` block does. */
    fun testADepsFunctionWrittenWithADoKeywordHasItsDeps() {
        assertEquals(
            setOf("foo"),
            gatheredApps(
                """
                def project do
                  [deps: deps()]
                end

                defp deps, do: [{:foo, "~> 1.0"}]
                """.trimIndent()
            ),
        )
    }

    /** A `project/0` written `def project, do: [...]` returns its list as a `do:` value, as one with a `do` block does. */
    fun testAProjectFunctionWrittenWithADoKeywordHasItsDepsAndDepsPath() {
        val gatherer = gathered(
            """
            defmodule Sample.MixProject do
              use Mix.Project

              def project, do: [deps_path: "../../deps", deps: deps()]

              defp deps do
                [{:foo, "~> 1.0"}]
              end
            end
            """.trimIndent()
        )

        assertEquals(setOf("foo"), gatherer.apps)
        assertEquals("../../deps", depsPathOfTheFile())
    }

    /** Mix keeps a key `project/0` gives twice, and reads the first. */
    fun testDepsGivenTwiceAreTheFirst() {
        assertEquals(
            setOf("foo"),
            gatheredApps(
                """
                def project, do: [deps: deps(), deps: other()]

                defp deps, do: [{:foo, "~> 1.0"}]

                defp other, do: [{:bar, "~> 1.0"}]
                """.trimIndent()
            ),
        )
    }

    fun testADepsPathGivenTwiceIsTheFirst() {
        assertEquals("../first", depsPath(inModule("def project, do: [deps_path: \"../first\", deps_path: \"../second\"]")))
    }

    /** Elixir reads `(deps())` as `deps()`. */
    fun testParenthesizedDepsAreGathered() {
        assertEquals(
            setOf("foo"),
            gatheredApps("def project, do: [app: :sample, deps: (deps())]\n\ndefp deps, do: [{:foo, \"~> 1.0\"}]"),
        )
    }

    /** Mix reads the project of the module that `use Mix.Project` pushes, not a helper module's `project/0` before it. */
    fun testAHelpersProjectBeforeTheMixProjectIsPassedOver() {
        val gatherer = gathered(
            """
            defmodule Helper do
              def project, do: []
            end

            defmodule Sample.MixProject do
              use Mix.Project

              def project, do: [deps_path: "../deps", deps: deps()]

              defp deps, do: [{:foo, "~> 1.0"}]
            end
            """.trimIndent()
        )

        assertEquals(setOf("foo"), gatherer.apps)
        assertEquals("../deps", depsPathOfTheFile())
    }

    /** A nested project's `deps/0` is its own module's, not the enclosing module's of the same name. */
    fun testANestedProjectsDepsAreItsOwnModules() {
        val text = """
            defmodule Outer do
              defp deps, do: [{:a, "~> 1.0"}]

              defmodule Inner do
                use Mix.Project

                def project, do: [app: :i, deps: deps()]

                defp deps, do: [{:b, "~> 1.0"}]
              end
            end
            """.trimIndent()

        assertEquals(ProjectKeywords.Reading.Written(setOf("b")), declaredIn(text))
        assertEquals(setOf("b"), gathered(text).apps)
    }

    fun testAMixProjectUsedThroughAnAliasIsGathered() {
        val gatherer = gathered(
            """
            defmodule Sample.MixProject do
              alias Mix.Project
              use Project

              def project, do: [deps_path: "../deps", deps: deps()]

              defp deps, do: [{:foo, "~> 1.0"}]
            end
            """.trimIndent()
        )

        assertEquals(setOf("foo"), gatherer.apps)
        assertEquals("../deps", depsPathOfTheFile())
    }

    fun testAMixProjectUsedThroughAnAliasBesideAHelpersProjectIsGathered() {
        val gatherer = gathered(
            """
            defmodule Helper do
              def project, do: []
            end

            defmodule Sample.MixProject do
              alias Mix.Project
              use Project

              def project, do: [deps_path: "../deps", deps: deps()]

              defp deps, do: [{:foo, "~> 1.0"}]
            end
            """.trimIndent()
        )

        assertEquals(setOf("foo"), gatherer.apps)
        assertEquals("../deps", depsPathOfTheFile())
    }

    /** A `deps_path:` string is read as Mix reads it, its escapes decoded. */
    fun testAnEscapedDepsPathIsDecoded() {
        assertEquals("../deps", depsPath(inModule("def project, do: [deps_path: \"..\\x2fdeps\"]")))
    }

    /** An interpolated `deps_path:` is known only when the code runs. */
    fun testAnInterpolatedDepsPathIsUnread() {
        assertNull(depsPath(inModule("def project, do: [deps_path: \"#{root}/deps\"]")))
    }

    /** `Mix.Project.deps_path/1` expands a charlist as it does a string. */
    fun testACharlistDepsPathIsRead() {
        assertEquals("../deps", depsPath(inModule("def project, do: [deps_path: '../deps']")))
    }

    fun testAParenthesizedDepsPathIsRead() {
        assertEquals("../deps", depsPath(inModule("def project, do: [deps_path: (\"../deps\")]")))
    }

    /** `project/0` takes no argument, so its first clause is the one Mix calls. */
    fun testASecondProjectClauseIsNeverRead() {
        val gatherer = gathered(
            inModule(
                """
                def project, do: [app: :sample]

                def project, do: [app: :sample, deps_path: "../other", deps: deps()]

                defp deps, do: [{:foo, "~> 1.0"}]
                """.trimIndent()
            )
        )

        assertEmpty(gatherer.depSet)
        assertNull(depsPathOfTheFile())
    }

    fun testAProjectFunctionReturningAnEmptyListHasNoDeps() {
        listOf("def project, do: []", "def project do\n  []\nend").forEach { project ->
            val gatherer = gathered(inModule(project))

            assertEmpty(project, gatherer.depSet)
            assertNull(project, depsPathOfTheFile())
        }
    }

    /** A dependency's app is its tuple's first atom, whatever the requirement or options say, and nothing is resolved. */
    fun testDeclaredNamesAreEachTuplesFirstAtom() {
        assertDeclared(
            setOf("phoenix", "foo"),
            """
            def project, do: [app: :a, deps: deps()]

            defp deps, do: [{:phoenix, "~> 1.7"}, {:foo, path: "../bar"}]
            """,
        )
    }

    fun testDeclaredNamesOfAGeneratedPhoenixProject() {
        assertDeclared(
            setOf("phoenix", "phoenix_live_view", "phoenix_live_reload", "esbuild", "heroicons", "bandit"),
            """
            def project, do: [app: :a, deps: deps()]

            defp deps do
              [
                {:phoenix, "~> 1.7.14"},
                {:phoenix_live_view, "~> 1.0", override: true},
                {:phoenix_live_reload, "~> 1.2", only: :dev},
                {:esbuild, "~> 0.8", runtime: Mix.env() == :dev},
                {:heroicons, github: "tailwindlabs/heroicons", tag: "v2.1.1", sparse: "optimized", app: false, compile: false, depth: 1},
                {:bandit, "~> 1.5"}
              ]
            end
            """,
        )
    }

    fun testDepsGivenTwiceDeclareTheFirstList() {
        assertDeclared(
            setOf("foo"),
            """
            def project, do: [app: :a, deps: deps(), deps: other()]

            defp deps, do: [{:foo, "~> 1.0"}]

            defp other, do: [{:bar, "~> 1.0"}]
            """,
        )
    }

    fun testNoDepsKeywordDeclaresNone() {
        assertDeclared(emptySet(), "def project, do: [app: :a]")
    }

    fun testAnEmptyProjectListDeclaresNone() {
        assertDeclared(emptySet(), "def project, do: []")
    }

    fun testADepsHelperWithAnEmptyListDeclaresNone() {
        assertDeclared(emptySet(), projectWith("deps()", "defp deps, do: []"))
    }

    /** `{:config_path, "settings/main.exs"}` is a pair `Keyword.get/2` reads, and the list names no `deps:`. */
    fun testAProjectListOfTuplesWithoutDepsDeclaresNone() {
        assertDeclared(emptySet(), "def project, do: [{:config_path, \"settings/main.exs\"}]")
    }

    fun testNoProjectFunctionIsUnread() {
        assertUnread("defp project, do: [deps: deps()]\n\ndefp deps, do: [{:foo, \"~> 1.0\"}]")
    }

    fun testAnElementThatIsACallIsUnread() {
        assertUnread(projectWith("deps()", "defp deps, do: [{:foo, \"~> 1.0\"}, ecto_dep()]"))
    }

    fun testATupleWhoseFirstElementIsNotAnAtomIsUnread() {
        assertUnread(projectWith("deps()", "defp deps, do: [{name(), \"~> 1.0\"}]"))
    }

    /** A definer may return `++` of two lists it can read, and declares both lists' deps. */
    fun testADepsFunctionJoiningTwoListsHasBothListsDeps() {
        assertDeclaredAndGathered(
            setOf("foo", "bar"),
            projectWith("deps()", "defp deps, do: base() ++ [{:bar, \"~> 1.0\"}]\n\ndefp base, do: [{:foo, \"~> 1.0\"}]"),
        )
    }

    fun testDepsJoiningTwoDefinedListsHaveBothListsDeps() {
        assertDeclaredAndGathered(
            setOf("foo", "bar"),
            projectWith("deps() ++ extra()", "defp deps, do: [{:foo, \"~> 1.0\"}]\n\ndefp extra, do: [{:bar, \"~> 1.0\"}]"),
        )
    }

    /** Elixir reads `[a | rest]` as `[a] ++ rest`. */
    fun testADepsListWrittenWithATailHasTheTailsDepsToo() {
        assertDeclaredAndGathered(
            setOf("foo", "bar"),
            projectWith("deps()", "defp deps, do: [{:foo, path: \"foo\"} | extra()]\n\ndefp extra, do: [{:bar, \"~> 1.0\"}]"),
        )
    }

    fun testDepsJoiningAnUndefinedFunctionAreUnread() {
        assertUnread(projectWith("deps() ++ extra()", "defp deps, do: [{:foo, \"~> 1.0\"}]"))
    }

    fun testADepsListWithAnUnreadTailGathersItsOwnDeps() =
        assertUnreadAndGathered(
            setOf("foo", "bar"),
            projectWith("deps([])", "defp deps(rest), do: [{:foo, path: \"foo\"}, {:bar, \"~> 1.0\"} | rest]"),
        )

    fun testDepsJoinedToAnotherModulesAreGathered() {
        val deps = "defp deps, do: [{:foo, \"~> 1.0\"}]"

        assertUnreadAndGathered(setOf("foo"), projectWith("deps() ++ Other.deps()", deps))
        assertUnreadAndGathered(setOf("foo"), projectWith("Other.deps() ++ deps()", deps))
    }

    /** `extra/0` is read, and what it returns isn't. */
    fun testDepsJoinedToAFunctionThatReturnsAnUnreadListAreGathered() =
        assertUnreadAndGathered(
            setOf("foo"),
            projectWith("deps() ++ extra()", "defp deps, do: [{:foo, \"~> 1.0\"}]\n\ndefp extra, do: fetch()"),
        )

    fun testAnInlineDepsListIsDeclaredAndGathered() {
        assertDeclaredAndGathered(setOf("foo"), "def project, do: [deps: [{:foo, \"~> 1.0\"}]]")
    }

    fun testDepsNamedThroughAnAttributeAreUnread() {
        assertUnread("@deps [{:foo, \"~> 1.0\"}]\n\ndef project, do: [deps: @deps]")
    }

    fun testADepsCallWithNoDefinerInTheFileIsUnread() {
        assertUnread("def project, do: [deps: deps()]")
    }

    /** Only the module whose `project/0` names `deps/0` defines it, so another module's function of that name is not read. */
    fun testADepsFunctionOfAnotherModuleIsNotTheProjects() {
        assertEquals(
            ProjectKeywords.Reading.Written(emptySet<String>()),
            declaredIn(
                """
                defmodule Sample.MixProject do
                  use Mix.Project

                  def project, do: [deps: deps()]

                  defp deps, do: []
                end

                defmodule Sample.Other do
                  defp deps, do: [{:ghost, "~> 1.0"}]
                end
                """.trimIndent()
            ),
        )
    }

    /** A bare `deps` is the variable `project/0` bound earlier, not a call of `deps/0`, and its value is never read. */
    fun testABareDepsNameBoundByAMatchIsUnread() = assertUnreadAndNoneGathered(bound("deps = [{:foo, \"~> 1.0\"}]"))

    fun testABareDepsNameBoundInATuplePatternIsUnread() =
        assertUnreadAndNoneGathered(bound("{deps, _} = {[{:foo, \"~> 1.0\"}], 1}"))

    fun testABareDepsNameBoundInAChainOfMatchesIsUnread() =
        assertUnreadAndNoneGathered(bound("_ = other = deps = [{:foo, \"~> 1.0\"}]"))

    /** `destructure` binds its pattern for the code after it, as a match does. */
    fun testABareDepsNameBoundByADestructureIsUnread() =
        assertUnreadAndNoneGathered(bound("destructure([deps], [[{:foo, \"~> 1.0\"}]])"))

    fun testABareDepsNameBoundInAMatchQuestionPatternIsItsDepsFunction() =
        assertDeclaredAndGathered(setOf("ghost"), bound("match?(deps = {:ok, _}, fetch())"))

    /** The names in a macro's arguments reach its block, not the code after it. */
    fun testABareDepsNameAMacrosArgumentBindsIsUnreadInItsBlock() =
        assertUnreadAndNoneGathered(besideGhost("def project do\n  given {:ok, deps} do\n    [deps: deps]\n  end\nend"))

    fun testABareDepsNameAMacrosArgumentBindsIsItsDepsFunctionAfterTheMacro() =
        assertDeclaredAndGathered(setOf("ghost"), bound("given deps = {:ok, _} do\n  :ok\nend"))

    fun testABareDepsNameThatProjectDoesNotBindIsItsDepsFunction() =
        assertDeclaredAndGathered(setOf("ghost"), bound("other = 1"))

    fun testADepsCallWithParenthesesIsItsDepsFunctionWhateverProjectBinds() =
        assertDeclaredAndGathered(setOf("ghost"), besideGhost("def project do\n  deps = [{:foo, \"~> 1.0\"}]\n  [deps: deps()]\nend"))

    /** A match binds only in the clause it is in: not inside an `fn`, another body, or a `with` clause. */
    fun testABareDepsNameAssignedInsideAnFnIsItsDepsFunction() =
        assertDeclaredAndGathered(setOf("ghost"), bound("fun = fn -> deps = [{:foo, \"~> 1.0\"}] end"))

    fun testABareDepsNameAssignedInACaseArmIsItsDepsFunction() =
        assertDeclaredAndGathered(setOf("ghost"), bound("case 1 do\n  1 -> deps = [{:foo, \"~> 1.0\"}]\nend"))

    fun testABareDepsNameAssignedInAKeywordBodyIsItsDepsFunction() =
        assertDeclaredAndGathered(setOf("ghost"), bound("if true, do: (deps = [{:foo, \"~> 1.0\"}])"))

    fun testABareDepsNameAssignedInAWithClauseIsItsDepsFunction() =
        assertDeclaredAndGathered(setOf("ghost"), bound("with {:ok, one} <- fetch(), deps = [one] do\n  :ok\nend"))

    /** A `with` clause's `<-` binds its pattern in the `with`'s body, as a match does. */
    fun testABareDepsNameAWithGeneratorBindsIsUnread() =
        assertUnreadAndNoneGathered(besideGhost("def project do\n  with {:ok, deps} <- fetch() do\n    [deps: deps]\n  end\nend"))

    fun testABareDepsNameAWithGeneratorBindsOnlyInsideItsWithIsItsDepsFunction() =
        assertDeclaredAndGathered(setOf("ghost"), bound("with {:ok, deps} <- fetch() do\n  :ok\nend"))

    /** A `with`'s `else` runs where one of its clauses failed to match, so none of them binds there. */
    fun testABareDepsNameInTheElseOfAWithWhoseGeneratorBindsItIsItsDepsFunction() =
        assertDeclaredAndGathered(
            setOf("ghost"),
            besideGhost("def project do\n  with {:ok, deps} <- fetch() do\n    [deps: deps()]\n  else\n    _ -> [deps: deps]\n  end\nend"),
        )

    fun testABareDepsNameInTheElseKeywordOfAWithWhoseMatchBindsItIsItsDepsFunction() =
        assertDeclaredAndGathered(
            setOf("ghost"),
            besideGhost("def project do\n  with {:ok, deps} = fetch(), do: [deps: deps()], else: (_ -> [deps: deps])\nend"),
        )

    /** An `else:` with no `do:` beside it is an option of the call, not a body, so its match binds in the clause. */
    fun testABareDepsNameAssignedInAnElseOptionWithoutDoIsUnread() =
        assertUnreadAndNoneGathered(bound("foo(else: deps = [{:foo, \"~> 1.0\"}])"))

    /** A `do:` in a list written as a value is no body, so its match binds in the clause. */
    fun testABareDepsNameAssignedInADoKeywordOfAListValueIsUnread() =
        assertUnreadAndNoneGathered(bound("_ = [do: deps = [{:foo, \"~> 1.0\"}]]"))

    /** A function is given its `do:` as a value, so its match binds in the clause. */
    fun testABareDepsNameAssignedInAFunctionsDoKeywordIsUnread() =
        assertUnread(bound("IO.inspect(do: deps = [{:foo, \"~> 1.0\"}])"))

    /** A function is given its `do` block as its `do:` value. */
    fun testABareDepsNameAssignedInAFunctionsDoBlockIsUnread() =
        assertUnread(bound("IO.inspect do\n  deps = [{:foo, \"~> 1.0\"}]\nend"))

    /** A local macro may discard the code it is given, so a match in it doesn't bind in the clause. */
    fun testABareDepsNameAssignedInALocalMacrosDoBlockIsItsDepsFunction() =
        assertDeclaredAndGathered(
            setOf("ghost"),
            "defmacrop ignore(do: _block), do: nil\n\n" + bound("ignore do\n  deps = [{:foo, \"~> 1.0\"}]\nend"),
        )

    /** A `do:` in brackets as a macro's last argument is its body, as one written bare is. */
    fun testABareDepsNameAssignedInABracketedKeywordBodyIsItsDepsFunction() =
        assertDeclared(setOf("ghost"), bound("if(true, [do: (deps = [{:foo, \"~> 1.0\"}])])"))

    /** A match in the arguments of a call that opens a body binds in the clause. */
    fun testABareDepsNameAssignedInACaseSubjectIsUnread() =
        assertUnreadAndNoneGathered(bound("case deps = [{:foo, \"~> 1.0\"}] do\n  _ -> :ok\nend"))

    /** A clause's head binds its names in its body, so a bare `deps` an `else` or `rescue` clause binds is that variable. */
    fun testABareDepsNameAnElseClauseBindsIsUnread() = assertUnreadAndNoneGathered(handlerBound("else", "deps"))

    fun testABareDepsNameARescueClauseBindsIsUnread() = assertEquals(bodyOrUnknown, declared(handlerBound("rescue", "deps")))

    fun testABareDepsNameARescueKeywordClauseBindsIsUnread() =
        assertEquals(bodyOrUnknown, declared(besideGhost("def project, do: [deps: []], rescue: ({deps, _} -> [deps: deps])")))

    /** The brackets hold the clause, not its head beside its body. */
    fun testABareDepsNameABracketedRescueClauseBindsIsUnread() =
        assertEquals(bodyOrUnknown, declared(besideGhost("def project, [do: [deps: []], rescue: ({deps, _} -> [deps: deps])]")))

    fun testABareDepsNameAnElseClauseDoesNotBindIsItsDepsFunction() = assertDeclared(setOf("ghost"), handlerBound("else", "other"))

    /** `{:app, :a}` is a pair `Keyword.get/2` reads, so the list's `deps:` is read beside it. */
    fun testAProjectListWithATupleBeforeItsKeywordsHasItsDeps() =
        assertDeclared(emptySet(), "def project, do: [{:app, :a}, deps: deps()]\n\ndefp deps, do: []")

    fun testAProjectListWithATupleBeforeItsKeywordsHasNoDepsWhereItNamesNone() =
        assertDeclared(emptySet(), "def project, do: [{:app, :a}, version: \"0.1.0\"]")

    fun testDepsWrittenAsATupleAreRead() =
        assertDeclared(setOf("foo"), "def project, do: [{:deps, deps()}]\n\ndefp deps, do: [{:foo, \"~> 1.0\"}]")

    fun testAProjectListOfKeywordsAloneHasNoDepsWhereItNamesNone() =
        assertDeclared(emptySet(), "def project, do: [app: :a, version: \"0.1.0\"]")

    /**
     * A function with a `rescue`, `catch` or `else` block may return each list its clauses return, so a `deps` function
     * declares every one of them. Its body's is `[]` here.
     */
    fun testADepsFunctionWithARescueBlockDeclaresItsList() = assertDeclared(setOf("foo"), depsBlock("rescue"))

    fun testADepsFunctionWithACatchBlockDeclaresItsList() = assertDeclared(setOf("foo"), depsBlock("catch"))

    fun testADepsFunctionWithAnElseBlockDeclaresItsList() = assertDeclared(setOf("foo"), depsBlock("else"))

    fun testADepsFunctionWithARescueKeywordDeclaresItsList() = assertDeclared(setOf("foo"), depsKeyword("rescue"))

    fun testADepsFunctionWithACatchKeywordDeclaresItsList() = assertDeclared(setOf("foo"), depsKeyword("catch"))

    fun testADepsFunctionWithAnElseKeywordDeclaresItsList() = assertDeclared(setOf("foo"), depsKeyword("else"))

    fun testADepsFunctionWithARescueBlockDeclaresBothLists() =
        assertClauses(setOf("a", "b"), "deps()", "defp deps do\n  [{:a, \"~> 1.0\"}]\nrescue\n  _ -> [{:b, \"~> 1.0\"}]\nend")

    fun testADepsFunctionWithACatchThatReturnsNoListIsUnreadAndGathersItsBody() {
        val body = projectWith("deps()", "defp deps do\n  [{:a, \"~> 1.0\"}]\ncatch\n  _ -> foo()\nend")

        assertUnread(body)
        assertEquals(setOf("a"), gatheredApps(body))
    }

    fun testAProjectFunctionWithARescueBlockHasTwoDepsReadings() = assertEquals(bodyOrFoo, declared(projectBlock("rescue")))

    fun testAProjectFunctionWithACatchBlockHasTwoDepsReadings() = assertEquals(bodyOrFoo, declared(projectBlock("catch")))

    fun testAProjectFunctionWithAnElseBlockHasOnlyTheElsesDeps() = assertDeclared(setOf("foo"), projectBlock("else"))

    fun testAProjectFunctionWithARescueKeywordHasTwoDepsReadings() = assertEquals(bodyOrFoo, declared(projectKeyword("rescue")))

    fun testAProjectFunctionWithACatchKeywordHasTwoDepsReadings() = assertEquals(bodyOrFoo, declared(projectKeyword("catch")))

    fun testAProjectFunctionWithAnElseKeywordHasOnlyTheElsesDeps() = assertDeclared(setOf("foo"), projectKeyword("else"))

    fun testTheWatcherGathersTheDepsOfEachListAProjectFunctionMayReturn() {
        val body = "def project do\n  [deps: deps()]\nrescue\n  _ -> [deps: other()]\nend\n\n" +
            "defp deps, do: [{:a, \"~> 1.0\"}]\n\ndefp other, do: [{:b, \"~> 1.0\"}]"

        assertEquals(setOf("a", "b"), gatheredApps(body))
        assertEquals(
            ProjectKeywords.Reading.Ambiguous(listOf(ProjectKeywords.Reading.Written(setOf("a")), ProjectKeywords.Reading.Written(setOf("b")))),
            declared(body),
        )
    }

    /** Elixir reads `(:a)` as `:a`. */
    fun testAParenthesizedNameIsDeclaredAndGathered() = assertClauses(setOf("a"), "deps()", "defp deps, do: [{(:a), \"~> 1.0\"}]")

    // `deps: deps(env)` calls the first clause whose head matches the argument.

    fun testALiteralArgumentTakesTheClauseThatMatchesIt() = assertClauses(setOf("p"), "deps(:prod)", "defp deps(:prod), do: [{:p, \"~> 1.0\"}]\n\ndefp deps(_), do: [{:o, \"~> 1.0\"}]")

    fun testALiteralArgumentTakesTheCatchAllClauseAfterOneOfAnotherValue() =
        assertClauses(setOf("o"), "deps(:dev)", "defp deps(:prod), do: [{:p, \"~> 1.0\"}]\n\ndefp deps(_), do: [{:o, \"~> 1.0\"}]")

    fun testAGuardedClauseIsTakenAndTheSearchGoesOn() =
        assertClauses(
            setOf("g", "o"),
            "deps(:prod)",
            "defp deps(env) when env == :prod, do: [{:g, \"~> 1.0\"}]\n\ndefp deps(_), do: [{:o, \"~> 1.0\"}]",
        )

    fun testAVariableClauseEndsTheSearch() =
        assertClauses(setOf("v"), "deps(:prod)", "defp deps(env), do: [{:v, \"~> 1.0\"}]\n\ndefp deps(:prod), do: [{:p, \"~> 1.0\"}]")

    /** An atom is no tuple, so the clause for `{:a, _}` never runs for `:prod`. */
    fun testAClauseWhosePatternCantBeTheArgumentIsSkipped() =
        assertClauses(
            setOf("p"),
            "deps(:prod)",
            "defp deps({:a, _}), do: [{:t, \"~> 1.0\"}]\n\ndefp deps(:prod), do: [{:p, \"~> 1.0\"}]\n\ndefp deps(_), do: [{:o, \"~> 1.0\"}]",
        )

    /** No atom is a struct. */
    fun testAStructClauseIsSkippedForAnAtom() =
        assertClauses(
            setOf("p"),
            "deps(:prod)",
            "defp deps(%Env{}), do: [{:t, \"~> 1.0\"}]\n\ndefp deps(:prod), do: [{:p, \"~> 1.0\"}]\n\ndefp deps(_), do: [{:o, \"~> 1.0\"}]",
        )

    fun testAClauseWhosePatternIsOfAnotherTypeIsSkippedForAString() = assertOnlyTheCatchAllTakes("\"prod\"", "{:a, _}", "[]", "%Env{}", "?p")

    fun testAClauseWhosePatternIsOfAnotherTypeIsSkippedForAnInteger() = assertOnlyTheCatchAllTakes("1", "{:a, _}", "[]", "%{}", "\"1#{x}\"")

    /** An attribute's value isn't read here. */
    fun testAClauseThatCantBeReadIsTakenAndTheSearchGoesOn() =
        assertClauses(
            setOf("t", "p"),
            "deps(:prod)",
            "defp deps(@env), do: [{:t, \"~> 1.0\"}]\n\ndefp deps(:prod), do: [{:p, \"~> 1.0\"}]\n\ndefp deps(_), do: [{:o, \"~> 1.0\"}]",
        )

    fun testALiteralMatchedToAVariableTakesItsValue() =
        assertClauses(setOf("d"), "deps(:dev)", "defp deps(:dev = _env), do: [{:d, \"~> 1.0\"}]\n\ndefp deps(_), do: [{:o, \"~> 1.0\"}]")

    fun testALiteralMatchedToAVariableIsSkippedForAnotherValue() =
        assertClauses(setOf("o"), "deps(:test)", "defp deps(:dev = _env), do: [{:d, \"~> 1.0\"}]\n\ndefp deps(_), do: [{:o, \"~> 1.0\"}]")

    /** Elixir runs the second, as `x` can't be both `:dev` and `:test`. */
    fun testAVariableWrittenTwiceInAHeadIsNotSureToTakeTwoValues() =
        assertClauses(
            setOf("x", "o"),
            "deps(:dev, :test)",
            "defp deps(x = _y, x), do: [{:x, \"~> 1.0\"}]\n\ndefp deps(_, _), do: [{:o, \"~> 1.0\"}]",
        )

    /** A head with no body, as default arguments need beside several clauses, runs no clause of its own. */
    fun testAHeadWithNoBodyIsNoClauseTheCallRuns() =
        assertClauses(
            setOf("p"),
            "deps(:prod)",
            "defp deps(env \\\\ :prod)\n\ndefp deps(:prod), do: [{:p, \"~> 1.0\"}]\n\ndefp deps(_), do: [{:o, \"~> 1.0\"}]",
        )

    /** Each branch's head declares the defaults, and the argument is the clause's first parameter under both. */
    fun testAClauseUnderHeadsWithDefaultsInTwoBranchesIsSkippedForAnotherValue() =
        assertClauses(
            setOf("t"),
            "deps(:test)",
            "if A.b() do\n  defp deps(env, extra \\\\ [:a])\nelse\n  defp deps(env, extra \\\\ [:b])\nend\n\n" +
                "defp deps(:dev, _extra), do: [{:d, \"~> 1.0\"}]\n\ndefp deps(:test, _extra), do: [{:t, \"~> 1.0\"}]",
        )

    /** How many parameters the splice brings isn't known. */
    fun testAClauseWithASpliceIsTakenAndTheSearchGoesOn() =
        assertClauses(
            setOf("t", "o"),
            "deps(:test)",
            "defp deps(:test, unquote_splicing(rest)), do: [{:t, \"~> 1.0\"}]\n\ndefp deps(_), do: [{:o, \"~> 1.0\"}]",
        )

    /** A call with an `unquote_splicing` passes as many arguments as its list has elements. */
    fun testAListSplicedIntoACallChoosesTheClausesOfItsLength() {
        val one = "defp deps(_), do: [{:one, \"~> 1.0\"}]"
        val two = "defp deps(_, _), do: [{:two, \"~> 1.0\"}]"

        assertClauses(setOf("two"), "deps(unquote_splicing([1, 2]))", "$one\n\n$two")
        assertHelper(
            setOf("two"),
            "defp a_dep(_), do: {:one, \"~> 1.0\"}\n\ndefp a_dep(_, _), do: {:two, \"~> 1.0\"}",
            call = "a_dep(unquote_splicing([1, 2]))",
        )
    }

    fun testAnArgumentBeforeASpliceChoosesItsClause() =
        assertClauses(
            setOf("t"),
            "deps(:test, unquote_splicing([1, 2]))",
            "defp deps(_, _), do: [{:o, \"~> 1.0\"}]\n\ndefp deps(:dev, _, _), do: [{:d, \"~> 1.0\"}]\n\n" +
                "defp deps(:test, _, _), do: [{:t, \"~> 1.0\"}]",
        )

    /** The splice moves it. */
    fun testAnArgumentAfterASpliceTakesEveryClause() =
        assertClauses(
            setOf("d", "t"),
            "deps(unquote_splicing([]), :test)",
            "defp deps(:dev), do: [{:d, \"~> 1.0\"}]\n\ndefp deps(:test), do: [{:t, \"~> 1.0\"}]",
        )

    /** The list's length isn't known, so neither is the function called. */
    fun testASpliceOfAListNotWrittenOutLeavesTheDepsUnread() {
        assertUnreadAndNoneGathered(projectWith("deps(unquote_splicing(rest))", "defp deps(_), do: [{:one, \"~> 1.0\"}]"))
        assertUnreadAndNoneGathered(depsOf("[a_dep(unquote_splicing(rest))]", "defp a_dep(_), do: {:one, \"~> 1.0\"}"))
    }

    /** Mix compiles only one of the two, and which isn't known. */
    fun testAClauseInAnIfIsTakenAndTheSearchGoesOn() =
        assertClauses(
            setOf("a", "b"),
            "deps()",
            "if A.b() do\n  defp deps, do: [{:a, \"~> 1.0\"}]\nelse\n  defp deps, do: [{:b, \"~> 1.0\"}]\nend",
        )

    /** No clause matches, so Mix raises, and the index can't read the dependencies. */
    fun testALiteralArgumentNoClauseMatchesTakesNone() =
        assertUnreadAndNoneGathered(projectWith("deps(:test)", "defp deps(:prod), do: [{:p, \"~> 1.0\"}]"))

    fun testAnArgumentThatIsNotALiteralTakesEveryClause() =
        assertClauses(setOf("p", "o"), "deps(Mix.env())", "defp deps(:prod), do: [{:p, \"~> 1.0\"}]\n\ndefp deps(_), do: [{:o, \"~> 1.0\"}]")

    fun testAStringArgumentTakesTheClauseThatMatchesIt() =
        assertClauses(setOf("p"), "deps(\"prod\")", "defp deps(\"prod\"), do: [{:p, \"~> 1.0\"}]\n\ndefp deps(_), do: [{:o, \"~> 1.0\"}]")

    fun testAStringArgumentSkipsAnAtomClause() =
        assertClauses(setOf("o"), "deps(\"prod\")", "defp deps(:prod), do: [{:p, \"~> 1.0\"}]\n\ndefp deps(_), do: [{:o, \"~> 1.0\"}]")

    /** `0x1` is `1`. */
    fun testAnIntegerArgumentIsComparedByValue() =
        assertClauses(setOf("one"), "deps(0x1)", "defp deps(1), do: [{:one, \"~> 1.0\"}]\n\ndefp deps(_), do: [{:o, \"~> 1.0\"}]")

    fun testACharlistArgumentTakesEveryClause() =
        assertClauses(setOf("p", "o"), "deps('prod')", "defp deps(:prod), do: [{:p, \"~> 1.0\"}]\n\ndefp deps(_), do: [{:o, \"~> 1.0\"}]")

    /** `__env__` names no special form, so it is a variable, and its clause ends the search. */
    fun testAnUnderscoredVariableClauseEndsTheSearch() =
        assertClauses(setOf("a"), "deps(:prod)", "defp deps(__env__), do: [{:a, \"~> 1.0\"}]\n\ndefp deps(:prod), do: [{:b, \"~> 1.0\"}]")

    /** `for` with nothing given to it is a variable, though `for x <- xs` is a special form. */
    fun testAVariableClauseNamedAsAFormWithArgumentsEndsTheSearch() =
        assertClauses(setOf("a"), "deps(:prod)", "defp deps(for), do: [{:a, \"~> 1.0\"}]\n\ndefp deps(:prod), do: [{:b, \"~> 1.0\"}]")

    /** `Other.deps()` is another module's function, so this module's `deps/0` is not what it returns. */
    fun testARemoteDepsCallReadsNoLocalDefinition() =
        assertUnreadAndNoneGathered(projectWith("Other.deps()", "defp deps, do: [{:a, \"~> 1.0\"}]"))

    /** `__MODULE__` is replaced by the module's name, so it is no variable, and its value isn't read here. */
    fun testAModulePatternIsTakenAndTheSearchGoesOn() =
        assertClauses(setOf("m", "p"), "deps(:prod)", "defp deps(__MODULE__), do: [{:m, \"~> 1.0\"}]\n\ndefp deps(:prod), do: [{:p, \"~> 1.0\"}]")

    /** An `after` block runs for its effect and leaves the function's value alone. */
    fun testAFunctionWithAnAfterBlockKeepsItsBodysList() {
        assertDeclared(setOf("foo"), projectWith("deps()", "defp deps do\n  [{:foo, \"~> 1.0\"}]\nafter\n  :ok\nend"))
    }

    fun testADepsDefinerThatReturnsNoListIsUnread() {
        assertUnread(projectWith("deps()", "defp deps, do: fetch()"))
    }

    // A deps-list element written as a local call is each tuple the clauses it reaches may return.

    /** ecto_sql 3.14.0's `deps/0` and its four helpers, verbatim. */
    fun testEctoSqlsHelpersDeclareAndGatherEachBranchsName() {
        val declared = declared(ECTO_SQL_DEPS)

        assertInstanceOf(declared, ProjectKeywords.Reading.Written::class.java)
        assertContainsElements((declared as ProjectKeywords.Reading.Written).value, "ecto", "postgrex", "myxql", "tds")
        assertContainsElements(gatheredApps(ECTO_SQL_DEPS), "ecto", "postgrex", "myxql", "tds")
    }

    fun testAHelperOfAKeywordIfDeclaresItsName() =
        assertHelper(setOf("a"), "defp a_dep, do: if(x(), do: {:a, path: \"p\"}, else: {:a, \"~> 1.0\"})")

    fun testAHelperGivesOnlyItsLastExpression() =
        assertHelper(setOf("a"), "defp a_dep do\n  {:x, \"~> 1.0\"}\n  {:a, \"~> 1.0\"}\nend")

    fun testAHelperWithARescueDeclaresBothNames() = assertHelper(setOf("a", "b"), "defp a_dep do\n  {:a, \"~> 1.0\"}\nrescue\n  _ -> {:b, \"~> 1.0\"}\nend")

    fun testAHelperCalledWithALiteralGivesTheClauseThatMatches() =
        assertDeclaredAndGathered(
            setOf("a"),
            depsOf("[a_dep(:prod)]", "defp a_dep(:prod) do\n  {:a, \"~> 1.0\"}\nend\n\ndefp a_dep(_) do\n  {:b, \"~> 1.0\"}\nend"),
        )

    /** A parameter with a default matches as its pattern does, so a variable there ends the search. */
    fun testAHelperCalledWithALiteralStopsAtAClauseWhoseDefaultedParameterIsAVariable() =
        assertDeclaredAndGathered(
            setOf("a"),
            depsOf(
                "[a_dep(:dev)]",
                "defp a_dep(env \\\\ :prod) do\n  {:a, \"~> 1.0\"}\nend\n\ndefp a_dep(:dev) do\n  {:b, \"~> 1.0\"}\nend",
            ),
        )

    fun testAHelperOfAKernelQualifiedIfDeclaresBothNames() =
        assertHelper(setOf("a", "b"), "defp a_dep do\n  Kernel.if x() do\n    {:a, \"~> 1.0\"}\n  else\n    {:b, \"~> 1.0\"}\n  end\nend")

    fun testAHelperReturningAParenthesizedTupleIsRead() = assertHelper(setOf("a"), "defp a_dep do\n  ({:a, \"~> 1.0\"})\nend")

    fun testAHelperWrittenWithADoKeywordIsRead() = assertHelper(setOf("a"), "defp a_dep, do: {:a, \"~> 1.0\"}")

    fun testAHelperCalledWithALiteralNoClauseMatchesIsUnread() =
        assertUnreadAndNoneGathered(depsOf("[a_dep(:test)]", "defp a_dep(:prod) do\n  {:a, \"~> 1.0\"}\nend"))

    /** A helper's value that is itself a call is not followed. */
    fun testAHelperReturningACallGivesNoDependency() =
        assertUnreadAndNoneGathered(depsOf("[a_dep()]", "defp a_dep, do: other()\n\ndefp other, do: {:a, \"~> 1.0\"}"))

    /** An `if` with no `else` gives `nil` where it doesn't run its block, which is no dependency. */
    fun testAHelperOfAnIfWithoutElseGathersItsTupleAndIsUnread() {
        val body = depsOf("[a_dep()]", "defp a_dep do\n  if x() do\n    {:a, \"~> 1.0\"}\n  end\nend")

        assertUnread(body)
        assertEquals(setOf("a"), gatheredApps(body))
    }

    /** A bare name its definer binds first is that variable, not a call of the helper. */
    fun testABareElementNameItsDefinerBindsIsUnread() =
        assertUnreadAndNoneGathered(
            projectWith("deps()", "defp deps do\n  a_dep = {:b, \"~> 1.0\"}\n  [a_dep]\nend\n\ndefp a_dep, do: {:a, \"~> 1.0\"}"),
        )

    fun testABareElementNameAClauseHeadBindsIsUnread() =
        assertUnreadAndNoneGathered(
            projectWith("deps()", "defp deps do\n  case x() do\n    a_dep -> [a_dep]\n  end\nend\n\ndefp a_dep, do: {:a, \"~> 1.0\"}"),
        )

    fun testABareElementNameItsDefinersParameterBindsIsUnread() =
        assertUnreadAndNoneGathered(projectWith("deps(:prod)", "defp deps(a_dep) do\n  [a_dep]\nend\n\ndefp a_dep, do: {:a, \"~> 1.0\"}"))

    /** Elixir expands a list's elements from the variables before the list, so one element's match binds none after it. */
    fun testABareElementNameAnEarlierElementBindsIsItsHelper() =
        assertDeclaredAndGathered(setOf("a", "b"), depsOf("[{:b, a_dep = \"~> 1.0\"}, a_dep]", "defp a_dep, do: {:a, \"~> 1.0\"}"))

    /** A keyword list is a list, so one value's match binds nothing in the next. */
    fun testABareDepsNameAnEarlierKeywordValueBindsIsItsDepsFunction() =
        assertDeclaredAndGathered(setOf("ghost"), besideGhost("def project do\n  [app: (deps = :x), deps: deps]\nend"))

    /** A `case`'s subject is expanded before its clauses, so its match binds in them. */
    fun testABareDepsNameACaseSubjectBindsIsUnreadInItsClauses() =
        assertUnreadAndNoneGathered(besideGhost("def project do\n  case deps = fetch() do\n    _ -> [deps: deps]\n  end\nend"))

    fun testABareDepsNameAKeywordIfConditionBindsIsUnreadInItsDo() =
        assertUnreadAndNoneGathered(besideGhost("def project do\n  if deps = fetch(), do: [deps: deps]\nend"))

    /** An earlier `with` clause's binding is seen by the later ones. */
    fun testABareDepsNameAnEarlierWithClauseBindsIsUnreadInALaterOne() =
        assertUnreadAndNoneGathered(besideGhost("def project do\n  with {:ok, deps} <- fetch(), list = [deps: deps] do\n    list\n  end\nend"))

    /** A `cond` clause's head is a condition, not a pattern, so it binds no name. */
    fun testABareElementNameACondConditionNamesIsItsHelper() =
        assertClauses(setOf("a"), "deps()", "defp deps do\n  cond do\n    a_dep -> [a_dep]\n  end\nend\n\ndefp a_dep, do: {:a, \"~> 1.0\"}")

    /** A parameter's default value is an expression, not a pattern, so it binds no name. */
    fun testABareElementNameAParametersDefaultValueNamesIsItsHelper() =
        assertClauses(setOf("a"), "deps()", "defp deps(opts \\\\ a_dep), do: [a_dep]\n\ndefp a_dep, do: {:a, \"~> 1.0\"}")

    /** Elixir expands a parameter's default value apart from the body, so a match in it binds no name there. */
    fun testABareElementNameAMatchInAParametersDefaultValueBindsIsItsHelper() =
        assertClauses(setOf("a"), "deps(:prod)", "defp deps(opts \\\\ (a_dep = :unused)), do: [a_dep]\n\ndefp a_dep, do: {:a, \"~> 1.0\"}")

    /** A parameter written as a match is a pattern, so a name on either side of it is bound in the body. */
    fun testABareElementNameAParametersMatchBindsIsUnread() =
        assertUnreadAndNoneGathered(projectWith("deps([:prod])", "defp deps([_] = a_dep) do\n  [a_dep]\nend\n\ndefp a_dep, do: {:a, \"~> 1.0\"}"))

    /** A remote call names another module's function, so its definition isn't read, even where this file defines it. */
    fun testARemoteElementCallGivesNoDependency() {
        val text = inModule("\n" + projectWith("deps()", "defp deps, do: [Helpers.a_dep()]")) +
            "\ndefmodule Helpers do\n  def a_dep do\n    {:a, \"~> 1.0\"}\n  end\nend\n"

        assertEquals(ProjectKeywords.Reading.Unknown, declaredIn(text))
        assertEmpty(gathered(text).apps)
    }

    fun testEachBranchOfAProjectIsADepsReading() =
        assertEquals(
            ProjectKeywords.Reading.Ambiguous(
                listOf(ProjectKeywords.Reading.Written(setOf("a")), ProjectKeywords.Reading.Written(emptySet())),
            ),
            declared(
                "def project do\n  if x() do\n    [deps: deps()]\n  else\n    [deps: none()]\n  end\nend\n\n" +
                    "defp deps, do: [{:a, \"~> 1.0\"}]\n\ndefp none, do: []",
            ),
        )

    fun testEachBranchOfADepsDefinerDeclaresItsNames() =
        assertClauses(
            setOf("a", "b"),
            "deps()",
            "defp deps do\n  if x() do\n    [{:a, \"~> 1.0\"}]\n  else\n    [{:b, \"~> 1.0\"}]\n  end\nend",
        )

    /** benchee 1.5.0's `deps/0`, verbatim: one branch conses onto a list, the other returns a variable. */
    fun testBencheesDepsAreUnread() =
        assertUnread(
            """
            def project, do: [deps: deps()]

            defp deps do
              deps = [
                {:deep_merge, "~> 1.0"},
                {:statistex, "~> 1.1"},
                {:ex_guard, "~> 1.3", only: :dev},
                {:credo, "~> 1.7.13", only: :dev, runtime: false},
                {:ex_doc, ">= 0.0.0", only: :dev, runtime: false},
                {:excoveralls, "~> 0.13", only: :test},
                {:dialyxir, "~> 1.0", only: :dev, runtime: false},
                {:doctest_formatter, "~> 0.2", only: :dev, runtime: false}
              ]

              # table relies on __STACKTRACE__ which was introduced in 1.7, we still support ~>1.6 though
              # as it's optional, this does not affect the function of Benchee
              if Version.compare(System.version(), "1.7.0") == :gt do
                [{:table, "~> 0.1.0", optional: true} | deps]
              else
                deps
              end
            end
            """
        )

    // A match binds a bare name only for code in each clause and scope that holds the match.

    /** Elixir expands each `rescue` clause from the variables before the `try`, so a sibling clause's match binds nothing. */
    fun testAMatchInOneRescueClauseDoesNotBindTheNextClausesName() =
        assertEquals(
            setOf("a"),
            gatheredApps(
                scoped(
                    "def project do\n  [app: :a]\nrescue\n  ArgumentError ->\n    deps = []\n    [app: :a, deps: deps]\n\n" +
                        "  _ ->\n    [app: :a, deps: deps]\nend",
                ),
            ),
        )

    /** Elixir expands a `rescue` clause from the variables before the body, so the body's match binds nothing in it. */
    fun testAMatchInTheBodyDoesNotBindARescueClausesName() =
        assertEquals(
            setOf("a"),
            gatheredApps(scoped("def project do\n  deps = []\n  raise \"x\"\n  [app: :a, deps: deps]\nrescue\n  _ -> [app: :a, deps: deps]\nend")),
        )

    fun testAMatchInARescueClauseBindsItsOwnName() =
        assertEmpty(gatheredApps(scoped("def project do\n  [app: :a]\nrescue\n  _ ->\n    deps = []\n    [app: :a, deps: deps]\nend")))

    fun testAMatchInAnIfBranchBindsItsOwnName() =
        assertEmpty(
            gatheredApps(scoped("def project do\n  if x() do\n    deps = []\n    [app: :a, deps: deps]\n  else\n    [app: :a]\n  end\nend")),
        )

    /** A capture is an `fn`, so a match inside it binds only there. */
    fun testAMatchInsideACaptureDoesNotBindAfterIt() =
        assertEquals(setOf("a"), gatheredApps(scoped("def project do\n  _ = &{&1, deps = []}\n  [app: :my_app, deps: deps]\nend")))

    private val bodyOrUnknown =
        ProjectKeywords.Reading.Ambiguous(listOf(ProjectKeywords.Reading.Written(emptySet<String>()), ProjectKeywords.Reading.Unknown))

    private val bodyOrFoo =
        ProjectKeywords.Reading.Ambiguous(listOf(ProjectKeywords.Reading.Written(emptySet()), ProjectKeywords.Reading.Written(setOf("foo"))))

    /** Mix reaches a `path:` dep at its path and an `in_umbrella:` one beside the project; a Hex or Git dep is fetched. */
    fun testUnfetchedDepsArePathAndInUmbrellaFolders() = assertUnfetched(
        listOf("deps_src/a", "../b"),
        "defp deps, do: [{:a, path: \"deps_src/a\"}, {:b, in_umbrella: true}, {:c, \"~> 1.0\"}, {:d, git: \"https://example.com/d.git\"}]",
    )

    /** Read as Mix reads a dependency's own `mix.exs`, from its folder, its `in_umbrella:` dep is the folder beside it. */
    fun testADepsOwnInUmbrellaDepIsBesideIt() = assertUnfetched(listOf("../x"), "defp deps, do: [{:x, in_umbrella: true, only: :test}]")

    fun testAnUnreadablePathIsUnknown() = assertUnfetchedUnknown("defp deps, do: [{:a, path: helper()}]")

    /** Mix takes a Git dep before a path one, so where `git:` can't be read, which it is isn't known. */
    fun testAnUnreadableGitBesideAPathIsUnknown() = assertUnfetchedUnknown("defp deps, do: [{:a, git: url(), path: \"deps_src/dep\"}]")

    /** Mix expands `~` to the home folder, which a project's source doesn't say. */
    fun testAPathFromHomeIsUnknown() = assertUnfetchedUnknown("defp deps, do: [{:a, path: \"~/dep\"}]")

    fun testAnUnreadableInUmbrellaIsUnknown() = assertUnfetchedUnknown("defp deps, do: [{:a, in_umbrella: flag()}]")

    fun testUnfetchedDepsBesideAListThatCantBeReadAreUnknown() {
        assertUnfetchedUnknown("defp deps, do: [{:a, path: \"a\"} | Other.deps()]")
        assertUnfetchedUnknown("defp deps, do: [{:a, path: \"a\"}] ++ Other.deps()")
        assertUnfetchedUnknown("defp deps, do: Other.deps() ++ [{:a, path: \"a\"}]")
    }

    /** Mix takes `{app, opts}` for any list, so options that can't be read may place the dep anywhere. */
    fun testOptionsThatCantBeReadAreUnknown() = assertUnfetchedUnknown("defp deps, do: [{:a, a_opts()}]\n\ndefp a_opts, do: [path: \"x\"]")

    fun testOptionsAfterARequirementThatCantBeReadAreUnknown() = assertUnfetchedUnknown("defp deps, do: [{:a, \"~> 1.0\", a_opts()}]")

    /** A string is a requirement, whatever it interpolates. */
    fun testAnInterpolatedRequirementIsNoOptions() =
        assertUnfetched(listOf("b"), "defp deps, do: [{:a, \"~> #{@version}\"}, {:b, path: \"b\"}]")

    fun testUnfetchedDepsAreUnknownWhereDeclaredIs() {
        assertEquals(ProjectKeywords.Reading.Unknown, unfetchedIn(inModule("\ndef project, do: [deps: Deps.all()]")))
    }

    fun testDepsBelowAHeadWithDefaultsAreTheClausesTheDefaultReaches() {
        assertClauses(
            setOf("foo"),
            "deps()",
            "defp deps(env \\\\ :prod)\ndefp deps(:prod), do: [{:foo, \"~> 1.0\"}]\ndefp deps(_), do: [{:bar, \"~> 1.0\"}]"
        )
        assertClauses(setOf("foo"), "deps()", "defp deps(env \\\\ :prod)\ndefp deps(_env), do: [{:foo, \"~> 1.0\"}]")
    }

    fun testDepsAreNotThoseOfAClauseTheDefaultDoesNotReach() =
        assertClauses(
            setOf("foo"),
            "deps()",
            "defp deps(:test), do: [{:bar, \"~> 1.0\"}]\ndefp deps(env \\\\ :prod), do: [{:foo, \"~> 1.0\"}]"
        )

    fun testADefaultOfProjectChoosesTheClauseOfDeps() =
        assertDeclaredAndGathered(
            setOf("foo"),
            "def project(env \\\\ :prod), do: [deps: deps(env)]\n\n" +
                "defp deps(:prod), do: [{:foo, \"~> 1.0\"}]\ndefp deps(_), do: [{:bar, \"~> 1.0\"}]"
        )

    private fun assertUnfetched(expected: List<String>, deps: String) =
        assertEquals(ProjectKeywords.Reading.Written(expected), unfetchedIn(inModule("\n" + projectWith("deps()", deps))))

    private fun assertUnfetchedUnknown(deps: String) =
        assertEquals(ProjectKeywords.Reading.Unknown, unfetchedIn(inModule("\n" + projectWith("deps()", deps))))

    private fun unfetchedIn(text: String): ProjectKeywords.Reading<List<String>> {
        val mixExs = myFixture.configureByText("mix.exs", text) as ElixirFile

        return ReadAction.computeBlocking<ProjectKeywords.Reading<List<String>>, Throwable> { DepGatherer.unfetched(mixExs) }
    }

    /** That `deps([argument])` runs `deps(_)`, below a clause for each of [patterns]. */
    private fun assertOnlyTheCatchAllTakes(argument: String, vararg patterns: String) =
        assertClauses(
            setOf("o"),
            "deps($argument)",
            patterns.withIndex().joinToString("") { (index, pattern) -> "defp deps($pattern), do: [{:p$index, \"~> 1.0\"}]\n\n" } +
                "defp deps(_), do: [{:o, \"~> 1.0\"}]",
        )

    /** That `deps: [call]` with the `deps` [clauses] declares and gathers [expected]. */
    private fun assertClauses(expected: Set<String>, call: String, clauses: String) =
        assertDeclaredAndGathered(expected, projectWith(call, clauses))

    /** A `project/0` whose `deps:` is the bare name its clause [binding]s first, beside a `deps/0` of another list. */
    private fun bound(binding: String) = besideGhost("def project do\n${binding.prependIndent("  ")}\n  [deps: deps]\nend")

    /** A `project/0` whose [handler] clause binds [pattern] and gives the bare `deps`, beside a `deps/0` of another list. */
    private fun handlerBound(handler: String, pattern: String) =
        besideGhost("def project do\n  [deps: []]\n$handler\n  $pattern -> [deps: deps]\nend")

    private fun depsBlock(handler: String) =
        projectWith("deps()", "defp deps do\n  []\n$handler\n  _ -> [{:foo, \"~> 1.0\"}]\nend")

    private fun depsKeyword(handler: String) = projectWith("deps()", "defp deps, do: [], $handler: (_ -> [{:foo, \"~> 1.0\"}])")

    private fun projectBlock(handler: String) =
        "def project do\n  [app: :a, deps: deps()]\n$handler\n  _ -> [app: :b, deps: [{:foo, \"~> 1.0\"}]]\nend\n\ndefp deps, do: []"

    private fun projectKeyword(handler: String) =
        "def project, do: [app: :a, deps: deps()], $handler: (_ -> [app: :b, deps: [{:foo, \"~> 1.0\"}]])\n\ndefp deps, do: []"

    /** A `project/0` whose `deps:` is [deps], beside [definitions]. */
    private fun projectWith(deps: String, definitions: String) = "def project, do: [deps: $deps]\n\n$definitions"

    /** A `project/0` that reads a `deps/0` returning [elements], beside [helpers]. */
    private fun depsOf(elements: String, helpers: String) = projectWith("deps()", "defp deps, do: $elements\n\n$helpers")

    /** That a `deps/0` whose one element is [call], beside [helper], declares and gathers [expected]. */
    private fun assertHelper(expected: Set<String>, helper: String, call: String = "a_dep()") =
        assertDeclaredAndGathered(expected, depsOf("[$call]", helper))

    /** [project] beside a `deps/0` of the dependency [app]. */
    private fun scoped(project: String, app: String = "a") = "$project\n\ndefp deps, do: [{:$app, \"~> 1.0\"}]"

    /** [project] beside a `deps/0` of the dependency `ghost`, which a bare `deps` [project] binds would hide. */
    private fun besideGhost(project: String) = scoped(project, "ghost")

    private fun inModule(body: String) = "defmodule Sample.MixProject do\n  use Mix.Project\n${body.prependIndent("  ")}\nend\n"

    /** The apps the watcher gathers from a `project/0` and `deps/0` of [body]. */
    private fun gatheredApps(body: String): Set<String> = gathered(inModule(body)).apps

    /** The apps of the deps [this] gathered. */
    private val DepGatherer.apps: Set<String> get() = depSet.map { it.application }.toSet()

    /** The `deps_path:` a `mix.exs` of [text] writes. */
    private fun depsPath(text: String): String? {
        myFixture.configureByText("mix.exs", text)
        return depsPathOfTheFile()
    }

    /** The `deps_path:` the fixture's `mix.exs` writes. */
    private fun depsPathOfTheFile(): String? = ReadAction.computeBlocking<String?, Throwable> {
        (ProjectKeywords.depsPath(myFixture.file as ElixirFile) as? ProjectKeywords.Reading.Written)?.value
    }

    /** A [DepGatherer] that visited a `mix.exs` of [text]. */
    private fun gathered(text: String): DepGatherer {
        val psiFile = myFixture.configureByText("mix.exs", text)

        return DepGatherer().also { gatherer -> ReadAction.run<Throwable> { psiFile.accept(gatherer) } }
    }

    private fun assertDeclared(expected: Set<String>, body: String) =
        assertEquals(ProjectKeywords.Reading.Written(expected), declared(body))

    /** That [body] declares [expected] and the watcher gathers it. */
    private fun assertDeclaredAndGathered(expected: Set<String>, body: String) {
        assertDeclared(expected, body)
        assertEquals(expected, gatheredApps(body))
    }

    private fun assertUnread(body: String) = assertEquals(ProjectKeywords.Reading.Unknown, declared(body))

    /** That [body] is [assertUnread] and the watcher gathers [expected] from it. */
    private fun assertUnreadAndGathered(expected: Set<String>, body: String) {
        assertUnread(body)
        assertEquals(expected, gatheredApps(body))
    }

    /** That [body] is [assertUnread] and the watcher gathers nothing from it. */
    private fun assertUnreadAndNoneGathered(body: String) {
        assertUnread(body)
        assertEmpty(gatheredApps(body))
    }

    private fun declared(body: String): ProjectKeywords.Reading<Set<String>> =
        declaredIn(inModule("\n" + body.trimIndent()))

    private fun declaredIn(text: String): ProjectKeywords.Reading<Set<String>> {
        val mixExs = myFixture.configureByText("mix.exs", text) as ElixirFile

        return ReadAction.compute<ProjectKeywords.Reading<Set<String>>, Throwable> { DepGatherer.declared(mixExs) }
    }
}

/** ecto_sql 3.14.0's `deps/0` and the helpers it calls (`mix.exs:57-113`), beside a `project/0` that reads it. */
private val ECTO_SQL_DEPS =
    """
    def project, do: [app: :ecto_sql, deps: deps()]

    defp deps do
      [
        ecto_dep(),
        {:telemetry, "~> 0.4.0 or ~> 1.0"},
        {:decimal, "~> 3.0"},

        # Drivers
        {:db_connection, "~> 2.9"},
        postgrex_dep(),
        myxql_dep(),
        tds_dep(),

        # Bring something in for JSON during tests
        {:jason, "~> 1.0", only: [:test, :bench, :docs]},

        # Docs
        {:ex_doc, "~> 0.21", only: :docs, runtime: false, warn_if_outdated: true},
        {:makeup_sql, ">= 0.1.3", only: :docs, runtime: false},

        # Benchmarks
        {:benchee, "~> 1.0", only: :bench},
        {:benchee_html, "~> 1.0", only: :bench},
        {:benchee_json, "~> 1.0", only: :bench}
      ]
    end

    defp ecto_dep do
      if path = System.get_env("ECTO_PATH") do
        {:ecto, path: path}
      else
        {:ecto, "~> 3.14.0"}
      end
    end

    defp postgrex_dep do
      if path = System.get_env("POSTGREX_PATH") do
        {:postgrex, path: path}
      else
        {:postgrex, "~> 0.19 or ~> 1.0", optional: true}
      end
    end

    defp myxql_dep do
      if path = System.get_env("MYXQL_PATH") do
        {:myxql, path: path}
      else
        {:myxql, "~> 0.8", optional: true}
      end
    end

    defp tds_dep do
      if path = System.get_env("TDS_PATH") do
        {:tds, path: path}
      else
        {:tds, "~> 2.1.1 or ~> 2.2", optional: true}
      end
    end
    """.trimIndent()
