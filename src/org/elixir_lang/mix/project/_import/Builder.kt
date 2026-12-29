package org.elixir_lang.mix.project._import

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.WriteAction
import com.intellij.openapi.application.ex.ApplicationInfoEx
import com.intellij.openapi.components.service
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.module.ModifiableModuleModel
import com.intellij.openapi.module.Module
import com.intellij.openapi.options.ConfigurationException
import com.intellij.openapi.project.Project
import com.intellij.openapi.projectRoots.Sdk
import com.intellij.openapi.projectRoots.SdkTypeId
import com.intellij.openapi.roots.ui.configuration.ModulesProvider
import com.intellij.openapi.ui.Messages
import com.intellij.openapi.util.text.StringUtil
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.packaging.artifacts.ModifiableArtifactModel
import com.intellij.projectImport.ProjectImportBuilder
import com.intellij.util.concurrency.annotations.RequiresEdt
import org.elixir_lang.mix.Icons
import org.elixir_lang.mix.Project.createModulesForOtpApps
import org.elixir_lang.mix.project.ModuleShape
import org.elixir_lang.mix.project.OtpApp
import org.elixir_lang.mix.project.found.SeenMixProjects
import org.elixir_lang.mix.project.found.Umbrellas
import org.elixir_lang.module.isInProject
import org.elixir_lang.sdk.choice.TakesSdkPick
import org.elixir_lang.sdk.elixir.Type
import org.elixir_lang.tool_manager.ToolManagerOptIns
import java.io.IOException
import javax.swing.Icon

/**
 * Created by zyuyou on 15/7/1.
 * https://github.com/ignatov/intellij-erlang/blob/master/src/org/intellij/erlang/rebar/importWizard/RebarProjectImportBuilder.java
 */
class Builder : ProjectImportBuilder<OtpApp>(), TakesSdkPick {
    private var myProjectRoot: VirtualFile? = null
    private var myFoundOtpApps = emptyList<OtpApp>()
    private var mySelectedOtpApps = emptyList<OtpApp>()
    private var myNeedsScan: Boolean = false

    override var elixirSdk: Sdk? = null
    override var toolManagerOptIns: ToolManagerOptIns? = null

    override fun getIcon(): Icon = Icons.PROJECT
    override fun getName(): String = "Mix"
    override fun isSuitableSdkType(sdkType: SdkTypeId): Boolean = sdkType === Type.instance
    override fun getList(): List<OtpApp> {
        // Perform deferred scanning if needed
        if (myNeedsScan && myProjectRoot != null) {
            scanProjectRoot(myProjectRoot!!)
            myNeedsScan = false
        }
        return myFoundOtpApps
    }

    @Throws(ConfigurationException::class)
    override fun setList(selectedOtpApps: List<OtpApp>?) {
        if (selectedOtpApps != null) {
            mySelectedOtpApps = selectedOtpApps
        }
    }

    override fun isMarked(otpApp: OtpApp?): Boolean = otpApp != null && mySelectedOtpApps.contains(otpApp)
    override fun setOpenProjectSettingsAfter(openProjectSettingsAfter: Boolean) {}

    override fun cleanup() {
        myProjectRoot = null
        myFoundOtpApps = emptyList()
        mySelectedOtpApps = emptyList()
        myNeedsScan = false
    }

    /**
     * check for reusing *.iml or *.eml
     *
     */
    override fun validate(currentProject: Project?, project: Project): Boolean {
        if (!findIdeaModuleFiles(mySelectedOtpApps, myProjectRoot)) {
            return true
        }

        var resultCode = Messages.CANCEL
        ApplicationManager.getApplication().invokeAndWait {
            resultCode = Messages.showYesNoCancelDialog(
                ApplicationInfoEx.getInstanceEx().fullApplicationName + " module files found:\n\n" +
                        StringUtil.join(myFoundOtpApps, { importedOtpApp ->
                            val ideaModuleFile = importedOtpApp.ideaModuleFile
                            if (ideaModuleFile != null) "    " + ideaModuleFile.path + "\n" else ""
                        }, "") + "\nWould you like to reuse them?",
                "Module Files Found",
                Messages.getQuestionIcon()
            )
        }

        return when (resultCode) {
            Messages.YES -> true
            Messages.NO -> try {
                ApplicationManager.getApplication().invokeAndWait {
                    deleteIdeaModuleFiles(mySelectedOtpApps)
                }
                true
            } catch (e: IOException) {
                LOG.error(e)
                false
            }

            else -> false
        }
    }

    @RequiresEdt
    override fun commit(
        project: Project,
        moduleModel: ModifiableModuleModel?,
        modulesProvider: ModulesProvider,
        artifactModel: ModifiableArtifactModel?
    ): List<Module> {
        val modules = createModulesForOtpApps(project, mySelectedOtpApps, moduleModel, myProjectRoot)
        // The unticked apps too, so no later open makes them modules.
        project.service<SeenMixProjects>().record(myFoundOtpApps.map(OtpApp::root))

        // Project Structure's OK then has no module of this import to add, so none to save the opt-ins with.
        if (moduleModel != null && modules.all(::isInProject)) toolManagerOptIns = null
        writePickTo(project, modules)

        ModuleShape.getInstance().projectSettings(project)

        return modules
    }

    fun setProjectRoot(projectRoot: VirtualFile) {
        if (projectRoot == myProjectRoot) {
            return
        }

        myProjectRoot = projectRoot
        myNeedsScan = true
    }

    private fun scanProjectRoot(projectRoot: VirtualFile) {
        val unitTestMode = ApplicationManager.getApplication().isUnitTestMode

        // Run the scanning in a modal task to avoid EDT slow operations
        val task = object : com.intellij.openapi.progress.Task.Modal(null, "Scanning for Mix Projects", true) {
            override fun run(indicator: com.intellij.openapi.progress.ProgressIndicator) {
                if (!unitTestMode) {
                    Umbrellas.ownDepsPathsOf(projectRoot).forEach { projectRoot.fileSystem.refreshAndFindFileByPath(it) }
                }
                myFoundOtpApps = org.elixir_lang.mix.Project.findOtpApps(null, projectRoot, indicator)
                mySelectedOtpApps = myFoundOtpApps
            }
        }
        com.intellij.openapi.progress.ProgressManager.getInstance().run(task)
    }

    companion object {
        private val LOG = Logger.getInstance(Builder::class.java)
    }
}

@Throws(IOException::class)
private fun deleteIdeaModuleFiles(otpApps: List<OtpApp>) {
    var failure: IOException? = null

    WriteAction.run<Throwable> {
        for (otpApp in otpApps) {
            val ideaModuleFile = otpApp.ideaModuleFile ?: continue
            try {
                ideaModuleFile.delete(otpApp)
                otpApp.ideaModuleFile = null
            } catch (e: IOException) {
                failure = e
            }
        }
    }

    failure?.let { throw it }
}

private fun findIdeaModuleFiles(otpApps: List<OtpApp>, projectRoot: VirtualFile?): Boolean {
    val moduleNames = org.elixir_lang.mix.Project.moduleNameForOtpApps(otpApps, projectRoot)
    var ideaModuleFileExists = false
    for (otpApp in otpApps) {
        val ideaModuleName = moduleNames[otpApp] ?: otpApp.name
        val ideaModuleFile = otpApp.root.findChild("$ideaModuleName.iml") ?: otpApp.root.findChild("$ideaModuleName.eml")
        if (ideaModuleFile != null) {
            ideaModuleFileExists = true
            otpApp.ideaModuleFile = ideaModuleFile
        }
    }

    return ideaModuleFileExists
}
