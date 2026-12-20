package org.elixir_lang.model.psi.alias

import com.intellij.ide.impl.HeadlessDataManager
import org.elixir_lang.PlatformTestCase
import org.elixir_lang.code_insight.renameTargetAtCaret

/** `alias X, as: R` and `require X, as: R` declare the name `R` where `as:` writes it. */
@Suppress("UnstableApiUsage")
class AliasLocalTest : PlatformTestCase() {
    override fun setUp() {
        super.setUp()
        HeadlessDataManager.fallbackToProductionDataManager(myFixture.testRootDisposable)
    }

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
}
