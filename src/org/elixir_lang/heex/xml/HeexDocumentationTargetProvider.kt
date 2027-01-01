package org.elixir_lang.heex.xml

import com.intellij.platform.backend.documentation.DocumentationTarget
import com.intellij.platform.backend.documentation.DocumentationTargetProvider
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.xml.XmlTag
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.documentation.DocumentedAt
import org.elixir_lang.documentation.ElixirDeclarationDocumentationTargetProvider.Undocumented
import org.elixir_lang.documentation.ElixirDocumentationTarget
import org.elixir_lang.heex.isInHeex

/**
 * Quick Documentation at a component's tag, as at a call written there: on a part of the tag's alias, the module that
 * ends there, and on its name the function's. Where there is none it says so, as the platform would otherwise show the
 * function's on every part of the tag's name.
 */
internal class HeexDocumentationTargetProvider : DocumentationTargetProvider {
    @RequiresReadLock
    override fun documentationTargets(file: PsiFile, offset: Int): List<DocumentationTarget> {
        val leaf = (if (file.isInHeex()) DocumentedAt.leafAt(file, offset) else null) ?: return emptyList()
        val tag = HeexComponentResolver.useAt(leaf)?.tag ?: return emptyList()

        return listOf(documentedAt(leaf, tag, offset)?.let { ElixirDocumentationTarget.of(it, leaf) } ?: Undocumented(leaf))
    }

    private fun documentedAt(leaf: PsiElement, tag: XmlTag, offset: Int): PsiElement? {
        val component = ComponentTagName.parse(tag.name) as? ComponentTagName.Component ?: return null
        val alias = component.partAt(offset - leaf.textRange.startOffset).alias ?: return DocumentedAt.of(leaf)

        return DocumentedAt.moduleAmong(HeexComponentResolver.resolveModules(tag, alias))
    }
}
