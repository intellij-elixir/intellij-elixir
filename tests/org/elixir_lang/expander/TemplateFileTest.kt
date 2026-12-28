package org.elixir_lang.expander

import com.intellij.openapi.command.WriteCommandAction
import com.intellij.openapi.editor.Document
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.psi.PsiDocumentManager
import com.intellij.psi.PsiFile
import com.intellij.util.concurrency.AppExecutorUtil
import com.intellij.util.indexing.FileBasedIndex
import com.intellij.util.indexing.ID
import org.elixir_lang.code_insight.renameTargetAtCaret
import org.elixir_lang.expander.ExpanderSourceRows.read
import org.elixir_lang.model.psi.config.ConfigIndexing
import org.elixir_lang.model.psi.words.TemplateSpellings
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Elixir in a template file answers from the run of the module that compiles it, where that module's code reads the file,
 * with "Run the expander" on. The owners are files of the Phoenix project [PhoenixRouterFixture.demo]; on a leg other than
 * its lock's these tests assert nothing.
 */
class TemplateFileTest : DemoTemplateTestCase() {
    /** How [module], in [owner], compiles [template]. */
    private enum class Form(
        val module: String,
        val template: String,
        private val compiling: String,
        private val digest: String = "",
    ) {
        EMBEDDED("Page", "lib/page/page.html.heex", "embed_templates \"page/*\""),

        /** With a statement above the module's `require`s that reads the file too. */
        EMBEDDED_BELOW_A_DIGEST(
            "Digest",
            "lib/digest/page.html.heex",
            "embed_templates \"digest/*\"",
            "@digest File.read!(Path.expand(\"digest/page.html.heex\", __DIR__))",
        ),
        FUNCTION_FROM_FILE(
            "Read",
            "lib/read.eex",
            "require EEx\n  EEx.function_from_file(:def, :page, Path.expand(\"read.eex\", __DIR__))",
        ),
        ;

        val owner: String = "lib/${module.lowercase()}.ex"

        fun ownerText(names: String, requires: String, after: String): String =
            "defmodule $module do\n  use DemoWeb, :html\n  $names\n  $digest\n  $requires\n  $compiling\n  $after\nend\n"
    }

    /** Each template's unsaved text, which names a module, is indexed while the expander reads the index. */
    fun testARenameThatEditsTwoTemplatesEnds() {
        demo() ?: return
        demoFile("lib/page/other.html.heex", "<p>{String.trim(fmt(2))}</p>")
        page("<p>{String.trim(fmt(1))}</p>", after = "def fmt(item), do: item")
        caretIn(Form.EMBEDDED.owner, "def f<caret>mt(")
        assertEnds {
            listOf(Form.EMBEDDED.owner, Form.EMBEDDED.template, "lib/page/other.html.heex")
                .forEach { insertALineAbove(psi(it)) }
            myFixture.renameTargetAtCaret("shown")
        }

        assertEquals(
            listOf("<p>{String.trim(shown(1))}</p>", "<p>{String.trim(shown(2))}</p>"),
            listOf(Form.EMBEDDED.template, "lib/page/other.html.heex").map { psi(it).text.trim() },
        )
    }

    fun testIndexingATemplateRunsNothing() = assertIndexingRunsNothing(ConfigIndexing.NAME, "<%= String.trim(\"a\") %>")

    fun testIndexingATemplateThatHoldsATemplateSigilRunsNothing() =
        assertIndexingRunsNothing(TemplateSpellings.NAME, "<%= ~H\"<p>{String.trim(@a)}</p>\" %>")

    /** [index] reads [text], an edited template whose owner, edited too, isn't held. */
    private fun assertIndexingRunsNothing(index: ID<*, *>, text: String) {
        demo() ?: return
        val template = demoFile("lib/bare.eex", text)
        val owner = demoFile(
            "lib/bare.ex",
            "defmodule Bare do\n  require EEx\n  EEx.function_from_file(:def, :page, Path.expand(\"bare.eex\", __DIR__))\nend\n",
        )
        held(owner)
        insertALineAbove(owner)
        insertALineAbove(template, committed = false)

        val runs = ProjectModules.getInstance(project).runs { FileBasedIndex.getInstance().getAllKeys(index, project) }.second

        assertEquals(emptyList<String>(), runs)
    }

    /** [block] ends by itself. Past the limit the expander's threads are interrupted, as only that ends a hang in the index. */
    private fun assertEnds(block: () -> Unit) {
        val stuck = AtomicBoolean()
        val limit = AppExecutorUtil.getAppScheduledExecutorService().scheduleWithFixedDelay({
            stuck.set(true)
            Thread.getAllStackTraces().keys.filter { it.name.startsWith(ExpanderThreads.THREAD_NAME) }.forEach(Thread::interrupt)
        }, 30, 1, TimeUnit.SECONDS)
        try {
            block()
        } finally {
            limit.cancel(false)
            assertFalse("still waiting after 30 s", stuck.get())
        }
    }

    /** [template] in the template [form]'s module compiles below [names] and [requires] and above [after], the module held. */
    private fun page(
        template: String,
        names: String = "",
        form: Form = Form.EMBEDDED,
        requires: String = "",
        after: String = "",
    ) {
        demoFile(form.template, template)
        held(demoFile(form.owner, form.ownerText(names, requires, after)))
    }

    /** An edit of [file] left unsaved. */
    private fun insertALineAbove(file: PsiFile, committed: Boolean = true) {
        val document: Document = FileDocumentManager.getInstance().getDocument(file.virtualFile)!!
        WriteCommandAction.runWriteCommandAction(project) {
            document.insertString(0, "\n")
            if (committed) PsiDocumentManager.getInstance(project).commitDocument(document)
        }
    }
}
