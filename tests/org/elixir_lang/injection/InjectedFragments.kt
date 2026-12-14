package org.elixir_lang.injection

import com.intellij.lang.injection.InjectedLanguageManager
import com.intellij.psi.PsiDocumentManager
import com.intellij.psi.PsiManager
import com.intellij.testFramework.ExpectedHighlightingData
import com.intellij.testFramework.fixtures.CodeInsightTestFixture
import com.intellij.testFramework.fixtures.InjectionTestFixture
import com.intellij.testFramework.fixtures.impl.CodeInsightTestFixtureImpl

/**
 * Builds the open file's injected fragments again on this thread, so a highlighting pass reuses fragments that have every
 * root. The platform publishes an injected template before it attaches the template's other roots, so a pass that builds
 * one on several threads can inspect it without the Elixir root.
 * JetBrains tracks the race as [IJPL-263808](https://youtrack.jetbrains.com/issue/IJPL-263808).
 */
internal fun CodeInsightTestFixture.buildInjectedFragments() {
    InjectedLanguageManager.getInstance(project).dropFileCaches(file)
    PsiManager.getInstance(project).dropPsiCaches()
    InjectionTestFixture(this).getAllInjections()
}

/** The open file's expected highlighting, its markup stripped from the document as `checkHighlighting()` strips it. */
internal fun CodeInsightTestFixture.expectedHighlighting(): ExpectedHighlightingData {
    val expected = ExpectedHighlightingData(editor.document, true, true, false, false)
    expected.init()
    PsiDocumentManager.getInstance(project).commitAllDocuments()

    return expected
}

internal fun CodeInsightTestFixture.checkHighlightingAfterInjecting(
    expected: ExpectedHighlightingData = expectedHighlighting()
) {
    buildInjectedFragments()
    (this as CodeInsightTestFixtureImpl).collectAndCheckHighlighting(expected)
}
