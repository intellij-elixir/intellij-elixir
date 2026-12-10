package org.elixir_lang.reference

import org.elixir_lang.declaration.ExpanderSettingBeamLibraryTestCase
import java.io.File

/** Completion of an Erlang function's name in a capture, `&:mod.name/arity`. */
class ErlangCaptureCompletionTest : ExpanderSettingBeamLibraryTestCase() {
    override val ebinDirectory: File = File("testData/org/elixir_lang/model/psi/type/ebin").absoluteFile

    /** `atom_to_binary` is exported at two arities, each its own item, as after the module's dot in a call. */
    fun testOffersEachExportAndInsertsItBare() {
        myFixture.assertCaptureCompletion(
            capture("atom_to_<caret>"),
            listOf("atom_to_binary", "atom_to_binary", "atom_to_list"),
            "atom_to_list",
            capture("atom_to_list")
        )
    }

    private fun capture(name: String): String = "defmodule Test do\n  def run do\n    &:erlang.$name/1\n  end\nend"
}
