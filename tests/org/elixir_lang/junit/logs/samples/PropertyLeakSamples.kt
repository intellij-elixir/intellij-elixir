package org.elixir_lang.junit.logs.samples

import com.intellij.util.SystemProperties
import org.junit.AfterClass
import org.junit.Assert.assertEquals
import org.junit.BeforeClass
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.Suite

// Run only by `PluginPropertyLeaksTest`, in a nested launcher; the `test` task excludes this package.

const val SAMPLE_PROPERTY = "org.elixir_lang.junit.sample"
const val SAMPLE_PROPERTY_VALUE = "sample value"

class LeavesThePropertySetSample {
    @Test
    fun setsIt() {
        System.setProperty(SAMPLE_PROPERTY, SAMPLE_PROPERTY_VALUE)
    }
}

class LeavesThePropertyClearedSample {
    @Test
    fun clearsIt() {
        System.clearProperty(SAMPLE_PROPERTY)
    }
}

class LeavesThePropertyAloneSample {
    @Test
    fun touchesNothing() {
    }
}

class RestoresThePropertySample {
    @Test
    fun seesItSet() {
        assertEquals(SAMPLE_PROPERTY_VALUE, System.getProperty(SAMPLE_PROPERTY))
    }

    @Test
    fun stillSeesItSet() {
        assertEquals(SAMPLE_PROPERTY_VALUE, System.getProperty(SAMPLE_PROPERTY))
    }

    companion object {
        private var original: String? = null

        @BeforeClass
        @JvmStatic
        fun setIt() {
            original = System.setProperty(SAMPLE_PROPERTY, SAMPLE_PROPERTY_VALUE)
        }

        @AfterClass
        @JvmStatic
        fun restoreIt() {
            SystemProperties.setProperty(SAMPLE_PROPERTY, original)
        }
    }
}

@RunWith(Suite::class)
@Suite.SuiteClasses(LeavesThePropertySetSample::class, LeavesThePropertyAloneSample::class)
class LeakingThenCleanSuiteSample
