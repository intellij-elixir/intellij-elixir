package org.elixir_lang.mix

import com.intellij.execution.RunManager
import com.intellij.execution.RunnerAndConfigurationSettings
import com.intellij.openapi.module.Module
import com.intellij.openapi.module.ModuleManager
import com.intellij.openapi.module.ModuleUtilCore
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.util.concurrency.ThreadingAssertions
import com.intellij.util.concurrency.annotations.RequiresBackgroundThread
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.isElixirModule
import org.elixir_lang.mix.configuration.Factory
import org.elixir_lang.mix.sync.MixEventClassifier

internal const val INSTALL_MIX_DEPS_NAME: String = "Install deps and compile"
internal const val MIX_DEPS_STATUS_NAME: String = "Mix deps"
internal const val MIX_DEPS_STATUS_ARGS: String = "deps"

internal const val COMMA: String = ","
internal val INSTALL_HEX_CLI = listOf("local.hex", "--force", "--if-missing")
internal val INSTALL_REBAR_CLI = listOf("local.rebar", "--force", "--if-missing")
internal val DEPS_GET_CLI = listOf("deps.get")
internal val DEPS_COMPILE_CLI = listOf("deps.compile")
internal val COMPLETION_MESSAGE_CLI =
    listOf("run", "--no-start", "--no-compile", "--no-deps-check", "--eval", "IO.puts(\"==== COMPLETE ====\")")
internal val INSTALL_MIX_DEPS_ARGS =
    (listOf("do") + INSTALL_HEX_CLI + COMMA + INSTALL_REBAR_CLI + COMMA + DEPS_GET_CLI + COMMA + DEPS_COMPILE_CLI + COMMA + COMPLETION_MESSAGE_CLI).toMutableList()

@RequiresReadLock
@RequiresBackgroundThread
internal fun createInstallMixDependenciesRunConfiguration(
    project: Project,
    projectRoot: VirtualFile
): RunnerAndConfigurationSettings? {
    ThreadingAssertions.assertReadAccess()
    ThreadingAssertions.assertBackgroundThread()
    val module = moduleFor(project, projectRoot) ?: return null

    val runManager = RunManager.getInstance(project)
    val settings = runManager.createConfiguration(INSTALL_MIX_DEPS_NAME, Factory)
    val configuration = settings.configuration as Configuration

    configuration.configurationModule.module = module
    configuration.workingDirectory = projectRoot.path
    configuration.setProgramParameters(INSTALL_MIX_DEPS_ARGS)

    return settings
}

@RequiresReadLock
@RequiresBackgroundThread
internal fun createMixDepsStatusRunConfiguration(
    project: Project,
    projectRoot: VirtualFile
): RunnerAndConfigurationSettings? {
    ThreadingAssertions.assertReadAccess()
    ThreadingAssertions.assertBackgroundThread()
    val module = moduleFor(project, projectRoot) ?: return null

    val runManager = RunManager.getInstance(project)
    val settings = runManager.createConfiguration(MIX_DEPS_STATUS_NAME, Factory)
    val configuration = settings.configuration as Configuration

    configuration.configurationModule.module = module
    configuration.workingDirectory = projectRoot.path
    configuration.programParameters = MIX_DEPS_STATUS_ARGS

    return settings
}

/** The module a deps run in [projectRoot] takes its SDK from. */
@RequiresReadLock
private fun moduleFor(project: Project, projectRoot: VirtualFile): Module? =
    ModuleUtilCore.findModuleForFile(MixEventClassifier.sdkRootOf(project, projectRoot) ?: projectRoot, project)
        ?: ModuleManager.getInstance(project).modules.firstOrNull { it.isElixirModule() }
