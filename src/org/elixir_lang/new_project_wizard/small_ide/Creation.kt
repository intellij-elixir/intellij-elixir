package org.elixir_lang.new_project_wizard.small_ide

import com.intellij.execution.ExecutionException
import com.intellij.execution.configurations.GeneralCommandLine
import com.intellij.ide.RecentProjectsManager
import com.intellij.openapi.application.EDT
import com.intellij.openapi.application.ReadAction
import com.intellij.openapi.application.readAction
import com.intellij.openapi.components.service
import com.intellij.openapi.module.Module
import com.intellij.openapi.module.ModuleManager
import com.intellij.openapi.progress.coroutineToIndicator
import com.intellij.openapi.project.Project
import com.intellij.openapi.project.ProjectManager
import com.intellij.openapi.roots.ModuleRootManager
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.openapi.wm.IdeFocusManager
import com.intellij.platform.ModuleAttachListener
import com.intellij.platform.ide.progress.ModalTaskOwner
import com.intellij.platform.ide.progress.TaskCancellation
import com.intellij.platform.ide.progress.withBackgroundProgress
import com.intellij.platform.ide.progress.withModalProgress
import com.intellij.projectImport.ProjectOpenProcessor
import com.intellij.util.concurrency.annotations.RequiresEdt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.elixir_lang.Mix
import org.elixir_lang.mix.Project.MIX_EXS
import org.elixir_lang.mix.project.OpenProcessor
import org.elixir_lang.mix.project.OtpApp
import org.elixir_lang.mix.project.found.CreatedMixProjects
import org.elixir_lang.mix.project.found.HeldModules
import org.elixir_lang.mix.project.found.ModuleThere
import org.elixir_lang.mix.project.found.ModulesThere
import org.elixir_lang.mix.project.found.folder
import org.elixir_lang.mix.project.found.makeModules
import org.elixir_lang.new_project_wizard.MixNew
import org.elixir_lang.sdk.condition.SdkRefused
import org.elixir_lang.tool_manager.toolManagerEnvironment
import org.elixir_lang.trust.ProcessStart
import org.elixir_lang.trust.ProjectTrust
import org.elixir_lang.util.ElixirAppCoroutineService
import java.nio.file.Path

/** Makes the project [answer] describes at [location] with `mix new`, and opens it once that succeeds. */
internal class Creation(private val location: Path, private val answer: NewProjectAnswer) {
    /** Starts it, on the application's scope as the page goes once a project opens, and runs [ended] on the EDT after it. */
    @RequiresEdt
    fun start(ended: () -> Unit) {
        val host = host()
        service<ElixirAppCoroutineService>().scope.launch {
            try {
                // Or the host makes the new folder's module first, and the platform can't attach one of the same name.
                if (host == null) create(null) else host.service<CreatedMixProjects>().holding(location) { create(host) }
            } finally {
                withContext(NonCancellable) { onEdt(ended) }
            }
        }
    }

    /** The open project Create was pressed over, which the new one may replace or be attached to. */
    private fun host(): Project? =
        IdeFocusManager.getGlobalInstance().lastFocusedFrame?.project?.takeUnless(Project::isDefault)
            ?: ProjectManager.getInstance().openProjects.lastOrNull()

    private suspend fun create(host: Project?) {
        if (answer.refusal != null) return onEdt { MixNew.sayRefused(answer.refusal) }
        // Made first, so an SDK it refuses leaves no folder.
        val commandLine = try {
            commandLine()
        } catch (e: SdkRefused) {
            return onEdt { MixNew.sayRefused(project = null, e.refusal) }
        } catch (e: ExecutionException) {
            return onEdt { MixNew.say(MixNew.Outcome.Failed(e)) }
        }

        val outcome = mixNew(host, commandLine)
        if (outcome == MixNew.Outcome.Made) return open(host?.takeUnless(Project::isDisposed))
        onEdt { MixNew.ended(outcome, location, host?.takeUnless(Project::isDisposed)) }
    }

    private fun commandLine(): GeneralCommandLine = Mix.commandLine(
        environment = emptyMap(),
        workingDirectory = location.toString(),
        elixirSdk = checkNotNull(answer.planned.sdk),
        project = null,
        toolManagerEnvironment = toolManagerEnvironment(project = null, answer.planned.optIns, location),
        start = ProcessStart.NewLocation(location),
    ).apply { addParameters(answer.parameters) }

    private suspend fun mixNew(host: Project?, commandLine: GeneralCommandLine): MixNew.Outcome {
        val title = "mix new $location"
        // Kept here, as a cancelled progress gives no result.
        var ran: MixNew.Outcome? = null
        val run: suspend CoroutineScope.() -> MixNew.Outcome = {
            withContext(Dispatchers.IO) {
                coroutineToIndicator { indicator -> MixNew.run(location, commandLine, indicator).also { ran = it } }
            }
        }
        return try {
            if (host == null) {
                withModalProgress(ModalTaskOwner.guess(), title, TaskCancellation.cancellable(), run)
            } else {
                withBackgroundProgress(host, title, run)
            }
        } catch (@Suppress("IncorrectCancellationExceptionHandling") _: CancellationException) {
            // The progress's own Cancel, unless it is this coroutine's.
            currentCoroutineContext().ensureActive()
            MixNew.Outcome.Cancelled(leftMixProject = ran == MixNew.Outcome.Made || ran?.leftMixProject == true)
        }
    }

    private suspend fun open(host: Project?) {
        RecentProjectsManager.getInstance().setLastProjectCreationLocation(location.parent)
        ProjectTrust.trustNewProject(location)
        val mixExs = withContext(Dispatchers.IO) {
            val path = location.resolve(MIX_EXS)
            checkNotNull(LocalFileSystem.getInstance().refreshAndFindFileByNioFile(path)) { "mix new made no $path" }
        }
        val before = host?.let { modules(it) }.orEmpty()
        var written = false
        val attaching = Disposer.newDisposable("New Elixir project attached")
        try {
            host?.messageBus?.connect(attaching)?.subscribe(ModuleAttachListener.TOPIC, object : ModuleAttachListener {
                override fun afterAttach(module: Module, primaryModule: Module?, imlFile: Path, tasks: MutableList<suspend () -> Unit>) {
                    // First, so that no other task finds the module with no SDK.
                    tasks.add(0) { written = writeToAttached(host, module, mixExs) || written }
                }
            })
            val opened = ProjectOpenProcessor.EXTENSION_POINT_NAME.findExtensionOrFail(OpenProcessor::class.java)
                .openMixProject(mixExs, host, forceOpenInNewFrame = false) { project, modules ->
                    answer.planned.writeTo(project, modules.toList())
                }
            // PyCharm 2026.3 tells no listener of a module it attaches from its cache of an earlier project in the folder.
            if (opened == null && !written && host?.isDisposed == false) {
                (modules(host) - before).forEach { writeToAttached(host, it, mixExs) }
            }
        } finally {
            Disposer.dispose(attaching)
        }
    }

    /**
     * Gives [module], attached to [host] from the folder of [mixExs], its SDK, once it is an Elixir one, as the folder may have
     * had a module of its own. [host] makes the modules of the Mix projects below it.
     *
     * @return whether [module] is the new project's
     */
    private suspend fun writeToAttached(host: Project, module: Module, mixExs: VirtualFile): Boolean {
        val folder = mixExs.parent
        if (readAction { folder !in ModuleRootManager.getInstance(module).contentRoots }) return false
        val app = withContext(Dispatchers.IO) { OtpApp(folder, mixExs) }
        onEdt {
            val there = ReadAction.computeBlocking<ModulesThere, Throwable> { HeldModules.of(host).there(missingFiles = emptyMap()) }
            if (there.at(folder) != ModuleThere.Elixir) makeModules(host, listOf(app), there, handedModel = null, host.folder())
            answer.planned.writeToAttached(module)
        }
        return true
    }

    private suspend fun modules(host: Project): Set<Module> = readAction { ModuleManager.getInstance(host).modules.toSet() }

    private suspend fun onEdt(action: () -> Unit) = withContext(Dispatchers.EDT) { action() }
}
