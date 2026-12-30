package org.elixir_lang.junit

import com.intellij.openapi.application.WriteAction
import com.intellij.openapi.components.serviceIfCreated
import com.intellij.openapi.module.Module
import com.intellij.openapi.module.ModuleManager
import com.intellij.openapi.module.ModuleTypeManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.project.getProjectDataPath
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.openapi.vfs.newvfs.impl.VfsRootAccess
import com.intellij.testFramework.HeavyPlatformTestCase
import com.intellij.testFramework.IndexingTestUtil
import com.intellij.testFramework.PsiTestUtil
import com.intellij.testFramework.StartupActivityTestUtil
import com.intellij.testFramework.common.runAll
import com.intellij.util.ThrowableRunnable
import kotlinx.coroutines.CompletableJob
import kotlinx.coroutines.job
import kotlinx.coroutines.joinAll
import org.elixir_lang.jps.shared.ElixirModuleTypeId.ELIXIR_MODULE_TYPE_ID
import org.elixir_lang.junit.logs.UnexpectedLogs
import org.elixir_lang.mix.project.found.stopMakingModules
import org.elixir_lang.mix.sync.MixSyncTestHelpers.awaitMixDepsSyncs
import org.elixir_lang.mix.sync.MixSyncTestHelpers.endsWithin
import org.elixir_lang.util.ElixirCoroutineService
import kotlin.time.Duration.Companion.seconds

/** A [HeavyPlatformTestCase] failed for any warning, error or uncaught exception it does not expect. */
abstract class HeavyTestCase : HeavyPlatformTestCase() {
    override fun setUp() {
        super.setUp()
        UnsavedTextOverwrites.failUntil(testRootDisposable)
        // A project's save writes its cache file into its data folder, below this one, and reads it back through VFS.
        // VFS lets tests read the sandbox's system folder through the user home, which on Windows CI it is outside.
        VfsRootAccess.allowRootAccess(testRootDisposable, project.getProjectDataPath("").parent.toString())
        // A project the test opens itself makes them.
        stopMakingModules(project, testRootDisposable)
        // The sync the project's open asks for would otherwise run while the test lays out its modules.
        @Suppress("DEPRECATION")
        StartupActivityTestUtil.waitForProjectActivitiesToComplete(project)
        awaitMixDepsSyncs(project)
    }

    /**
     * Waits for the save a pick of the test's started, which would otherwise fail on a module already disposed, and for the
     * indexing its last change queued, which would outlive the project and fail a later test.
     */
    override fun tearDown() = runAll(
        { project?.takeUnless { it.isDisposed }?.let(::awaitLaunched) },
        { project?.takeUnless { it.isDisposed }?.let { IndexingTestUtil.waitUntilIndexesAreReady(it) } },
        { super.tearDown() },
    )

    /** Waits for what the plugin's code that is no service has launched in [project]. */
    private fun awaitLaunched(project: Project) {
        val job = project.serviceIfCreated<ElixirCoroutineService>()?.scope?.coroutineContext?.job ?: return
        // The job of a scope made for a component ends only with the component.
        fun running() = job.children.filterNot { it is CompletableJob }.toList()
        // A pick for a module still in a model launches its save from a job launched once the model commits.
        val ended = endsWithin(30.seconds) { while (running().isNotEmpty()) running().joinAll() }
        assertTrue("still running: ${running()}", ended)
    }

    @Throws(Throwable::class)
    override fun runBare(testRunnable: ThrowableRunnable<Throwable>) {
        UnexpectedLogs.failOnUnexpectedLogs { super.runBare(testRunnable) }
    }

    /** A new `ELIXIR_MODULE` named [name] in the test's project. */
    protected fun elixirModule(name: String): Module = module(name, ELIXIR_MODULE_TYPE_ID)

    /** A new module [name] of the type [typeId] in the test's project, its file elsewhere, with the one content root [root]. */
    protected fun moduleAt(name: String, root: VirtualFile, typeId: String = ELIXIR_MODULE_TYPE_ID): Module =
        module(name, typeId).also { PsiTestUtil.addContentRoot(it, root) }

    /** An Elixir module named for [folder], with no content root, whose file, not on disk, goes there. */
    protected fun emptyModuleIn(folder: VirtualFile): Module = WriteAction.compute<Module, Throwable> {
        ModuleManager.getInstance(project).newModule("${folder.path}/${folder.name}.iml", ELIXIR_MODULE_TYPE_ID)
    }

    private fun module(name: String, typeId: String): Module =
        doCreateRealModuleIn(name, project, ModuleTypeManager.getInstance().findByID(typeId))

    protected companion object {
        /** The type of a Java module, which has no Elixir. */
        const val JAVA_MODULE = "JAVA_MODULE"
    }
}
