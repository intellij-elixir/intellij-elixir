package org.elixir_lang.model.psi.module

import com.intellij.refactoring.rename.api.RenameValidationResult
import org.elixir_lang.PlatformTestCase
import org.elixir_lang.code_insight.assertNoNavigationAtCaret
import org.elixir_lang.code_insight.assertShowUsagesChosenAtCaret
import org.elixir_lang.code_insight.nonDeclarationUsageCountAtCaret
import org.elixir_lang.code_insight.renameTargetAtCaret
import org.elixir_lang.code_insight.renameTargetsAtCaret
import org.elixir_lang.code_insight.usageViewUsagesAtCaret
import org.elixir_lang.language_level.atLanguageLevel
import org.elixir_lang.psi.underAnAliasOfNsFoo

/**
 * Behavior-level tests for module Find/Show Usages.
 *
 * Each test describes what the user experiences: which caret position routes to Show Usages
 * and how many references appear in the popup for a given source layout.
 *
 * The pipeline is real caret -> [com.intellij.find.usages.impl.searchTargets] -> [com.intellij.find.usages.impl.buildQuery] -> [com.intellij.find.usages.api.PsiUsage]s, identical to
 * what the Find Usages action invokes. No implementation classes (declaration providers,
 * usage mappers, symbol constructors) are called directly.
 */
class ModuleFindUsagesTest : PlatformTestCase() {
    override fun getTestDataPath(): String = "testData/org/elixir_lang/model/psi/module"

    // ── Ctrl-click routing ──────────────────────────────────────────────────────────────────────

    fun testCtrlClickOnUnqualifiedModuleDeclarationShowsUsages() {
        myFixture.configureByFiles("usages_alias_use_import.ex")
        myFixture.assertShowUsagesChosenAtCaret()
    }

    fun testCtrlClickOnQualifiedModuleLastSegmentShowsUsages() {
        myFixture.configureByFiles("usages_qualified_alias_last_segment.ex")
        myFixture.assertShowUsagesChosenAtCaret()
    }

    fun testCtrlClickOnQualifiedModuleQualifierShowsUsages() {
        myFixture.configureByFiles("usages_qualified_alias_use_import.ex")
        myFixture.assertShowUsagesChosenAtCaret()
    }

    fun testCtrlClickOnDefprotocolNameShowsUsages() {
        myFixture.configureByFiles("usages_defprotocol.ex")
        myFixture.assertShowUsagesChosenAtCaret()
    }

    fun testCtrlClickOnDefmoduleKeywordDoesNothing() {
        myFixture.configureByFiles("usages_defmodule_keyword.ex")
        myFixture.assertNoNavigationAtCaret()
    }

    // ── Find Usages popup content ───────────────────────────────────────────────────────────────

    /** `alias Target`, `use Target`, `import Target` all appear as usages of `defmodule Target`. */
    fun testFindUsagesOnUnqualifiedModuleFindsAliasUseImportSites() {
        assertEquals(3, nonDeclarationUsageCount("usages_alias_use_import.ex"))
    }

    /** Caret on the last segment of a qualified name still finds all reference sites. */
    fun testFindUsagesFromQualifiedModuleLastSegmentFindsReferences() {
        assertEquals(3, nonDeclarationUsageCount("usages_qualified_alias_last_segment.ex"))
    }

    /** Caret on the qualifier segment of a qualified name still finds all reference sites. */
    fun testFindUsagesFromQualifiedModuleQualifierFindsReferences() {
        assertEquals(3, nonDeclarationUsageCount("usages_qualified_alias_use_import.ex"))
    }

    /** `alias MyApp.{Module, AnotherModule}` multi-alias syntax counts as a usage. */
    fun testFindUsagesFindsMultiAliasSite() {
        assertEquals(1, nonDeclarationUsageCount("usages_multi_alias.ex"))
    }

    /** `MyApp.Module` appearing as a value in general code (e.g. a list literal) counts as a usage. */
    fun testFindUsagesFindsGeneralCodeReference() {
        assertEquals(1, nonDeclarationUsageCount("usages_general_reference.ex"))
    }

    /**
     * A bare `Module` reference where `alias MyApp.Module` is in lexical scope counts as a usage
     * of `MyApp.Module`. Both the alias site and the bare code reference appear in Find Usages.
     */
    fun testFindUsagesFindsAliasedShortNameUsageInCode() {
        assertEquals(2, nonDeclarationUsageCount("usages_aliased_short_name.ex"))
    }

    /**
     * `defmodule Declaration do alias Declaration end` - a module aliased to itself - reports the one
     * alias site once, not twice.
     *
     * The alias is both a reference to the module and lexically inside it, so a search that reaches it
     * by both routes can report the same range twice. `Issue354Test`'s sibling in the old
     * `FindUsagesTest` asserted exactly that duplicate: two usages, both at offset 33, both `ALIAS`.
     * That test was deleted when Find Usages moved to the symbol pipeline and nothing replaced it, so
     * the fixtures it used were left orphaned in `testData/org/elixir_lang/find_usages`.
     */
    fun testFindUsagesOnSelfAliasedModuleReportsTheAliasOnce() {
        assertEquals(1, nonDeclarationUsageCount("usages_self_alias_from_declaration.ex"))
    }

    /** Same file, caret on the alias rather than the declaration: still one usage, not two. */
    fun testFindUsagesFromSelfAliasSiteReportsTheAliasOnce() {
        assertEquals(1, nonDeclarationUsageCount("usages_self_alias_from_alias.ex"))
    }

    /** A `defimpl` of a `defprotocol` and a call through it are usages of the protocol. */
    fun testFindUsagesOnDefprotocolFindsImplementationAndCallSites() {
        assertEquals(2, nonDeclarationUsageCount("usages_defprotocol.ex"))
    }

    /** Same file, caret on the `defimpl`'s protocol alias: the same two usages. */
    fun testFindUsagesFromDefimplProtocolAliasFindsImplementationAndCallSites() {
        assertEquals(2, nonDeclarationUsageCount("usages_defprotocol_from_defimpl.ex"))
    }

    /** After `alias NS.Foo`, a written `Elixir.Foo` is the top-level `Foo`: it is not a usage of `NS.Foo`. */
    fun testFindUsagesOnAModuleDoesNotCountARootedNameThatIsAnotherModuleAfterItsAlias() {
        assertEquals(1, nonDeclarationUsageCountFrom("NS.Foo", NS_FOO_AND_A_ROOTED_FOO))
    }

    /** The same source, caret on the top-level `Foo`: the written `Elixir.Foo` is its one usage. */
    fun testFindUsagesOnAModuleCountsARootedNameAfterAnAliasOfAnotherModule() {
        assertEquals(1, nonDeclarationUsageCountFrom("Foo", NS_FOO_AND_A_ROOTED_FOO))
    }

    /** After `alias NS.Foo`, the member of `alias Elixir.Foo.{Bar}` is the top-level `Foo.Bar`: it is not a usage of `NS.Foo.Bar`. */
    fun testFindUsagesOnAModuleDoesNotCountARootedMultipleAliasMemberThatIsAnotherModuleAfterItsAlias() {
        assertEquals(0, nonDeclarationUsageCountFrom("NS.Foo.Bar", A_ROOTED_MEMBER_OF_FOO))
    }

    /** The same source, caret on the top-level `Foo.Bar`: the member of `alias Elixir.Foo.{Bar}` is its one usage. */
    fun testFindUsagesOnAModuleCountsARootedMultipleAliasMemberAfterAnAliasOfAnotherModule() {
        assertEquals(1, nonDeclarationUsageCountFrom("Foo.Bar", A_ROOTED_MEMBER_OF_FOO))
    }

    /** After `alias Other.Foo`, `Foo.Bar` is `Other.Foo.Bar`: it is not a usage of the top-level `Foo.Bar`. */
    fun testFindUsagesOnAModuleDoesNotCountItsNameAfterAnAliasOfItsHead() {
        assertEquals(0, nonDeclarationUsageCountFrom("Foo.Bar", FOO_BAR_AFTER_AN_ALIAS_OF_OTHER_FOO))
    }

    /** The same source: a rename of the top-level `Foo.Bar` leaves the `Foo.Bar` that is `Other.Foo.Bar`. */
    fun testRenameOfAModuleLeavesItsNameAfterAnAliasOfItsHead() {
        myFixture.configureByText(
            "usages.ex",
            FOO_BAR_AFTER_AN_ALIAS_OF_OTHER_FOO.replace("defmodule Foo.Bar do", "defmodule Foo.Ba<caret>r do")
        )

        myFixture.renameTargetAtCaret("Baz")

        assertEquals(
            FOO_BAR_AFTER_AN_ALIAS_OF_OTHER_FOO.replace("defmodule Foo.Bar do", "defmodule Baz do"),
            myFixture.editor.document.text
        )
    }

    /** The same source, caret on `Other.Foo.Bar`: the `Foo.Bar` after `alias Other.Foo` is its one usage. */
    fun testFindUsagesOnAModuleCountsANameThroughAnAliasOfItsHead() {
        assertEquals(1, nonDeclarationUsageCountFrom("Other.Foo.Bar", FOO_BAR_AFTER_AN_ALIAS_OF_OTHER_FOO))
    }

    /** After `alias A.Inner`, a rename of `A.Inner.Sub` to `A.Other` writes `A.Other` for `Inner.Sub`, which `Inner` no longer heads. */
    fun testRenameOfAModuleOutOfItsAliasedQualifierWritesTheFullName() {
        val source = "defmodule A.Inner.Sub do\n  def f, do: :ok\nend\n\ndefmodule User do\n  alias A.Inner\n  def g, do: Inner.Sub.f()\nend\n"
        myFixture.configureByText("usages.ex", source.replace("defmodule A.Inner.Sub do", "defmodule A.Inner.Su<caret>b do"))

        myFixture.renameTargetAtCaret("A.Other")

        assertEquals(
            source.replace("defmodule A.Inner.Sub do", "defmodule A.Other do").replace("Inner.Sub.f()", "A.Other.f()"),
            myFixture.editor.document.text
        )
    }

    /**
     * After a `use` whose `__using__` aliases `MyApp.Thing`, a rename of `MyApp.Thing.Sub` to `MyApp.Other` writes
     * `MyApp.Other` for `Thing.Sub`, which `Thing` no longer heads.
     */
    fun testRenameOfAModuleOutOfAQualifierAUseAliasesWritesTheFullName() {
        val source = "defmodule MyApp.Thing.Sub do\n  def f, do: :ok\nend\n\n$A_USE_ALIASING_THING" +
            "defmodule User do\n  use Foo\n  def g, do: Thing.Sub.f()\nend\n"
        myFixture.configureByText("usages.ex", source.replace("defmodule MyApp.Thing.Sub do", "defmodule MyApp.Thing.Su<caret>b do"))

        myFixture.renameTargetAtCaret("MyApp.Other")

        assertEquals(
            source.replace("defmodule MyApp.Thing.Sub do", "defmodule MyApp.Other do").replace("Thing.Sub.f()", "MyApp.Other.f()"),
            myFixture.editor.document.text
        )
    }

    /**
     * A rename of `One.Two.Three` to `One.Five` rewrites the member `Two.Three` of `alias One.{Two.Three, Four}` under
     * the group's `One`, as `Five`.
     */
    fun testRenameOfAGroupMemberOutOfItsHeadWritesItUnderTheGroup() {
        val source = "defmodule One.Two.Three do\n  def a, do: :a\nend\n\ndefmodule One.Four do\n  def b, do: :b\nend\n\n" +
            "defmodule User do\n  alias One.{Two.Three, Four}\n  def g, do: {Three.a(), Four.b()}\nend\n"
        myFixture.configureByText("usages.ex", source.replace("defmodule One.Two.Three do", "defmodule One.Two.Thre<caret>e do"))

        myFixture.renameTargetAtCaret("One.Five")

        assertEquals(
            source.replace("defmodule One.Two.Three do", "defmodule One.Five do")
                .replace("One.{Two.Three, Four}", "One.{Five, Four}")
                .replace("Three.a()", "Five.a()"),
            myFixture.editor.document.text
        )
    }

    /** Elixir reserves `True` as a module name, so Rename refuses it; `True.Foo` and a nested `Outer.True` are free. */
    fun testRenameOfAModuleRefusesANameElixirReserves() {
        myFixture.configureByText("usages.ex", "defmodule Fo<caret>o do\nend\n")
        val validator = myFixture.renameTargetsAtCaret().single().validator()

        assertNotSame("True is refused", RenameValidationResult.ok(), validator.validate("True"))
        assertSame("True.Foo is taken", RenameValidationResult.ok(), validator.validate("True.Foo"))

        myFixture.configureByText("nested.ex", "defmodule Outer do\n  defmodule Inne<caret>r do\n  end\nend\n")
        val nestedValidator = myFixture.renameTargetsAtCaret().single().validator()

        assertSame("Outer.True is taken", RenameValidationResult.ok(), nestedValidator.validate("True"))
    }

    /** Elixir reserves `True` from 1.14, so Rename refuses it there. */
    fun testRenameOfAModuleRefusesTrueFrom114() {
        assertNotSame("True is refused", RenameValidationResult.ok(), atLanguageLevel(project, "1.14.0") { validateAt("True") })
    }

    /** Before 1.14, Elixir defines `defmodule True`, so Rename takes it. */
    fun testRenameOfAModuleTakesTrueBefore114() {
        assertSame("True is taken", RenameValidationResult.ok(), atLanguageLevel(project, "1.13.0") { validateAt("True") })
    }

    /** What the rename validator of `Foo` answers for [newName]. */
    private fun validateAt(newName: String): RenameValidationResult {
        myFixture.configureByText("usages.ex", "defmodule Fo<caret>o do\nend\n")

        return myFixture.renameTargetsAtCaret().single().validator().validate(newName)
    }

    /** `defmodule Elixir` defines the root, which Elixir reserves. */
    fun testRenameOfAModuleRefusesElixir() {
        assertNotSame("Elixir is refused", RenameValidationResult.ok(), validateAt("Elixir"))
    }

    /** Only a name headed by `Elixir` with more after it is rooted, so `defmodule Elixir` in `Outer` defines `Outer.Elixir`. */
    fun testRenameOfANestedModuleTakesElixir() {
        myFixture.configureByText("nested.ex", "defmodule Outer do\n  defmodule Inne<caret>r do\n  end\nend\n")

        assertSame("Outer.Elixir is taken", RenameValidationResult.ok(), myFixture.renameTargetsAtCaret().single().validator().validate("Elixir"))
    }

    /** A module nested in one whose name has no static value is still nested, so `True` there defines `Foo.Bar.True`. */
    fun testRenameOfAModuleNestedInAnUnnamedModuleTakesTrue() {
        myFixture.configureByText("nested.ex", "defmodule Module.concat(Foo, Bar) do\n  defmodule Inne<caret>r do\n  end\nend\n")

        assertSame(
            "Foo.Bar.True is taken",
            RenameValidationResult.ok(),
            atLanguageLevel(project, "1.14.0") { myFixture.renameTargetsAtCaret().single().validator().validate("True") }
        )
    }

    /** A module defined in a `quote` nests in the caller's module, which is unknown, so `True` there is not refused. */
    fun testRenameOfAModuleInAQuoteTakesTrue() {
        myFixture.configureByText(
            "quoted.ex",
            "defmodule Outer do\n  defmacro __using__(_) do\n    quote do\n      defmodule Inne<caret>r do\n      end\n    end\n  end\nend\n"
        )

        assertSame(
            "True in the caller is taken",
            RenameValidationResult.ok(),
            atLanguageLevel(project, "1.14.0") { myFixture.renameTargetsAtCaret().single().validator().validate("True") }
        )
    }

    /** Rename keeps a declaration written from `Elixir.` rooted, so `True` there writes `defmodule Elixir.True`. */
    fun testRenameOfARootedModuleInAModuleRefusesTrue() {
        myFixture.configureByText("rooted.ex", "defmodule Outer do\n  defmodule Elixir.Inne<caret>r do\n  end\nend\n")

        assertNotSame(
            "Elixir.True is refused",
            RenameValidationResult.ok(),
            atLanguageLevel(project, "1.14.0") { myFixture.renameTargetsAtCaret().single().validator().validate("True") }
        )
    }

    /** Rename keeps a declaration written as an atom an atom, which no module nests, so `True` there writes `:"Elixir.True"`. */
    fun testRenameOfAnAtomNamedModuleInAModuleRefusesTrue() {
        myFixture.configureByText("atom.ex", "defmodule Outer do\n  defmodule :\"Elixir.Inne<caret>r\" do\n  end\nend\n")

        assertNotSame(
            "Elixir.True is refused",
            RenameValidationResult.ok(),
            atLanguageLevel(project, "1.14.0") { myFixture.renameTargetsAtCaret().single().validator().validate("True") }
        )
    }

    /** `Module.create/3` takes an atom, which no module nests, so `True` there defines `True`. */
    fun testRenameOfAModuleMadeInAModuleRefusesTrue() {
        myFixture.configureByText("made.ex", "defmodule Outer do\n  Module.create(Inne<caret>r, quote(do: nil), __ENV__)\nend\n")

        assertNotSame(
            "True is refused",
            RenameValidationResult.ok(),
            atLanguageLevel(project, "1.14.0") { myFixture.renameTargetsAtCaret().single().validator().validate("True") }
        )
    }

    /** In `Outer`, a rename of `Outer.Sub.Child` to `Outer.Sub.Kid` keeps `__MODULE__.Sub` heading `__MODULE__.Sub.Child`. */
    fun testRenameOfAModuleKeepsTheModuleHeadedQualifierItStaysUnder() {
        val source = "defmodule Outer.Sub.Child do\n  def f, do: :ok\nend\n\ndefmodule Outer do\n  def g, do: __MODULE__.Sub.Child.f()\nend\n"
        myFixture.configureByText("usages.ex", source.replace("defmodule Outer.Sub.Child do", "defmodule Outer.Sub.Chil<caret>d do"))

        myFixture.renameTargetAtCaret("Outer.Sub.Kid")

        assertEquals(source.replace("Child", "Kid"), myFixture.editor.document.text)
    }

    /**
     * In `Outer.Repro`, `__MODULE__.Missing` is `Outer.Repro.Missing`, which no alias rewrites, so after a `use`, which may
     * store any alias, and `alias X.Outer`, it is not a usage of `X.Outer.Repro.Missing`; `Outer.Repro.Missing` there is.
     */
    fun testFindUsagesOnAModuleDoesNotCountAModuleHeadedNameAfterAnAliasOfItsExpansionsFirstSegment() {
        assertEquals(
            1,
            nonDeclarationUsageCountFrom(
                "X.Outer.Repro.Missing",
                """
                defmodule X.Outer.Repro.Missing do
                end

                defmodule Outer.Repro do
                  use Foo
                  alias X.Outer

                  def f, do: __MODULE__.Missing
                  def g, do: Outer.Repro.Missing
                end
                """.trimIndent()
            )
        )
    }

    /** In `defmodule Inner` nested in `Outer`, `__MODULE__.Child` is `Outer.Inner.Child`. */
    fun testFindUsagesOnAModuleCountsAModuleHeadedNameInANestedModule() {
        assertEquals(
            1,
            nonDeclarationUsageCountFrom(
                "Outer.Inner.Child",
                """
                defmodule Outer.Inner.Child do
                end

                defmodule Outer do
                  defmodule Inner do
                    def f, do: __MODULE__.Child
                  end
                end
                """.trimIndent()
            )
        )
    }

    /** In `defmodule Inner` nested in `Outer`, `__MODULE__.Child` is `Outer.Inner.Child`, not a top-level `Inner.Child`. */
    fun testFindUsagesOnAModuleDoesNotCountAModuleHeadedNameInANestedModuleOfItsLastSegments() {
        assertEquals(
            0,
            nonDeclarationUsageCountFrom(
                "Inner.Child",
                """
                defmodule Inner.Child do
                end

                defmodule Outer do
                  defmodule Inner do
                    def f, do: __MODULE__.Child
                  end
                end
                """.trimIndent()
            )
        )
    }

    /** A `defmodule Inner` in `A` is not named by a written `Elixir.Inner` in `A`: that is a top-level `Inner`. */
    fun testFindUsagesOnANestedModuleDoesNotCountARootedNameOfItsLastSegment() {
        assertEquals(
            0,
            nonDeclarationUsageCountOfText(
                """
                defmodule A do
                  defmodule In<caret>ner do
                  end

                  def g, do: Elixir.Inner
                end
                """.trimIndent()
            )
        )
    }

    // ── A bare name, read through the aliases in lexical scope at it ────────────────────────────

    /** `use` aliases nothing it can tell, so a bare `Repo` after `use MyApp.Repo` is not `MyApp.Repo`. */
    fun testFindUsagesOnAModuleDoesNotCountABareNameAfterAUseOfIt() {
        assertEquals(1, usagesIn("use MyApp.Repo\n\ndef f, do: Repo"))
    }

    /** `import` aliases nothing, so a bare `Repo` after `import MyApp.Repo` is not `MyApp.Repo`. */
    fun testFindUsagesOnAModuleDoesNotCountABareNameAfterAnImportOfIt() {
        assertEquals(1, usagesIn("import MyApp.Repo\n\ndef f, do: Repo"))
    }

    /** An alias applies only to what is written after it. */
    fun testFindUsagesOnAModuleDoesNotCountABareNameBeforeItsAlias() {
        assertEquals(1, usagesIn("def f, do: Repo\n\nalias MyApp.Repo"))
    }

    /** `alias MyApp.Repo, as: R` aliases `R`, not `Repo`. */
    fun testFindUsagesOnAModuleDoesNotCountABareNameAfterAnAliasAsAnotherName() {
        assertEquals(1, usagesIn("alias MyApp.Repo, as: R\n\ndef f, do: Repo"))
    }

    /** Before 1.16, `require Elixir.Repo` removes the alias of `Repo`, so a bare `Repo` after it is the top-level `Repo`. */
    fun testFindUsagesOnAModuleDoesNotCountABareNameAfterARequireRemovesItsAliasBefore116() {
        assertEquals(1, atLanguageLevel(project, "1.15.0") { usagesIn(AN_ALIAS_THEN_A_REQUIRE_OF_THE_TOP_LEVEL_REPO) })
    }

    /** A function's head is no call written before its body, so after an `import` the body's aliases are still known. */
    fun testFindUsagesOnAModuleDoesNotCountABareNameInAFunctionBodyAfterARequireRemovesItsAliasBefore116() {
        assertEquals(
            1,
            atLanguageLevel(project, "1.15.0") {
                usagesIn("import Other\nalias MyApp.Repo\nrequire Elixir.Repo\n\ndef f(c) do\n  Repo\nend")
            }
        )
    }

    /** An `if`'s `else` runs instead of its `do`, so an alias in the `do` doesn't reach the `else`. */
    fun testFindUsagesOnAModuleDoesNotCountABareNameInTheElseOfAnIfWhoseDoAliasesIt() {
        assertEquals(1, usagesIn("def f(c) do\n  if c do\n    alias MyApp.Repo\n  else\n    Repo\n  end\nend"))
    }

    /** Each `case` clause is a scope of its own, so an alias in one doesn't reach the next. */
    fun testFindUsagesOnAModuleDoesNotCountABareNameInACaseClauseAfterOneThatAliasesIt() {
        assertEquals(1, usagesIn("def f(c) do\n  case c do\n    1 -> alias MyApp.Repo\n    _ -> Repo\n  end\nend"))
    }

    /** From 1.16, `require Elixir.Repo` stores nothing, so the alias of `Repo` still holds. */
    fun testFindUsagesOnAModuleCountsABareNameAfterARequireOfTheTopLevelModule() {
        assertEquals(2, atLanguageLevel(project, "1.16.0") { usagesIn(AN_ALIAS_THEN_A_REQUIRE_OF_THE_TOP_LEVEL_REPO) })
    }

    /** An `alias` outside any `defmodule` applies to the rest of the file. */
    fun testFindUsagesOnAModuleCountsABareNameAfterATopLevelAlias() {
        assertEquals(
            2,
            nonDeclarationUsageCountOfText(
                """
                defmodule MyApp.Re<caret>po do
                end

                alias MyApp.Repo

                Repo.all()
                """.trimIndent()
            )
        )
    }

    /** An outer module's `alias` applies inside a `defmodule` nested in it. */
    fun testFindUsagesOnAModuleCountsABareNameInANestedModuleAfterTheOuterModulesAlias() {
        assertEquals(2, usagesIn("alias MyApp.Repo\n\ndefmodule Inner do\n  def f, do: Repo\nend"))
    }

    /** An `alias` inside one `def` applies only in that `def`. */
    fun testFindUsagesOnAModuleDoesNotCountABareNameInAnotherDefinitionThanItsAlias() {
        assertEquals(2, usagesIn("def f do\n  alias MyApp.Repo\n  Repo\nend\n\ndef g, do: Repo"))
    }

    /** A `use` before an `alias` may store aliases of its own, but the `alias` after it still applies. */
    fun testFindUsagesOnAModuleCountsABareNameAfterAUseThenItsAlias() {
        assertEquals(
            2,
            usagesIn("use MyAppWeb, :controller\nalias MyApp.Repo\n\ndef index(conn, _params), do: Repo.all(conn)")
        )
    }

    /** An `alias` whose module can't be read leaves the alias of `Repo` before it as it was. */
    fun testFindUsagesOnAModuleCountsABareNameAfterAnAliasOfAnUnreadableModule() {
        assertEquals(2, usagesIn("alias MyApp.Repo\nalias unquote(module).State\n\ndef f, do: Repo"))
    }

    /** `alias __MODULE__.State` aliases `State` to the enclosing module's `State`. */
    fun testFindUsagesOnAModuleCountsABareNameAfterAnAliasThroughModule() {
        assertEquals(
            2,
            nonDeclarationUsageCountOfText(
                """
                defmodule Outer.Sta<caret>te do
                end

                defmodule Outer do
                  alias __MODULE__.State

                  def f, do: State
                end
                """.trimIndent()
            )
        )
    }

    /** A `use` whose `__using__` quotes an `alias` of the module aliases it, so a bare name after it is the module. */
    fun testFindUsagesOnAModuleCountsABareNameAfterAUseThatAliasesIt() {
        assertEquals(2, usagesIn("use Foo\ndef f, do: Thing", "MyApp.Thing", A_USE_ALIASING_THING))
    }

    /** A `use` whose `__using__` aliases the module replaces an `alias` of another module of that name before it. */
    fun testFindUsagesOnAModuleCountsABareNameAfterAUseThatAliasesItOverAnotherAlias() {
        assertEquals(2, usagesIn("alias Other.Thing\nuse Foo\ndef f, do: Thing", "MyApp.Thing", A_USE_ALIASING_THING))
    }

    /** A member of a multi-alias aliases its last segment. */
    fun testFindUsagesOnAModuleCountsABareNameAfterAMultiAlias() {
        assertEquals(2, usagesIn("alias MyApp.{Repo, Other}\n\ndef f, do: Repo"))
    }

    /** ExUnit's `{:module, _, _, _} = defmodule M1 do ... end` aliases `M1` where it is written, as Elixir expands a match. */
    fun testFindUsagesOnAModuleCountsABareNameAfterAMatchOfItsDefmodule() {
        assertEquals(
            1,
            nonDeclarationUsageCountOfText(
                """
                defmodule User do
                  def run do
                    {:module, _, _, _} = defmodule M<caret>1 do
                    end

                    M1
                  end
                end
                """.trimIndent()
            )
        )
    }

    /** A member of a multi-alias names its base, read through the aliases in scope, then the member. */
    fun testFindUsagesOnAModuleCountsAMemberOfAMultiAliasOnAnAliasedBase() {
        assertEquals(2, usagesIn("alias A.Inner\nalias Inner.{Sub}\n\ndef f, do: Sub", "A.Inner.Sub"))
    }

    /** `alias __MODULE__.{Repo}` aliases `Repo` to the module around it's `Repo`, over an earlier `alias MyApp.Repo`. */
    fun testFindUsagesOnAModuleDoesNotCountABareNameAfterAGroupedAliasThroughModuleTakesItOver() {
        assertEquals(1, usagesIn("alias MyApp.Repo\nalias __MODULE__.{Repo}\n\ndef f, do: Repo"))
    }

    /** The member of `alias __MODULE__.{Repo}` is the module around it's `Repo`, whatever `Repo` was aliased to. */
    fun testFindUsagesOnAModuleDoesNotCountAMemberOfAGroupedAliasThroughModule() {
        assertEquals(1, usagesIn("alias MyApp.Repo\nalias __MODULE__.{Repo}"))
    }

    /** The member of `alias __MODULE__.{Repo}`, and a bare `Repo` after it, are usages of the module around it's `Repo`. */
    fun testFindUsagesOnAModuleCountsAGroupedAliasThroughModuleAndTheBareNameAfterIt() {
        assertEquals(2, usagesIn("alias __MODULE__.{Repo}\n\ndef f, do: Repo", "User.Repo"))
    }

    /** Inside a `defimpl`, `__MODULE__` is the implementation's module, not the module around it. */
    fun testFindUsagesOnAModuleDoesNotCountANameAliasedThroughModuleInAnImplementation() {
        assertEquals(
            0,
            usagesIn(
                "defimpl String.Chars, for: Integer do\n  alias __MODULE__.Repo\n\n  def to_string(value), do: Repo.format(value)\nend",
                "User.Repo"
            )
        )
    }

    /** An `unquote` runs where its `quote` is, so the aliases written inside the `quote` before it don't reach it. */
    fun testFindUsagesOnAModuleCountsAnUnquotedNameAfterAnAliasInsideTheQuote() {
        assertEquals(2, usagesIn("alias MyApp.Repo\n\ndef f do\n  quote do\n    alias Other.Repo\n    unquote(Repo)\n  end\nend"))
    }

    /** A `quote` an `unquote` escapes runs where its own `quote` is, so the aliases written inside that one don't reach it. */
    fun testFindUsagesOnAModuleCountsANameInAnUnquotedQuoteAfterAnAliasInsideTheOuterQuote() {
        assertEquals(
            2,
            usagesIn("alias MyApp.Repo\n\ndef f do\n  quote do\n    alias Other.Repo\n    unquote(quote do\n      Repo\n    end)\n  end\nend")
        )
    }

    /** A quoted name whose head the aliases at the `quote` bind is expanded through them, whatever the `quote` holds. */
    fun testFindUsagesOnAModuleCountsAQuotedNameAfterAnAliasInsideTheQuote() {
        assertEquals(2, usagesIn("alias MyApp.Repo\n\ndef f do\n  quote do\n    alias Other.Repo\n    Repo\n  end\nend"))
    }

    /**
     * A known limit (#4884): what a `quote` unquotes runs where the `quote` is, so `Repo` after it names `MyApp.Repo`,
     * and Elixir's count is 2. The aliases in scope at `Repo` aren't known after the `alias`, and the resolver reads no
     * `alias` in a call's arguments, so only the `alias` is counted. Counting `Repo` needs the resolver to read the
     * aliases that a call's arguments and a `quote`'s `unquote`s store where the call is written.
     */
    fun testFindUsagesOnAModuleCountsOnlyTheAliasAQuoteUnquotesNotABareNameAfterIt() {
        assertEquals(1, usagesIn("def f do\n  _ = quote do\n    unquote(alias MyApp.Repo)\n  end\n\n  Repo\nend"))
    }

    /** A known limit (#4884), as for an `alias` a `quote` unquotes: Elixir's count is 2. */
    fun testFindUsagesOnAModuleCountsOnlyTheAliasInACallsArgumentNotABareNameAfterIt() {
        assertEquals(1, usagesIn("def f do\n  IO.inspect(alias MyApp.Repo)\n\n  Repo\nend"))
    }

    /** A `quote` with `bind_quoted:` unquotes nothing, so the `alias` it holds is code it returns. */
    fun testFindUsagesOnAModuleDoesNotCountABareNameAfterABindQuotedQuoteOfItsAlias() {
        assertEquals(
            1,
            usagesIn("def f do\n  _ = quote bind_quoted: [a: 1] do\n    unquote(alias MyApp.Repo)\n  end\n\n  Repo\nend")
        )
    }

    /** An `unquote` in a nested `quote` belongs to that `quote`, so the `alias` it holds is code the outer one returns. */
    fun testFindUsagesOnAModuleDoesNotCountABareNameAfterAQuoteOfAQuoteThatUnquotesItsAlias() {
        assertEquals(
            1,
            usagesIn("def f do\n  _ = quote do\n    quote do\n      unquote(alias MyApp.Repo)\n    end\n  end\n\n  Repo\nend")
        )
    }

    /** The module an `alias` inside the `quote` names isn't what a name the aliases at the `quote` bind names. */
    fun testFindUsagesOnAModuleDoesNotCountAQuotedNameTheAliasesAtTheQuoteBind() {
        assertEquals(
            1,
            usagesIn(
                "alias MyApp.Repo\n\ndef f do\n  quote do\n    alias Other.Repo\n    Repo\n  end\nend",
                module = "Other.Repo",
            )
        )
    }

    /** A quoted name the aliases at the `quote` leave unbound is expanded after the `alias` written inside the `quote`. */
    fun testFindUsagesOnAModuleCountsAQuotedNameTheAliasesAtTheQuoteLeaveUnbound() {
        assertEquals(
            2,
            usagesIn("def f do\n  quote do\n    alias Other.Repo\n    Repo\n  end\nend", module = "Other.Repo")
        )
    }

    /**
     * `alias!` drops the alias the `quote` reads its name through, so the name is expanded after the `alias` written
     * inside the `quote`, whatever the aliases at the `quote` bind.
     */
    fun testFindUsagesOnAModuleCountsANameAliasBangHoldsAfterAnAliasInsideTheQuote() {
        assertEquals(
            2,
            usagesIn(
                "alias MyApp.Repo\n\ndef f do\n  quote do\n    alias Other.Repo\n    alias!(Repo)\n  end\nend",
                module = "Other.Repo",
            )
        )
    }

    fun testFindUsagesOnAModuleDoesNotCountANameAliasBangHoldsThroughTheAliasesAtTheQuote() {
        assertEquals(1, usagesIn("alias MyApp.Repo\n\ndef f do\n  quote do\n    alias Other.Repo\n    alias!(Repo)\n  end\nend"))
    }

    fun testFindUsagesOnAModuleCountsAQualifierKernelAliasBangHoldsAfterAnAliasInsideTheQuote() {
        assertEquals(
            2,
            usagesIn(
                "alias MyApp.Repo\n\ndef f do\n  quote do\n    alias Other.Repo\n    Kernel.alias!(Repo).x()\n  end\nend",
                module = "Other.Repo",
            )
        )
    }

    /** A module's own `__MODULE__` is that module: bare, as a struct's name, and as a call's qualifier. */
    fun testFindUsagesOnAModuleCountsItsOwnModuleSites() {
        assertEquals(3, usageViewRowCountOfText(OWN_MODULE_SITES.replace("MyApp.Repo do", "MyApp.Rep<caret>o do")))
    }

    /** In `defmodule :worker`, `__MODULE__` is `:worker`, so Find Usages from it lists the module's own sites. */
    fun testFindUsagesFromModuleInAnAtomNamedModuleCountsItsOwnModuleSites() {
        val source = OWN_MODULE_SITES.replace("MyApp.Repo", ":worker").replace("do: __MODULE__\n", "do: __MODU<caret>LE__\n")

        assertEquals(3, usageViewRowCountOfText(source))
    }

    /** A rename of the module renames its `defmodule` and leaves `__MODULE__`, which names whatever module it is in. */
    fun testRenameOfAModuleLeavesItsOwnModuleSites() {
        myFixture.configureByText("usages.ex", OWN_MODULE_SITES.replace("MyApp.Repo do", "MyApp.Rep<caret>o do"))

        myFixture.renameTargetAtCaret("MyApp.Store")

        assertEquals(OWN_MODULE_SITES.replace("MyApp.Repo do", "MyApp.Store do"), myFixture.editor.document.text)
    }

    /** In `defimpl P, for: T`, `__MODULE__` is `P.T`, so `__MODULE__.Child` is `P.T.Child`. */
    fun testFindUsagesOnAModuleCountsANameUnderModuleInAnImplementation() {
        assertEquals(
            1,
            usageViewRowCountFrom(
                "P.T.Child",
                "defmodule P.T.Child do\nend\n\ndefimpl P, for: T do\n  def f(_), do: __MODULE__.Child\nend"
            )
        )
    }

    /** A module nested in an implementation for an aliased protocol is found by its bare name there. */
    fun testFindUsagesOnAModuleNestedInAnImplementationOfAnAliasedProtocolCountsItsBareName() {
        assertEquals(
            1,
            usageViewRowCountOfText(
                "defmodule X.P do\nend\n\nalias X.P\n\ndefimpl P, for: T do\n  defmodule Chil<caret>d do\n" +
                    "    def g, do: 1\n  end\n\n  def f, do: Child.g()\nend\n"
            )
        )
    }

    /** Rename of a module nested in an implementation for an aliased protocol renames its bare name there. */
    fun testRenameOfAModuleNestedInAnImplementationOfAnAliasedProtocolRenamesItsBareName() {
        val source = "defmodule X.P do\nend\n\nalias X.P\n\ndefimpl P, for: T do\n  defmodule Child do\n" +
            "    def g, do: 1\n  end\n\n  def f, do: Child.g()\nend\n"
        myFixture.configureByText("usages.ex", source.replace("defmodule Child", "defmodule Chil<caret>d"))

        myFixture.renameTargetAtCaret("Kid")

        assertEquals(source.replace("Child", "Kid"), myFixture.editor.document.text)
    }

    /** In a `quote`, `__MODULE__` is the module the code is injected into, not the module around the `quote`. */
    fun testFindUsagesOnAModuleDoesNotCountANameUnderModuleInAQuote() {
        assertEquals(
            0,
            usageViewRowCountFrom(
                "M.X",
                "defmodule M.X do\nend\n\ndefmodule M do\n  defmacro m do\n    quote do\n      __MODULE__.X\n    end\n  end\nend"
            )
        )
    }

    // ── Helpers ─────────────────────────────────────────────────────────────────────────────────

    /** Find Usages from `defmodule [module]`, with [before] after it, then [body] in a module `User`. */
    private fun usagesIn(body: String, module: String = "MyApp.Repo", before: String = ""): Int =
        nonDeclarationUsageCountFrom(
            module,
            "defmodule $module do\nend\n\n${before}defmodule User do\n${body.prependIndent("  ")}\nend"
        )

    /** Find Usages from the `defmodule` of [module] in [source], the caret on its name's last letter. */
    private fun nonDeclarationUsageCountFrom(module: String, source: String): Int =
        nonDeclarationUsageCountOfText(
            source.replace("defmodule $module do", "defmodule ${module.dropLast(1)}<caret>${module.last()} do")
        )

    private fun nonDeclarationUsageCountOfText(source: String): Int {
        myFixture.configureByText("usages.ex", source)
        return myFixture.nonDeclarationUsageCountAtCaret(project)
    }

    /** How many rows the usage view lists from the `defmodule` of [module] in [source], the caret on its name's last letter. */
    private fun usageViewRowCountFrom(module: String, source: String): Int =
        usageViewRowCountOfText(
            source.replace("defmodule $module do", "defmodule ${module.dropLast(1)}<caret>${module.last()} do")
        )

    /** How many rows the usage view lists from the caret in [source]. */
    private fun usageViewRowCountOfText(source: String): Int {
        myFixture.configureByText("usages.ex", source)
        return myFixture.usageViewUsagesAtCaret(project).size
    }

    /**
     * Configures [files], resolves the search target at the caret (the same entry point the Find
     * Usages action uses), runs the query, and returns the count of non-declaration usages.
     */
    private fun nonDeclarationUsageCount(vararg files: String): Int {
        myFixture.configureByFiles(*files)
        return myFixture.nonDeclarationUsageCountAtCaret(project)
    }
}

/** A top-level `Foo.Bar` and `Other.Foo.Bar`, then `Foo.Bar.f()` after `alias Other.Foo` in `User`. */
private const val FOO_BAR_AFTER_AN_ALIAS_OF_OTHER_FOO =
    "defmodule Foo.Bar do\n  def f, do: :ok\nend\n\ndefmodule Other.Foo.Bar do\n  def f, do: :ok\nend\n\n" +
        "defmodule User do\n  alias Other.Foo\n  def g, do: Foo.Bar.f()\nend\n"

private val NS_FOO_AND_A_ROOTED_FOO = underAnAliasOfNsFoo("\ndef g, do: Elixir.Foo")

private val A_ROOTED_MEMBER_OF_FOO = underAnAliasOfNsFoo("\nalias Elixir.Foo.{Bar}", defines = "Foo.Bar")

/** `alias MyApp.Repo`, then `require Elixir.Repo`, then a bare `Repo`. */
private const val AN_ALIAS_THEN_A_REQUIRE_OF_THE_TOP_LEVEL_REPO =
    "alias MyApp.Repo\nrequire Elixir.Repo\n\ndef f, do: Repo"

/** A module `Foo` whose `__using__` quotes `alias MyApp.Thing`. */
private const val A_USE_ALIASING_THING =
    "defmodule Foo do\n  defmacro __using__(_) do\n    quote do\n      alias MyApp.Thing\n    end\n  end\nend\n\n"

/** A module `MyApp.Repo` that writes `__MODULE__` bare, as a struct's name, and as a call's qualifier. */
private const val OWN_MODULE_SITES =
    "defmodule MyApp.Repo do\n  defstruct [:a]\n\n  def a, do: __MODULE__\n  def b, do: %__MODULE__{}\n  def c, do: __MODULE__.a()\nend\n"
