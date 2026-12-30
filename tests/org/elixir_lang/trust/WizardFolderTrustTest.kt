package org.elixir_lang.trust

import com.intellij.ide.trustedProjects.TrustedProjects
import com.intellij.openapi.project.Project
import org.elixir_lang.junit.HeavyTestCase

/** Whether a process may start in the folder a wizard imports, and whether choosing the folder records its trust. */
class WizardFolderTrustTest : HeavyTestCase() {
    fun testCreatingAProjectMayStartAndRecordsNothing() =
        assertEquals(Outcome(mayStart = true, recorded = false), choose(null))

    fun testAddingToATrustedProjectMayStartAndRecordsTheFolder() =
        assertEquals(Outcome(mayStart = true, recorded = true), choose(project))

    fun testAddingToAnUntrustedProjectMayNotStartAndRecordsNothing() = untrusted(project) {
        assertEquals(Outcome(mayStart = false, recorded = false), choose(project))
    }

    private data class Outcome(val mayStart: Boolean, val recorded: Boolean)

    /** What a wizard of [project], or of a new one when null, may do in an untrusted folder it imports, and leaves recorded. */
    private fun choose(project: Project?): Outcome {
        val folder = tempDir.createVirtualDir("chosen").toNioPath()
        return untrusted(folder) {
            ProjectTrust.trustWizardFolder(project, folder)
            Outcome(ProjectProcesses.mayStart(ProcessStart.of(project, folder)), TrustedProjects.isProjectTrusted(folder))
        }
    }
}
