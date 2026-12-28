package org.elixir_lang.settings

import com.intellij.openapi.options.Configurable
import com.intellij.openapi.options.ConfigurableEP
import com.intellij.ui.components.JBCheckBox
import com.intellij.util.ui.UIUtil
import org.elixir_lang.facet.configurable.Project
import org.elixir_lang.facet.configurable.RichPlatformTopLevelElixirConfigurableFactory
import org.elixir_lang.facet.configurable.SmallIdeTopLevelElixirConfigurableFactory
import org.elixir_lang.junit.LightTestCase

class ExperimentalSettingsPageTest : LightTestCase() {
    fun testTheExperimentalSettingsAreAChildPageOfElixirInEveryIde() {
        val page = Configurable.APPLICATION_CONFIGURABLE.extensionList.singleOrNull { it.id == SettingsPageId.EXPERIMENTAL.id }

        assertNotNull("registered in plugin.xml, which every IDE loads", page)
        assertEquals(SettingsPageId.ELIXIR.id, page!!.parentId)
        assertEquals(ElixirExperimentalSettingsConfigurable::class.java.name, page.instanceClass)
        assertEquals("Experimental Settings", ElixirExperimentalSettingsConfigurable().displayName)
    }

    fun testTheExperimentalSettingsAreMarkedBeta() {
        val page = Configurable.APPLICATION_CONFIGURABLE.extensionList.single { it.id == SettingsPageId.EXPERIMENTAL.id }
        // 2026.3 takes the badge from this attribute, which earlier platforms don't have; they ask the page.
        val beta = ConfigurableEP::class.java.fields.find { it.name == "beta" }

        if (beta != null) {
            assertTrue("plugin.xml doesn't declare the page beta", beta.getBoolean(page))
        } else {
            assertInstanceOf(page.createConfigurable(), Configurable.Beta::class.java)
        }
    }

    fun testTheRichIdeElixirPageLeavesItsContentToItsChildPages() {
        val configurable = RichPlatformTopLevelElixirConfigurableFactory().create(project)

        assertNull("Settings lists the child pages in place of a missing component", configurable.createComponent())
    }

    fun testTheSmallIdeElixirPageIsStillTheModuleSdkChooser() {
        val configurable = SmallIdeTopLevelElixirConfigurableFactory().create(project)

        assertInstanceOf(configurable, Project::class.java)
    }

    fun testThePageHasNoInjectionRow() {
        val page = ElixirExperimentalSettingsConfigurable()

        try {
            val component = page.createComponent()
            val boxes = UIUtil.findComponentsOfType(component, JBCheckBox::class.java).map { it.text }

            assertEmpty(boxes.filter { "HEEx" in it })
        } finally {
            page.disposeUIResources()
        }
    }
}
