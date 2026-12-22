package org.elixir_lang.model.psi.alias

import com.intellij.ide.impl.HeadlessDataManager
import com.intellij.refactoring.rename.api.RenameValidationResult
import org.elixir_lang.PlatformTestCase
import org.elixir_lang.code_insight.destinationLine
import org.elixir_lang.code_insight.gotoDeclarationTargetsAtCaret
import org.elixir_lang.code_insight.lineAt
import org.elixir_lang.code_insight.renameTargetAtCaret
import org.elixir_lang.code_insight.renameTargetsAtCaret
import org.elixir_lang.code_insight.usageViewUsagesAtCaret

/**
 * `alias X, as: R` and `require X, as: R` declare the name `R` where `as:` writes it: a use of `R` goes there, Find
 * Usages lists the uses the `as:` binds, and Rename renames them together.
 */
@Suppress("UnstableApiUsage")
class AliasLocalTest : PlatformTestCase() {
    override fun setUp() {
        super.setUp()
        HeadlessDataManager.fallbackToProductionDataManager(myFixture.testRootDisposable)
    }

    fun testACallQualifierTargetsTheAs() = assertTargets(listOf(AS_R), user("def g, do: <caret>R.f()"))

    fun testAStructTargetsTheAs() = assertTargets(listOf(AS_R), user("def g, do: %<caret>R{}"))

    /** A `use` before the `alias` leaves the module unknown, not which `as:` binds `R`. */
    fun testAUseAfterAUseBeforeTheAsTargetsTheAs() =
        assertTargets(listOf("10:alias Foo.Bar, as: R"), user("def g, do: <caret>R.f()", directive = "use GenServer\n  alias Foo.Bar, as: R"))

    fun testABareUseTargetsTheAs() = assertTargets(listOf(AS_R), user("def g, do: <caret>R"))

    /** `BitString`, the pseudo-module of `defimpl ... for: BitString`, is the name `as:` gives where it gives it. */
    fun testAUseOfBitStringAnAsGivesTargetsTheAs() =
        assertTargets(
            listOf("9:alias Foo.Bar, as: BitString"),
            user("def g, do: <caret>BitString.f()", directive = "alias Foo.Bar, as: BitString"),
        )

    fun testTheHeadOfANestedNameTargetsTheAs() = assertTargets(listOf(AS_R), user("def g, do: <caret>R.Sub.h()"))

    fun testTheWholeNestedNameTargetsTheModule() =
        assertTargets(listOf("5:defmodule Foo.Bar.Sub do"), user("def g, do: R.S<caret>ub.h()"))

    fun testAUseOfARequireAsTargetsTheAs() =
        assertTargets(listOf("9:require Foo.Bar, as: R"), user("def g, do: <caret>R.f()", directive = "require Foo.Bar, as: R"))

    fun testAUseAfterARebindingTargetsTheLaterAs() =
        assertTargets(
            listOf("10:alias Foo.Bar.Sub, as: R"),
            user("def g, do: <caret>R.h()", directive = "alias Foo.Bar, as: R\n  alias Foo.Bar.Sub, as: R"),
        )

    /** `alias Foo.Bar` binds `Bar` with no `as:`, so `Bar` stays the module's name. */
    fun testAUseOfAnImplicitAliasTargetsTheModule() =
        assertTargets(listOf("1:defmodule Foo.Bar do"), user("def g, do: <caret>Bar.f()", directive = "alias Foo.Bar"))

    fun testFindUsagesFromTheAsListsItsUses() =
        assertEquals(USES, usageLines(user(USE_LINES, directive = "alias Foo.Bar, as: <caret>R")))

    fun testFindUsagesFromAUseListsTheUses() =
        assertEquals(USES, usageLines(user(USE_LINES.replaceFirst("R.f()", "<caret>R.f()"))))

    /** A member of `Base.{...}` is read under `Base`, so its `R` is `Base.R`, no use of the `as:`. */
    fun testFindUsagesFromTheAsDoesNotListAGroupMembersHead() =
        assertEquals(listOf("12:R"), usageLines(user("def g, do: R.f()", directive = "alias Foo.Bar, as: <caret>R\n  alias Base.{R.Sub}")))

    fun testRenameFromTheAsLeavesAGroupMembersHead() {
        myFixture.configureByText("user.ex", user("def g, do: R.f()", directive = "alias Foo.Bar, as: <caret>R\n  alias Base.{R.Sub}"))

        myFixture.renameTargetAtCaret("S")

        assertEquals(user("def g, do: S.f()", directive = "alias Foo.Bar, as: S\n  alias Base.{R.Sub}"), myFixture.editor.document.text)
    }

    fun testRenameFromTheAsRenamesItsUses() =
        assertRenamed(user(USE_LINES, directive = "alias Foo.Bar, as: <caret>R"))

    fun testRenameFromTheAsAfterAUseRenamesItsUses() =
        assertRenamed(user(USE_LINES, directive = "use GenServer\n  alias Foo.Bar, as: <caret>R"), before = "use GenServer\n  ")

    fun testRenameFromAUseRenamesTheAsAndItsUses() =
        assertRenamed(user(USE_LINES.replaceFirst("R.f()", "<caret>R.f()")))

    /** `Elixir.BitString` is absolute, so it names the pseudo-module, not the `as:`. */
    fun testFindUsagesFromAnAsOfBitStringListsItsUses() =
        assertEquals(
            listOf("11:BitString", "12:BitString", "13:BitString", "14:BitString"),
            usageLines(
                user(
                    USE_LINES.replace("R", "BitString") + "\n  def l, do: Elixir.BitString",
                    directive = "alias Foo.Bar, as: <caret>BitString",
                ),
            ),
        )

    fun testRenameFromAnAsOfBitStringRenamesItsUses() =
        assertRenamed(user(USE_LINES.replace("R", "BitString"), directive = "alias Foo.Bar, as: <caret>BitString"))

    fun testRenameRefusesANameThatIsNotASimpleAlias() {
        myFixture.configureByText("user.ex", user("def g, do: <caret>R.f()"))

        val validator = myFixture.renameTargetsAtCaret().single().validator()

        assertNotSame("S.T is refused", RenameValidationResult.ok(), validator.validate("S.T"))
        assertNotSame("S x is refused", RenameValidationResult.ok(), validator.validate("S x"))
        assertNotSame("S-x is refused", RenameValidationResult.ok(), validator.validate("S-x"))
        assertSame("S is taken", RenameValidationResult.ok(), validator.validate("S"))
    }

    /** `as: Elixir` is the atom `Elixir`, which Elixir refuses as an alias. */
    fun testRenameRefusesElixir() {
        myFixture.configureByText("user.ex", user("def g, do: <caret>R.f()"))

        val validator = myFixture.renameTargetsAtCaret().single().validator()

        assertNotSame("Elixir is refused", RenameValidationResult.ok(), validator.validate("Elixir"))
    }

    /** `as: Elixir.S` gives `S`, but a use renamed to `Elixir.S` names the module `S`, so Rename refuses it. */
    fun testRenameRefusesARootedName() {
        myFixture.configureByText("user.ex", user("def g, do: <caret>R.f()"))

        val validator = myFixture.renameTargetsAtCaret().single().validator()

        assertNotSame("Elixir.S is refused", RenameValidationResult.ok(), validator.validate("Elixir.S"))
    }

    /** `R.Sub` after `alias Foo.Bar, as: R` names `Foo.Bar.Sub`, so Find Usages of that module lists it. */
    fun testFindUsagesOfANestedModuleListsItsNameThroughTheAs() =
        assertContainsElements(usageLines(user("def g, do: R.Sub.h()").replace(SUB, "defmodule Foo.Bar.S<caret>ub do")), "11:R.Sub")

    /** A rename of `Foo.Bar.Sub` renames `R.Sub` with it, and `R` stays the name `as:` gives. */
    fun testRenameOfANestedModuleRenamesItsNameThroughTheAs() {
        myFixture.configureByText("user.ex", user("def g, do: R.Sub.h()").replace(SUB, "defmodule Foo.Bar.S<caret>ub do"))

        myFixture.renameTargetAtCaret("Foo.Bar.Other")

        assertEquals(
            user("def g, do: R.Other.h()").replace(SUB, "defmodule Foo.Bar.Other do"),
            myFixture.editor.document.text,
        )
    }

    /** A rename of `Foo.Bar.Sub` out of `Foo.Bar` writes the new name in full where `R.Sub` was. */
    fun testRenameOfANestedModuleOutOfTheAsModuleWritesTheFullName() {
        myFixture.configureByText("user.ex", user("def g, do: R.Sub.h()").replace(SUB, "defmodule Foo.Bar.S<caret>ub do"))

        myFixture.renameTargetAtCaret("Baz.Other")

        assertEquals(
            user("def g, do: Baz.Other.h()").replace(SUB, "defmodule Baz.Other do"),
            myFixture.editor.document.text,
        )
    }

    /** `R.Sub` after `alias Foo.Bar, as: R` is `Foo.Bar.Sub`, so Find Usages of a module `R.Sub` doesn't list it. */
    fun testFindUsagesOfTheModuleTheNameSpellsDoesNotListItsNameThroughTheAs() =
        assertDoesntContain(
            usageLines("defmodule R.S<caret>ub do\n  def h, do: 2\nend\n" + user("def g, do: R.Sub.h()")),
            "14:R.Sub",
        )

    /** A rename of the module keeps the name `as:` gives it, and the uses that name. */
    fun testRenameOfTheModuleKeepsTheAsAndItsUses() = assertRenameOfTheModuleKeepsTheAsAndItsUses("")

    /** A `use` before the `alias` leaves the module unknown, but `Bar` is still the name `as:` gives it. */
    fun testRenameOfTheModuleKeepsTheAsAndItsUsesAfterAUse() =
        assertRenameOfTheModuleKeepsTheAsAndItsUses("use GenServer\n  ")

    /** Rename of `Foo.Bar` to `Foo.Baz` with `alias Foo.Bar, as: Bar` after [before] in `User` keeps `as: Bar` and `Bar.f()`. */
    private fun assertRenameOfTheModuleKeepsTheAsAndItsUses(before: String) {
        myFixture.configureByText(
            "user.ex",
            """
            defmodule Foo.B<caret>ar do
              def f, do: 1
            end

            defmodule User do
              ${before}alias Foo.Bar, as: Bar

              def g, do: Bar.f()
            end
            """.trimIndent(),
        )

        myFixture.renameTargetAtCaret("Foo.Baz")

        assertEquals(
            """
            defmodule Foo.Baz do
              def f, do: 1
            end

            defmodule User do
              ${before}alias Foo.Baz, as: Bar

              def g, do: Bar.f()
            end
            """.trimIndent(),
            myFixture.editor.document.text,
        )
    }

    /** Each place Go to Declaration lands from the caret of [text], as `line:text` of the line it lands on. */
    private fun assertTargets(expected: List<String>, text: String) {
        myFixture.configureByText("user.ex", text)

        val targets = myFixture.gotoDeclarationTargetsAtCaret().orEmpty().map { target ->
            target.destinationLine().let { "${it.number}:${it.text}" }
        }

        assertEquals(expected, targets)
    }

    /** Each row the usage view lists from the caret of [text] as `line:text`, the text being the row's range, sorted. */
    private fun usageLines(text: String): List<String> {
        myFixture.configureByText("user.ex", text)

        return myFixture.usageViewUsagesAtCaret(project).map { (file, range) ->
            "${lineAt(file, range.startOffset).number}:${range.substring(file.text)}"
        }.sorted()
    }

    /** Rename to `S` at the caret of [text], whose directive is after [before]. */
    private fun assertRenamed(text: String, before: String = "") {
        myFixture.configureByText("user.ex", text)

        myFixture.renameTargetAtCaret("S")

        assertEquals(
            user(USE_LINES.replace("R", "S"), directive = "${before}alias Foo.Bar, as: S"),
            myFixture.editor.document.text,
        )
    }

    private companion object {
        /** The line Go to Declaration lands on from a use of `R` that `alias Foo.Bar, as: R` binds. */
        const val AS_R = "9:alias Foo.Bar, as: R"

        const val SUB = "defmodule Foo.Bar.Sub do"

        /** Uses of `R` in `User`, one a line, on lines 11 to 14. */
        const val USE_LINES = "def g, do: R.f()\n  def h, do: %R{}\n  def i, do: R.Sub.h()\n  def j, do: R"

        val USES = listOf("11:R", "12:R", "13:R", "14:R")

        /**
         * `Foo.Bar` and `Foo.Bar.Sub`, then `User` with [directive] on line 9 and [body] from line 11, then `Other`, whose
         * `R` no `as:` binds.
         */
        fun user(body: String, directive: String = "alias Foo.Bar, as: R"): String =
            """
            |defmodule Foo.Bar do
            |  defstruct [:a]
            |  def f, do: 1
            |end
            |defmodule Foo.Bar.Sub do
            |  def h, do: 1
            |end
            |defmodule User do
            |  $directive
            |
            |  ${body.replace("\n", "\n|")}
            |end
            |
            |defmodule Other do
            |  def k, do: R
            |end
            """.trimMargin()
    }
}
