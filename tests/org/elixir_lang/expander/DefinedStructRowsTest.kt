package org.elixir_lang.expander

import com.intellij.testFramework.replaceService
import org.elixir_lang.declaration.DefinedStruct
import org.elixir_lang.expander.ExpanderSourceRows.read
import java.io.File

/** What [ExpanderSource.definedStruct] says of each module of `rows.txt`, asked from another file, as a list after `%` asks. */
class DefinedStructRowsTest : LegSdkFixtureTestCase() {
    private class Row(val module: String, val answer: String, val what: String, val files: List<String>)

    fun testEachModulesStruct() {
        val rows = rows()
        for (row in rows) {
            row.files.forEachIndexed { i, code -> myFixture.addFileToProject("lib/${row.module.lowercase()}_$i.ex", code) }
        }
        val asker = caller("defmodule Caller do\n  def f, do: :here\nend")
        project.replaceService(ProjectModules::class.java, ProjectModules(project), myFixture.testRootDisposable)

        val wrong = rows.mapNotNull { row ->
            val answer = read {
                ExpanderSource.definedStruct("Elixir.${row.module}", asker.findElementAt(asker.text.indexOf(":here"))!!.parent)
            }

            "${row.module}: ${row.answer}, got ${word(answer)} (${row.what})".takeIf { word(answer) != row.answer }
        }

        assertEquals("", wrong.joinToString("\n"))
    }

    private fun word(answer: DefinedStruct): String =
        when (answer) {
            is DefinedStruct.Struct -> "struct"
            is DefinedStruct.Exception -> "exception"
            DefinedStruct.NotStruct -> "none"
            DefinedStruct.Unknown -> "unknown"
        }

    private fun rows(): List<Row> =
        File(ROWS).readText().split(Regex("(?m)^=== ")).drop(1).map { row ->
            val (head, code) = row.split("\n", limit = 2)
            val (module, answer, _, what) = head.split(" | ")

            Row(module, answer, what, code.replace(DECLINED, DECLINES).split("--- second file\n"))
        }

    private companion object {
        const val ROWS = "testData/org/elixir_lang/expander/defined_struct/rows.txt"
        val DECLINED = Regex("§(.*?)§")

        /** The value, through a `receive`, which the expander doesn't follow. */
        const val DECLINES = "(send(self(), :decline); receive(do: (:decline -> $1; x -> x), after: (0 -> $1)))"
    }
}
