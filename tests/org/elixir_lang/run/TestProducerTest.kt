package org.elixir_lang.run

import com.intellij.execution.PsiLocation
import com.intellij.execution.actions.ConfigurationContext
import com.intellij.execution.actions.RunConfigurationProducer
import org.elixir_lang.PlatformTestCase
import org.elixir_lang.espec.configuration.MixESpecRunConfigurationProducer
import org.elixir_lang.exunit.configuration.MixExUnitRunConfigurationProducer

class TestProducerTest : PlatformTestCase() {
    fun testTheExUnitProducerNamesAndRunsATestFileByItsPathFromTheProject() {
        assertRun(MixExUnitRunConfigurationProducer::class.java, "test/a_test.exs", "Mix ExUnit test/a_test.exs")
    }

    fun testTheESpecProducerNamesAndRunsASpecFileByItsPathFromTheProject() {
        assertRun(MixESpecRunConfigurationProducer::class.java, "spec/a_spec.exs", "Mix ESpec spec/a_spec.exs")
    }

    private fun assertRun(producerClass: Class<out RunConfigurationProducer<*>>, path: String, name: String) {
        myFixture.addFileToProject("mix.exs", "")
        val file = myFixture.addFileToProject(path, "")
        val context = ConfigurationContext.createEmptyContextForLocation(PsiLocation(file))

        val configuration =
            RunConfigurationProducer.getInstance(producerClass).createConfigurationFromContext(context)!!.configuration
                    as Configuration

        assertEquals("$name with arguments $path", "${configuration.name} with arguments ${configuration.programParameters}")
    }
}
