package org.elixir_lang.run

import com.intellij.execution.PsiLocation
import com.intellij.execution.actions.ConfigurationContext
import com.intellij.execution.actions.RunConfigurationProducer
import com.intellij.execution.configurations.RunConfiguration
import com.intellij.psi.PsiManager
import com.intellij.testFramework.IndexingTestUtil
import com.intellij.testFramework.PsiTestUtil
import com.intellij.testFramework.VfsTestUtil
import org.elixir_lang.espec.configuration.MixESpecRunConfigurationProducer
import org.elixir_lang.exunit.configuration.MixExUnitRunConfigurationProducer
import org.elixir_lang.junit.HeavyTestCase
import org.elixir_lang.espec.Configuration as ESpecConfiguration
import org.elixir_lang.exunit.Configuration as ExUnitConfiguration

/** The run configurations made on a test directory of a Mix project. */
class TestProducerDirectoryHeavyTest : HeavyTestCase() {
    fun testTheExUnitProducerRunsADirectoryUnderAFolderWithASpaceAsOneArgument() {
        val configuration =
            configuration(MixExUnitRunConfigurationProducer::class.java, "test", "a_test.exs") as ExUnitConfiguration

        assertEquals(listOf("test/a dir"), configuration.mixTestArgumentList)
    }

    fun testTheESpecProducerRunsEachSpecOfADirectoryUnderAFolderWithASpaceAsOneArgument() {
        val configuration = configuration(
            MixESpecRunConfigurationProducer::class.java,
            "spec",
            "a_spec.exs",
            "b_spec.exs",
        ) as ESpecConfiguration

        assertEquals(
            listOf("spec/a dir/a_spec.exs", "spec/a dir/b_spec.exs"),
            configuration.mixESpecArgumentList.sorted(),
        )
    }

    /** The configuration [producerClass] makes on `a dir`, which holds [files], under the test source root [sources]. */
    private fun configuration(
        producerClass: Class<out RunConfigurationProducer<*>>,
        sources: String,
        vararg files: String,
    ): RunConfiguration {
        val root = tempDir.createVirtualDir()
        VfsTestUtil.createFile(root, "mix.exs", "")
        files.forEach { VfsTestUtil.createFile(root, "$sources/a dir/$it", "") }
        PsiTestUtil.addContentRoot(module, root)
        PsiTestUtil.addSourceRoot(module, root.findChild(sources)!!, true)
        IndexingTestUtil.waitUntilIndexesAreReady(project)
        val directory = PsiManager.getInstance(project).findDirectory(root.findFileByRelativePath("$sources/a dir")!!)!!
        val context = ConfigurationContext.createEmptyContextForLocation(PsiLocation(directory))

        return RunConfigurationProducer.getInstance(producerClass).createConfigurationFromContext(context)!!.configuration
    }
}
