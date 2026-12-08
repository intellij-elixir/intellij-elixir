package org.elixir_lang.declaration

import com.intellij.openapi.util.Disposer
import com.intellij.util.SystemProperties
import org.elixir_lang.expander.ExpanderSource
import org.elixir_lang.junit.LightTestCase
import org.elixir_lang.psi.scope.call_definition_clause.LegacyWalkSource
import org.elixir_lang.settings.ElixirExperimentalSettings
import org.elixir_lang.settings.RUN_EXPANDER_PROPERTY

class ExpanderFlagTest : LightTestCase() {
    private var savedProperty: String? = null

    override fun setUp() {
        super.setUp()
        savedProperty = SystemProperties.setProperty(SOURCE_PROPERTY, null)
        disableExpander(testRootDisposable)
    }

    override fun tearDown() {
        try {
            SystemProperties.setProperty(SOURCE_PROPERTY, savedProperty)
        } finally {
            super.tearDown()
        }
    }

    fun testTheSettingIsOffByDefault() {
        assertFalse(defaultWithRunExpander(null))
    }

    fun testTheHarnessPropertyTurnsTheDefaultOn() {
        assertTrue(defaultWithRunExpander("true"))
    }

    fun testTheSettingOnMovesTheExpanderFeatures() {
        assertFalse(expanderFlagOn())
        assertEquals(Feature.entries.associateWith { LegacyWalkSource }, Feature.entries.associateWith(::sourceFor))

        enableExpander(testRootDisposable)

        assertTrue(expanderFlagOn())
        assertEquals(
            Feature.entries.associateWith { if (it in EXPANDER_FEATURES) expanderValueFor(it) else LegacyWalkSource },
            Feature.entries.associateWith(::sourceFor),
        )
    }

    /** A protocol's implementations expand every `defimpl`'s file, so they read the computing value, not navigation's. */
    fun testTheSettingOnPutsTheComputingExpanderBehindImplementations() {
        enableExpander(testRootDisposable)

        assertSame(ExpanderSource, sourceFor(Feature.IMPLEMENTATIONS))
    }

    fun testThePropertyIsTheWholeTableWithTheSettingOff() {
        System.setProperty(SOURCE_PROPERTY, EXPANDER)

        assertFalse(expanderFlagOn())
        assertEquals(Feature.entries.associateWith(::expanderValueFor), Feature.entries.associateWith(::sourceFor))
    }

    fun testEitherSwitchOpensThePath() {
        val state = ElixirExperimentalSettings.instance.state

        state.enableExpander = false
        assertFalse(expanderPathOn())

        state.enableExpander = true
        assertTrue(expanderPathOn())

        state.enableExpander = false
        System.setProperty(SOURCE_PROPERTY, EXPANDER)
        assertTrue(expanderPathOn())

        state.enableExpander = true
        assertTrue(expanderPathOn())
    }

    fun testTheHelperRestoresTheSetting() {
        val state = ElixirExperimentalSettings.instance.state

        for (original in listOf(false, true)) {
            state.enableExpander = original
            val disposable = Disposer.newDisposable()

            enableExpander(disposable)
            assertTrue(state.enableExpander)

            Disposer.dispose(disposable)
            assertEquals(original, state.enableExpander)
        }
    }

    fun testTheSwitchHelperRestoresTheSwitch() {
        assertTheSwitchHelperRestores(null)
        underExpanderSwitch(true) { assertTheSwitchHelperRestores(EXPANDER) }
        assertNull(System.getProperty(SOURCE_PROPERTY))
    }

    private fun assertTheSwitchHelperRestores(original: String?) {
        assertEquals(original, System.getProperty(SOURCE_PROPERTY))

        for (on in listOf(false, true)) {
            val disposable = Disposer.newDisposable()

            expanderSwitch(on, disposable)
            assertEquals(if (on) EXPANDER else null, System.getProperty(SOURCE_PROPERTY))

            Disposer.dispose(disposable)
            assertEquals(original, System.getProperty(SOURCE_PROPERTY))

            assertThrows(Thrown::class.java) { underExpanderSwitch(on) { throw Thrown() } }
            assertEquals(original, System.getProperty(SOURCE_PROPERTY))
        }
    }

    private class Thrown : RuntimeException()

    private fun defaultWithRunExpander(value: String?): Boolean {
        val saved = SystemProperties.setProperty(RUN_EXPANDER_PROPERTY, value)
        return try {
            ElixirExperimentalSettings.State().enableExpander
        } finally {
            SystemProperties.setProperty(RUN_EXPANDER_PROPERTY, saved)
        }
    }
}
