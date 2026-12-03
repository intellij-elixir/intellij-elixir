package org.elixir_lang.credo.inspection_tool

import com.intellij.analysis.AnalysisScope
import com.intellij.codeInspection.InspectionManager
import com.intellij.codeInspection.ProblemDescriptionsProcessor
import com.intellij.codeInspection.ex.InspectionManagerEx
import com.intellij.testFramework.PsiTestUtil
import org.elixir_lang.junit.HeavyTestCase
import org.elixir_lang.junit.notifiedOn
import org.elixir_lang.junit.onPooledThread
import org.elixir_lang.mix.project._import.mixExs
import org.elixir_lang.trust.TrustQuestion
import org.elixir_lang.trust.untrusted

/** Credo's inspection in an untrusted project asks first, and runs nothing on Stay in Safe Mode. */
class GlobalTrustTest : HeavyTestCase() {
    fun testStayingInSafeModeRunsNothing() {
        PsiTestUtil.addContentRoot(elixirModule("app"), tempDir.createVirtualDir().also { mixExs(it, "app") })
        val question = TrustQuestion(TrustQuestion.STAY, testRootDisposable)
        val titles = notifiedOn(project.messageBus, testRootDisposable) { it.title }
        val manager = InspectionManager.getInstance(project) as InspectionManagerEx
        val context = manager.createNewGlobalContext()

        untrusted(project) {
            onPooledThread(60_000) {
                Global().runInspection(AnalysisScope(project), manager, context, object : ProblemDescriptionsProcessor {})
            }
        }

        assertEquals("asked", 1, question.asked)
        // The module has no SDK, so a run that got as far as starting `mix credo` posts that the SDK is missing.
        assertEquals(emptyList<String>(), titles.toList())
    }
}
