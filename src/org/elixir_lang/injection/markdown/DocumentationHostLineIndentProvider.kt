package org.elixir_lang.injection.markdown

import com.intellij.lang.Language
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.project.Project
import com.intellij.psi.impl.source.codeStyle.lineIndent.FormatterBasedLineIndentProvider
import org.elixir_lang.ElixirLanguage

/**
 * Elixir's line indent, which goes through [platformIndent] on a line a documentation heredoc's closing indent binds.
 * The host editor's Enter asks Elixir's provider, not the injected Markdown's.
 */
internal class DocumentationHostLineIndentProvider : FormatterBasedLineIndentProvider() {
    override fun getLineIndent(project: Project, editor: Editor, language: Language?, offset: Int): String? =
        super.getLineIndent(project, editor, language, offset)
            ?.let { platformIndent(it, editor.document, offset) { closingIndentHeredocAt(project, editor, offset) } }

    override fun isSuitableFor(language: Language?): Boolean = language === ElixirLanguage
}
