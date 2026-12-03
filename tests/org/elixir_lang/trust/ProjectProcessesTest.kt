package org.elixir_lang.trust

import com.intellij.ide.trustedProjects.TrustedProjectsListener
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.project.ProjectManager
import com.intellij.openapi.util.io.FileUtil
import org.elixir_lang.junit.HeavyTestCase
import org.elixir_lang.trust.TrustQuestion.Companion.STAY
import org.elixir_lang.trust.TrustQuestion.Companion.TRUST
import java.nio.file.Path

/** Whether a process the project's files can change may start, and the question asked before a start the user makes. */
class ProjectProcessesTest : HeavyTestCase() {
    fun testAStartInAProjectMayStartOnlyWhileTheProjectIsTrusted() {
        assertTrue(ProjectProcesses.mayStart(ProcessStart.InProject(project)))
        assertFalse(untrusted(project) { ProjectProcesses.mayStart(ProcessStart.InProject(project)) })
    }

    fun testTheDefaultProjectIsTrusted() {
        val defaultProject = ProjectManager.getInstance().defaultProject

        assertTrue(withTrustCheck { ProjectProcesses.mayStart(ProcessStart.InProject(defaultProject)) })
    }

    fun testAStartInAFolderMayStartOnlyOnceTheFolderIsTrusted() {
        val folder = newFolder()

        untrusted(folder) {
            assertFalse("untrusted", ProjectProcesses.mayStart(ProcessStart.InFolder(folder)))
            trustFolder(folder)
            assertTrue("trusted", ProjectProcesses.mayStart(ProcessStart.InFolder(folder)))
        }
    }

    fun testAStartAtANewLocationMayStartThoughNobodyTrustedIt() {
        val folder = newFolder()

        assertTrue(untrusted(folder) { ProjectProcesses.mayStart(ProcessStart.NewLocation(folder)) })
    }

    fun testATrustedProjectIsAskedNothing() {
        val question = TrustQuestion(STAY, testRootDisposable)

        assertTrue(ProjectProcesses.ask(project))
        assertEquals(0, question.asked)
    }

    fun testStayingInSafeModeRefuses() {
        val question = TrustQuestion(STAY, testRootDisposable)

        untrusted(project) {
            assertFalse(ProjectProcesses.ask(project))
            assertFalse("still untrusted", ProjectProcesses.mayStart(project))
        }
        assertEquals(1, question.asked)
    }

    fun testTrustingAllowsAndTrustsTheProject() {
        val question = TrustQuestion(TRUST, testRootDisposable)

        untrusted(project) {
            assertTrue(ProjectProcesses.ask(project))
            assertTrue("trusted", ProjectProcesses.mayStart(project))
        }
        assertEquals(1, question.asked)
    }

    fun testOncePerTrustAsksOnceThenNothingUntilTheTrustChanges() {
        val question = TrustQuestion(STAY, testRootDisposable)

        untrusted(project) {
            assertFalse(ProjectProcesses.askOncePerTrust(project))
            assertFalse(ProjectProcesses.askOncePerTrust(project))
        }
        assertEquals("a decline is remembered", 1, question.asked)

        untrusted(project) { assertFalse(ProjectProcesses.askOncePerTrust(project)) }
        assertEquals("asked again once the trust changed", 2, question.asked)
    }

    /** Declining a project whose trust was unset untrusts it before the answer returns. */
    fun testOncePerTrustRemembersADeclineThatUntrustsTheProject() {
        val question = TrustQuestion(STAY, testRootDisposable) {
            @Suppress("UnstableApiUsage")
            ApplicationManager.getApplication().messageBus.syncPublisher(TrustedProjectsListener.TOPIC).onProjectUntrusted(project)
        }

        untrusted(project) {
            assertFalse(ProjectProcesses.askOncePerTrust(project))
            assertFalse(ProjectProcesses.askOncePerTrust(project))
        }
        assertEquals(1, question.asked)
    }

    fun testOncePerTrustAsksNothingWhileTrusted() {
        val question = TrustQuestion(STAY, testRootDisposable)

        assertTrue(ProjectProcesses.askOncePerTrust(project))
        assertEquals(0, question.asked)
    }

    private fun newFolder(): Path = FileUtil.createTempDirectory("projectProcesses", null).toPath()
}
