package org.elixir_lang.code_insight.line_marker_provider

import com.intellij.codeInsight.daemon.GutterIconNavigationHandler
import com.intellij.codeInsight.navigation.NavigationGutterIconBuilder
import com.intellij.codeInsight.navigation.NavigationGutterIconRenderer
import com.intellij.codeInsight.navigation.PsiTargetNavigator
import com.intellij.ide.util.PsiElementListCellRenderer
import com.intellij.ide.util.PsiElementRenderingInfo
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.ModalityState
import com.intellij.openapi.application.ReadAction
import com.intellij.openapi.editor.ex.EditorGutterComponentEx
import com.intellij.openapi.util.Computable
import com.intellij.openapi.util.Iconable
import com.intellij.openapi.util.NotNullLazyValue
import com.intellij.platform.backend.presentation.TargetPresentation
import com.intellij.psi.NavigatablePsiElement
import com.intellij.psi.PsiElement
import com.intellij.psi.SmartPsiElementPointer
import com.intellij.psi.presentation.java.SymbolPresentationUtil
import com.intellij.ui.awt.RelativePoint
import com.intellij.util.concurrency.AppExecutorUtil
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.util.ElixirProjectDisposable
import java.awt.event.MouseEvent
import java.util.concurrent.Callable
import javax.swing.Icon

/**
 * A gutter icon's builder whose renderer is an [OffTheEdtNavigationGutterIconRenderer] that lists its targets as
 * [renderingInfo] shows them, titled by [chooserTitle] and [findUsagesTitle].
 */
internal class OffTheEdtGutterIconBuilder(
    icon: Icon,
    private val renderingInfo: PsiElementRenderingInfo<PsiElement>,
    private val chooserTitle: (name: String, count: Int) -> String,
    private val findUsagesTitle: (name: String, count: Int) -> String
) : NavigationGutterIconBuilder<PsiElement>(icon, DEFAULT_PSI_CONVERTOR, PSI_GOTO_RELATED_ITEM_PROVIDER) {
    override fun createGutterIconRenderer(
        pointers: NotNullLazyValue<out MutableList<SmartPsiElementPointer<*>>>,
        renderer: Computable<out PsiElementListCellRenderer<*>>,
        empty: Boolean,
        navigationHandler: GutterIconNavigationHandler<PsiElement>?
    ): NavigationGutterIconRenderer =
        OffTheEdtNavigationGutterIconRenderer(
            popupTitle = myPopupTitle,
            emptyText = myEmptyText,
            pointers = pointers,
            cellRenderer = renderer,
            alignment = myAlignment,
            icon = myIcon,
            tooltipText = myTooltipText,
            empty = empty,
            renderingInfo = renderingInfo,
            chooserTitle = chooserTitle,
            findUsagesTitle = findUsagesTitle
        )
}

/** The text, container and icon a target's row shows by default: its symbol presentation. */
internal open class SymbolRenderingInfo : PsiElementRenderingInfo<PsiElement> {
    override fun getIcon(element: PsiElement): Icon? = element.getIcon(Iconable.ICON_FLAG_VISIBILITY)

    override fun getPresentableText(element: PsiElement): String =
        SymbolPresentationUtil.getSymbolPresentableText(element) ?: "Unknown"

    override fun getContainerText(element: PsiElement): String? = SymbolPresentationUtil.getSymbolContainerText(element)
}

/** One row of a gutter icon's chooser: the [target] it navigates to and the [presentation] it shows. */
internal class GutterChooserRow(val target: NavigatablePsiElement, val presentation: TargetPresentation)

/**
 * [targets]' rows as [info] shows them, sorted by text, then container, then location. The container is [info]'s own,
 * not the presentation's, which strips its brackets.
 */
@RequiresReadLock
internal fun gutterChooserRows(targets: Collection<PsiElement>, info: PsiElementRenderingInfo<PsiElement>): List<GutterChooserRow> =
    targets
        .filterIsInstance<NavigatablePsiElement>()
        .map { target ->
            val presentation = PsiElementRenderingInfo.targetPresentation(target, info)
            val key = presentation.presentableText +
                (info.getContainerText(target)?.let { " $it" }.orEmpty()) +
                (presentation.locationText?.let { " $it" }.orEmpty())

            key to GutterChooserRow(target, presentation)
        }
        .sortedBy { it.first }
        .map { it.second }

/** A gutter icon's renderer whose click finds its targets off the EDT, titling the chooser it opens by the element's name and the count. */
private class OffTheEdtNavigationGutterIconRenderer(
    popupTitle: String?,
    emptyText: String?,
    pointers: NotNullLazyValue<out MutableList<SmartPsiElementPointer<*>>>,
    cellRenderer: Computable<out PsiElementListCellRenderer<*>>,
    private val renderingInfo: PsiElementRenderingInfo<PsiElement>,
    private val alignment: Alignment,
    private val icon: Icon,
    private val tooltipText: String?,
    private val empty: Boolean,
    private val chooserTitle: (name: String, count: Int) -> String,
    private val findUsagesTitle: (name: String, count: Int) -> String
) : NavigationGutterIconRenderer(popupTitle, emptyText, cellRenderer, pointers) {
    override fun isNavigateAction(): Boolean = !empty
    override fun getIcon(): Icon = icon
    override fun getTooltipText(): String? = tooltipText
    override fun getAlignment(): Alignment = alignment

    /**
     * Finds the targets in a read action off the EDT, where the expander may run, as the platform's own renderer
     * does, then opens them on the EDT.
     */
    override fun navigate(event: MouseEvent?, elt: PsiElement?) {
        if (event == null || elt == null) return

        val name = escapedName(elt)
        val loadingRemover = (event.component as? EditorGutterComponentEx)?.setLoadingIconForCurrentGutterMark()

        ReadAction
            .nonBlocking(Callable { gutterChooserRows(targetElements, renderingInfo) })
            .finishOnUiThread(ModalityState.defaultModalityState()) { rows ->
                val presentations = rows.associate { it.target to it.presentation }

                PsiTargetNavigator(rows.map { it.target })
                    .presentationProvider { presentations.getValue(it) }
                    .tabTitle(findUsagesTitle(name, rows.size))
                    .navigate(RelativePoint(event), chooserTitle(name, rows.size), elt.project) { it.navigate(true); true }
            }
            .expireWith(ElixirProjectDisposable.getInstance(elt.project))
            .submit(AppExecutorUtil.getAppExecutorService())
            .onProcessed { loadingRemover?.let { ApplicationManager.getApplication().invokeLater(it) } }
    }
}
