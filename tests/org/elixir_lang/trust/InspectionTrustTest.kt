package org.elixir_lang.trust

import com.intellij.analysis.AnalysisScope
import com.intellij.codeInspection.GlobalInspectionTool
import com.intellij.codeInspection.InspectionEP
import com.intellij.codeInspection.ex.GlobalInspectionToolWrapper
import com.intellij.openapi.module.Module
import com.intellij.testFramework.InspectionTestUtil
import com.intellij.testFramework.PsiTestUtil
import com.intellij.testFramework.VfsTestUtil
import com.intellij.testFramework.createGlobalContextForTool
import com.intellij.testFramework.replaceService
import org.elixir_lang.dialyzer.service.DialyzerService
import org.elixir_lang.dialyzer.service.DialyzerServiceImpl
import org.elixir_lang.dialyzer.service.DialyzerWarn
import org.elixir_lang.junit.HeavyTestCase
import org.elixir_lang.junit.notifiedOn
import org.elixir_lang.mix.project._import.mixExs
import java.util.concurrent.atomic.AtomicInteger
import kotlin.reflect.KClass
import org.elixir_lang.credo.inspection_tool.Global as Credo
import org.elixir_lang.dialyzer.inspection.Global as Dialyzer

/** Inspect Code in an untrusted project asks once a run, only where a tool would start `mix`, and starts nothing on Stay in Safe Mode. */
class InspectionTrustTest : HeavyTestCase() {
    private val dialyzerRuns = AtomicInteger()

    override fun setUp() {
        super.setUp()
        project.replaceService(DialyzerService::class.java, object : DialyzerService by DialyzerServiceImpl() {
            override fun dialyzerWarnings(module: Module): List<DialyzerWarn> =
                emptyList<DialyzerWarn>().also { dialyzerRuns.incrementAndGet() }
        }, testRootDisposable)
    }

    fun testStayingInSafeModeCredoRunsNothing() {
        app("app")
        val question = TrustQuestion(TrustQuestion.STAY, testRootDisposable)
        val titles = notifiedOn(project.messageBus, testRootDisposable) { it.title }

        untrusted(project) { inspect(Credo::class) }

        assertEquals("asked", 1, question.asked)
        assertEquals(emptyList<String>(), titles.toList())
    }

    fun testWithNoMixModuleDialyzerAsksNothing() {
        app("plain", mix = false)
        val question = TrustQuestion(TrustQuestion.STAY, testRootDisposable)

        untrusted(project) { inspect(Dialyzer::class) }

        assertEquals("asked", 0, question.asked)
    }

    fun testStayingInSafeModeDialyzerRunsNothing() {
        app("app")
        val question = TrustQuestion(TrustQuestion.STAY, testRootDisposable)

        untrusted(project) { inspect(Dialyzer::class) }

        assertEquals("asked, Dialyzer runs", listOf(1, 0), listOf(question.asked, dialyzerRuns.get()))
    }

    fun testOneRunOfCredoAndDialyzerAsksOnce() {
        app("app")
        val question = TrustQuestion(TrustQuestion.STAY, testRootDisposable)
        val titles = notifiedOn(project.messageBus, testRootDisposable) { it.title }

        untrusted(project) { inspect(Credo::class, Dialyzer::class) }

        assertEquals("asked, Dialyzer runs", listOf(1, 0), listOf(question.asked, dialyzerRuns.get()))
        assertEquals(emptyList<String>(), titles.toList())
    }

    fun testARerunAsksAgain() {
        app("app")
        val question = TrustQuestion(TrustQuestion.STAY, testRootDisposable)

        untrusted(project) { inspect(Dialyzer::class, runs = 2) }

        assertEquals("asked", 2, question.asked)
    }

    /**
     * A module [name] whose content root holds one Elixir file in its `lib` source root, and a `mix.exs` when [mix]:
     * Inspect Code hands each tool a narrowed scope, which contains a module only through its source roots. The module
     * has no SDK, so a Credo run that got as far as starting `mix credo` posts that the SDK is missing.
     */
    private fun app(name: String, mix: Boolean = true) {
        val root = tempDir.createVirtualDir()
        if (mix) mixExs(root, name)
        val lib = VfsTestUtil.createFile(root, "lib/$name.ex", "defmodule App do\nend\n").parent
        val module = elixirModule(name)
        PsiTestUtil.addContentRoot(module, root)
        PsiTestUtil.addSourceRoot(module, lib)
    }

    /** Inspect Code over the project with only [tools] enabled, [runs] times in the same results, as Rerun does. */
    private fun inspect(vararg tools: KClass<out GlobalInspectionTool>, runs: Int = 1) {
        val wrappers = tools.map { tool ->
            GlobalInspectionToolWrapper(InspectionEP.GLOBAL_INSPECTION.extensionList.single { it.implementationClass == tool.java.name })
        }
        val scope = AnalysisScope(project)
        val context = createGlobalContextForTool(scope, project, wrappers)

        repeat(runs) { InspectionTestUtil.runTool(wrappers.first(), scope, context) }
    }
}
