package org.elixir_lang.credo.inspection_tool

import com.intellij.testFramework.PsiTestUtil
import com.intellij.testFramework.VfsTestUtil
import org.elixir_lang.junit.HeavyTestCase
import org.elixir_lang.mix.Project.MIX_EXS
import org.elixir_lang.mix.project.mixExs
import org.elixir_lang.mix.project.mixExsReturning

/** The folders Credo runs from for a module. */
class GlobalWorkingDirectoryTest : HeavyTestCase() {
    fun testAnUmbrellaAppRunsCredoFromTheUmbrellaWhoseAppsPathHoldsIt() {
        val hub = VfsTestUtil.createDir(getOrCreateProjectBaseDir(), "hub")
        VfsTestUtil.createFile(hub, MIX_EXS, mixExsReturning("""[apps_path: "packages"]"""))
        val app = VfsTestUtil.createDir(hub, "packages/alpha")
        VfsTestUtil.createFile(app, MIX_EXS, mixExs("alpha"))
        val module = elixirModule("alpha").also { PsiTestUtil.addContentRoot(it, app) }

        assertEquals(setOf(hub.path), Global().workingDirectorySet(module))
    }

    fun testAnAppOfAnUmbrellaThatIsAnAppRunsCredoFromTheOuterUmbrella() {
        val hub = VfsTestUtil.createDir(getOrCreateProjectBaseDir(), "hub")
        VfsTestUtil.createFile(hub, MIX_EXS, mixExsReturning("""[apps_path: "apps"]"""))
        VfsTestUtil.createFile(hub, "apps/inner/$MIX_EXS", mixExsReturning("""[app: :inner, apps_path: "apps"]"""))
        val app = VfsTestUtil.createDir(hub, "apps/inner/apps/web")
        VfsTestUtil.createFile(app, MIX_EXS, mixExs("web"))
        val module = elixirModule("web").also { PsiTestUtil.addContentRoot(it, app) }

        assertEquals(setOf(hub.path), Global().workingDirectorySet(module))
    }
}
