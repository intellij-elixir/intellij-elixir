package org.elixir_lang.heex.xml

import com.intellij.platform.backend.documentation.DocumentationTarget
import com.intellij.platform.backend.documentation.DocumentationTargetProvider
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.xml.XmlTag
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.declaration.Feature
import org.elixir_lang.documentation.DocumentedAt
import org.elixir_lang.documentation.ElixirDeclarationDocumentationTargetProvider.Undocumented
import org.elixir_lang.documentation.ElixirDocumentationTarget
import org.elixir_lang.heex.isInHeex

/**
 * Quick Documentation at a component's tag, as at a call written there: on a part of the tag's alias, the module that
 * ends there, and on its name the function's. At a slot's tag, and at an attribute either declares, what its `slot` or
 * `attr` says. Where there is none for a tag it says so, as the platform would otherwise show the function's on every part
 * of a component's name, and an HTML tag's for a slot of that name; an attribute it leaves to HTML's page.
 */
internal class HeexDocumentationTargetProvider : DocumentationTargetProvider {
    @RequiresReadLock
    override fun documentationTargets(file: PsiFile, offset: Int): List<DocumentationTarget> {
        val leaf = (if (file.isInHeex()) DocumentedAt.leafAt(file, offset) else null) ?: return emptyList()
        val tag = HeexComponentResolver.tagNamedBy(leaf) ?: return listOfNotNull(partNamedBy(leaf)?.let { ElixirDocumentationTarget.of(it, leaf) })
        val documented = when (val name = ComponentTagName.parse(tag.name)) {
            is ComponentTagName.Component -> documentedAt(leaf, tag, name, offset)
            is ComponentTagName.Slot -> partNamedBy(leaf)
            null -> return emptyList()
        }

        return listOf(documented?.let { ElixirDocumentationTarget.of(it, leaf) } ?: Undocumented(leaf))
    }

    /** The `attr` or the `slot` whose name [leaf] writes. */
    private fun partNamedBy(leaf: PsiElement): PsiElement? = HeexComponentResolver.partNamedBy(leaf, Feature.DOCUMENTATION)?.call

    private fun documentedAt(leaf: PsiElement, tag: XmlTag, component: ComponentTagName.Component, offset: Int): PsiElement? {
        val alias = component.partAt(offset - leaf.textRange.startOffset).alias ?: return DocumentedAt.of(leaf)

        return DocumentedAt.moduleAmong(HeexComponentResolver.resolveModules(tag, alias))
    }
}
