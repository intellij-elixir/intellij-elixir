package org.elixir_lang.tool_manager

import com.intellij.openapi.project.Project
import com.intellij.util.concurrency.annotations.RequiresEdt
import kotlinx.coroutines.Job
import java.awt.Component

/** A user's click on "Use <tool manager>". */
internal object UseToolManager {
    /**
     * Makes [manager] [project]'s tool manager, its environment applied when [environment], then starts giving each of
     * [targets] the SDK its pins name, as [ToolManagerSdkCheckerService.configure] does over [acting] for the link [clicked],
     * and returns its job.
     */
    @RequiresEdt
    fun use(
        project: Project,
        manager: ElixirToolManager,
        environment: Boolean,
        targets: List<PinsTarget>,
        acting: Component,
        clicked: String,
    ): Job {
        ToolManagerSettings.adopt(project, ToolManagerOptIns(manager.name, environment))
        return ToolManagerSdkCheckerService.getInstance(project).configure(targets, acting, clicked)
    }
}
