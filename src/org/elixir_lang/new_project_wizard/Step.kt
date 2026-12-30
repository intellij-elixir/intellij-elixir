package org.elixir_lang.new_project_wizard

import com.intellij.execution.ExecutionException
import com.intellij.execution.configurations.GeneralCommandLine
import com.intellij.execution.process.CapturingProcessHandler
import com.intellij.execution.process.ProcessOutput
import com.intellij.ide.highlighter.ModuleFileType
import com.intellij.ide.wizard.AbstractNewProjectWizardStep
import com.intellij.ide.wizard.NewProjectWizardBaseData
import com.intellij.ide.wizard.NewProjectWizardBaseData.Companion.baseData
import com.intellij.ide.wizard.NewProjectWizardStep
import com.intellij.notification.NotificationGroupManager
import com.intellij.notification.NotificationType
import com.intellij.openapi.components.service
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.module.Module
import com.intellij.openapi.observable.util.not
import com.intellij.openapi.progress.ProgressIndicator
import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.progress.Task
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.DialogPanel
import com.intellij.openapi.ui.ValidationInfo
import com.intellij.openapi.util.io.FileUtil
import com.intellij.openapi.util.io.toNioPathOrNull
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VfsUtil
import com.intellij.ui.dsl.builder.*
import com.intellij.util.ui.UIUtil
import org.elixir_lang.Mix
import org.elixir_lang.mix.Project.MIX_EXS
import org.elixir_lang.mix.project.found.SeenMixProjects
import org.elixir_lang.module.ElixirModuleBuilder
import org.elixir_lang.sdk.choice.PlannedModule
import org.elixir_lang.sdk.choice.PlannedSdks
import org.elixir_lang.sdk.choice.WizardSdkRows
import org.elixir_lang.sdk.condition.SdkRefusals
import org.elixir_lang.sdk.condition.SdkRefused
import org.elixir_lang.tool_manager.toolManagerEnvironment
import org.elixir_lang.trust.ProcessStart
import org.elixir_lang.trust.ProjectProcesses
import java.io.IOException
import java.nio.file.Path
import java.nio.file.Paths
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import kotlin.io.path.createDirectories
import kotlin.io.path.exists

// Based on [NewPythonProjectStep](https://github.com/JetBrains/intellij-community/blob/7bb876b50c1601c8563c444d5f133dd19247e814/python/src/com/jetbrains/python/newProject/NewProjectWizardPythonData.kt#L74)
class Step(parent: NewProjectWizardStep) : AbstractNewProjectWizardStep(parent),
                                           NewProjectWizardBaseData by parent.baseData!!,
                                           Data {
    /** The SDK rows, once the page is built. */
    internal lateinit var rows: WizardSdkRows
        private set

    /** What [rows] gave at Create. */
    internal var plannedSdks: PlannedSdks? = null
        private set

    override val mixNewAppProperty = propertyGraph.property("")
    override val mixNewModuleProperty = propertyGraph.property("")
    override val mixNewSupProperty = propertyGraph.property(false)
    override val mixNewUmbrellaProperty = propertyGraph.property(false)

    override var mixNewApp by mixNewAppProperty
    override var mixNewModule by mixNewModuleProperty
    override var mixNewSup by mixNewSupProperty
    override var mixNewUmbrella by mixNewUmbrellaProperty

    /** The app `mix new` makes: `--app`, or when it is blank the folder's name, which is this step's name. */
    private val otpAppName: String
        get() = mixNewApp.ifBlank { name }

    // Based on [IntelliJNewProjectWizardStep.setupUI](https://github.com/JetBrains/intellij-community/blob/dcb0ce2edd2c3b1dffb7e60103898acd5b913cfb/java/idea-ui/src/com/intellij/ide/projectWizard/generators/IntelliJNewProjectWizardStep.kt#L77-L124)
    override fun setupUI(builder: Panel) {
        with(builder) {
            rows = sdkRows()
            row {
                cell(rows.sdkRows.rowsPanel)
                    .align(AlignX.FILL)
                    // The rows outline their own fields.
                    .validationOnApply { rows.refusals(::otherFieldsPass).firstOrNull()?.let { ValidationInfo(it.message) } }
            }
            onApply { plannedSdks = rows.planned() }
            @Suppress("DialogTitleCapitalization")
            collapsibleGroup("mix new Options") {
                row("--app") {
                    textField()
                        .bindText(mixNewAppProperty)
                        .align(AlignX.FILL)
                        .validationOnApply {
                            val rule = "Application name must start with a lowercase ASCII letter, followed by " +
                                    "lowercase ASCII letters, numbers, or underscores"
                            when {
                                otpAppName.matches(APPLICATION_NAME_REGEX) -> null
                                mixNewApp.isBlank() -> error(
                                    "$rule, got: \"$otpAppName\". The application name is inferred from the path, " +
                                            "if you'd like to explicitly name the application set --app"
                                )
                                else -> error("$rule.")
                            }
                        }
                }.bottomGap(BottomGap.SMALL)
                row("--module") {
                    textField()
                        .bindText(mixNewModuleProperty)
                        .align(AlignX.FILL)
                }.bottomGap(BottomGap.SMALL)
                row {
                    checkBox("--sup")
                        .bindSelected(mixNewSupProperty)
                        .enabledIf(!mixNewUmbrellaProperty)
                        .comment("Not available for umbrella projects: an umbrella root has no application to supervise.")
                }.bottomGap(BottomGap.SMALL)
                row {
                    checkBox("--umbrella")
                        .bindSelected(mixNewUmbrellaProperty)
                }
            }
        }
    }

    /** The rows for the module `mix new` makes, which follow this wizard's name and location. */
    private fun sdkRows(): WizardSdkRows {
        // Its pins are its location's, as its own folder isn't made yet.
        fun location(): String? = path.takeUnless(String::isBlank)
        fun folder(): Path? = location()?.toNioPathOrNull()

        val rows = WizardSdkRows(context, location(), listOf(PlannedModule(name, folder())), ProcessStart::NewLocation, context.disposable)
        pathProperty.afterChange(context.disposable) { rows.follow(location(), listOf(folder())) }
        nameProperty.afterChange(context.disposable) { rows.rename(it) }
        return rows
    }

    /**
     * Whether every other field of the page passes Create, those of the steps it shares the page with included. The
     * platform checks every field whichever refuses, so an entry made for a refused Create would outlive a Cancel.
     */
    private fun otherFieldsPass(): Boolean {
        val rowsPanel = rows.sdkRows.rowsPanel
        return UIUtil.uiParents(rowsPanel, true).filter(DialogPanel::class.java).all { page ->
            page.validationsOnApply.filterKeys { it !== rowsPanel }.values.flatten().all { it.validate()?.okEnabled != false }
        }
    }

    override fun setupProject(project: Project) {
        if (!ProjectProcesses.ask(project)) return

        try {
            val planned = plannedSdks!!
            val projectDirectory = context.projectDirectory
            val commandLine = mixNewCommandLine(project, planned)

            // Modal: the wizard needs the project made by the time this returns.
            val processOutput = ProgressManager
                .getInstance()
                .run(object : Task.WithResult<ProcessOutput?, Exception>(
                    project,
                    "mix new $projectDirectory",
                    true
                ) {
                    override fun compute(indicator: ProgressIndicator): ProcessOutput? {
                        indicator.isIndeterminate = true

                        return if (projectDirectory.resolve(MIX_EXS).exists()) null else mixNew(projectDirectory, commandLine)
                    }
                })

            val failure = when {
                processOutput == null -> "$projectDirectory already has a Mix project"
                processOutput.isCancelled -> return
                processOutput.isTimeout -> throw TimeoutException()
                processOutput.exitCode != 0 -> processOutput.stderr.replace(Regex("\u001B\\[[;\\d]*m"), "")
                else -> null
            }
            if (failure != null) {
                @Suppress("DialogTitleCapitalization")
                NotificationGroupManager
                    .getInstance()
                    .getNotificationGroup("Elixir")
                    .createNotification("mix new failed", failure, NotificationType.ERROR)
                    // project will fail to initialize and not have a window, so don't use `project`
                    .notify(null)

                throw IOException("mix new failed: $failure")
            }

            super.setupProject(project)

            commitModule(project, planned)
        } catch (e: SdkRefused) {
            SdkRefusals.report(project, "mix new", listOf(e.refusal))
        } catch (e: ExecutionException) {
            Logger.getInstance(javaClass).warn("mix new failed", e)
            throw e
        } catch (ioException: IOException) {
            Logger.getInstance(javaClass).error(ioException)

            throw ioException
        }
    }

    /** Runs `mix new` in [projectDirectory], which may already exist, and loads what it made into the VFS. */
    private fun mixNew(projectDirectory: Path, commandLine: GeneralCommandLine): ProcessOutput {
        projectDirectory.createDirectories()
        val handler = CapturingProcessHandler(commandLine)
        // `mix new` asks before it overwrites a file, and keeps the file when there is no answer to read.
        handler.processInput.close()
        val output = handler.runProcess(TimeUnit.SECONDS.toMillis(30).toInt())

        if (output.exitCode == 0) {
            // mix new wrote the whole project from an external process, so none of it is in VFS.
            // Refresh before configuring the module: the folder-mark scans that run later use
            // findChild, which answers from the cached child list rather than going to disk, and
            // would otherwise never see this project's mix.exs.
            LocalFileSystem
                .getInstance()
                .refreshAndFindFileByNioFile(projectDirectory)
                ?.let { VfsUtil.markDirtyAndRefresh(false, true, true, it) }
        }

        return output
    }

    /**
     * `mix new` for this step's answers, with [planned]'s SDK. [project] adopts the tool manager [planned] chose only once
     * the module is made, so `mix new` takes its environment as pending. The tool manager is asked about the
     * location, as the offer was, not about `mix new`'s working directory.
     */
    internal fun mixNewCommandLine(project: Project, planned: PlannedSdks): GeneralCommandLine {
        val environment = toolManagerEnvironment(project, planned.optIns, Paths.get(path))

        val commandLine =
            Mix.commandLine(
                emptyMap(), context.projectDirectory.toString(), planned.sdk!!, project = project, toolManagerEnvironment = environment
            )
        commandLine.addParameters(MixNewOptions.parameters(mixNewApp, mixNewModule, mixNewSup, mixNewUmbrella))

        return commandLine
    }

    /**
     * Commits the module `mix new` made, with the SDKs [planned], into the module model the wizard hands over, so
     * Project Structure's Cancel drops it; with none handed, into the project's.
     */
    @Suppress("DEPRECATION") // The key the wizard hands its model under; UIWizardUtil.setupProjectFromBuilder, its replacement, is @Internal.
    internal fun commitModule(project: Project, planned: PlannedSdks): List<Module> {
        val model = context.getUserData(NewProjectWizardStep.MODIFIABLE_MODULE_MODEL_KEY)
        if (model != null) {
            // Cancel keeps the folder, which would otherwise be a new Mix project that lacks a module.
            val folder = LocalFileSystem.getInstance().findFileByNioFile(context.projectDirectory)
            project.service<SeenMixProjects>().record(listOfNotNull(folder))
        }
        return moduleBuilder(planned).commit(project, model)
    }

    /**
     * The builder of the module `mix new` made, which writes [planned]. It is named and placed from this
     * step's name and location, as `IntelliJNewProjectWizardStep.configureModuleBuilder` does: left unset, New Module
     * would write the project's own module file.
     */
    private fun moduleBuilder(planned: PlannedSdks): ElixirModuleBuilder {
        val projectDirectory = context.projectDirectory.toString()
        val builder = ElixirModuleBuilder()
        builder.name = name
        builder.moduleFilePath = FileUtil.toSystemDependentName(Paths.get(projectDirectory, name + ModuleFileType.DOT_DEFAULT_EXTENSION).toString())
        builder.contentEntryPath = FileUtil.toSystemDependentName(projectDirectory)
        builder.plannedSdks = planned

        // Set the source paths even when there are none: JavaModuleBuilder.getSourcePaths()
        // creates and returns <contentRoot>/src when they were never set at all, which would
        // leave a stray empty src/ in an umbrella root.
        builder.sourcePaths = MixNewOptions
            .sourcePath(projectDirectory, mixNewUmbrella)
            ?.let { listOf(com.intellij.openapi.util.Pair(it, "")) }
            .orEmpty()
        builder.otpAppName = otpAppName
        builder.ownsBeams = !mixNewUmbrella

        return builder
    }
}

private val APPLICATION_NAME_REGEX: Regex = Regex("[a-z]([a-z0-9_])*")
