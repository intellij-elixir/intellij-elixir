package org.elixir_lang.model.psi.module

import org.elixir_lang.PlatformTestCase
import org.elixir_lang.code_insight.renamePreviewHeadingsAtCaret

/** Rename's preview heads each module reference as Find Usages does, wherever the rename writes the name itself. */
class ModuleRenamePreviewTest : PlatformTestCase() {
    /** A bare reference rewritten to the new name's last segment is still a module reference. */
    fun testABareAliasedReferenceIsHeadedAsAModuleReference() {
        myFixture.addFileToProject("caller.ex", "defmodule Caller do\n  alias A.B\n  def run, do: B.f()\nend\n")
        myFixture.configureByText("a_b.ex", "defmodule A.B<caret> do\n  def f, do: :ok\nend\n")

        val headings = myFixture.renamePreviewHeadingsAtCaret()

        assertTrue("the bare `B` of `B.f()` is a module reference: $headings", 3 to "Module reference" in headings)
    }
}
