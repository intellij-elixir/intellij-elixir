package org.elixir_lang.model.psi.type

import org.elixir_lang.code_insight.renameTargetAtCaret
import org.elixir_lang.code_insight.renameTargetsAtCaret
import org.elixir_lang.code_insight.searchTargetsAtCaret
import org.elixir_lang.code_insight.usageViewUsagesAtCaret
import org.elixir_lang.declaration.eachExpanderSetting
import org.elixir_lang.expander.ExpanderSourceRows.read
import org.elixir_lang.expander.LegSdkFixtureTestCase
import org.elixir_lang.expander.TypeQualifierShapes.QUOTE_WITH_OPTIONS
import org.elixir_lang.expander.TypeQualifierShapes.using
import org.elixir_lang.model.psi.config.caret

/** Find Usages and rename at a qualified type, the same whether or not the expander runs. */
class TypeFindUsagesExpanderTest : LegSdkFixtureTestCase() {
    fun testFindUsagesAtATypeAUsedModuleInjectsListsItsUses() {
        caller(using("Q"), "lib/q.ex")
        caller("defmodule U do\n  use Q\nend", "lib/u.ex")
        caller("defmodule Caller do\n  @type a :: U.t()\n  @spec f(U.t()) :: :ok\n  def f(_), do: :ok\nend")

        eachExpanderSetting(myFixture.testRootDisposable) { setting ->
            assertEquals("expander $setting", "caller.ex: U.t()\ncaller.ex: U.t()", usages("@type a :: U.<caret>t()"))
        }
    }

    /** The modules that use the type through a `use` aren't known, so a rename can't rewrite them all. */
    fun testRenameAtATypeAUsedModuleInjectsIsRefused() {
        caller(using("Q"), "lib/q.ex")
        caller("defmodule U do\n  use Q\nend", "lib/u.ex")
        caller("defmodule Caller do\n  @type a :: U.t()\nend")

        eachExpanderSetting(myFixture.testRootDisposable) {
            myFixture.caret(CALLER, "@type a :: U.<caret>t()")

            assertThrows(
                IllegalArgumentException::class.java,
                "t cannot be renamed: it is declared by `quote`",
            ) { myFixture.renameTargetAtCaret("renamed") }
        }
    }

    /** The qualified uses and those in the module that uses the type's `quote` are one type's, from either. */
    fun testFindUsagesOfATypeAUsedModuleInjectsListsItsUsesInTheModuleThatUsesIt() {
        caller(using("Q"), "lib/q.ex")
        caller("defmodule U do\n  use Q\n  @type b :: t()\nend", "lib/u.ex")
        caller("defmodule Caller do\n  @type a :: U.t()\nend")

        eachExpanderSetting(myFixture.testRootDisposable) { setting ->
            assertEquals("expander $setting", "caller.ex: U.t()\nu.ex: : t()", usages("@type a :: U.<caret>t()"))
            assertEquals("expander $setting", "caller.ex: U.t()\nu.ex: : t()", usages("@type b :: <caret>t()", "lib/u.ex"))
        }
    }

    fun testATypeOfAUseOfAQuoteWithOptionsHasUsagesToFindInTheModuleThatUsesIt() {
        addMixExs("app")
        caller(using("Q", quote = QUOTE_WITH_OPTIONS), "lib/q.ex")
        caller("defmodule U do\n  use Q\n  @type b :: t()\nend")

        eachExpanderSetting(myFixture.testRootDisposable) { setting ->
            assertEquals("expander $setting", "caller.ex: : t()", usages("@type b :: <caret>t()"))
        }
    }

    fun testRenameAtATypeAUsedModuleInjectsIsRefusedInTheModuleThatUsesIt() {
        addMixExs("app")
        listOf("quote", QUOTE_WITH_OPTIONS).forEachIndexed { index, quote ->
            caller(using("Q$index", quote = quote), "lib/q$index.ex")
            caller("defmodule U$index do\n  use Q$index\n  @type b :: t()\nend", "lib/u$index.ex")

            eachExpanderSetting(myFixture.testRootDisposable) {
                myFixture.caret("lib/u$index.ex", "@type b :: <caret>t()")

                assertThrows(
                    IllegalArgumentException::class.java,
                    "t cannot be renamed: it is declared by `quote`",
                ) { myFixture.renameTargetAtCaret("renamed") }
            }
        }
    }

    fun testAModulesOwnTypeHasUsagesToFindAtItsUnqualifiedUse() {
        caller("defmodule M do\n  @type t :: term\n  @type b :: t()\nend")

        eachExpanderSetting(myFixture.testRootDisposable) { setting ->
            assertEquals("expander $setting", "caller.ex: : t()", usages("@type b :: <caret>t()"))
        }
    }

    /** Each module that injects the `quote` has a type of its own there. */
    fun testATypeWrittenAboveItInAQuoteHasNoUsagesToFind() = assertQuotedTypeStartsNeither("quote")

    fun testATypeWrittenAboveItInAQuoteWithOptionsHasNoUsagesToFind() = assertQuotedTypeStartsNeither(QUOTE_WITH_OPTIONS)

    private fun assertQuotedTypeStartsNeither(quote: String) {
        addMixExs("app")
        caller(using("Q", "@type t :: term\n      @type a :: t()", quote))
        caller("defmodule U do\n  use Q\nend", "lib/u.ex")

        eachExpanderSetting(myFixture.testRootDisposable) { setting -> assertStartsNeither(setting, "@type a :: <caret>t()") }
    }

    /** `U.t` and `V.t` are two types, though each `quote` has the options of the other. */
    fun testFindUsagesOfATypeAQuoteWithOptionsWritesLeavesOutThatOfAnotherSuchQuote() {
        addMixExs("app")
        caller(using("A", quote = QUOTE_WITH_OPTIONS), "lib/a.ex")
        caller(using("B", quote = QUOTE_WITH_OPTIONS), "lib/b.ex")
        caller("defmodule U do\n  use A\n  @type b :: t()\nend", "lib/u.ex")
        caller("defmodule V do\n  use B\nend", "lib/v.ex")
        caller("defmodule Caller do\n  @type a :: U.t()\n  @type c :: U.t()\n  @type d :: V.t()\nend")

        eachExpanderSetting(myFixture.testRootDisposable) { setting ->
            assertEquals("expander $setting", "caller.ex: U.t()\ncaller.ex: U.t()\nu.ex: : t()", usages("@type a :: U.<caret>t()"))
        }
        eachExpanderSetting(myFixture.testRootDisposable) {
            myFixture.caret(CALLER, "@type a :: U.<caret>t()")

            assertThrows(
                IllegalArgumentException::class.java,
                "t cannot be renamed: it is declared by `quote`",
            ) { myFixture.renameTargetAtCaret("renamed") }
        }
    }

    /** Neither Find Usages nor Rename starts at [marked] in the caller. */
    private fun assertStartsNeither(setting: String, marked: String) {
        myFixture.caret(CALLER, marked)

        assertEquals("expander $setting", emptyList<Any>(), myFixture.searchTargetsAtCaret(project))
        assertEquals("expander $setting", emptyList<Any>(), read { myFixture.renameTargetsAtCaret() })
    }

    /** What Find Usages at [marked] in [path] lists, each as its file and line's use. */
    private fun usages(marked: String, path: String = CALLER): String {
        myFixture.caret(path, marked)

        return myFixture.usageViewUsagesAtCaret(project).map { (file, range) ->
            read { "${file.name}: ${file.text.substring(range.startOffset - 2, range.endOffset + 2)}" }
        }.sorted().joinToString("\n")
    }
}
