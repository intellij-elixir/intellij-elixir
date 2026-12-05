package org.elixir_lang.settings

import com.intellij.openapi.options.Configurable
import com.intellij.util.ui.UIUtil
import org.elixir_lang.facet.configurable.Project
import org.elixir_lang.facet.configurable.RichPlatformTopLevelElixirConfigurableFactory
import org.elixir_lang.facet.configurable.SmallIdeTopLevelElixirConfigurableFactory
import org.elixir_lang.help.HelpTopic
import org.elixir_lang.help.README_URL
import org.elixir_lang.junit.LightTestCase
import javax.swing.JEditorPane
import javax.swing.text.html.HTML
import javax.swing.text.html.HTMLDocument

class ExperimentalSettingsPageTest : LightTestCase() {
    fun testTheExperimentalSettingsAreAChildPageOfElixirInEveryIde() {
        val page = Configurable.APPLICATION_CONFIGURABLE.extensionList.singleOrNull { it.id == SettingsPageId.EXPERIMENTAL.id }

        assertNotNull("registered in plugin.xml, which every IDE loads", page)
        assertEquals(SettingsPageId.ELIXIR.id, page!!.parentId)
        assertEquals(ElixirExperimentalSettingsConfigurable::class.java.name, page.instanceClass)
        assertEquals("Experimental Settings", ElixirExperimentalSettingsConfigurable().displayName)
    }

    fun testTheRichIdeElixirPageLeavesItsContentToItsChildPages() {
        val configurable = RichPlatformTopLevelElixirConfigurableFactory().create(project)

        assertNull("Settings lists the child pages in place of a missing component", configurable.createComponent())
    }

    fun testTheSmallIdeElixirPageIsStillTheModuleSdkChooser() {
        val configurable = SmallIdeTopLevelElixirConfigurableFactory().create(project)

        assertInstanceOf(configurable, Project::class.java)
    }

    fun testTheHeexCommentLinksTheReadmeAtThisVersion() {
        val page = ElixirExperimentalSettingsConfigurable()

        try {
            val links = UIUtil.findComponentsOfType(page.createComponent(), JEditorPane::class.java).flatMap(::linkTargets)

            assertEquals(listOf(HelpTopic.SIGIL_H.url, HelpTopic.HEEX_INJECTION.url), links)
            assertEquals(
                "$README_URL#h-sigil-heex-language-injection-support",
                HelpTopic.HEEX_INJECTION.url,
            )
        } finally {
            page.disposeUIResources()
        }
    }

    /** Read from the document, because the pane's text is the document written out again. */
    private fun linkTargets(pane: JEditorPane): List<String> {
        val anchors = (pane.document as? HTMLDocument)?.getIterator(HTML.Tag.A) ?: return emptyList()

        return buildList {
            while (anchors.isValid) {
                add(anchors.attributes.getAttribute(HTML.Attribute.HREF) as String)
                anchors.next()
            }
        }.distinct()
    }
}
