package org.elixir_lang.beam.chunk.debug_info.v1.elixir_erl.v1.definitions.definition

import org.elixir_lang.PlatformTestCase
import org.elixir_lang.beam.BeamReader
import org.elixir_lang.beam.MacroNameArity
import org.elixir_lang.beam.chunk.debug_info.v1.elixir_erl.V1
import org.elixir_lang.beam.decompiler.Options
import org.elixir_lang.documentation.compiledModules

class ClauseBodyTest : PlatformTestCase() {
    fun testADecompiledBodyIsWrittenAsElixirWritesIt() {
        val binary = compiledModules(CODE).values.single()
        val bodies = BeamReader.read(binary, "Bodies.beam") { reader ->
            val definitions = (reader.debugInfo as V1).definitions!!

            EXPECTED.keys.associateWith { name ->
                definitions[MacroNameArity("def", name, 1)]!!.clauses!!.single()
                    .toMacroString(Options(decompileBodies = true))!!
                    .lines().drop(1).dropLast(1).joinToString("\n") { it.trim() }
            }
        }

        assertEquals(EXPECTED, bodies)
    }

    private companion object {
        val EXPECTED = mapOf(
            "only_nil" to "only_nil(nil)",
            "nil_tuple" to "{nil}",
            "capture_head" to "[(&Bodies.only_nil/1) | t]",
            "fn_head" to "[fn -> 1 end | t]",
            "nil_struct" to "%{__struct__: nil, a: t}",
        )

        val CODE = """
            defmodule Bodies do
              def only_nil(_t), do: only_nil(nil)
              def nil_tuple(_t), do: {nil}
              def capture_head(t), do: [(&Bodies.only_nil/1) | t]
              def fn_head(t), do: [fn -> 1 end | t]
              def nil_struct(t), do: %{__struct__: nil, a: t}
            end
        """.trimIndent()
    }
}
