package org.elixir_lang.junit

import com.intellij.openapi.application.UI
import com.intellij.openapi.components.service
import com.intellij.openapi.project.Project
import com.intellij.testFramework.LightProjectDescriptor
import com.intellij.util.ThrowableRunnable
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.elixir_lang.util.ElixirCoroutineService
import java.nio.file.Path

/** Runs light tests whose descriptors decide whether they share a project. */
class LightProjectChangeTest : UnitTestCase() {
    /** The platform holds the EDT from closing the old project to opening the new one, so nothing of the old one that needs it could finish. */
    fun testTheOldProjectsCoroutinesFinishBeforeTheNextProjectIsMade() {
        var finished = false
        val finishedByThen = mutableListOf<Boolean>()

        LightTest(LightProjectDescriptor()) { project -> onCancel(project) { finished = true } }.runBare()
        LightTest(OnMake { finishedByThen += finished }) {}.runBare()

        assertEquals(listOf(true), finishedByThen)
    }

    fun testTestsWithOneDescriptorShareTheProject() {
        val descriptor = LightProjectDescriptor()
        val projects = mutableListOf<Project>()

        repeat(2) { LightTest(descriptor) { project -> projects += project }.runBare() }

        assertSame(projects[0], projects[1])
    }

    /** Runs [finish] on the EDT once [project] is closed. */
    private fun onCancel(project: Project, finish: () -> Unit) {
        val scope = project.service<ElixirCoroutineService>().supervisedChildScope(javaClass.simpleName)
        scope.launch(Dispatchers.Default, CoroutineStart.UNDISPATCHED) {
            try {
                awaitCancellation()
            } finally {
                withContext(NonCancellable + Dispatchers.UI) { finish() }
            }
        }
    }

    @Suppress("LightProjectDescriptorEqualsHashCode") // Each is a project of its own.
    private class OnMake(private val onMake: () -> Unit) : LightProjectDescriptor() {
        override fun generateProjectPath(): Path {
            onMake()

            return super.generateProjectPath()
        }
    }

    @Suppress("JUnitMalformedDeclaration") // Private, so that no test run picks it up as a test of its own.
    private class LightTest(private val descriptor: LightProjectDescriptor, private val body: (Project) -> Unit) : LightTestCase() {
        init {
            name = "testBody"
        }

        override fun getProjectDescriptor() = descriptor

        override fun runBare(testRunnable: ThrowableRunnable<Throwable>) = super.runBare { body(project) }
    }
}
