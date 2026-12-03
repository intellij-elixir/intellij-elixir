package org.elixir_lang.status_bar_widget

import com.intellij.openapi.wm.StatusBar
import org.elixir_lang.PlatformTestCase
import org.elixir_lang.facet.FacetModelFixtures
import org.elixir_lang.settings.ElixirExperimentalSettings
import org.elixir_lang.settings.Through
import org.elixir_lang.settings.ToggledSetting
import org.mockito.Mockito.mock

class StatusBarWidgetSettingTest : PlatformTestCase() {
    private lateinit var statusBarWidget: ToggledSetting

    override fun setUp() {
        super.setUp()
        statusBarWidget = ToggledSetting(ElixirExperimentalSettings.State::enableStatusBarWidget)
        ElixirExperimentalSettings.instance.state.enableStatusBarWidget = false
        FacetModelFixtures.facet(module)
    }

    override fun tearDown() {
        try {
            statusBarWidget.restore()
        } finally {
            super.tearDown()
        }
    }

    fun testTheFactoryFollowsTheSettingBothWays() {
        val factory = ElixirSdkStatusWidgetFactory()
        val statusBar = mock(StatusBar::class.java)

        for (through in Through.entries) {
            for (on in listOf(true, false)) {
                statusBarWidget.toggle(on, through)

                assertEquals("available, $on through $through", on, factory.isAvailable(project))
                assertEquals("can be enabled, $on through $through", on, factory.canBeEnabledOn(statusBar))
            }
        }
    }
}
