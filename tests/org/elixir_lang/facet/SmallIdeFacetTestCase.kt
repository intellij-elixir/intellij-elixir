package org.elixir_lang.facet

import com.intellij.openapi.application.ApplicationManager
import com.intellij.testFramework.common.runAll
import com.intellij.testFramework.replaceService
import org.elixir_lang.PlatformTestCase
import org.elixir_lang.mix.project.BaseModuleShape
import org.elixir_lang.mix.project.ModuleShape
import org.elixir_lang.sdk.ProcessOutput

/** A light test on a small IDE, whose Elixir SDKs come from [models] and are removed after it. */
abstract class SmallIdeFacetTestCase : PlatformTestCase() {
    internal val models = FacetModelFixtures()

    override fun setUp() {
        super.setUp()
        ProcessOutput.isSmallIdeOverride = true
        ApplicationManager.getApplication().replaceService(ModuleShape::class.java, BaseModuleShape(), testRootDisposable)
        SdksService.getInstance()!!.resetForTests()
    }

    override fun tearDown() {
        runAll(
            { models.leaveSmallIde(project) },
            { super.tearDown() },
        )
    }

    protected fun settle() = FacetModelFixtures.settle(project)
}
