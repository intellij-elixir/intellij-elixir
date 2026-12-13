package org.elixir_lang.espec

import com.intellij.execution.Executor
import com.intellij.execution.runners.ExecutionEnvironment
import org.elixir_lang.run.TestRunnerCommandLineState


class State(environment: ExecutionEnvironment, configuration: Configuration) :
    TestRunnerCommandLineState<Configuration>(environment, configuration) {
    override val testFrameworkName = "ESpec"
    override fun createTestConsoleProperties(executor: Executor): TestConsoleProperties =
        TestConsoleProperties(configuration, testFrameworkName, executor)

}
