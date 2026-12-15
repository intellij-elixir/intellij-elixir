package org.elixir_lang.mix.runner

import com.intellij.execution.RunnerAndConfigurationSettings
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.util.concurrency.ThreadingAssertions
import com.intellij.util.concurrency.annotations.RequiresBackgroundThread
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.mix.sync.MixEventClassifier

internal enum class MixRunConfigurationPreparationStatus {
    NO_ROOT,
    NO_MODULE,
    READY,
}

internal data class MixRunConfigurationPreparation(
    val status: MixRunConfigurationPreparationStatus,
    val rootName: String? = null,
    val rootPath: String? = null,
    val settings: RunnerAndConfigurationSettings? = null,
)

@RequiresBackgroundThread
@RequiresReadLock
internal fun prepareMixRunConfiguration(
    project: Project,
    fileHint: VirtualFile?,
    createSettings: (Project, VirtualFile) -> RunnerAndConfigurationSettings?,
): MixRunConfigurationPreparation {
    ThreadingAssertions.assertBackgroundThread()
    ThreadingAssertions.assertReadAccess()

    val projectRoot = findMixRootForHint(project, fileHint)
        ?: return MixRunConfigurationPreparation(MixRunConfigurationPreparationStatus.NO_ROOT)

    val rootName = projectRoot.name
    val rootPath = projectRoot.path

    val settings = createSettings(project, projectRoot)
        ?: return MixRunConfigurationPreparation(
            status = MixRunConfigurationPreparationStatus.NO_MODULE,
            rootName = rootName,
            rootPath = rootPath,
        )

    return MixRunConfigurationPreparation(
        status = MixRunConfigurationPreparationStatus.READY,
        rootName = rootName,
        rootPath = rootPath,
        settings = settings,
    )
}

/**
 * The Mix project a mix run is for: the deps project [fileHint] is in (the open file's, or the one a deps notice names),
 * else the first, as from no open file.
 */
@RequiresBackgroundThread
@RequiresReadLock
private fun findMixRootForHint(project: Project, fileHint: VirtualFile?): VirtualFile? {
    ThreadingAssertions.assertBackgroundThread()
    ThreadingAssertions.assertReadAccess()

    return fileHint?.let { MixEventClassifier.depsProjectHolding(project, it) }
        ?: MixEventClassifier.elixirMixContentRoots(project).firstOrNull()
}
