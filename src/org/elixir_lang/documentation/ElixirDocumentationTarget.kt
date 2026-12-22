package org.elixir_lang.documentation

import com.intellij.codeInsight.navigation.fileLocation
import com.intellij.codeInsight.navigation.fileStatusAttributes
import com.intellij.model.Pointer
import com.intellij.navigation.NavigationItem
import com.intellij.openapi.util.Iconable
import com.intellij.openapi.util.NlsSafe
import com.intellij.openapi.util.text.StringUtil
import com.intellij.openapi.vfs.newvfs.VfsPresentationUtil
import com.intellij.platform.backend.documentation.DocumentationResult
import com.intellij.platform.backend.documentation.DocumentationTarget
import com.intellij.platform.backend.presentation.TargetPresentation
import com.intellij.pom.Navigatable
import com.intellij.psi.ElementDescriptionUtil
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiFileSystemItem
import com.intellij.psi.PsiNamedElement
import com.intellij.psi.createSmartPointer
import com.intellij.usageView.UsageViewShortNameLocation
import com.intellij.usageView.UsageViewTypeLocation
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.ElixirLanguage

/**
 * What Quick Documentation, Ctrl+hover and a followed link show for [targetElement], used at [sourceElement] or opened by
 * [followed]; the documentation opens at [anchor] when it has one.
 */
@Suppress("UnstableApiUsage")
internal class ElixirDocumentationTarget private constructor(
    val targetElement: PsiElement,
    private val sourceElement: PsiElement?,
    private val anchor: String?,
    private val followed: DocumentationLink.Followed?
) : DocumentationTarget {
    override fun createPointer(): Pointer<out DocumentationTarget> {
        val target = targetElement.createSmartPointer()
        val source = sourceElement?.createSmartPointer()
        // Read here: inside the lambda `anchor` would capture this target, and its PSI with it.
        val anchor = anchor
        val link = followed?.link
        val context = followed?.context?.createSmartPointer()

        return Pointer<ElixirDocumentationTarget> {
            target.element?.let { targetElement ->
                val followed = link?.let { link -> context?.element?.let { DocumentationLink.Followed(link, it) } ?: return@Pointer null }

                if (source == null) {
                    ElixirDocumentationTarget(targetElement, null, anchor, followed)
                } else {
                    source.element?.let { ElixirDocumentationTarget(targetElement, it, anchor, followed) }
                }
            }
        }
    }

    /** The file [targetElement] is in: for a clause of a `.beam`'s decompiled source, the `.beam`. */
    private val file: PsiFile? get() = targetElement.containingFile?.originalFile

    override fun computePresentation(): TargetPresentation {
        val project = targetElement.project
        val virtualFile = file?.virtualFile
        val itemPresentation = (targetElement as? NavigationItem)?.presentation
        val location = virtualFile?.let { fileLocation(project, it) }

        return TargetPresentation
            .builder(
                itemPresentation?.presentableText
                    ?: (targetElement as? PsiNamedElement)?.name
                    ?: targetElement.text
                    ?: targetElement.toString()
            )
            .backgroundColor(virtualFile?.let { VfsPresentationUtil.getFileBackgroundColor(project, it) })
            .icon(targetElement.getIcon(Iconable.ICON_FLAG_VISIBILITY or Iconable.ICON_FLAG_READ_STATUS))
            .containerText(itemPresentation?.locationString, virtualFile?.let { fileStatusAttributes(project, it) })
            .locationText(location?.text, location?.icon)
            .presentation()
    }

    override val navigatable: Navigatable? get() = targetElement as? Navigatable

    /** Describes the element, unless the caret is on it. */
    override fun computeDocumentationHint(): @NlsSafe String? =
        if (targetElement !== sourceElement && targetElement !== sourceElement?.parent) {
            hint()?.let(StringUtil::escapeXmlEntities)
        } else {
            null
        }

    @RequiresReadLock
    override fun computeDocumentation(): DocumentationResult? =
        ElixirDocumentationProvider()
            .render(targetElement, sourceElement, followed)
            ?.let { DocumentationResult.documentation(it.html).anchor(anchor ?: it.anchor) }

    private fun hint(): String? {
        val name = ElementDescriptionUtil.getElementDescription(targetElement, UsageViewShortNameLocation.INSTANCE)

        if (name.isNotEmpty()) {
            val type = ElementDescriptionUtil.getElementDescription(targetElement, UsageViewTypeLocation.INSTANCE)

            return buildString {
                if (type.isNotEmpty()) {
                    append(type).append(' ')
                }

                append('"').append(name).append('"')

                file?.takeIf(PsiFile::isPhysical)?.let { append(" [").append(it.name).append(']') }
            }
        }

        return (targetElement as? NavigationItem)?.presentation?.presentableText
    }

    companion object {
        /**
         * The target for [element], or `null` for a file or folder, whose documentation the platform's target
         * completes with the file's details, and for anything not written in Elixir.
         */
        fun of(
            element: PsiElement,
            sourceElement: PsiElement?,
            anchor: String? = null,
            followed: DocumentationLink.Followed? = null
        ): ElixirDocumentationTarget? =
            if (element !is PsiFileSystemItem && element.language.isKindOf(ElixirLanguage)) {
                ElixirDocumentationTarget(element, sourceElement, anchor, followed)
            } else {
                null
            }
    }
}
