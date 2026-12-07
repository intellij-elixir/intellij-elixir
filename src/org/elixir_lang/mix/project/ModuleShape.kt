package org.elixir_lang.mix.project

import com.intellij.openapi.components.service
import com.intellij.openapi.module.ModuleTypeManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.roots.ModifiableRootModel
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.util.concurrency.annotations.RequiresEdt

/** What an OTP app's module looks like in this IDE: its type and build settings. */
interface ModuleShape {
    fun moduleTypeId(): String

    /**
     * Sets [rootModel]'s output: where Mix builds [appName]'s beams when [ownsBeams], under [projectRoot] when [appRoot] is
     * it and otherwise two folders up, as an umbrella's `apps/<app>` builds into the umbrella's `_build`. An app that owns
     * no beams, such as an umbrella root, inherits the project's.
     */
    fun buildOutput(rootModel: ModifiableRootModel, appRoot: VirtualFile, projectRoot: VirtualFile?, appName: String, ownsBeams: Boolean)

    /** Keeps [rootModel]'s output out of its excluded folders. */
    fun includeOutput(rootModel: ModifiableRootModel)

    /** Sets the project-wide build settings a project with OTP app modules takes. */
    @RequiresEdt
    fun projectSettings(project: Project)

    companion object {
        fun getInstance(): ModuleShape = service()
    }
}

/** An IDE with no compiler output settings: the IDE's own module type and nothing else. */
internal class BaseModuleShape : ModuleShape {
    override fun moduleTypeId(): String = ModuleTypeManager.getInstance().defaultModuleType.id

    override fun buildOutput(rootModel: ModifiableRootModel, appRoot: VirtualFile, projectRoot: VirtualFile?, appName: String, ownsBeams: Boolean) {}

    override fun includeOutput(rootModel: ModifiableRootModel) {}

    override fun projectSettings(project: Project) {}
}
