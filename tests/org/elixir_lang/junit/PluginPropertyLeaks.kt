package org.elixir_lang.junit

import com.intellij.openapi.diagnostic.Logger
import org.junit.platform.engine.TestExecutionResult
import org.junit.platform.engine.support.descriptor.ClassSource
import org.junit.platform.launcher.TestExecutionListener
import org.junit.platform.launcher.TestIdentifier
import org.junit.platform.launcher.TestPlan

/**
 * Logs an error, which fails the build, naming each test class that leaves an `org.elixir_lang.` system property
 * changed. A later class in the same JVM would otherwise run under the changed value. It never restores the property,
 * so a later leak is still seen.
 */
class PluginPropertyLeaks : TestExecutionListener {
    // Per instance: a nested launcher gets its own, so a sample's leak is not charged to the test that ran it.
    private var lastSeen: Map<String, String> = emptyMap()

    override fun testPlanExecutionStarted(testPlan: TestPlan) {
        lastSeen = pluginProperties()
    }

    override fun executionFinished(testIdentifier: TestIdentifier, testExecutionResult: TestExecutionResult) {
        val source = testIdentifier.source.orElse(null) as? ClassSource ?: return
        val now = pluginProperties()

        for (key in lastSeen.keys + now.keys) {
            val before = lastSeen[key]
            val after = now[key]

            if (before != after) {
                // Not held in a field: one made before the test environment starts is the platform's `DefaultLogger`,
                // whose error throws instead of reaching the unexpected-logs guard.
                Logger.getInstance(PluginPropertyLeaks::class.java).error(
                    "${source.className} left system property $key changed from ${before ?: UNSET} to ${after ?: UNSET}"
                )
            }
        }

        lastSeen = now
    }

    private fun pluginProperties(): Map<String, String> =
        System.getProperties().stringPropertyNames().filter { it.startsWith(PREFIX) }.associateWith { System.getProperty(it) }

    private companion object {
        const val PREFIX = "org.elixir_lang."
        const val UNSET = "<unset>"
    }
}
