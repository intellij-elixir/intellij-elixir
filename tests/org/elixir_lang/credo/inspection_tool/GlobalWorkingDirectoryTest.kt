package org.elixir_lang.credo.inspection_tool

import com.intellij.openapi.application.ReadAction
import com.intellij.openapi.module.Module
import com.intellij.testFramework.PsiTestUtil
import com.intellij.testFramework.VfsTestUtil
import org.elixir_lang.junit.HeavyTestCase
import org.elixir_lang.mix.Project.MIX_EXS
import org.elixir_lang.mix.project.mixExs
import org.elixir_lang.mix.project.mixExsReturning
import java.util.concurrent.Callable

/** The folders Credo runs from, and the module whose Elixir SDK runs it in each. */
class GlobalWorkingDirectoryTest : HeavyTestCase() {
    fun testAnUmbrellaAppRunsCredoFromTheUmbrellaWhoseAppsPathHoldsIt() {
        val hub = VfsTestUtil.createDir(getOrCreateProjectBaseDir(), "hub")
        VfsTestUtil.createFile(hub, MIX_EXS, mixExsReturning("""[apps_path: "packages"]"""))
        val app = VfsTestUtil.createDir(hub, "packages/alpha")
        VfsTestUtil.createFile(app, MIX_EXS, mixExs("alpha"))
        val module = elixirModule("alpha").also { PsiTestUtil.addContentRoot(it, app) }

        assertEquals(listOf(hub.path), runsOf(module).map { it.second })
    }

    fun testAnAppOfAnUmbrellaThatIsAnAppRunsCredoFromTheOuterUmbrella() {
        val hub = VfsTestUtil.createDir(getOrCreateProjectBaseDir(), "hub")
        VfsTestUtil.createFile(hub, MIX_EXS, mixExsReturning("""[apps_path: "apps"]"""))
        VfsTestUtil.createFile(hub, "apps/inner/$MIX_EXS", mixExsReturning("""[app: :inner, apps_path: "apps"]"""))
        val app = VfsTestUtil.createDir(hub, "apps/inner/apps/web")
        VfsTestUtil.createFile(app, MIX_EXS, mixExs("web"))
        val module = elixirModule("web").also { PsiTestUtil.addContentRoot(it, app) }

        assertEquals(listOf(hub.path), runsOf(module).map { it.second })
    }

    fun testAProjectNestedInAnotherThatIsNotAnUmbrellaRunsCredoFromItsOwnFolder() {
        val outer = VfsTestUtil.createDir(getOrCreateProjectBaseDir(), "outer")
        VfsTestUtil.createFile(outer, MIX_EXS, mixExs("outer"))
        val inner = VfsTestUtil.createDir(outer, "inner")
        VfsTestUtil.createFile(inner, MIX_EXS, mixExs("inner"))
        val outerModule = elixirModule("outer").also { PsiTestUtil.addContentRoot(it, outer) }
        val innerModule = elixirModule("inner").also { PsiTestUtil.addContentRoot(it, inner) }

        assertSameElements(runsOf(outerModule, innerModule), outerModule to outer.path, innerModule to inner.path)
    }

    fun testAnUmbrellaRunsCredoUnderItsOwnModuleWhenAnAppsModuleComesFirst() {
        val hub = VfsTestUtil.createDir(getOrCreateProjectBaseDir(), "hub")
        VfsTestUtil.createFile(hub, MIX_EXS, mixExsReturning("""[apps_path: "apps"]"""))
        val app = VfsTestUtil.createDir(hub, "apps/alpha")
        VfsTestUtil.createFile(app, MIX_EXS, mixExs("alpha"))
        val alpha = elixirModule("alpha").also { PsiTestUtil.addContentRoot(it, app) }
        val hubModule = elixirModule("hub").also { PsiTestUtil.addContentRoot(it, hub) }

        assertEquals(listOf(hubModule to hub.path), runsOf(alpha, hubModule))
    }

    private fun runsOf(vararg modules: Module): List<Pair<Module, String>> =
        ReadAction.nonBlocking(Callable { Global().runsOf(project, modules.toList()) }).executeSynchronously()
}
