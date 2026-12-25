package org.elixir_lang.injection

import com.intellij.codeInsight.lookup.LookupManager
import com.intellij.lang.html.HTMLLanguage
import com.intellij.lang.injection.InjectedLanguageManager
import com.intellij.openapi.command.WriteCommandAction
import com.intellij.psi.PsiDocumentManager
import org.elixir_lang.ElixirLanguage
import org.elixir_lang.code_insight.gtduNavigationInInjectionAtCaret
import org.elixir_lang.heex.HeexLanguage
import org.elixir_lang.heex.reference.HeexHostTestCase
import org.elixir_lang.model.psi.config.destinations
import java.util.concurrent.ConcurrentHashMap
import org.elixir_lang.eex.Language as EexLanguage

/**
 * What a template sigil offers after an edit in it.
 *
 * With identity hash codes only some launches put a tree into another language's file, so a row here can pass without
 * [fragmentLanguageHashCode]; [testTreesAndFilesComeInOneOrder] can't.
 */
class SigilTemplateEditTest : HeexHostTestCase() {
    fun testAnHtmlTagIsOffered() {
        val problems = listOf("H", "L", "E").mapNotNull { sigil ->
            open(sigil, "<p>x</p>\n    <caret>", "$sigil.ex")
            // The list for `<` leaves completion's copy of the file behind for the next one
            val offered = listOf("<", "di").map {
                type(it)
                myFixture.completeBasic()
                val strings = myFixture.lookupElementStrings.orEmpty()
                LookupManager.getInstance(project).hideActiveLookup()
                strings
            }

            if (offered.all { "div" in it }) null else "~$sigil: ${offered.map { it.take(3) }}"
        }

        assertEmpty(problems.joinToString("\n"), problems)
    }

    fun testAnHtmlTagIsKnown() {
        val problems = listOf(
            "H" to "<div class=\"a\"><.button>x</.button> {shown(@a)}</div><caret>",
            "L" to "<div class=\"a\"><%= shown(@a) %></div><caret>",
            "E" to "<div class=\"a\"><%= shown(@a) %></div><caret>",
        ).mapNotNull { (sigil, body) ->
            open(sigil, body)
            type("z")
            val descriptions = myFixture.doHighlighting().mapNotNull { it.description }.filter { "must be declared" in it }

            if (descriptions.isEmpty()) null else "~$sigil: $descriptions"
        }

        assertEmpty(problems.joinToString("\n"), problems)
    }

    fun testGoToDeclaration() {
        val body = "<div class=\"a\"><.button>x</.button> {shown(@a)}</div><caret>"
        val problems = listOf(
            "button>" to listOf("edited.ex:4"),
            "shown(@" to listOf("edited.ex:5"),
        ).mapNotNull { (at, expected) ->
            open("H", body)
            type("z")
            myFixture.editor.caretModel.moveToOffset(myFixture.editor.document.text.indexOf(at) + 1)
            val actual = runCatching { myFixture.destinations(myFixture.gtduNavigationInInjectionAtCaret()) }.getOrElse { listOf(it.toString()) }

            if (actual == expected) null else "$at: $actual"
        }

        assertEmpty(problems.joinToString("\n"), problems)
    }

    fun testATagIsClosed() {
        val problems = listOf("H", "L", "E").mapNotNull { sigil ->
            open(sigil, "<p>x</p>\n    <caret>")
            type("z<em>")
            val line = myFixture.editor.document.text.lines()[8].trim()

            if (line == "z<em></em>") null else "~$sigil: $line"
        }

        assertEmpty(problems.joinToString("\n"), problems)
    }

    /** Completion's copy of the file has a fragment that points at the first one, so a new line must not make a new one. */
    fun testATagIsOfferedOnALineAddedAgain() {
        open("H", "<p>a</p>\n    <p>b</p><caret>")
        val offered = (1..3).map {
            val document = myFixture.editor.document
            val start = myFixture.caretOffset
            val length = document.textLength
            type("\n<")
            val strings = runCatching { myFixture.completeBasic(); myFixture.lookupElementStrings.orEmpty() }
                .getOrElse { listOf(it.toString().lineSequence().first()) }
            LookupManager.getInstance(project).hideActiveLookup()
            WriteCommandAction.runWriteCommandAction(project) {
                document.deleteString(start, start + document.textLength - length)
            }
            PsiDocumentManager.getInstance(project).commitAllDocuments()
            myFixture.editor.caretModel.moveToOffset(start)
            myFixture.doHighlighting()

            if ("div" in strings) "div" else strings.take(3).toString()
        }

        assertEquals(listOf("div", "div", "div"), offered)
    }

    fun testTreesAndFilesComeInOneOrder() {
        class Coded(val name: String, val code: Int) {
            override fun equals(other: Any?) = this === other
            override fun hashCode() = code
            override fun toString() = name
        }

        val html = HTMLLanguage.INSTANCE.hashCode()
        val problems = listOf(HeexLanguage.INSTANCE, EexLanguage.INSTANCE).flatMap { template ->
            val places = listOf(ElixirLanguage, template).associate { it.id to (it.hashCode() xor html) }

            if (places.values.toSet().size < 2 || places.values.any { it !in 1..3 }) {
                listOf("${template.id}: places $places")
            } else {
                (0..15).mapNotNull { low ->
                    val languages = listOf(Coded("HTML", low)) + places.map { (name, place) -> Coded(name, low xor place) }
                    val trees = HashSet<Coded>(languages.size).apply { addAll(languages) }.toList()
                    // As `MultiplePsiFilesPerDocumentFileViewProvider` makes it
                    val files = ConcurrentHashMap<Coded, Unit>(1, 0.75f, 1).apply { languages.reversed().forEach { put(it, Unit) } }.keys.toList()

                    if (trees == files) null else "${template.id}, $low: trees $trees, files $files"
                }
            }
        }

        assertEmpty(problems.joinToString("\n"), problems)
    }

    /** The host's own editor, so each key goes to the fragment the way the IDE sends it there. */
    private fun open(sigil: String, body: String, name: String = "edited.ex") {
        val file = myFixture.configureByText(
            name,
            "defmodule Shop.PageLive do\n  use Phoenix.Component\n\n  def button(assigns), do: assigns\n  defp shown(x), do: x\n" +
                "  def render(assigns) do\n    ~$sigil\"\"\"\n    $body\n    \"\"\"\n  end\nend\n"
        )
        myFixture.openFileInEditor(InjectedLanguageManager.getInstance(project).getTopLevelFile(file).virtualFile)
        myFixture.doHighlighting()
    }

    private fun type(text: String) {
        for (character in text) {
            myFixture.type(character)
            PsiDocumentManager.getInstance(project).commitAllDocuments()
            myFixture.doHighlighting()
        }
    }
}
