package org.elixir_lang.mix.project

import com.intellij.openapi.application.WriteAction
import com.intellij.openapi.module.ModuleTypeManager
import com.intellij.openapi.roots.CompilerModuleExtension
import com.intellij.openapi.roots.ModifiableRootModel
import com.intellij.openapi.roots.ModuleRootManager
import com.intellij.openapi.vfs.VirtualFile
import junit.framework.TestCase.assertEquals
import junit.framework.TestCase.assertFalse
import org.elixir_lang.jps.shared.ElixirModuleTypeId.ELIXIR_MODULE_TYPE_ID
import org.elixir_lang.junit.LightTestCase

/** What an OTP app's module looks like on IntelliJ IDEA and on a small IDE. */
class ModuleShapeTest : LightTestCase() {
    fun testOnASmallIdeAnOtpAppModuleIsTheIdesDefaultType() {
        assertEquals(ModuleTypeManager.getInstance().defaultModuleType.id, BaseModuleShape().moduleTypeId())
    }

    fun testOnIntelliJIdeaAnOtpAppModuleIsAnElixirModule() {
        assertEquals(ELIXIR_MODULE_TYPE_ID, ModuleShape.getInstance().moduleTypeId())
    }

    fun testOnIntelliJIdeaAnAppBuildsInTheBuildFolder() = withRootModel { model ->
        IdeaModuleShape().buildOutput(model, BUILD, "alpha", ownsBeams = true)

        val extension = model.compilerExtension()
        assertFalse("alpha's output is inherited", extension.isCompilerOutputPathInherited)
        assertEquals("file://$BUILD/dev/lib/alpha/ebin", extension.compilerOutputUrl)
        assertEquals("file://$BUILD/test/lib/alpha/ebin", extension.compilerOutputUrlForTests)
    }

    fun testOnIntelliJIdeaAnAppOwningNoBeamsInheritsTheProjectsOutput() = withRootModel { model ->
        val extension = model.compilerExtension()
        extension.inheritCompilerOutputPath(false)

        IdeaModuleShape().buildOutput(model, BUILD, "hub", ownsBeams = false)

        assertTrue("hub's output is inherited", extension.isCompilerOutputPathInherited)
    }

    fun testOnIntelliJIdeaTheOutputIsIncluded() = withRootModel { model ->
        val extension = model.compilerExtension()
        extension.isExcludeOutput = true

        IdeaModuleShape().includeOutput(model)

        assertFalse("the output is excluded", extension.isExcludeOutput)
    }

    fun testOnASmallIdeTheShapeChangesNothing() = withRootModel { model ->
        val extension = model.compilerExtension()
        extension.isExcludeOutput = true
        val before = extension.settings()

        BaseModuleShape().buildOutput(model, BUILD, "hub", ownsBeams = true)
        BaseModuleShape().includeOutput(model)

        assertEquals(before, extension.settings())
    }

    /** [body] given a modifiable root model of the fixture's module, then disposed uncommitted. */
    private fun withRootModel(body: (ModifiableRootModel) -> Unit) {
        val model = ModuleRootManager.getInstance(module).modifiableModel
        try {
            body(model)
        } finally {
            WriteAction.run<Throwable>(model::dispose)
        }
    }

    private fun ModifiableRootModel.compilerExtension(): CompilerModuleExtension =
        getModuleExtension(CompilerModuleExtension::class.java)

    private fun CompilerModuleExtension.settings(): List<Any?> =
        listOf(isCompilerOutputPathInherited, compilerOutputUrl, compilerOutputUrlForTests, isExcludeOutput)

    private companion object {
        const val BUILD = "/work/hub/_build"
    }
}

/** [extension]'s module builds [app]'s beams where Mix does under [build]: `_build/dev` and `_build/test`. */
internal fun assertBuildsUnder(extension: CompilerModuleExtension, build: VirtualFile, app: String) {
    assertFalse("$app's output is inherited", extension.isCompilerOutputPathInherited)
    assertEquals("$app's output", "${build.url}/_build/dev/lib/$app/ebin", extension.compilerOutputUrl)
    assertEquals("$app's test output", "${build.url}/_build/test/lib/$app/ebin", extension.compilerOutputUrlForTests)
}
