package org.elixir_lang.navigation

import com.intellij.psi.util.PsiTreeUtil
import org.elixir_lang.PlatformTestCase
import org.elixir_lang.junit.logs.expectReadAccessErrorOffLock
import org.elixir_lang.junit.readOnPooledThread
import org.elixir_lang.psi.CallDefinitionClause
import org.elixir_lang.psi.call.Call

/**
 * The build checks a method's threading annotations at runtime. [ElixirGotoTargetPresentationProvider.getTargetPresentation]
 * carries both `@RequiresReadLock` and `@RequiresBackgroundThread` and no check written by hand, so each test here
 * passes or fails on the inserted checks alone.
 */
class ThreadingChecksTest : PlatformTestCase() {
    private val provider = ElixirGotoTargetPresentationProvider()

    // Not a `Call`, so the method returns right after its checks.
    private fun notACall() = myFixture.configureByText("threading_checks.ex", "defmodule M do\n  def f(x), do: x\nend\n")

    fun testOnTheEdtThrows() {
        val file = notACall()

        assertThrows(RuntimeException::class.java, "Access from Event Dispatch Thread (EDT) is not allowed") {
            provider.getTargetPresentation(file, false)
        }
    }

    fun testOffLockLogs() {
        val file = notACall()

        expectReadAccessErrorOffLock { provider.getTargetPresentation(file, false) }
    }

    fun testUnderReadActionPasses() {
        val clause = PsiTreeUtil.findChildrenOfType(notACall(), Call::class.java).single { CallDefinitionClause.`is`(it) }

        val presentation = readOnPooledThread { provider.getTargetPresentation(clause, false) }

        assertEquals("def f(x)", presentation?.presentableText)
    }
}
