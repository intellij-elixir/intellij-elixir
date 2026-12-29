package org.elixir_lang.sdk.choice

import com.intellij.openapi.application.EDT
import com.intellij.openapi.application.ModalityState
import com.intellij.openapi.application.asContextElement
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.openapi.project.Project
import com.intellij.platform.ide.progress.withBackgroundProgress
import com.intellij.util.concurrency.annotations.RequiresEdt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.elixir_lang.sdk.condition.ProjectSdkAnswer
import org.elixir_lang.sdk.condition.ProjectSdkConditions
import org.jetbrains.annotations.VisibleForTesting
import java.awt.Component

/** The one ask of the chooser that waits for [project]'s first scan. */
@Service(Service.Level.PROJECT)
internal class SdkChoiceWait(private val project: Project, private val scope: CoroutineScope) {
    /** The ask that waits, until it opens the chooser. Set on the EDT. */
    @VisibleForTesting
    var job: Job? = null
        private set

    /**
     * Shows background progress until the first scan answers, then runs [open] with its answer on the EDT, at [parent]'s
     * modality; never when the user cancels the progress, or after [cancel].
     */
    @RequiresEdt
    fun start(parent: Component?, open: (ProjectSdkAnswer) -> Unit) {
        job = scope.launch {
            val answer = withBackgroundProgress(project, "Reading Mix projects") {
                project.service<ProjectSdkConditions>().latest.filterNotNull().first()
            }
            val modality = parent?.let { modalityOf(it) } ?: ModalityState.nonModal()
            @Suppress("ObsoleteDispatchersEdt") // The chooser reads the project model under the lock `Dispatchers.UI` lacks.
            withContext(Dispatchers.EDT + modality.asContextElement()) {
                // A later ask cancels one that waits, never one whose chooser is open.
                job = null
                open(answer)
            }
        }
    }

    @RequiresEdt
    fun cancel() {
        job?.cancel()
        job = null
    }
}
