package org.elixir_lang.model.psi.module

import org.elixir_lang.code_insight.renamePreviewHeadingsAtCaret
import org.elixir_lang.code_insight.usageViewUsagesAtCaret
import org.elixir_lang.junit.read
import org.elixir_lang.model.psi.describeRange

/**
 * Rename of a module keeps each name written under it naming the module it named: by its old name where that module has a
 * `defmodule` of its own, and by its new one where it is written inside the module renamed.
 */
class ModuleChildRenameTest : ModuleRenameTestCase() {
    fun testAModuleOfItsOwnUnderAPlainAlias() = assertWritten(
        accounts(
            OWN + caller("alias MyApp.Accounts", "def g, do: Accounts.User.name()"),
            ALIAS,
            "do: Accounts.User" to "do: MyApp.Accounts.User",
        ),
        accounts(
            OWN + caller("alias MyApp.{Accounts}", "def g, do: Accounts.User.name()"),
            "{Accounts}" to "{Members}",
            "do: Accounts.User" to "do: MyApp.Accounts.User",
        ),
        accounts(
            ACCOUNTS + module("MyApp.Accounts.User", "@type t :: atom") +
                caller("alias MyApp.Accounts", "@spec g() :: Accounts.User.t()", "def g, do: :ok"),
            ALIAS,
            ":: Accounts.User" to ":: MyApp.Accounts.User",
        ),
        accounts(
            ACCOUNTS + module("MyApp.Accounts.User", "defstruct [:id]") +
                caller("alias MyApp.Accounts", "def g, do: match?(%Accounts.User{}, struct(Accounts.User, id: 1))"),
            ALIAS,
            "%Accounts.User" to "%MyApp.Accounts.User",
            "(Accounts.User" to "(MyApp.Accounts.User",
        ),
        accounts(
            OWN + "defprotocol Size do\n  def size(term)\nend\n\n" +
                caller("alias MyApp.Accounts", "", "defimpl Size, for: Accounts.User do", "  def size(_), do: 1", "end"),
            ALIAS,
            "for: Accounts.User" to "for: MyApp.Accounts.User",
        ),
        accounts(
            OWN + modules("MyApp.Accounts.User.Token") +
                caller("alias MyApp.Accounts", "def g, do: Accounts.User.Token.name()"),
            ALIAS,
            "do: Accounts.User" to "do: MyApp.Accounts.User",
        ),
    )

    fun testAModuleOfItsOwnInAnotherAlias() = assertWritten(
        accounts(
            OWN + caller("alias MyApp.Accounts", "alias Accounts.User", "def g, do: User.name()"),
            ALIAS,
            "alias Accounts.User" to "alias MyApp.Accounts.User",
        ),
        accounts(
            OWN + caller("alias MyApp.Accounts", "alias Accounts.User, as: U", "def g, do: U.name()"),
            ALIAS,
            "alias Accounts.User" to "alias MyApp.Accounts.User",
        ),
    )

    fun testAModuleOfItsOwnUnderAnAsName() = assertWritten(
        accounts(
            OWN + caller("alias MyApp.Accounts, as: Acc", "def g, do: Acc.User.name()"),
            AS_ALIAS,
            "Acc.User" to "MyApp.Accounts.User",
        ),
        accounts(
            OWN + caller("alias MyApp.Accounts, as: Acc", "alias Acc.User", "def g, do: User.name()"),
            AS_ALIAS,
            "Acc.User" to "MyApp.Accounts.User",
        ),
        accounts(
            OWN + caller("alias MyApp.Accounts", "alias Accounts, as: A", "def g, do: A.User.name()"),
            ALIAS,
            "alias Accounts," to "alias Members,",
            "A.User" to "MyApp.Accounts.User",
        ),
        accounts(
            OWN + caller("alias MyApp.Accounts, as: Acc", "alias Acc.{User}", "def g, do: User.name()"),
            AS_ALIAS,
            "Acc.{User}" to "MyApp.Accounts.{User}",
        ),
        accounts(
            USER + module("MyApp.Accounts", "alias __MODULE__, as: Acc", "def g, do: Acc.User.name()"),
            "Acc.User" to "MyApp.Accounts.User",
        ),
    )

    fun testAModuleOfItsOwnInAGroup() = assertWritten(
        accounts(OWN + caller("alias MyApp.Accounts.{User}", "def g, do: User.name()")),
        accounts(USER + module("MyApp.Accounts", "alias MyApp.Accounts.{User}", "def g, do: User.name()")),
        accounts(
            OWN + caller("alias MyApp.Accounts", "alias Accounts.{User}", "def g, do: {Accounts.name(), User.name()}"),
            ALIAS,
            "alias Accounts.{" to "alias MyApp.Accounts.{",
            "{Accounts.name" to "{Members.name",
        ),
        accounts(
            ACCOUNTS + modules("MyApp.Accounts.Deep.Token") +
                caller("alias MyApp.Accounts", "alias Accounts.Deep.{Token}", "def g, do: Token.name()"),
            ALIAS,
            "alias Accounts.Deep" to "alias MyApp.Accounts.Deep",
        ),
        accounts(OWN + caller("alias MyApp.Accounts.{User, Missing}", "def g, do: {User.name(), Missing}")),
    )

    fun testAModuleOfItsOwnFromTheCurrentModule() = assertWritten(
        accounts(
            USER + module("MyApp.Accounts", "def g, do: __MODULE__.User.name()"),
            "__MODULE__.User" to "MyApp.Accounts.User",
        ),
        accounts(
            USER + module("MyApp.Accounts", "alias __MODULE__.User", "def g, do: User.name()"),
            "__MODULE__.User" to "MyApp.Accounts.User",
        ),
        accounts(
            USER + module("MyApp.Accounts", "alias __MODULE__.{User}", "def g, do: User.name()"),
            "__MODULE__.{User}" to "MyApp.Accounts.{User}",
        ),
    )

    /** In a `quote`, `__MODULE__` is the module of the macro's caller, which a rename leaves. An `unquote` runs in the macro. */
    fun testAModuleOfItsOwnFromTheCurrentModuleOfAQuote() = assertWritten(
        accounts(USER + quoting("__MODULE__.User.name()")),
        accounts(USER + quoting("alias __MODULE__.User", "User.name()")),
        accounts(USER + quoting("alias __MODULE__.{User}", "User.name()")),
        accounts(USER + quoting("alias __MODULE__, as: Acc", "Acc.User.name()")),
        accounts(
            USER + quoting("{__MODULE__.User.name(), unquote(__MODULE__.User).name()}"),
            "unquote(__MODULE__.User)" to "unquote(MyApp.Accounts.User)",
        ),
        Source(
            USER + quoting("{__MODULE__.User.name(), MyApp.Accounts.User.name()}"),
            "MyApp.Accounts.User",
            "MyApp.Accounts.Member",
            " MyApp.Accounts.User.name" to " MyApp.Accounts.Member.name",
        ),
    )

    fun testANestedModule() = assertWritten(
        accounts(
            NESTED + caller("alias MyApp.Accounts", "def g, do: Accounts.User.name()"),
            ALIAS,
            "do: Accounts.User" to "do: Members.User",
        ),
        accounts(
            NESTED + caller("alias MyApp.{Accounts}", "def g, do: Accounts.User.name()"),
            "{Accounts}" to "{Members}",
            "do: Accounts.User" to "do: Members.User",
        ),
        accounts(
            NESTED + caller("alias MyApp.Accounts", "alias Accounts.User", "def g, do: User.name()"),
            ALIAS,
            "alias Accounts.User" to "alias Members.User",
        ),
        accounts(
            NESTED + caller("alias MyApp.Accounts.User", "def g, do: User.name()"),
            "alias MyApp.Accounts.User" to "alias MyApp.Members.User",
        ),
        accounts(
            NESTED + caller("def g, do: MyApp.Accounts.User.name()"),
            "do: MyApp.Accounts.User" to "do: MyApp.Members.User",
        ),
        accounts(
            module("MyApp.Accounts", modules("User"), "def g, do: MyApp.Accounts.User.name()"),
            "do: MyApp.Accounts.User" to "do: MyApp.Members.User",
        ),
        accounts(
            module("MyApp.Accounts", module("Deep", modules("Token"))) +
                caller("alias MyApp.Accounts", "alias Accounts.Deep.{Token}", "def g, do: Token.name()"),
            ALIAS,
            "alias Accounts.Deep" to "alias Members.Deep",
        ),
        accounts(
            module("MyApp.Accounts", modules("Deep.Token")) +
                caller("alias MyApp.Accounts", "alias Accounts.Deep.{Token}", "def g, do: Token.name()"),
            ALIAS,
            "alias Accounts.Deep" to "alias Members.Deep",
        ),
        accounts(
            module("MyApp.Accounts", module("User", "@type t :: atom")) +
                caller("alias MyApp.Accounts", "@spec g() :: Accounts.User.t()", "def g, do: :ok"),
            ALIAS,
            ":: Accounts.User" to ":: Members.User",
        ),
    )

    /** No `alias` binds `Elixir.foo.Inner` a name: the nested `defmodule` does. */
    fun testAModuleNestedUnderOneInAnAtomNamedModule() = assertWritten(
        Source(
            module(":foo", module("Inner", modules("Sub")), "def g, do: Inner.Sub.name()"),
            "Inner",
            "Fresh",
            "do: Inner.Sub" to "do: Fresh.Sub",
        ),
    )

    fun testOneModuleOfItsOwnAndOneNested() = assertWritten(
        accounts(
            NESTED_TOKEN + USER + caller(
                "alias MyApp.Accounts",
                "",
                "defmacro g do",
                "  quote do",
                "    {Accounts.User.name(), Accounts.Token.name()}",
                "  end",
                "end",
            ),
            ALIAS,
            "{Accounts.User" to "{MyApp.Accounts.User",
            " Accounts.Token" to " Members.Token",
        ),
        accounts(
            NESTED_TOKEN + USER +
                caller("alias MyApp.{Accounts.User, Accounts.Token}", "def g, do: {User.name(), Token.name()}"),
            " Accounts.Token" to " Members.Token",
        ),
        accounts(
            ACCOUNTS + module("MyApp.Accounts.User", modules("Token")) +
                caller("alias MyApp.Accounts", "alias Accounts.User", "def g, do: {User.Token.name(), Accounts.User.Token.name()}"),
            ALIAS,
            "alias Accounts.User" to "alias MyApp.Accounts.User",
            " Accounts.User.Token" to " MyApp.Accounts.User.Token",
        ),
    )

    fun testThroughAnAliasOfTheModuleAboveIt() {
        val source = module("MyApp.Deep.Accounts", modules("Token")) + modules("MyApp.Deep.Accounts.User") +
            caller("alias MyApp.Deep", "def g, do: {Deep.Accounts.Token.name(), Deep.Accounts.User.name()}")

        assertWritten(
            Source(
                source,
                "MyApp.Deep.Accounts",
                "MyApp.Deep.Members",
                "{Deep.Accounts.Token" to "{Deep.Members.Token",
            ),
            Source(
                source,
                "MyApp.Deep.Accounts",
                "Other.Members",
                "{Deep.Accounts.Token" to "{Other.Members.Token",
            ),
        )
    }

    fun testOtherNewNames() = assertWritten(
        Source(
            NESTED_TOKEN + caller(
                "alias MyApp.Accounts",
                "def g, do: {Accounts.Token.name(), MyApp.Accounts.Token.name(), Elixir.MyApp.Accounts.Token.name()}",
            ),
            "MyApp.Accounts",
            "Lib.Members",
            "alias MyApp.Accounts" to "alias Lib.Members",
            "{Accounts.Token" to "{Members.Token",
            "MyApp.Accounts.Token" to "Lib.Members.Token",
        ),
        Source(
            NESTED_TOKEN + USER + caller("alias MyApp.Accounts", "def g, do: {Accounts.Token.name(), Accounts.User.name()}"),
            "MyApp.Accounts",
            "Lib.Accounts",
            "alias MyApp.Accounts" to "alias Lib.Accounts",
            " Accounts.User" to " MyApp.Accounts.User",
        ),
        Source(
            OWN + caller("alias MyApp.Accounts", "def g, do: Accounts.User.name()"),
            "MyApp.Accounts",
            "People",
            "alias MyApp.Accounts" to "alias People",
            "do: Accounts.User" to "do: MyApp.Accounts.User",
        ),
    )

    fun testATopLevelModuleAndANestedOne() = assertWritten(
        Source(
            module("Accounts", modules("User")) + modules("Accounts.Token") +
                caller("def g, do: {Accounts.User.name(), Accounts.Token.name()}"),
            "Accounts",
            "Members",
            "{Accounts.User" to "{Members.User",
        ),
        Source(
            module(
                "MyApp",
                module("Accounts", modules("User")),
                modules("Accounts.Token"),
                "def g, do: Accounts.User.name()",
            ),
            "Accounts",
            "Members",
            "do: Accounts.User" to "do: Members.User",
        ),
    )

    fun testANameWithSpaceAroundItsDots() = assertWritten(
        accounts(
            OWN + caller("alias MyApp.Accounts", "def g, do: Accounts . User.name()"),
            ALIAS,
            "do: Accounts . User" to "do: MyApp.Accounts.User",
        ),
        accounts(
            NESTED + caller("alias MyApp.Accounts", "def g, do: Accounts .\n  User.name()"),
            ALIAS,
            "do: Accounts .\n    User" to "do: Members.User",
        ),
        accounts(
            NESTED + caller("def g, do: Elixir . MyApp . Accounts . User.name()"),
            "do: Elixir . MyApp . Accounts . User" to "do: Elixir.MyApp.Members.User",
        ),
        accounts(
            USER + module("MyApp.Accounts", "def g, do: __MODULE__ . User.name()"),
            "__MODULE__ . User" to "MyApp.Accounts.User",
        ),
        accounts(
            ACCOUNTS + modules("MyApp.Accounts.Deep.Token") +
                caller("alias MyApp.Accounts", "alias Accounts . Deep.{Token}", "def g, do: Token.name()"),
            ALIAS,
            "alias Accounts . Deep" to "alias MyApp.Accounts.Deep",
        ),
    )

    fun testANameWithItsFirstAliasInParentheses() = assertWritten(
        accounts(
            OWN + caller("alias MyApp.Accounts", "def g, do: {Accounts.User.name(), (Accounts).User.name(), ((Accounts)).User.name()}"),
            ALIAS,
            "{Accounts.User" to "{MyApp.Accounts.User",
            " (Accounts).User" to " MyApp.Accounts.User",
            " ((Accounts)).User" to " MyApp.Accounts.User",
        ),
        accounts(
            NESTED + caller("alias MyApp.Accounts", "def g, do: {Accounts.User.name(), (Accounts).User.name(), ((Accounts)).User.name()}"),
            ALIAS,
            "{Accounts.User" to "{Members.User",
            " (Accounts).User" to " Members.User",
            " ((Accounts)).User" to " Members.User",
        ),
    )

    /** `Elixir.User` of `alias MyApp.{Elixir.User}` is `MyApp.Elixir.User`: a member is read under its group's base. */
    fun testAGroupsMemberIsNeverWrittenFromElixir() {
        val inside = module("MyApp.Elixir.User", modules("Token")) +
            caller("alias MyApp.{Elixir.User, Elixir.User.Token}", "def g, do: {User.name(), Token.name()}")

        assertWritten(
            Source(
                inside,
                "MyApp.Elixir.User",
                "MyApp.Elixir.Member",
                "{Elixir.User, Elixir.User.Token}" to "{Elixir.Member, Elixir.Member.Token}",
                "{User.name" to "{Member.name",
            ),
            Source(
                inside,
                "MyApp.Elixir.User",
                "MyApp.Member",
                "{Elixir.User, Elixir.User.Token}" to "{Member, Member.Token}",
                "{User.name" to "{Member.name",
            ),
            Source(
                module("Accounts", modules("Token")) +
                    caller("alias Elixir.{Accounts, Accounts.Token}", "def g, do: {Accounts.name(), Token.name()}"),
                "Accounts",
                "Members",
                "{Accounts, Accounts.Token}" to "{Members, Members.Token}",
                "{Accounts.name" to "{Members.name",
            ),
        )
    }

    fun testNamesThatStillReachTheirModule() = assertWritten(
        accounts(OWN + caller("def g, do: MyApp.Accounts.User.name()")),
        accounts(OWN + caller("alias MyApp.Accounts.User", "def g, do: User.name()")),
        accounts(ACCOUNTS + module("MyApp.Accounts.User", "def g, do: MyApp.Accounts.User")),
        accounts(NESTED + caller("alias MyApp.Accounts, as: Acc", "def g, do: Acc.User.name()"), AS_ALIAS),
        accounts(NESTED + caller("alias MyApp.Accounts, as: Acc", "alias Acc.{User}", "def g, do: User.name()"), AS_ALIAS),
        accounts(module("MyApp.Accounts", modules("User"), "def g, do: __MODULE__.User.name()")),
        accounts(
            NESTED + caller("alias MyApp.Accounts", "alias Accounts.{User}", "def g, do: User.name()"),
            ALIAS,
            "alias Accounts.{" to "alias Members.{",
        ),
        accounts(
            NESTED + caller("alias MyApp.Accounts.{User}", "def g, do: User.name()"),
            "alias MyApp.Accounts" to "alias MyApp.Members",
        ),
        accounts(
            ACCOUNTS + module(
                "Rows",
                "defmacro row do",
                "  name = Module.concat(__CALLER__.module, \"Row\")",
                "",
                "  quote do",
                "    defmodule unquote(name) do",
                "      def name, do: __MODULE__",
                "    end",
                "  end",
                "end",
            ) + module("MyApp.Accounts.Schema", "require Rows", "Rows.row()") + caller("alias MyApp.Accounts.Schema.{Row}", "def g, do: Row.name()"),
        ),
    )

    fun testThePreviewAndFindUsages() {
        val own = accounts(OWN + caller("alias MyApp.Accounts", "def g, do: Accounts.User.name()"))
        val nested = accounts(NESTED + caller("alias MyApp.Accounts", "def g, do: Accounts.User.name()"))
        val group = accounts(OWN + caller("alias MyApp.Accounts.{User}", "def g, do: User.name()"))

        // The lines of the `alias` and of the name under it.
        assertEquals(
            twice(listOf(10 to "Module reference", 11 to "Module that keeps its name")),
            offAndOn(own) { headings() },
        )
        assertEquals(
            twice(listOf(10 to "Module reference", 11 to "Module reference")),
            offAndOn(nested) { headings() },
        )
        // The `alias`'s name and the module's own `__MODULE__`.
        val listed = twice(listOf("usages.ex:10:MyApp.Accounts", "usages.ex:2:__MODULE__"))
        assertEquals(listed, offAndOn(own, ::usages))
        assertEquals(listed, offAndOn(nested, ::usages))
        assertEquals(listed, offAndOn(group, ::usages))
    }

    private fun headings(): List<Pair<Int, String?>> =
        myFixture.renamePreviewHeadingsAtCaret().filter { (line, _) -> line in 10..11 }.sortedBy { (line, _) -> line }

    private fun usages(): List<String> {
        val usages = myFixture.usageViewUsagesAtCaret(project)

        return read { usages.map { (file, range) -> describeRange(file, range) } }.sorted()
    }

    private fun <T> twice(answer: T): List<T> = listOf(answer, answer)

    /** Rename of each of [sources]' module writes its text, whatever "Run the expander" is; every one that doesn't is told. */
    private fun assertWritten(vararg sources: Source) {
        val differences = sources.flatMap { source ->
            val expected = expected(source)

            listOf("off", "on").zip(offAndOn(source) { renamed(source) })
                .filter { (_, actual) -> actual != expected }
                .map { (setting, actual) -> "== $setting, expected:\n${expected.trimEnd()}\n-- was:\n${actual.trimEnd()}\n" }
        }

        assertEquals("", differences.joinToString("\n"))
    }

    private companion object {
        val ACCOUNTS = modules("MyApp.Accounts")
        val USER = modules("MyApp.Accounts.User")

        /** `MyApp.Accounts` and `MyApp.Accounts.User`, each with its own `defmodule`. */
        val OWN = ACCOUNTS + USER

        /** `MyApp.Accounts`, which holds `defmodule User`, in as many lines as [OWN]. */
        val NESTED = module("MyApp.Accounts", "def name, do: __MODULE__", "", modules("User"))
        val NESTED_TOKEN = module("MyApp.Accounts", modules("Token"))

        val ALIAS = "alias MyApp.Accounts\n" to "alias MyApp.Members\n"
        val AS_ALIAS = "alias MyApp.Accounts, as: Acc" to "alias MyApp.Members, as: Acc"

        /** The module that names the others, with the lines of [body]. */
        fun caller(vararg body: String): String = module("Caller", *body)

        /** `MyApp.Accounts` with a macro that quotes the lines of [code]. */
        fun quoting(vararg code: String): String =
            module("MyApp.Accounts", "defmacro g do\n  quote do\n${code.joinToString("\n").prependIndent("    ")}\n  end\nend")

        /** [text], in which `MyApp.Accounts` is renamed to `MyApp.Members`. */
        fun accounts(text: String, vararg written: Pair<String, String>): Source =
            Source(text, "MyApp.Accounts", "MyApp.Members", *written)
    }
}
