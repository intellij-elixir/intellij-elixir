package org.elixir_lang.reference.resolver

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.WriteAction
import com.intellij.openapi.projectRoots.Sdk
import com.intellij.openapi.roots.ModuleRootModificationUtil
import com.intellij.openapi.roots.ProjectRootManager
import com.intellij.testFramework.replaceService
import org.elixir_lang.facet.FacetModelFixtures
import org.elixir_lang.facet.FacetModelFixtures.Companion.nameFacet
import org.elixir_lang.mix.project.BaseModuleShape
import org.elixir_lang.mix.project.ModuleShape

/**
 * On a small IDE, where the project has no SDK, the module inherits it and its Elixir facet names its own, code in a file
 * Mix compiles is offered the modules Mix compiles and no other.
 */
class CompiledScopeSmallIdeTest : CompiledScopeTestCase() {
    private val models = FacetModelFixtures()

    override fun setUpSdk(sdk: Sdk) {
        models.onSmallIde(project, myFixture.testRootDisposable)
        ApplicationManager.getApplication().replaceService(ModuleShape::class.java, BaseModuleShape(), myFixture.testRootDisposable)
        WriteAction.run<Throwable> { ProjectRootManager.getInstance(project).projectSdk = null }
        ModuleRootModificationUtil.updateModel(module) { it.inheritSdk() }
        nameFacet(module, models.register("Compiled Scope", models.roots("CompiledScope", myFixture.testRootDisposable)).name)
        FacetModelFixtures.settle(project)
        super.setUpSdk(sdk)
    }

    fun testCompiledCodeIsNotOfferedAModuleInPriv() {
        shop(MIX_EXS, sources = listOf("lib", "priv"))

        val offered = offeredAfterShop()
        assertContainsElements(offered, "Order", "Cart")
        assertEmpty(offered.filter { it.startsWith("Repo") })
    }

    fun testCompiledCodeIsOfferedAModuleInTestSupport() {
        shop(MIX_EXS)
        add("test/support/fixtures.ex", "defmodule Shop.Fixtures do\n  def order, do: 1\nend\n")

        assertContainsElements(offeredAfterShop(), "Fixtures", "Order")
    }
}
