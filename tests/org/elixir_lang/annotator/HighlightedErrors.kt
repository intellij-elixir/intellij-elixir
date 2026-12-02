package org.elixir_lang.annotator

import com.intellij.lang.annotation.HighlightSeverity
import com.intellij.testFramework.fixtures.CodeInsightTestFixture
import com.intellij.testFramework.fixtures.InjectionTestFixture
import org.elixir_lang.language_level.ElixirLanguageLevel
import org.elixir_lang.language_level.ElixirLanguageLevelResolver
import java.util.concurrent.atomic.AtomicInteger

/** The errors highlighted in the open file, each as the text it covers and its description. */
internal fun CodeInsightTestFixture.highlightedErrors(): List<Pair<String, String?>> {
    val text = editor.document.text
    // The platform attaches an injected template's other roots after it publishes the window, so a pass running at the
    // same time can highlight without the Elixir root. Injecting first gives every pass the whole file.
    InjectionTestFixture(this).getAllInjections()

    return doHighlighting(HighlightSeverity.ERROR).map { text.substring(it.startOffset, it.endOffset) to it.description }
}

/** The errors highlighted in a new `.`[extension] file of [source] parsed at [languageLevel]. */
internal fun CodeInsightTestFixture.highlightedErrors(
    languageLevel: ElixirLanguageLevel,
    source: String,
    extension: String = "ex"
): List<Pair<String, String?>> {
    ElixirLanguageLevelResolver.overrideLanguageLevel(project, languageLevel)
    // A new file name each time, or a file with the same text keeps the tree parsed under the previous language level.
    configureByText("highlighted_errors_${files.incrementAndGet()}.$extension", source)

    return highlightedErrors()
}

private val files = AtomicInteger()

internal fun escaped(source: String): String =
    source.codePoints().toArray().joinToString("") {
        if (it in 0x20..0x7E) it.toChar().toString() else "\\u{%X}".format(it)
    }
