package org.elixir_lang.junit

import com.intellij.openapi.module.Module
import com.intellij.openapi.module.ModuleTypeManager
import com.intellij.openapi.project.getProjectDataPath
import com.intellij.openapi.vfs.newvfs.impl.VfsRootAccess
import com.intellij.testFramework.HeavyPlatformTestCase
import com.intellij.testFramework.IndexingTestUtil
import com.intellij.testFramework.common.runAll
import com.intellij.util.ThrowableRunnable
import org.elixir_lang.jps.shared.ElixirModuleTypeId.ELIXIR_MODULE_TYPE_ID
import org.elixir_lang.junit.logs.UnexpectedLogs
import org.elixir_lang.mix.project.found.stopMakingModules

/** A [HeavyPlatformTestCase] failed for any warning, error or uncaught exception it does not expect. */
abstract class HeavyTestCase : HeavyPlatformTestCase() {
    override fun setUp() {
        super.setUp()
        // A project's save writes its cache file into its data folder, below this one, and reads it back through VFS.
        // VFS lets tests read the sandbox's system folder through the user home, which on Windows CI it is outside.
        VfsRootAccess.allowRootAccess(testRootDisposable, project.getProjectDataPath("").parent.toString())
        // A project the test opens itself makes them.
        stopMakingModules(project, testRootDisposable)
    }

    /** Waits for the indexing the test's last change queued, which would otherwise outlive the project and fail a later test. */
    override fun tearDown() = runAll(
        { project?.takeUnless { it.isDisposed }?.let { IndexingTestUtil.waitUntilIndexesAreReady(it) } },
        { super.tearDown() },
    )

    @Throws(Throwable::class)
    override fun runBare(testRunnable: ThrowableRunnable<Throwable>) {
        UnexpectedLogs.failOnUnexpectedLogs { super.runBare(testRunnable) }
    }

    /** A new `ELIXIR_MODULE` named [name] in the test's project. */
    protected fun elixirModule(name: String): Module =
        doCreateRealModuleIn(name, project, ModuleTypeManager.getInstance().findByID(ELIXIR_MODULE_TYPE_ID))
}
