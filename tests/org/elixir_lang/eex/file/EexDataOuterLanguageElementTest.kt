package org.elixir_lang.eex.file

import com.intellij.lang.html.HTMLLanguage
import com.intellij.psi.PsiErrorElement
import com.intellij.psi.templateLanguages.OuterLanguageElement
import com.intellij.psi.templateLanguages.TemplateLanguageFileViewProvider
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.psi.util.PsiUtilBase
import com.intellij.psi.xml.XmlTag
import org.elixir_lang.ElixirLanguage
import org.elixir_lang.PlatformTestCase
import org.elixir_lang.psi.EexDataAstFactory
import org.elixir_lang.psi.ElixirTypes

/**
 * https://github.com/intellij-elixir/intellij-elixir/issues/1833
 *
 * [EexDataAstFactory] is registered for the Elixir language and keys on [ElixirTypes.EEX_DATA],
 * which the EEx lexer emits as well as the HEEx one, so a `.html.eex` file's Elixir root gets the
 * same outer leaves a `.heex` file's does. Without them the Elixir and HTML roots both answer at a
 * markup offset and `MultiplePsiFilesPerDocumentFileViewProvider.findElementAt` returns whichever
 * the view provider's unordered language set yields last, which is fixed within a JVM run and
 * varies between them.
 *
 * [testEexDataLeavesAreOuterLanguageElementsInAnHtmlEexFile] is the load-bearing assertion, because
 * it is the deterministic one: unregistering the factory fails it outright, while the caret below
 * still resolves to HTML in whichever runs the unordered set happens to favour.
 */
class EexDataOuterLanguageElementTest : PlatformTestCase() {
    fun testEexDataLeavesAreOuterLanguageElementsInAnHtmlEexFile() {
        configureHtmlEex()

        val elixirRoot = checkNotNull(myFixture.file.viewProvider.getPsi(ElixirLanguage)) {
            "Expected an Elixir root in ${myFixture.file.name}"
        }
        val eexDataLeaves = PsiTreeUtil.collectElements(elixirRoot) { it.node?.elementType == ElixirTypes.EEX_DATA }

        assertTrue("Expected at least one EEx Data leaf in: ${elixirRoot.text}", eexDataLeaves.isNotEmpty())
        for (leaf in eexDataLeaves) {
            assertTrue(
                "Expected EEx Data leaf '${leaf.text}' to be an OuterLanguageElement, was ${leaf::class.java.name}",
                leaf is OuterLanguageElement
            )
        }
    }

    fun testCaretInMarkupResolvesToTheHtmlRootOfAnHtmlEexFile() {
        configureHtmlEex()

        // Without this the HTML root could be winning uncontested, and the assertion below would
        // pass for the wrong reason: the point is that two roots answer at this offset.
        val elixirRoot = checkNotNull(myFixture.file.viewProvider.getPsi(ElixirLanguage))
        assertNotNull(
            "Expected the Elixir root to have a leaf at the caret, or the roots are not in contention",
            elixirRoot.findElementAt(myFixture.caretOffset)
        )

        val resolvedFile = PsiUtilBase.getPsiFileInEditor(myFixture.editor, project)
        assertNotNull("Expected a PSI file at the caret", resolvedFile)
        assertTrue(
            "Expected the caret to resolve to the HTML root, got language: ${resolvedFile!!.language}",
            resolvedFile.viewProvider.getPsi(HTMLLanguage.INSTANCE) === resolvedFile
        )
    }

    fun testAnAttributeAfterAnOutputTagIsItsOwnAttribute() {
        assertEquals(listOf("id", "class"), attributeNames("<div id=<%= @id %> class=\"a b\">\n</div>\n"))
    }

    fun testATagThatWritesNothingAddsNoAttribute() {
        for (tag in listOf("<% @id %>", "<%# <%= @id %>", "<% x = \"<%=\" %>")) {
            assertEquals(tag, emptyList<String>(), attributeNames("<div $tag>\n</div>\n"))
        }
    }

    fun testTagsThatTouchWriteOneValue() {
        assertEquals(1, attributeNames("<div <% x = 1 %><%= @id %>>\n</div>\n").size)
    }

    fun testNothingStandsForAValueInOtherData() {
        myFixture.configureByText("page.json.eex", "{\"a\": \"x\"<%= if @b do %>,\n \"b\": \"y\"<% end %>}\n")

        val language = (myFixture.file.viewProvider as TemplateLanguageFileViewProvider).templateDataLanguage
        assertEquals("JSON", language.id)
        val json = checkNotNull(myFixture.file.viewProvider.getPsi(language))
        val errors = PsiTreeUtil.findChildrenOfType(json, PsiErrorElement::class.java)

        assertEquals(emptyList<String>(), errors.map { it.errorDescription })
    }

    /** The attributes of the first tag in the HTML tree of [text]. */
    private fun attributeNames(text: String): List<String> {
        myFixture.configureByText("page.html.eex", text)

        val html = checkNotNull(myFixture.file.viewProvider.getPsi(HTMLLanguage.INSTANCE))
        val tag = checkNotNull(PsiTreeUtil.findChildOfType(html, XmlTag::class.java)) { html.text }

        return tag.attributes.map { it.name }
    }

    private fun configureHtmlEex() {
        myFixture.configureByText("page.html.eex", "<div>\n  gree<caret>ting\n</div>\n<%= @greeting %>\n")
    }
}
