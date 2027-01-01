package org.elixir_lang.new_project_wizard

import com.intellij.execution.ExecutionException
import com.intellij.execution.configurations.GeneralCommandLine
import com.intellij.notification.Notification
import com.intellij.notification.NotificationType
import com.intellij.openapi.components.service
import com.intellij.openapi.progress.ProgressIndicator
import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.project.ProjectManager
import com.intellij.openapi.ui.Messages
import com.intellij.openapi.util.text.HtmlChunk
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VfsUtil
import com.intellij.util.concurrency.ThreadingAssertions
import com.intellij.util.concurrency.annotations.RequiresBackgroundThread
import com.intellij.util.ui.IoErrorText
import org.elixir_lang.mix.Project.MIX_EXS
import org.elixir_lang.mix.mixMessage
import org.elixir_lang.mix.project.found.SeenMixProjects
import org.elixir_lang.run.ElixirCapturingProcessHandler
import org.elixir_lang.sdk.condition.SdkRefusal
import org.elixir_lang.sdk.condition.SdkRefusals
import java.io.IOException
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.exists
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/** Runs `mix new`, and says why it made nothing. */
internal object MixNew {
    sealed interface Outcome {
        /** Whether a run that wasn't [Made] left a `mix.exs` at the location. */
        val leftMixProject: Boolean get() = false

        data object Made : Outcome

        /** [reason] is plain text. */
        data class Failed(val reason: String, override val leftMixProject: Boolean = false) : Outcome {
            /** The process, or its command line, couldn't be made. */
            constructor(e: ExecutionException) : this(e.message ?: e.toString())
        }

        data class Cancelled(override val leftMixProject: Boolean = false) : Outcome
    }

    /** Why [run] makes no project at [location], or null when it may. */
    @RequiresBackgroundThread
    fun refusalAt(location: Path): String? =
        if (location.resolve(MIX_EXS).exists()) "$location already has a Mix project" else null

    /**
     * Runs [commandLine], a `mix new`, in [location], which may already exist, and deletes nothing there. A Mix project it
     * leaves there is loaded into the VFS, whatever the outcome.
     */
    @RequiresBackgroundThread
    fun run(
        location: Path,
        commandLine: GeneralCommandLine,
        indicator: ProgressIndicator,
        timeout: Duration = 30.seconds,
    ): Outcome {
        ThreadingAssertions.assertBackgroundThread()
        refusalAt(location)?.let { return Outcome.Failed(it) }

        return try {
            location.createDirectories()
            val handler = ElixirCapturingProcessHandler(commandLine)
            // `mix new` asks before it overwrites a file, and keeps the file when there is no answer to read.
            handler.processInput.close()
            val output = handler.runProcessWithProgressIndicator(indicator, timeout.inWholeMilliseconds.toInt())

            val wroteMixExs = location.resolve(MIX_EXS).exists()
            if (wroteMixExs) refresh(location)

            when {
                output.isCancelled || indicator.isCanceled -> Outcome.Cancelled(wroteMixExs)
                output.isTimeout -> Outcome.Failed("mix new didn't finish in ${timeout.inWholeSeconds} seconds.", wroteMixExs)
                output.exitCode != 0 -> Outcome.Failed(output.mixMessage() ?: "mix new exited with code ${output.exitCode}.", wroteMixExs)
                else -> Outcome.Made
            }
        } catch (e: ExecutionException) {
            Outcome.Failed(e)
        } catch (e: IOException) {
            Outcome.Failed(IoErrorText.message(e))
        }
    }

    /**
     * Records the Mix project at [location] as one [project] has seen: Cancel, or a `mix new` that fails halfway, keeps the
     * folder, which would otherwise be a new Mix project that lacks a module.
     */
    fun recordAsSeen(project: Project, location: Path) {
        val folder = LocalFileSystem.getInstance().findFileByNioFile(location)
        project.service<SeenMixProjects>().record(listOfNotNull(folder))
    }

    /**
     * Ends a run at [location] that answered [outcome]: where it made nothing, records the Mix project it may have left as
     * seen in [project], the one that stays open, if any, and says why.
     */
    fun ended(outcome: Outcome, location: Path, project: Project?) {
        if (outcome.leftMixProject && project != null) recordAsSeen(project, location)
        say(outcome)
    }

    /** Says why [outcome] made nothing, if the user doesn't know. */
    fun say(outcome: Outcome) {
        if (outcome !is Outcome.Failed) return

        @Suppress("DialogTitleCapitalization")
        val title = "mix new failed"
        sayInDialogOr(title, outcome.reason) {
            Notification("Elixir", title, HtmlChunk.text(outcome.reason).toString(), NotificationType.ERROR).notify(null)
        }
    }

    /** Says that `mix new` can't run for [refusal], in [project], or in the application's notifications when there is none yet. */
    fun sayRefused(project: Project?, refusal: SdkRefusal) =
        sayInDialogOr(SdkRefusals.title("mix new"), refusal.sentence) {
            SdkRefusals.report(project, "mix new", listOf(refusal))
        }

    /** [sayRefused], which [sentence] says. */
    fun sayRefused(sentence: String) =
        sayInDialogOr(SdkRefusals.title("mix new"), sentence) {
            SdkRefusals.report(project = null, "mix new", emptyList(), listOf(sentence))
        }

    /** The welcome window shows no notification, so with no project open a dialog says it. */
    private fun sayInDialogOr(title: String, message: String, notify: () -> Unit) {
        if (ProjectManager.getInstance().openProjects.isEmpty()) {
            Messages.showErrorDialog(HtmlChunk.html().addText(message).toString(), title)
        } else {
            notify()
        }
    }

    /**
     * `mix new` writes from an external process, so the VFS doesn't have what it left. What looks there next, the
     * folder-mark scans of a module made or [recordAsSeen], can answer from a cached child list
     * and would never see it.
     *
     * Not cancellable: a Cancel pressed while it runs would end it with an exception, where [run] answers.
     */
    private fun refresh(location: Path) = ProgressManager.getInstance().executeNonCancelableSection {
        VfsUtil.markDirtyAndRefresh(false, true, true, location.toFile())
    }
}
