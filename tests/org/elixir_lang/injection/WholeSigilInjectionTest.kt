package org.elixir_lang.injection

import com.intellij.lang.injection.InjectedLanguageManager
import com.intellij.openapi.progress.EmptyProgressIndicator
import com.intellij.openapi.progress.ProcessCanceledException
import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.progress.util.PingProgress
import com.intellij.psi.PsiElement
import com.intellij.psi.util.PsiTreeUtil
import org.elixir_lang.heex.reference.HeexHostTestCase
import org.elixir_lang.psi.Sigil

/**
 * A `~H` keeps every root of its fragment wherever the run that injects it is cancelled.
 *
 * The order the roots are attached in is fixed for each launch. One that attaches the HEEx root last cannot show the
 * fault, so a pass there without the fix proves nothing.
 */
class WholeSigilInjectionTest : HeexHostTestCase() {
    fun testAHeredocKeepsEveryRoot() =
        assertEveryRootWhereverCancelled("~H\"\"\"\n    <.foo nodes={[]} />\n    <div class=\"a\">{@x}</div>\n    \"\"\"")

    fun testALineKeepsEveryRoot() = assertEveryRootWhereverCancelled("~H\"<.foo nodes={@x} />\"")

    private fun assertEveryRootWhereverCancelled(sigil: String) {
        val missing = sortedMapOf<Int, List<String>>()
        var check = 0

        while (true) {
            check++
            val file = myFixture.addFileToProject(
                "whole$check.ex",
                "defmodule Whole$check do\n  def bar(assigns) do\n    $sigil\n  end\nend\n"
            )
            val host = PsiTreeUtil.findChildOfType(file, Sigil::class.java)!!
            val indicator = CancelledAt(check)
            try {
                ProgressManager.getInstance().executeProcessUnderProgress({ missingRoots(host) }, indicator)
            } catch (_: ProcessCanceledException) {
            }
            if (!indicator.isCanceled) break

            missingRoots(host).takeIf { it.isNotEmpty() }?.let { missing[check] = it }
        }

        assertTrue("Nothing was cancelled while the roots were attached", check > 1)
        assertEquals("Roots missing after a cancellation, by check", emptyMap<Int, List<String>>(), missing)
    }

    private fun missingRoots(host: PsiElement): List<String> {
        var missing = listOf("every root")
        InjectedLanguageManager.getInstance(project).enumerate(host) { injected, _ ->
            val provider = injected.viewProvider
            missing = provider.languages.filter { provider.getPsi(it) == null }.map { it.id }
        }

        return missing
    }

    /** Is cancelled at the [at]th check this thread makes while the platform attaches a fragment's roots. */
    private class CancelledAt(private val at: Int) : EmptyProgressIndicator(), PingProgress {
        private val thread = Thread.currentThread()
        private var checks = 0

        override fun interact() {
            if (Thread.currentThread() === thread && !isCanceled && isAttaching() && ++checks == at) cancel()
        }

        private fun isAttaching(): Boolean {
            val methods = Throwable().stackTrace.map { it.methodName }

            return "createAndRegisterInjected" in methods && "parseFile" !in methods && "createShred" !in methods
        }
    }
}
