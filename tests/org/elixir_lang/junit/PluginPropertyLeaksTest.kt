package org.elixir_lang.junit

import com.intellij.util.SystemProperties
import org.elixir_lang.junit.logs.expectErrors
import org.elixir_lang.junit.logs.runNested
import org.elixir_lang.junit.logs.samples.LeakingThenCleanSuiteSample
import org.elixir_lang.junit.logs.samples.LeavesThePropertyClearedSample
import org.elixir_lang.junit.logs.samples.LeavesThePropertySetSample
import org.elixir_lang.junit.logs.samples.RestoresThePropertySample
import org.elixir_lang.junit.logs.samples.SAMPLE_PROPERTY
import org.elixir_lang.junit.logs.samples.SAMPLE_PROPERTY_VALUE
import org.junit.platform.engine.TestExecutionResult
import org.junit.platform.engine.discovery.DiscoverySelectors.selectClass

/** Runs each sample class in a nested launcher, which loads its own [PluginPropertyLeaks]. */
class PluginPropertyLeaksTest : UnitTestCase() {
    fun testAClassThatSetsAPropertyIsNamed() {
        assertEquals(
            listOf(leak(LeavesThePropertySetSample::class.java, "<unset>", SAMPLE_PROPERTY_VALUE)),
            leaksOf(LeavesThePropertySetSample::class.java, before = null),
        )
    }

    fun testAClassThatClearsAPropertyIsNamed() {
        assertEquals(
            listOf(leak(LeavesThePropertyClearedSample::class.java, SAMPLE_PROPERTY_VALUE, "<unset>")),
            leaksOf(LeavesThePropertyClearedSample::class.java, before = SAMPLE_PROPERTY_VALUE),
        )
    }

    fun testAClassThatRestoresIsNotNamed() {
        // Outside `expectErrors`: any error the nested run logs fails this test.
        val results = runWithout(RestoresThePropertySample::class.java)

        assertEquals(setOf("seesItSet", "stillSeesItSet"), results.keys)
        for ((name, finished) in results) {
            assertEquals(name, TestExecutionResult.Status.SUCCESSFUL, finished.result.status)
        }
    }

    fun testOnlyTheLeakingClassIsNamed() {
        assertEquals(
            listOf(leak(LeavesThePropertySetSample::class.java, "<unset>", SAMPLE_PROPERTY_VALUE)),
            leaksOf(LeakingThenCleanSuiteSample::class.java, before = null),
        )
    }

    private fun leaksOf(sample: Class<*>, before: String?): List<String> =
        withSampleProperty(before) {
            expectErrors(PluginPropertyLeaks::class.java, Regex(Regex.escape(SAMPLE_PROPERTY))) {
                runNested(selectClass(sample))
            }
        }

    private fun runWithout(sample: Class<*>) = withSampleProperty(null) { runNested(selectClass(sample)) }

    private fun leak(sample: Class<*>, before: String, after: String) =
        "${sample.name} left system property $SAMPLE_PROPERTY changed from $before to $after"

    private fun <T> withSampleProperty(value: String?, block: () -> T): T {
        val original = SystemProperties.setProperty(SAMPLE_PROPERTY, value)
        try {
            return block()
        } finally {
            SystemProperties.setProperty(SAMPLE_PROPERTY, original)
        }
    }
}
