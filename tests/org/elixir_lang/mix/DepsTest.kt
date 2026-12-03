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
        assertEquals("../../deps", gatherer.depsPath)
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
        assertEquals("../first", gathered(inModule("def project, do: [deps_path: \"../first\", deps_path: \"../second\"]")).depsPath)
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
        assertEquals("../deps", gatherer.depsPath)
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
        assertEquals("../deps", gatherer.depsPath)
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
        assertEquals("../deps", gatherer.depsPath)
    }

    /** A `deps_path:` string is read as Mix reads it, its escapes decoded. */
    fun testAnEscapedDepsPathIsDecoded() {
        assertEquals("../deps", gathered(inModule("def project, do: [deps_path: \"..\\x2fdeps\"]")).depsPath)
    }

    /** An interpolated `deps_path:` is known only when the code runs. */
    fun testAnInterpolatedDepsPathIsUnread() {
        assertNull(gathered(inModule("def project, do: [deps_path: \"#{root}/deps\"]")).depsPath)
    }

    /** `Mix.Project.deps_path/1` expands a charlist as it does a string. */
    fun testACharlistDepsPathIsRead() {
        assertEquals("../deps", gathered(inModule("def project, do: [deps_path: '../deps']")).depsPath)
    }

    fun testAParenthesizedDepsPathIsRead() {
        assertEquals("../deps", gathered(inModule("def project, do: [deps_path: (\"../deps\")]")).depsPath)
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
        assertNull(gatherer.depsPath)
    }

    fun testAProjectFunctionReturningAnEmptyListHasNoDeps() {
        listOf("def project, do: []", "def project do\n  []\nend").forEach { project ->
            val gatherer = gathered(inModule(project))

            assertEmpty(project, gatherer.depSet)
            assertNull(project, gatherer.depsPath)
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
        assertDeclared(emptySet(), "def project, do: [deps: deps()]\n\ndefp deps, do: []")
    }

    /** `{:config_path, "settings/main.exs"}` is a pair `Keyword.get/2` reads, and the list names no `deps:`. */
    fun testAProjectListOfTuplesWithoutDepsDeclaresNone() {
        assertDeclared(emptySet(), "def project, do: [{:config_path, \"settings/main.exs\"}]")
    }

    fun testNoProjectFunctionIsUnread() {
        assertUnread("defp project, do: [deps: deps()]\n\ndefp deps, do: [{:foo, \"~> 1.0\"}]")
    }

    fun testAnElementThatIsACallIsUnread() {
        assertUnread("def project, do: [deps: deps()]\n\ndefp deps, do: [{:foo, \"~> 1.0\"}, ecto_dep()]")
    }

    fun testATupleWhoseFirstElementIsNotAnAtomIsUnread() {
        assertUnread("def project, do: [deps: deps()]\n\ndefp deps, do: [{name(), \"~> 1.0\"}]")
    }

    fun testDepsJoinedByAnOperatorAreUnread() {
        assertUnread("def project, do: [deps: deps() ++ extra()]\n\ndefp deps, do: [{:foo, \"~> 1.0\"}]")
    }

    fun testAnInlineDepsListIsUnread() {
        assertUnread("def project, do: [deps: [{:foo, \"~> 1.0\"}]]")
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
    fun testABareDepsNameBoundByAMatchIsUnread() = assertUnread(bound("deps = [{:foo, \"~> 1.0\"}]"))

    fun testABareDepsNameBoundInATuplePatternIsUnread() = assertUnread(bound("{deps, _} = {[{:foo, \"~> 1.0\"}], 1}"))

    fun testABareDepsNameBoundInAChainOfMatchesIsUnread() = assertUnread(bound("_ = other = deps = [{:foo, \"~> 1.0\"}]"))

    fun testTheWatcherGathersNothingForABareDepsNameBoundByAMatch() =
        assertEmpty(gatheredApps(bound("deps = [{:foo, \"~> 1.0\"}]")))

    fun testTheWatcherGathersNothingForABareDepsNameBoundInATuplePattern() =
        assertEmpty(gatheredApps(bound("{deps, _} = {[{:foo, \"~> 1.0\"}], 1}")))

    fun testTheWatcherGathersNothingForABareDepsNameBoundInAChainOfMatches() =
        assertEmpty(gatheredApps(bound("_ = other = deps = [{:foo, \"~> 1.0\"}]")))

    fun testABareDepsNameThatProjectDoesNotBindIsItsDepsFunction() {
        val body = "def project do\n  other = 1\n  [deps: deps]\nend\n\ndefp deps, do: [{:ghost, \"~> 1.0\"}]"

        assertEquals(ProjectKeywords.Reading.Written(setOf("ghost")), declared(body))
        assertEquals(setOf("ghost"), gatheredApps(body))
    }

    fun testADepsCallWithParenthesesIsItsDepsFunctionWhateverProjectBinds() {
        val body = "def project do\n  deps = [{:foo, \"~> 1.0\"}]\n  [deps: deps()]\nend\n\ndefp deps, do: [{:ghost, \"~> 1.0\"}]"

        assertEquals(ProjectKeywords.Reading.Written(setOf("ghost")), declared(body))
        assertEquals(setOf("ghost"), gatheredApps(body))
    }

    /** A match binds only in the clause it is in: not inside an `fn`, another body, or a `with` clause. */
    fun testABareDepsNameAssignedInsideAnFnIsItsDepsFunction() =
        assertDeclared(setOf("ghost"), bound("fun = fn -> deps = [{:foo, \"~> 1.0\"}] end"))

    fun testABareDepsNameAssignedInACaseArmIsItsDepsFunction() =
        assertDeclared(setOf("ghost"), bound("case 1 do\n  1 -> deps = [{:foo, \"~> 1.0\"}]\nend"))

    fun testABareDepsNameAssignedInAKeywordBodyIsItsDepsFunction() =
        assertDeclared(setOf("ghost"), bound("if true, do: (deps = [{:foo, \"~> 1.0\"}])"))

    fun testABareDepsNameAssignedInAWithClauseIsItsDepsFunction() =
        assertDeclared(setOf("ghost"), bound("with {:ok, one} <- fetch(), deps = [one] do\n  :ok\nend"))

    fun testTheWatcherGathersTheDepsFunctionForABareDepsNameAssignedInsideAnFn() =
        assertEquals(setOf("ghost"), gatheredApps(bound("fun = fn -> deps = [{:foo, \"~> 1.0\"}] end")))

    fun testTheWatcherGathersTheDepsFunctionForABareDepsNameAssignedInACaseArm() =
        assertEquals(setOf("ghost"), gatheredApps(bound("case 1 do\n  1 -> deps = [{:foo, \"~> 1.0\"}]\nend")))

    fun testTheWatcherGathersTheDepsFunctionForABareDepsNameAssignedInAKeywordBody() =
        assertEquals(setOf("ghost"), gatheredApps(bound("if true, do: (deps = [{:foo, \"~> 1.0\"}])")))

    fun testTheWatcherGathersTheDepsFunctionForABareDepsNameAssignedInAWithClause() =
        assertEquals(setOf("ghost"), gatheredApps(bound("with {:ok, one} <- fetch(), deps = [one] do\n  :ok\nend")))

    /** An `else:` with no `do:` beside it is an option of the call, not a body, so its match binds in the clause. */
    fun testABareDepsNameAssignedInAnElseOptionWithoutDoIsUnread() =
        assertUnread(bound("foo(else: deps = [{:foo, \"~> 1.0\"}])"))

    fun testTheWatcherGathersNothingForABareDepsNameAssignedInAnElseOptionWithoutDo() =
        assertEmpty(gatheredApps(bound("foo(else: deps = [{:foo, \"~> 1.0\"}])")))

    /** A `do:` in a list written as a value is no body, so its match binds in the clause. */
    fun testABareDepsNameAssignedInADoKeywordOfAListValueIsUnread() =
        assertUnread(bound("_ = [do: deps = [{:foo, \"~> 1.0\"}]]"))

    fun testTheWatcherGathersNothingForABareDepsNameAssignedInADoKeywordOfAListValue() =
        assertEmpty(gatheredApps(bound("_ = [do: deps = [{:foo, \"~> 1.0\"}]]")))

    /** A function is given its `do:` as a value, so its match binds in the clause. */
    fun testABareDepsNameAssignedInAFunctionsDoKeywordIsUnread() =
        assertUnread(bound("IO.inspect(do: deps = [{:foo, \"~> 1.0\"}])"))

    /** A function is given its `do` block as its `do:` value. */
    fun testABareDepsNameAssignedInAFunctionsDoBlockIsUnread() =
        assertUnread(bound("IO.inspect do\n  deps = [{:foo, \"~> 1.0\"}]\nend"))

    /** A local macro may discard the code it is given, so a match in it doesn't bind in the clause. */
    fun testABareDepsNameAssignedInALocalMacrosDoBlockIsItsDepsFunction() =
        assertDeclared(setOf("ghost"), "defmacrop ignore(do: _block), do: nil\n\n" + bound("ignore do\n  deps = [{:foo, \"~> 1.0\"}]\nend"))

    fun testTheWatcherGathersTheDepsFunctionForABareDepsNameAssignedInALocalMacrosDoBlock() =
        assertEquals(
            setOf("ghost"),
            gatheredApps("defmacrop ignore(do: _block), do: nil\n\n" + bound("ignore do\n  deps = [{:foo, \"~> 1.0\"}]\nend"))
        )

    /** A `do:` in brackets as a macro's last argument is its body, as one written bare is. */
    fun testABareDepsNameAssignedInABracketedKeywordBodyIsItsDepsFunction() =
        assertDeclared(setOf("ghost"), bound("if(true, [do: (deps = [{:foo, \"~> 1.0\"}])])"))

    /** A match in the arguments of a call that opens a body binds in the clause. */
    fun testABareDepsNameAssignedInACaseSubjectIsUnread() =
        assertUnread(bound("case deps = [{:foo, \"~> 1.0\"}] do\n  _ -> :ok\nend"))

    fun testTheWatcherGathersNothingForABareDepsNameAssignedInACaseSubject() =
        assertEmpty(gatheredApps(bound("case deps = [{:foo, \"~> 1.0\"}] do\n  _ -> :ok\nend")))

    /** A clause's head binds its names in its body, so a bare `deps` an `else` or `rescue` clause binds is that variable. */
    fun testABareDepsNameAnElseClauseBindsIsUnread() = assertUnread(handlerBound("else", "deps"))

    fun testABareDepsNameARescueClauseBindsIsUnread() = assertUnread(handlerBound("rescue", "deps"))

    fun testABareDepsNameARescueKeywordClauseBindsIsUnread() =
        assertUnread("def project, do: [deps: []], rescue: ({deps, _} -> [deps: deps])\n\ndefp deps, do: [{:ghost, \"~> 1.0\"}]")

    fun testTheWatcherGathersNothingForABareDepsNameAnElseClauseBinds() = assertEmpty(gatheredApps(handlerBound("else", "deps")))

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
        val body = "def project, do: [deps: deps()]\n\ndefp deps do\n  [{:a, \"~> 1.0\"}]\ncatch\n  _ -> foo()\nend"

        assertUnread(body)
        assertEquals(setOf("a"), gatheredApps(body))
    }

    /** The body's `deps:` reads `[]`, and the handler's inline list can't be read. */
    fun testAProjectFunctionWithARescueBlockHasTwoDepsReadings() = assertEquals(bodyOrUnknown, declared(projectBlock("rescue")))

    fun testAProjectFunctionWithACatchBlockHasTwoDepsReadings() = assertEquals(bodyOrUnknown, declared(projectBlock("catch")))

    fun testAProjectFunctionWithAnElseBlockHasOnlyTheElsesDeps() = assertUnread(projectBlock("else"))

    fun testAProjectFunctionWithARescueKeywordHasTwoDepsReadings() = assertEquals(bodyOrUnknown, declared(projectKeyword("rescue")))

    fun testAProjectFunctionWithACatchKeywordHasTwoDepsReadings() = assertEquals(bodyOrUnknown, declared(projectKeyword("catch")))

    fun testAProjectFunctionWithAnElseKeywordHasOnlyTheElsesDeps() = assertUnread(projectKeyword("else"))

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
    fun testAParenthesizedNameIsDeclared() =
        assertDeclared(setOf("a"), "def project, do: [deps: deps()]\n\ndefp deps, do: [{(:a), \"~> 1.0\"}]")

    fun testTheWatcherGathersADepWithAParenthesizedName() =
        assertEquals(setOf("a"), gatheredApps("def project, do: [deps: deps()]\n\ndefp deps, do: [{(:a), \"~> 1.0\"}]"))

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

    fun testAClauseThatCantBeReadIsTakenAndTheSearchGoesOn() =
        assertClauses(
            setOf("t", "p"),
            "deps(:prod)",
            "defp deps({:a, _}), do: [{:t, \"~> 1.0\"}]\n\ndefp deps(:prod), do: [{:p, \"~> 1.0\"}]\n\ndefp deps(_), do: [{:o, \"~> 1.0\"}]",
        )

    /** A head with no body, as default arguments need beside several clauses, runs no clause of its own. */
    fun testAHeadWithNoBodyIsNoClauseTheCallRuns() =
        assertClauses(
            setOf("p"),
            "deps(:prod)",
            "defp deps(env \\\\ :prod)\n\ndefp deps(:prod), do: [{:p, \"~> 1.0\"}]\n\ndefp deps(_), do: [{:o, \"~> 1.0\"}]",
        )

    /** No clause matches, so Mix raises, and the index can't read the dependencies. */
    fun testALiteralArgumentNoClauseMatchesTakesNone() {
        val body = "def project, do: [deps: deps(:test)]\n\ndefp deps(:prod), do: [{:p, \"~> 1.0\"}]"

        assertUnread(body)
        assertEmpty(gatheredApps(body))
    }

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

    /** `Other.deps()` is another module's function, so this module's `deps/0` is not what it returns. */
    fun testARemoteDepsCallReadsNoLocalDefinition() {
        val body = "def project, do: [deps: Other.deps()]\n\ndefp deps, do: [{:a, \"~> 1.0\"}]"

        assertUnread(body)
        assertEmpty(gatheredApps(body))
    }

    /** `__MODULE__` is replaced by the module's name, so it is no variable, and its value isn't read here. */
    fun testAModulePatternIsTakenAndTheSearchGoesOn() =
        assertClauses(setOf("m", "p"), "deps(:prod)", "defp deps(__MODULE__), do: [{:m, \"~> 1.0\"}]\n\ndefp deps(:prod), do: [{:p, \"~> 1.0\"}]")

    /** An `after` block runs for its effect and leaves the function's value alone. */
    fun testAFunctionWithAnAfterBlockKeepsItsBodysList() {
        assertDeclared(setOf("foo"), "def project, do: [deps: deps()]\n\ndefp deps do\n  [{:foo, \"~> 1.0\"}]\nafter\n  :ok\nend")
    }

    fun testADepsDefinerThatReturnsNoListIsUnread() {
        assertUnread("def project, do: [deps: deps()]\n\ndefp deps, do: fetch()")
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

    private val bodyOrUnknown =
        ProjectKeywords.Reading.Ambiguous(listOf(ProjectKeywords.Reading.Written(emptySet<String>()), ProjectKeywords.Reading.Unknown))

    /** That `deps: [call]` with the `deps` [clauses] declares and gathers [expected]. */
    private fun assertClauses(expected: Set<String>, call: String, clauses: String) {
        val body = "def project, do: [deps: $call]\n\n$clauses"

        assertDeclared(expected, body)
        assertEquals(expected, gatheredApps(body))
    }

    /** A `project/0` whose `deps:` is the bare name its clause [binding]s first, beside a `deps/0` of another list. */
    private fun bound(binding: String) =
        "def project do\n${binding.prependIndent("  ")}\n  [deps: deps]\nend\n\ndefp deps, do: [{:ghost, \"~> 1.0\"}]"

    /** A `project/0` whose [handler] clause binds [pattern] and gives the bare `deps`, beside a `deps/0` of another list. */
    private fun handlerBound(handler: String, pattern: String) =
        "def project do\n  [deps: []]\n$handler\n  $pattern -> [deps: deps]\nend\n\ndefp deps, do: [{:ghost, \"~> 1.0\"}]"

    private fun depsBlock(handler: String) =
        "def project, do: [deps: deps()]\n\ndefp deps do\n  []\n$handler\n  _ -> [{:foo, \"~> 1.0\"}]\nend"

    private fun depsKeyword(handler: String) =
        "def project, do: [deps: deps()]\n\ndefp deps, do: [], $handler: (_ -> [{:foo, \"~> 1.0\"}])"

    private fun projectBlock(handler: String) =
        "def project do\n  [app: :a, deps: deps()]\n$handler\n  _ -> [app: :b, deps: [{:foo, \"~> 1.0\"}]]\nend\n\ndefp deps, do: []"

    private fun projectKeyword(handler: String) =
        "def project, do: [app: :a, deps: deps()], $handler: (_ -> [app: :b, deps: [{:foo, \"~> 1.0\"}]])\n\ndefp deps, do: []"

    private fun inModule(body: String) = "defmodule Sample.MixProject do\n  use Mix.Project\n${body.prependIndent("  ")}\nend\n"

    /** The apps the watcher gathers from a `project/0` and `deps/0` of [body]. */
    private fun gatheredApps(body: String): Set<String> = gathered(inModule(body)).apps

    /** The apps of the deps [this] gathered. */
    private val DepGatherer.apps: Set<String> get() = depSet.map { it.application }.toSet()

    /** A [DepGatherer] that visited a `mix.exs` of [text]. */
    private fun gathered(text: String): DepGatherer {
        val psiFile = myFixture.configureByText("mix.exs", text)

        return DepGatherer().also { gatherer -> ReadAction.run<Throwable> { psiFile.accept(gatherer) } }
    }

    private fun assertDeclared(expected: Set<String>, body: String) =
        assertEquals(ProjectKeywords.Reading.Written(expected), declared(body))

    private fun assertUnread(body: String) = assertEquals(ProjectKeywords.Reading.Unknown, declared(body))

    private fun declared(body: String): ProjectKeywords.Reading<Set<String>> =
        declaredIn(inModule("\n" + body.trimIndent()))

    private fun declaredIn(text: String): ProjectKeywords.Reading<Set<String>> {
        val mixExs = myFixture.configureByText("mix.exs", text) as ElixirFile

        return ReadAction.compute<ProjectKeywords.Reading<Set<String>>, Throwable> { DepGatherer.declared(mixExs) }
    }
}
