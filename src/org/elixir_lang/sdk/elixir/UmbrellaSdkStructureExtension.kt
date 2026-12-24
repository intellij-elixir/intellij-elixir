package org.elixir_lang.sdk.elixir

import com.intellij.openapi.application.readAction
import com.intellij.openapi.module.ModuleManager
import com.intellij.openapi.options.ConfigurationException
import com.intellij.openapi.project.Project
import com.intellij.openapi.projectRoots.Sdk
import com.intellij.openapi.roots.ModuleRootManager
import com.intellij.openapi.roots.ModuleRootModel
import com.intellij.openapi.roots.ui.configuration.ModulesConfigurator
import com.intellij.openapi.roots.ui.configuration.ProjectStructureConfigurable
import com.intellij.openapi.roots.ui.configuration.projectRoot.ModuleStructureExtension
import com.intellij.platform.ide.progress.ModalTaskOwner
import com.intellij.platform.ide.progress.TaskCancellation
import com.intellij.platform.ide.progress.runWithModalProgressBlocking
import org.elixir_lang.facet.CapturedSdkModel
import org.elixir_lang.isElixirModule
import org.elixir_lang.sdk.condition.SdkConditions
import org.elixir_lang.sdk.elixir.ElixirSdkAssignment.Entry
import org.elixir_lang.sdk.elixir.UmbrellaSdkChanges.Answer

/**
 * Project Structure's Apply over its modules' Elixir SDKs: an umbrella's changed SDK goes to its apps, and an Apply that
 * would leave an app on another SDK, or a changed module on a broken one, is refused.
 */
internal class UmbrellaSdkStructureExtension : ModuleStructureExtension() {
    private var project: Project? = null

    override fun reset(project: Project) {
        this.project = project
    }

    override fun disposeUIResources() {
        project = null
    }

    override fun isModified(): Boolean = project?.let { modulesConfigurator(it).isModified } == true

    @Throws(ConfigurationException::class)
    override fun apply() {
        val project = project ?: return
        val configurator = modulesConfigurator(project)
        val modules = configurator.modules.toList()
        // A module added in this dialog has no saved entry: its `ModuleRootManager` answers its pending one.
        val existing = ModuleManager.getInstance(project).modules.toSet()
        val saved = modules.associateWith { if (it in existing) entry(ModuleRootManager.getInstance(it)) else Entry.Inherited }
        val rootModels = modules.associateWith(configurator::getRootModel)
        val pending = rootModels.mapValues { (_, rootModel) -> entry(rootModel) }
        val changes = UmbrellaSdkChanges(saved, pending)
        val covered = modules.filter { it.isElixirModule(configurator.facetsConfigurator.getFacetModel(it)) }
        val sdksModel = ProjectStructureConfigurable.getInstance(project).projectJdksModel
        val sdkModel = CapturedSdkModel(sdksModel, sdksModel.sdks)
        val sdks = rootModels.mapNotNull { (module, rootModel) -> sdkOf(rootModel)?.let { module to it } }.toMap()
        // A module that isn't Elixir's reads no project SDK as its Elixir SDK.
        val picks = sdks.filterKeys { it in changes.changed && (pending[it] is Entry.Named || it in covered) }
            .mapValues { (_, sdk) -> sdksModel.projectSdks[sdk] ?: sdk }
        if (covered.size < 2 && picks.isEmpty()) return

        // The platform writes the modules once this returns, so it waits for the answer.
        val (savedRoots, roots, broken) = runWithModalProgressBlocking(
            ModalTaskOwner.project(project),
            "Checking Elixir SDKs...",
            TaskCancellation.nonCancellable(),
        ) {
            readAction {
                Triple(
                    SdkConditions.umbrellaRoots(project),
                    ElixirSdkAssignment.appRoots(covered, rootModels::getValue),
                    picks.mapNotNull { (module, sdk) -> SdkPickRefusal.ofBroken(sdk, sdkModel)?.let { module to it } }.toMap(),
                )
            }
        }

        val given = when (val answer = changes.answer(savedRoots, roots, sdks.keys, broken, configurator.moduleModel::getActualName)) {
            is Answer.Refused -> throw ConfigurationException(answer.sentence)
            is Answer.Given -> answer.entries
        }
        for ((app, entry) in given) {
            if (pending[app] != entry) ElixirSdkAssignment.write(configurator.getOrCreateModuleEditor(app).modifiableRootModel, entry)
        }
    }

    private fun modulesConfigurator(project: Project): ModulesConfigurator =
        ProjectStructureConfigurable.getInstance(project).context.modulesConfigurator

    /** [rootModel]'s [Entry], an SDK renamed in this dialog under its new name: the rename may not have reached the module. */
    private fun entry(rootModel: ModuleRootModel): Entry = when (val entry = ElixirSdkAssignment.entry(rootModel)) {
        is Entry.Named -> Entry.Named(SdkRenames.getInstance().sdkNamed(entry.name)?.name ?: entry.name)
        else -> entry
    }

    /** The Elixir SDK of a module with [rootModel]; the Project page is applied before the modules, so the project SDK is its pick. */
    private fun sdkOf(rootModel: ModuleRootModel): Sdk? = ElixirSdkLookup.resolve(rootModel).sdk
}
