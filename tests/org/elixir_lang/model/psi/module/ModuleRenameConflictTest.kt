package org.elixir_lang.model.psi.module

import org.elixir_lang.code_insight.renameConflictsAtCaret

/**
 * Rename of a module warns, on each use it would leave naming another module, and on each name it would give a module that
 * another name in the file then reaches. It writes what it wrote without the warning.
 */
class ModuleRenameConflictTest : ModuleRenameTestCase() {
    fun testAnAliasBelowTheModulesOwnHasTheName() = assertConflicts(
        Source(
            modules("One.Two.Three", "One.Four") + user("alias One.Two.Three", "alias One.Four", "def g, do: {Three.name(), Four.name()}"),
            "One.Two.Three",
            "Other.Four",
            "alias One.Two.Three" to "alias Other.Four",
            "{Three" to "{Four",
        ),
        "12:Three: `Four` names One.Four here, through `alias One.Four`",
    )

    fun testAnAliasAboveTheModulesOwnHasTheName() = assertConflicts(
        Source(
            modules("One.Two.Three", "One.Four") + user("alias One.Four", "alias One.Two.Three", "def g, do: {Three.name(), Four.name()}"),
            "One.Two.Three",
            "Other.Four",
            "alias One.Two.Three" to "alias Other.Four",
            "{Three" to "{Four",
        ),
        "11:One.Two.Three: `Four` below would name Other.Four",
    )

    fun testAModuleMadeBelowTheModulesOwnAliasHasTheName() = assertConflicts(
        Source(
            modules("One.Two.Three") +
                user("alias One.Two.Three", "Module.create(Four, quote(do: nil), __ENV__)", "def g, do: Three.name()"),
            "One.Two.Three",
            "Other.Four",
            "alias One.Two.Three" to "alias Other.Four",
            "do: Three" to "do: Four",
        ),
        "6:One.Two.Three: `Four` below would name Other.Four",
    )

    fun testAnAsNameBelowTheModulesOwnAliasIsTheName() = assertConflicts(
        Source(
            modules("One.Two.Three", "X.Y") +
                user("alias One.Two.Three", "alias X.Y, as: Four", "def g, do: {Three.name(), Four.name()}"),
            "One.Two.Three",
            "Other.Four",
            "alias One.Two.Three" to "alias Other.Four",
            "{Three" to "{Four",
        ),
        "12:Three: `Four` names X.Y here, through `alias X.Y, as: Four`",
    )

    fun testAnAliasOfAnotherSegmentIsNoConflict() = assertConflicts(
        Source(
            modules("One.Two.Three", "One.Four") + user("alias One.Two.Three", "alias One.Four", "def g, do: {Three.name(), Four.name()}"),
            "One.Two.Three",
            "One.Four.Three",
            "alias One.Two.Three" to "alias One.Four.Three",
        ),
    )

    fun testATopLevelModuleTakesAnAliasedName() = assertConflicts(
        Source(
            modules("Two", "X.Four") + user("alias X.Four", "def g, do: {Two.name(), Four.name()}"),
            "Two",
            "Four",
            "{Two" to "{Four",
        ),
        "11:Two: `Four` names X.Four here, through `alias X.Four`",
    )

    fun testAnAsNameRebindsTheFirstSegment() = assertConflicts(
        Source(
            modules("A.Inner.Sub", "Other.Inner") +
                user("alias A.Inner", "alias Other, as: A", "def g, do: {Inner.Sub.name(), A.Inner.name()}"),
            "A.Inner.Sub",
            "A.Inner",
            "{Inner.Sub" to "{A.Inner",
        ),
        "12:Inner.Sub: `A.Inner` names Other.Inner here, through `alias Other, as: A`",
    )

    fun testAFullNameNoAliasBindsIsNoConflict() = assertConflicts(
        Source(
            modules("A.Inner.Sub") + user("alias A.Inner", "def g, do: Inner.Sub.name()"),
            "A.Inner.Sub",
            "A.Other.Fresh",
            "do: Inner.Sub" to "do: A.Other.Fresh",
        ),
    )

    fun testAnAliasBindsTheFirstSegmentOfAFullName() = assertConflicts(
        Source(
            modules("One.Two", "Foo.Other") + user("alias Foo.Other", "def g, do: {One.Two.name(), Other.name()}"),
            "One.Two",
            "Other.Four",
            "{One.Two" to "{Other.Four",
        ),
        "11:One.Two: `Other.Four` names Foo.Other.Four here, through `alias Foo.Other`",
    )

    fun testAnAliasBindsTheFirstSegmentOfTheModulesOwnAlias() = assertConflicts(
        Source(
            modules("One.Two", "Foo.Other") + user("alias Foo.Other", "alias One.Two", "def g, do: {Two.name(), Other.name()}"),
            "One.Two",
            "Other.Four",
            "alias One.Two" to "alias Other.Four",
            "{Two" to "{Four",
        ),
        "11:One.Two: `Other.Four` names Foo.Other.Four here, through `alias Foo.Other`",
    )

    fun testAnAliasAtTheTopOfTheFileBindsTheFirstSegmentOfTheDeclaration() = assertConflicts(
        Source(
            modules("Foo.Other") + "alias Foo.Other\n\n" + modules("One.Two") +
                user("def g, do: {One.Two.name(), Other.name()}"),
            "One.Two",
            "Other.Four",
            "{One.Two" to "{Other.Four",
        ),
        "12:One.Two: `Other.Four` names Foo.Other.Four here, through `alias Foo.Other`",
        "7:One.Two: `Other.Four` names Foo.Other.Four here, through `alias Foo.Other`",
    )

    fun testANestedModuleBindsTheFirstSegment() = assertConflicts(
        Source(
            modules("One.Two") + module("MyApp.Web", modules("User"), "def g, do: {One.Two.name(), User.name()}"),
            "One.Two",
            "User.Four",
            "{One.Two" to "{User.Four",
        ),
        "10:One.Two: `User.Four` names MyApp.Web.User.Four here, through `defmodule User`",
    )

    fun testNothingBindsTheNewNameWhereAnotherModulesNestedNameBoundTheOldOne() = assertConflicts(
        Source(
            module("MyApp", modules("Accounts.Token"), "def g, do: Accounts.name()"),
            "MyApp.Accounts",
            "MyApp.Members",
            "do: Accounts.name" to "do: Members.name",
            declaring = modules("MyApp.Accounts"),
        ),
        "6:Accounts: `Members` doesn't name MyApp.Members here",
    )

    fun testABuiltInModulesName() = assertConflicts(
        thing("MyApp.String", "alias MyApp.Thing", "def g, do: {Thing.name(), String.upcase(\"a\")}"),
        "6:MyApp.Thing: `String` below would name MyApp.String",
    )

    fun testABuiltInModulesNameWrittenTwiceInASpec() = assertConflicts(
        thing(
            "MyApp.String",
            "alias MyApp.Thing",
            "@spec up(String.t()) :: String.t()",
            "def up(value), do: {Thing.name(), value}",
        ),
        "6:MyApp.Thing: `String` below would name MyApp.String",
    )

    fun testABuiltInModulesNameAndAMemberOfAGroup() = assertConflicts(
        Source(
            modules("MyApp.Thing", "MyApp.Other") +
                user("alias MyApp.{Thing, Other}", "def g, do: {Thing.name(), Other.name(), String.upcase(\"a\")}"),
            "MyApp.Thing",
            "MyApp.String",
            "{Thing" to "{String",
        ),
        "10:Thing: `String` below would name MyApp.String",
    )

    fun testABuiltInModulesNameInARemoteCallWithABang() = assertConflicts(
        thing("MyApp.Date", "alias MyApp.Thing", "def g, do: {Thing.name(), Date.new!(2026, 1, 1)}"),
        "6:MyApp.Thing: `Date` below would name MyApp.Date",
    )

    fun testABuiltInModulesNameInAQuote() = assertConflicts(
        thing(
            "MyApp.String",
            "alias MyApp.Thing",
            "defmacro up(value) do",
            "  quote do",
            "    {Thing.name(), String.upcase(unquote(value))}",
            "  end",
            "end",
        ),
        "6:MyApp.Thing: `String` below would name MyApp.String",
    )

    fun testANestedModuleTakesABuiltInModulesName() = assertConflicts(
        Source(
            module("Outer", modules("Thing"), "def g, do: {Thing.name(), String.upcase(\"a\")}"),
            "Thing",
            "String",
            "{Thing" to "{String",
        ),
        "2:Thing: `String` below would name Outer.String",
    )

    fun testANameThatStartsWithTheNewSegment() = assertConflicts(
        Source(
            modules("MyApp.Thing", "Repo.Sub") + user("alias MyApp.Thing", "def g, do: {Thing.name(), Repo.Sub.name()}"),
            "MyApp.Thing",
            "MyApp.Repo",
            "alias MyApp.Thing" to "alias MyApp.Repo",
            "{Thing" to "{Repo",
        ),
        "10:MyApp.Thing: `Repo.Sub` below would name MyApp.Repo.Sub",
    )

    fun testANameWithSpaceAroundItsDotsThatStartsWithTheNewSegment() = assertConflicts(
        Source(
            modules("MyApp.Thing", "Repo.Sub") + user("alias MyApp.Thing", "def g, do: {Thing.name(), Repo . Sub.name()}"),
            "MyApp.Thing",
            "MyApp.Repo",
            "alias MyApp.Thing" to "alias MyApp.Repo",
            "{Thing" to "{Repo",
        ),
        "10:MyApp.Thing: `Repo.Sub` below would name MyApp.Repo.Sub",
    )

    fun testAUseWithSpaceAroundItsDotsIsNoConflict() = assertConflicts(
        Source(
            modules("A.B.C") + user("alias A.B", "def g, do: {B . C.name(), A . B . C.name(), Elixir . A . B . C.name()}"),
            "A.B.C",
            "A.B.D",
            "{B . C" to "{B.D",
            " A . B . C" to " A.B.D",
            "Elixir . A.B.D" to "Elixir.A.B.D",
        ),
    )

    fun testABuiltInModulesNameAndNoAliasIsNoConflict() = assertConflicts(
        Source(
            modules("MyApp.Thing") + user("def g, do: {MyApp.Thing.name(), String.upcase(\"a\")}"),
            "MyApp.Thing",
            "MyApp.String",
            "{MyApp.Thing" to "{MyApp.String",
        ),
    )

    fun testABuiltInModulesNameAboveTheAliasIsNoConflict() = assertConflicts(
        thing("MyApp.String", "def f, do: String.upcase(\"a\")", "alias MyApp.Thing", "def g, do: {Thing.name(), f()}"),
    )

    fun testABuiltInModulesNameAndAnAsNameIsNoConflict() = assertConflicts(
        Source(
            modules("MyApp.Thing") + user("alias MyApp.Thing, as: T", "def g, do: {T.name(), String.upcase(\"a\")}"),
            "MyApp.Thing",
            "MyApp.String",
            "alias MyApp.Thing" to "alias MyApp.String",
        ),
    )

    fun testAnAliasInAnotherFunctionIsNoConflict() = assertConflicts(
        Source(
            modules("One.Two.Three", "One.Four") + user(
                "def f do",
                "  alias One.Four",
                "  Four.name()",
                "end",
                "",
                "def g do",
                "  alias One.Two.Three",
                "  Three.name()",
                "end",
            ),
            "One.Two.Three",
            "Other.Four",
            "alias One.Two.Three" to "alias Other.Four",
            " Three.name" to " Four.name",
        ),
    )

    fun testAFunctionsOwnAliasOverTheModulesIsNoConflict() = assertConflicts(
        Source(
            modules("One.Two.Three", "One.Four") + user(
                "alias One.Four",
                "",
                "def f, do: Four.name()",
                "",
                "def g do",
                "  alias One.Two.Three",
                "  Three.name()",
                "end",
            ),
            "One.Two.Three",
            "Other.Four",
            "alias One.Two.Three" to "alias Other.Four",
            " Three.name" to " Four.name",
        ),
    )

    fun testOnlyTheModuleWithTheClashHasTheConflict() = assertConflicts(
        Source(
            modules("One.Two.Three", "One.Four") +
                module("Clear", "alias One.Two.Three", "def g, do: {Three.name()}") +
                user("alias One.Two.Three", "alias One.Four", "def g, do: {Three.name(), Four.name()}"),
            "One.Two.Three",
            "Other.Four",
            "alias One.Two.Three" to "alias Other.Four",
            "{Three" to "{Four",
        ),
        "17:Three: `Four` names One.Four here, through `alias One.Four`",
    )

    fun testANestedModuleToADottedName() = assertConflicts(
        Source(
            module("Outer", modules("Inner"), "def g, do: {Inner.name(), Outer.Inner.name()}"),
            "Inner",
            "Deep.Fresh",
            "{Inner" to "{Fresh",
            "Outer.Inner" to "Outer.Deep.Fresh",
        ),
        "6:Inner: `Fresh` doesn't name Outer.Deep.Fresh here",
    )

    fun testAModuleMadeInAnotherModuleNamedByItsFullNameIsNoConflict() = assertConflicts(
        Source(
            module("Outer", CREATED) + user("def g, do: One.Thing.name()"),
            "One.Thing",
            "Other.Fresh",
            "do: One.Thing" to "do: Other.Fresh",
        ),
    )

    fun testAModuleMadeInAnotherModuleNamedThroughItsAliasIsNoConflict() = assertConflicts(
        Source(
            module("Outer", CREATED) + user("alias One.Thing", "def g, do: Thing.name()"),
            "One.Thing",
            "Other.Fresh",
            "alias One.Thing" to "alias Other.Fresh",
            "do: Thing" to "do: Fresh",
        ),
    )

    fun testAModuleMadeInAnotherModuleNamedThroughAGroupIsNoConflict() = assertConflicts(
        Source(
            module("Outer", CREATED) + user("alias One.{Thing}", "def g, do: Thing.name()"),
            "One.Thing",
            "One.Fresh",
            "{Thing}" to "{Fresh}",
            "do: Thing" to "do: Fresh",
        ),
    )

    fun testAModuleMadeInAnotherModuleNamedThroughAnAliasOfItsFirstSegmentIsNoConflict() = assertConflicts(
        Source(
            module("Outer", CREATED) + user("alias One", "def g, do: One.Thing.name()"),
            "One.Thing",
            "Other.Fresh",
            "do: One.Thing" to "do: Other.Fresh",
        ),
    )

    fun testAModuleMadeInAnotherModuleNamedInsideThatModuleIsNoConflict() = assertConflicts(
        Source(
            module("Outer", CREATED, "def g, do: One.Thing.name()"),
            "One.Thing",
            "Other.Fresh",
            "do: One.Thing" to "do: Other.Fresh",
        ),
    )

    fun testANameThatAUseAliasesIsNoConflict() = assertConflicts(
        Source(
            modules("MyApp.Accounts") +
                module("Web", "defmacro __using__(_) do", "  quote do", "    alias MyApp.Accounts", "  end", "end") +
                user("use Web", "", "def g, do: Accounts.name()"),
            "MyApp.Accounts",
            "MyApp.Members",
            "alias MyApp.Accounts" to "alias MyApp.Members",
            "do: Accounts" to "do: Members",
        ),
    )

    fun testARootedNameOfAnotherModuleIsLeft() = assertConflicts(
        Source(
            modules("MyApp.Repo", "Repo") + user("alias MyApp.Repo", "def g, do: {Repo.name(), Elixir.Repo.name()}"),
            "MyApp.Repo",
            "MyApp.Store",
            "alias MyApp.Repo" to "alias MyApp.Store",
            "{Repo" to "{Store",
        ),
    )

    fun testAnImportBindsNoName() = assertConflicts(
        Source(
            modules("MyApp.Repo", "Repo") + user("import MyApp.Repo", "def g, do: {name(), Repo.name()}"),
            "MyApp.Repo",
            "MyApp.Store",
            "import MyApp.Repo" to "import MyApp.Store",
        ),
    )

    fun testAnAliasedProtocolOfANestedImplementation() = assertConflicts(
        Source(
            "defprotocol MyApp.Size do\n  def name(term)\nend\n\n" +
                user(
                    "alias MyApp.Size",
                    "",
                    "defimpl Size, for: Integer do",
                    "  def name(_), do: __MODULE__",
                    "end",
                    "",
                    "def g, do: Size.name(1)",
                ),
            "MyApp.Size",
            "MyApp.Extent",
            "alias MyApp.Size" to "alias MyApp.Extent",
            "defimpl Size" to "defimpl Extent",
            "do: Size" to "do: Extent",
        ),
    )

    fun testAFullNameOfAModuleThatKeepsItsNameHasAnAliasedFirstSegment() = assertConflicts(
        Source(
            modules("MyApp.Accounts", "MyApp.Accounts.User", "Other.MyApp") +
                user("alias MyApp.Accounts", "alias Other.MyApp", "def g, do: {Accounts.name(), Accounts.User.name(), MyApp.name()}"),
            "MyApp.Accounts",
            "MyApp.Members",
            "alias MyApp.Accounts" to "alias MyApp.Members",
            "{Accounts" to "{Members",
            " Accounts.User" to " MyApp.Accounts.User",
        ),
        "16:Accounts.User: `MyApp.Accounts.User` names Other.MyApp.Accounts.User here, through `alias Other.MyApp`",
    )

    fun testAFullNameOfAModuleThatKeepsItsNameStartsWithAnAsName() = assertConflicts(
        Source(
            modules("MyApp.Accounts", "MyApp.Accounts.User", "Other") +
                user("alias MyApp.Accounts", "alias Other, as: MyApp", "def g, do: {Accounts.name(), Accounts.User.name(), MyApp.name()}"),
            "MyApp.Accounts",
            "MyApp.Members",
            "alias MyApp.Accounts" to "alias MyApp.Members",
            "{Accounts" to "{Members",
            " Accounts.User" to " MyApp.Accounts.User",
        ),
        "16:Accounts.User: `MyApp.Accounts.User` names Other.Accounts.User here, through `alias Other, as: MyApp`",
    )

    fun testNothingBindsTheNewHeadOfAModuleThatMoves() = assertConflicts(
        Source(
            module("MyApp", modules("Accounts.Token"), "def g, do: Accounts.User.name()"),
            "MyApp.Accounts",
            "MyApp.Members",
            "do: Accounts.User" to "do: Members.User",
            declaring = module("MyApp.Accounts", modules("User")),
        ),
        "6:Accounts.User: `Members.User` doesn't name MyApp.Members.User here",
    )

    fun testAModuleThatKeepsItsNameIsNoConflict() = assertConflicts(
        Source(
            modules("MyApp.Accounts", "MyApp.Accounts.User") + user("alias MyApp.Accounts", "def g, do: Accounts.User.name()"),
            "MyApp.Accounts",
            "MyApp.Members",
            "alias MyApp.Accounts" to "alias MyApp.Members",
            "do: Accounts.User" to "do: MyApp.Accounts.User",
        ),
    )

    fun testAModuleThatMovesIsNoConflict() = assertConflicts(
        Source(
            module("MyApp.Accounts", modules("User")) + user("alias MyApp.Accounts", "def g, do: Accounts.User.name()"),
            "MyApp.Accounts",
            "MyApp.Members",
            "alias MyApp.Accounts" to "alias MyApp.Members",
            "do: Accounts.User" to "do: Members.User",
        ),
    )

    fun testAGroupsBaseWrittenInFullIsNoConflict() = assertConflicts(
        Source(
            modules("MyApp.Accounts", "MyApp.Accounts.User") +
                user("alias MyApp.Accounts", "alias Accounts.{User}", "def g, do: {Accounts.name(), User.name()}"),
            "MyApp.Accounts",
            "MyApp.Members",
            "alias MyApp.Accounts" to "alias MyApp.Members",
            "alias Accounts.{" to "alias MyApp.Accounts.{",
            "{Accounts" to "{Members",
        ),
    )

    fun testTheSameLastSegmentIsNoConflict() = assertConflicts(
        Source(
            module("MyApp.Accounts", modules("Token")) + modules("MyApp.Accounts.User") +
                user("alias MyApp.Accounts", "def g, do: {Accounts.Token.name(), Accounts.User.name()}"),
            "MyApp.Accounts",
            "Lib.Accounts",
            "alias MyApp.Accounts" to "alias Lib.Accounts",
            " Accounts.User" to " MyApp.Accounts.User",
        ),
    )

    /**
     * Rename of [source]'s module warns of [conflicts] alone, each a line of the file, the usage there and what is said, and
     * writes [source]'s text.
     */
    private fun assertConflicts(source: Source, vararg conflicts: String) {
        val answers = offAndOn(source) { (myFixture.renameConflictsAtCaret(source.new) + renamed(source)).joinToString("\n") }

        val expected = (conflicts.map { "$USAGES:$it" } + expected(source)).joinToString("\n")
        assertEquals("$expected\n---\n$expected", answers.joinToString("\n---\n"))
    }

    private companion object {
        /** The module that names the others, with the lines of [body]. */
        fun user(vararg body: String): String = module("User", *body)

        /** The module `One.Thing`, wherever this is written. */
        const val CREATED = "Module.create(One.Thing, quote(do: def(name, do: :ok)), __ENV__)\n"

        /** `MyApp.Thing`, named through its alias by a [user] of [body], renamed to [new]. */
        fun thing(new: String, vararg body: String): Source =
            Source(
                modules("MyApp.Thing") + user(*body),
                "MyApp.Thing",
                new,
                "alias MyApp.Thing" to "alias $new",
                "{Thing" to "{${new.substringAfterLast('.')}",
            )
    }
}
