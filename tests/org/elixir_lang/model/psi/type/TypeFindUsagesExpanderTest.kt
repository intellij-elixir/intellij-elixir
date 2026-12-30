package org.elixir_lang.model.psi.type

import org.elixir_lang.code_insight.renameTargetAtCaret
import org.elixir_lang.code_insight.usageViewUsagesAtCaret
import org.elixir_lang.declaration.eachExpanderSetting
import org.elixir_lang.expander.ExpanderSourceRows.read
import org.elixir_lang.expander.LegSdkFixtureTestCase
import org.elixir_lang.expander.TypeQualifierShapes.using
import org.elixir_lang.model.psi.config.caret

/** Find Usages and rename at a qualified type, the same whether or not the expander runs. */
class TypeFindUsagesExpanderTest : LegSdkFixtureTestCase() {
    fun testFindUsagesAtATypeAUsedModuleInjectsListsItsUses() {
        caller(using("Q"), "lib/q.ex")
        caller("defmodule U do\n  use Q\nend", "lib/u.ex")
        caller("defmodule Caller do\n  @type a :: U.t()\n  @spec f(U.t()) :: :ok\n  def f(_), do: :ok\nend")

        eachExpanderSetting(myFixture.testRootDisposable) { setting ->
            assertEquals("expander $setting", "caller.ex: U.t()\ncaller.ex: U.t()", usages())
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

    /** What Find Usages at the caller's `U.t()` lists, each as its file and line's use. */
    private fun usages(): String {
        myFixture.caret(CALLER, "@type a :: U.<caret>t()")

        return myFixture.usageViewUsagesAtCaret(project).map { (file, range) ->
            read { "${file.name}: ${file.text.substring(range.startOffset - 2, range.endOffset + 2)}" }
        }.sorted().joinToString("\n")
    }
}
