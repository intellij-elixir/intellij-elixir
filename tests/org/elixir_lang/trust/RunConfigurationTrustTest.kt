package org.elixir_lang.trust

import com.intellij.execution.ExecutionException
import com.intellij.execution.executors.DefaultRunExecutor
import com.intellij.execution.runners.ExecutionEnvironmentBuilder
import org.elixir_lang.junit.HeavyTestCase
import org.elixir_lang.junit.notifiedOn

/** A run configuration in an untrusted project asks first, and starts nothing on Stay in Safe Mode. */
class RunConfigurationTrustTest : HeavyTestCase() {
    fun testStayingInSafeModeStartsNothingAndPostsNoMixSettingsNotice() {
        val question = TrustQuestion(TrustQuestion.STAY, testRootDisposable)
        val titles = notifiedOn(project.messageBus, testRootDisposable) { it.title }
        val configuration = org.elixir_lang.mix.Configuration("trust", project, org.elixir_lang.mix.configuration.Factory)
            .apply { configurationModule.module = module }
        val executor = DefaultRunExecutor.getRunExecutorInstance()
        val environment = ExecutionEnvironmentBuilder.create(project, executor, configuration).build()

        assertThrows(ExecutionException::class.java, ProjectProcesses.REFUSAL) {
            untrusted(project) { configuration.getState(executor, environment)!!.execute(executor, environment.runner) }
        }

        assertEquals("asked", 1, question.asked)
        assertEquals(emptyList<String>(), titles.toList())
    }
}
