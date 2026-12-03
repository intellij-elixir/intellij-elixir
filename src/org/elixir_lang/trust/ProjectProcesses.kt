package org.elixir_lang.trust

import com.intellij.codeInspection.GlobalInspectionContext
import com.intellij.execution.ExecutionException
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.openapi.externalSystem.model.ProjectSystemId
import com.intellij.openapi.externalSystem.service.project.trusted.ExternalSystemTrustedProjectDialog
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Key
import kotlinx.coroutines.CoroutineScope
import org.elixir_lang.jps.shared.BuildTrust

/**
 * Whether a process the project's files can change may start: `mix`, `elixir`, `erl`, `iex` or a tool manager. Work
 * the plugin starts by itself reads [mayStart]; work the user starts [ask]s.
 */
object ProjectProcesses {
    /** Names Mix in the platform's trust question. */
    private val MIX = ProjectSystemId("Mix")

    /** Why a start was refused. */
    const val REFUSAL = BuildTrust.REFUSAL

    @JvmStatic
    fun mayStart(start: ProcessStart): Boolean = when (start) {
        is ProcessStart.InProject -> ProjectTrust.isTrusted(start.project)
        is ProcessStart.InFolder -> ProjectTrust.isTrusted(start.folder)
        is ProcessStart.NewLocation -> true
    }

    fun mayStart(project: Project): Boolean = mayStart(ProcessStart.InProject(project))

    /**
     * Whether a start the user asked for in [project] may go ahead: at once when the project is trusted, otherwise once
     * the user trusts it in the platform's question. It blocks on the EDT for the answer, so the caller holds no lock.
     */
    fun ask(project: Project): Boolean {
        if (mayStart(project)) return true
        check(!ApplicationManager.getApplication().holdsReadLock()) { "the trust question is asked under a read lock" }
        return ExternalSystemTrustedProjectDialog.confirmLoadingUntrustedProject(project, MIX)
    }

    /**
     * [ask] for a start in a project; a start with no project open asks nothing, since no public platform question
     * takes a folder, and answers [mayStart].
     */
    @JvmStatic
    fun ask(start: ProcessStart): Boolean = if (start is ProcessStart.InProject) ask(start.project) else mayStart(start)

    /** Throws the refusal when [ask] declines. */
    @Throws(ExecutionException::class)
    fun askOrThrow(project: Project) {
        if (!ask(project)) throw ExecutionException(REFUSAL)
    }

    /**
     * [ask], for a start that can come again without the user asking, such as Format on Save: after the user declines,
     * it answers false and asks nothing until [project]'s trust next changes.
     */
    fun askOncePerTrust(project: Project): Boolean {
        if (mayStart(project)) return true
        val declined = project.service<Declined>()
        // Recorded once the answer returns: declining a project whose trust was unset untrusts it, which clears it.
        return !declined.value && ask(project).also { declined.value = !it }
    }

    /** Starts an inspection run of [context], so its tools' [askOncePerRun] asks again: a tool calls it as it initializes. */
    fun newInspectionRun(context: GlobalInspectionContext) = context.putUserData(RUN_ANSWER, lazy { ask(context.project) })

    /** [ask], once for an inspection run of [context]: the first tool in the run to ask asks, and the rest take its answer. */
    fun askOncePerRun(context: GlobalInspectionContext): Boolean =
        checkNotNull(context.getUserData(RUN_ANSWER)) { "the inspection run was not started with newInspectionRun" }.value

    private val RUN_ANSWER = Key.create<Lazy<Boolean>>("org.elixir_lang.trust.ProjectProcesses.RUN_ANSWER")

    @Service(Service.Level.PROJECT)
    internal class Declined(project: Project, cs: CoroutineScope) {
        @Volatile
        var value = false

        init {
            onTrustChange(project, cs) { value = false }
        }
    }
}
