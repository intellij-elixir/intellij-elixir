package org.elixir_lang.templates

import com.intellij.codeInsight.lookup.Lookup
import com.intellij.codeInsight.lookup.LookupManager
import com.intellij.codeInsight.template.TemplateActionContext
import com.intellij.codeInsight.template.TemplateManager
import com.intellij.codeInsight.template.impl.LiveTemplateCompletionContributor
import com.intellij.codeInsight.template.impl.LiveTemplateLookupElement
import com.intellij.codeInsight.template.impl.TemplateContextTypes
import com.intellij.codeInsight.template.impl.TemplateImpl
import com.intellij.codeInsight.template.impl.TemplateManagerImpl
import com.intellij.codeInsight.template.impl.TemplateSettings
import com.intellij.openapi.actionSystem.IdeActions
import com.intellij.testFramework.fixtures.CodeInsightTestUtil
import org.elixir_lang.PlatformTestCase
import org.elixir_lang.code_insight.completion.chooseItem
import org.elixir_lang.code_insight.completion.shownLookup

/** The live templates after an `@`, where one that writes an `@` of its own, or a `def`, leaves code that doesn't parse. */
class ModuleAttributeTemplatesTest : PlatformTestCase() {
    override fun setUp() {
        super.setUp()
        LiveTemplateCompletionContributor.setShowTemplatesInTests(true, testRootDisposable)
        TemplateManagerImpl.setTemplateTesting(testRootDisposable)
    }

    fun testEveryBundledTemplateButDocIsOffAfterAnAt() {
        val after = TemplateContextTypes.getByClass(ModuleAttributeContextType::class.java)
        val bundled = TemplateSettings.getInstance().templates.filter { it.groupName == "Elixir" }

        assertTrue("$bundled", bundled.size >= 25)
        assertEquals(listOf("@doc"), bundled.filter { it.templateContext.isEnabled(after) }.map { it.key })
    }

    fun testAfterAnAtOnlyDocIsOffered() {
        for (typed in listOf("@", "@d", "@do", "@doc")) assertEquals(typed, listOf("@doc"), offeredAt(typed))
    }

    fun testAfterAnAtInACommentOrAStringOnlyDocIsOffered() {
        for (typed in listOf("# see @do", "\"see @do")) assertEquals(typed, listOf("@doc"), offeredAt(typed))
    }

    fun testAfterAnAtInAnotherLanguagesFileNoneIsOffered() {
        myFixture.configureByText("notes.txt", "see @do<caret>")
        val applicable = TemplateManagerImpl.listApplicableTemplates(TemplateActionContext.expanding(myFixture.file, myFixture.editor))

        assertEquals(emptyList<String>(), applicable.filter { it.groupName == "Elixir" }.map { it.key })
    }

    fun testWithNoAtTheTemplatesAreOffered() {
        assertContainsElements(offeredAt("do"), "do", "doc")
        assertContainsElements(offeredAt("de"), "def", "defm")
    }

    fun testATemplateOfTheUsersOwnIsOfferedAfterAnAt() {
        val own = TemplateManager.getInstance(project).createTemplate("owner", "user", "owner \"me\"") as TemplateImpl
        own.templateContext.setEnabled(TemplateContextTypes.getByClass(ElixirContextType::class.java), true)
        CodeInsightTestUtil.addTemplate(own, testRootDisposable)

        assertEquals(listOf("owner"), offeredAt("@ow"))
    }

    fun testDocTakenFromTheListWritesOneAt() {
        configure("@do")
        myFixture.chooseItem(null, "@doc")

        assertWritten("@doc \"\"\"\n  \n  \"\"\"\n  \n")
    }

    fun testDocTakenByTypingTabWritesOneAt() {
        configure("@do")
        myFixture.chooseItem(null, "@doc", Lookup.REPLACE_SELECT_CHAR)

        assertWritten("@doc \"\"\"\n  \n  \"\"\"\n  \n")
    }

    fun testTabExpandsATemplate() {
        for ((typed, written) in listOf(
            "@doc" to "@doc \"\"\"\n  \n  \"\"\"\n  \n",
            "doc" to "@doc \"\"\"\n  \n  \"\"\"\n  \n",
            "mdoc" to "@moduledoc \"\"\"\n  \n  \"\"\"\n  \n",
        )) {
            configure(typed)
            myFixture.performEditorAction(IdeActions.ACTION_EXPAND_LIVE_TEMPLATE_BY_TAB)

            assertWritten(written)
        }
    }

    fun testTabAfterAnAtExpandsNoTemplateOfTheNameAlone() {
        configure("@do")
        myFixture.performEditorAction(IdeActions.ACTION_EXPAND_LIVE_TEMPLATE_BY_TAB)

        assertFalse(myFixture.editor.document.text, "do\n" in myFixture.editor.document.text.substringAfter("  @do"))
    }

    /** The templates completion offers at the end of [typed] in a module's body. */
    private fun offeredAt(typed: String): List<String> {
        configure(typed)

        return myFixture.shownLookup().items.filterIsInstance<LiveTemplateLookupElement>().map { it.lookupString }.sorted()
    }

    private fun configure(typed: String) {
        LookupManager.getInstance(project).hideActiveLookup()
        myFixture.configureByText("page.ex", "defmodule Page do\n  $typed<caret>\nend\n")
    }

    private fun assertWritten(written: String) =
        assertEquals("defmodule Page do\n  $written", myFixture.editor.document.text.substringBeforeLast("end"))
}
