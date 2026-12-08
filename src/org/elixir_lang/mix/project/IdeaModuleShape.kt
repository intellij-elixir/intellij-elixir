package org.elixir_lang.mix.project

import com.intellij.compiler.CompilerWorkspaceConfiguration
import com.intellij.openapi.project.Project
import com.intellij.openapi.roots.CompilerModuleExtension
import com.intellij.openapi.roots.ModifiableRootModel
import com.intellij.openapi.vfs.VirtualFile
import org.elixir_lang.jps.shared.ElixirModuleTypeId.ELIXIR_MODULE_TYPE_ID

/** IntelliJ IDEA's: an Elixir module whose output is Mix's `_build`. */
internal class IdeaModuleShape : ModuleShape {
    override fun moduleTypeId(): String = ELIXIR_MODULE_TYPE_ID

    override fun buildOutput(rootModel: ModifiableRootModel, appRoot: VirtualFile, projectRoot: VirtualFile?, appName: String, ownsBeams: Boolean) {
        val extension = rootModel.getModuleExtension(CompilerModuleExtension::class.java)
        extension.inheritCompilerOutputPath(!ownsBeams)
        if (!ownsBeams) return

        val build = if (appRoot == projectRoot) appRoot else appRoot.parent.parent
        extension.setCompilerOutputPath("${build.url}/_build/dev/lib/$appName/ebin")
        extension.setCompilerOutputPathForTests("${build.url}/_build/test/lib/$appName/ebin")
    }

    /**
     * Phoenix EEx template line breakpoints need the output indexed, and the `elixir-include-compiler-output` converter
     * offers to convert any `ELIXIR_MODULE` that excludes it. Set explicitly: a module with no Java settings is saved
     * excluding it, and `JavaModuleBuilder` turns it on.
     */
    override fun includeOutput(rootModel: ModifiableRootModel) {
        rootModel.getModuleExtension(CompilerModuleExtension::class.java).isExcludeOutput = false
    }

    /** A rebuild would otherwise delete the beams Mix built in the modules' output. */
    override fun projectSettings(project: Project) {
        CompilerWorkspaceConfiguration.getInstance(project).CLEAR_OUTPUT_DIRECTORY = false
    }
}
