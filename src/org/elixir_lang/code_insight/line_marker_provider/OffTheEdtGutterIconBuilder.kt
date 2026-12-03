package org.elixir_lang.code_insight.line_marker_provider

import com.intellij.codeInsight.daemon.GutterIconNavigationHandler
import com.intellij.codeInsight.daemon.impl.PsiElementListNavigator
import com.intellij.codeInsight.navigation.NavigationGutterIconBuilder
import com.intellij.codeInsight.navigation.NavigationGutterIconRenderer
import com.intellij.ide.util.PsiElementListCellRenderer
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.ModalityState
import com.intellij.openapi.application.ReadAction
import com.intellij.openapi.editor.ex.EditorGutterComponentEx
import com.intellij.openapi.util.Computable
import com.intellij.openapi.util.NotNullLazyValue
import com.intellij.psi.NavigatablePsiElement
import com.intellij.psi.PsiElement
import com.intellij.psi.SmartPsiElementPointer
import com.intellij.util.concurrency.AppExecutorUtil
import org.elixir_lang.util.ElixirProjectDisposable
import java.awt.event.MouseEvent
import java.util.concurrent.Callable
import javax.swing.Icon

/** A gutter icon's builder whose renderer is an [OffTheEdtNavigationGutterIconRenderer] titled by [chooserTitle] and [findUsagesTitle]. */
internal class OffTheEdtGutterIconBuilder(
    icon: Icon,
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
            chooserTitle = chooserTitle,
            findUsagesTitle = findUsagesTitle
        )
}

/** A gutter icon's renderer whose click finds its targets off the EDT, titling the list it opens by the element's name and the count. */
private class OffTheEdtNavigationGutterIconRenderer(
    popupTitle: String?,
    emptyText: String?,
    pointers: NotNullLazyValue<out MutableList<SmartPsiElementPointer<*>>>,
    cellRenderer: Computable<out PsiElementListCellRenderer<*>>,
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

        val renderer = myCellRenderer.compute()
        val name = escapedName(elt)
        val loadingRemover = (event.component as? EditorGutterComponentEx)?.setLoadingIconForCurrentGutterMark()

        ReadAction
            .nonBlocking(Callable {
                targetElements
                    .filterIsInstance<NavigatablePsiElement>()
                    .sortedWith(Comparator.comparing(renderer::getComparingObject))
                    .toTypedArray()
            })
            .finishOnUiThread(ModalityState.defaultModalityState()) { targets ->
                PsiElementListNavigator.openTargets(
                    event,
                    targets,
                    chooserTitle(name, targets.size),
                    findUsagesTitle(name, targets.size),
                    renderer
                )
            }
            .expireWith(ElixirProjectDisposable.getInstance(elt.project))
            .submit(AppExecutorUtil.getAppExecutorService())
            .onProcessed { loadingRemover?.let { ApplicationManager.getApplication().invokeLater(it) } }
    }
}
