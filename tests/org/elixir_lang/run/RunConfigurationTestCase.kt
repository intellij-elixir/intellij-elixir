package org.elixir_lang.run

import com.intellij.execution.PsiLocation
import com.intellij.execution.RunManager
import com.intellij.execution.RunnerAndConfigurationSettings
import com.intellij.execution.actions.ConfigurationContext
import com.intellij.execution.actions.RunConfigurationProducer
import com.intellij.execution.configurations.RunConfiguration
import com.intellij.openapi.util.Disposer
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiFileFactory
import org.elixir_lang.ElixirLanguage
import org.elixir_lang.PlatformTestCase
import org.elixir_lang.elixir.configuration.ElixirScriptProducer
import org.elixir_lang.iex.configuration.IExScriptProducer
import org.elixir_lang.iex.mix.configuration.IExMixScriptProducer
import org.elixir_lang.mix.configuration.MixScriptProducer

/**
 * A test of run configuration producers. A configuration it saves is removed when the test ends, as the light project
 * would otherwise keep it for every later test.
 */
abstract class RunConfigurationTestCase : PlatformTestCase() {
    /** The producers of a script's entries, in their registration order. */
    protected val scriptProducers: List<Class<out RunConfigurationProducer<*>>> =
        listOf(
            MixScriptProducer::class.java,
            ElixirScriptProducer::class.java,
            IExMixScriptProducer::class.java,
            IExScriptProducer::class.java,
        )

    /** A script at [path] in the project. */
    protected fun addScript(path: String): PsiFile = myFixture.addFileToProject(path, "IO.puts(1)\n")

    /** [path], from [folder], written by hand, by the Windows chooser, with `./` or `..`, or in full. */
    protected fun spellings(folder: String, path: String): List<String> =
        listOf(path.replace('/', '\\'), "./$path", "lib/../$path", "$folder/$path")

    /** A file named [name] holding [text] with no virtual file, as a decompiled `.beam`'s is. */
    protected fun fileWithoutVirtualFile(name: String, text: String = "IO.puts(1)\n"): PsiFile =
        PsiFileFactory.getInstance(project)
            .createFileFromText(name, ElixirLanguage, text, false, false)
            .also { assertNull("$name has a virtual file", it.virtualFile) }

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

    /** The saved configuration [producerClass] takes for [element]'s, or `null` if none. */
    protected fun found(
        producerClass: Class<out RunConfigurationProducer<*>>,
        element: PsiElement
    ): RunnerAndConfigurationSettings? =
        RunConfigurationProducer.getInstance(producerClass).findExistingConfiguration(context(element))

    /** Asserts the configuration [producerClass] makes from [element] runs in the fixture's module. */
    protected fun assertRunsInTheModuleHolding(producerClass: Class<out RunConfigurationProducer<*>>, element: PsiElement) {
        val configuration = configuration(producerClass, element) as Configuration

        assertEquals(configuration.name, myFixture.module, configuration.ensureModule())
    }

    private fun settings(producerClass: Class<out RunConfigurationProducer<*>>, element: PsiElement) =
        RunConfigurationProducer.getInstance(producerClass).createConfigurationFromContext(context(element))
            ?.configurationSettings
}
