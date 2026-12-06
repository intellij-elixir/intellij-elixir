package org.elixir_lang.run.script

import com.intellij.compiler.options.CompileStepBeforeRun
import com.intellij.execution.RunManager
import com.intellij.execution.RunnerAndConfigurationSettings
import com.intellij.execution.actions.RunConfigurationProducer
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.util.io.FileUtil
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import org.elixir_lang.elixir.configuration.ElixirScriptProducer
import org.elixir_lang.iex.configuration.IExScriptProducer
import org.elixir_lang.iex.mix.configuration.Factory as IExMixFactory
import org.elixir_lang.iex.mix.configuration.IExMixScriptProducer
import org.elixir_lang.mix.configuration.MixScriptProducer
import org.elixir_lang.run.RunConfigurationTestCase
import org.elixir_lang.elixir.Configuration as ElixirConfiguration
import org.elixir_lang.iex.Configuration as IExConfiguration
import org.elixir_lang.iex.mix.Configuration as IExMixConfiguration
import org.elixir_lang.mix.Configuration as MixConfiguration
import org.elixir_lang.run.Configuration as RunConfiguration

class ProducerTest : RunConfigurationTestCase() {
    fun testAScriptInAMixProjectIsRunByMixRunFromTheFile() = assertMixRun(fromElement = false)

    fun testAScriptInAMixProjectIsRunByMixRunFromAnElementInIt() = assertMixRun(fromElement = true)

    fun testAScriptInAMixProjectIsRunByElixirFromTheFile() = assertElixir(fromElement = false)

    fun testAScriptInAMixProjectIsRunByElixirFromAnElementInIt() = assertElixir(fromElement = true)

    fun testAScriptInAMixProjectIsRunByIExMixRunFromTheFile() = assertIExMixRun(fromElement = false)

    fun testAScriptInAMixProjectIsRunByIExMixRunFromAnElementInIt() = assertIExMixRun(fromElement = true)

    fun testADotIExInAMixProjectIsLoadedByIExMixFromTheFile() = assertIExMixDotIEx(fromElement = false)

    fun testADotIExInAMixProjectIsLoadedByIExMixFromAnElementInIt() = assertIExMixDotIEx(fromElement = true)

    fun testADotIExInAMixProjectGetsNoMixRunOrElixirConfiguration() {
        mixExs()
        val file = file("rel/overlays/.iex.exs")

        assertNull(configuration(MixScriptProducer::class.java, file))
        assertNull(configuration(ElixirScriptProducer::class.java, file))
        assertNull(configuration(IExScriptProducer::class.java, file))
    }

    fun testAScriptOutsideAMixProjectIsRunByElixirOnly() {
        val file = file("scripts/my_script.exs")

        assertNull(configuration(MixScriptProducer::class.java, file))
        assertNull(configuration(IExMixScriptProducer::class.java, file))
        assertTrue(configuration(ElixirScriptProducer::class.java, file)!!.name.startsWith("Elixir "))
    }

    fun testADotIExOutsideAMixProjectIsLoadedByIEx() {
        val file = file("rel/.iex.exs")
        val configuration = configuration(IExScriptProducer::class.java, file) as IExConfiguration

        assertTrue(configuration.name.startsWith("IEx --dot-iex "))
        assertEquals(listOf("--dot-iex"), configuration.iexArgumentList.take(1))
        assertNull(configuration(IExMixScriptProducer::class.java, file))
        assertNull(configuration(ElixirScriptProducer::class.java, file))
    }

    fun testEachConfigurationInAMixProjectStartsWithoutTheBuildStep() {
        mixExs()
        val script = file("scripts/my_script.exs")
        val dotIEx = file("rel/overlays/.iex.exs")

        assertNoBuildStep(MixScriptProducer::class.java, script)
        assertNoBuildStep(ElixirScriptProducer::class.java, script)
        assertNoBuildStep(IExMixScriptProducer::class.java, script)
        assertNoBuildStep(IExMixScriptProducer::class.java, dotIEx)
    }

    fun testEachConfigurationOutsideAMixProjectStartsWithoutTheBuildStep() {
        assertNoBuildStep(ElixirScriptProducer::class.java, file("scripts/my_script.exs"))
        assertNoBuildStep(IExScriptProducer::class.java, file("rel/.iex.exs"))
    }

    /** Without a module a configuration finds one from its working directory, which can lie outside every module. */
    fun testEachConfigurationRunsInTheModuleHoldingTheScript() {
        val script = file("scripts/my_script.exs")
        val dotIEx = file("rel/.iex.exs")

        assertRunsInTheModuleHolding(ElixirScriptProducer::class.java, script)
        assertRunsInTheModuleHolding(IExScriptProducer::class.java, dotIEx)

        mixExs()

        assertRunsInTheModuleHolding(MixScriptProducer::class.java, script)
        assertRunsInTheModuleHolding(ElixirScriptProducer::class.java, script)
        assertRunsInTheModuleHolding(IExMixScriptProducer::class.java, script)
        assertRunsInTheModuleHolding(IExMixScriptProducer::class.java, file("rel/overlays/.iex.exs"))
    }

    fun testATestFileGetsNoScriptConfiguration() {
        mixExs()
        val file = file("test/a_test.exs")

        for (producer in scriptProducers) assertNull(configuration(producer, file))
    }

    fun testASavedConfigurationIsFoundAgainNotCreatedTwice() {
        mixExs()
        val file = file("scripts/my_script.exs")
        val created = save(MixScriptProducer::class.java, file)

        val found = RunConfigurationProducer.getInstance(MixScriptProducer::class.java)
            .findOrCreateConfigurationFromContext(context(file))!!.configurationSettings

        assertSame(created, found)
        assertEquals(1, RunManager.getInstance(project).allSettings.count { it.configuration is MixConfiguration })
    }

    fun testASavedConfigurationWithArgumentsAddedIsFoundAgain() {
        mixExs()
        val script = file("scripts/my_script.exs")
        val dotIEx = file("rel/overlays/.iex.exs")
        val mix = save(MixScriptProducer::class.java, script)
        val elixir = save(ElixirScriptProducer::class.java, script)
        val iexMix = save(IExMixScriptProducer::class.java, script)
        val iexMixDotIEx = save(IExMixScriptProducer::class.java, dotIEx)

        (mix.configuration as MixConfiguration).let { it.programParameters = "${it.programParameters} --verbose" }
        (elixir.configuration as ElixirConfiguration).elixirArgumentList.add("--verbose")
        (iexMix.configuration as IExMixConfiguration).let { it.programParameters = "${it.programParameters} --verbose" }
        (iexMixDotIEx.configuration as IExMixConfiguration).iexArgumentList.addAll(listOf("--sname", "dev"))

        assertSame(mix, found(MixScriptProducer::class.java, script))
        assertSame(elixir, found(ElixirScriptProducer::class.java, script))
        assertSame(iexMix, found(IExMixScriptProducer::class.java, script))
        assertSame(iexMixDotIEx, found(IExMixScriptProducer::class.java, dotIEx))
    }

    /** A saved configuration is found again by the script its argument names, however the user wrote the path. */
    fun testASavedConfigurationWhoseScriptPathIsWrittenAnotherWayIsFoundAgain() {
        val folder = FileUtil.toSystemIndependentName(mixExs().virtualFile.parent.path)
        val script = file("scripts/my_script.exs")
        val dotIEx = file("rel/overlays/.iex.exs")
        val mix = save(MixScriptProducer::class.java, script)
        val elixir = save(ElixirScriptProducer::class.java, script)
        val iexMix = save(IExMixScriptProducer::class.java, script)
        val iexMixDotIEx = save(IExMixScriptProducer::class.java, dotIEx)

        for (spelling in spellings(folder, "scripts/my_script.exs")) {
            (mix.configuration as MixConfiguration).programParameters = runParameters(spelling)
            (elixir.configuration as ElixirConfiguration).elixirArgumentList = mutableListOf(spelling)
            (iexMix.configuration as IExMixConfiguration).programParameters = runParameters(spelling)

            assertSame(spelling, mix, found(MixScriptProducer::class.java, script))
            assertSame(spelling, elixir, found(ElixirScriptProducer::class.java, script))
            assertSame(spelling, iexMix, found(IExMixScriptProducer::class.java, script))
        }

        for (spelling in spellings(folder, "rel/overlays/.iex.exs")) {
            (iexMixDotIEx.configuration as IExMixConfiguration).iexArgumentList = mutableListOf("--dot-iex", spelling)

            assertSame(spelling, iexMixDotIEx, found(IExMixScriptProducer::class.java, dotIEx))
        }
    }

    /** Outside a Mix project the script is given in full, which the user can write with `\`, `./` or `..` as well. */
    fun testASavedIExConfigurationWhoseDotIExPathIsWrittenAnotherWayIsFoundAgain() {
        val dotIEx = file("rel/.iex.exs")
        val saved = save(IExScriptProducer::class.java, dotIEx)
        val path = dotIEx.virtualFile.path

        for (spelling in listOf(path.replace('/', '\\'), path.replace("/rel/", "/./rel/"), path.replace("/rel/", "/lib/../rel/"))) {
            (saved.configuration as IExConfiguration).iexArgumentList = mutableListOf("--dot-iex", spelling)

            assertSame(spelling, saved, found(IExScriptProducer::class.java, dotIEx))
        }
    }

    /** `run FILE` as the Program parameters field holds it, where a `\\` is how a path writes its `\`. */
    private fun runParameters(spelling: String) = "run " + spelling.replace("\\", "\\\\")

    /** The same script written by hand, by the Windows chooser, with `./` or `..`, or in full. */
    private fun spellings(folder: String, path: String) =
        listOf(path.replace('/', '\\'), "./$path", "lib/../$path", "$folder/$path")

    /** `elixir` runs the first argument no option takes, so a path later in the list is not the script that runs. */
    fun testAnElixirConfigurationThatRunsAnotherScriptIsNotFound() {
        mixExs()
        val main = file("scripts/main.exs")
        val helpers = file("lib/helpers.exs")
        val input = file("priv/input.exs")
        val saved = save(ElixirScriptProducer::class.java, main)
        val configuration = saved.configuration as ElixirConfiguration

        configuration.elixirArgumentList = mutableListOf("-r", "lib/helpers.exs", "scripts/main.exs")
        assertNull(found(ElixirScriptProducer::class.java, helpers))

        configuration.elixirArgumentList = mutableListOf("scripts/main.exs", "priv/input.exs")
        assertNull(found(ElixirScriptProducer::class.java, input))
        assertSame(saved, found(ElixirScriptProducer::class.java, main))
    }

    /** `mix run` runs the script straight after `run`; a later `run` is an argument that script gets. */
    fun testAMixConfigurationThatRunsAnotherScriptWithThisOneAsAnArgumentIsNotFound() {
        mixExs()
        val driver = file("scripts/driver.exs")
        val job = file("scripts/job.exs")
        val mix = save(MixScriptProducer::class.java, driver)
        val iexMix = save(IExMixScriptProducer::class.java, driver)

        (mix.configuration as MixConfiguration).programParameters = "run scripts/driver.exs run scripts/job.exs"
        (iexMix.configuration as IExMixConfiguration).programParameters = "run scripts/driver.exs run scripts/job.exs"

        assertNull(found(MixScriptProducer::class.java, job))
        assertNull(found(IExMixScriptProducer::class.java, job))
        assertSame(mix, found(MixScriptProducer::class.java, driver))
        assertSame(iexMix, found(IExMixScriptProducer::class.java, driver))
    }

    /** Only one of two `--dot-iex` loads, and a miss is allowed where a false match is not, so neither is taken. */
    fun testAnIExConfigurationWithTwoDotIExsIsNotFoundForEither() {
        mixExs()
        val first = file("rel/one/.iex.exs")
        val second = file("rel/two/.iex.exs")
        val iexMix = save(IExMixScriptProducer::class.java, first)

        (iexMix.configuration as IExMixConfiguration).iexArgumentList =
            mutableListOf("--dot-iex", "rel/one/.iex.exs", "--dot-iex", "rel/two/.iex.exs")

        assertNull(found(IExMixScriptProducer::class.java, first))
        assertNull(found(IExMixScriptProducer::class.java, second))
    }

    fun testASavedConfigurationFromATemplateWithOptionsIsFoundAgain() {
        mixExs()
        iexMixTemplate().iexArgumentList = mutableListOf("--dot-iex", "init.exs")
        val file = file("scripts/my_script.exs")
        val saved = save(IExMixScriptProducer::class.java, file)

        assertSame(saved, found(IExMixScriptProducer::class.java, file))
    }

    fun testADotIExConfigurationRunsNoMixTaskFromTheTemplate() {
        mixExs()
        iexMixTemplate().programParameters = "run scripts/bootstrap.exs"
        val file = file("rel/overlays/.iex.exs")
        val saved = save(IExMixScriptProducer::class.java, file)

        assertNull((saved.configuration as IExMixConfiguration).programParameters)
        assertSame(saved, found(IExMixScriptProducer::class.java, file))
    }

    fun testADifferentScriptIsNotTheSavedConfiguration() {
        mixExs()
        save(MixScriptProducer::class.java, file("scripts/one.exs"))

        assertNull(found(MixScriptProducer::class.java, file("scripts/two.exs")))
    }

    fun testDebugRunsTheScriptUnderTheDebugTask() {
        mixExs()
        val file = file("scripts/my_script.exs")
        val mix = configuration(MixScriptProducer::class.java, file) as MixConfiguration
        val iexMix = configuration(IExMixScriptProducer::class.java, file) as IExMixConfiguration

        assertEquals(
            "do intellij_elixir.debug, run scripts/my_script.exs",
            mix.debuggedConfiguration("node@host", "cookie").programParameters
        )
        assertEquals(
            "do intellij_elixir.debug, run scripts/my_script.exs",
            iexMix.debuggedConfiguration("node@host", "cookie").programParameters
        )
    }

    private fun found(producerClass: Class<out RunConfigurationProducer<*>>, file: PsiFile): RunnerAndConfigurationSettings? =
        RunConfigurationProducer.getInstance(producerClass).findExistingConfiguration(context(file))

    /** The project's template for IEx Mix configurations, put back as it was when the test ends. */
    private fun iexMixTemplate(): IExMixConfiguration {
        val template =
            RunManager.getInstance(project).getConfigurationTemplate(IExMixFactory).configuration as IExMixConfiguration
        val iexArguments = template.iexArgumentList.toList()
        val programParameters = template.programParameters

        Disposer.register(myFixture.testRootDisposable) {
            template.iexArgumentList = iexArguments.toMutableList()
            template.programParameters = programParameters
        }

        return template
    }

    private fun assertNoBuildStep(producerClass: Class<out RunConfigurationProducer<*>>, file: PsiFile) {
        val configuration = configuration(producerClass, file)!!

        assertFalse(
            "${configuration.name} starts with the Build step",
            configuration.beforeRunTasks.any { it.providerId == CompileStepBeforeRun.ID && it.isEnabled }
        )
    }

    private fun assertMixRun(fromElement: Boolean) {
        val configuration: MixConfiguration =
            made(MixScriptProducer::class.java, "scripts/my_script.exs", fromElement, "Mix run scripts/my_script.exs")

        assertEquals("run scripts/my_script.exs", configuration.programParameters)
    }

    private fun assertElixir(fromElement: Boolean) {
        val configuration: ElixirConfiguration =
            made(ElixirScriptProducer::class.java, "scripts/my_script.exs", fromElement, "Elixir scripts/my_script.exs")

        assertEquals("scripts/my_script.exs", configuration.programParameters)
    }

    private fun assertIExMixRun(fromElement: Boolean) {
        val configuration: IExMixConfiguration =
            made(IExMixScriptProducer::class.java, "scripts/my_script.exs", fromElement, "IEx Mix run scripts/my_script.exs")

        assertEquals("run scripts/my_script.exs", configuration.programParameters)
        assertNull(configuration.iexArguments)
    }

    private fun assertIExMixDotIEx(fromElement: Boolean) {
        val configuration: IExMixConfiguration = made(
            IExMixScriptProducer::class.java,
            "rel/overlays/.iex.exs",
            fromElement,
            "IEx Mix --dot-iex rel/overlays/.iex.exs"
        )

        assertEquals("--dot-iex rel/overlays/.iex.exs", configuration.iexArguments)
        assertNull(configuration.programParameters)
    }

    /**
     * The configuration [producerClass] makes for the script at [path] in a Mix project, from the file or an element in
     * it, after asserting its [name] and that it works in the project's folder.
     */
    private fun <C : RunConfiguration> made(
        producerClass: Class<out RunConfigurationProducer<*>>,
        path: String,
        fromElement: Boolean,
        name: String
    ): C {
        val mixExs = mixExs()

        @Suppress("UNCHECKED_CAST")
        val configuration = configuration(producerClass, target(file(path), fromElement)) as C

        assertEquals(name, configuration.name)
        assertWorkingDirectory(mixExs, configuration)

        return configuration
    }

    private fun assertWorkingDirectory(mixExs: PsiFile, configuration: RunConfiguration) {
        assertEquals(
            FileUtil.toSystemIndependentName(mixExs.virtualFile.parent.path),
            FileUtil.toSystemIndependentName(configuration.workingDirectory!!)
        )
    }

    private fun mixExs(): PsiFile = myFixture.addFileToProject("mix.exs", "")

    private fun file(path: String): PsiFile = myFixture.addFileToProject(path, "IO.puts(1)\n")

    private fun target(file: PsiFile, fromElement: Boolean): PsiElement = if (fromElement) file.findElementAt(0)!! else file
}
