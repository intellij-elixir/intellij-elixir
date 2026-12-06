package org.elixir_lang.run

import com.intellij.execution.actions.RunConfigurationProducer
import com.intellij.execution.configurations.RunConfiguration
import com.intellij.openapi.util.text.StringUtil
import com.intellij.psi.PsiElement
import org.elixir_lang.espec.configuration.MixESpecRunConfigurationProducer
import org.elixir_lang.exunit.configuration.MixExUnitRunConfigurationProducer
import java.io.File
import org.elixir_lang.espec.Configuration as ESpecConfiguration
import org.elixir_lang.exunit.Configuration as ExUnitConfiguration

class TestProducerTest : RunConfigurationTestCase() {
    fun testTheExUnitProducerNamesAndRunsATestFileByItsPathFromTheProject() {
        assertRun(MixExUnitRunConfigurationProducer::class.java, "test/a_test.exs", "Mix ExUnit test/a_test.exs")
    }

    fun testTheESpecProducerNamesAndRunsASpecFileByItsPathFromTheProject() {
        assertRun(MixESpecRunConfigurationProducer::class.java, "spec/a_spec.exs", "Mix ESpec spec/a_spec.exs")
    }

    fun testTheExUnitProducerRunsAFileUnderAFolderWithASpaceAsOneArgument() {
        assertEquals(listOf("test/a dir/a_test.exs"), exUnitArguments(line = null))
    }

    fun testTheExUnitProducerRunsALineOfAFileUnderAFolderWithASpaceAsOneArgument() {
        assertEquals(listOf("test/a dir/a_test.exs:3"), exUnitArguments(line = 3))
    }

    fun testTheESpecProducerRunsAFileUnderAFolderWithASpaceAsOneArgument() {
        assertEquals(listOf("spec/a dir/a_spec.exs"), eSpecArguments(line = null))
    }

    fun testTheESpecProducerRunsALineOfAFileUnderAFolderWithASpaceAsOneArgument() {
        assertEquals(listOf("spec/a dir/a_spec.exs:3"), eSpecArguments(line = 3))
    }

    /** Without a module a configuration finds one from its working directory, which can lie outside every module. */
    fun testTheExUnitProducerRunsATestFileWithNoMixExsInTheModuleHoldingIt() {
        assertRunsInTheModuleHolding(MixExUnitRunConfigurationProducer::class.java, "test/a_test.exs")
    }

    fun testTheESpecProducerRunsASpecFileWithNoMixExsInTheModuleHoldingIt() {
        assertRunsInTheModuleHolding(MixESpecRunConfigurationProducer::class.java, "spec/a_spec.exs")
    }

    fun testASavedExUnitConfigurationWhoseWorkingDirectoryIsWrittenWithADotDotIsFoundAgain() {
        assertFoundWithTheWorkingDirectoryWrittenWithADotDot(MixExUnitRunConfigurationProducer::class.java, "test/a_test.exs")
    }

    fun testASavedESpecConfigurationWhoseWorkingDirectoryIsWrittenWithADotDotIsFoundAgain() {
        assertFoundWithTheWorkingDirectoryWrittenWithADotDot(MixESpecRunConfigurationProducer::class.java, "spec/a_spec.exs")
    }

    /** The folder a user typed or a chooser wrote is the same one as the folder the producer gives. */
    private fun assertFoundWithTheWorkingDirectoryWrittenWithADotDot(
        producerClass: Class<out RunConfigurationProducer<*>>,
        path: String
    ) {
        myFixture.addFileToProject("mix.exs", "")
        val file = myFixture.addFileToProject(path, "defmodule A do\nend\n")
        val saved = save(producerClass, file)
        val configuration = saved.configuration as Configuration
        val folder = configuration.workingDirectory!!

        configuration.workingDirectory = "$folder/../${File(folder).name}"

        assertSame(saved, found(producerClass, file))
    }

    private fun assertRunsInTheModuleHolding(producerClass: Class<out RunConfigurationProducer<*>>, path: String) =
        assertRunsInTheModuleHolding(producerClass, myFixture.addFileToProject(path, "defmodule A do\nend\n"))

    private fun assertRun(producerClass: Class<out RunConfigurationProducer<*>>, path: String, name: String) {
        val configuration = configuration(producerClass, path, line = null) as Configuration

        assertEquals("$name with arguments $path", "${configuration.name} with arguments ${configuration.programParameters}")
    }

    /** The arguments of an ExUnit run of a test file under a folder with a space. */
    private fun exUnitArguments(line: Int?): List<String> {
        val configuration = configuration(MixExUnitRunConfigurationProducer::class.java, "test/a dir/a_test.exs", line)

        return (configuration as ExUnitConfiguration).mixTestArgumentList
    }

    /** The arguments of an ESpec run of a spec file under a folder with a space. */
    private fun eSpecArguments(line: Int?): List<String> {
        val configuration = configuration(MixESpecRunConfigurationProducer::class.java, "spec/a dir/a_spec.exs", line)

        return (configuration as ESpecConfiguration).mixESpecArgumentList
    }

    /** The configuration [producerClass] makes for the file at [path], or for the call on its line [line]. */
    private fun configuration(
        producerClass: Class<out RunConfigurationProducer<*>>,
        path: String,
        line: Int?,
    ): RunConfiguration {
        myFixture.addFileToProject("mix.exs", "")
        val file = myFixture.addFileToProject(path, "defmodule A do\n  def a do\n    :ok\n  end\nend\n")
        val element: PsiElement =
            if (line == null) file else file.findElementAt(StringUtil.lineColToOffset(file.text, line - 1, 4))!!

        return configuration(producerClass, element)!!
    }
}
