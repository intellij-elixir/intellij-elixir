package org.elixir_lang.run

import com.intellij.execution.PsiLocation
import com.intellij.execution.RunManager
import com.intellij.execution.RunnerAndConfigurationSettings
import com.intellij.execution.actions.ConfigurationContext
import com.intellij.execution.actions.RunConfigurationProducer
import com.intellij.execution.configurations.RunConfiguration
import com.intellij.openapi.util.Disposer
import com.intellij.psi.PsiElement
import org.elixir_lang.PlatformTestCase
import org.elixir_lang.elixir.configuration.ElixirScriptProducer
import org.elixir_lang.iex.configuration.IExScriptProducer
import org.elixir_lang.iex.mix.configuration.IExMixScriptProducer
import org.elixir_lang.mix.configuration.MixScriptProducer

/** A test that saves run configurations, which the light project would otherwise keep for every later test. */
abstract class RunConfigurationTestCase : PlatformTestCase() {
    /** The producers of a script's entries, in their registration order. */
    protected val scriptProducers: List<Class<out RunConfigurationProducer<*>>> =
        listOf(
            MixScriptProducer::class.java,
            ElixirScriptProducer::class.java,
            IExMixScriptProducer::class.java,
            IExScriptProducer::class.java,
        )

    /** Removes [settings] from the project's run configurations when the test ends, and returns it. */
    protected fun removeAfterTest(settings: RunnerAndConfigurationSettings): RunnerAndConfigurationSettings {
        val runManager = RunManager.getInstance(project)

        Disposer.register(myFixture.testRootDisposable) { runManager.removeConfiguration(settings) }

        return settings
    }

    protected fun context(element: PsiElement): ConfigurationContext =
        ConfigurationContext.createEmptyContextForLocation(PsiLocation(element))

    /** The configuration [producerClass] makes from [element], or `null` if it makes none. */
    protected fun configuration(
        producerClass: Class<out RunConfigurationProducer<*>>,
        element: PsiElement
    ): RunConfiguration? = settings(producerClass, element)?.configuration

    /** Saves the configuration [producerClass] makes from [element] until the test ends, and returns it. */
    protected fun save(
        producerClass: Class<out RunConfigurationProducer<*>>,
        element: PsiElement
    ): RunnerAndConfigurationSettings =
        removeAfterTest(settings(producerClass, element)!!).also { RunManager.getInstance(project).addConfiguration(it) }

    /** Asserts the configuration [producerClass] makes from [element] runs in the fixture's module. */
    protected fun assertRunsInTheModuleHolding(producerClass: Class<out RunConfigurationProducer<*>>, element: PsiElement) {
        val configuration = configuration(producerClass, element) as Configuration

        assertEquals(configuration.name, myFixture.module, configuration.ensureModule())
    }

    private fun settings(producerClass: Class<out RunConfigurationProducer<*>>, element: PsiElement) =
        RunConfigurationProducer.getInstance(producerClass).createConfigurationFromContext(context(element))
            ?.configurationSettings
}
