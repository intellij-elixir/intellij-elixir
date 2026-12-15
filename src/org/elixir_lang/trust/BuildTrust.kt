package org.elixir_lang.trust

import com.intellij.compiler.server.BuildManager
import com.intellij.compiler.server.BuildProcessParametersProvider
import com.intellij.ide.trustedProjects.TrustedProjectsListener
import com.intellij.openapi.compiler.CompileContext
import com.intellij.openapi.compiler.CompileTask
import com.intellij.openapi.compiler.CompilerMessageCategory
import com.intellij.openapi.project.Project
import org.elixir_lang.isElixirModuleType
import org.elixir_lang.jps.shared.BuildTrust

/** Passes the project's trust to the build process, which builds nothing without it. */
internal class TrustParameters(private val project: Project) : BuildProcessParametersProvider() {
    override fun getVMArguments(): List<String> = listOf("-D${BuildTrust.PROPERTY}=${ProjectProcesses.mayStart(project)}")
}

/** Asks before a build that compiles an Elixir module, and stops the build on Stay in Safe Mode. */
internal class AskBeforeBuild : CompileTask {
    override fun execute(context: CompileContext): Boolean {
        val elixir = context.compileScope.affectedModules.any { it.isElixirModuleType() }
        if (!elixir || ProjectProcesses.ask(context.project)) return true

        context.addMessage(CompilerMessageCategory.ERROR, ProjectProcesses.REFUSAL, null, -1, -1)
        return false
    }
}

/**
 * A preloaded build process was told the project's trust when it started, so a trust change cancels it. `clearState`
 * does that as the platform does after a build setting changes, without `cancelPreloadedBuilds`'s internal
 * `TaskFuture`. A build already running keeps the trust it started with.
 */
@Suppress("UnstableApiUsage") // `TrustedProjectsListener` is `@Experimental`
class CancelBuildsOnTrustChange : TrustedProjectsListener {
    override fun onProjectTrusted(project: Project) {
        BuildManager.getInstance().clearState(project)
    }

    override fun onProjectUntrusted(project: Project) {
        BuildManager.getInstance().clearState(project)
    }
}
