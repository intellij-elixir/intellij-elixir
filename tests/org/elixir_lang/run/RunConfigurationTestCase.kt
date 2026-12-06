package org.elixir_lang.run

import com.intellij.execution.RunManager
import com.intellij.execution.RunnerAndConfigurationSettings
import com.intellij.openapi.util.Disposer
import org.elixir_lang.PlatformTestCase

/** A test that saves run configurations, which the light project would otherwise keep for every later test. */
abstract class RunConfigurationTestCase : PlatformTestCase() {
    /** Removes [settings] from the project's run configurations when the test ends, and returns it. */
    protected fun removeAfterTest(settings: RunnerAndConfigurationSettings): RunnerAndConfigurationSettings {
        val runManager = RunManager.getInstance(project)

        Disposer.register(myFixture.testRootDisposable) { runManager.removeConfiguration(settings) }

        return settings
    }
}
