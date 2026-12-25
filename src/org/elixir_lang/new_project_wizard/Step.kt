package org.elixir_lang.new_project_wizard

import com.intellij.execution.ExecutionException
import com.intellij.execution.configurations.GeneralCommandLine
import com.intellij.execution.process.CapturingProcessHandler
import com.intellij.execution.process.ProcessOutput
import com.intellij.ide.highlighter.ModuleFileType
import com.intellij.ide.util.projectWizard.WizardContext
import com.intellij.ide.wizard.AbstractNewProjectWizardStep
import com.intellij.ide.wizard.NewProjectWizardBaseData
import com.intellij.ide.wizard.NewProjectWizardBaseData.Companion.baseData
import com.intellij.ide.wizard.NewProjectWizardStep
import com.intellij.notification.NotificationGroupManager
import com.intellij.notification.NotificationType
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.module.Module
import com.intellij.openapi.observable.properties.ObservableMutableProperty
import com.intellij.openapi.observable.properties.ObservableProperty
import com.intellij.openapi.observable.util.not
import com.intellij.openapi.progress.ProgressIndicator
import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.progress.Task
import com.intellij.openapi.project.Project
import com.intellij.openapi.projectRoots.Sdk
import com.intellij.openapi.util.io.FileUtil
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VfsUtil
import com.intellij.ui.dsl.builder.*
import com.intellij.util.concurrency.annotations.RequiresEdt
import org.elixir_lang.Mix
import org.elixir_lang.mix.Project.MIX_EXS
import org.elixir_lang.module.ElixirModuleBuilder
import org.elixir_lang.sdk.choice.SdkChoicePanel
import org.elixir_lang.sdk.choice.follow
import org.elixir_lang.sdk.choice.pickRefusal
import org.elixir_lang.sdk.choice.wizardChooserPanel
import org.elixir_lang.sdk.condition.SdkRefusals
import org.elixir_lang.sdk.condition.SdkRefused
import org.elixir_lang.tool_manager.ToolManagerOptIns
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
    override val sdkProperty = propertyGraph.property<Sdk?>(null)
    private val optInsProperty = propertyGraph.property<ToolManagerOptIns?>(null)
    override val mixNewAppProperty = propertyGraph.property("")
    override val mixNewModuleProperty = propertyGraph.property("")
    override val mixNewSupProperty = propertyGraph.property(false)
    override val mixNewUmbrellaProperty = propertyGraph.property(false)

    override var sdk by sdkProperty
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
            row("Elixir SDK:") {
                elixirSdkChooser(context, sdkProperty, optInsProperty, pathProperty).align(AlignX.FILL)
            }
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

    override fun setupProject(project: Project) {
        if (!ProjectProcesses.ask(project)) return

        try {
            val sdk = this.sdk!!
            val projectDirectory = context.projectDirectory
            val commandLine = mixNewCommandLine(project, sdk)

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

            commitModule(project, sdk)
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
     * `mix new` for this step's answers, with [sdk]. [project] adopts the tool manager opt-ins the chooser ticked only
     * once the module is made, so `mix new` takes their environment as pending. The tool manager is asked about the
     * location, as the offer was, not about `mix new`'s working directory.
     */
    internal fun mixNewCommandLine(project: Project, sdk: Sdk): GeneralCommandLine {
        val environment = toolManagerEnvironment(project, optInsProperty.get(), Paths.get(path))

        val commandLine =
            Mix.commandLine(
                emptyMap(), context.projectDirectory.toString(), sdk, project = project, toolManagerEnvironment = environment
            )
        commandLine.addParameters(MixNewOptions.parameters(mixNewApp, mixNewModule, mixNewSup, mixNewUmbrella))

        return commandLine
    }

    /**
     * Commits the module `mix new` made, with [sdk] as its Elixir SDK, into the module model the wizard hands over, so
     * Project Structure's Cancel drops it; with none handed, into the project's.
     */
    @Suppress("DEPRECATION") // The key the wizard hands its model under; UIWizardUtil.setupProjectFromBuilder, its replacement, is @Internal.
    internal fun commitModule(project: Project, sdk: Sdk): List<Module> =
        moduleBuilder(sdk).commit(project, context.getUserData(NewProjectWizardStep.MODIFIABLE_MODULE_MODEL_KEY))

    /**
     * The builder of the module `mix new` made, which writes [sdk] as its Elixir SDK. It is named and placed from this
     * step's name and location, as `IntelliJNewProjectWizardStep.configureModuleBuilder` does: left unset, New Module
     * would write the project's own module file.
     */
    private fun moduleBuilder(sdk: Sdk): ElixirModuleBuilder {
        val projectDirectory = context.projectDirectory.toString()
        val builder = ElixirModuleBuilder()
        builder.name = name
        builder.moduleFilePath = FileUtil.toSystemDependentName(Paths.get(projectDirectory, name + ModuleFileType.DOT_DEFAULT_EXTENSION).toString())
        builder.contentEntryPath = FileUtil.toSystemDependentName(projectDirectory)
        builder.elixirSdk = sdk
        builder.toolManagerOptIns = optInsProperty.get()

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

/**
 * The chooser's panel over the table's Elixir SDKs that run where [locationProperty]'s directory is. The pick is
 * [sdkProperty], and the tool manager opt-ins handed over with it are [optInsProperty]. Create is refused until there is
 * a pick, and for one with no Erlang SDK, which `mix new` needs.
 */
@RequiresEdt
fun Row.elixirSdkChooser(
    context: WizardContext,
    sdkProperty: ObservableMutableProperty<Sdk?>,
    optInsProperty: ObservableMutableProperty<ToolManagerOptIns?>,
    locationProperty: ObservableProperty<String>,
): Cell<SdkChoicePanel> {
    fun locationDirectory(): String? = locationProperty.get().takeUnless(String::isBlank)

    val panel = wizardChooserPanel(context, context.disposable, locationDirectory(), ProcessStart::NewLocation) {
        sdkProperty.set(it?.entry?.sdk)
        optInsProperty.set(it?.optIns)
    }

    // Add...'s home chooser opens where the project goes.
    panel.follow(locationDirectory())
    locationProperty.afterChange(context.disposable) { panel.follow(locationDirectory()) }

    return cell(panel).validationOnApply { pickRefusal(sdkProperty.get())?.let { error(it) } }
}
