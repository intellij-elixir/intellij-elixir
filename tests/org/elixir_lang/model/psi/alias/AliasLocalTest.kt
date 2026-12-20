package org.elixir_lang.model.psi.alias

import com.intellij.ide.impl.HeadlessDataManager
import org.elixir_lang.PlatformTestCase
import org.elixir_lang.code_insight.destinationLine
import org.elixir_lang.code_insight.gotoDeclarationTargetsAtCaret
import org.elixir_lang.code_insight.renameTargetAtCaret

/** `alias X, as: R` and `require X, as: R` declare the name `R` where `as:` writes it, and a use of `R` goes there. */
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

    private companion object {
        /** The line Go to Declaration lands on from a use of `R` that `alias Foo.Bar, as: R` binds. */
        const val AS_R = "9:alias Foo.Bar, as: R"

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
