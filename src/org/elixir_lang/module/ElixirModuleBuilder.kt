package org.elixir_lang.module

import com.intellij.ide.util.projectWizard.*
import com.intellij.openapi.module.ModifiableModuleModel
import com.intellij.openapi.module.Module
import com.intellij.openapi.module.ModuleType
import com.intellij.openapi.options.ConfigurationException
import com.intellij.openapi.projectRoots.Sdk
import com.intellij.openapi.projectRoots.SdkTypeId
import com.intellij.openapi.roots.ModifiableRootModel
import com.intellij.openapi.roots.ui.configuration.ModulesProvider
import com.intellij.util.concurrency.annotations.RequiresEdt
import org.elixir_lang.Icons
import org.elixir_lang.mix.Project
import org.elixir_lang.mix.project.ModuleShape
import org.elixir_lang.mix.project.found.Umbrellas
import org.elixir_lang.sdk.choice.PlannedSdks
import org.elixir_lang.sdk.choice.TakesSdkPick
import org.elixir_lang.sdk.choice.TakesSdkRows
import org.elixir_lang.sdk.elixir.Type.Companion.instance
import org.elixir_lang.tool_manager.ToolManagerOptIns
import javax.swing.Icon
import javax.swing.JComponent

/**
 * Created by zyuyou on 2015/5/26.
 *
 */
class ElixirModuleBuilder : JavaModuleBuilder(), ModuleBuilderListener, TakesSdkPick, TakesSdkRows {
    override var elixirSdk: Sdk? = null
    override var toolManagerOptIns: ToolManagerOptIns? = null
    override var plannedSdks: PlannedSdks? = null

    /** The OTP app whose beams the module builds; the module's name when unset. */
    var otpAppName: String? = null

    /** Whether the module builds beams of its own: an umbrella root builds none. */
    var ownsBeams = false

    @RequiresEdt
    override fun commit(project: com.intellij.openapi.project.Project, model: ModifiableModuleModel?, modulesProvider: ModulesProvider?): List<Module>? {
        val modules = super.commit(project, model, modulesProvider) ?: return null
        plannedSdks?.writeTo(project, modules) ?: writePickTo(project, modules)
        return modules
    }

    @kotlin.jvm.Throws(ConfigurationException::class)
    override fun setupRootModel(rootModel: ModifiableRootModel) {
        addListener(this)
        super.setupRootModel(rootModel)
        val contentEntry = rootModel.contentEntries.single()
        val projectDirectory = contentEntry.file!!

        rootModel.removeContentEntry(contentEntry)
        Project.addFolders(rootModel, projectDirectory)
        val buildPath = Umbrellas.buildPathOf(rootModel.project, projectDirectory)
        ModuleShape.getInstance().buildOutput(rootModel, buildPath, otpAppName ?: name, ownsBeams)
    }

    override fun getModuleType(): ModuleType<*> = ElixirModuleType.getInstance()
    override fun isSuitableSdkType(sdkType: SdkTypeId): Boolean = sdkType === instance
    override fun getNodeIcon(): Icon = Icons.LANGUAGE

    override fun moduleCreated(module: Module) {
        ModuleShape.getInstance().projectSettings(module.project)
    }

    /** No SDK row: the module type's [org.elixir_lang.sdk.choice.SdkChoiceStep], shown before this step, asks for it. */
    override fun modifySettingsStep(settingsStep: SettingsStep): ModuleWizardStep = object : ModuleWizardStep() {
        override fun getComponent(): JComponent? = null

        override fun updateDataModel() {
            sourcePaths = emptyList()
        }
    }
}
