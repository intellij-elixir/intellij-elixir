package org.elixir_lang.trust

import org.elixir_lang.junit.notifiedOn
import org.elixir_lang.sdk.condition.InspectionTestCase
import org.elixir_lang.sdk.condition.rescan
import org.elixir_lang.credo.inspection_tool.Global as Credo
import org.elixir_lang.dialyzer.inspection.Global as Dialyzer

/** Inspect Code in an untrusted project asks once a run, only where a tool would start `mix`, and starts nothing on Stay in Safe Mode. */
class InspectionTrustTest : InspectionTestCase() {
    fun testStayingInSafeModeCredoRunsNothing() {
        app("app", sdk = true)
        rescan()
        val question = TrustQuestion(TrustQuestion.STAY, testRootDisposable)
        val titles = notifiedOn(project.messageBus, testRootDisposable) { it.title }

        untrusted(project) { inspect(Credo::class) }

        assertEquals("asked", 1, question.asked)
        assertEquals(emptyList<String>(), titles.toList())
    }

    fun testWithEveryModuleRefusedCredoAsksNothing() {
        app("app")
        val question = TrustQuestion(TrustQuestion.STAY, testRootDisposable)

        untrusted(project) { inspect(Credo::class) }

        assertEquals("asked", 0, question.asked)
    }

    fun testWithEveryModuleRefusedDialyzerAsksNothing() {
        app("app")
        val question = TrustQuestion(TrustQuestion.STAY, testRootDisposable)

        untrusted(project) { inspect(Dialyzer::class) }

        assertEquals("asked", 0, question.asked)
    }

    fun testWithNoMixModuleDialyzerAsksNothing() {
        app("plain", mix = false, sdk = true)
        val question = TrustQuestion(TrustQuestion.STAY, testRootDisposable)

        untrusted(project) { inspect(Dialyzer::class) }

        assertEquals("asked", 0, question.asked)
    }

    fun testStayingInSafeModeDialyzerRunsNothing() {
        app("app", sdk = true)
        val question = TrustQuestion(TrustQuestion.STAY, testRootDisposable)

        untrusted(project) { inspect(Dialyzer::class) }

        assertEquals("asked, Dialyzer runs", listOf(1, 0), listOf(question.asked, dialyzerRuns.get()))
    }

    fun testOneRunOfCredoAndDialyzerAsksOnce() {
        app("app", sdk = true)
        rescan()
        val question = TrustQuestion(TrustQuestion.STAY, testRootDisposable)
        val titles = notifiedOn(project.messageBus, testRootDisposable) { it.title }

        untrusted(project) { inspect(Credo::class, Dialyzer::class) }

        assertEquals("asked, Dialyzer runs", listOf(1, 0), listOf(question.asked, dialyzerRuns.get()))
        assertEquals(emptyList<String>(), titles.toList())
    }

    fun testARerunAsksAgain() {
        app("app", sdk = true)
        val question = TrustQuestion(TrustQuestion.STAY, testRootDisposable)

        untrusted(project) { inspect(Dialyzer::class, runs = 2) }

        assertEquals("asked", 2, question.asked)
    }
}
