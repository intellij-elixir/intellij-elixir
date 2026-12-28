package org.elixir_lang.mix.project.found

import com.intellij.openapi.Disposable
import com.intellij.openapi.application.WriteAction
import com.intellij.openapi.components.service
import com.intellij.openapi.project.Project
import com.intellij.testFramework.replaceService
import com.intellij.testFramework.runInEdtAndWait
import junit.framework.TestCase.assertEquals
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import org.elixir_lang.junit.hangDump
import org.elixir_lang.mix.project.mixExs
import org.elixir_lang.mix.sync.MixSyncTestHelpers.endsWithin
import java.nio.file.Path
import kotlin.time.Duration.Companion.seconds

/** The modules of [project], opened from this folder, once it settles ([settle]). */
internal fun ReopenedFolder.settledModules(project: Project): Map<String, List<String>> {
    settle(project)
    return modules(project)
}

internal fun settle(project: Project) {
    if (!endsWithin(SETTLE_TIMEOUT) { project.service<CreatedMixProjects>().awaitIdle() }) {
        throw AssertionError("New Mix projects still without their modules after $SETTLE_TIMEOUT\n\n${hangDump()}")
    }
}

private val SETTLE_TIMEOUT = 60.seconds

/**
 * Has [project] make no module of a Mix project a test writes into its folder, neither as its scan at open, which can end
 * after the project is open, nor as one created, until [until] is disposed.
 */
internal fun stopMakingModules(project: Project, until: Disposable) {
    settle(project)

    val stopped = CoroutineScope(Job().apply { cancel() })
    project.replaceService(CreatedMixProjects::class.java, CreatedMixProjects(project, stopped), until)
}

/** [change] as one command of the IDE makes it. */
internal fun changeInIde(change: () -> Unit) = runInEdtAndWait { WriteAction.run<Throwable> { change() } }

/** In an umbrella below [parent], a new app gets a module, and the fixtures and templates of an app there none. */
internal fun assertOnlyAProjectTheScanRuleLetsThroughGetsAModule(parent: Path) {
    val folder = umbrellaFolder(parent)
    folder.opened { project ->
        folder.write(
            "apps/new_app/mix.exs" to mixExs("new_app"),
            "apps/alpha/test/fixtures/x/mix.exs" to mixExs("x"),
            "apps/alpha/priv/templates/x/mix.exs" to mixExs("x"),
        )
        folder.refreshed()

        assertEquals(
            mapOf("hub" to listOf("."), "alpha" to listOf("apps/alpha"), "new_app" to listOf("apps/new_app")),
            folder.settledModules(project),
        )
    }
}
