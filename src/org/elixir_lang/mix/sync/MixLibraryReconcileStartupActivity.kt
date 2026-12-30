package org.elixir_lang.mix.sync

import com.intellij.openapi.components.service
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.project.Project
import com.intellij.openapi.startup.ProjectActivity
import org.elixir_lang.util.awaitJpsProjectLoaded

/**
 * Starts [MixDepsSyncService], and re-syncs Mix libraries at startup, but only when they no longer describe what is on
 * disk, or no whole sync has yet [taken back][MixDepsSyncService.tookBackModuleDeps] an earlier version's module dependencies.
 *
 * Changes made while the IDE was closed - a deleted `deps/` above all - would otherwise never be noticed. Escalating
 * through [MixLibraryReconciler] rather than always syncing keeps the usual open free of the full
 * deps/`_build` scan.
 *
 * The check waits for the JPS model. The IDE loads the workspace model from a binary cache at startup
 * and only afterwards applies the real `.iml` state over it, so the check would otherwise read cached state, and any
 * resulting sync would be silently discarded when the on-disk model landed on top of it.
 */
class MixLibraryReconcileStartupActivity : ProjectActivity, DumbAware {
    override suspend fun execute(project: Project) {
        // Before the wait, as the on-disk state can take entries away too.
        val service = project.service<MixDepsSyncService>()
        service.start()
        awaitJpsProjectLoaded(project)
        if (project.isDisposed) return

        if (!service.tookBackModuleDeps || MixLibraryReconciler.needsResync(project)) {
            LOG.debug("Mix libraries disagree with the project's content roots, or may still have an earlier version's entries; requesting a full sync")
            service.enqueue(SyncRequest.All)
        }
    }

    private companion object {
        private val LOG = logger<MixLibraryReconcileStartupActivity>()
    }
}
