package org.elixir_lang.injection.markdown

import com.intellij.lang.Language
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.FileViewProvider
import com.intellij.psi.FileViewProviderFactory
import com.intellij.psi.PsiManager
import com.intellij.psi.SingleRootFileViewProvider
import com.intellij.psi.tree.IFileElementType
import org.intellij.plugins.markdown.lang.MarkdownCompatibilityChecker
import org.intellij.plugins.markdown.lang.MarkdownLanguage
import org.intellij.plugins.markdown.lang.parser.MarkdownParserDefinition

/**
 * The Markdown of a documentation value.
 *
 * Markdown's own injected view provider has an HTML root beside the Markdown one, and that root is parsed from the other
 * root's text, the host's, which is not the text the escaper decodes: `InjectionRegistrarImpl.reparse` then fails after
 * an edit. This dialect's file has the one root.
 */
object ElixirDocumentationMarkdownLanguage : Language(MarkdownLanguage.INSTANCE, "ElixirDocumentationMarkdown") {
    private fun readResolve(): Any = ElixirDocumentationMarkdownLanguage
}

/** From 2026.3, Markdown's editing handlers act only on a language one of these accepts. */
internal class ElixirDocumentationMarkdownCompatibilityChecker : MarkdownCompatibilityChecker {
    override fun isSupportedLanguage(language: Language): Boolean = language === ElixirDocumentationMarkdownLanguage
}

internal class ElixirDocumentationMarkdownParserDefinition : MarkdownParserDefinition() {
    // A `PsiFileBase` asserts that its element type's language is the file's
    override fun getFileNodeType(): IFileElementType = FILE
}

private val FILE = IFileElementType("ELIXIR_DOCUMENTATION_MARKDOWN_FILE", ElixirDocumentationMarkdownLanguage)

internal class ElixirDocumentationMarkdownFileViewProviderFactory : FileViewProviderFactory {
    override fun createFileViewProvider(
        file: VirtualFile,
        language: Language?,
        manager: PsiManager,
        eventSystemEnabled: Boolean
    ): FileViewProvider =
        // The constructor is protected
        object : SingleRootFileViewProvider(manager, file, eventSystemEnabled, language ?: ElixirDocumentationMarkdownLanguage) {}
}
