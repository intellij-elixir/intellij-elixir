package org.elixir_lang.junit

import com.intellij.mock.MockApplication
import com.intellij.openapi.application.Application
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.ModalityState
import com.intellij.openapi.project.ProjectManager
import com.intellij.openapi.project.impl.ProjectManagerImpl
import com.intellij.testFramework.ParsingTestCase
import org.junit.platform.engine.support.descriptor.ClassSource
import org.junit.platform.launcher.TestExecutionListener
import org.junit.platform.launcher.TestIdentifier

/**
 * Settles the real application before a [ParsingTestCase] class installs its [MockApplication], which anything the real
 * application still runs then reaches through `ApplicationManager`. Disposes the default project an earlier class
 * left, as the platform disposes an idle one on a JVM-wide timer, closes the shared light project, and waits for the
 * application's cancelled coroutines.
 * A project's removal from the platform's kernel database can still run later; `IgnoredLogs` covers that.
 */
class DefaultProjectDisposal : TestExecutionListener {
    override fun executionStarted(testIdentifier: TestIdentifier) {
        val testClass = (testIdentifier.source.orElse(null) as? ClassSource)?.javaClass ?: return
        if (!testIdentifier.isContainer || !ParsingTestCase::class.java.isAssignableFrom(testClass)) return

        val application = ApplicationManager.getApplication() ?: return
        if (application is MockApplication) return

        disposeDefaultProject(application)
        // `ParsingTestCase.setUp` would close it and then hold the EDT, which its cancelled coroutines need to finish.
        closeLightProject(application)
    }

    private fun disposeDefaultProject(application: Application) {
        val projectManager = ProjectManager.getInstanceIfCreated() as? ProjectManagerImpl ?: return
        if (!projectManager.isDefaultProjectInitialized) return

        // The platform's own test-only disposal; nothing public disposes the default project.
        // On the EDT the platform disposes it at once instead of queueing the disposal.
        application.invokeAndWait(
            { projectManager.disposeDefaultProjectAndCleanupComponentsForDynamicPluginTests() },
            ModalityState.any(),
        )
    }
}
