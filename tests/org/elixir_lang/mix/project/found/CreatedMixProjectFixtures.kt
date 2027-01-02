package org.elixir_lang.mix.project.found

import com.intellij.openapi.Disposable
import com.intellij.openapi.application.WriteAction
import com.intellij.openapi.components.service
import com.intellij.openapi.module.ModuleManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.util.Key
import com.intellij.testFramework.registerServiceInstance
import com.intellij.testFramework.replaceService
import com.intellij.testFramework.runInEdtAndWait
import junit.framework.TestCase.assertEquals
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.elixir_lang.jps.shared.ElixirModuleTypeId.ELIXIR_MODULE_TYPE_ID
import org.elixir_lang.junit.HANG_LIMIT
import org.elixir_lang.junit.hangDump
import org.elixir_lang.mix.project.MIX_EXS
import org.elixir_lang.mix.project.UMBRELLA_MIX_EXS
import org.elixir_lang.mix.project.mixExs
import org.elixir_lang.mix.project.mixProject
import org.elixir_lang.mix.sync.MixSyncTestHelpers.endsWithin
import org.elixir_lang.mix.sync.MixSyncTestHelpers.runSuspendOnPooledThread
import java.nio.file.Path
import kotlin.io.path.invariantSeparatorsPathString

/** The modules of [project], opened from this folder, once it settles ([settle]). */
internal fun ReopenedFolder.settledModules(project: Project): Map<String, List<String>> {
    settle(project)
    return modules(project)
}

internal fun settle(project: Project) {
    if (!endsWithin(HANG_LIMIT) { project.service<CreatedMixProjects>().awaitIdle() }) {
        throw AssertionError("New Mix projects still without their modules after $HANG_LIMIT\n\n${hangDump()}")
    }
}

/**
 * Has [project] make no module of a Mix project a test writes into its folder, neither as its scan at open, which can end
 * after the project is open, nor as one created, until [until] is disposed.
 */
internal fun stopMakingModules(project: Project, until: Disposable) {
    settle(project)
    project.replaceService(CreatedMixProjects::class.java, makingNoModules(project), until)
}

/** Has [project], which [stopMakingModules] stopped, make them from now on, until [until] is disposed. */
internal fun startMakingModules(project: Project, until: Disposable) {
    val scope = CoroutineScope(SupervisorJob())
    Disposer.register(until) { scope.cancel() }
    project.replaceService(CreatedMixProjects::class.java, CreatedMixProjects(project, scope), until)
    runSuspendOnPooledThread { OpenScan().execute(project) }
}

/**
 * As [stopMakingModules], for as long as the light [project] lives. The platform closes it after each test and reopens it
 * for the next with the same services, and from 2026.3 a read of its modules while it is closed ends the service that reads them.
 */
internal fun stopMakingModulesForGood(project: Project) {
    if (project.getUserData(STOPPED_FOR_GOOD) == true) return
    settle(project)
    project.registerServiceInstance(CreatedMixProjects::class.java, makingNoModules(project))
    project.putUserData(STOPPED_FOR_GOOD, true)
}

private val STOPPED_FOR_GOOD = Key.create<Boolean>("org.elixir_lang.mix.project.found.STOPPED_FOR_GOOD")

private fun makingNoModules(project: Project) = CreatedMixProjects(project, CoroutineScope(Job().apply { cancel() }))

/** [change] as one command of the IDE makes it. */
internal fun changeInIde(change: () -> Unit) = runInEdtAndWait { WriteAction.run<Throwable> { change() } }

/** Loads the module file [file] into [project], as attaching the folder it is of does. */
internal fun attachModule(project: Project, file: Path) = runInEdtAndWait {
    val model = ModuleManager.getInstance(project).getModifiableModel()
    model.loadModule(file.invariantSeparatorsPathString)
    WriteAction.run<Throwable> { model.commit() }
}

/** In an umbrella below [parent], a new app gets a module, and the fixtures and templates of an app there none. */
internal fun assertOnlyAProjectTheScanRuleLetsThroughGetsAModule(parent: Path) {
    val folder = umbrellaFolder(parent)
    folder.opened { project ->
        folder.write(
            "apps/new_app/mix.exs" to mixExs("new_app"),
            *mixProject("apps/alpha/test/fixtures/x"),
            *mixProject("apps/alpha/priv/templates/x"),
        )
        folder.refreshed()

        assertEquals(
            mapOf("hub" to listOf("."), "alpha" to listOf("apps/alpha"), "new_app" to listOf("apps/new_app")),
            folder.settledModules(project),
        )
    }
}

/** An umbrella beside the project opened below [parent] is attached with a module of its own, and its apps get theirs. */
internal fun assertAnAttachedUmbrellasAppsGetTheirModules(parent: Path) {
    val folder = ReopenedFolder(parent)
    folder.write("mix.exs" to MIX_EXS)
    folder.opened { project ->
        folder.write(
            "../hub/.idea/hub.iml" to moduleFile(ELIXIR_MODULE_TYPE_ID),
            "../hub/mix.exs" to UMBRELLA_MIX_EXS,
            "../hub/apps/alpha/mix.exs" to mixExs("alpha"),
            "../hub/apps/beta/mix.exs" to mixExs("beta"),
        )
        folder.inIde("../hub")
        attachModule(project, folder.path.resolve("../hub/.idea/hub.iml").normalize())

        assertEquals(
            mapOf("test_app" to listOf("."), "hub" to listOf("../hub"), "alpha" to listOf("../hub/apps/alpha"), "beta" to listOf("../hub/apps/beta")),
            folder.settledModules(project),
        )
    }
}
