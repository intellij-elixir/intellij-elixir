package org.elixir_lang.help

import com.intellij.help.impl.HelpManagerImpl
import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.psi.PsiFileFactory
import com.intellij.psi.util.PsiTreeUtil
import org.elixir_lang.junit.LightTestCase
import org.intellij.plugins.markdown.lang.MarkdownLanguage
import org.intellij.plugins.markdown.lang.psi.impl.MarkdownHeader
import java.nio.file.Files
import java.nio.file.Path

internal const val README_URL = "https://github.com/intellij-elixir/intellij-elixir/blob/main/README.md"

class HelpTopicTest : LightTestCase() {
    fun testEveryTopicOpensItsUrlThroughHelpManager() {
        val ids = HelpTopic.entries.map { it.id }
        assertEquals("every topic has an id of its own", ids.distinct(), ids)

        assertEquals(
            HelpTopic.entries.associate { it.id to it.url },
            HelpTopic.entries.associate { it.id to HelpManagerImpl.getHelpUrl(it.id) },
        )
    }

    fun testTheReadmeRefIsTheVersionTagOnlyForATaggedBuild() {
        val versions = listOf("25.0.0", "25.0.0-pre-6", "25.0.0-dev+abc1234", "25.0.0-pre+abc1234", null)

        assertEquals(
            listOf("v25.0.0", "v25.0.0-pre-6", "main", "main", "main"),
            versions.map(HelpTopic::readmeRef),
        )
    }

    fun testASlugIsSpelledAsGitHubSpellsIt() {
        assertEquals(
            listOf("h-sigil-heex-language-injection-support", "configure-from-a-tool-manager-mise"),
            anchors("# ~H Sigil HEEx Language Injection Support\n\n## Configure from a tool manager (mise)\n"),
        )
    }

    fun testEveryReadmeAnchorIsAReadmeHeading() {
        val headings = anchors(Files.readString(Path.of("README.md"))).toSet()
        val anchors = HelpTopic.entries
            .filter { it.url.startsWith("$README_URL#") }
            .associate { it.name to it.url.substringAfter('#') }

        assertFalse("the table has README sections", anchors.isEmpty())
        assertEquals(emptyMap<String, String>(), anchors.filterValues { it !in headings })
    }

    fun testTheHelpMenuOpensTheReadme() {
        val browser = RecordingBrowserLauncher.install(testRootDisposable)

        myFixture.testAction(ActionManager.getInstance().getAction("Elixir.Help"))

        assertEquals(listOf(README_URL), browser.urls)
    }

    /** The anchor GitHub gives each heading of the Markdown [text]. */
    private fun anchors(text: String): List<String> {
        val file = PsiFileFactory.getInstance(project).createFileFromText("README.md", MarkdownLanguage.INSTANCE, text)

        return PsiTreeUtil.findChildrenOfType(file, MarkdownHeader::class.java).mapNotNull { it.anchorText }
    }
}
