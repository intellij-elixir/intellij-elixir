package org.elixir_lang.model.psi.variable

import com.intellij.ide.impl.HeadlessDataManager
import org.elixir_lang.PlatformTestCase
import org.elixir_lang.declaration.eachExpander

/** A test over sources whose variables [MarkedVariables] marks, each asked with "Run the expander" off and on. */
abstract class MarkedVariablesTestCase : PlatformTestCase() {
    override fun setUp() {
        super.setUp()
        HeadlessDataManager.fallbackToProductionDataManager(myFixture.testRootDisposable)
    }

    /** Asserts each of [sources], a file's name and its marked text, where [nameOf] gives a digit's name. */
    protected fun assertRows(vararg sources: Pair<String, String>, nameOf: (Char) -> String = ::nameOf) {
        val mismatches = mutableListOf<String>()

        eachExpander(module, testRootDisposable) {
            sources.flatMapTo(mismatches) { (fileName, marked) -> MarkedVariables(marked, nameOf).mismatches(myFixture, fileName) }
        }

        assertEquals("", mismatches.joinToString("\n"))
    }

    private fun nameOf(digit: Char): String =
        when (digit) {
            '2' -> "user"
            '3' -> "rest"
            else -> "task"
        }

    protected fun inModule(body: String): Pair<String, String> =
        "demo.ex" to "defmodule Demo do\n${body.prependIndent("  ")}\nend\n"

    protected open fun inFunction(head: String, body: String): Pair<String, String> =
        inModule("def $head do\n${body.prependIndent("  ")}\nend")
}
