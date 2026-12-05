package org.elixir_lang.injection.markdown

import com.intellij.lang.ASTNode
import com.intellij.lang.folding.CustomFoldingBuilder
import com.intellij.lang.folding.FoldingBuilderEx
import com.intellij.lang.folding.FoldingDescriptor
import com.intellij.lang.folding.LanguageFolding
import com.intellij.lang.injection.InjectedLanguageManager
import com.intellij.openapi.editor.Document
import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.util.TextRange
import com.intellij.openapi.util.text.StringUtil
import com.intellij.psi.PsiElement
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.psi.util.childrenOfType
import org.elixir_lang.psi.HeredocLineable
import org.elixir_lang.psi.HeredocLiteral
import org.elixir_lang.psi.decodedTextStart
import org.intellij.plugins.markdown.lang.MarkdownLanguage
import org.intellij.plugins.markdown.lang.psi.impl.MarkdownHeader

/**
 * Markdown's folding, with the sections that a later header ends built here in place of Markdown's. Before 2026.3 its
 * builder looks for a section inside the header's container, and the only file it knows as one is Markdown's own; from
 * 2026.3 it skips back only over leaves that are exactly `\n`, and here the leaf before a header also holds that line's
 * indent.
 */
internal class ElixirDocumentationMarkdownFoldingBuilder : FoldingBuilderEx(), DumbAware {
    // Not `forLanguage`, whose composite holds every language's builders too and answers with none of their placeholders
    private val markdown: CustomFoldingBuilder?
        get() = LanguageFolding.INSTANCE.allForLanguage(MarkdownLanguage.INSTANCE)
            .firstNotNullOfOrNull { it as? CustomFoldingBuilder }

    override fun buildFoldRegions(root: PsiElement, document: Document, quick: Boolean): Array<FoldingDescriptor> {
        val markdowns = LanguageFolding.buildFoldingDescriptors(
            LanguageFolding.INSTANCE.forLanguage(MarkdownLanguage.INSTANCE), root, document, quick
        )
        val sections = sections(root, document)
        val descriptors = markdowns.filterNot { it.element.psi in sections } + sections.values.filterNotNull()
        val manager = InjectedLanguageManager.getInstance(root.project)
        val host = manager.getInjectionHost(root) as? HeredocLiteral ?: return descriptors.toTypedArray()

        val linesByStart = host.heredocLineList.associateBy { it.textRange.startOffset }
        val indentation = host.heredocPrefix.textLength

        return descriptors.map {
            pastIndent(it, linesByStart[manager.injectedToHost(root, it.range.startOffset)], indentation)
        }.toTypedArray()
    }

    /**
     * [descriptor], moved past the heredoc's indent where it starts with it, on [line], in a heredoc closed at
     * [indentation]: the element that starts a run of Markdown holds that line's indent, which Markdown takes for the
     * element's own text.
     */
    private fun pastIndent(descriptor: FoldingDescriptor, line: HeredocLineable?, indentation: Int): FoldingDescriptor {
        if (line == null) return descriptor

        val indent = line.decodedTextStart(indentation)

        if (indent == 0) return descriptor

        // The element's own text, which a name such as `unordered list` may come before
        val elementStart = StringUtil.first(descriptor.element.chars, indent + 1, false).toString()

        return FoldingDescriptor(
            descriptor.element,
            TextRange(descriptor.range.startOffset + indent, descriptor.range.endOffset),
            descriptor.group,
            descriptor.placeholderText?.replaceFirst(elementStart, elementStart.drop(indent)),
            descriptor.isCollapsedByDefault,
            descriptor.dependencies
        )
    }

    // Every descriptor carries its own
    override fun getPlaceholderText(node: ASTNode): String? = null

    override fun isCollapsedByDefault(node: ASTNode): Boolean = markdown?.isCollapsedByDefault(node) == true

    /**
     * The section of each of [root]'s own headers that a later header of the same or a higher level ends, or null where
     * it fits on one line. Markdown's builder gives the others, which end with the file.
     */
    private fun sections(root: PsiElement, document: Document): Map<MarkdownHeader, FoldingDescriptor?> {
        val headers = root.childrenOfType<MarkdownHeader>()
        val builder = markdown

        return headers.mapIndexedNotNull { index, header ->
            val next = headers.subList(index + 1, headers.size).firstOrNull { it.level <= header.level }
                ?: return@mapIndexedNotNull null
            val last = PsiTreeUtil.skipWhitespacesBackward(next)!!
            val range = TextRange(header.textRange.startOffset, last.textRange.endOffset)

            header to if (document.getLineNumber(range.startOffset) == document.getLineNumber(range.endOffset - 1)) {
                null
            } else {
                FoldingDescriptor(header.node, range, null, builder?.getPlaceholderText(header.node, range) ?: "...")
            }
        }.toMap()
    }
}
