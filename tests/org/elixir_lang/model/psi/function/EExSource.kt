package org.elixir_lang.model.psi.function

import com.intellij.testFramework.fixtures.CodeInsightTestFixture

/** `EEx.function_from_string`'s definition, which a call declares its function through only where the macro is found. */
internal fun CodeInsightTestFixture.addEExSource() {
    addFileToProject(
        "eex.ex",
        "defmodule EEx do\n  defmacro function_from_string(kind, name, source, args \\\\ [], options \\\\ []) do\n" +
            "    {kind, name, source, args, options}\n  end\nend\n"
    )
}
