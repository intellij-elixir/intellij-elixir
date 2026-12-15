package org.elixir_lang.ui.smoke

import com.intellij.driver.client.Remote
import com.intellij.driver.sdk.Document
import com.intellij.driver.sdk.Project

@Remote("com.intellij.openapi.editor.Editor")
internal interface FoldingEditor {
    fun getFoldingModel(): FoldingModelRef
}

@Remote("com.intellij.openapi.editor.FoldingModel")
internal interface FoldingModelRef {
    fun getAllFoldRegions(): Array<FoldRegionRef>
}

@Remote("com.intellij.openapi.editor.FoldRegion")
internal interface FoldRegionRef {
    fun isExpanded(): Boolean
    fun getPlaceholderText(): String
    fun getStartOffset(): Int
}

/** The document's project-wide markup, where the line markers' highlighters carry their method separators. */
@Remote("com.intellij.openapi.editor.impl.DocumentMarkupModel")
internal interface DocumentMarkup {
    fun forDocument(document: Document, project: Project?, create: Boolean): SeparatorMarkup
}

@Remote("com.intellij.openapi.editor.markup.MarkupModel")
internal interface SeparatorMarkup {
    fun getAllHighlighters(): Array<SeparatorHighlighter>
}

@Remote("com.intellij.openapi.editor.markup.RangeHighlighter")
internal interface SeparatorHighlighter {
    fun getStartOffset(): Int
    fun getLineSeparatorPlacement(): SeparatorPlacementRef?
}

@Remote("com.intellij.openapi.editor.markup.SeparatorPlacement")
internal interface SeparatorPlacementRef
