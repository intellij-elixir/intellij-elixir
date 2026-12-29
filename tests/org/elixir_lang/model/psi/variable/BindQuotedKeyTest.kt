package org.elixir_lang.model.psi.variable

import com.intellij.codeInsight.lookup.LookupElementPresentation
import org.elixir_lang.Icons
import org.elixir_lang.code_insight.renameTargetAtCaret
import org.elixir_lang.code_insight.searchTargetsAtCaret
import org.elixir_lang.declaration.eachExpander
import org.elixir_lang.language_level.atLanguageLevel
import javax.swing.Icon

/** A key of `quote`'s `bind_quoted:` is the variable the quoted body reads, and its value is code of the macro. */
class BindQuotedKeyTest : MarkedVariablesTestCase() {
    fun testBodies() = assertRows(
        inMacro("run(4!)", "quote bind_quoted: [1!: 4] do\n  {1, 1}\nend"),
        inMacro("run(4!)", "quote bind_quoted: [1!: 4], do: {1, 1}"),
    )

    fun testSpellings() = assertRows(
        inMacro("run(4!)", "quote bind_quoted: [\"1!\": 4], do: 1"),
        inMacro("run(4!)", "quote bind_quoted: [{:1!, 4}], do: 1"),
        inMacro("run(4!)", "quote bind_quoted: [{:\"1!\", 4}], do: 1"),
    )

    fun testKeySpelledUnlikeItsReads() = assertRenamedWithItsReads(
        Triple("\"\\x74ask\": user", "\\x74ask", "task"),
        Triple("{:\"\\x74ask\", user}", "\\x74ask", "task"),
    )

    fun testKeyWithADecomposedLetter() = atLanguageLevel(project, "1.14.0") {
        assertRenamedWithItsReads(
            Triple("cafe\u0301: user", "cafe\u0301", "caf\u00e9"),
            Triple("{:cafe\u0301, user}", "cafe\u0301", "caf\u00e9"),
        )
    }

    fun testKeyOfAnotherNameThanItsValue() = assertRows(inMacro("run(2!)", "quote bind_quoted: [1!: 2], do: 1"))

    fun testTwoKeys() = assertRows(
        inMacro("run(4!)", "quote bind_quoted: [1!: 4, 2!: 4], do: {1, 2}"),
        inMacro("run(2!)", "quote bind_quoted: [1!: 5, 4!: 2], do: 4"),
    )

    fun testUnquoteTurnedOn() = assertRows(inMacro("run(4!)", "quote bind_quoted: [1!: 4], unquote: true do\n  {unquote(4), 1}\nend"))

    fun testNestedQuote() = assertRows(
        inMacro("run(4!)", "quote bind_quoted: [1!: 4] do\n  quote do\n    unquote(1)\n  end\nend")
    )

    fun testOtherOptions() = assertRows(
        inMacro("run(4!)", "quote([bind_quoted: [1!: 4]], do: 1)"),
        inMacro("run(4!)", "quote location: :keep, bind_quoted: [1!: 4] do\n  1\nend"),
    )

    fun testReadsInADefinitionAndAGenerator() = assertRows(
        inMacro("run(4!)", "quote bind_quoted: [1!: 4] do\n  def unquote(1)(), do: unquote(1)\nend"),
        inMacro("run(4!)", "quote bind_quoted: [1!: 4] do\n  for {2!, v} <- 1, do: {2, v}\nend"),
    )

    fun testBoundAgainInTheBody() = assertRows(
        inMacro("run(4!)", "quote bind_quoted: [1!: 4] do\n  1b! = f(1)\n  1b\nend"),
        inMacro("run(2!)", "quote bind_quoted: [1!: 2] do\n  {1, fn 4! -> 4 end}\nend"),
    )

    fun testParameterReadAfterTheQuote() = assertRows(inMacro("run(4!)", "x = quote bind_quoted: [1!: 4], do: 1\n{x, 4}"))

    fun testKeyNothingReads() = assertRows(inMacro("run(4!)", "quote bind_quoted: [1!: 4], do: 5"))

    fun testIgnoredKey() {
        for (name in listOf("_", "_task")) {
            assertRows(inMacro("run(2!)", "quote bind_quoted: [1!: 2], do: 5")) { if (it == '1') name else "user" }

            eachExpander(module, testRootDisposable) {
                myFixture.configureAfresh("demo.ex", inMacro("run(user)", "quote bind_quoted: [<caret>$name: user], do: 5").second)
                val variable = myFixture.searchTargetsAtCaret(project).single() as VariableSymbol

                assertEquals(name, VariableSymbol.Kind.IGNORED, variable.kind)
            }
        }
    }

    fun testKeyOfACallAfterTheQuote() = assertRows(inMacro("run(4!)", "x = quote bind_quoted: [1!: 4], do: 1\nf(x, 0!: 4)"))

    fun testLookupIcons() {
        assertIcon(Icons.VARIABLE, "task_id", inMacro("run(id)", "quote bind_quoted: [task_id: id], do: tas<caret>"))
        assertIcon(Icons.VARIABLE, "task_id", inFunction("run(id)", "task_id = id\ntas<caret>"))
        assertIcon(Icons.PARAMETER, "task_id", inFunction("run(task_id)", "tas<caret>"))
        assertIcon(Icons.PARAMETER, "_task_id", inFunction("run(_task_id)", "_tas<caret>"))
    }

    private fun assertIcon(icon: Icon, name: String, source: Pair<String, String>) = eachExpander(module, testRootDisposable) {
        // another name, so that the lookup stays open
        val (fileName, text) = source
        myFixture.configureAfresh(fileName, text.replaceFirst("(", "(${name}_other, "))
        myFixture.completeBasic()
        val item = myFixture.lookupElements.orEmpty().single { it.lookupString == name }

        assertSame(text, icon, LookupElementPresentation.renderElement(item).icon)
    }

    /** Asserts that Rename from each of [keys], written as its second in its first, or from a read, its third, writes them all. */
    private fun assertRenamedWithItsReads(vararg keys: Triple<String, String, String>) {
        val mismatches = mutableListOf<String>()

        eachExpander(module, testRootDisposable) {
            for ((key, spelled, name) in keys) {
                val text = inMacro("run(user)", "quote bind_quoted: [$key] do\n  $name = f($name)\n  [$name]\nend").second
                val expected = text.replace(spelled, "renamed").replace(name, "renamed")

                for (place in listOf("<caret>$spelled", "<caret>$name =", "(<caret>$name)", "[<caret>$name]")) {
                    myFixture.configureAfresh("demo.ex", text.replaceFirst(place.replace("<caret>", ""), place))
                    val renamed = try {
                        myFixture.renameTargetAtCaret("renamed")
                        myFixture.file.text
                    } catch (e: AssertionError) {
                        e.message.orEmpty()
                    }

                    if (renamed != expected) mismatches += "$key, from `$place`:\n$renamed"
                }
            }
        }

        assertEquals("", mismatches.joinToString("\n"))
    }

    private fun inMacro(head: String, body: String): Pair<String, String> =
        inModule("defmacro $head do\n${body.prependIndent("  ")}\nend")
}
