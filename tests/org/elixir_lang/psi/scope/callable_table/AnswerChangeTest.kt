package org.elixir_lang.psi.scope.callable_table

import com.intellij.psi.PsiManager
import com.intellij.util.IdempotenceChecker
import org.elixir_lang.PlatformTestCase

/**
 * The table looks a name up by the atom each definition declares, so a head named by a literal atom is found by that
 * atom.
 */
class AnswerChangeTest : PlatformTestCase() {
    override fun setUp() {
        super.setUp()
        IdempotenceChecker.disableRandomChecksUntil(testRootDisposable)
    }

    fun testLiteralAtomHeadIsFoundByItsAtom() {
        val dump = dump()

        for (incompleteCode in listOf(false, true)) {
            assertEquals(listOf("unquotes.ex:7:3"), multiResolve(dump, incompleteCode))
        }
    }

    private fun dump(): WalkDump =
        WalkDump(project, myFixture.copyDirectoryToProject("psi/scope/callable_table/$UNQUOTES", ""))

    /** Every use starting at [USE]: a call and the call applying it can share one. */
    private fun multiResolve(dump: WalkDump, incompleteCode: Boolean): List<String> {
        val file = PsiManager.getInstance(project).findFile(myFixture.findFileInTempDir(USE.substringBefore(':')))!!
        val kind = "  incompleteCode=$incompleteCode  multiResolve  "

        return dump.lines(myFixture, listOf(file.virtualFile), table = true)
            .filter { it.startsWith("$USE ") && kind in it }
            .map { it.substringAfter(kind) }
            .also { check(it.isNotEmpty()) { "no use at $USE" } }
    }

    override fun getTestDataPath(): String = "testData/org/elixir_lang"

    private companion object {
        const val UNQUOTES = "unquotes"
        const val USE = "unquotes.ex:27:24"
    }
}
