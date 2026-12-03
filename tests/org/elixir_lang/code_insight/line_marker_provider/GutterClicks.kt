package org.elixir_lang.code_insight.line_marker_provider

import com.intellij.codeInsight.daemon.GutterIconNavigationHandler
import com.intellij.codeInsight.daemon.LineMarkerInfo
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.psi.PsiElement
import com.intellij.testFramework.PlatformTestUtil
import com.intellij.testFramework.fixtures.CodeInsightTestFixture
import java.awt.event.MouseEvent

/** Clicks [marker]'s icon at [leaf], then waits until the selected editor shows [file]. */
internal fun CodeInsightTestFixture.clickAndAwait(marker: LineMarkerInfo<*>, leaf: PsiElement, file: String) {
    val click = MouseEvent(editor.contentComponent, MouseEvent.MOUSE_CLICKED, 0, 0, 0, 0, 1, false)
    @Suppress("UNCHECKED_CAST")
    (marker.navigationHandler as GutterIconNavigationHandler<PsiElement>).navigate(click, leaf)

    PlatformTestUtil.waitWithEventsDispatching({ "the click left ${selectedFile()} selected" }, { selectedFile() == file }, 20)
}

private fun CodeInsightTestFixture.selectedFile(): String? =
    FileEditorManager.getInstance(project).selectedTextEditor?.virtualFile?.name
