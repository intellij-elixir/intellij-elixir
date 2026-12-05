package org.elixir_lang.help

import com.intellij.application.options.CodeStyle
import com.intellij.openapi.help.HelpManager
import com.intellij.openapi.options.Configurable
import com.intellij.psi.codeStyle.CodeStyleSettingsManager
import org.elixir_lang.Plugin
import org.elixir_lang.facet.configurable.SmallIdeTopLevelElixirConfigurableFactory
import org.elixir_lang.formatter.settings.LanguageCodeStyleSettingsProvider
import org.elixir_lang.junit.LightTestCase
import org.elixir_lang.sdk.SdkFixtures

class SettingsHelpTopicTest : LightTestCase() {
    private lateinit var browser: RecordingBrowserLauncher

    override fun setUp() {
        super.setUp()
        // The SDK pages exist only in a small IDE.
        SdkFixtures.asSmallIde(testRootDisposable)
        browser = RecordingBrowserLauncher.install(testRootDisposable)
    }

    fun testEveryElixirSettingsPageOpensItsReadmeSection() {
        val pages = (Configurable.APPLICATION_CONFIGURABLE.extensionList +
            Configurable.PROJECT_CONFIGURABLE.getExtensions(project))
            .filter { it.pluginDescriptor.pluginId == Plugin.ID }
            .associate { it.id to it.createConfigurable() }

        assertEmpty("pages that were not created", pages.filterValues { it == null }.keys)
        assertEquals(
            mapOf(
                "language.elixir" to README_URL,
                "language.elixir.sdks.elixir" to "$README_URL#elixir-sdks",
                "language.elixir.sdks.erlang" to "$README_URL#internal-erlang-sdk",
                "language.elixir.experimental" to "$README_URL#experimental-features",
                "language.elixir.tool_managers" to "$README_URL#configure-from-a-tool-manager-mise",
                "language.elixir.credo" to "$README_URL#credo",
                "language.elixir.dialyzer" to "$README_URL#dialyzer",
                "Elixir Compiler" to "$README_URL#buildingcompiling",
            ),
            pages.mapValues { (_, page) -> helpOpenedBy(page as Configurable) },
        )
    }

    fun testTheSmallIdeElixirPageOpensTheSmallIdesSection() {
        val page = SmallIdeTopLevelElixirConfigurableFactory().create(project)

        assertEquals("$README_URL#small-ides", helpOpenedBy(page))
    }

    fun testTheElixirCodeStylePageOpensFormatting() {
        val settings = CodeStyle.getSettings(project)
        val copy = CodeStyleSettingsManager.getInstance(project).cloneSettings(settings)
        val page = LanguageCodeStyleSettingsProvider().createConfigurable(settings, copy)

        assertEquals("$README_URL#formatting", helpOpenedBy(page))
    }

    /** The URL the page's ? button opens. */
    private fun helpOpenedBy(page: Configurable): String {
        browser.urls.clear()
        HelpManager.getInstance().invokeHelp(page.helpTopic)

        return browser.urls.single()
    }
}
