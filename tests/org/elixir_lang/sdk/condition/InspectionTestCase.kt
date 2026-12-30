package org.elixir_lang.sdk.condition

import com.intellij.analysis.AnalysisScope
import com.intellij.codeInspection.GlobalInspectionTool
import com.intellij.codeInspection.InspectionEP
import com.intellij.codeInspection.ex.GlobalInspectionContextBase
import com.intellij.codeInspection.ex.GlobalInspectionToolWrapper
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.module.Module
import com.intellij.openapi.progress.ProgressManagerListener
import com.intellij.openapi.progress.Task
import com.intellij.openapi.projectRoots.Sdk
import com.intellij.testFramework.InspectionTestUtil
import com.intellij.testFramework.PsiTestUtil
import com.intellij.testFramework.VfsTestUtil
import com.intellij.testFramework.createGlobalContextForTool
import com.intellij.testFramework.replaceService
import org.elixir_lang.dialyzer.service.DialyzerService
import org.elixir_lang.dialyzer.service.DialyzerServiceImpl
import org.elixir_lang.dialyzer.service.DialyzerWarn
import org.elixir_lang.junit.HeavyTestCase
import org.elixir_lang.mix.maskMixPackageManager
import org.elixir_lang.mix.project._import.mixExs
import org.elixir_lang.package_manager.DepsStatusResult
import org.elixir_lang.sdk.SdkFixtures
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.reflect.KClass

/** Inspect Code over Elixir modules, with Dialyzer finding nothing and counting its runs. */
abstract class InspectionTestCase : HeavyTestCase() {
    protected val dialyzerRuns = AtomicInteger()

    override fun setUp() {
        super.setUp()
        // Setting a module's SDK starts the deps check, which would run `mix deps` on the SDK's fake home.
        maskMixPackageManager(testRootDisposable) { DepsStatusResult.Unsupported }
        project.replaceService(DialyzerService::class.java, object : DialyzerService by DialyzerServiceImpl() {
            override fun dialyzerWarnings(module: Module, elixirSdk: Sdk): List<DialyzerWarn> =
                emptyList<DialyzerWarn>().also { dialyzerRuns.incrementAndGet() }
        }, testRootDisposable)
    }

    /**
     * A module [name] whose content root holds one Elixir file in its `lib` source root, and a `mix.exs` when [mix]:
     * Inspect Code hands each tool a narrowed scope, which contains a module only through its source roots. With [sdk]
     * its Elixir SDK runs; without, it has none.
     */
    protected fun app(name: String, mix: Boolean = true, sdk: Boolean = false): Module {
        val root = tempDir.createVirtualDir()
        if (mix) mixExs(root, name)
        val lib = VfsTestUtil.createFile(root, "lib/$name.ex", "defmodule App do\nend\n").parent
        val module = elixirModule(name)
        PsiTestUtil.addContentRoot(module, root)
        PsiTestUtil.addSourceRoot(module, lib)
        if (sdk) on(module, paired(name).first)
        return module
    }

    /** Inspect Code over the project with only [tools] enabled, [runs] times in the same results, as Rerun does. */
    protected fun inspect(vararg tools: KClass<out GlobalInspectionTool>, runs: Int = 1) {
        val wrappers = tools.map(::wrapper)
        val scope = AnalysisScope(project)
        val context = createGlobalContextForTool(scope, project, wrappers)

        repeat(runs) { InspectionTestUtil.runTool(wrappers.first(), scope, context) }
    }

    /** Inspect Code over the project with only [tool] enabled, where the test cancels it: [inspect] waits for a finish that never comes. */
    protected fun inspectCancelled(tool: KClass<out GlobalInspectionTool>) {
        val scope = AnalysisScope(project)
        val ended = AtomicBoolean()
        // Internal: nothing public tells of a cancelled inspection's end.
        ApplicationManager.getApplication().messageBus.connect(testRootDisposable).subscribe(
            ProgressManagerListener.TOPIC,
            object : ProgressManagerListener {
                override fun afterTaskFinished(task: Task) {
                    if (task.javaClass.enclosingClass == GlobalInspectionContextBase::class.java) ended.set(true)
                }
            },
        )

        val context: GlobalInspectionContextBase = createGlobalContextForTool(scope, project, listOf(wrapper(tool)))
        context.doInspections(scope)
        SdkFixtures.waitUntil("the inspection ends", condition = ended::get)
    }

    private fun wrapper(tool: KClass<out GlobalInspectionTool>) =
        GlobalInspectionToolWrapper(InspectionEP.GLOBAL_INSPECTION.extensionList.single { it.implementationClass == tool.java.name })
}
